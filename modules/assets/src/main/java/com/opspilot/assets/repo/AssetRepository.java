package com.opspilot.assets.repo;

import com.opspilot.assets.domain.Asset;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssetRepository extends JpaRepository<Asset, UUID> {

    List<Asset> findByTenantIdOrderByTagAsc(UUID tenantId);

    Optional<Asset> findByTenantIdAndId(UUID tenantId, UUID id);

    boolean existsByTenantIdAndTag(UUID tenantId, String tag);

    long countByTenantId(UUID tenantId);
}
