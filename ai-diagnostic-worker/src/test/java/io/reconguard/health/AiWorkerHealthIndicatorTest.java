package io.reconguard.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.actuate.health.Status;

class AiWorkerHealthIndicatorTest {

    @Test
    void secondCallWithinTtlUsesCache() {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.embed("health check")).thenReturn(new float[] {0.1f, 0.2f});
        AiWorkerHealthIndicator indicator = new AiWorkerHealthIndicator(model, Duration.ofSeconds(30), "my-model");

        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
        assertThat(indicator.health().getDetails()).containsEntry("ollamaModel", "my-model");

        verify(model, times(1)).embed("health check");
    }

    @Test
    void zeroTtlCallsModelEveryTime() {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.embed("health check")).thenReturn(new float[] {0.1f});
        AiWorkerHealthIndicator indicator = new AiWorkerHealthIndicator(model, Duration.ZERO, "m");

        indicator.health();
        indicator.health();

        verify(model, times(2)).embed("health check");
    }
}
