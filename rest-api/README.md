# Smart Integration REST API

A standalone Java 21 HTTP service built on the published `smart-integration-spring-boot-starter:1.5.0`. Clients send JSON over HTTP. Provider endpoints, credentials, and conversation history stay on the server.

## Run locally

**Windows release.** Download the JAR and `start-demo.cmd` from the [REST API beta release](https://github.com/MohamedSalah-13/smart-integration-plugin/releases/tag/rest-api-v1.0.0-beta.6) into the same folder. With Java 21 installed, double-click the script. It starts the local demo on an available port and opens `/demo` in your browser. The console also prints the URL. Press Ctrl+C in the console to stop the demo. No Maven installation is required.

**Try chat without an account.** The `demo` Spring profile runs a chat-only service on `127.0.0.1:8083`. Its local reply echoes your message and recalls the previous message in the same session. It uses no language model or external service.

From the repository root:

```sh
mvn -f rest-api/pom.xml spring-boot:run "-Dspring-boot.run.profiles=demo"
```

Open [the Arabic chat page](http://127.0.0.1:8083/demo) in your browser. Select **محادثة جديدة** to start an independent session. The page is available only in the demo profile.

Under **محاكاة إشعار واتساب**, enter an order ID and an international phone number, then select **معاينة إشعار الاستلام**. The local preview shows the recipient and pickup message. It requires no WhatsApp account and sends no messages.

To try the same API in a second Windows terminal (Cmder with cmd.exe):

```cmd
curl.exe -H "Content-Type: application/json" -d "{\"sessionId\":\"demo-1\",\"message\":\"Hello\"}" http://127.0.0.1:8083/api/v1/ai/chat
curl.exe -H "Content-Type: application/json" -d "{\"sessionId\":\"demo-1\",\"message\":\"Hello again\"}" http://127.0.0.1:8083/api/v1/ai/chat
```

**Cloud AI on Windows.** From Cmder or PowerShell in the repository root, start a cloud-backed instance on port 8083. This requires internet access and an API key from the selected provider. The launcher reads the provider's environment variable or prompts for the key with input hidden.

```cmd
powershell -NoProfile -File rest-api\run-cloud.ps1 -Provider openai
```

Provider choices are `openai`, `google_gemini`, `anthropic`, and `groq`. Use `-Model` to select a model your account supports and `-Port` to change the listener. For this instance use `http://127.0.0.1:8083` in the client examples below.

From the repository root, start the API with Maven. The default AI provider is Ollama at `http://localhost:11434/api/chat`. For real chat replies, start Ollama with the `llama3.1` model installed or configure another model using `SMART_INTEGRATION_AI_MODEL`.

```sh
mvn -f rest-api/pom.xml spring-boot:run
```

The API listens on `http://127.0.0.1:8080`. Since 1.0.0-beta.2, both chat and WhatsApp require an application key outside the local `demo` profile. The 1.0.0-beta.1 JAR accepts requests without a key, so replace it before running anything other than the demo. [Permissions](#permissions) and the [request size limit](#request-size) need 1.0.0-beta.5 or later. Earlier JARs ignore their settings. [Upgrading from an earlier beta](#upgrading-to-100-beta6) Use HTTPS when accessing the API across machines.

### Application keys

Before starting the server, set one unique random secret per application. For example, use the environment variables `INTEGRATION_API_KEYS_ORDERS` and `INTEGRATION_API_KEYS_SUPPORT` for two applications. Alternatively, use an external Spring Boot configuration file with references to secrets:

```yaml
integration:
  api:
    keys:
      orders: ${ORDERS_APP_KEY}
      support: ${SUPPORT_APP_KEY}
```

Set every variable the file refers to. If a key's variable is missing, the service does not start, and the error names the application. A key itself must not contain `${`.

**With the 1.0.0-beta.2 to 1.0.0-beta.5 JARs, add a colon: `${ORDERS_APP_KEY:}`.** Without it, those JARs start even when the variable is missing, and they accept the text `${ORDERS_APP_KEY}` itself as the key. With the colon they refuse to start.

Give each client only its own key. In the examples below, set the client's `APP_API_KEY` environment variable to that value. Send it in the `X-API-Key` header on every request. Missing or unknown keys return HTTP 401, including when no keys are configured. Each application keeps its chat history in its own store, so both clients can use the same `sessionId` and one application's conversations never push out another's. Keep the application ID when rotating its key. The local demo runs without keys.

Each application may send 60 requests per minute across all routes. The minute starts with the application's first request. Further requests return HTTP 429 with a `Retry-After` header giving the seconds until the allowance resets. Requests with a missing or unknown key do not count. Requests refused for a missing permission do count. To change the allowance, set `integration.api.requests-per-minute` or the environment variable `INTEGRATION_API_REQUESTSPERMINUTE` to a whole number of at least 1 before starting the server. The allowance is counted in memory by each running instance.

### WhatsApp and other providers

To enable WhatsApp, set these variables **before starting the service**. This PowerShell example assumes you have set `WHATSAPP_TOKEN` in your environment to your provider's actual token.

```powershell
$env:SPRING_PROFILES_ACTIVE = 'whatsapp'
$env:WHATSAPP_URL = 'https://your-gateway.example/messages'
$env:WHATSAPP_PROVIDER = 'generic'
mvn -f rest-api/pom.xml spring-boot:run
```

The generic provider sends JSON fields `phone` and `message` with Bearer authentication. Configure other built-in AI and WhatsApp providers through the starter's `smart-integration` settings. For example, set `SMART_INTEGRATION_AI_PROVIDER=openai`, `SMART_INTEGRATION_AI_API_KEY`, and `SMART_INTEGRATION_AI_MODEL` together. [Application configuration](src/main/resources/application.yml) · [Starter settings](../README.md#spring-boot-starter)

### AI replies

These settings apply to every application. Set them before starting the service.

| Environment variable | Setting | Effect |
|---|---|---|
| `SMART_INTEGRATION_AI_MAX_TOKENS` | `smart-integration.ai.max-tokens` | The most tokens one reply may generate. Without it, each provider's [default limit](../README.md#ai-providers-aiprovider) applies. Reasoning models need a much higher limit than the default. |
| `SMART_INTEGRATION_AI_RETRIES` | `smart-integration.ai.retries` | How many more times, from 0 to 5, to send a message after a provider rate limit, outage, or timeout. Without it, each message is sent once. |
| `SMART_INTEGRATION_AI_SYSTEM_PROMPT` | `smart-integration.ai.system-prompt` | The instructions sent before each conversation, for example to reply in Arabic. The default asks for short, helpful replies. |

The first two need 1.0.0-beta.5 or later.

Before a retry the service waits as long as the provider asks, or up to 8 seconds when it does not say. If the provider asks for more than 30 seconds, the request fails without a retry. Each attempt has its own AI timeout, 60 seconds unless you change `smart-integration.ai.timeout`. Give your HTTP clients a timeout that covers every attempt and wait. A chat request counts once against the application's allowance, however many times it is sent to the provider.

### Upgrading to 1.0.0-beta.6

1.0.0-beta.6 runs on Spring Boot 4.2 and starter 1.5.0. The 1.0.0-beta.5 JAR runs on Spring Boot 3.5.16, which no longer receives free updates. Java 21, the routes, the settings on this page, and the success responses stay the same. These details differ:

- **Keys without a value.** The service does not start when an [application key](#application-keys) refers to a variable that is not set. Earlier JARs accepted the text of the reference as the key. A key that itself contains `${` is refused too.
- **WhatsApp failures in a 2xx answer.** A provider answer with HTTP 2xx that reports a failure returns HTTP 502. Earlier JARs returned HTTP 200 with `accepted` set to `true`. This covers `"sent": "false"` from UltraMsg and `"success": false` from the other providers.
- **Failed WhatsApp sends.** Their HTTP 502 problem detail has a new field, `outcomeUnknown`, which says whether sending the message again is safe. [Failed WhatsApp sends](#failed-whatsapp-sends)
- **Timeouts.** The AI and WhatsApp timeouts now include receiving the whole answer. Earlier JARs stopped counting when the response headers arrived, so a provider that went silent in the middle of an answer held the request without a limit. An answer that takes longer than the timeout to arrive in full now returns HTTP 502, so raise `smart-integration.ai.timeout` (60 seconds) or `smart-integration.whatsapp.timeout` (10 seconds in the `whatsapp` profile) if your provider answers slowly.
- **Malformed media types.** A `Content-Type` with a parameter that has no value or appears twice, such as `application/json; charset`, returns HTTP 415. An `Accept` header with the same mistake returns 406. Both were accepted before.
- **Deeply nested JSON.** A request body nested more than 500 levels deep returns HTTP 400. The limit was 1,000.
- **Emoji in responses.** They arrive as UTF-8 characters instead of `\uXXXX` escapes. JSON parsers read both the same way.
- **Other Spring settings.** If you set Spring properties that this page does not list, check them against the [Spring Boot 4 migration guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide) and the [4.2 release notes](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.2-Release-Notes).

### Upgrading to 1.0.0-beta.5

- **OpenAI-compatible servers.** With `provider` set to `openai` or `groq`, the service sends `max_completion_tokens` instead of `max_tokens`. A server you set in `smart-integration.ai.endpoint` must accept it. For Ollama, use `provider: local` with its `/api/chat` endpoint.
- **Empty replies.** A provider answer without reply text returns HTTP 502. Earlier JARs returned HTTP 200 with an empty `reply`. The usual cause is a reasoning model that used its whole token limit before writing, so raise `SMART_INTEGRATION_AI_MAX_TOKENS`. The server log names the cause.
- **Default system prompt.** It is now in English. Earlier JARs sent the same instructions in Arabic. Set `SMART_INTEGRATION_AI_SYSTEM_PROMPT` to keep replies in Arabic.
- **Conversation limit.** Each application has its own 1,000 conversations. In 1.0.0-beta.2 to beta.4, histories were separate but all applications shared one limit.

### Permissions

By default an application may use every route. To limit one, list the operations it may use:

```yaml
integration:
  api:
    permissions:
      support: [chat]
      orders: [whatsapp]
```

`chat` covers `/api/v1/ai/chat`, and `whatsapp` covers `/api/v1/whatsapp/messages` and `/api/v1/whatsapp/templates`. An application without an entry keeps every operation. As an environment variable, use `INTEGRATION_API_PERMISSIONS_SUPPORT=chat` and separate several operations with commas. The service does not start if an entry names an unknown operation, lists none, or belongs to an application without a key. A request for an operation the application lacks returns HTTP 403 with a problem detail before its body is read, and nothing is sent to a provider.

### Request size

The service reads at most 131,072 bytes (128 KiB) of a request body under `/api/`. That fits the largest valid request, a template send with 20 values of 1,024 characters, even from a client that escapes every character as `\uXXXX`. A larger body returns HTTP 413 with a problem detail before it is parsed, whether the client declares its `Content-Length` or streams it in chunks. To change the limit, set `integration.api.max-request-bytes` or the environment variable `INTEGRATION_API_MAXREQUESTBYTES` to a whole number of at least 1 before starting the server. The limit also applies in the demo. It is checked before the key, so these requests do not count against the allowance.

## HTTP contract

Send `Content-Type: application/json`. Every operation returns HTTP 200 on success.

| POST route | Request body | Example success response |
|---|---|---|
| `/api/v1/ai/chat` | `{"sessionId":"order-A17","message":"Write a pickup reminder."}` | `{"reply":"Your order is ready for pickup."}` |
| `/api/v1/whatsapp/messages` | `{"phone":"+201111111111","message":"Your order is ready."}` | `{"accepted":true,"providerStatusCode":200,"messageId":"wamid.HBgL..."}` |
| `/api/v1/whatsapp/templates` | `{"phone":"+201111111111","template":"order_ready","language":"ar","values":["A-17"]}` | `{"accepted":true,"providerStatusCode":200,"messageId":"wamid.HBgL..."}` |

Reuse the same session ID for follow-up messages in one conversation. Use a distinct ID per conversation (1–128 characters). A chat `message` may contain up to 8,000 characters. History is held in memory by each running instance, up to 1,000 conversations per application. A conversation idle for 30 minutes expires, and when an application reaches the limit its longest-idle conversation is dropped. For WhatsApp, `phone` must be in international format: a plus sign followed by 7 to 15 digits with no spaces, such as `+201111111111`. Its `message` may contain up to 4,096 characters. `accepted` indicates the provider accepted the request. Delivery to the handset is a separate event. `messageId` is the provider's ID for the accepted message, for matching its delivery reports. Meta Cloud, WaSenderAPI, and UltraMsg return one. The field is absent when the provider returns none, as with `generic`.

Meta accepts free-form text only within 24 hours of the customer's last message. To notify a customer outside that window, send an approved template through `/api/v1/whatsapp/templates`. This route needs `WHATSAPP_PROVIDER=meta_cloud`. With any other provider it returns HTTP 501 and sends nothing. `template` is the registered template name (lowercase letters, digits, and underscores) and `language` its registered language code, such as `ar` or `en_US`. The optional `values` fill the body placeholders in order: up to 20 values of up to 1,024 characters each. Header and button variables are not supported.

Invalid, blank, or oversized fields return HTTP 400 before any provider is called. A body over the [size limit](#request-size) returns 413, and an operation the application is not [permitted](#permissions) returns 403. Provider failures, including an answer without reply text, return 502 with a generic problem detail. Calling an unconfigured service returns 503. Provider credentials belong in server configuration and are never required in client payloads.

### Failed WhatsApp sends

From 1.0.0-beta.6, the HTTP 502 problem detail for a failed message or template send has one more field, `outcomeUnknown`:

```json
{"type":"about:blank","title":"Bad Gateway","status":502,"detail":"Provider request failed.","instance":"/api/v1/whatsapp/messages","outcomeUnknown":false}
```

- `false`: the message was certainly not sent. The provider refused it with HTTP 4xx or reported a failure, or the request never left the service. Sending it again cannot duplicate it, but fails again until the cause is fixed.
- `true`: the message may have reached the customer, for example when the connection timed out or broke after the request was sent, the provider answered with HTTP 5xx, or its answer was unclear. Check the provider's message log or delivery reports before sending it again, or the customer may get it twice.

The service never sends a WhatsApp message again by itself. [Which answers count as failures](../README.md#when-sending-again-is-safe)

### Audit log

The `smart.integration.audit` logger writes one INFO line for each chat request, WhatsApp send, and template send that reaches a provider, one WARN line when an application first exceeds its allowance in a minute, and one WARN line for each request refused for a missing permission. Each line names the application ID. It never contains message text, template values, session IDs, or keys, and it shows only the last four digits of the recipient:

```text
whatsapp app=orders to=***1111 chars=20 accepted=true providerStatus=202
whatsapp-template app=orders to=***1111 template=order_ready values=1 accepted=true providerStatus=200
chat app=support chars=24 outcome=ok
rate-limited app=orders retryAfterSeconds=42
forbidden app=support operation=whatsapp
```

## Python 3

```python
import json
import os
from urllib.request import Request, urlopen

request = Request(
    "http://127.0.0.1:8080/api/v1/ai/chat",
    data=json.dumps({"sessionId": "order-A17", "message": "Write a pickup reminder."}).encode(),
    headers={"Content-Type": "application/json", "X-API-Key": os.environ["APP_API_KEY"]},
)
with urlopen(request, timeout=70) as response:
    print(json.load(response)["reply"])
```

## .NET

In a console project, enable the WhatsApp profile on the server and replace the sample recipient with your intended recipient before running.

```csharp
using System.Net.Http.Json;

using var http = new HttpClient();
http.DefaultRequestHeaders.Add("X-API-Key", Environment.GetEnvironmentVariable("APP_API_KEY"));
using var response = await http.PostAsJsonAsync(
    "http://127.0.0.1:8080/api/v1/whatsapp/messages",
    new { phone = "+201111111111", message = "Your order is ready." });
response.EnsureSuccessStatusCode();
Console.WriteLine(await response.Content.ReadAsStringAsync());
```

## Node.js

Save as `chat.mjs` and run with Node.js 18+.

```javascript
const response = await fetch("http://127.0.0.1:8080/api/v1/ai/chat", {
  method: "POST",
  headers: { "Content-Type": "application/json", "X-API-Key": process.env.APP_API_KEY },
  body: JSON.stringify({ sessionId: "order-B21", message: "Write a pickup reminder." })
});
if (!response.ok) throw new Error(`Chat request failed: ${response.status}`);
console.log((await response.json()).reply);
```

## Build and test

```sh
mvn -f rest-api/pom.xml verify
java -jar rest-api/target/smart-integration-rest-api-1.0.0-beta.6.jar
```

The tests start the REST API on a random port and call it over HTTP. Local mock gateways exercise chat history and its separation between applications, WhatsApp acceptance, template sends, validation, permissions, request size and rate limits, audit lines, and error responses without sending real messages or requiring provider accounts.

## Release

Update the version in `pom.xml`, `start-demo.cmd`, and the download links in the READMEs, then push. Publish a GitHub pre-release from that commit with the tag `rest-api-v<version>`. GitHub Actions checks the tag against the POM version, runs the tests, and attaches the executable JAR and the Windows launcher to the release. [Release workflow](../.github/workflows/rest-api-release.yml)
