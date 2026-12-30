# ADR 0001: Modular monolith

- Status: Accepted
- Decision: Ship one Spring Boot deployment with separate identity, banking, documents, reporting, and audit modules.
- Trade-off: In-process calls are simpler to operate initially, while explicit module ownership and APIs preserve a path to service extraction. Cross-module database access is discouraged.
