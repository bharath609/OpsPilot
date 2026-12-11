package com.opspilot.identity.repo;

import com.opspilot.identity.domain.OidcExchangeCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface OidcExchangeCodeRepository extends JpaRepository<OidcExchangeCode, UUID> {

    Optional<OidcExchangeCode> findByCodeHash(String codeHash);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update OidcExchangeCode c set c.consumedAt = :now "
            + "where c.codeHash = :hash and c.consumedAt is null and c.expiresAt > :now")
    int consume(@Param("hash") String codeHash, @Param("now") Instant now);

    @Modifying
    @Query("delete from OidcExchangeCode c where c.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") Instant before);
}
