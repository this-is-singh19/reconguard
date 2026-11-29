package io.reconguard.ingestion.settlement;

import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.multitenancy.TenantContext;
import io.reconguard.ingestion.producer.TransactionProducer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * G2.4: settlement file import. Lives under {@code /api/v1/webhooks/**}, so it is covered by the same tenant and HMAC
 * interceptors as the other ingestion endpoints. Every line becomes a SETTLEMENT or FEE event on the correlation key
 * of its order, published to the raw topic like any other leg; the engine attaches it to the matched payment.
 * <p>
 * Re-importing the same file is safe: transaction ids derive from (tenant, reference) and message ids from the
 * idempotency key, so the engine's inbox drops the repeats. A file with any invalid row is rejected as a whole (400)
 * before anything is published.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/webhooks/settlements")
public class SettlementImportController {

    private final SettlementParser parser;
    private final TransactionProducer producer;

    public SettlementImportController(SettlementParser parser, TransactionProducer producer) {
        this.parser = parser;
        this.producer = producer;
    }

    @PostMapping(consumes = {"text/csv", MediaType.TEXT_PLAIN_VALUE}, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> importCsv(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey, @RequestBody String body) {
        return publish(idempotencyKey, parser.parseCsv(body));
    }

    @PostMapping(value = "/camt053", consumes = {MediaType.APPLICATION_XML_VALUE, MediaType.TEXT_XML_VALUE},
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> importCamt053(
            @RequestHeader("X-Idempotency-Key") String idempotencyKey, @RequestBody byte[] body) {
        return publish(idempotencyKey, parser.parseCamt053(new ByteArrayInputStream(body)));
    }

    private ResponseEntity<Map<String, Object>> publish(String idempotencyKey, List<SettlementLine> lines) {
        String tenant = TenantContext.getTenantId();
        for (SettlementLine line : lines) {
            String txId = transactionId(tenant, line.reference());
            TransactionEvent event = new TransactionEvent(txId, tenant, line.orderId(),
                    new MonetaryAmount(line.amount(), line.currency()), line.type(), line.valueDate(),
                    line.gateway(), null, null, idempotencyKey + ":" + txId, null);
            producer.sendTransactionEvent(event);
        }
        log.info("Settlement import published {} lines. Tenant: {}", lines.size(), tenant);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of(
                "status", "ACCEPTED", "lines", lines.size(), "idempotencyKey", idempotencyKey));
    }

    /** Deterministic and short enough for transactions.transaction_id (64): "stl-" plus 40 hex chars. */
    static String transactionId(String tenant, String reference) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((tenant + "|" + reference).getBytes(StandardCharsets.UTF_8));
            return "stl-" + HexFormat.of().formatHex(hash).substring(0, 40);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
