### Documentation
- ADR-0035 is revised before any work: event history, when it is needed, is a table fed from the services' event streams, and Kafka becomes a learning sandbox outside the platform rather than an `event-bridge` module. No client may depend on a message broker without a new ADR. The backlog entry is updated to match.
