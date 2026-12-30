package com.example.finance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.finance.core.TenantContext;
import com.example.finance.core.TenantIdentity;
import com.example.finance.core.TenantJdbc;
import com.example.finance.documents.DocumentExtractionProvider;
import com.example.finance.documents.DocumentExtractionProvider.ExtractionResult;
import com.example.finance.documents.DocumentExtractionProvider.InvoiceCandidate;
import com.example.finance.documents.DocumentProcessingService;
import com.example.finance.documents.InvoiceValidator;
import com.example.finance.documents.InvoiceValidator.ValidationResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class DocumentReviewThresholdTest {
    @Test
    void validExtractionBelowPointEightyFiveIsStoredForReview() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        TenantJdbc tenantJdbc = mock(TenantJdbc.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        DocumentExtractionProvider provider = mock(DocumentExtractionProvider.class);
        InvoiceValidator validator = mock(InvoiceValidator.class);
        InvoiceCandidate candidate = new InvoiceCandidate(
            "Example Supplier",
            "INV-001",
            LocalDate.of(2026, 1, 15),
            new BigDecimal("120.00"),
            new BigDecimal("20.00"),
            "EUR"
        );
        when(provider.extract(any(byte[].class), anyString(), anyString())).thenReturn(
            new ExtractionResult(candidate, 0.84, "mock-test", 2, BigDecimal.ZERO, null)
        );
        when(validator.validate(candidate)).thenReturn(new ValidationResult(true, List.of()));
        when(jdbc.queryForObject(anyString(), eq(UUID.class), any(Object[].class))).thenReturn(documentId);
        doReturn(1).when(jdbc).update(anyString(), any(Object[].class));
        when(tenantJdbc.execute(eq(tenantId), eq(userId), any())).thenAnswer(invocation -> {
            Function<JdbcTemplate, Object> operation = invocation.getArgument(2);
            return operation.apply(jdbc);
        });

        DocumentProcessingService service = new DocumentProcessingService(
            tenantJdbc,
            provider,
            validator,
            new ObjectMapper().registerModule(new JavaTimeModule())
        );

        DocumentProcessingService.ProcessedDocument result;
        try (TenantContext.Scope ignored = TenantContext.open(
            new TenantIdentity(tenantId, userId, "reviewer@example.test", "ANALYST")
        )) {
            result = service.process("invoice.pdf", "application/pdf", new byte[] {1, 2, 3});
        }

        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.confidence()).isEqualTo(0.84);
        verify(jdbc).update(
            startsWith("UPDATE documents"),
            eq("NEEDS_REVIEW"),
            anyString(),
            eq(tenantId),
            eq(documentId)
        );
    }
}
