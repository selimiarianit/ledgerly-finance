package com.example.finance.audit;

import com.example.finance.core.TenantContext;
import com.example.finance.core.TenantIdentity;
import com.example.finance.core.TenantJdbc;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
    private final TenantJdbc tenantJdbc;
    private final ObjectMapper objectMapper;

    public AuditService(TenantJdbc tenantJdbc, ObjectMapper objectMapper) {
        this.tenantJdbc = tenantJdbc;
        this.objectMapper = objectMapper;
    }

    public List<AuditEntry> list() {
        TenantIdentity identity = TenantContext.require();
        return tenantJdbc.execute(identity.tenantId(), identity.userId(), jdbc ->
            jdbc.query(
                """
                SELECT audit_id, actor_user_id, occurred_at, action, entity_type, entity_id,
                       before_state::text AS before_state, after_state::text AS after_state
                FROM audit_log
                ORDER BY occurred_at DESC
                LIMIT 500
                """,
                (resultSet, rowNumber) -> new AuditEntry(
                    resultSet.getObject("audit_id", UUID.class),
                    resultSet.getObject("actor_user_id", UUID.class),
                    resultSet.getObject("occurred_at", OffsetDateTime.class),
                    resultSet.getString("action"),
                    resultSet.getString("entity_type"),
                    resultSet.getObject("entity_id", UUID.class),
                    parseJson(resultSet.getString("before_state")),
                    parseJson(resultSet.getString("after_state"))
                )
            )
        );
    }

    private JsonNode parseJson(String value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.readTree(value);
        } catch (IOException exception) {
            throw new IllegalStateException("Stored audit state is not valid JSON", exception);
        }
    }

    public record AuditEntry(
        UUID auditId,
        UUID actorUserId,
        OffsetDateTime occurredAt,
        String action,
        String entityType,
        UUID entityId,
        JsonNode beforeState,
        JsonNode afterState
    ) {
    }
}
