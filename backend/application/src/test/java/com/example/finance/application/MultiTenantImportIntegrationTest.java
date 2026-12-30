package com.example.finance.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.finance.core.TenantJdbc;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class MultiTenantImportIntegrationTest {
    private static final String PASSWORD = "integration-test-password";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("finance")
        .withUsername("finance_owner")
        .withPassword("owner-test-password");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "finance_app");
        registry.add("spring.datasource.password", () -> "test-app-password");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.flyway.placeholders.finance_app_password", () -> "test-app-password");
    }

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private TenantJdbc tenantJdbc;

    @Autowired
    @Qualifier("ownerJdbcTemplate")
    private JdbcTemplate ownerJdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private UUID firstTenant;
    private UUID secondTenant;
    private UUID firstUser;
    private UUID secondUser;
    private String firstEmail;

    @BeforeEach
    void createTenantsAndUsers() {
        firstTenant = UUID.randomUUID();
        secondTenant = UUID.randomUUID();
        firstUser = UUID.randomUUID();
        secondUser = UUID.randomUUID();
        firstEmail = "first-" + firstUser + "@example.test";
        String secondEmail = "second-" + secondUser + "@example.test";

        ownerJdbc.update(
            "INSERT INTO tenants (tenant_id, name, country_code) VALUES (?, ?, 'CH'), (?, ?, 'GB')",
            firstTenant, "First Tenant", secondTenant, "Second Tenant"
        );
        ownerJdbc.update(
            """
            INSERT INTO users (user_id, email, display_name, password_hash)
            VALUES (?, ?, 'First User', ?), (?, ?, 'Second User', ?)
            """,
            firstUser, firstEmail, passwordEncoder.encode(PASSWORD),
            secondUser, secondEmail, passwordEncoder.encode(PASSWORD)
        );
        ownerJdbc.update(
            """
            INSERT INTO tenant_memberships (tenant_id, user_id, role)
            VALUES (?, ?, 'ADMIN'), (?, ?, 'ADMIN')
            """,
            firstTenant, firstUser, secondTenant, secondUser
        );
    }

    @Test
    void bankImportIsAsynchronousIdempotentAndIsolatedByTenant() {
        HttpHeaders firstHeaders = headers(firstEmail, firstTenant);
        String importRequest = """
            {
              "accountId": "test-account",
              "currency": "eur",
              "transactions": [{
                "idempotencyKey": "statement-line-001",
                "bookedAt": "%s",
                "amount": 87.25,
                "currency": "eur",
                "description": "Integration test transaction"
              }]
            }
            """.formatted(LocalDate.now());

        var firstResponse = http.postForEntity(
            "/api/banking/imports",
            new HttpEntity<>(importRequest, firstHeaders),
            String.class
        );
        var duplicateResponse = http.postForEntity(
            "/api/banking/imports",
            new HttpEntity<>(importRequest, firstHeaders),
            String.class
        );

        assertThat(firstResponse.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(duplicateResponse.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
            assertThat(transactionCount(firstTenant, firstUser)).isEqualTo(1)
        );
        assertThat(transactionCount(secondTenant, secondUser)).isZero();
        assertThat(tenantScopedRequest(firstEmail, secondTenant).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
    }

    private long transactionCount(UUID tenantId, UUID userId) {
        return tenantJdbc.execute(tenantId, userId, jdbc ->
            jdbc.queryForObject("SELECT count(*) FROM bank_transactions", Long.class)
        );
    }

    private org.springframework.http.ResponseEntity<String> tenantScopedRequest(String email, UUID tenantId) {
        return http.exchange(
            "/api/banking/transactions?from=2020-01-01&to=2030-01-01",
            org.springframework.http.HttpMethod.GET,
            new HttpEntity<>(headers(email, tenantId)),
            String.class,
            new Object[0]
        );
    }

    private HttpHeaders headers(String email, UUID tenantId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBasicAuth(email, PASSWORD);
        headers.set("X-Tenant-Id", tenantId.toString());
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
