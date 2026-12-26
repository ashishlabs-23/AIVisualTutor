# B2: opt-in local text execution

B2 now has a usable local text path, not just selection contracts. It is **disabled by default**, has no ambient endpoint/model discovery, and cannot authorize cloud dispatch. Changes are confined to main/test `kotlin/inference/`, `chat/SmartChatbotProvider.kt`, and this document. There are no build/dependency, UI, provider-factory, model-download or process-launch changes.

## Desktop startup

`Main.kt` calls `launchDesktop(null)` by default. One `DesktopInferenceHost` is remembered for the composition. The existing controller factory supplies it to the single conversation coordinator used by both avatar and panel. No model or socket is needed at startup. The host builds the HTTP client and worker lazily on the IO dispatcher. Compose disposal cancels the active conversation and closes the worker; the external server belongs to its operator.

For an approved developer build **only**, pass `DesktopInferenceDeployment(configuration, readinessProbe, capabilityProbe)` to `launchDesktop` instead of `null`. This is a code-level integration point, not an environment variable, server auto-discovery or an end-user switch. The probes must be supplied by trusted deployment code. Verify actual listener ownership and isolation before sending any text. An enabled but invalid or unready deployment returns unavailable, never a second provider. Remove the deployment and restart to roll back. See the [release gates](B2_VALIDATION_PLAN.md).

The desktop text path builds a question-only context; its messages cannot inherit automatic highlighting, verification controls or response callbacks. Native lesson verification remains separate. The coordinator retains session, step and goal guards. Endpoint replacement and live application switching still need Windows acceptance.

## Explicit assembly

The host performs the equivalent of the following lower-level assembly for an explicitly approved numeric loopback endpoint:

```kotlin
val configuration = LocalModelConfiguration(
    target = LocalTarget.PinnedLoopback("127.0.0.1", 8080),
    modelId = "user-approved-model-id",
    enabled = true
)
val detector = ModelCapabilityDetector(readinessProbe, capabilityProbe)
val client = LlamaCppTextClient(
    configuration,
    java.net.URI("http://127.0.0.1:8080/v1/chat/completions")
)
val runtime = LocalInferenceRuntime(configuration, InferenceRouter(detector), client)
val chatbot = SmartChatbotProvider(localRuntime = runtime)
// The embedding owner must close runtime when its session ends.
```

`readinessProbe` and `capabilityProbe` above are injected implementations, not supplied production attestations. Do not replace them with unconditional success. Missing approval or any unknown safety check must stay unavailable. The low-level text adapter is a trusted transport component; application execution must go through the runtime, not call it as a way around readiness checks. An injected fake/extension is trusted code, not sandboxed code.

A null or disabled runtime preserves the existing provider preference and in-memory provider compatibility exactly. When enabled, SmartChatbotProvider sends **only `ChatContext.question`** on the IO dispatcher. It does not encode screenshots, read files, include history/state, interpret tool directives, or use model output as task-completion evidence. It returns either local text guidance or a fixed local-unavailable response. Failure, cancellation, timeout and unsupported capability do not invoke Groq, Gemini or another local provider. Coroutine cancellation remains cancellation, rather than an ordinary chat response.

## Selection and execution

`ModelCapabilityDetector` refreshes typed readiness and behavioral capability probes on every operation. Explicit configuration must name a process or an exact numeric loopback host/port; endpoint syntax alone never establishes trust. All readiness checks must affirm local approval, actual runtime/process-tree outbound confinement, no redirects/proxy forwarding, weights presence, runtime availability and the memory budget. Unknown, failed, unsupported or timed-out readiness fails closed. The router requests only the capabilities needed by each operation; calling `detect` directly without a capability list still probes all four. Text, JSON, vision and grounding are independent; model names do not imply capabilities.

