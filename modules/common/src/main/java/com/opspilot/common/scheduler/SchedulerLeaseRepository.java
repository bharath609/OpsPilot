package com.opspilot.common.scheduler;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface SchedulerLeaseRepository extends JpaRepository<SchedulerLease, String> {

    /**
     * Atomically takes or renews the lease. The condition is evaluated by the
     * database, so two replicas racing for an expired lease cannot both win.
     *
     * @return 1 when this owner now holds the lease, 0 when another live owner does
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update SchedulerLease l
               set l.owner = :owner,
                   l.lockedUntil = :lockedUntil
             where l.name = :name
               and (l.lockedUntil <= :now or l.owner = :owner)
            """)
    int acquire(@Param("name") String name,
                @Param("owner") String owner,
                @Param("now") Instant now,
                @Param("lockedUntil") Instant lockedUntil);
}
