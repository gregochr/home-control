### Documentation
- ADR-0035 now says plainly that learning Kafka is the main reason for the event bridge. It records SSE plus a history table as the simpler option, rejected only for learning reasons and kept as the fallback, and it adds a rule that no client may depend on Kafka alone.
