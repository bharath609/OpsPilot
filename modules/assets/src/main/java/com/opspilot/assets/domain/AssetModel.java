package com.opspilot.assets.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "asset_model", uniqueConstraints = {
        @UniqueConstraint(name = "uk_asset_model_name", columnNames = {"tenant_id", "name"})
})
public class AssetModel {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(nullable = false, length = 120)
    private String vendor;

    @Column(nullable = false, length = 80)
    private String category;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AssetModel() {
    }

    public AssetModel(UUID tenantId, String name, String vendor, String category) {
        this.tenantId = tenantId;
        this.name = name;
        this.vendor = vendor;
        this.category = category;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public String getVendor() {
        return vendor;
    }

    public String getCategory() {
        return category;
    }
}
