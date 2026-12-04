package io.reconguard.ai.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.ai.dto.VectorMatchProjection;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class RagExplanationServiceTest {

    private static final VectorMatchProjection MATCH = new VectorMatchProjection() {
        public String getIssueId() { return "KI-1"; }
        public String getPatternName() { return "Gateway timeout"; }
        public String getCategory() { return "GATEWAY"; }
        public String getDescription() { return "Gateway timed out."; }
        public String getRecommendedAction() { return "RETRY: poll"; }
        public Double getSimilarity() { return 0.93; }
    };

    private Optional<RagExplanation> run(String reply) {
        return new RagExplanationService(p -> reply, new ObjectMapper()).explain("ctx", List.of(MATCH));
    }

    @Test
    void validJsonAccepted() {
        RagExplanation e = run("{\"explanation\":\"Gateway timed out\",\"action\":\"retry\",\"confidence\":0.8}").orElseThrow();
        assertEquals("RETRY", e.action());
        assertEquals(0.8, e.confidence());
    }

    @Test
    void invalidRepliesFallBackToEmpty() {
        assertTrue(run("not json").isEmpty());
        assertTrue(run(null).isEmpty());
        assertTrue(run("{\"explanation\":\"x\",\"action\":\"RETRY\"}").isEmpty());
        assertTrue(run("{\"explanation\":\"x\",\"action\":\"RETRY\",\"confidence\":1.5}").isEmpty());
        assertTrue(run("{\"explanation\":\"x\",\"action\":\"RETRY\",\"confidence\":0.5,\"extra\":1}").isEmpty());
        assertTrue(run("```json {\"explanation\":\"x\"} ```").isEmpty());
    }

    @Test
    void nonAllowListedActionRejected() {
        assertTrue(run("{\"explanation\":\"x\",\"action\":\"REFUND\",\"confidence\":0.9}").isEmpty());
        assertTrue(run("{\"explanation\":\"x\",\"action\":\"ADJUST_FX\",\"confidence\":0.9}").isEmpty());
    }

    @Test
    void clientExceptionAndNoMatchesGiveEmpty() {
        RagExplanationService boom = new RagExplanationService(p -> { throw new IllegalStateException("down"); }, new ObjectMapper());
        assertTrue(boom.explain("ctx", List.of(MATCH)).isEmpty());
        assertTrue(boom.explainAsJson("ctx", List.of(MATCH)).isEmpty());
        assertTrue(run("{}").isEmpty());
        assertTrue(new RagExplanationService(p -> "{}", new ObjectMapper()).explain("c", List.of()).isEmpty());
    }

    @Test
    void promptContainsContextIssuesAndAllowList() {
        String prompt = new RagExplanationService(p -> "", new ObjectMapper()).buildPrompt("CTXTEXT", List.of(MATCH));
        assertTrue(prompt.contains("CTXTEXT"));
        assertTrue(prompt.contains("Gateway timeout"));
        assertTrue(prompt.contains("RETRY"));
    }
}
