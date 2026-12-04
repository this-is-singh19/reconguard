package io.reconguard.ai.rag;

/** G4.8 seam over the chat model: one prompt in, raw text out. Tests supply a fake. */
public interface RagChatClient {
    String complete(String prompt);
}
