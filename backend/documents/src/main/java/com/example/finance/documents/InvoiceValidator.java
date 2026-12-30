package com.example.finance.documents;

import com.example.finance.documents.DocumentExtractionProvider.InvoiceCandidate;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class InvoiceValidator {
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    public ValidationResult validate(InvoiceCandidate candidate) {
        List<String> errors = new ArrayList<>();
        if (candidate == null) {
            errors.add("candidate is missing");
            return new ValidationResult(false, errors);
        }
        if (candidate.vendor() == null || candidate.vendor().isBlank() || candidate.vendor().length() > 200) {
            errors.add("vendor must contain 1 to 200 characters");
        }
        if (candidate.invoiceNumber() == null
            || candidate.invoiceNumber().isBlank()
            || candidate.invoiceNumber().length() > 100) {
            errors.add("invoiceNumber must contain 1 to 100 characters");
        }
        if (candidate.issueDate() == null) {
            errors.add("issueDate is required");
        }
        if (candidate.totalAmount() == null
            || candidate.totalAmount().compareTo(BigDecimal.ZERO) <= 0
            || !hasSupportedPrecision(candidate.totalAmount())) {
            errors.add("totalAmount must be positive with at most 4 decimals");
        }
        if (candidate.taxAmount() == null
            || candidate.taxAmount().compareTo(BigDecimal.ZERO) < 0
            || !hasSupportedPrecision(candidate.taxAmount())) {
            errors.add("taxAmount must be non-negative with at most 4 decimals");
        }
        if (candidate.totalAmount() != null
            && candidate.taxAmount() != null
            && candidate.taxAmount().compareTo(candidate.totalAmount()) > 0) {
            errors.add("taxAmount cannot exceed totalAmount");
        }
        if (candidate.currency() == null || !CURRENCY.matcher(candidate.currency()).matches()) {
            errors.add("currency must be an uppercase ISO-4217 code");
        } else {
            try {
                java.util.Currency.getInstance(candidate.currency());
            } catch (IllegalArgumentException exception) {
                errors.add("currency is not a supported ISO-4217 code");
            }
        }
        return new ValidationResult(errors.isEmpty(), List.copyOf(errors));
    }

    private boolean hasSupportedPrecision(BigDecimal value) {
        return value.scale() <= 4 && value.precision() - value.scale() <= 15;
    }

    public record ValidationResult(boolean valid, List<String> errors) {
    }
}
