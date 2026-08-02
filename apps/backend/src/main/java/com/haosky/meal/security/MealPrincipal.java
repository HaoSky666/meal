package com.haosky.meal.security;

import java.util.List;
import java.util.UUID;

public record MealPrincipal(UUID userId, UUID tenantId, String name, String userType, List<String> permissions, List<UUID> storeIds) {
    public boolean has(String permission) { return permissions.contains(permission); }
}
