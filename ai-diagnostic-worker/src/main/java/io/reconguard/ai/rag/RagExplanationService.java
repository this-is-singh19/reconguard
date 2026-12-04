package io.reconguard.ai.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.ai.dto.VectorMatchProjection;
import io.reconguard.common.ai.AutoResolveGuardrails;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * G4.8: RAG explanation. Advisory text only; stored in resolution_suggestions.ai_explanation and never fed into
 * status / auto_applied. Any failure (model error, bad JSON, non allow-listed action, bad confidence) yields empty.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "reconguard.ai.rag.enabled", havingValue = "true")
public class RagExplanationService {

    private static final Set<String> FIELDS = Set.of("explanation", "action", "confidence");
    private static final int MAX_EXPLANATION = 2000;

    private final RagChatClient client;
    private final ObjectMapper mapper;

    public RagExplanationService(RagChatClient client, ObjectMapper mapper) {
        this.client = client;
        this.mapper = mapper;
    }

    /** @return validated explanation serialised as JSON, or empty. */
    public Optional<String> explainAsJson(String failureContext, List<VectorMatchProjection> topMatches) {
        return explain(failureContext, topMatches).map(e -> {
            try {
                return mapper.writeValueAsString(e);
            } catch (JsonProcessingException ex) {
                return null;
            }
        });
    }

    public Optional<RagExplanation> explain(String failureContext, List<VectorMatchProjection> topMatches) {
        if (topMatches == null || topMatches.isEmpty()) {
            return Optional.empty();
        }
        try {
            return parse(client.complete(buildPrompt(failureContext, topMatches)));
        } catch (Exception ex) {
            log.warn("RAG explanation skipped: {}", ex.toString());
            return Optional.empty();
        }
    }

    String buildPrompt(String failureContext, List<VectorMatchProjection> matches) {
        StringBuilder sb = new StringBuilder();
        sb.append("You explain failed payment reconciliations. Use ONLY the known issues below.\n")
          .append("Reply with a single JSON object and nothing else: ")
          .append("{\"explanation\": string, \"action\": one of ")
          .append(AutoResolveGuardrails.ALLOWED_ACTIONS)
          .append(", \"confidence\": number between 0 and 1}.\n\nFailure:\n")
          .append(failureContext).append("\n\nKnown issues:\n");
        for (VectorMatchProjection m : matches) {
            sb.append("- ").append(m.getPatternName()).append(" (similarity ").append(m.getSimilarity())
              .append("): ").append(m.getDescription()).append(" Recommended: ")
              .append(m.getRecommendedAction()).append('\n');
        }
        return sb.toString();
    }

    Optional<RagExplanation> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode n = mapper.readTree(raw.trim());
            if (n == null || !n.isObject() || n.size() != FIELDS.size()) {
                return Optional.empty();
            }
            for (String f : FIELDS) {
                if (!n.has(f)) {
                    return Optional.empty();
                }
            }
            JsonNode ex = n.get("explanation");
            JsonNode ac = n.get("action");
            JsonNode co = n.get("confidence");
            if (!ex.isTextual() || !ac.isTextual() || !co.isNumber()) {
                return Optional.empty();
            }
            String text = ex.asText().trim();
            double conf = co.asDouble();
            if (text.isEmpty() || text.length() > MAX_EXPLANATION || conf < 0 || conf > 1) {
                return Optional.empty();
            }
            String action = ac.asText().trim().toUpperCase(Locale.ROOT);
            if (!AutoResolveGuardrails.ALLOWED_ACTIONS.contains(action)) {
                return Optional.empty();
            }
            return Optional.of(new RagExplanation(text, action, conf));
        } catch (JsonProcessingException ex) {
            return Optional.empty();
        }
    }
}
