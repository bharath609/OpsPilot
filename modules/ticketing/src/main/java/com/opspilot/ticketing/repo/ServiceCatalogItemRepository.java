package com.opspilot.ticketing.repo;

import com.opspilot.ticketing.domain.ServiceCatalogItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ServiceCatalogItemRepository extends JpaRepository<ServiceCatalogItem, UUID> {

    List<ServiceCatalogItem> findByTenantIdAndActiveTrueOrderByCategoryAscNameAsc(UUID tenantId);

    List<ServiceCatalogItem> findByTenantIdOrderByCategoryAscNameAsc(UUID tenantId);

    Optional<ServiceCatalogItem> findByTenantIdAndIdAndActiveTrue(UUID tenantId, UUID id);

    boolean existsByTenantIdAndCode(UUID tenantId, String code);
}
