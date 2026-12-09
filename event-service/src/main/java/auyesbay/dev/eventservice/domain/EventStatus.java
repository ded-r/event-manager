package auyesbay.dev.eventservice.domain;

import java.util.EnumSet;
import java.util.Set;

public enum EventStatus {
    DRAFT,
    PUBLISHED,
    CANCELLED,
    COMPLETED;

    public static final Set<EventStatus> ACTIVE_STATUSES = EnumSet.of(DRAFT, PUBLISHED);

    public boolean canTransitionTo(EventStatus next) {
        return switch (this) {
            case DRAFT -> next == PUBLISHED || next == CANCELLED;
            case PUBLISHED -> next == COMPLETED || next == CANCELLED;
            case CANCELLED -> false; // Из отмененного нельзя никуда перейти
            case COMPLETED -> false; // Из успешного нельзя никуда перейти
        };
    }
}
