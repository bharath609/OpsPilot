package com.opspilot.common.security;

import java.util.Set;
import java.util.UUID;

/**
 * Authenticated principal carried on every request. Roles mirror the seeded
 * RBAC catalogue; permissions are the fine-grained policies enforced by
 * service methods.
 */
public record CurrentUser(
        UUID id,
        UUID tenantId,
        String email,
        String displayName,
        Set<String> roles,
        Set<String> permissions) {

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean hasAnyRole(String... candidates) {
        for (String candidate : candidates) {
            if (roles.contains(candidate)) {
                return true;
            }
        }
        return false;
    }

    public boolean hasPermission(String permission) {
        return permissions.contains(permission) || roles.contains("ADMIN");
    }

    public boolean isAdmin() {
        return roles.contains("ADMIN");
    }
}
