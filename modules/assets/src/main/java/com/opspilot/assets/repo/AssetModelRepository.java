package com.opspilot.assets.repo;

import com.opspilot.assets.domain.AssetModel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssetModelRepository extends JpaRepository<AssetModel, UUID> {

    List<AssetModel> findByTenantIdOrderByNameAsc(UUID tenantId);

    Optional<AssetModel> findByTenantIdAndId(UUID tenantId, UUID id);

    boolean existsByTenantIdAndName(UUID tenantId, String name);
}
