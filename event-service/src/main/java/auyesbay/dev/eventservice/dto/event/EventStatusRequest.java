package auyesbay.dev.eventservice.dto.event;

import auyesbay.dev.eventservice.domain.EventStatus;
import jakarta.validation.constraints.NotNull;

public record EventStatusRequest(
        @NotNull
        EventStatus status
) {
}
