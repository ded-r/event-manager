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

