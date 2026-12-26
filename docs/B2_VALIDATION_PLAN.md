# B2 validation checklist

**Decision: keep B2 opt-in; production release is blocked.** The text transport and runtime exist. Desktop activation, production probes, process-tree isolation and target-Windows measurements remain open. Review baseline: `cee26e9`, 2026-12-26.

## Evidence and implementation limits

Paths below are relative to the repository root unless linked.

| Finding | Evidence | Validation consequence |
|---|---|---|
| Only CHAT executes through B2. PLAN, ANALYZE_IMAGE and LOCATE have contracts and selection rules. | `inference/InferenceRouter.kt:12–38`, `LocalModelClient.kt:50–64`, `LocalInferenceRuntime.kt:51–59`, under `composeApp/src/main/kotlin/` | Do not claim executable planning, vision or grounding from a successful route. |
| Default configuration is disabled; no main-source call constructs the runtime, detector or text adapter. | `inference/ModelCapabilities.kt:12–16`; constructor search below; [explicit assembly](B2_LOCAL_INFERENCE.md#explicit-assembly) | Desktop integration and owner-controlled shutdown need separate implementation and tests. There is no B2 text enable flag to document as working. |
| Six readiness checks are mandatory, but supplied by trusted injected code. All four capabilities are probed afresh, even for CHAT. | `inference/ModelCapabilities.kt:18–31,48–78` | No production ownership, confinement, integrity or behavioral attestation is supplied. Unrelated slow probes can consume CHAT's shared deadline. A direct low-level client call does not perform readiness checks. |
| Runtime provides UTF-8 bounds, one worker, one busy slot and a whole-operation deadline. | `inference/LocalInferenceRuntime.kt:25–105` | Test cancellation and late-result rejection. An uncooperative extension retains the slot; `close()` cannot forcibly stop arbitrary JVM code. |
| Text adapter pins numeric loopback HTTP and `/v1/chat/completions`; final URI/client checks precede dispatch. | `inference/LlamaCppTextClient.kt:19–103`; `privacy/OutboundPolicy.kt:8–50` | Defaults: 32 KiB encoded request, 64 KiB response, 16 KiB reply, 512 tokens. The memory check is a buffer envelope, not model/server memory enforcement. |
| Smart chat sends only `question`; enabled-runtime failure never selects another provider. Null/disabled runtime preserves legacy selection. | `chat/SmartChatbotProvider.kt:23–63`; `LocalInferenceRuntimeTest.kt:102–145` | Preserve coroutine cancellation. No screenshot, history/state, tool execution or task-completion authority belongs in this path. Built-in selected providers remain B1-gated. |
| B1 blocks built-in cloud dispatch even with keys; DEFAULT denies loopback too. ApprovedPayload only snapshots a locally authorized payload. | `privacy/OutboundPolicy.kt`, `ApprovedPayload.kt`; [provider scope](B1_OUTBOUND_POLICY.md#guarded-provider-paths); `privacy/OfflinePolicyTest.kt` | B1 is not a firewall, redactor or consent flow. Trusted extensions can open sockets independently. B3/B4 remain separate gates. |
| Legacy local grounding already executes a configured multimodal CLI, separately from B2. | `context/LlamaCppVisualGroundingProvider.kt:100–181,410–467,502–511` | Do not describe all grounding as unimplemented. Its file/memory checks, temporary output and direct-process cancellation do not establish B2 probe integration or descendant-process confinement. |
| General installation docs contain no B2 assembly/provisioning instructions. | [INSTALLATION.md](INSTALLATION.md); [B2 setup and limits](B2_LOCAL_INFERENCE.md) | Before activation, document the actual approved runtime, ownership, probes, artifacts, isolation and teardown. Do not invent automatic provisioning. |

## Reproducible checks without model weights

Run from the repository root with JDK 17. The checked-in wrapper selects Gradle 8.9. Record the commit, JDK and dependency versions. A clean machine needs access to the build dependencies before conducting isolated runtime checks. The tests themselves use fakes and temporary loopback fixtures, not a live model.

```powershell
git rev-parse HEAD
java -version
.\gradlew.bat :composeApp:test --rerun-tasks --tests 'inference.*' --tests 'privacy.*'
if ($LASTEXITCODE -ne 0) { throw 'B2 and B1 validation failed' }
```

On Linux, use `bash gradlew :composeApp:test --rerun-tasks --tests 'inference.*' --tests 'privacy.*'`. Inspect `composeApp/build/test-results/test/TEST-*.xml` for failures and skips. The manual [Windows workflow](../.github/workflows/windows-validation.yml) includes these packages. Do not infer live model performance or process isolation from synthetic results.

The [Windows Server 2025 workflow](https://github.com/ashishlabs-23/AIVisualTutor/actions/runs/51932966263) and headless Linux Java 17 source build each passed **27 inference and 12 privacy tests**. These results supersede an earlier direct replay of cached classes. See the [validation record](../validation/universal/a3-a4-windows.md) for platform-specific results and test scope.

## Synthetic fixtures and negative tests

Use no real learner text, credentials, screenshots or personal file paths. Existing fixtures use `synthetic` model IDs, recording fakes, latches and an ephemeral `127.0.0.1` HttpServer. Never contact the remote URLs below; assert rejection before dispatch.

| Check | Synthetic input / expected result | Current coverage / remaining work |
|---|---|---|
| Default and readiness rejection | Disabled/missing configuration; each readiness check returns UNKNOWN, FAILED, UNSUPPORTED, TIMED_OUT or CANCELLED → no client call. Missing weights/service must leave known tutorials usable. | Detector/runtime fake coverage exists. Add real approved-probe fault injection and desktop known-tutorial smoke test. |
| Independent capabilities | TEXT only → CHAT eligible; JSON alone cannot PLAN; VISION and GROUNDING cannot substitute. Change readiness between requests. | `LocalModelClientTest`; actual behavioral probes remain open. Also test an unrelated capability probe that stalls rather than returning TIMED_OUT. |
| Exact destination and client | Reject `localhost`, remote/LAN hosts, alternate numeric forms, mapped IPv6, wrong port/path, trailing slash, credentials, query/fragment, encoded/dot paths, HTTPS, implicit proxy and redirects. Expect zero sends. | B1 and adapter coverage exists. Add concrete B2 IPv6 success and JVM POST-retry-override rejection; restore any changed JVM property. |
| One bounded request | Question `B2_SYNTHETIC_CANARY\n"quoted"`; state/history/screenshot contain a different marker. Inspect POST: only question and configured model; no Authorization. | Existing escaping and question-only tests. Add a populated synthetic screenshot/history case and explicit marker-absence assertions. |
| HTTP failure and replay | Return 302, 429 or 500 with synthetic body/Location → UNAVAILABLE; one request, zero redirect/fallback calls. | Real loopback tests exist. Add connection-refused/reset tests and observe transport behavior under the release JDK. |
| Strict output rejection | Accept `{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"Synthetic guidance"}}]}`. Reject malformed/trailing/duplicate-key JSON, empty choices, numeric content, wrong role and `finish_reason:"length"`. | Existing adapter tests cover these cases. Add multiple choices, explicit error member, blank content, excessive nesting, malformed UTF-8 and unpaired surrogate cases. |
| Bounds | Oversized request/response/reply and multibyte `é` around byte limits → INVALID_OUTPUT; insufficient buffer budget → UNAVAILABLE before dispatch. | Existing oversize and fake-output UTF-8 tests. Add exact-limit/one-byte-over encoded request boundaries and incremental/chunked response overflow. |
| Timeout, cancel, shutdown | Block a probe/body with latches; cancel before/during request; return a late success; close during work. No late reply/fallback; busy slot remains held until uncooperative work exits. | Deadline, stalled body, cancellation, coroutine cancellation and closed-runtime tests exist. Add close-during-active-work, slot recovery and repeated-cancellation resource checks. |
| Configuration and session freshness | Runtime/client model mismatch → no dispatch. Switch window/session during request or replace listener PID on the same port → discard stale result and require renewed attestation. | Configuration mismatch covered; desktop freshness and endpoint-replacement integration are open. |
| Diagnostic privacy and authority | Throw with `B2_SYNTHETIC_CANARY` and `/synthetic/private/path`; return text resembling tool commands or completion claims. Errors expose fixed codes only; text must not execute actions or advance progress. | Fixed diagnostic and null-action assertions exist. Add log/temp-file scans and end-to-end progress assertions. Disable Java wire/server request logging. |
| B1 regression | Set synthetic Groq/Gemini keys; exercise direct and smart chat/planning prompts, grounding and screenshot submission with fail-on-send transports. | `OfflinePolicyTest` covers built-in rejection/no fallback and copied payloads. Keep cloud disabled; local approval does not satisfy B3/B4. |

## Production prerequisites

- [ ] Implement trusted readiness and behavioral probes; never substitute unconditional SUPPORTED. Verify explicit local approval, listener PID/path/start identity, actual loaded model, approved artifact integrity, available memory and runtime health on every operation.
- [ ] Provision runtime/weights separately with approval; record exact revisions, checksums and licenses, including redistribution restrictions and notices. No automatic downloads during lessons. Reject missing, substituted or unapproved artifacts.
- [ ] Demonstrate OS-enforced outbound denial for the app, server and descendants, including DNS, proxy and helper processes. Record permitted loopback traffic and zero unauthorized connections in a controlled isolated environment. A pinned URL or a disconnected network alone is insufficient proof.
- [ ] Establish runtime ownership and safe startup/teardown; bind only approved loopback interfaces, deny forwarding, suppress private request/output logs and constrain server context, concurrency and process-tree resources. Re-attest after restart or port rebinding.
- [ ] Wire explicit desktop opt-in and lifecycle cancellation; invalidate results on session/window changes. Preserve known recipes/native facts/OCR with no model or unavailable service. Distinguish guidance from verified completion.
- [ ] Set and measure target-specific timeout/RAM limits. The default SmartChat budget is 30 seconds and 4 MiB for application-side controls, not a 4 MiB model limit. Enforce model-process memory separately.
- [ ] Validate legacy visual providers separately before reuse; do not infer their safety from B2 CHAT tests. Keep planning/vision/grounding disabled unless their adapters and independent validators pass their own gates.
- [ ] Update installation instructions for the approved deployment and rollback path before activation. Retain B1 denial through rollback; do not enable cloud without separate B3/B4 acceptance.

## Windows CPU, RAM, latency and license record

Complete one record per approved hardware/runtime/model configuration; use `NOT MEASURED` rather than invented values. Collect hardware locally without uploading machine/user identifiers:

```powershell
Get-CimInstance Win32_OperatingSystem | Select-Object Caption, Version, OSArchitecture
Get-CimInstance Win32_Processor | Select-Object Name, NumberOfCores, NumberOfLogicalProcessors
Get-CimInstance Win32_ComputerSystem | Select-Object TotalPhysicalMemory
java -version
# Fill approved paths/PID only after provisioning and ownership validation.
# Get-FileHash -Algorithm SHA256 -LiteralPath '<approved-runtime-or-model-file>'
# Get-Process -Id <approved-server-pid> | Select-Object Id, CPU, WorkingSet64, PeakWorkingSet64, PrivateMemorySize64
```

| Record field | Value / evidence |
|---|---|
| Date, tester, source commit, source-matched artifact identity; JDK | NOT RECORDED |
| Windows version/build/architecture; CPU model, cores, threads | NOT RECORDED |
| Installed/available RAM; power mode; background load; CPU-only/backend/thread settings | NOT RECORDED |
| Runtime version/revision, executable checksum, listener ownership and pin | NOT RECORDED |
| Model source/revision, filename, quantization, size/checksum; projector if used | NOT RECORDED |
| Runtime and model license identifiers, source URLs/local license files, redistribution review, notices, approver/date | NOT RECORDED |
| Context size, token cap, request/reply byte limits, timeout, memory budget | NOT RECORDED |
| Fixed synthetic prompts, input/output bytes/tokens, warm-up count and sample count | NOT RECORDED |
| Cold startup/model-load and first full-reply latency | NOT MEASURED |
| Warm whole-operation latency p50/p95/max, including all probes; throughput if available | NOT MEASURED |
| App/server/descendant peak working set/private bytes; minimum available RAM; timeout/cancel recovery | NOT MEASURED |
| OS isolation rules and observation evidence; no-model tutorial result; privacy/log-cleanup evidence | NOT RECORDED |
| Pre-agreed latency/RAM/cancellation thresholds; measured pass/fail; reviewer and exceptions | NOT RECORDED |

- [ ] Agree numerical thresholds before measurement. Run at least three cold starts and 30 warm requests with fixed synthetic prompts. Report failures/timeouts separately; do not omit them from the record.
- [ ] Measure the complete nonstreaming reply, not token-first latency. Separate startup, capability/readiness probes and generation where instrumentation permits. Sample app/server descendants throughout execution; a single process snapshot is not a peak-memory measurement.

## Release criteria

- [ ] Source-matched focused tests pass on supported Windows/JDK 17; retain commands, dependency identities, results and commit. Cached replay alone does not close this gate.
- [ ] All negative-test gaps above are implemented or explicitly excluded from an approved narrower release scope; no unresolved privacy, replay, stale-result or resource-exhaustion failure.
- [ ] Approved readiness probes and OS traffic evidence pass; no remote fallback, redirects, private logging or silent model downloads.
- [ ] Windows record is complete; licenses approved, latency and peak memory meet pre-agreed thresholds, and timeout/cancellation leave the desktop responsive without accumulating work.
- [ ] No-model/offline tutorials pass; local output cannot execute tools, fabricate verification or advance progress. Session changes discard stale responses.
- [ ] Desktop activation, teardown, installation and rollback are reviewed. B1 remains enforced; planning/vision/grounding and B3/B4 are not marked complete by a text-only release.
