# 0034 Kafka Streams windowed join as an optional matcher (G3.1)

Status: accepted (stretch, off by default)

## Context
ADR 0012/G1.3 chose Postgres `pending_legs` as the pending-state store. G3.1 asks for the Kafka Streams alternative.

## Decision
`io.reconguard.reconciliation.streams` holds `StreamsMatchTopology`, an ORDER x PAYMENT stream-stream join
(`JoinWindows.ofTimeDifferenceAndGrace`, window = `reconguard.matching.max-time-window`, grace 30s,
amount and currency filter = matching tolerance). Pairs go to `reconguard.transactions.matched.streams`.
`StreamsJoinConfig` activates it only under profile `streams-join`, with `exactly_once_v2`. RocksDB state and its
changelog topic are managed by Streams. It runs beside the Postgres matcher and writes no tables.

## Trade-offs versus Postgres plus virtual threads
- Streams: state is local (RocksDB) and co-partitioned, no per-event DB round trip, EOS covers state and output.
  Costs: rebalance restores state from the changelog, a second runtime model, unmatched legs and the FAILED sweep
  must be rebuilt (windowed left join or suppress), no row-level tenant isolation, harder ad-hoc inspection and
  replay (G2.5 replays from the DB).
- Postgres: durable, queryable, transactional with the outbox and RLS; blocking calls are cheap on virtual threads.
  Throughput is bounded by the database.
- Default stays Postgres. The Streams variant only emits matched pairs; it does not replace the failure path.

## Benchmark
Not run (needs Docker and a load profile). Topology correctness is covered by `StreamsMatchTopologyTest`
(TopologyTestDriver). A benchmark should compare matched-pairs per second and p99 match latency on identical
generated input via `load-tests/`.
