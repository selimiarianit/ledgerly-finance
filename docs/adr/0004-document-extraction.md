# ADR 0004: Validated document extraction

- Status: Accepted
- Decision: Treat extraction providers as untrusted producers of structured candidates. Persist provider/model/runtime/cost and validation metadata, and only accept validated data; confidence below 0.85 requires review.
- Trade-off: Validation adds a workflow step and some documents require human attention, in exchange for preventing model output from directly mutating financial records.
