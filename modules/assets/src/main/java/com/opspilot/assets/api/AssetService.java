package com.opspilot.assets.api;

import com.opspilot.assets.api.AssetDtos.ApprovalView;
import com.opspilot.assets.api.AssetDtos.AssetCommand;
import com.opspilot.assets.api.AssetDtos.AssetUpdateCommand;
import com.opspilot.assets.api.AssetDtos.AssetView;
import com.opspilot.assets.api.AssetDtos.ChangeView;
import com.opspilot.assets.api.AssetDtos.CreateChangeCommand;
import com.opspilot.assets.api.AssetDtos.DecisionCommand;
import com.opspilot.assets.api.AssetDtos.ModelView;
import com.opspilot.assets.domain.ApprovalDecision;
import com.opspilot.assets.domain.Asset;
import com.opspilot.assets.domain.AssetModel;
import com.opspilot.assets.domain.AssetStatus;
import com.opspilot.assets.domain.ChangeApproval;
import com.opspilot.assets.domain.ChangeRequest;
import com.opspilot.assets.domain.ChangeRisk;
import com.opspilot.assets.domain.ChangeSequence;
import com.opspilot.assets.domain.ChangeStatus;
import com.opspilot.assets.repo.AssetModelRepository;
import com.opspilot.assets.repo.AssetRepository;
import com.opspilot.assets.repo.ChangeApprovalRepository;
import com.opspilot.assets.repo.ChangeRequestRepository;
import com.opspilot.assets.repo.ChangeSequenceRepository;
import com.opspilot.audit.api.AuditService;
import com.opspilot.common.error.ApiException;
import com.opspilot.common.outbox.OutboxService;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import com.opspilot.identity.api.IdentityApi;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class AssetService {

    private final AssetRepository assets;
    private final AssetModelRepository models;
    private final ChangeRequestRepository changes;
    private final ChangeApprovalRepository approvals;
    private final ChangeSequenceRepository sequences;
    private final IdentityApi identity;
    private final AuditService audit;
    private final OutboxService outbox;
    private final Clock clock;

    public AssetService(AssetRepository assets, AssetModelRepository models,
                        ChangeRequestRepository changes, ChangeApprovalRepository approvals,
                        ChangeSequenceRepository sequences, IdentityApi identity, AuditService audit,
                        OutboxService outbox, Clock clock) {
        this.assets = assets;
        this.models = models;
        this.changes = changes;
        this.approvals = approvals;
        this.sequences = sequences;
        this.identity = identity;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ //
    // Assets
    // ------------------------------------------------------------------ //

    @Transactional(readOnly = true)
    public List<AssetView> listAssets() {
        requirePermission("asset:read");
        UUID tenantId = TenantContext.require();
        Map<UUID, String> userNames = userNames(tenantId);
        Map<UUID, String> modelNames = new HashMap<>();
        models.findByTenantIdOrderByNameAsc(tenantId)
                .forEach(model -> modelNames.put(model.getId(), model.getName()));
        return assets.findByTenantIdOrderByTagAsc(tenantId).stream()
                .map(asset -> toView(asset, userNames, modelNames)).toList();
    }

    public AssetView createAsset(AssetCommand command) {
        requirePermission("asset:write");
        UUID tenantId = TenantContext.require();
        String tag = requireText(command.tag(), "tag", 2, 80).toUpperCase(Locale.ROOT);
        if (assets.existsByTenantIdAndTag(tenantId, tag)) {
            throw ApiException.conflict("Asset tag already exists");
        }
        if (command.modelId() != null) {
            models.findByTenantIdAndId(tenantId, command.modelId())
                    .orElseThrow(() -> ApiException.badRequest("Unknown asset model"));
        }
        if (command.ownerId() != null) {
            identity.requireUser(tenantId, command.ownerId());
        }
        Asset asset = new Asset(tenantId, tag, requireText(command.name(), "name", 2, 200),
                command.modelId(), parseStatus(command.status(), AssetStatus.IN_STOCK),
                command.ownerId(), command.location(), command.purchasedAt());
        assets.save(asset);
        audit.record("asset.created", "ASSET", asset.getId(), "Asset " + tag + " registered");
        outbox.publish("asset.changed", "ASSET", asset.getId(), Map.of(
                "assetId", asset.getId().toString(), "tag", tag, "change", "CREATED"));
        return toView(asset, userNames(tenantId), modelNameMap(tenantId));
    }

    public AssetView updateAsset(UUID assetId, AssetUpdateCommand command) {
        requirePermission("asset:write");
        UUID tenantId = TenantContext.require();
        Asset asset = assets.findByTenantIdAndId(tenantId, assetId)
                .orElseThrow(() -> ApiException.notFound("Asset not found"));
        if (command.ownerId() != null) {
            identity.requireUser(tenantId, command.ownerId());
        }
        asset.update(parseStatus(command.status(), asset.getStatus()), command.ownerId(), command.location());
        audit.record("asset.changed", "ASSET", asset.getId(), "Asset " + asset.getTag() + " updated");
        outbox.publish("asset.changed", "ASSET", asset.getId(), Map.of(
                "assetId", asset.getId().toString(), "tag", asset.getTag(), "change", "UPDATED"));
        return toView(asset, userNames(tenantId), modelNameMap(tenantId));
    }

    @Transactional(readOnly = true)
    public List<ModelView> listModels() {
        requirePermission("asset:read");
        UUID tenantId = TenantContext.require();
        return models.findByTenantIdOrderByNameAsc(tenantId).stream()
                .map(model -> new ModelView(model.getId(), model.getName(), model.getVendor(),
                        model.getCategory()))
                .toList();
    }

    public ModelView createModel(String name, String vendor, String category) {
        requirePermission("asset:write");
        UUID tenantId = TenantContext.require();
        String cleanName = requireText(name, "name", 2, 160);
        if (models.existsByTenantIdAndName(tenantId, cleanName)) {
            throw ApiException.conflict("Asset model already exists");
        }
        AssetModel model = models.save(new AssetModel(tenantId, cleanName,
                requireText(vendor, "vendor", 2, 120), requireText(category, "category", 2, 80)));
        audit.record("asset-model.created", "ASSET_MODEL", model.getId(), "Model " + cleanName);
        return new ModelView(model.getId(), model.getName(), model.getVendor(), model.getCategory());
    }

    // ------------------------------------------------------------------ //
    // Changes
    // ------------------------------------------------------------------ //

    @Transactional(readOnly = true)
    public List<ChangeView> listChanges() {
        requirePermission("change:read");
        UUID tenantId = TenantContext.require();
        Map<UUID, String> userNames = userNames(tenantId);
        return changes.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(change -> toView(change, tenantId, userNames)).toList();
    }

    @Transactional(readOnly = true)
    public ChangeView getChange(UUID changeId) {
        requirePermission("change:read");
        UUID tenantId = TenantContext.require();
        return toView(requireChange(tenantId, changeId), tenantId, userNames(tenantId));
    }

    public ChangeView createChange(CreateChangeCommand command) {
        requirePermission("change:create");
        UUID tenantId = TenantContext.require();
        CurrentUser user = CurrentUserContext.require();
        ChangeRisk risk = parseRisk(command.risk(), ChangeRisk.MEDIUM);
        String title = requireText(command.title(), "title", 5, 240);
        String description = requireText(command.description(), "description", 10, 8000);
        String implementation = command.implementationPlan() == null ? "" : command.implementationPlan().trim();
        String rollback = command.rollbackPlan() == null ? "" : command.rollbackPlan().trim();
        if (risk == ChangeRisk.HIGH && (implementation.isBlank() || rollback.isBlank())) {
            throw ApiException.badRequest("High-risk changes require implementation and rollback plans");
        }
        long number = nextNumber(tenantId);
        ChangeRequest change = changes.save(new ChangeRequest(tenantId, number, title, description, risk,
                command.scheduledStart(), command.scheduledEnd(), implementation, rollback, user.id()));

        if (command.approverIds() != null && !command.approverIds().isEmpty()) {
            submitInternal(change, command.approverIds(), user);
        }
        audit.record("change.created", "CHANGE", change.getId(), "Change #" + number + " created: " + title);
        return toView(change, tenantId, userNames(tenantId));
    }

    public ChangeView submitChange(UUID changeId, List<UUID> approverIds) {
        requirePermission("change:create");
        UUID tenantId = TenantContext.require();
        CurrentUser user = CurrentUserContext.require();
        ChangeRequest change = requireChange(tenantId, changeId);
        if (change.getStatus() != ChangeStatus.DRAFT) {
            throw ApiException.conflict("Only draft changes can be submitted");
        }
        submitInternal(change, approverIds, user);
        return toView(change, tenantId, userNames(tenantId));
    }

    public ChangeView decide(UUID changeId, DecisionCommand command) {
        requirePermission("change:approve");
        UUID tenantId = TenantContext.require();
        CurrentUser user = CurrentUserContext.require();
        ChangeRequest change = requireChange(tenantId, changeId);
        if (change.getStatus() != ChangeStatus.SUBMITTED) {
            throw ApiException.conflict("Change is not awaiting approval");
        }
        ApprovalDecision decision = parseDecision(command.decision());
        List<ChangeApproval> pending = approvals
                .findByTenantIdAndApproverIdAndDecision(tenantId, user.id(), ApprovalDecision.PENDING);
        ChangeApproval mine = pending.stream()
                .filter(approval -> approval.getChangeId().equals(changeId))
                .findFirst()
                .orElseThrow(() -> ApiException.forbidden("You have no pending approval on this change"));

        mine.decide(decision, command.comment(), Instant.now(clock));
        List<ChangeApproval> all = approvals.findByTenantIdAndChangeId(tenantId, changeId);
        boolean rejected = all.stream().anyMatch(a -> a.getDecision() == ApprovalDecision.REJECTED);
        boolean allApproved = all.stream().allMatch(a -> a.getDecision() == ApprovalDecision.APPROVED);
        if (rejected) {
            change.decide(false);
        } else if (allApproved) {
            change.decide(true);
            outbox.publish("change.approved", "CHANGE", change.getId(), Map.of(
                    "changeId", change.getId().toString(),
                    "number", change.getNumber()));
        }
        audit.record("approval.decided", "CHANGE", change.getId(),
                "Approval " + decision + " by " + user.displayName() + " on change #" + change.getNumber());
        outbox.publish("approval.decided", "CHANGE", change.getId(), Map.of(
                "changeId", change.getId().toString(),
                "approverId", user.id().toString(),
                "decision", decision.name()));
        return toView(change, tenantId, userNames(tenantId));
    }

    public ChangeView implement(UUID changeId) {
        requirePermission("change:create");
        UUID tenantId = TenantContext.require();
        ChangeRequest change = requireChange(tenantId, changeId);
        change.implement();
        audit.record("change.implemented", "CHANGE", change.getId(),
                "Change #" + change.getNumber() + " implemented");
        outbox.publish("change.implemented", "CHANGE", change.getId(), Map.of(
                "changeId", change.getId().toString(), "number", change.getNumber()));
        return toView(change, tenantId, userNames(tenantId));
    }

    // ------------------------------------------------------------------ //
    // Helpers
    // ------------------------------------------------------------------ //

    private void submitInternal(ChangeRequest change, List<UUID> approverIds, CurrentUser requester) {
        if (approverIds == null || approverIds.isEmpty()) {
            throw ApiException.badRequest("At least one approver is required");
        }
        UUID tenantId = change.getTenantId();
        Set<UUID> unique = new HashSet<>(approverIds);
        for (UUID approverId : unique) {
            identity.requireUser(tenantId, approverId);
            boolean canApprove = identity.hasRole(tenantId, approverId, "APPROVER")
                    || identity.hasRole(tenantId, approverId, "ADMIN");
            if (!canApprove) {
                throw ApiException.badRequest("User " + approverId + " cannot approve changes");
            }
            approvals.save(new ChangeApproval(tenantId, change.getId(), approverId));
        }
        change.submit();
        outbox.publish("approval.requested", "CHANGE", change.getId(), Map.of(
                "changeId", change.getId().toString(),
                "number", change.getNumber(),
                "requestedBy", requester.id().toString(),
                "approvers", unique.size()));
        audit.record("change.submitted", "CHANGE", change.getId(),
                "Change #" + change.getNumber() + " submitted to CAB");
    }

    private ChangeRequest requireChange(UUID tenantId, UUID changeId) {
        return changes.findByTenantIdAndId(tenantId, changeId)
                .orElseThrow(() -> ApiException.notFound("Change request not found"));
    }

    private ChangeView toView(ChangeRequest change, UUID tenantId, Map<UUID, String> userNames) {
        List<ApprovalView> approvalViews = approvals.findByTenantIdAndChangeId(tenantId, change.getId())
                .stream()
                .map(approval -> new ApprovalView(approval.getId(), approval.getApproverId(),
                        userNames.getOrDefault(approval.getApproverId(), "Unknown"),
                        approval.getDecision().name(), approval.getComment(), approval.getDecidedAt()))
                .toList();
        return new ChangeView(change.getId(), change.getNumber(), change.getTitle(), change.getDescription(),
                change.getRisk().name(), change.getStatus().name(), change.getScheduledStart(),
                change.getScheduledEnd(), change.getImplementationPlan(), change.getRollbackPlan(),
                change.getRequesterId(), userNames.getOrDefault(change.getRequesterId(), "Unknown"),
                change.getCreatedAt(), change.getUpdatedAt(), change.getVersion(), approvalViews);
    }

    private AssetView toView(Asset asset, Map<UUID, String> userNames, Map<UUID, String> modelNames) {
        return new AssetView(asset.getId(), asset.getTag(), asset.getName(), asset.getModelId(),
                asset.getModelId() == null ? null : modelNames.getOrDefault(asset.getModelId(), "Unknown"),
                asset.getStatus().name(), asset.getOwnerId(),
                asset.getOwnerId() == null ? null : userNames.getOrDefault(asset.getOwnerId(), "Unknown"),
                asset.getLocation(), asset.getPurchasedAt(), asset.getUpdatedAt(), asset.getVersion());
    }

    private Map<UUID, String> userNames(UUID tenantId) {
        Map<UUID, String> names = new HashMap<>();
        identity.listUsers(tenantId).forEach(user -> names.put(user.id(), user.displayName()));
        return names;
    }

    private Map<UUID, String> modelNameMap(UUID tenantId) {
        Map<UUID, String> names = new HashMap<>();
        models.findByTenantIdOrderByNameAsc(tenantId)
                .forEach(model -> names.put(model.getId(), model.getName()));
        return names;
    }

    private long nextNumber(UUID tenantId) {
        ChangeSequence sequence = sequences.lockByTenantId(tenantId)
                .orElseGet(() -> sequences.save(new ChangeSequence(tenantId, 2001)));
        return sequence.next();
    }

    private void requirePermission(String permission) {
        if (!CurrentUserContext.require().hasPermission(permission)) {
            throw ApiException.forbidden("Missing permission: " + permission);
        }
    }

    private AssetStatus parseStatus(String value, AssetStatus fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return AssetStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Unknown asset status: " + value);
        }
    }

    private ChangeRisk parseRisk(String value, ChangeRisk fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return ChangeRisk.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Unknown change risk: " + value);
        }
    }

    private ApprovalDecision parseDecision(String value) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest("A decision is required");
        }
        try {
            ApprovalDecision decision = ApprovalDecision.valueOf(value.trim().toUpperCase(Locale.ROOT));
            if (decision == ApprovalDecision.PENDING) {
                throw ApiException.badRequest("Decision must be APPROVED or REJECTED");
            }
            return decision;
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Unknown approval decision: " + value);
        }
    }

    private String requireText(String value, String field, int min, int max) {
        if (value == null || value.trim().length() < min) {
            throw ApiException.badRequest(field + " must be at least " + min + " characters");
        }
        String clean = value.trim();
        if (clean.length() > max) {
            throw ApiException.badRequest(field + " must be at most " + max + " characters");
        }
        return clean;
    }
}
