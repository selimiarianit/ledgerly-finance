# ADR 0003: Transactional outbox

- Status: Accepted
- Decision: Persist work requests in `outbox_events` in the same database transaction as business changes; a worker publishes and marks events later.
- Trade-off: Delivery is at-least-once, so consumers must deduplicate. This avoids requiring a broker for the first local deployment and permits Kafka/RabbitMQ adapters later.
