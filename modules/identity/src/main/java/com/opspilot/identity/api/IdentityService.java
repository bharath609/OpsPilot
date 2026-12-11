package com.opspilot.identity.api;

import com.opspilot.common.error.ApiException;
import com.opspilot.identity.domain.AppUser;
import com.opspilot.identity.domain.Role;
import com.opspilot.identity.repo.AppUserRepository;
import com.opspilot.identity.repo.RoleRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class IdentityService implements IdentityApi {

    private final AppUserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder passwordEncoder;

    public IdentityService(AppUserRepository users, RoleRepository roles, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.roles = roles;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserView> findUser(UUID tenantId, UUID userId) {
        return users.findByTenantIdAndId(tenantId, userId).map(this::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public UserView requireUser(UUID tenantId, UUID userId) {
        return findUser(tenantId, userId)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    @Override
    @Transactional(readOnly = true)
    public UserView requireByEmail(UUID tenantId, String email) {
        return users.findByTenantIdAndEmailIgnoreCase(tenantId, email)
                .map(this::toView)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UserView> listUsers(UUID tenantId) {
        return users.findByTenantIdOrderByDisplayNameAsc(tenantId).stream().map(this::toView).toList();
    }

    @Override
    public UserView createUser(UUID tenantId, String email, String displayName, String rawPassword,
                               Set<String> roleCodes) {
        Set<Role> resolved = new LinkedHashSet<>();
        for (String code : roleCodes) {
            resolved.add(roles.findByCode(code)
                    .orElseThrow(() -> ApiException.badRequest("Unknown role: " + code)));
        }
        AppUser user = new AppUser(tenantId, email, displayName, passwordEncoder.encode(rawPassword), resolved);
        return toView(users.save(user));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasRole(UUID tenantId, UUID userId, String roleCode) {
        return users.findByTenantIdAndId(tenantId, userId)
                .map(user -> user.getRoles().stream().anyMatch(role -> role.getCode().equals(roleCode)))
                .orElse(false);
    }

    public Role ensureRole(String code, String name) {
        return roles.findByCode(code).orElseGet(() -> roles.save(new Role(code, name)));
    }

    public boolean roleExists(String code) {
        return roles.findByCode(code).isPresent();
    }

    public AppUser requireEntity(UUID tenantId, String email) {
        return users.findByTenantIdAndEmailIgnoreCase(tenantId, email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    public void changePassword(UUID tenantId, String email, String rawPassword) {
        AppUser user = requireEntity(tenantId, email);
        user.updatePassword(passwordEncoder.encode(rawPassword));
    }

    private UserView toView(AppUser user) {
        Set<String> roleCodes = new LinkedHashSet<>();
        user.getRoles().forEach(role -> roleCodes.add(role.getCode()));
        return new UserView(user.getId(), user.getTenantId(), user.getEmail(), user.getDisplayName(),
                user.getStatus(), roleCodes, user.isMfaEnabled());
    }
}
