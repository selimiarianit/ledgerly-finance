package com.example.finance.core;

import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class TenantJdbc {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public TenantJdbc(
        @Qualifier("appJdbcTemplate") JdbcTemplate jdbc,
        PlatformTransactionManager transactionManager
    ) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public <T> T execute(UUID tenantId, UUID userId, Function<JdbcTemplate, T> operation) {
        return transactions.execute(status -> {
            jdbc.execute("SET LOCAL ROLE finance_app");
            jdbc.query(
                "SELECT set_config('app.tenant_id', ?, true), set_config('app.user_id', ?, true)",
                resultSet -> null,
                tenantId.toString(),
                userId == null ? "" : userId.toString()
            );
            return operation.apply(jdbc);
        });
    }
}
