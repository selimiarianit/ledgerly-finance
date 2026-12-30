package com.example.finance.core;

public final class TenantContext {
    private static final ThreadLocal<TenantIdentity> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static TenantIdentity require() {
        TenantIdentity identity = CURRENT.get();
        if (identity == null) {
            throw new IllegalStateException("Tenant context is not available");
        }
        return identity;
    }

    public static Scope open(TenantIdentity identity) {
        TenantIdentity previous = CURRENT.get();
        CURRENT.set(identity);
        return () -> {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        };
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
