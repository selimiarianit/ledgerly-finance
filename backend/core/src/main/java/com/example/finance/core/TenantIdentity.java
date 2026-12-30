package com.example.finance.core;

import java.util.UUID;

public record TenantIdentity(UUID tenantId, UUID userId, String email, String role) {
}
