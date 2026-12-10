# Design Decisions (Iteration 1)

Each decision: what we chose, why, and what to remember. If you change your mind later, add a new Liquibase changeset. Never edit one that already ran.

---

## 1. IDs: `BIGINT` with a sequence

**Choice:** every table gets a `BIGINT` id that comes from a database sequence.

**Why:**
- We have one write database, so there is no problem of two servers creating the same id. That is the main reason people pick UUID, and we don't have it.
- A `BIGINT` takes 8 bytes. A UUID takes 16. Ids are copied into every index and every foreign key, so the small size makes the whole database smaller and faster.
- Random UUIDs are inserted all over the index, not at the end. This makes inserts slower on big tables.
- "Ids are easy to guess" is not a real problem if we check permissions properly. Iteration 2 does that.

**Detail to remember:** use `GenerationType.SEQUENCE` with `allocationSize = 50`, not `IDENTITY`. `IDENTITY` stops Hibernate from sending many inserts in one batch. In Liquibase the sequence must use `incrementBy: 50`. If the two numbers don't match, ids can collide or `validate` fails.

**Exception:** Kafka messages (Iteration 4) get a UUID `messageId`. That id is created in the code, not by one database, and it is used to detect duplicates.

---

## 2. Time: `Instant` in Java, `TIMESTAMPTZ` in PostgreSQL

**Choice:** `Instant` for `start_time`, `end_time`, `created_at`, `updated_at`. In the database, the type is `TIMESTAMPTZ`.

**Why:**
- An `Instant` is one exact moment in time (like a Unix timestamp). It does not depend on a time zone, so there is no confusion between users in different countries.
- `LocalDateTime` has no zone. "19:00" could be anywhere. Avoid it.
- JSON output looks like `2026-12-01T19:00:00Z`. The client converts it to the user's local time.

**Detail to remember:** set `hibernate.jdbc.time_zone: UTC` in `application.yml` so everything is saved the same way.

---

## 3. Deleting a location that has events: `ON DELETE RESTRICT`

**Choice:** the database refuses to delete a location if any event uses it. The API returns `409 Conflict`.

**Why:**
- `CASCADE` would silently delete all events at that location. In Iteration 3 it would delete their registrations too. This is data loss.
- `SET NULL` does not work, because `location_id` is `NOT NULL`.
- `RESTRICT` is the safe choice. The user must move or delete the events first.

---

## 4. Event size must fit the location: check in the service layer

**Choice:** when creating or updating an event, the service checks `max_participants <= location.capacity`. If not, it returns `400`.

**Why:**
- A database `CHECK` cannot look at another table.
- A trigger would work, but it hides business logic inside the database where it is hard to test and review.

**The other direction (implemented):** `LocationService.update` rejects a new capacity that is smaller than the `max_participants` of any *active* event at that location (`DRAFT` or `PUBLISHED`, see `EventStatus.ACTIVE_STATUSES`). The API returns `409 Conflict`, the same as deleting a location that is in use. `CANCELLED` and `COMPLETED` events are history and do not block. The query only runs when the capacity is lowered. An event with exactly the new capacity still fits ("greater than", not "greater or equal").

**Known weakness:** if someone lowers a location's capacity at the same moment someone creates an event there, the rule can still be broken. The two transactions do not see each other, and `@Version` on the location does not help because creating an event does not write the location row. A real fix needs a lock on the location row (Iteration 3, where we work on locking anyway). We accept the small remaining risk in Iteration 1.

*(This rule is our own addition. CLAUDE.md does not ask for it.)*

---

## 5. Event status: `VARCHAR(20)` + a named `CHECK` constraint

**Choice:** store status as text (`DRAFT`, `PUBLISHED`, `CANCELLED`, `COMPLETED`). The constraint is named `ck_events_status`. In Java: `@Enumerated(EnumType.STRING)`.

**Why:**
- To add a new status later (for example `POSTPONED`), a new changeset drops the old constraint and creates a new one. That is easy.
- A PostgreSQL `ENUM` type is hard to change. You can add values, but you cannot remove them.
- A separate lookup table is too much for four values.
- Never use `EnumType.ORDINAL`. If you reorder the enum, all old data silently changes meaning.

**Allowed status changes (write these as a Java test, Step 1.10):**

