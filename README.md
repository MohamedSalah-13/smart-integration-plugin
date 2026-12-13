# Smart Integration Plugin

**English** | [العربية](README.ar.md)

[![Maven Central](https://img.shields.io/maven-central/v/io.github.mohamedsalah-13/smart-integration-plugin)](https://central.sonatype.com/artifact/io.github.mohamedsalah-13/smart-integration-plugin)

[![CI](https://github.com/MohamedSalah-13/smart-integration-plugin/actions/workflows/test.yml/badge.svg)](https://github.com/MohamedSalah-13/smart-integration-plugin/actions/workflows/test.yml) ![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white) ![AI](https://img.shields.io/badge/AI-OpenAI%20·%20Gemini%20·%20Claude%20·%20Ollama-412991?logo=openai&logoColor=white) ![WhatsApp](https://img.shields.io/badge/WhatsApp-API-25D366?logo=whatsapp&logoColor=white) [![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

## About

Smart Integration Plugin is a Java library for chat and WhatsApp messaging. Configure either service on the same client. Spring Boot applications can use the optional starter to configure and inject the client.

- **AI chat** supports OpenAI, Google Gemini, Anthropic Claude, Groq, and local models served by Ollama.
- **WhatsApp messaging** supports UltraMsg, Meta Cloud API, WaSenderAPI, and gateways that accept JSON with Bearer authentication.

The library is built with Java 21 and Maven. [CHANGELOG.md](CHANGELOG.md) lists what changed in each release.

## Requirements

- Java 21+
- Maven or Gradle to consume the library. To build it or run the examples, use the Maven wrapper in the repository root (`./mvnw`, or `mvnw.cmd` on Windows), which downloads Maven 3.10.2 on first use. An installed Maven 3.9 or later also works.

## Installation

Version **1.4.0** is available on [Maven Central](https://central.sonatype.com/artifact/io.github.mohamedsalah-13/smart-integration-plugin/1.4.0).

### Maven

Add the dependency inside `<dependencies>` in your project's `pom.xml`.

```xml
<dependency>
    <groupId>io.github.mohamedsalah-13</groupId>
    <artifactId>smart-integration-plugin</artifactId>
    <version>1.4.0</version>
</dependency>
```

### Gradle

Declare Maven Central in your repositories and add the dependency to your module. This syntax works in both `build.gradle` and `build.gradle.kts`.

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.mohamedsalah-13:smart-integration-plugin:1.4.0")
}
```

If you used the locally installed library under the old group ID `com.smart.integration`, update the dependency coordinates. Java imports still start with `com.smart.integration`.

> The library uses the SLF4J API. To see its logs, configure a logging backend such as Logback or slf4j-simple in your application.

## Quick start

```java
import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIProvider;
import com.smart.integration.whatsapp.WhatsAppProvider;

SmartIntegrationClient client = new SmartIntegrationClient.Builder()
        .withAI(AIProvider.OPENAI, System.getenv("OPENAI_API_KEY"))
        .withAIModel("gpt-4o-mini") // Optional model override
        .withAIMaxTokens(1000) // Optional limit on tokens per reply (1.4.0 and later)
        .withAIRetries(2) // Optional: send again after a rate limit, outage, or timeout (1.4.0 and later)
        .withSystemPrompt("You are a helpful assistant. Keep replies short.")
        .withWhatsApp(WhatsAppProvider.ULTRAMSG,
                "https://api.ultramsg.com/instanceXXXX/messages/chat",
                System.getenv("ULTRAMSG_TOKEN"))
        .build();

String phoneNumber = "+201234567890";
var result = client.sendWhatsAppMessage(phoneNumber, "Welcome!");
if (!result.success()) {
    System.err.println("WhatsApp send failed with status " + result.statusCode());
}
String messageId = result.messageId(); // The provider's ID for the accepted message, when it returns one

// Use the default session for a single-user application.
String reply = client.askAI("What is the capital of Egypt?");

// Give each user a separate session in a multi-user bot.
String replyForUser = client.askAI(phoneNumber, "Summarize my last order.");
client.clearAIChat(phoneNumber); // Start a fresh conversation for this user.
```

From 1.4.0, configuration mistakes fail when you build the client, not on the first message. `build()` rejects a missing API key for any provider except `LOCAL`, and `withWhatsApp(...)` rejects a URL that is not an absolute `http` or `https` URL. A built-in sender you call directly reports a bad URL or token as a failed `SendResult` instead of throwing.

Without `withSystemPrompt(...)`, each conversation starts with `SmartIntegrationClient.Builder.DEFAULT_SYSTEM_PROMPT`: "You are a helpful assistant. Keep replies short." Version 1.3.0 and earlier sent an Arabic prompt with the same meaning. A blank prompt sends none.

From 1.4.0, `SmartIntegrationClient` is `AutoCloseable`. `close()` waits for requests in progress, then closes the HTTP clients the client created, including the sender your `withWhatsAppSender(...)` factory made. A `ChatProvider` you pass to `withAIProvider(...)` belongs to your application and stays open. After `close()`, `askAI` and the send methods throw `IllegalStateException`. Spring Boot closes the starter's client when the application context closes.

Messages in one session are answered one at a time, and different sessions run in parallel. From 1.4.0, a virtual thread waiting for a reply no longer pins its carrier thread.

## REST API for Python, .NET, and Node.js

### Run the Windows demo with Java 21 (no Maven required)

1. Install Java 21. If you have several Java versions, set `JAVA_HOME` to your Java 21 installation folder.
2. Download both files from REST API 1.0.0-beta.5 into the same folder and keep their original names: [executable JAR](https://github.com/MohamedSalah-13/smart-integration-plugin/releases/download/rest-api-v1.0.0-beta.5/smart-integration-rest-api-1.0.0-beta.5.jar) and [Windows launcher](https://github.com/MohamedSalah-13/smart-integration-plugin/releases/download/rest-api-v1.0.0-beta.5/start-demo.cmd).
3. Double-click `start-demo.cmd`. It picks an available local port and opens `/demo` in your browser. If the browser does not open, copy the URL printed in the console.
4. Try the Arabic chat or enter an order ID and phone number to preview a WhatsApp pickup notification. The preview sends no messages. Press `Ctrl+C` in the console to stop the demo.

### Run from source with Maven

Run the command below and open [the Arabic chat page](http://127.0.0.1:8083/demo) to try chat without Ollama or an API key. It echoes the current and previous messages from the same session.

```sh
./mvnw -f rest-api/pom.xml spring-boot:run "-Dspring-boot.run.profiles=demo"
```

Run the standalone HTTP service to call AI chat and send WhatsApp messages from another language. Start it with `./mvnw -f rest-api/pom.xml spring-boot:run`, then POST JSON to `/api/v1/ai/chat`, `/api/v1/whatsapp/messages`, or `/api/v1/whatsapp/templates`. The WhatsApp route requires the messaging profile and provider credentials. [Setup and client examples](rest-api/README.md)

## Spring Boot Starter

![Spring Boot binds application.yml to a SmartIntegrationClient bean](docs/images/spring-boot-configuration.png)

Add the [starter](https://central.sonatype.com/artifact/io.github.mohamedsalah-13/smart-integration-spring-boot-starter/1.4.0) to the dependencies of your Java 21 application on Spring Boot 3.5 or 4. Every change is tested on Spring Boot 3.5.16 and a current Spring Boot 4 release.

```xml
<dependency>
    <groupId>io.github.mohamedsalah-13</groupId>
    <artifactId>smart-integration-spring-boot-starter</artifactId>
    <version>1.4.0</version>
</dependency>
```

Configure the providers you need in `application.yml`.

```yaml
smart-integration:
  ai:
    provider: openai
    api-key: ${OPENAI_API_KEY:}
    model: gpt-4o-mini
    system-prompt: Write a short customer notification.
    max-tokens: 1000 # 1.4.0 and later
    retries: 2 # 1.4.0 and later
    timeout: 30s
  whatsapp:
    provider: generic
    endpoint: ${WHATSAPP_URL:}
    token: ${WHATSAPP_TOKEN:}
    timeout: 5s
```

Omit either section if your application only uses one service. AI accepts an optional full `endpoint` override and, from 1.4.0, an optional positive `max-tokens` limit. With `provider: local`, Ollama can run without an API key. WhatsApp requires the full send endpoint and token. Spring Boot creates a `SmartIntegrationClient` bean for constructor injection. An application-defined bean of the same type takes precedence.

![A ready order goes through the AI provider and then the WhatsApp provider](docs/images/order-notifications-flow.png)

The [Spring Boot order notifications example](examples/spring-boot-order-notifications/src/main/java/example/bootorders/OrderNotificationService.java) injects the client in a service and configures Ollama and a WhatsApp gateway in [application.yml](examples/spring-boot-order-notifications/src/main/resources/application.yml). Its test starts the application and uses local HTTP endpoints, so it runs without provider accounts.

```bash
./mvnw -f examples/spring-boot-order-notifications/pom.xml verify
```

## Add your own provider

The standalone [order notifications example](examples/order-notifications/src/main/java/example/orders/OrderNotifications.java) uses two providers defined in the consuming application. When an order is ready for pickup, its AI gateway writes a notification and its WhatsApp gateway sends it to the customer.

```java
var client = new SmartIntegrationClient.Builder()
        .withAIProvider(new OrderChatProvider(aiKey))
        .withAIEndpoint(aiUrl) // Full URI, including the operation path
        .withAITimeout(Duration.ofSeconds(8))
        .withAIModel("order-writer")
        .withWhatsAppSender(OrderSender::new, messagingUrl.toString(), messagingToken)
        .withWhatsAppTimeout(Duration.ofSeconds(3))
        .build();
```

- **AI**. Implement `ChatProvider.reply(ChatRequest)`. The request contains the model and a read-only, ordered list of messages. The library manages session history. Use `request.newHttpRequest()` to apply the configured endpoint and timeout, then add the authentication headers and payload your service expects. Before Java 26, the JDK applies that timeout only until the response headers arrive, so limit the time your provider spends reading the body. If you use another SDK, pass it `endpoint()` and `timeout()`. A custom provider receives a null model when the application leaves it unspecified and can supply its own default. It also sets its own reply limit: from 1.4.0, `build()` rejects `withAIMaxTokens` combined with `withAIProvider`.
- **WhatsApp**. Implement `WhatsAppSender` for a custom protocol. For a JSON gateway with Bearer authentication, extend `AbstractJsonWhatsAppSender` and override `buildPayload`. The builder calls the sender factory once per client and passes it the request timeout. The sender must apply that timeout, as the example does with `super(timeout)`. Override `extractMessageId` to return your gateway's message ID from its JSON response, and `sendTemplate` if your gateway has template messages. From 1.5.0, a 2xx answer whose JSON says `"success": false` is a failed send. If your gateway reports a rejected message another way, override `mapResponse`.

You can also configure built-in providers. For example, connect to an Ollama server on your internal network with the following settings.

```java
var localAI = new SmartIntegrationClient.Builder()
        .withAI(AIProvider.LOCAL, null)
        .withAIEndpoint(URI.create("http://ollama.internal:11434/api/chat"))
        .withAITimeout(Duration.ofSeconds(45))
        .build();
```

Timeouts apply to individual HTTP requests. From 1.5.0, the built-in providers and senders, and senders that extend `AbstractJsonWhatsAppSender`, apply them to the whole request, including the response body, so `close()` waits no longer than the timeouts allow. Earlier versions stopped counting when the response headers arrived. AI requests default to 60 seconds, or 120 seconds for Ollama. WhatsApp requests default to 15 seconds, or 20 seconds for UltraMsg. Set the full endpoint URI when building a client with a custom AI provider. For WhatsApp, supply the URL when registering the sender or selecting the provider.

Run the standalone example and its tests from the repository root.

```bash
./mvnw -f examples/order-notifications/pom.xml verify
```

Maven downloads the published library from Central on the first run. The [consumer tests](examples/order-notifications/src/test/java/example/orders/OrderNotificationsTest.java) exercise the notification flow and slow responses against a local HTTP server using test credentials.

## AI providers (`AIProvider`)

| Value | Service | API key required? | Reply limit field (1.4.0 and later) | Limit when unset |
|---|---|---|---|---|
| `OPENAI` | OpenAI Chat Completions | Yes | `max_completion_tokens` | 1000 |
| `GOOGLE_GEMINI` | Google Gemini | Yes | `generationConfig.maxOutputTokens` | The model's own limit |
| `ANTHROPIC` | Anthropic Claude | Yes | `max_tokens` | 1000 |
| `GROQ` | Groq's OpenAI-compatible API | Yes | `max_completion_tokens` | 1000 |
| `LOCAL` | Local Ollama instance (`localhost:11434`) | No | `options.num_predict` | Ollama's default: none, unless the model sets `num_predict` |

Providers may retire default models over time. Use `withAIModel(...)` to select a model supported by your provider.

From 1.4.0, `withAIMaxTokens(...)`, or `max-tokens` in the starter, sets the most tokens one reply may generate. The provider receives it in the field shown above. The value must be positive. For reasoning models it includes the tokens the model spends reasoning, so these models need a much higher limit, and large limits may also need a longer `withAITimeout(...)`. If the limit runs out before the model writes any text, `askAI` throws `AIServiceException` saying the output token limit was reached. A reply cut off after some text is returned, and the library logs a warning without the reply text.

From 1.4.0, an OpenAI-compatible server set with `withAIEndpoint(...)` must accept `max_completion_tokens`. Ollama's `/v1` endpoint ignores it, so use `AIProvider.LOCAL` with `/api/chat` for Ollama, or a custom `ChatProvider` for a server that needs another field.

Each session retains the last 10 completed question-and-answer pairs. The next request includes those turns, the optional system prompt, and the new question. Failed requests leave the history intact. Token usage depends on the model and the length of the messages.

Each client holds up to 1,000 sessions in memory. A session expires after 30 minutes of inactivity. Cleanup runs on the next chat request. At capacity, the client evicts the oldest idle session. If every session is busy, opening a new one throws `AIServiceException` and the caller can retry later. Sending a message and clearing history are serialized within each session.

When a chat request fails, `askAI` throws `AIServiceException`. `statusCode()` returns the provider's HTTP status, such as 401 for a rejected key or 429 for a rate limit. It returns `AIServiceException.NO_STATUS` when no complete response arrived. `isRetryable()` is true for statuses 408, 429, and 5xx, for timeouts and network failures, and when every session slot is busy. A provider that answers HTTP 200 without reply text, for example because it blocked the prompt or used its whole output token limit before writing, fails with status 200 and is not retryable.

```java
try {
    String reply = client.askAI(phoneNumber, "Summarize my last order.");
} catch (AIServiceException e) {
    if (e.isRetryable()) {
        // Rate limit, provider outage, or timeout. Send the same message again later.
    } else {
        System.err.println("AI request failed with status " + e.statusCode());
    }
}
```

From 1.4.0, `withAIRetries(n)`, or `retries` in the starter, sends a message up to `n` more times (at most 5) after a retryable failure. It waits for the provider's `Retry-After` when the error response has one, and otherwise a random wait of up to 1, 2, 4 and then 8 seconds. If the provider asks for more than 30 seconds, the library does not retry, and `retryAfter()` on the exception returns the requested wait. The session's history changes only when a reply arrives, and each attempt gets the full timeout. Without this setting, each message is sent once.

For built-in AI request failures, library logs include the provider, an independent request ID, and the HTTP status when available. For WhatsApp, log `statusCode()` in your application. The provider may include sensitive details in `errorMessage()`.

## WhatsApp providers (`WhatsAppProvider`)

| Value | Service |
|---|---|
| `ULTRAMSG` | UltraMsg (form-encoded) |
| `META_CLOUD` | Meta Cloud API (WhatsApp Business) |
| `WASENDER` | WaSenderAPI |
| `GENERIC` | JSON gateway accepting `phone` and `message` fields with an `Authorization: Bearer <token>` header |

Check the `WhatsAppSender.SendResult` returned by `sendWhatsAppMessage(phone, message)` for the success flag, status code, and error message. For an accepted message, `messageId()` returns the provider's message ID so you can match later delivery reports. Meta Cloud, WaSenderAPI, and UltraMsg return one. It is null for `GENERIC` and whenever the response carries no ID.

### When sending again is safe

From 1.5.0, `outcomeUnknown()` tells a message that was certainly not sent from one that may have reached your customer. The library never sends a WhatsApp message again by itself.

| Outcome | `success()` | `outcomeUnknown()` | Send again? |
|---|---|---|---|
| Accepted | `true` | `false` | No. The customer would get the message twice. |
| Not sent | `false` | `false` | Yes. It cannot duplicate the message, but fails again until you fix the cause. |
| Unknown | `false` | `true` | Not automatically. Check the provider's message log or delivery reports first. |

```java
var result = client.sendWhatsAppMessage(phoneNumber, "Your order is ready.");
if (result.outcomeUnknown()) {
    // The message may have been sent. Check with the provider before sending it again.
} else if (!result.success()) {
    // Certainly not sent. Fix the cause or wait, then send it again.
}
```

- **Not sent** covers an HTTP 4xx status, an answer that reports a failure, and a request that never left, for example because of a bad URL, a refused connection, or a failed TLS handshake. An UltraMsg answer reports a failure with an `error` field or `"sent": "false"`. All other built-in senders, and yours that extend `AbstractJsonWhatsAppSender`, look for `"success": false`.
- **Unknown** covers a timeout or lost connection after the request started, HTTP 5xx and other unexpected statuses, and an UltraMsg answer that is not JSON or holds both an `error` and `"sent": "true"`.
- **Accepted** does not mean delivered. UltraMsg, for example, [queues messages](https://docs.ultramsg.com/api/post/messages/chat) while your WhatsApp instance is not authorized and sends them once it is ready.
- A custom sender that builds results with `SendResult.fail(...)` or `SendResult.error(...)` gets the outcome from the status: 2xx and 4xx failures are not sent, and the rest are unknown. The five-argument `SendResult` constructor sets it directly.

### Template messages

Meta accepts free-form text only within 24 hours of the customer's last message. To notify a customer outside that window, send a template that Meta has approved for your WhatsApp Business account.

```java
import com.smart.integration.whatsapp.WhatsAppTemplate;

// Approved template body: "Order {{1}} is ready for pickup at {{2}}."
var sent = client.sendWhatsAppTemplate("+201234567890",
        WhatsAppTemplate.of("order_ready", "en_US", "A-17", "Cairo branch"));
```

Pass the template name and language exactly as registered. The values fill the body placeholders in order. Header and button variables are not supported. Only `META_CLOUD` sends templates. The other built-in providers throw `UnsupportedOperationException`.

## Tests

```bash
./mvnw test
```

Run it from the repository root to test the library and the Spring Boot starter. The tests cover provider payloads, failures, and concurrent access to chat history. They use a local mock HTTP server (`com.sun.net.httpserver`) and run without live provider accounts.

## Build

```bash
./mvnw package
```

The root `pom.xml` is the parent of the library in `library/` and the starter in `spring-boot-starter/`, and its `revision` property sets the version of both. Between releases it ends in `-SNAPSHOT`, so a local build never replaces a published version in your Maven repository. The library JAR is written to `library/target/`.

## Publishing to Maven Central

### One-time publisher setup

1. Sign in to Central with the repository owner's GitHub account, verify the `io.github.mohamedsalah-13` namespace, and generate a Portal user token. [Namespace verification](https://central.sonatype.org/register/namespace/) · [Generate a token](https://central.sonatype.org/publish/generate-portal-token/)
2. Prepare an OpenPGP signing key and publish its public key to a supported keyserver, such as `keyserver.ubuntu.com`, so Central can verify signatures. [Signing key guide](https://central.sonatype.org/publish/requirements/gpg/)
3. Add the following [repository secrets for GitHub Actions](https://github.com/MohamedSalah-13/smart-integration-plugin/settings/secrets/actions).

| Secret | Value |
|---|---|
| `CENTRAL_USERNAME` | Username generated with the Central user token |
| `CENTRAL_PASSWORD` | Password generated with the same token |
| `MAVEN_GPG_KEY` | Full ASCII-armored private key, including line breaks, exported with `gpg --armor --export-secret-keys <fingerprint>` |
| `MAVEN_GPG_PASSPHRASE` | Passphrase for the signing key |

### Publish a release

First check that the real AI providers accept the requests the library builds, including the reply token limit. `LiveProviderCheck` sends two short requests to each provider whose key is set (`OPENAI_API_KEY`, `GROQ_API_KEY`, `ANTHROPIC_API_KEY`, `GEMINI_API_KEY`; `OLLAMA_MODEL` adds a local Ollama), billed to those keys. It never runs in the normal build.

```bash
./mvnw -pl library test -Dtest=LiveProviderCheck
```

Set `revision` in the root `pom.xml` to the new version without `-SNAPSHOT`, and set `smart-integration.version` in both example POMs to the same version. Push the changes and publish a GitHub release from that commit. The tag must match the new version and may include a leading `v`. After the release, set `revision` to the next version with `-SNAPSHOT`. [Create a release](https://github.com/MohamedSalah-13/smart-integration-plugin/releases/new)

GitHub Actions checks the tag against `revision` and tests the library, the starter, and both examples. It signs the parent POM, the library, and the starter, and publishes them with their sources and Javadoc as one deployment. Once Central has published them, it runs the Spring Boot example against a fresh Maven repository. [Release workflow](https://github.com/MohamedSalah-13/smart-integration-plugin/actions/workflows/publish.yml) · [Central deployments](https://central.sonatype.com/publishing/deployments)

## License

This project is licensed under the [Apache License 2.0](LICENSE).
