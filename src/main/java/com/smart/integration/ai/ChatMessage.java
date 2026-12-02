package com.smart.integration.ai;

/** One conversation message, with role "system", "user", or "assistant". */
public record ChatMessage(String role, String content) {}
