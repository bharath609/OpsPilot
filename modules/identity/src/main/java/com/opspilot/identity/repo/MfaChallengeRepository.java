package com.opspilot.identity.repo;

import com.opspilot.identity.domain.MfaChallenge;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface MfaChallengeRepository extends JpaRepository<MfaChallenge, UUID> {

    Optional<MfaChallenge> findByTokenHash(String tokenHash);

    @Modifying
    @Query("delete from MfaChallenge challenge where challenge.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") Instant cutoff);

    @Modifying
    @Query("delete from MfaChallenge challenge where challenge.tenantId = :tenantId and challenge.userId = :userId")
    int deleteForUser(@Param("tenantId") UUID tenantId, @Param("userId") UUID userId);
}
