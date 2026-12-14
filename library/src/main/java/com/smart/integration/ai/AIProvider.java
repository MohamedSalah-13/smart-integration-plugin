package com.smart.integration.ai;

/**
 * The built-in AI providers, each with its default endpoint and model. Providers retire models often, so set the
 * model with {@code withAIModel(...)} rather than relying on the default for long.
 */
public enum AIProvider {

    OPENAI("https://api.openai.com/v1/chat/completions", "gpt-4o-mini"),
    GOOGLE_GEMINI("https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent", "gemini-3.6-flash"),
    ANTHROPIC("https://api.anthropic.com/v1/messages", "claude-haiku-4-5-20251001"),
    GROQ("https://api.groq.com/openai/v1/chat/completions", "openai/gpt-oss-20b"),
    LOCAL("http://localhost:11434/api/chat", "llama3.1");

    private final String apiUrlTemplate;
    private final String defaultModel;

    AIProvider(String apiUrlTemplate, String defaultModel) {
        this.apiUrlTemplate = apiUrlTemplate;
        this.defaultModel = defaultModel;
    }

    /** The model used when the application sets none. */
    public String getDefaultModel() {
        return defaultModel;
    }

    /**
     * Returns the provider's request URL for {@code model}. Some providers, such as Gemini, put the model in the
     * URL, so it is built per model.
     */
    public String buildApiUrl(String model) {
        return apiUrlTemplate.contains("%s") ? String.format(apiUrlTemplate, model) : apiUrlTemplate;
    }
}
