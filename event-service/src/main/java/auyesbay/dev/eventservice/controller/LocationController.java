package auyesbay.dev.eventservice.controller;

import auyesbay.dev.eventservice.dto.location.LocationCreateRequest;
import auyesbay.dev.eventservice.dto.location.LocationResponse;
import auyesbay.dev.eventservice.dto.location.LocationUpdateRequest;
import auyesbay.dev.eventservice.service.LocationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

@RestController
@RequestMapping(value = "/api/v1/locations")
@Tag(name = "Locations API", description = "Operations for managing locations")
public class LocationController {

    private final LocationService locationService;

    public LocationController(LocationService locationService) {
        this.locationService = locationService;
    }

    @Operation(summary = "Get location by id")
    @ApiResponse(responseCode = "200", description = "Location found")
    @ApiResponse(responseCode = "404", description = "Location not found")
    @GetMapping("/{id}")
    public ResponseEntity<LocationResponse> getLocation(
            @PathVariable Long id
    ) {
        LocationResponse locationResponse = locationService.getById(id);

        return ResponseEntity.ok(locationResponse);
    }

    @Operation(summary = "Get locations page")
    @ApiResponse(responseCode = "200", description = "Locations found")
    @ApiResponse(responseCode = "404", description = "Locations not found")
    @GetMapping
    public ResponseEntity<Page<LocationResponse>> getLocations(
            @ParameterObject @PageableDefault(page = 0, size = 10, sort = "id", direction = Sort.Direction.ASC) Pageable pageable
    ) {
        Page<LocationResponse> locationResponsePage = locationService.list(pageable);

        return ResponseEntity.ok(locationResponsePage);
    }

    @Operation(summary = "Create location")
    @ApiResponse(responseCode = "201", description = "Location created successfully")
    @ApiResponse(responseCode = "400", description = "Invalid request payload or validation error")
    @ApiResponse(responseCode = "409", description = "Location already exists")
    @PostMapping
    public ResponseEntity<LocationResponse> createLocation(
            @RequestBody @Valid LocationCreateRequest locationCreateRequest
    ) {
        LocationResponse locationResponse = locationService.create(locationCreateRequest);

        URI uri = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(locationResponse.id())
                .toUri();

        return ResponseEntity.created(uri).body(locationResponse);
    }

    @Operation(summary = "Update location with request data")
    @ApiResponse(responseCode = "200", description = "Location found")
    @ApiResponse(responseCode = "404", description = "Location not found")
    @PutMapping("/{id}")
    public ResponseEntity<LocationResponse> updateLocation(
            @PathVariable Long id,
            @RequestBody @Valid LocationUpdateRequest locationUpdateRequest
    ) {
        LocationResponse updatedLocation = locationService.update(id, locationUpdateRequest);

        return ResponseEntity.ok(updatedLocation);
    }

    @Operation(summary = "Delete location")
    @ApiResponse(responseCode = "204", description = "Location deleted")
    @ApiResponse(responseCode = "404", description = "Location not found")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteLocation(
            @PathVariable Long id
    ) {
        locationService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
