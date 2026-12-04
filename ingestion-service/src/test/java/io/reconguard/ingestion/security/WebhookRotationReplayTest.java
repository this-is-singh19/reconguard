package io.reconguard.ingestion.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.common.multitenancy.TenantContext;
import io.reconguard.ingestion.controller.WebhookController;
import io.reconguard.ingestion.exception.GlobalExceptionHandler;
import io.reconguard.ingestion.producer.TransactionProducer;
import io.reconguard.ingestion.service.NormalizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** G5.1: replay window (timestamp.body signature) and secret rotation with overlap. */
class WebhookRotationReplayTest {

    private static final String BODY = """
            {"transactionId":"tx-1","tenantId":"t1","orderId":"o-1",
             "monetaryAmount":{"value":10.00,"currency":"USD"},
             "type":"PAYMENT","timestamp":"2026-08-02T20:00:00Z"}""";
    private static final Instant NOW = Instant.parse("2026-08-02T20:00:00Z");

    private MockMvc mvc;
    private TransactionProducer producer;
    private WebhookSecretStore store;
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @BeforeEach
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Boolean.TRUE);
        NormalizationService norm = mock(NormalizationService.class);
        when(norm.normalize(any(io.reconguard.common.model.TransactionEvent.class))).thenAnswer(i -> i.getArgument(0));
        producer = mock(TransactionProducer.class);
        store = new WebhookSecretStore(new WebhookSecurityProperties(Map.of("t1", "old-secret")), clock);
        HmacSecurityInterceptor hmac = new HmacSecurityInterceptor(store, new WebhookReplayProperties(true, 300, ""), clock);
        TenantContext.setTenantId("t1");
        mvc = MockMvcBuilders.standaloneSetup(new WebhookController(norm, producer, redis, new ObjectMapper(),
                        new io.micrometer.core.instrument.simple.SimpleMeterRegistry()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new RequestCachingFilter())
                .addInterceptors(hmac)
                .build();
    }

    private MockHttpServletRequestBuilder signed(String secret, long ts) {
        return post("/api/v1/webhooks/transactions")
                .header("X-Idempotency-Key", "k1")
                .header("X-Timestamp", String.valueOf(ts))
                .header("X-Signature", HmacUtils.calculateHmac(ts + "." + BODY, secret))
                .contentType(MediaType.APPLICATION_JSON).content(BODY);
    }

    @Test
    void freshTimestampAccepted() throws Exception {
        mvc.perform(signed("old-secret", NOW.getEpochSecond())).andExpect(status().isAccepted());
    }

    @Test
    void staleTimestampRejectedAsReplay() throws Exception {
        mvc.perform(signed("old-secret", NOW.getEpochSecond() - 301))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://api.reconguard.io/errors/replay-window"));
        verifyNoInteractions(producer);
    }

    @Test
    void futureTimestampRejected() throws Exception {
        mvc.perform(signed("old-secret", NOW.getEpochSecond() + 301)).andExpect(status().isUnauthorized());
    }

    @Test
    void missingTimestampRejectedWhenRequired() throws Exception {
        mvc.perform(post("/api/v1/webhooks/transactions").header("X-Idempotency-Key", "k1")
                        .header("X-Signature", HmacUtils.calculateHmac(BODY, "old-secret"))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://api.reconguard.io/errors/invalid-timestamp"));
    }

    @Test
    void timestampCannotBeSwappedOnSignedRequest() throws Exception {
        long old = NOW.getEpochSecond() - 1000;
        // valid signature for an old timestamp, replayed with a fresh header
        mvc.perform(post("/api/v1/webhooks/transactions").header("X-Idempotency-Key", "k1")
                        .header("X-Timestamp", String.valueOf(NOW.getEpochSecond()))
                        .header("X-Signature", HmacUtils.calculateHmac(old + "." + BODY, "old-secret"))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    void bothSecretsValidDuringOverlap() throws Exception {
        store.rotate("t1", "new-secret", Duration.ofHours(1));
        mvc.perform(signed("new-secret", NOW.getEpochSecond())).andExpect(status().isAccepted());
        mvc.perform(signed("old-secret", NOW.getEpochSecond())).andExpect(status().isAccepted());
    }

    @Test
    void oldSecretRetiresAfterOverlap() throws Exception {
        store.rotate("t1", "new-secret", Duration.ofHours(1));
        Clock later = Clock.fixed(NOW.plus(Duration.ofHours(2)), ZoneOffset.UTC);
        // same entries viewed two hours later
        WebhookSecretStore view = new WebhookSecretStore(new WebhookSecurityProperties(Map.of("t1", "old-secret")), clock);
        view.rotate("t1", "new-secret", Duration.ofHours(1));
        assertThat(view.activeSecrets("t1")).containsExactlyInAnyOrder("old-secret", "new-secret");
        WebhookSecretStore afterOverlap = new WebhookSecretStore(new WebhookSecurityProperties(Map.of("t1", "old-secret")), later);
        afterOverlap.rotate("t1", "new-secret", Duration.ZERO);
        assertThat(afterOverlap.activeSecrets("t1")).containsExactly("new-secret");
    }

    @Test
    void adminEndpointRotates() throws Exception {
        WebhookSecretAdminController admin = new WebhookSecretAdminController(store, new WebhookReplayProperties(true, 300, "adm"));
        MockMvc m = MockMvcBuilders.standaloneSetup(admin).build();
        m.perform(post("/api/v1/admin/webhook-secrets/t1/rotate")).andExpect(status().isUnauthorized());
        m.perform(post("/api/v1/admin/webhook-secrets/t1/rotate").header("X-Admin-Token", "adm")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"secret\":\"rot-1\",\"overlapSeconds\":60}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.secret").value("rot-1"));
        assertThat(store.activeSecrets("t1")).containsExactlyInAnyOrder("old-secret", "rot-1");

        MockMvc disabled = MockMvcBuilders.standaloneSetup(
                new WebhookSecretAdminController(store, WebhookReplayProperties.defaults())).build();
        disabled.perform(post("/api/v1/admin/webhook-secrets/t1/rotate").header("X-Admin-Token", "x"))
                .andExpect(status().isNotFound());
    }
}
