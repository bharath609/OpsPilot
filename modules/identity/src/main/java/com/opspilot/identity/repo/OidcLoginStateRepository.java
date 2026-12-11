package com.opspilot.identity.repo;

import com.opspilot.identity.domain.OidcLoginState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface OidcLoginStateRepository extends JpaRepository<OidcLoginState, UUID> {

    Optional<OidcLoginState> findByStateHash(String stateHash);

    /**
     * Atomically consumes the state. A zero result means the state was already
     * used, expired, or never existed, which covers replay and racing callbacks.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update OidcLoginState s set s.consumedAt = :now "
            + "where s.stateHash = :hash and s.consumedAt is null and s.expiresAt > :now")
    int consume(@Param("hash") String stateHash, @Param("now") Instant now);

    @Modifying
    @Query("delete from OidcLoginState s where s.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") Instant before);
}
