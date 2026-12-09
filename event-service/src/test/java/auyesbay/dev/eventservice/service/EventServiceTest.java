package auyesbay.dev.eventservice.service;

import auyesbay.dev.eventservice.domain.EventStatus;
import auyesbay.dev.eventservice.dto.event.EventCreateRequest;
import auyesbay.dev.eventservice.dto.event.EventResponse;
import auyesbay.dev.eventservice.dto.event.EventUpdateRequest;
import auyesbay.dev.eventservice.entity.Event;
import auyesbay.dev.eventservice.entity.Location;
import auyesbay.dev.eventservice.exception.BusinessRuleException;
import auyesbay.dev.eventservice.exception.ConflictException;
import auyesbay.dev.eventservice.exception.ResourceNotFoundException;
import auyesbay.dev.eventservice.mapper.EventMapper;
import auyesbay.dev.eventservice.repository.EventRepository;
import auyesbay.dev.eventservice.repository.LocationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class EventServiceTest {

    private static final Instant BASE = Instant.parse("2026-12-01T10:00:00Z");
    private static final Long CURRENT_VERSION = 1L;

    @Mock
    private EventRepository eventRepository;

    @Mock
    private LocationRepository locationRepository;

    @Mock
    private EventMapper eventMapper;

    @InjectMocks
    private EventService eventService;

    private Location location(Long id, int capacity) {
        Location location = new Location();
        location.setName("Location " + id);
        location.setAddress("Address");
        location.setCity("City");
        location.setCountry("KZ");
        location.setCapacity(capacity);
        ReflectionTestUtils.setField(location, "id", id);
        return location;
    }

    private Event event(Long id, Location location, EventStatus status) {
        Event event = new Event();
        event.setTitle("Title");
        event.setDescription("Description");
        event.setLocation(location);
        event.setStartTime(BASE);
        event.setEndTime(BASE.plus(1, ChronoUnit.HOURS));
        event.setMaxParticipants(50);
        event.setStatus(status);
        ReflectionTestUtils.setField(event, "id", id);
        ReflectionTestUtils.setField(event, "version", CURRENT_VERSION);
        return event;
    }

    private EventResponse response() {
        return new EventResponse(1L, "Title", "Description", null, BASE, BASE.plus(1, ChronoUnit.HOURS),
                50, EventStatus.DRAFT, null, null, 0L);
    }

    private EventCreateRequest createRequest(Long locationId, int maxParticipants) {
        return new EventCreateRequest("Title", "Description", locationId, BASE, BASE.plus(1, ChronoUnit.HOURS),
                maxParticipants);
    }

    private EventUpdateRequest updateRequest(Long locationId, int maxParticipants, Long version) {
        return new EventUpdateRequest("New title", "New description", locationId, BASE,
                BASE.plus(2, ChronoUnit.HOURS), maxParticipants, version);
    }

    // Test 1
    @Test
    void createSetsLocationAndDraftStatus() {
        Location location = location(1L, 100);
        EventCreateRequest request = createRequest(1L, 50);
        Event mapped = new Event();
        when(locationRepository.findById(1L)).thenReturn(Optional.of(location));
        when(eventMapper.toEntity(request)).thenReturn(mapped);
        when(eventRepository.save(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(eventMapper.toResponse(any(Event.class))).thenReturn(response());

        EventResponse result = eventService.createEvent(request);

        assertThat(result).isNotNull();
        assertThat(mapped.getLocation()).isSameAs(location);
        assertThat(mapped.getStatus()).isEqualTo(EventStatus.DRAFT);
        verify(eventRepository).save(mapped);
    }

    // Test 2
    @Test
    void createThrowsWhenLocationMissing() {
        when(locationRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> eventService.createEvent(createRequest(99L, 50)))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(eventRepository, never()).save(any(Event.class));
    }

    // Test 3
    @Test
    void createRejectsMoreParticipantsThanCapacity() {
        when(locationRepository.findById(1L)).thenReturn(Optional.of(location(1L, 100)));

        assertThatThrownBy(() -> eventService.createEvent(createRequest(1L, 101)))
                .isInstanceOf(BusinessRuleException.class);

        verify(eventRepository, never()).save(any(Event.class));
    }

    // Test 4
    @Test
    void createAllowsParticipantsEqualToCapacity() {
        EventCreateRequest request = createRequest(1L, 100);
        when(locationRepository.findById(1L)).thenReturn(Optional.of(location(1L, 100)));
        when(eventMapper.toEntity(request)).thenReturn(new Event());
        when(eventRepository.save(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(eventMapper.toResponse(any(Event.class))).thenReturn(response());

        assertThatCode(() -> eventService.createEvent(request)).doesNotThrowAnyException();
    }

    // Test 5
    @Test
    void getByIdReturnsResponse() {
        Event event = event(1L, location(1L, 100), EventStatus.DRAFT);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));
        when(eventMapper.toResponse(event)).thenReturn(response());

        assertThat(eventService.getById(1L)).isNotNull();
    }

    // Test 6
    @Test
    void getByIdThrowsWhenMissing() {
        when(eventRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> eventService.getById(99L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // Test 7
    @Test
    void updateAppliesRequestAndMovesToNewLocation() {
        Event event = event(1L, location(1L, 100), EventStatus.DRAFT);
        Location newLocation = location(2L, 100);
        EventUpdateRequest request = updateRequest(2L, 50, CURRENT_VERSION);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));
        when(locationRepository.findById(2L)).thenReturn(Optional.of(newLocation));
        when(eventMapper.toResponse(event)).thenReturn(response());

        eventService.update(1L, request);

        verify(eventMapper).updateEntity(request, event);
        assertThat(event.getLocation()).isSameAs(newLocation);
    }

    // Test 7b: the flush must happen before mapping, otherwise the response carries the old version/updatedAt
    @Test
    void updateFlushesBeforeMappingTheResponse() {
        Event event = event(1L, location(1L, 100), EventStatus.DRAFT);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));
        when(locationRepository.findById(1L)).thenReturn(Optional.of(location(1L, 100)));
        when(eventMapper.toResponse(event)).thenReturn(response());

        eventService.update(1L, updateRequest(1L, 50, CURRENT_VERSION));

        InOrder inOrder = inOrder(eventRepository, eventMapper);
        inOrder.verify(eventRepository).flush();
        inOrder.verify(eventMapper).toResponse(event);
    }

    // Test 8
    @Test
    void updateRejectsMoreParticipantsThanNewCapacity() {
        Event event = event(1L, location(1L, 100), EventStatus.DRAFT);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));
        when(locationRepository.findById(2L)).thenReturn(Optional.of(location(2L, 40)));

        assertThatThrownBy(() -> eventService.update(1L, updateRequest(2L, 50, CURRENT_VERSION)))
                .isInstanceOf(BusinessRuleException.class);

        verify(eventMapper, never()).updateEntity(any(EventUpdateRequest.class), any(Event.class));
    }

    // Test 9
    @Test
    void updateThrowsWhenEventMissing() {
        when(eventRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> eventService.update(99L, updateRequest(1L, 50, CURRENT_VERSION)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // Test 9b: a stale version is a 409, and it is checked before anything else is touched
    @Test
    void updateRejectsStaleVersion() {
        Event event = event(1L, location(1L, 100), EventStatus.DRAFT);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> eventService.update(1L, updateRequest(2L, 50, CURRENT_VERSION - 1)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        verifyNoInteractions(locationRepository);
        verify(eventMapper, never()).updateEntity(any(EventUpdateRequest.class), any(Event.class));
        assertThat(event.getTitle()).isEqualTo("Title");
    }

    // Test 10
    @Test
    void changeStatusAppliesAllowedTransition() {
        Event event = event(1L, location(1L, 100), EventStatus.DRAFT);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));
        when(eventMapper.toResponse(event)).thenReturn(response());

        eventService.changeStatus(1L, EventStatus.PUBLISHED);

        assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
    }

    // Test 10b: same reason as 7b
    @Test
    void changeStatusFlushesBeforeMappingTheResponse() {
        Event event = event(1L, location(1L, 100), EventStatus.DRAFT);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));
        when(eventMapper.toResponse(event)).thenReturn(response());

        eventService.changeStatus(1L, EventStatus.PUBLISHED);

        InOrder inOrder = inOrder(eventRepository, eventMapper);
        inOrder.verify(eventRepository).flush();
        inOrder.verify(eventMapper).toResponse(event);
    }

    // Test 11
    @Test
    void changeStatusRejectsForbiddenTransition() {
        Event event = event(1L, location(1L, 100), EventStatus.DRAFT);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> eventService.changeStatus(1L, EventStatus.COMPLETED))
                .isInstanceOf(ConflictException.class);

        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
    }

    // Test 11b
    @Test
    void changeStatusThrowsWhenMissing() {
        when(eventRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> eventService.changeStatus(99L, EventStatus.PUBLISHED))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // Test 12
    @Test
    void deleteThrowsWhenMissing() {
        when(eventRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> eventService.delete(99L))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(eventRepository, never()).delete(any(Event.class));
    }

    // Test 13
    @Test
    void deleteRemovesExistingEvent() {
        Event event = event(1L, location(1L, 100), EventStatus.DRAFT);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));

        eventService.delete(1L);

        verify(eventRepository).delete(event);
    }

    // Test 13b: only DRAFT events can be deleted
    @Test
    void deleteRejectsNonDraftEvent() {
        Event event = event(1L, location(1L, 100), EventStatus.PUBLISHED);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> eventService.delete(1L))
                .isInstanceOf(ConflictException.class);

        verify(eventRepository, never()).delete(any(Event.class));
    }

    // The combination logic of the filters is tested against a real database in EventRepositoryTest.
    // A Mockito test cannot look inside a Specification lambda, so here we only test what the service adds:
    // input normalization, validation and mapping.

    // Test 14
    @Test
    @SuppressWarnings("unchecked")
    void listMapsRepositoryPageToResponses() {
        Pageable pageable = PageRequest.of(0, 10);
        Event event = event(1L, location(1L, 100), EventStatus.PUBLISHED);
        when(eventRepository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(event), pageable, 1));
        when(eventMapper.toResponse(event)).thenReturn(response());

        Page<EventResponse> page = eventService.list(EventStatus.PUBLISHED, "Almaty", 5L, BASE,
                BASE.plus(1, ChronoUnit.DAYS), pageable);

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getTotalElements()).isEqualTo(1);
    }

    // Test 15
    @Test
    @SuppressWarnings("unchecked")
    void listWithoutFiltersStillQueriesTheRepository() {
        Pageable pageable = PageRequest.of(0, 10);
        when(eventRepository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        Page<EventResponse> page = eventService.list(null, null, null, null, null, pageable);

        assertThat(page.getContent()).isEmpty();
        verify(eventRepository).findAll(any(Specification.class), eq(pageable));
    }

    // Test 16: a blank city must not blow up and must not be treated as a real filter
    @Test
    @SuppressWarnings("unchecked")
    void listAcceptsBlankCity() {
        Pageable pageable = PageRequest.of(0, 10);
        when(eventRepository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        assertThatCode(() -> eventService.list(null, "   ", null, null, null, pageable))
                .doesNotThrowAnyException();
    }

    // Test 17: a half-open range is allowed
    @Test
    @SuppressWarnings("unchecked")
    void listAcceptsOnlyOneBoundOfTheTimeRange() {
        Pageable pageable = PageRequest.of(0, 10);
        when(eventRepository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        assertThatCode(() -> eventService.list(null, null, null, BASE, null, pageable))
                .doesNotThrowAnyException();
        assertThatCode(() -> eventService.list(null, null, null, null, BASE, pageable))
                .doesNotThrowAnyException();
    }

    // Test 18: from after to is a client error, and the database is never asked
    @Test
    @SuppressWarnings("unchecked")
    void listRejectsFromAfterTo() {
        Pageable pageable = PageRequest.of(0, 10);

        assertThatThrownBy(() -> eventService.list(null, null, null, BASE.plus(1, ChronoUnit.DAYS), BASE, pageable))
                .isInstanceOf(BusinessRuleException.class);

        verify(eventRepository, never()).findAll(any(Specification.class), any(Pageable.class));
    }
}
