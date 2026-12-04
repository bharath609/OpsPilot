package com.opspilot.ticketing.repo;

import com.opspilot.ticketing.domain.Ticket;
import com.opspilot.ticketing.domain.TicketKind;
import com.opspilot.ticketing.domain.TicketPriority;
import com.opspilot.ticketing.domain.TicketStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketRepository extends JpaRepository<Ticket, UUID> {

    Optional<Ticket> findByTenantIdAndId(UUID tenantId, UUID id);

    @Query("""
            select t from Ticket t
            where t.tenantId = :tenantId
              and (:status is null or t.status = :status)
              and (:kind is null or t.kind = :kind)
              and (:priority is null or t.priority = :priority)
              and (:assigneeId is null or t.assigneeId = :assigneeId)
              and (:teamId is null or t.teamId = :teamId)
              and (:requesterId is null or t.requesterId = :requesterId)
              and (:before is null or t.updatedAt < :before)
              and (:search is null or lower(t.summary) like lower(concat('%', :search, '%')))
              and (
                   :scopeAll = true
                   or (:scopeRequester = true and t.requesterId = :userId)
                   or (:scopeAgent = true and (t.assigneeId = :userId
                        or t.teamId in :teamIds
                        or (t.assigneeId is null and t.teamId is null)))
              )
            order by t.updatedAt desc
            """)
    List<Ticket> search(@Param("tenantId") UUID tenantId,
                        @Param("status") TicketStatus status,
                        @Param("kind") TicketKind kind,
                        @Param("priority") TicketPriority priority,
                        @Param("assigneeId") UUID assigneeId,
                        @Param("teamId") UUID teamId,
                        @Param("requesterId") UUID requesterId,
                        @Param("before") Instant before,
                        @Param("search") String search,
                        @Param("scopeAll") boolean scopeAll,
                        @Param("scopeRequester") boolean scopeRequester,
                        @Param("scopeAgent") boolean scopeAgent,
                        @Param("userId") UUID userId,
                        @Param("teamIds") Collection<UUID> teamIds,
                        Pageable pageable);

    long countByTenantIdAndStatusIn(UUID tenantId, Collection<TicketStatus> statuses);

    long countByTenantIdAndAssigneeIdIsNullAndStatusIn(UUID tenantId, Collection<TicketStatus> statuses);

    long countByTenantIdAndMajorIncidentTrue(UUID tenantId);

    List<Ticket> findByTenantIdAndResolvedAtIsNotNull(UUID tenantId);

    List<Ticket> findTop10ByTenantIdOrderByUpdatedAtDesc(UUID tenantId);

    @Query("select t.status, count(t) from Ticket t where t.tenantId = :tenantId group by t.status")
    List<Object[]> countGroupedByStatus(@Param("tenantId") UUID tenantId);

    @Query("select t.priority, count(t) from Ticket t where t.tenantId = :tenantId group by t.priority")
    List<Object[]> countGroupedByPriority(@Param("tenantId") UUID tenantId);
}
