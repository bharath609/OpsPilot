package com.opspilot.identity.api;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Published interface of the identity module. Other modules resolve users and
 * roles through this contract only.
 */
public interface IdentityApi {

    Optional<UserView> findUser(UUID tenantId, UUID userId);

    UserView requireUser(UUID tenantId, UUID userId);

    UserView requireByEmail(UUID tenantId, String email);

    List<UserView> listUsers(UUID tenantId);

    UserView createUser(UUID tenantId, String email, String displayName, String rawPassword, Set<String> roleCodes);

    boolean hasRole(UUID tenantId, UUID userId, String roleCode);

    record UserView(UUID id, UUID tenantId, String email, String displayName, String status,
                    Set<String> roles, boolean mfaEnabled) {
    }
}
