package auyesbay.dev.eventservice.specification;

import auyesbay.dev.eventservice.domain.EventStatus;
import auyesbay.dev.eventservice.entity.Event;
import lombok.experimental.UtilityClass;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.Locale;

@UtilityClass
public class EventSpecifications {
    public Specification<Event> hasStatus(EventStatus status) {
        if (status == null) return Specification.unrestricted();

        return ((root, query, criteriaBuilder) ->
                criteriaBuilder.equal(root.get("status"), status));
    }

    public Specification<Event> inCity(String city) {
        if (city == null) return Specification.unrestricted();

        return ((root, query, criteriaBuilder) ->
                criteriaBuilder.equal(
                        criteriaBuilder.lower(root.get("location").get("city")),
                        city.toLowerCase(Locale.ROOT)
                ));
    }

    public Specification<Event> atLocation(Long id) {
        if (id == null) return Specification.unrestricted();

        return ((root, query, criteriaBuilder) ->
                criteriaBuilder.equal(root.get("location").get("id"), id));
    }

    public Specification<Event> startsFrom(Instant start) {
        if (start == null) return Specification.unrestricted();

        return ((root, query, criteriaBuilder) ->
                criteriaBuilder.greaterThanOrEqualTo(root.get("startTime"), start));
    }

    public Specification<Event> startsUntil(Instant end) {
        if (end == null) return Specification.unrestricted();

        return ((root, query, criteriaBuilder) ->
                criteriaBuilder.lessThanOrEqualTo(root.get("startTime"), end));
    }
}