| From | To |
|---|---|
| `DRAFT` | `PUBLISHED`, `CANCELLED` |
| `PUBLISHED` | `COMPLETED`, `CANCELLED` |
| `CANCELLED` | nothing (final) |
| `COMPLETED` | nothing (final) |

---

## 6. Timestamps: set by the database and by JPA

**Choice:** `created_at` and `updated_at` are `NOT NULL` with `DEFAULT now()` in the database. JPA auditing also fills them in.

**Why:** the default protects us if someone inserts a row with plain SQL or a migration script. JPA auditing keeps `updated_at` correct on every change made through the app.

---

## 7. Version column on every table

**Choice:** `version BIGINT NOT NULL DEFAULT 0` on `locations` and `events`, mapped with `@Version`.

**Why:** two people editing the same row at the same time will not overwrite each other silently. The second save fails with an optimistic-lock error, and the API returns `409`. We need the same column in Iteration 3 for registrations.

**Detail to remember:** `@Version` alone only protects two transactions that overlap in time. It does not protect against a stale read in the client (Alice and Bob both read version 3, Alice saves, Bob saves afterwards and silently overwrites Alice). That is why the API uses the version too, see section 10.

---

## 8. Database rules, always

- `spring.jpa.hibernate.ddl-auto` is `validate`. Hibernate never changes the schema.
- Every schema change is a Liquibase changeset with a `rollback` block.
- Every foreign key column gets an index. PostgreSQL does not do this automatically.
- Important rules live in the database too (`CHECK`, `UNIQUE`, `NOT NULL`), not only in Java validation. Java validation only protects the API. The database protects the data.

---

## 9. Listing events: filters combine with AND (`Specification`)

**Choice:** `GET /api/v1/events` accepts `status`, `city`, `locationId`, `from`, `to`. All given filters apply together. They are built as small `Specification`s (`EventSpecifications`) and combined in `EventService.list`. A filter that is not given restricts nothing.

**Rules:**
- `city` is compared case-insensitively and after trimming. A blank `city` means "no city filter".
- `from` and `to` are both inclusive (`start_time >= from`, `start_time <= to`). Each can be used alone (open range).
- `from` after `to` is a client error: `400`.
- Sorting and paging come from `Pageable`. The default is 10 per page, sorted by `startTime`.

**Why:** the first version picked one filter and silently ignored the others, so `?status=PUBLISHED&city=Almaty` returned events from every city. A derived query for every combination does not scale (each new filter doubles the number of methods).

**Detail to remember:**
- `findAll(Specification, Pageable)` is overridden in `EventRepository` with `@EntityGraph(attributePaths = "location")`. Without it, listing events loads each location with its own query (N+1). `EventRepositoryTest` counts the statements (2 for page + count) and fails if the override is removed.
- The city filter uses `lower(city)`, so the plain index `idx_locations_city` is not used for it. The `locations` table is small, so we accept this. If it grows, add a new changeset with an index on `lower(city)`. Never edit the old changeset.

---

## 10. Updating: the client sends the `version` back (lost-update protection)

**Choice:** `LocationResponse` and `EventResponse` contain `version`. `PUT` requests (`LocationUpdateRequest`, `EventUpdateRequest`) must contain `version` (`@NotNull`). If it differs from the version in the database, the service throws `ObjectOptimisticLockingFailureException` and the API returns `409`. The version check is the first check after the row is found, so a stale request gets 409 before any other rule is looked at.

**Why:** see section 7. Without this, the last writer silently wins.

**Detail to remember:**
- The service calls `flush()` before it maps the entity to the response. Hibernate raises `version` and sets `updated_at` only when it flushes (at commit). Without the flush, the response would still show the old version, and the client's next `PUT` would fail with 409 for no reason.
- Compare versions with `equals`, not `!=` (they are `Long` objects).
- `PATCH /events/{id}/status` and `DELETE` do not take a version. A status change is a small action, and the allowed transitions (section 5) already stop a wrong change. If this turns out to be a problem, add `If-Match`/version there too.

---

## 11. Errors: RFC 7807 `ProblemDetail`

**Choice:** all errors are `ProblemDetail` responses from one `@RestControllerAdvice` (`GlobalExceptionHandler`, which extends `ResponseEntityExceptionHandler`).

