package com.smart.integration.ai;

/** Implementations own authentication and may be called concurrently for different sessions. */
@FunctionalInterface
public interface ChatProvider {
    /** Returns the assistant's text. A failed call does not advance conversation history. */
    String reply(ChatRequest request) throws Exception;
}
