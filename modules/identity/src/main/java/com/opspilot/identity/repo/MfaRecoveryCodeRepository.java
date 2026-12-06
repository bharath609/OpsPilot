package com.opspilot.identity.repo;

import com.opspilot.identity.domain.MfaRecoveryCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface MfaRecoveryCodeRepository extends JpaRepository<MfaRecoveryCode, UUID> {

    List<MfaRecoveryCode> findByTenantIdAndUserIdAndUsedAtIsNull(UUID tenantId, UUID userId);

    @Modifying
    @Query("delete from MfaRecoveryCode code where code.tenantId = :tenantId and code.userId = :userId")
    int deleteForUser(@Param("tenantId") UUID tenantId, @Param("userId") UUID userId);
}
