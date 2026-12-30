package com.example.finance.application.config;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Profile("local")
public class LocalDemoDataSeeder implements ApplicationRunner {
    private final JdbcTemplate ownerJdbc;
    private final PasswordEncoder passwordEncoder;
    private final String email;
    private final String password;
    private final UUID tenantId;

    public LocalDemoDataSeeder(
        @Qualifier("ownerJdbcTemplate") JdbcTemplate ownerJdbc,
        PasswordEncoder passwordEncoder,
        @Value("${app.demo.email}") String email,
        @Value("${app.demo.password}") String password,
        @Value("${app.demo.tenant-id}") UUID tenantId
    ) {
        this.ownerJdbc = ownerJdbc;
        this.passwordEncoder = passwordEncoder;
        this.email = email;
        this.password = password;
        this.tenantId = tenantId;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (email.isBlank() || password.length() < 14) {
            throw new IllegalStateException("Local demo email and a 14-character password are required");
        }

        ownerJdbc.update(
            """
            INSERT INTO tenants (tenant_id, name, country_code)
            VALUES (?, 'Ledgerly Local Demo', 'CH')
            ON CONFLICT (tenant_id) DO NOTHING
            """,
            tenantId
        );
        UUID userId = ownerJdbc.queryForObject(
            """
            INSERT INTO users (email, display_name, password_hash)
            VALUES (?, 'Local Demo Admin', ?)
            ON CONFLICT (email) DO UPDATE SET display_name = EXCLUDED.display_name
            RETURNING user_id
            """,
            UUID.class,
            email,
            passwordEncoder.encode(password)
        );
        ownerJdbc.update(
            """
            INSERT INTO tenant_memberships (tenant_id, user_id, role)
            VALUES (?, ?, 'ADMIN')
            ON CONFLICT (tenant_id, user_id) DO UPDATE SET role = 'ADMIN'
            """,
            tenantId,
            userId
        );
    }
}
