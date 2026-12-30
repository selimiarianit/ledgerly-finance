package com.example.finance.reporting;

import com.example.finance.core.TenantContext;
import com.example.finance.core.TenantIdentity;
import com.example.finance.core.TenantJdbc;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ReportingService {
    private final TenantJdbc tenantJdbc;

    public ReportingService(TenantJdbc tenantJdbc) {
        this.tenantJdbc = tenantJdbc;
    }

    public List<TaxSummary> summarize(LocalDate from, LocalDate to) {
        TenantIdentity identity = TenantContext.require();
        return tenantJdbc.execute(
            identity.tenantId(),
            identity.userId(),
            jdbc -> summarize(jdbc, from, to)
        );
    }

    public UUID saveReport(LocalDate from, LocalDate to) {
        TenantIdentity identity = TenantContext.require();
        return tenantJdbc.execute(identity.tenantId(), identity.userId(), jdbc -> {
            List<TaxSummary> summary = summarize(jdbc, from, to);
            return jdbc.queryForObject(
                """
                INSERT INTO tax_reports (tenant_id, period_start, period_end, currency, totals)
                VALUES (?, ?, ?, 'MIX', ?::jsonb)
                RETURNING tax_report_id
                """,
                UUID.class,
                identity.tenantId(),
                from,
                to,
                summaryJson(summary)
            );
        });
    }

    private List<TaxSummary> summarize(JdbcTemplate jdbc, LocalDate from, LocalDate to) {
        return jdbc.query(
                """
                WITH bank AS (
                    SELECT currency,
                           count(*) AS transaction_count,
                           coalesce(sum(amount) FILTER (WHERE amount > 0), 0) AS income,
                           coalesce(sum(amount) FILTER (WHERE amount < 0), 0) AS expenses,
                           coalesce(sum(amount), 0) AS net
                    FROM bank_transactions
                    WHERE booked_at BETWEEN ? AND ?
                    GROUP BY currency
                ),
                invoices AS (
                    SELECT extracted_data ->> 'currency' AS currency,
                           count(*) AS invoice_count,
                           coalesce(sum((extracted_data ->> 'taxAmount')::numeric), 0) AS invoice_tax
                    FROM documents
                    WHERE status = 'ACCEPTED'
                      AND extracted_data IS NOT NULL
                      AND (extracted_data ->> 'issueDate')::date BETWEEN ? AND ?
                    GROUP BY extracted_data ->> 'currency'
                ),
                currencies AS (
                    SELECT currency FROM bank
                    UNION
                    SELECT currency FROM invoices
                )
                SELECT currencies.currency,
                       coalesce(bank.transaction_count, 0) AS transaction_count,
                       coalesce(bank.income, 0) AS income,
                       coalesce(bank.expenses, 0) AS expenses,
                       coalesce(bank.net, 0) AS net,
                       coalesce(invoices.invoice_count, 0) AS invoice_count,
                       coalesce(invoices.invoice_tax, 0) AS invoice_tax
                FROM currencies
                LEFT JOIN bank USING (currency)
                LEFT JOIN invoices USING (currency)
                ORDER BY currencies.currency
                """,
                (resultSet, rowNumber) -> new TaxSummary(
                    resultSet.getString("currency").trim(),
                    resultSet.getLong("transaction_count"),
                    resultSet.getBigDecimal("income"),
                    resultSet.getBigDecimal("expenses"),
                    resultSet.getBigDecimal("net"),
                    resultSet.getLong("invoice_count"),
                    resultSet.getBigDecimal("invoice_tax")
                ),
                from,
                to,
                from,
                to
        );
    }

    private String summaryJson(List<TaxSummary> summaries) {
        return summaries.stream()
            .map(row -> "{\"currency\":\"" + row.currency() + "\",\"transactionCount\":"
                + row.transactionCount() + ",\"income\":" + row.income().toPlainString()
                + ",\"expenses\":" + row.expenses().toPlainString()
                + ",\"net\":" + row.net().toPlainString()
                + ",\"invoiceCount\":" + row.invoiceCount()
                + ",\"invoiceTax\":" + row.invoiceTax().toPlainString() + "}")
            .collect(java.util.stream.Collectors.joining(",", "[", "]"));
    }

    public record TaxSummary(
        String currency,
        long transactionCount,
        BigDecimal income,
        BigDecimal expenses,
        BigDecimal net,
        long invoiceCount,
        BigDecimal invoiceTax
    ) {
    }
}
