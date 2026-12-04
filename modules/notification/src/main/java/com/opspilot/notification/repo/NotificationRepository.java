package com.opspilot.notification.repo;

import com.opspilot.notification.domain.Notification;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    List<Notification> findByTenantIdAndUserIdOrderByCreatedAtDesc(UUID tenantId, UUID userId, Pageable pageable);

    long countByTenantIdAndUserIdAndReadAtIsNull(UUID tenantId, UUID userId);

    Optional<Notification> findByTenantIdAndUserIdAndId(UUID tenantId, UUID userId, UUID id);
}
