package io.reconguard.simulator;

/**
 * One webhook call. {@code body} is the exact JSON that gets signed and sent. {@code offsetMs} is the
 * intended send offset from the run start (lets reordered/late legs actually arrive later).
 */
public record SimulatedRequest(String tenantId, String idempotencyKey, String body, Scenario scenario,
                               String groupId, long offsetMs, boolean expectRejected) {
}
