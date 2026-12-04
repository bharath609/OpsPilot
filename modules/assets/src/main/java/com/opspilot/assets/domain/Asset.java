package com.opspilot.assets.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "asset", uniqueConstraints = {
        @UniqueConstraint(name = "uk_asset_tag", columnNames = {"tenant_id", "tag"})
})
public class Asset {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 80)
    private String tag;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "model_id")
    private UUID modelId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AssetStatus status;

    @Column(name = "owner_id")
    private UUID ownerId;

    @Column(length = 160)
    private String location;

    @Column(name = "purchased_at")
    private LocalDate purchasedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected Asset() {
    }

    public Asset(UUID tenantId, String tag, String name, UUID modelId, AssetStatus status, UUID ownerId,
                 String location, LocalDate purchasedAt) {
        this.tenantId = tenantId;
        this.tag = tag;
        this.name = name;
        this.modelId = modelId;
        this.status = status;
        this.ownerId = ownerId;
        this.location = location;
        this.purchasedAt = purchasedAt;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getTag() {
        return tag;
    }

    public String getName() {
        return name;
    }

    public UUID getModelId() {
        return modelId;
    }

    public AssetStatus getStatus() {
        return status;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public String getLocation() {
        return location;
    }

    public LocalDate getPurchasedAt() {
        return purchasedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }

    public void update(AssetStatus status, UUID ownerId, String location) {
        this.status = status;
        this.ownerId = ownerId;
        this.location = location;
        this.updatedAt = Instant.now();
    }
}
