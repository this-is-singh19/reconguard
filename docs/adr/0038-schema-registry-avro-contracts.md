# 0038 Schema Registry and Avro contracts (G3.5, partial)

Status: accepted, partially implemented

## Context
Kafka payloads are JSON with `__TypeId__` headers that carry Java class names. Moving or renaming a record breaks
the wire (CLAUDE.md "Cross-module gotchas"). We want language-neutral, versioned contracts.

## Decision
Avro was chosen over Protobuf: first-class Confluent Schema Registry support, the JSON-like shape of our records,
and defaults-based evolution that maps directly onto "add optional fields only".

Delivered:
- `common/src/main/resources/avro/TransactionEvent.avsc` and `TransactionFailureEvent.avsc` (decimals as strings,
  instants as `timestamp-micros`, optional fields default null).
- Rule: BACKWARD compatible only. Add a field with a default; never remove or retype one. Frozen copies live in
  `common/src/test/resources/avro/baseline/`; to evolve, copy the previous schema to a new `*.vN.avsc` there.
- `SchemaCompatibilityTest` (also its own CI step) fails when a schema stops reading any baseline, or when the schema
  and the Java record disagree on field names.
- Schema Registry service in `compose.yaml` under profile `schema-registry` (off by default), compatibility BACKWARD.

- Follow-up pass: `AvroEventCodec` (record <-> Avro binary, no Java class name in the payload) and opt-in
  `AvroKafkaSerde` Kafka serializers/deserializers in `common`, round-trip tested. Registry-free; not wired to any
  topic, consumers/producers still default to JSON.

## Not delivered (why)
The producers and consumers still use JSON. Switching needs `kafka-avro-serializer` (served from Confluent's own
Maven repository, not Maven Central), generated classes or GenericRecord mapping in three modules, a registry in
every test environment, and a dual-read migration so in-flight JSON records on the topics keep working. That cannot
be proven without running Kafka and the registry here, so it stays a follow-up. Until then `__TypeId__` headers and
the trusted-package settings remain the contract; do not move or rename the event records.

## Consequences
Schema drift is caught in CI today, so the cut-over later is a serializer swap, not a redesign.
