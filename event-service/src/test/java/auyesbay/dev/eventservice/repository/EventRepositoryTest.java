package auyesbay.dev.eventservice.repository;

import auyesbay.dev.eventservice.config.JpaAuditingConfig;
import auyesbay.dev.eventservice.domain.EventStatus;
import auyesbay.dev.eventservice.entity.Event;
import auyesbay.dev.eventservice.entity.Location;
import auyesbay.dev.eventservice.specification.EventSpecifications;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Testcontainers
@AutoConfigureTestDatabase(replace = NONE)
@Import(JpaAuditingConfig.class)
public class EventRepositoryTest {

    @Container
    @ServiceConnection
    public static final PostgreSQLContainer postgreSQLContainer = new PostgreSQLContainer("postgres:16");

    private static final Instant BASE = Instant.parse("2026-12-01T10:00:00Z");

    public final EventRepository eventRepository;
    public final TestEntityManager testEntityManager;

    @Autowired
    public EventRepositoryTest(EventRepository eventRepository, TestEntityManager testEntityManager) {
        this.eventRepository = eventRepository;
        this.testEntityManager = testEntityManager;
    }

    private Location saveLocation(String name) {
        return saveLocation(name, "City");
    }

    private Location saveLocation(String name, String city) {
        Location location = new Location();
        location.setName(name);
        location.setAddress("Address");
        location.setCity(city);
        location.setCountry("Country");
        location.setCapacity(100);

        testEntityManager.persist(location);

        return location;
    }

    private Event saveEvent(Location location, String title, Instant startTime, EventStatus eventStatus) {
        Event event = new Event();
        event.setTitle(title);
        event.setDescription(title);
        event.setLocation(location);
        event.setStartTime(startTime);
        event.setEndTime(startTime.plus(1, ChronoUnit.HOURS));
        event.setMaxParticipants(100);
        event.setStatus(eventStatus);

        testEntityManager.persist(event);

        return event;
    }

    // Test 5
    @Test
    void existsByLocationIdTrueAndFalse() {
        Location used = saveLocation("Used");
        Location unused = saveLocation("Unused");
        saveEvent(used, "E", BASE, EventStatus.DRAFT);
        testEntityManager.flush();
        testEntityManager.clear();


        assertThat(eventRepository.existsByLocationId(used.getId())).isTrue();
        assertThat(eventRepository.existsByLocationId(unused.getId())).isFalse();
        assertThat(eventRepository.existsByLocationId(999_999L)).isFalse();
    }

    // helpers for tests 7 and 8
    private Statistics statistics() {
        return testEntityManager.getEntityManager().getEntityManagerFactory()
                .unwrap(SessionFactory.class).getStatistics();
    }

    private void seedEventsEachWithOwnLocation(int n) {
        for (int i = 0; i < n; i++) {
            saveEvent(saveLocation("Loc " + i), "Event " + i, BASE, EventStatus.DRAFT);
        }
        testEntityManager.flush();
        testEntityManager.clear();
    }

    // Test 8: findAll is overridden with @EntityGraph, so it no longer causes N+1.
    // Before the override this exact test measured 7 statements
    @Test
    void findAllWithSpecificationUsesEntityGraph() {
        seedEventsEachWithOwnLocation(10);
        Statistics stats = statistics();
        stats.clear();

        Page<Event> page = eventRepository.findAll(
                EventSpecifications.hasStatus(EventStatus.DRAFT), PageRequest.of(0, 5)
        );
        page.getContent().forEach(e -> e.getLocation().getName());

        assertThat(stats.getPrepareStatementCount()).isEqualTo(2);   // page (with join) + count
    }

    // ---- filters (EventSpecifications), tested against a real database ----

    private static final Pageable ALL = PageRequest.of(0, 50);

    private List<String> titles(Specification<Event> spec) {
        return eventRepository.findAll(spec, ALL).getContent().stream().map(Event::getTitle).toList();
    }

    // Test 10: this is the test that proves filters combine (the old if-chain ignored all but the first)
    @Test
    void statusAndCityFiltersCombine() {
        Location almaty = saveLocation("A", "Almaty");
        Location astana = saveLocation("B", "Astana");
        saveEvent(almaty, "published-almaty", BASE, EventStatus.PUBLISHED);
        saveEvent(astana, "published-astana", BASE, EventStatus.PUBLISHED);
        saveEvent(almaty, "draft-almaty", BASE, EventStatus.DRAFT);
        saveEvent(astana, "draft-astana", BASE, EventStatus.DRAFT);
        testEntityManager.flush();
        testEntityManager.clear();

        Specification<Event> spec = EventSpecifications.hasStatus(EventStatus.PUBLISHED)
                .and(EventSpecifications.inCity("Almaty"));

        assertThat(titles(spec)).containsExactly("published-almaty");
    }

    // Test 11
    @Test
    void cityFilterIgnoresCase() {
        saveEvent(saveLocation("A", "Almaty"), "in-almaty", BASE, EventStatus.DRAFT);
        saveEvent(saveLocation("B", "Astana"), "in-astana", BASE, EventStatus.DRAFT);
        testEntityManager.flush();
        testEntityManager.clear();

        assertThat(titles(EventSpecifications.inCity("almaty"))).containsExactly("in-almaty");
        assertThat(titles(EventSpecifications.inCity("ALMATY"))).containsExactly("in-almaty");
    }

