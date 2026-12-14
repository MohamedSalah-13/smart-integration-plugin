# Changelog

Changes to the library (`smart-integration-plugin`) and the Spring Boot starter (`smart-integration-spring-boot-starter`), which share a version. The standalone REST API has its own versions; see its [GitHub releases](https://github.com/MohamedSalah-13/smart-integration-plugin/releases).

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [1.5.0] — 2026-12-14

### Added

- The starter officially supports Spring Boot 4 as well as 3.5. Every pull request tests one starter JAR on 3.5.16 and on a current Spring Boot 4 release. Releases are still built against 3.5.16, so the starter does not change the Spring Boot version of a 3.5 application.
- `SendResult.outcomeUnknown()` says whether a failed WhatsApp send may still have reached the customer. A result is now accepted (`success()`), certainly not sent (both false), or unknown. Sending again is safe only when the message was certainly not sent. The README lists which failures belong to which outcome.

### Changed

These can change how an existing application behaves:

- **A 2xx answer that reports a failure is a failed `SendResult`.** This covers `"sent": "false"` from UltraMsg, and `"success": false` for every other built-in sender and for senders that extend `AbstractJsonWhatsAppSender`. These sends used to return `success()` true, so code that handles failures can now run for them. An answer without the flag keeps its old result. A custom sender whose gateway uses `success` for something else can override `mapResponse`. An override that does not call `super.mapResponse` is not affected.
- `SendResult` has a fifth component, `outcomeUnknown`. The three-argument and four-argument constructors and the factory methods remain, but record patterns need the extra component, and `toString()` and JSON written from the record include it.

### Fixed

- An UltraMsg error sent as a JSON array or object keeps its reason in `errorMessage()`. It used to end after `UltraMsg error: `.
- **`withAITimeout(...)` and `withWhatsAppTimeout(...)` cover the whole request, including the response body.** They used to stop counting when the response headers arrived, so a provider that then went silent held the calling thread, the AI session and `close()` without a limit. The library now cancels such a request and reports it like any other timeout: a retryable `AIServiceException` with `NO_STATUS`, or a failed `SendResult`. A reply that takes longer than the timeout to arrive in full now fails too, so raise the timeout if your provider answers slowly. A custom `ChatProvider` makes its own HTTP calls and still has to limit them itself.

## [1.4.0] — 2026-12-10

### Added

- `withAIMaxTokens(...)` and `smart-integration.ai.max-tokens` set the most tokens one reply may generate. OpenAI and Groq receive it as `max_completion_tokens`, Anthropic as `max_tokens`, Gemini as `generationConfig.maxOutputTokens`, and Ollama as `options.num_predict`. Without it, OpenAI, Groq and Anthropic still receive 1000.
- `withAIRetries(n)` and `smart-integration.ai.retries` send a message up to `n` more times (at most 5) after a retryable failure: HTTP 408, 429 and 5xx, timeouts, and network failures. They wait for the provider's `Retry-After`, or a random wait of up to 1, 2, 4 and then 8 seconds. Off by default.
- `AIServiceException.retryAfter()` returns the wait the provider asked for, for applications that retry themselves.
- `SmartIntegrationClient`, `AIService` and `WhatsAppSender` are `AutoCloseable`. `close()` waits for requests in progress, then closes the HTTP clients they created. Spring Boot closes the starter's client with the application context.
- `SmartIntegrationClient.Builder.DEFAULT_SYSTEM_PROMPT` names the default system prompt.

### Changed

These can change how an existing application behaves:

- **OpenAI and Groq receive `max_completion_tokens` instead of `max_tokens`**, which reasoning models reject. An OpenAI-compatible server set with `withAIEndpoint(...)` must accept the new field. Ollama's `/v1` endpoint ignores it, so use `AIProvider.LOCAL` with `/api/chat` for Ollama.
- **A reply with blank text now throws `AIServiceException`** instead of returning an empty string. If the model used its whole output token limit before writing, the message says so. A reply cut off after some text is still returned, and the library logs a warning.
- **The default system prompt is English:** "You are a helpful assistant. Keep replies short." 1.3.0 sent the same meaning in Arabic. Set `withSystemPrompt(...)` or `system-prompt` for replies in another language.
- **Configuration mistakes fail when the client is built.** `build()`, and the `AIService` constructor, reject a missing API key for every provider except `LOCAL` instead of failing on the first message. `withWhatsApp(...)` rejects a URL that is not an absolute `http` or `https` URL.
- A built-in WhatsApp sender called directly with a bad URL or token returns a failed `SendResult` instead of throwing. The result does not repeat the token.
- `SmartIntegrationProperties.Ai` has two more components, `maxTokens` and `retries`. 1.3.0's six-argument constructor still works.
- Gson 2.15.0, Jackson databind 2.23.0 and SLF4J 2.0.20, from Gson 2.10.1, Jackson 2.15.2 and SLF4J 2.0.16.

### Fixed

- An interrupted WhatsApp send restores the thread's interrupt status. The senders used to clear it.
- A virtual thread waiting for an AI reply no longer pins its carrier thread on Java 21. Each session now holds a `ReentrantLock` instead of a monitor.

### Build

- A parent POM (`smart-integration-parent`) builds the library from `library/` and the starter, and publishes all three to Maven Central in one deployment.
- The Maven wrapper (`./mvnw`, Maven 3.10.2) builds the project, and Dependabot proposes dependency updates every week.
- Every pull request builds the Maven Central bundle without signing or uploading it, and checks that it holds the POMs, JARs, sources, Javadoc and checksums Central requires.
- `LiveProviderCheck` confirms before a release that the real AI providers accept the library's requests and apply the reply token limit. It runs only on request, for the providers whose keys are set.

## [1.3.0] — 2026-12-06

### Added

- `AIServiceException.statusCode()` and `isRetryable()` tell a rejected key (401) from a rate limit (429), and say whether sending the same message again later can succeed.
- `SendResult.messageId()` returns the provider's ID for an accepted WhatsApp message from Meta Cloud, WaSenderAPI and UltraMsg. Custom senders can override `extractMessageId`.
- `sendWhatsAppTemplate(phone, WhatsAppTemplate.of(name, language, values...))` sends an approved template through `META_CLOUD`, for notifications outside the 24-hour customer service window.

### Changed

- A provider response with HTTP 200 but no reply text, such as a blocked prompt, fails with a clear message and status 200. Reply text is read past reasoning and tool blocks in Anthropic and Gemini responses.
- `SendResult` has a fourth component, `messageId`. The three-argument constructor remains, but record patterns need the extra component.

## [1.2.0] — 2026-12-03

### Added

- An optional Spring Boot starter, configured in `application.yml`, that provides `SmartIntegrationClient` for constructor injection.
- A Spring Boot order notifications example.

### Changed

- The license is now the Apache License 2.0.
- The English README is the default, with an Arabic guide in `README.ar.md`.

## [1.1.0] — 2026-12-02

### Added

- Application-defined AI providers (`ChatProvider`) and WhatsApp senders.
- Configurable service endpoints and request timeouts.
- Bounded conversation history per session.
- A standalone Java consumer example.

[Unreleased]: https://github.com/MohamedSalah-13/smart-integration-plugin/compare/v1.5.0...HEAD
[1.5.0]: https://github.com/MohamedSalah-13/smart-integration-plugin/compare/v1.4.0...v1.5.0
[1.4.0]: https://github.com/MohamedSalah-13/smart-integration-plugin/compare/v1.3.0...v1.4.0
[1.3.0]: https://github.com/MohamedSalah-13/smart-integration-plugin/compare/v1.2.0...v1.3.0
[1.2.0]: https://github.com/MohamedSalah-13/smart-integration-plugin/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/MohamedSalah-13/smart-integration-plugin/releases/tag/v1.1.0