`InferenceRouter` remains selection-only. Planning requires text and JSON; chat requires text; image analysis requires vision; locating requires grounding. `LocalInferenceRuntime` executes **CHAT only** after successful routing. The planner, image analyzer and grounding interfaces remain contracts with no new executable adapters. Plan JSON still requires independent decoding/catalog validation; owned image crops and normalized grounding coordinates remain guidance contracts.

The runtime has one daemon worker and accepts one in-flight request. It bounds prompt/reply UTF-8 bytes, applies one monotonic deadline across all probes and client execution, checks cancellation before/after execution, and discards late results. Timeout/cancellation signals and interrupts the worker. An uncooperative extension retains the busy slot until it actually exits, so repeated calls cannot build a queue or create more workers. `close()` blocks new work and requests cancellation; it cannot forcibly terminate arbitrary JVM code. Exceptions are converted to fixed failure enums without private exception messages.

## Pinned llama.cpp-compatible text adapter

`LlamaCppTextClient` performs one nonstreaming OpenAI-compatible POST to the explicitly pinned `/v1/chat/completions` URL. The same immutable configuration must be used by runtime and concrete adapter. It sends the configured model, escaped user text, temperature zero and a bounded `max_tokens`; it sends no API key. Generation settings do not guarantee deterministic real-model output.

B1 `OutboundPolicy` rechecks the final URI and Java client immediately before dispatch. Only literal `127.0.0.1` or `::1`, HTTP and an explicit valid port qualify. DNS aliases, remote hosts, queries, fragments, credentials, alternate paths and unsafe client settings fail before sending. The Java client explicitly uses `NO_PROXY` and `Redirect.NEVER`; B1 also rejects the JVM POST-retry override. No application retry, redirect follow, endpoint discovery or fallback exists. Only HTTP 200 is accepted.

Defaults cap the encoded request at 32 KiB, response at 64 KiB, reply at 16 KiB and generation at 512 tokens. A bounded asynchronous body subscriber cancels oversized responses while receiving them; it does not first collect an unlimited string. Cancellation/deadline cancels the HTTP future, including a stalled body after headers. Strict UTF-8 and a depth-limited JSON reader reject malformed/trailing/duplicate-key JSON, nontext content, multiple choices and unfinished generation (`finish_reason` must be `stop`). Responses must contain an assistant message. Outputs are untrusted text, never actions.

The supplied budget must cover a conservative application-buffer envelope (eight times request plus response caps). This is **not** an OS heap limit, server/model memory limit or endpoint-ownership proof. All externally provisioned model/runtime confinement and memory attestations remain the embedding probe's responsibility.

## Tests and deployment limits

`LocalModelClientTest` retains contract/readiness/routing coverage. `LocalInferenceRuntimeTest` adds recording fakes for execution gating, independent text capability, UTF-8 bounds, whole-operation timeout, uncooperative probes/single-flight containment, in-flight cancellation, shutdown, fixed diagnostics, disabled behavior and no provider fallback. `LlamaCppTextClientTest` uses only synthetic JSON and an ephemeral numeric-loopback HTTP server for real POST escaping, exact pins, unsafe clients, budget/input/output bounds, malformed/truncated JSON, redirects/errors without replay, stalled-body timeout, cancellation and configuration binding. Fixtures use latches, not sleep-based synchronization. No model or download is required.

The earlier 27-test inference baseline passed on Java 17. See [A3/B2 validation](../validation/universal/a3-b2.md) for commands and full-suite results.

This does not complete the B2 deployment/release gate. There is no process adapter, model provisioning, JSON planner, vision/grounding integration, production endpoint replacement protection, measured target-PC latency or OS firewall enforcement. Probes must independently verify endpoint ownership, approved runtime/weights, integrity/licenses, server logging policy and actual outbound restrictions across the runtime process tree. A loopback pin or successful fake does not prove offline operation. Caller-enabled Java wire logging and model-service logging must remain off for private text. B3/B4 screenshot sanitization and payload preview/approval remain separate gates; this text-only integration supplies neither.
