package com.opspilot.common.outbox;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findByPublishedAtIsNullOrderByOccurredAtAsc(Pageable pageable);

    Optional<OutboxEvent> findFirstByPublishedAtIsNullOrderByOccurredAtAsc();

    long countByPublishedAtIsNull();
}
