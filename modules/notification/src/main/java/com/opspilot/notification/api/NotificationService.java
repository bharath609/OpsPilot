package com.opspilot.notification.api;

import com.opspilot.common.error.ApiException;
import com.opspilot.notification.domain.Notification;
import com.opspilot.notification.repo.NotificationRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class NotificationService {

    private final NotificationRepository notifications;
    private final Clock clock;

    public NotificationService(NotificationRepository notifications, Clock clock) {
        this.notifications = notifications;
        this.clock = clock;
    }

    public void notify(UUID tenantId, UUID userId, String kind, String title, String body, String linkUrl) {
        notifications.save(new Notification(tenantId, userId, kind, title, body, linkUrl, clock.instant()));
    }

    @Transactional(readOnly = true)
    public List<NotificationView> list(UUID tenantId, UUID userId, int limit) {
        return notifications.findByTenantIdAndUserIdOrderByCreatedAtDesc(tenantId, userId,
                        PageRequest.of(0, Math.max(1, Math.min(limit, 100))))
                .stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID tenantId, UUID userId) {
        return notifications.countByTenantIdAndUserIdAndReadAtIsNull(tenantId, userId);
    }

    public void markRead(UUID tenantId, UUID userId, UUID notificationId) {
        Notification notification = notifications.findByTenantIdAndUserIdAndId(tenantId, userId, notificationId)
                .orElseThrow(() -> ApiException.notFound("Notification not found"));
        if (notification.getReadAt() == null) {
            notification.markRead(Instant.now());
        }
    }

    private NotificationView toView(Notification notification) {
        return new NotificationView(notification.getId(), notification.getKind(), notification.getTitle(),
                notification.getBody(), notification.getLinkUrl(), notification.getReadAt() != null,
                notification.getCreatedAt());
    }

    public record NotificationView(UUID id, String kind, String title, String body, String linkUrl,
                                   boolean read, Instant createdAt) {
    }
}
