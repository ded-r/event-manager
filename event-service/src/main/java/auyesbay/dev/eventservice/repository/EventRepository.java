package auyesbay.dev.eventservice.repository;

import auyesbay.dev.eventservice.domain.EventStatus;
import auyesbay.dev.eventservice.entity.Event;
import org.jspecify.annotations.NonNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.Collection;

@Repository
public interface EventRepository extends JpaRepository<Event, Long>, JpaSpecificationExecutor<Event> {
    @Override
    @EntityGraph(attributePaths = "location")
    Page<Event> findAll(@NonNull Specification<Event> spec, @NonNull Pageable pageable);

    boolean existsByLocationIdAndStatusInAndMaxParticipantsGreaterThan(
            Long locationId, Collection<EventStatus> statuses, Integer capacity);

    boolean existsByLocationId(Long locationId);
}
