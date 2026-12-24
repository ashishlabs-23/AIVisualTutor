# B2: isolated local inference contracts

This implements the design boundary from [UNIVERSAL_TUTOR_PLAN.md](UNIVERSAL_TUTOR_PLAN.md), not a working llama.cpp integration or completion of the B2 release gate. Changes are confined to main/test `kotlin/inference/` and this document. Existing providers, UI, build configuration and dependencies are unchanged.

## Contracts and selection

`LocalPlanner.plan`, `LocalChatClient.chat`, `LocalImageAnalyzer.analyzeImage` and `LocalGroundingClient.locate` are separate synchronous Kotlin interfaces. Plan output is an untrusted JSON candidate requiring an independent decoder/catalog validator. Images are defensively copied in-memory crops. Grounding returns finite crop-normalized coordinates as guidance, never proof of task completion.

Configuration is disabled by default and has no ambient API-key, environment or provider lookup. `ModelCapabilityDetector` injects readiness and capability probes. It rejects missing configuration and nonnumeric/unpinned endpoints before probing. Only explicitly configured process identifiers or exact `127.0.0.1`/`::1` with valid ports are syntactically eligible; neither establishes trust by itself.

Every readiness check must affirm local approval, runtime/process-tree outbound confinement, no redirects or proxy forwarding, weights presence, runtime/service availability and memory budget. Unknown, failed, missing, timed-out or cancelled checks fail closed. The four behavioral capabilities (text, JSON, vision, grounding) are then probed independently; a failed vision probe cannot invent grounding support or disable otherwise supported chat. Exceptions expose only a status, not private diagnostics.

`InferenceRouter` refreshes probes and returns a selection only: local, unavailable, or cancelled. Planning requires both text and JSON; chat requires text; image analysis requires vision; locating requires grounding. It never constructs or invokes a client and has no cloud path. Unavailability leaves the caller free to continue native facts, accessibility, local OCR and known recipes without a model.

## Execution responsibilities still deferred

Probes and future client adapters receive a positive timeout/memory budget and a cooperative cancellation signal. Probes must bound their own execution and translate timeout into `TIMED_OUT`; this skeleton does not interrupt blocking calls or enforce OS resource limits. Cancellation is checked before/after probes, discards partial results, and stops routing. JVM cancellation exceptions are classified as cancellation. There is no cache, retry, fallback upload, transport, process launch, filesystem probe or download here.

Production wiring must enforce one active vision request, request/session freshness, total deadlines, process cancellation/cleanup and memory limits. It must independently verify endpoint ownership, approved executables, disabled redirects/proxies and actual outbound restrictions across the runtime process tree; a successful injected fake is not offline evidence. Client invocation must recheck policy and freshness rather than treating a selection as a durable authorization token.

Reuse `LlamaCppVisualGroundingProvider` only through a reviewed grounding adapter; it is not a chat/planning API. No existing provider or provider factory is modified or made safe by these additions. Separately provision user-approved weights/projectors, verify integrity and licenses, and record target-PC CPU/RAM, runtime/model versions and measured latency. Those setup and live offline checks remain future work.

## Tests

`LocalModelClientTest` uses `kotlin.test` and recording fakes for default-disabled behavior, invalid targets, numeric loopback with safety checks, every readiness failure, independent capability routing, missing weights/service, timeout, cancellation, probe exceptions, fresh detection and value ownership/bounds. No real model, network or new dependency is needed. See [the integration baseline](../validation/universal/baseline.md) for recorded test results.
