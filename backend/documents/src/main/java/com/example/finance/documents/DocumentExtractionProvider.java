package com.example.finance.documents;

import java.math.BigDecimal;
import java.time.LocalDate;

public interface DocumentExtractionProvider {
    ExtractionResult extract(byte[] content, String filename, String mediaType);

    record InvoiceCandidate(
        String vendor,
        String invoiceNumber,
        LocalDate issueDate,
        BigDecimal totalAmount,
        BigDecimal taxAmount,
        String currency
    ) {
    }

    record ExtractionResult(
        InvoiceCandidate candidate,
        double confidence,
        String model,
        long responseTimeMs,
        BigDecimal estimatedCost,
        String providerError
    ) {
    }
}