| Situation | Status |
|---|---|
| Bean Validation failed (field errors are listed in `errors`) | 400 |
| Broken JSON, wrong type or unknown enum value, bad `sort` property, `BusinessRuleException` | 400 |
| `ResourceNotFoundException` | 404 |
| `DuplicateResourceException`, `ConflictException` (for example a forbidden status change, or deleting something in use) | 409 |
| `ObjectOptimisticLockingFailureException` (stale version) | 409 |
| `DataIntegrityViolationException` | 409 (see below) |
| anything else | 500 |

**Rules:**
- The text for database errors and for the 500 fallback is fixed. The real exception is only logged. The response never contains SQL, table names, class names or a stack trace.
- Errors that Spring MVC throws itself (wrong method `405`, unknown URL `404`, missing parameter `400`, wrong content type `415`) are handled by the parent class. To change one, override its `handleXxx` method. Do not add a second `@ExceptionHandler` for the same exception, because the application then fails to start ("Ambiguous @ExceptionHandler").

**Known gap:** every `DataIntegrityViolationException` becomes `409`. That is right for a unique violation (`23505`, for example two parallel creates of the same location) and a foreign key violation (`23503`). It is wrong for `NOT NULL` (`23502`) and `CHECK` (`23514`): these mean our own validation missed something, so they are a bug and should be `500`. To tell them apart, read the SQLState from the cause. We do this later, together with the integration tests.

---

## 12. Open questions (not decided yet)

- **Editing finished events.** `EventService.update` does not look at the status, so a `CANCELLED` or `COMPLETED` event can still be edited. Probable rule: only `DRAFT` and `PUBLISHED` events can be edited, otherwise `409`.
- **Deleting events:** only `DRAFT` events can be deleted (`409` otherwise). Cancelling is the way to stop a published event.

---
---

# Design Decisions (Iteration 2: Security & Access Control)

---

## 13. Users and roles

**Choice:**
- Table `users` (the name `user` is a reserved word in PostgreSQL). Columns: `id`, `email`, `password_hash`, `full_name`, `enabled`, `created_at`, `updated_at`, `version`. The id comes from a sequence `users_seq` with `incrementBy: 50`, like `locations_seq` (decision 1).
- Roles live in a separate table `user_roles` with primary key `(user_id, role)`. A user can have **several** roles.
- `role` is text with a named `CHECK IN ('USER','ORGANIZER','ADMIN')` (same reasoning as decision 5). In Java: an `enum Role` with `@Enumerated(EnumType.STRING)`, mapped as an `@ElementCollection`.
- `user_roles.user_id` has `ON DELETE CASCADE`. Roles have no meaning without the user, so (unlike locations in decision 3) there is nothing to protect.

**Email:**
- Stored in lower case. We enforce this **twice**: the service lower-cases (and trims) the email before saving or looking it up, and the database has a named `CHECK (email = lower(email))` (`ck_users_email_lowercase`) next to the `UNIQUE` constraint `uq_users_email`.
- Why both: the service makes the API friendly (`A@B.com` and `a@b.com` are the same person). The constraint protects us from plain SQL, migrations and future code that forgets to lower-case.

**Password:**
- Only a BCrypt hash is stored, in `password_hash` (`varchar(100)`, `NOT NULL`; a BCrypt hash is 60 characters). The raw password is never stored, logged or returned.
- `RegisterRequest` limits the password to 8 to 72 characters. BCrypt only looks at the first 72 bytes, so a longer limit would give a false sense of security.
- `User.toString()` must not contain the hash. No `@Data` on this entity.

**Mass assignment:** `RegisterRequest` has **no** `roles` field. Everyone who registers gets `USER`. Roles change only through the admin endpoint (step 2.15).

**Detail to remember:** the roles collection is lazy. Loading a user for authentication must fetch the roles in the same query (`@EntityGraph` on `findByEmail`), otherwise we get `LazyInitializationException` outside a transaction (`open-in-view` is off).

---

## 14. Organizer of an event: required from the start, old rows are deleted

**Choice:** `events.organizer_id` is `BIGINT NOT NULL` with a foreign key to `users(id)` (`ON DELETE RESTRICT`, same as decision 3: a user who organizes events cannot be deleted by accident) and an index `idx_events_organizer_id`.

It is added in **one new changeset** (`006`). That changeset first runs `DELETE FROM events`, then adds the column. We do not edit the old changesets (the rule in decision 8: a changeset that already ran is never edited).

