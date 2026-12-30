package com.example.finance.banking;

import com.example.finance.core.TenantContext;
import com.example.finance.core.TenantIdentity;
import com.example.finance.core.TenantJdbc;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class BankingService {
    private final TenantJdbc tenantJdbc;
    private final ObjectMapper objectMapper;

    public BankingService(TenantJdbc tenantJdbc, ObjectMapper objectMapper) {
        this.tenantJdbc = tenantJdbc;
        this.objectMapper = objectMapper;
    }

    public UUID enqueueImport(ImportRequest request) {
        TenantIdentity identity = TenantContext.require();
        String normalizedCurrency = normalizeCurrency(request.currency());
        List<TransactionInput> normalizedTransactions = request.transactions().stream()
            .map(transaction -> new TransactionInput(
                transaction.idempotencyKey(),
                transaction.bookedAt(),
                transaction.amount(),
                normalizeCurrency(transaction.currency()),
                transaction.description()
            ))
            .toList();
        ImportRequest normalized = new ImportRequest(
            request.accountId(),
            normalizedCurrency,
            normalizedTransactions
        );
        final String payload;
        try {
            payload = objectMapper.writeValueAsString(normalized);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Bank import request could not be serialized", exception);
        }

        return tenantJdbc.execute(identity.tenantId(), identity.userId(), jdbc -> {
            jdbc.update(
                """
                INSERT INTO bank_connections
                    (tenant_id, provider, external_account_id, currency)
                VALUES (?, 'mock-open-banking', ?, ?)
                ON CONFLICT (tenant_id, provider, external_account_id)
                DO UPDATE SET currency = EXCLUDED.currency
                """,
                identity.tenantId(),
                normalized.accountId(),
                normalized.currency()
            );
            return jdbc.queryForObject(
                """
                INSERT INTO outbox_events
                    (tenant_id, actor_user_id, aggregate_type, aggregate_id, event_type, payload)
                VALUES (?, ?, 'bank_account', gen_random_uuid(), 'bank.transactions.import', ?::jsonb)
                RETURNING event_id
                """,
                UUID.class,
                identity.tenantId(),
                identity.userId(),
                payload
            );
        });
    }

    public List<TransactionView> listTransactions(LocalDate from, LocalDate to) {
        TenantIdentity identity = TenantContext.require();
        return tenantJdbc.execute(identity.tenantId(), identity.userId(), jdbc ->
            jdbc.query(
                """
                SELECT transaction_id, booked_at, amount, currency, description, idempotency_key
                FROM bank_transactions
                WHERE booked_at BETWEEN ? AND ?
                ORDER BY booked_at DESC, transaction_id
                """,
                (resultSet, rowNumber) -> new TransactionView(
                    resultSet.getObject("transaction_id", UUID.class),
                    resultSet.getObject("booked_at", LocalDate.class),
                    resultSet.getBigDecimal("amount"),
                    resultSet.getString("currency").trim(),
                    resultSet.getString("description"),
                    resultSet.getString("idempotency_key")
                ),
                from,
                to
            )
        );
    }

    public record ImportRequest(
        @NotBlank @Size(max = 200) String accountId,
        @NotBlank @Pattern(regexp = "[A-Za-z]{3}") String currency,
        @NotEmpty List<@NotNull @Valid TransactionInput> transactions
    ) {
    }

    public record TransactionInput(
        @NotBlank @Size(max = 200) String idempotencyKey,
        @NotNull LocalDate bookedAt,
        @NotNull @DecimalMin(value = "-999999999999999.9999") @Digits(integer = 15, fraction = 4) BigDecimal amount,
        @NotBlank @Pattern(regexp = "[A-Za-z]{3}") String currency,
        @NotBlank @Size(max = 500) String description
    ) {
    }

    public record TransactionView(
        UUID transactionId,
        LocalDate bookedAt,
        BigDecimal amount,
        String currency,
        String description,
        String idempotencyKey
    ) {
    }

    public static String normalizeCurrency(String currency) {
        String normalized = currency.toUpperCase(Locale.ROOT);
        try {
            java.util.Currency.getInstance(normalized);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Unsupported ISO-4217 currency: " + currency, exception);
        }
        return normalized;
    }
}
