package io.reconguard.reconciliation.management.service;

import io.reconguard.reconciliation.management.service.ManagementExceptions.EmbeddingUnavailableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/** Calls Ollama {@code /api/embed} directly; same model as the AI worker (nomic-embed-text, 768 dims). */
@Component
public class OllamaKnownIssueEmbedder implements KnownIssueEmbedder {

    private final RestClient client;
    private final String model;

    public OllamaKnownIssueEmbedder(
            @Value("${reconguard.management.embedding.base-url:http://localhost:11434}") String baseUrl,
            @Value("${reconguard.management.embedding.model:nomic-embed-text}") String model) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(30000);
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.model = model;
    }

    @Override
    public float[] embed(String text) {
        try {
            EmbedResponse response = client.post().uri("/api/embed")
                    .body(new EmbedRequest(model, text))
                    .retrieve()
                    .body(EmbedResponse.class);
            if (response == null || response.embeddings() == null || response.embeddings().isEmpty()) {
                throw new EmbeddingUnavailableException("Embedding backend returned no vector", null);
            }
            List<Float> v = response.embeddings().get(0);
            float[] out = new float[v.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = v.get(i);
            }
            return out;
        } catch (EmbeddingUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new EmbeddingUnavailableException("Embedding backend unavailable: " + e.getMessage(), e);
        }
    }

    record EmbedRequest(String model, String input) {
    }

    record EmbedResponse(List<List<Float>> embeddings) {
    }
}