    // Test 12
    @Test
    void locationFilterReturnsOnlyThatLocation() {
        Location a = saveLocation("A");
        Location b = saveLocation("B");
        saveEvent(a, "a1", BASE, EventStatus.DRAFT);
        saveEvent(a, "a2", BASE, EventStatus.DRAFT);
        saveEvent(b, "b1", BASE, EventStatus.DRAFT);
        testEntityManager.flush();
        testEntityManager.clear();

        assertThat(titles(EventSpecifications.atLocation(a.getId()))).containsExactlyInAnyOrder("a1", "a2");
    }

    // Test 13: both ends are inclusive, and each bound works on its own
    @Test
    void timeRangeIsInclusiveAndAcceptsOpenEnds() {
        Location l = saveLocation("L");
        saveEvent(l, "e0", BASE, EventStatus.DRAFT);
        saveEvent(l, "e1", BASE.plus(1, ChronoUnit.HOURS), EventStatus.DRAFT);
        saveEvent(l, "e2", BASE.plus(2, ChronoUnit.HOURS), EventStatus.DRAFT);
        saveEvent(l, "e3", BASE.plus(3, ChronoUnit.HOURS), EventStatus.DRAFT);
        testEntityManager.flush();
        testEntityManager.clear();

        Instant plus1 = BASE.plus(1, ChronoUnit.HOURS);
        Instant plus2 = BASE.plus(2, ChronoUnit.HOURS);

        assertThat(titles(EventSpecifications.startsFrom(plus1).and(EventSpecifications.startsUntil(plus2))))
                .containsExactlyInAnyOrder("e1", "e2");
        assertThat(titles(EventSpecifications.startsFrom(plus1))).containsExactlyInAnyOrder("e1", "e2", "e3");
        assertThat(titles(EventSpecifications.startsUntil(plus2))).containsExactlyInAnyOrder("e0", "e1", "e2");
    }

    // Test 14: a filter that is null restricts nothing
    @Test
    void nullFiltersReturnEverything() {
        Location l = saveLocation("L");
        saveEvent(l, "e0", BASE, EventStatus.DRAFT);
        saveEvent(l, "e1", BASE, EventStatus.PUBLISHED);
        testEntityManager.flush();
        testEntityManager.clear();

        Specification<Event> spec = EventSpecifications.hasStatus(null)
                .and(EventSpecifications.inCity(null))
                .and(EventSpecifications.atLocation(null))
                .and(EventSpecifications.startsFrom(null))
                .and(EventSpecifications.startsUntil(null));

        assertThat(titles(spec)).containsExactlyInAnyOrder("e0", "e1");
    }

    // ---- capacity rule: is there an ACTIVE event at the location bigger than the new capacity? ----
    // (saveEvent always creates events with maxParticipants = 100)

    // Test 15
    @Test
    void activeLargerEventBlocksLoweringCapacity() {
        Location l = saveLocation("L");
        saveEvent(l, "published", BASE, EventStatus.PUBLISHED);
        testEntityManager.flush();
        testEntityManager.clear();

        assertThat(eventRepository.existsByLocationIdAndStatusInAndMaxParticipantsGreaterThan(
                l.getId(), EventStatus.ACTIVE_STATUSES, 50)).isTrue();
    }

    // Test 16: "greater than", not "greater or equal": an event of exactly the new capacity still fits
    @Test
    void eventExactlyAsBigAsNewCapacityDoesNotBlock() {
        Location l = saveLocation("L");
        saveEvent(l, "draft", BASE, EventStatus.DRAFT);
        testEntityManager.flush();
        testEntityManager.clear();

        assertThat(eventRepository.existsByLocationIdAndStatusInAndMaxParticipantsGreaterThan(
                l.getId(), EventStatus.ACTIVE_STATUSES, 100)).isFalse();
        assertThat(eventRepository.existsByLocationIdAndStatusInAndMaxParticipantsGreaterThan(
                l.getId(), EventStatus.ACTIVE_STATUSES, 99)).isTrue();
    }

    // Test 17: history does not block
    @Test
    void cancelledAndCompletedEventsDoNotBlockLoweringCapacity() {
        Location l = saveLocation("L");
        saveEvent(l, "cancelled", BASE, EventStatus.CANCELLED);
        saveEvent(l, "completed", BASE, EventStatus.COMPLETED);
        testEntityManager.flush();
        testEntityManager.clear();

        assertThat(eventRepository.existsByLocationIdAndStatusInAndMaxParticipantsGreaterThan(
                l.getId(), EventStatus.ACTIVE_STATUSES, 50)).isFalse();
    }

    // Test 18: events of another location do not count
    @Test
    void activeEventOfAnotherLocationDoesNotBlock() {
        Location mine = saveLocation("Mine");
        Location other = saveLocation("Other");
        saveEvent(other, "big", BASE, EventStatus.PUBLISHED);
        testEntityManager.flush();
        testEntityManager.clear();

        assertThat(eventRepository.existsByLocationIdAndStatusInAndMaxParticipantsGreaterThan(
                mine.getId(), EventStatus.ACTIVE_STATUSES, 50)).isFalse();
    }
}
