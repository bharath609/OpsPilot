package com.opspilot.assets.repo;

import com.opspilot.assets.domain.ApprovalDecision;
import com.opspilot.assets.domain.ChangeApproval;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ChangeApprovalRepository extends JpaRepository<ChangeApproval, UUID> {

    List<ChangeApproval> findByTenantIdAndChangeId(UUID tenantId, UUID changeId);

    List<ChangeApproval> findByTenantIdAndApproverIdAndDecision(UUID tenantId, UUID approverId,
                                                                ApprovalDecision decision);
}
