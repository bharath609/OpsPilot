package com.opspilot.identity.api;

import java.util.Map;
import java.util.Set;

/** Fine-grained permissions granted to each role. ADMIN implicitly holds all. */
public final class Permissions {

    private Permissions() {
    }

    public static final Map<String, Set<String>> BY_ROLE = Map.of(
            "EMPLOYEE", Set.of(
                    "ticket:create", "ticket:read", "ticket:comment",
                    "catalog:read", "knowledge:read"),
            "AGENT", Set.of(
                    "ticket:read", "ticket:assign", "ticket:transition", "ticket:comment-internal",
                    "catalog:read", "knowledge:read", "knowledge:write",
                    "asset:read", "asset:write",
                    "change:read", "change:create",
                    "report:read"),
            "LEAD", Set.of(
                    "ticket:read", "ticket:assign", "ticket:reassign", "ticket:transition",
                    "ticket:comment-internal", "ticket:major-incident",
                    "catalog:manage", "knowledge:read", "knowledge:write", "knowledge:publish",
                    "asset:read", "asset:write",
                    "change:read", "change:create", "change:approve",
                    "report:read", "audit:read", "user:read", "team:manage", "sla:manage"),
            "APPROVER", Set.of(
                    "ticket:read", "change:read", "change:approve", "knowledge:read"),
            "ADMIN", Set.of("*")
    );

    public static Set<String> forRoles(Set<String> roles) {
        java.util.LinkedHashSet<String> permissions = new java.util.LinkedHashSet<>();
        for (String role : roles) {
            permissions.addAll(BY_ROLE.getOrDefault(role, Set.of()));
        }
        return permissions;
    }
}
