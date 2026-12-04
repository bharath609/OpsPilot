package com.opspilot.ticketing.repo;

import com.opspilot.ticketing.domain.TicketSequence;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface TicketSequenceRepository extends JpaRepository<TicketSequence, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TicketSequence s where s.tenantId = :tenantId")
    Optional<TicketSequence> lockByTenantId(@Param("tenantId") UUID tenantId);
}
