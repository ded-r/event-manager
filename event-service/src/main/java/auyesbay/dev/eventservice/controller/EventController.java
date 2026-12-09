package auyesbay.dev.eventservice.controller;

import auyesbay.dev.eventservice.domain.EventStatus;
import auyesbay.dev.eventservice.dto.event.EventCreateRequest;
import auyesbay.dev.eventservice.dto.event.EventResponse;
import auyesbay.dev.eventservice.dto.event.EventStatusRequest;
import auyesbay.dev.eventservice.dto.event.EventUpdateRequest;
import auyesbay.dev.eventservice.service.EventService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.time.Instant;

@Tag(name = "Events API", description = "Operations for managing events")
@RestController
@RequestMapping(value = "/api/v1/events")
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @Operation(summary = "Create event")
    @ApiResponse(responseCode = "201", description = "Event created successfully")
    @ApiResponse(responseCode = "400", description = "Invalid request payload or validation error")
    @PostMapping
    public ResponseEntity<EventResponse> createEvent(
            @RequestBody @Valid EventCreateRequest eventCreateRequest
    ) {
        EventResponse eventResponse = eventService.createEvent(eventCreateRequest);

        URI uri = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(eventResponse.id())
                .toUri();

        return ResponseEntity.created(uri).body(eventResponse);
    }

    @Operation(summary = "Get events page")
    @ApiResponse(responseCode = "200", description = "Events found")
    @GetMapping
    public ResponseEntity<Page<EventResponse>> getEvents(
            @RequestParam(required = false, name = "status") EventStatus eventStatus,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) Long locationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @ParameterObject @PageableDefault(size = 10, sort = "startTime") Pageable pageable
    ) {
        Page<EventResponse> foundEvents = eventService.list(eventStatus, city, locationId, from, to, pageable);

        return ResponseEntity.ok(foundEvents);
    }

    @Operation(summary = "Get event by id")
    @ApiResponse(responseCode = "200", description = "Event found")
    @ApiResponse(responseCode = "404", description = "Event not found")
    @GetMapping("/{id}")
    public ResponseEntity<EventResponse> getEventById(
            @PathVariable Long id
    ) {
        EventResponse foundEvent = eventService.getById(id);

        return ResponseEntity.ok(foundEvent);
    }

    @Operation(summary = "Update event with request data")
    @ApiResponse(responseCode = "200", description = "Event found")
    @ApiResponse(responseCode = "404", description = "Event not found")
    @PutMapping("/{id}")
    public ResponseEntity<EventResponse> updateEvent(
            @PathVariable Long id,
            @RequestBody @Valid EventUpdateRequest eventUpdateRequest
    ) {
        EventResponse foundEvent = eventService.update(id, eventUpdateRequest);

        return ResponseEntity.ok(foundEvent);
    }

    @Operation(summary = "Patch event")
    @ApiResponse(responseCode = "200", description = "Event status changed")
    @ApiResponse(responseCode = "404", description = "Event not found")
    @ApiResponse(responseCode = "409", description = "Illegal transition")
    @PatchMapping("/{id}/status")
    public ResponseEntity<EventResponse> patchEvent(
            @PathVariable Long id,
            @RequestBody @Valid EventStatusRequest eventStatusRequest
    ) {
        EventResponse event = eventService.changeStatus(id, eventStatusRequest.status());

        return ResponseEntity.ok(event);
    }

    @Operation(summary = "Delete or cancel event")
    @ApiResponse(responseCode = "204", description = "Event deleted")
    @ApiResponse(responseCode = "404", description = "Event not found")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteEvent(
            @PathVariable Long id
    ) {
        eventService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
