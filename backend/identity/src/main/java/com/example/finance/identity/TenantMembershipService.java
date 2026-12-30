package com.example.finance.identity;

import com.example.finance.core.TenantIdentity;
import com.example.finance.core.TenantJdbc;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class TenantMembershipService {
    private final TenantJdbc tenantJdbc;

    public TenantMembershipService(TenantJdbc tenantJdbc) {
        this.tenantJdbc = tenantJdbc;
    }

    public TenantIdentity requireMembership(UUID tenantId, String email) {
        return tenantJdbc.execute(tenantId, null, jdbc -> jdbc.queryForObject(
            """
            SELECT u.user_id, u.email, m.role
            FROM users u
            JOIN tenant_memberships m ON m.user_id = u.user_id
            WHERE u.email = ? AND m.tenant_id = ?
            """,
            (resultSet, rowNumber) -> new TenantIdentity(
                tenantId,
                resultSet.getObject("user_id", UUID.class),
                resultSet.getString("email"),
                resultSet.getString("role")
            ),
            email,
            tenantId
        ));
    }
}
