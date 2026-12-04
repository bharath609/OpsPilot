package com.opspilot.assets.repo;

import com.opspilot.assets.domain.ChangeSequence;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ChangeSequenceRepository extends JpaRepository<ChangeSequence, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ChangeSequence s where s.tenantId = :tenantId")
    Optional<ChangeSequence> lockByTenantId(@Param("tenantId") UUID tenantId);
}
