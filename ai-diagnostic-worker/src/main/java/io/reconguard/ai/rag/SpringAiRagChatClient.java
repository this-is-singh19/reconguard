package io.reconguard.ai.rag;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Only created when reconguard.ai.rag.enabled=true. A ChatModel bean also requires spring.ai.model.chat=ollama
 * (default is none, so startup is unaffected while the flag is off). Missing model => exception => no explanation.
 */
@Component
@ConditionalOnProperty(name = "reconguard.ai.rag.enabled", havingValue = "true")
public class SpringAiRagChatClient implements RagChatClient {

    private final ObjectProvider<ChatModel> chatModel;

    public SpringAiRagChatClient(ObjectProvider<ChatModel> chatModel) {
        this.chatModel = chatModel;
    }

    @Override
    public String complete(String prompt) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null) {
            throw new IllegalStateException("No ChatModel configured (set spring.ai.model.chat)");
        }
        return model.call(prompt);
    }
}
