package com.example.finance.documents;

import com.example.finance.core.TenantContext;
import com.example.finance.core.TenantIdentity;
import com.example.finance.core.TenantJdbc;
import com.example.finance.documents.DocumentExtractionProvider.ExtractionResult;
import com.example.finance.documents.DocumentExtractionProvider.InvoiceCandidate;
import com.example.finance.documents.InvoiceValidator.ValidationResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class DocumentProcessingService {
    private static final double REVIEW_CONFIDENCE_THRESHOLD = 0.85;
    private final TenantJdbc tenantJdbc;
    private final DocumentExtractionProvider provider;
    private final InvoiceValidator validator;
    private final ObjectMapper objectMapper;

    public DocumentProcessingService(
        TenantJdbc tenantJdbc,
        DocumentExtractionProvider provider,
        InvoiceValidator validator,
        ObjectMapper objectMapper
    ) {
        this.tenantJdbc = tenantJdbc;
        this.provider = provider;
        this.validator = validator;
        this.objectMapper = objectMapper;
    }

    public ProcessedDocument process(String filename, String mediaType, byte[] content) {
        TenantIdentity identity = TenantContext.require();
        UUID documentId = tenantJdbc.execute(identity.tenantId(), identity.userId(), jdbc ->
            jdbc.queryForObject(
                """
                INSERT INTO documents (tenant_id, original_filename, media_type, status, content)
                VALUES (?, ?, ?, 'PROCESSING', ?)
                RETURNING document_id
                """,
                UUID.class,
                identity.tenantId(),
                filename,
                mediaType,
                content
            )
        );

        ExtractionResult extraction = provider.extract(content, filename, mediaType);
        if (!Double.isFinite(extraction.confidence())
            || extraction.confidence() < 0
            || extraction.confidence() > 1
            || extraction.responseTimeMs() < 0
            || extraction.estimatedCost().signum() < 0) {
            throw new IllegalStateException("Extraction provider returned invalid execution metadata");
        }
        ValidationResult validation = validator.validate(extraction.candidate());
        String status = !validation.valid()
            ? "REJECTED"
            : extraction.confidence() < REVIEW_CONFIDENCE_THRESHOLD ? "NEEDS_REVIEW" : "ACCEPTED";
        String validationJson = json(Map.of(
            "valid", validation.valid(),
            "errors", validation.errors(),
            "status", status,
            "providerError", extraction.providerError() == null ? "" : extraction.providerError()
        ));
        String candidateJson = validation.valid() ? json(extraction.candidate()) : null;

        tenantJdbc.execute(identity.tenantId(), identity.userId(), jdbc -> {
            jdbc.update(
                """
                INSERT INTO document_extraction_runs
                    (tenant_id, document_id, provider, model, response_time_ms,
                     estimated_cost, validation_result, confidence)
                VALUES (?, ?, 'mock', ?, ?, ?, ?::jsonb, ?)
                """,
                identity.tenantId(),
                documentId,
                extraction.model(),
                extraction.responseTimeMs(),
                extraction.estimatedCost(),
                validationJson,
                BigDecimal.valueOf(extraction.confidence())
            );
            jdbc.update(
                """
                UPDATE documents
                SET status = ?, extracted_data = ?::jsonb
                WHERE tenant_id = ? AND document_id = ?
                """,
                status,
                candidateJson,
                identity.tenantId(),
                documentId
            );
            return null;
        });

        return new ProcessedDocument(documentId, status, extraction.confidence(), validation.errors());
    }

    public List<DocumentView> listDocuments() {
        TenantIdentity identity = TenantContext.require();
        return tenantJdbc.execute(identity.tenantId(), identity.userId(), jdbc ->
            jdbc.query(
                """
                SELECT document_id, original_filename, media_type, status, created_at
                FROM documents ORDER BY created_at DESC LIMIT 200
                """,
                (resultSet, rowNumber) -> new DocumentView(
                    resultSet.getObject("document_id", UUID.class),
                    resultSet.getString("original_filename"),
                    resultSet.getString("media_type"),
                    resultSet.getString("status"),
                    resultSet.getObject("created_at", java.time.OffsetDateTime.class)
                )
            )
        );
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Document extraction result could not be serialized", exception);
        }
    }

    public record ProcessedDocument(UUID documentId, String status, double confidence, List<String> validationErrors) {
    }

    public record DocumentView(
        UUID documentId,
        String filename,
        String mediaType,
        String status,
        java.time.OffsetDateTime createdAt
    ) {
    }
}
