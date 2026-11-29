# ADR 0014: Virtual threads with blocking Spring MVC

- **Status:** Accepted
- **Date:** 2026-11-29
- **Source:** task F3, 0F.10, PC.12

## Context
The services do blocking I/O on every request or record (Redis, Postgres, Kafka ack wait, Ollama call). Reactive (WebFlux) would force a rewrite of JPA, Redis and the Kafka producer paths.

## Decision
Keep blocking Spring MVC / Spring Kafka and enable Java 21 virtual threads: `spring.threads.virtual.enabled=true` in each app's own `application.yml` (not in `common`, whose yml would be shadowed). Kafka listener container factories in the engine and AI worker use `VirtualThreadTaskExecutor` (fixed under PC.12).

## Consequences
- Simple imperative code; ThreadLocal `TenantContext`/MDC keep working. Always clear them in `finally`.
- Avoid long `synchronized` blocks around I/O (pinning on Java 21). Connection pools (Hikari, Lettuce) are the real concurrency limit, not threads.
- Not suitable if streaming back-pressure becomes a requirement; revisit then.