**Why we delete instead of backfilling:**
- The only rows in `events` are test data from Iteration 1. Nothing is deployed anywhere.
- The "correct" way (add the column as nullable, backfill with a system user, then add `NOT NULL` in a later changeset: expand and contract) costs two more changesets and a seed user that we would delete again.
- Rolling back this changeset drops the column, but it cannot bring the deleted rows back. That is accepted, because the rows are worthless.

**Consequences we accept:**
- From this changeset until step 2.14 (the organizer is set from the logged-in user), `POST /api/v1/events` cannot work, because nothing can fill `organizer_id`. Check the Iteration 1 API by hand **before** this step.
- Tests that save an `Event` fail until they give it an organizer. Fix them or delete them, one place per test class (the `saveEvent` / `event(...)` helpers).
- `EventMapper` must ignore `organizer` on create and update. The client never sends it (step 2.14).

**Remember:** this shortcut is only allowed because there is no real data. Once the system has real data, a `NOT NULL` column is always added with expand and contract.

---

## 15. Tokens: Spring Security OAuth2 Resource Server (Nimbus), not jjwt

**Choice:** access tokens are JWTs. We **issue** them in our own `TokenService` with Spring's `JwtEncoder` (Nimbus). We **validate** them with Spring's OAuth2 Resource Server (`JwtDecoder`). We do not write our own JWT parser or our own `JwtAuthenticationFilter`.

**Why:**
- Spring checks signature, expiry and the algorithm on every request. A token with `alg=none` or a changed signature is rejected without code of ours.
- It is built on Nimbus, not on jjwt. jjwt uses Jackson 2 and this project uses Jackson 3 (Boot 4), so jjwt is the riskier choice.
- It is the standard way to secure a Spring service, so the skill transfers to real jobs.

**Signing: RS256 (a key pair).**
- `event-service` signs with the private key. A service that only needs to check tokens gets the public key.
- Reason: in Iteration 4 `notification-service` must validate the same tokens (step 4.14). With a shared HS256 secret it could also *forge* tokens. With RS256 it can only verify.
- The keys come from configuration (files or environment variables) and are **never committed**. A key pair for local use is generated with `openssl` and is in `.gitignore`.
- If RS256 turns out to be too heavy for local work, HS256 with `JWT_SECRET` (at least 256 bits, from the environment) is the fallback. Only `TokenService` and the decoder bean change.

**Token content and lifetime:**
- Access token: 15 minutes. Claims: `sub` = user id, `roles`, `iat`, `exp`, `jti`. No personal data, because the payload is only base64.
- The default authorities mapping reads the `scope` claim. We configure a `JwtAuthenticationConverter` that reads the `roles` claim and adds the prefix `ROLE_`, otherwise `hasRole('ORGANIZER')` never matches.
- Refresh token: a long random string (not a JWT). Only its **hash** is stored in the database. It is used once: every refresh returns a new pair and revokes the old token. If an already used refresh token comes back, we assume it was stolen and revoke the whole family (step 2.9 and 2.10).
- An access token cannot be revoked before it expires. That is the price of a stateless token, and the reason for the short lifetime.

---

## 16. Who may do what

**Choice (the "decide" in step 2.12):**
- Without a token: `POST /api/v1/auth/**` (register, login, refresh), `GET /api/v1/events/**`, `GET /api/v1/locations/**`, Swagger UI and `/v3/api-docs/**`. Reading the catalog is public.
- Everything else needs a token.
- Creating, changing and deleting locations and events needs `ORGANIZER` or `ADMIN`.
- Changing or deleting an event additionally needs ownership: only the organizer of that event, or an `ADMIN`.
- Roles are checked with `hasAnyRole(...)`. `ADMIN` does not automatically include `ORGANIZER`. If we want that later, we add a role hierarchy on purpose.

**Stateless and CSRF:** no server-side session (`SessionCreationPolicy.STATELESS`). CSRF protection is turned off, because the browser does not send the token by itself: the client puts it into the `Authorization` header. This is only true as long as we never keep the token in a cookie. If we ever do, CSRF must be turned on again.

**Errors from the security layer:** filters run before `@RestControllerAdvice`, so our handler never sees these errors. We give the security chain its own `AuthenticationEntryPoint` (`401`) and `AccessDeniedHandler` (`403`). Both return the same `ProblemDetail` format as decision 11.

**Admin bootstrap:** the first admin is created by a runner that is only active when an environment variable is set (step 2.15). No default admin password is ever committed.

