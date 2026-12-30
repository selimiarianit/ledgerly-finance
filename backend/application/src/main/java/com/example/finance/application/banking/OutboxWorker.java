package com.example.finance.application.banking;

import com.example.finance.banking.BankingService.ImportRequest;
import com.example.finance.banking.BankingService.TransactionInput;
import com.example.finance.core.TenantJdbc;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OutboxWorker {
    private final JdbcTemplate ownerJdbc;
    private final TenantJdbc tenantJdbc;
    private final ObjectMapper objectMapper;

    public OutboxWorker(
        @Qualifier("ownerJdbcTemplate") JdbcTemplate ownerJdbc,
        TenantJdbc tenantJdbc,
        ObjectMapper objectMapper
    ) {
        this.ownerJdbc = ownerJdbc;
        this.tenantJdbc = tenantJdbc;
        this.objectMapper = objectMapper;
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:2000}")
    public void publishPendingEvents() {
        List<UUID> tenantIds = ownerJdbc.query(
            "SELECT DISTINCT tenant_id FROM outbox_events WHERE published_at IS NULL",
            (resultSet, rowNumber) -> resultSet.getObject("tenant_id", UUID.class)
        );
        tenantIds.forEach(this::processTenant);
    }

    private void processTenant(UUID tenantId) {
        tenantJdbc.execute(tenantId, null, jdbc -> {
            List<OutboxEvent> events = jdbc.query(
                """
                SELECT event_id, actor_user_id, event_type, payload::text AS payload
                FROM outbox_events
                WHERE tenant_id = ? AND published_at IS NULL
                ORDER BY occurred_at, event_id
                LIMIT 50
                FOR UPDATE SKIP LOCKED
                """,
                (resultSet, rowNumber) -> new OutboxEvent(
                    resultSet.getObject("event_id", UUID.class),
                    resultSet.getObject("actor_user_id", UUID.class),
                    resultSet.getString("event_type"),
                    resultSet.getString("payload")
                ),
                tenantId
            );

            for (OutboxEvent event : events) {
                if (!"bank.transactions.import".equals(event.eventType())) {
                    throw new IllegalStateException("Unsupported outbox event type: " + event.eventType());
                }
                jdbc.queryForObject(
                    "SELECT set_config('app.user_id', ?, true)",
                    String.class,
                    event.actorUserId() == null ? "" : event.actorUserId().toString()
                );
                ImportRequest request = deserialize(event.payload());
                String currency = normalizeCurrency(request.currency());
                jdbc.update(
                    """
                    INSERT INTO bank_connections
                        (tenant_id, provider, external_account_id, currency)
                    VALUES (?, 'mock-open-banking', ?, ?)
                    ON CONFLICT (tenant_id, provider, external_account_id)
                    DO UPDATE SET currency = EXCLUDED.currency
                    """,
                    tenantId,
                    request.accountId(),
                    currency
                );
                for (TransactionInput transaction : request.transactions()) {
                    jdbc.update(
                        """
                        INSERT INTO bank_transactions
                            (tenant_id, bank_connection_id, idempotency_key, booked_at,
                             amount, currency, description)
                        SELECT ?, bc.bank_connection_id, ?, ?, ?, ?, ?
                        FROM bank_connections bc
                        WHERE bc.tenant_id = ?
                          AND bc.provider = 'mock-open-banking'
                          AND bc.external_account_id = ?
                        ON CONFLICT (tenant_id, idempotency_key) DO NOTHING
                        """,
                        tenantId,
                        transaction.idempotencyKey(),
                        transaction.bookedAt(),
                        transaction.amount().setScale(4, RoundingMode.HALF_EVEN),
                        normalizeCurrency(transaction.currency()),
                        transaction.description(),
                        tenantId,
                        request.accountId()
                    );
                }
                jdbc.update(
                    "UPDATE outbox_events SET published_at = now() WHERE tenant_id = ? AND event_id = ?",
                    tenantId,
                    event.eventId()
                );
            }
            return null;
        });
    }

    private ImportRequest deserialize(String payload) {
        try {
            return objectMapper.readValue(payload, ImportRequest.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Persisted bank import event is invalid", exception);
        }
    }

    private String normalizeCurrency(String currency) {
        try {
            return java.util.Currency.getInstance(currency.toUpperCase(java.util.Locale.ROOT)).getCurrencyCode();
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Persisted bank import contains an unsupported currency", exception);
        }
    }

    private record OutboxEvent(UUID eventId, UUID actorUserId, String eventType, String payload) {
    }
}
