package com.example.finance.documents;

import com.example.finance.documents.DocumentExtractionProvider.ExtractionResult;
import com.example.finance.documents.DocumentExtractionProvider.InvoiceCandidate;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!production")
public class MockDocumentExtractionProvider implements DocumentExtractionProvider {
    private final ObjectMapper objectMapper;

    public MockDocumentExtractionProvider(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
    }

    @Override
    public ExtractionResult extract(byte[] content, String filename, String mediaType) {
        long startedAt = System.nanoTime();
        InvoiceCandidate candidate;
        String providerError = null;
        double confidence = 0.92;
        if ("application/json".equals(mediaType)) {
            try {
                candidate = objectMapper.readValue(content, InvoiceCandidate.class);
            } catch (IOException exception) {
                candidate = null;
                providerError = "JSON document does not match the strict invoice schema";
            }
        } else {
            confidence = 0.80;
            candidate = new InvoiceCandidate(
                "Local Mock Supplier",
                "MOCK-" + sha256(content).substring(0, 12).toUpperCase(),
                LocalDate.of(2026, 1, 1),
                new BigDecimal("120.00"),
                new BigDecimal("20.00"),
                "EUR"
            );
        }
        long responseTime = (System.nanoTime() - startedAt) / 1_000_000;
        return new ExtractionResult(
            candidate,
            confidence,
            "mock-deterministic-v1",
            responseTime,
            BigDecimal.ZERO.setScale(6),
            providerError
        );
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
    }
}
