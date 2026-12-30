package com.example.finance.application.api;

import com.example.finance.audit.AuditService;
import com.example.finance.banking.BankingService;
import com.example.finance.banking.BankingService.ImportRequest;
import com.example.finance.banking.BankingService.TransactionView;
import com.example.finance.documents.DocumentProcessingService;
import com.example.finance.documents.DocumentProcessingService.DocumentView;
import com.example.finance.documents.DocumentProcessingService.ProcessedDocument;
import com.example.finance.reporting.ReportingService;
import com.example.finance.reporting.ReportingService.TaxSummary;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RequestPart;

@RestController
@Validated
@RequestMapping("/api")
public class FinanceApiController {
    private final BankingService banking;
    private final DocumentProcessingService documents;
    private final ReportingService reporting;
    private final AuditService audit;

    public FinanceApiController(
        BankingService banking,
        DocumentProcessingService documents,
        ReportingService reporting,
        AuditService audit
    ) {
        this.banking = banking;
        this.documents = documents;
        this.reporting = reporting;
        this.audit = audit;
    }

    @PostMapping("/banking/imports")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public ResponseEntity<Map<String, UUID>> enqueueImport(@Valid @RequestBody ImportRequest request) {
        UUID eventId = banking.enqueueImport(request);
        return ResponseEntity.accepted().body(Map.of("eventId", eventId));
    }

    @GetMapping("/banking/transactions")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST', 'AUDITOR')")
    public List<TransactionView> transactions(
        @RequestParam LocalDate from,
        @RequestParam LocalDate to
    ) {
        requireValidPeriod(from, to);
        return banking.listTransactions(from, to);
    }

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public ResponseEntity<ProcessedDocument> uploadDocument(@RequestPart("file") MultipartFile file)
        throws IOException {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded file must not be empty");
        }
        String mediaType = file.getContentType();
        if (!"application/pdf".equals(mediaType) && !"application/json".equals(mediaType)) {
            throw new IllegalArgumentException("Only application/pdf and application/json are accepted");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank() || filename.length() > 255) {
            throw new IllegalArgumentException("Uploaded file must have a filename of at most 255 characters");
        }
        ProcessedDocument result = documents.process(filename, mediaType, file.getBytes());
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    @GetMapping("/documents")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST', 'AUDITOR')")
    public List<DocumentView> documents() {
        return documents.listDocuments();
    }

    @GetMapping("/reports/tax")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST', 'AUDITOR')")
    public List<TaxSummary> taxSummary(
        @RequestParam LocalDate from,
        @RequestParam LocalDate to
    ) {
        requireValidPeriod(from, to);
        return reporting.summarize(from, to);
    }

    @GetMapping(value = "/reports/tax.csv", produces = "text/csv")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST', 'AUDITOR')")
    public ResponseEntity<String> taxSummaryCsv(
        @RequestParam LocalDate from,
        @RequestParam LocalDate to
    ) {
        requireValidPeriod(from, to);
        StringBuilder csv = new StringBuilder(
            "currency,transaction_count,income,expenses,net,invoice_count,invoice_tax\n"
        );
        reporting.summarize(from, to).forEach(row -> csv.append(row.currency()).append(',')
            .append(row.transactionCount()).append(',')
            .append(row.income().toPlainString()).append(',')
            .append(row.expenses().toPlainString()).append(',')
            .append(row.net().toPlainString()).append(',')
            .append(row.invoiceCount()).append(',')
            .append(row.invoiceTax().toPlainString()).append('\n'));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv"));
        headers.setContentDisposition(ContentDisposition.attachment().filename("tax-summary.csv").build());
        return new ResponseEntity<>(csv.toString(), headers, HttpStatus.OK);
    }

    @PostMapping("/reports/tax")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public ResponseEntity<Map<String, UUID>> saveTaxReport(
        @RequestParam LocalDate from,
        @RequestParam LocalDate to
    ) {
        requireValidPeriod(from, to);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(Map.of("reportId", reporting.saveReport(from, to)));
    }

    @GetMapping("/audit")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST', 'AUDITOR')")
    public List<AuditService.AuditEntry> auditLog() {
        return audit.list();
    }

    private void requireValidPeriod(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("Period end must not be before period start");
        }
    }
}
