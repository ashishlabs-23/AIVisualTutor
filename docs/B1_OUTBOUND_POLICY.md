# B1 outbound policy

Cloud AI dispatch is disabled until screenshot redaction and approved-preview handling pass B3–B4. API keys, environment variables, UI settings and constructor injection cannot enable cloud dispatch in the built-in providers. `OutboundPolicy.DEFAULT` denies every network destination, including loopback.

## Shared guard API

`privacy.OutboundPolicy.localOnly(destination: URI)` creates an immutable policy for one exact local URL. The nullable-string overload fails closed on missing or malformed configuration. `allows(destination)` supports preflight; `requireAllowed(destination)` throws a fixed diagnostic before dispatch. `requireSafeClient(client)` requires `HttpClient.Redirect.NEVER` and explicit identity with `HttpClient.Builder.NO_PROXY`. An absent proxy configuration is rejected because Java can inherit the global proxy selector.

```kotlin
val destination = URI.create("http://127.0.0.1:8000/v1/chat/completions")
val policy = OutboundPolicy.localOnly(destination)
val client = HttpClient.newBuilder()
    .proxy(HttpClient.Builder.NO_PROXY)
    .followRedirects(HttpClient.Redirect.NEVER)
    .build()

// Check the final request URI, not only configuration or an earlier URL.
policy.requireAllowed(request.uri())
policy.requireSafeClient(client)
val response = client.send(request, HttpResponse.BodyHandlers.ofString())
// Reject 3xx. Do not follow Location, retry, or invoke a second provider.
```

Blender HTTP uses a fixed numeric loopback host with explicit no-proxy and no-redirect checks. The legacy Blender TCP bridge enforces a loopback address and bypasses SOCKS proxies. The B2 detector shares the numeric loopback rule; routing remains separate from execution.

Only `http` with the literal host `127.0.0.1` or `[::1]`, an explicit valid port and an absolute path can be pinned. The full ASCII URL must match the pin. Different ports, paths or trailing slashes require a different policy. `localhost`, LAN addresses, alternative numeric forms, IPv4-mapped IPv6, user information, query strings, fragments, percent-encoded paths and dot-segment paths are rejected without DNS lookup. HTTPS and cloud hosts are rejected even when supplied as the intended pin.

`ApprovedPayload.local(policy, destination, bytes)` snapshots bytes after this check. Reads return copies. It provides a local dispatch token only; it is not screenshot-redaction evidence or learner consent. B1 has no cloud approval factory and no mutable cloud-enable switch.

## Guarded provider paths

| Path | B1 behavior |
| --- | --- |
| `GeminiChatbotProvider`, `GroqChatbotProvider` | Return existing deterministic offline guidance, including requests containing planning prompts or visual context, even with keys set. Private cloud methods and final Java send sites also check policy. |
| `SmartChatbotProvider` | Keeps provider preference and in-memory fake compatibility. Built-in providers enforce the same gate when selected or called directly. |
| `GeminiVisualGroundingProvider` | Reports cloud unavailability and returns no geometry without invoking its HTTP client. Existing parser tests remain usable independently. |
| `HttpVisualGroundingProvider` | Checks the configured pin during preflight and again before any injected transport receives text or screenshot bytes. Remote configurations fail before encoding or dispatch. |
| `DefaultHttpTransport` | Defaults to no destinations. With an explicit pin, checks destination and client safety before its single Java POST send. Rejects 3xx; never retries 429/5xx or follows `Location`. |
| `GeminiMultimodalScreenshotAnalyzer`, `GroqMultimodalScreenshotAnalyzer` | Retain local file validation and unconfigured offline staging. Configured cloud requests are rejected before reading and Base64-encoding the upload bytes. |
| `SmartMultimodalScreenshotAnalyzer` | Returns the selected provider's first result, including rejection. No fallback provider or repeat submission follows a rejected attempt. |
| `LlamaCppVisualGroundingProvider` | Keeps local process execution and memory checks. Stops putting raw model output into persisted result metadata. |

`HttpVisualGroundingConfiguration.endpoint` is the explicit pin for the built-in HTTP provider. Existing endpoint normalization still works, but normalizing a remote URL does not authorize it. Existing local fake fixtures use `127.0.0.1` instead of DNS-based `localhost`; their result, payload and error assertions are retained. The legacy HTTP-service `REMOTE` execution-location label is unchanged for compatibility; it does not authorize remote transport.

The transport performs one application-level `send`. It rejects the JVM property `jdk.httpclient.enableAllMethodRetry=true`, which enables POST replay in Java. There is no application retry loop. This gate is not a JVM or model-process firewall: Java's internal connection management and arbitrary third-party code need separate operating-system traffic proof under R3. Injected Java clients must report explicit no-proxy identity and no redirects. Injected in-memory test boundaries remain supported; this API cannot sandbox deliberately malicious extension code that lies about its behavior or opens its own sockets.

## Diagnostics and remaining gates

Policy failures contain fixed codes, never a URI, key, body or nested transport exception. Policy and payload string representations omit destinations and bytes. Grounding configuration stringification omits credentials; grounding metadata omits raw destinations and raw model output. Provider fallback errors use exception classes instead of exception messages. Screenshot validation errors omit raw paths. This change adds no request or credential logging.

B3 still owns pixel masking, OCR-failure handling and sanitized text. B4 still owns final-byte hashes, destination binding, expiration, renewed preview and provider payload-only APIs. No B1 token can bypass those gates. Caller-enabled Java wire logging and model-service logging must remain off when handling private local requests.

## Focused checks

`privacy.OfflinePolicyTest` covers exact pins and unsafe URL forms, immutable local payloads, direct transport denial, injected proxy/redirect clients, configured-key chat/planning/grounding/screenshots, screenshot rejection without fallback, and real loopback 302/429/500 handling. The real loopback fixture uses only synthetic JSON and an ephemeral numeric-loopback port. Existing fake provider tests are retained.

Run the focused suite on the user's test machine:

```powershell
.\gradlew.bat test --tests 'privacy.*' --tests 'chat.*' --tests 'context.HttpVisualGroundingProviderTest' --tests 'context.GeminiVisualGroundingProviderTest' --tests 'context.LlamaCppVisualGroundingProviderTest' --tests 'tutor.GeminiMultimodalScreenshotAnalyzerTest' --tests 'tutor.GroqMultimodalScreenshotAnalyzerTest'
```

The Linux JVM run passed all twelve `OfflinePolicyTest` cases. This is application-level evidence only, not an OS firewall or an audit of external model traffic.
