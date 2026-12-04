package com.opspilot.assets.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class AssetDtos {

    private AssetDtos() {
    }

    public record AssetView(UUID id, String tag, String name, UUID modelId, String modelName,
                            String status, UUID ownerId, String ownerName, String location,
                            LocalDate purchasedAt, Instant updatedAt, long version) {
    }

    public record AssetCommand(String tag, String name, UUID modelId, String status, UUID ownerId,
                               String location, LocalDate purchasedAt) {
    }

    public record AssetUpdateCommand(String status, UUID ownerId, String location) {
    }

    public record ModelView(UUID id, String name, String vendor, String category) {
    }

    public record ApprovalView(UUID id, UUID approverId, String approverName, String decision,
                               String comment, Instant decidedAt) {
    }

    public record ChangeView(UUID id, long number, String title, String description, String risk,
                             String status, Instant scheduledStart, Instant scheduledEnd,
                             String implementationPlan, String rollbackPlan, UUID requesterId,
                             String requesterName, Instant createdAt, Instant updatedAt, long version,
                             List<ApprovalView> approvals) {
    }

    public record CreateChangeCommand(String title, String description, String risk,
                                      Instant scheduledStart, Instant scheduledEnd,
                                      String implementationPlan, String rollbackPlan,
                                      List<UUID> approverIds) {
    }

    public record DecisionCommand(String decision, String comment) {
    }
}
