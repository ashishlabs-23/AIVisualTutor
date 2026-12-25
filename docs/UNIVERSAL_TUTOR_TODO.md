# AIVisualTutor implementation TODO

[Architecture and design decisions](UNIVERSAL_TUTOR_PLAN.md) · Baseline `569a510` · See [test results](../validation/universal/baseline.md) and [avatar merge review](../validation/universal/merge-review.md). Check a box only after its acceptance condition passes.

**Path key:** `K/` = [`composeApp/src/main/kotlin/`](../composeApp/src/main/kotlin/), `T/` = [`composeApp/src/test/kotlin/`](../composeApp/src/test/kotlin/). Other paths start at the repository root. **Add** means a proposed file. **Edit** means an existing file. Expand the prefix before opening a path.

**Order:** 00 → A and B in parallel → C → R. Start with 00 and A1, not a rewrite of the planner. Each numbered item is a suggested reviewable change.

## 00 — Preserve the baseline

- [ ] **00. Record current behavior.** Linux baseline and six synthetic fixtures recorded; Windows rerun pending. Save work and use an isolated Windows test machine: legacy live tests can terminate Blender. Run `./gradlew.bat test` in Windows PowerShell. Inventory failures, skips, Blender and model versions. Add `validation/universal/baseline.md` and synthetic fixtures under `composeApp/src/test/resources/universal/`. Include move, rename, delete, unsupported goal, stale response and screenshot cancellation. Keep real screenshots and secrets out of Git. **Done:** each fixture has an expected result and live tests are distinguished from mocks.

## A — One controller, multiple applications

- [x] **A1. Extract the session boundary.** Edit `K/adapter/ApplicationAdapterContracts.kt`, `K/adapter/EvidenceReconciler.kt`. Add `K/adapter/BoundSession.kt`, `K/adapter/TypedFact.kt`, `K/adapter/ActionCatalog.kt` and `T/adapter/AdapterContractTest.kt`. **Done:** fake scene and spreadsheet facts preserve provenance; stale, missing and conflicting evidence cannot produce success.
- [x] **A2. Register application modules.** [Registry tests and Windows checks](../validation/universal/a2-b1.md). Add `K/adapter/AdapterRegistry.kt`, `K/adapter/GenericDesktopAdapter.kt` and `T/adapter/AdapterRegistryTest.kt`. Edit `K/Main.kt`, `K/models/ApplicationType.kt`, `K/adapter/BlenderApplicationAdapter.kt`, `K/adapter/ExcelApplicationAdapter.kt`. **Done:** process and selected window resolve to the correct session; ambiguous matches prompt; unknown apps never default to Blender. Adding a test module requires no controller change.
- [ ] **A3. Move Blender-specific behavior to the edge.** Add `K/adapter/blender/BlenderModule.kt` and `K/bridge/WindowCapturePort.kt`. Edit `K/tutor/TutorController.kt`, `K/context/DynamicTargetPositioningService.kt`, `K/context/BlenderVerificationWorkflow.kt`, `K/bridge/BlenderScreenCaptureService.kt`, `K/tutor/ScreenshotHelpCoordinator.kt` and `T/tutor/TutorControllerTest.kt`. **Done:** the shared controller, targeting and screenshot flow use session services and app-neutral messages; switching windows cancels old work. Existing Blender fixtures still pass.
- [ ] **A4. Prove application independence.** Add `K/adapter/excel/ExcelModule.kt`, `K/adapter/excel/FormulaVerifier.kt` and `T/adapter/CrossApplicationTest.kt`. Edit `K/tutor/GoalProgressTracker.kt`. **Done:** verify `=SUM(A1:A3)` in B1 of the chosen sheet. Reject wrong workbook, sheet or formula. Lost selection gives unknown, not a false pass. An unknown application offers guidance and clearly labeled manual confirmation only.

## B — Local inference and screenshot privacy

- [x] **B1. Establish one outbound policy before adding models.** [Provider scope and remaining limits](B1_OUTBOUND_POLICY.md). Add `K/privacy/OutboundPolicy.kt`, `K/privacy/ApprovedPayload.kt`, `T/privacy/OfflinePolicyTest.kt` and integrate the existing `K/inference/InferenceRouter.kt`. Edit `K/chat/SmartChatbotProvider.kt`, `K/context/HttpVisualGroundingProvider.kt`, `K/tutor/SmartMultimodalScreenshotAnalyzer.kt`. **Done:** local-only is the default even with API keys set. Reject remote destinations and redirects. Test chat, planning, grounding and screenshots with a transport that fails on unexpected requests. Keep cloud disabled until B3–B4 pass.
- [ ] **B2. Reuse local inference where supported.** [Routing and detector contracts](B2_LOCAL_INFERENCE.md) are implemented with fake probes. Real model binding, runtime enforcement and hardware measurements remain open. Extend `K/inference/LocalModelClient.kt`, `K/inference/ModelCapabilities.kt` and `T/inference/LocalModelClientTest.kt`. Edit `K/context/LlamaCppVisualGroundingProvider.kt`. Document setup in `docs/INSTALLATION.md`. **Done:** probe text, JSON and vision separately; test missing weights, unavailable service, timeouts and cancellation. A machine without a model still runs known tutorials. Record CPU/RAM, model, license and latency on the target PC.
- [ ] **B3. Redact before preview.** Add `K/privacy/ScreenshotRedactor.kt`, `K/privacy/ContextSanitizer.kt` and `T/privacy/ScreenshotRedactorTest.kt`. Edit `K/context/TesseractOcrService.kt`, `K/context/WindowsUiAutomationPerceptionEngine.kt`, `K/tutor/ScreenshotHelpModels.kt`, `K/tutor/ScreenshotHelpCoordinator.kt`, `K/ui/ScreenshotHelpPreviewDialog.kt`. **Done:** synthetic password, email, account and key boxes are fully covered at multiple scales, including negative monitor origins. Preview shows final bytes and sanitized text. OCR failure or uncertain coordinates block export. Cancel and error paths clean temporary files.
- [ ] **B4. Close provider bypasses.** Edit `K/tutor/GeminiMultimodalScreenshotAnalyzer.kt`, `K/tutor/GroqMultimodalScreenshotAnalyzer.kt`, `K/tutor/SmartMultimodalScreenshotAnalyzer.kt`, `K/chat/ChatContextBuilder.kt`, `K/chat/GeminiChatbotProvider.kt`, `K/chat/GroqChatbotProvider.kt`, `K/context/GeminiVisualGroundingProvider.kt`, `K/context/ContextLogger.kt` and `T/tutor/ScreenshotHelpWorkflowTest.kt`. Add `T/privacy/ProviderBoundaryTest.kt`. **Done:** providers receive approved payloads only. Inspect recorded request bodies and logs for synthetic canaries. No raw path or secret leaves the device. Changed bytes, destination or expired approval require a new preview. A 429 causes no second upload.

## C — Dynamic workflows with independent checks

- [ ] **C1. Wrap known recipes.** Add `K/planning/WorkflowPlanner.kt`, `K/planning/RecipePlanner.kt` and `T/planning/RecipeParityTest.kt`. Edit `K/tutor/UserGoalPlanner.kt`, `K/tutor/TutorController.kt`. **Done:** known Blender cases match baseline. Unknown goals return `Unsupported` or `Clarify` instead of generic steps. Route by session, never by a default Blender argument.
- [ ] **C2. Freeze intent and build context.** Add `K/planning/GoalContract.kt`, `K/planning/ContextBuilder.kt`, `K/planning/KnowledgeIndex.kt` and `T/planning/ContextBuilderTest.kt`. Edit `K/tutor/UserGoalPlanModels.kt`. **Done:** mandatory outcomes, constraints and identities survive generation. Retrieve only version-compatible, reviewed snippets and allowed actions. Ambiguous targets prompt the learner. Window text cannot change planner policy.
- [ ] **C3. Generate typed candidates.** Add `K/planning/LocalWorkflowGenerator.kt`, `K/planning/PlanDecoder.kt`, `composeApp/src/main/resources/planning/workflow.schema.json` and `T/planning/PlanDecoderTest.kt`. **Done:** local generation uses B2 and returns bounded structured data only. Reject arbitrary instructions to execute code, unknown keys, malformed data, excessive steps and fabricated action IDs. No model call can change progress.
- [ ] **C4. Compile, validate and repair.** Add `K/planning/PlanCompiler.kt` and `T/planning/AdversarialPlanTest.kt`. Edit `K/tutor/PlanCoverageValidator.kt`, `K/tutor/PlanRepairEngine.kt`. **Done:** reject cycles, unmet prerequisites, wrong units, missing outcomes, violated preservation rules and unsupported automatic verification. Attempt deterministic repair first, then at most two model corrections within a total deadline. Stop honestly if still invalid.
- [ ] **C5. Replan without losing evidence.** Edit `K/tutor/GoalProgressTracker.kt`, `K/tutor/ClosedLoopRecoveryCoordinator.kt`, `K/tutor/TutorController.kt`. Add `T/planning/ReplanIntegrationTest.kt`. **Done:** ignore late replies, revalidate retained outcomes after undo or replan, and distinguish manual completion from verified completion. The tutorial never executes actions on behalf of the learner.
- [ ] **C6. Compare before switching.** Add `T/planning/PlannerComparisonTest.kt` and `validation/universal/planner-comparison.md`. **Done:** compare old and new on the same held-out goals. Report valid plans, mandatory-outcome coverage, unsupported actions, clarification rate, latency and verified completion separately. Review failures by application. Enable new planning for uncovered cases first, with a switch back to recipes.

## Release evidence

- [ ] **R1. Automated regression.** Run the full suite and the focused commands below. Save counts, failed examples and skipped reasons in `validation/universal/regression.md`. Require no new failures, no acceptance of deliberately invalid plans and no false completion on the negative fixture set.
- [ ] **R2. Real Windows sessions.** Add `validation/universal/live-windows.md`. Run Blender move/rename, Excel formula and unknown-app guidance on a Windows desktop. Include app restart, window switch, missing add-on, selection loss and mixed DPI. Record versions, expected and actual results. A mock cannot satisfy this item.
- [ ] **R3. Privacy and offline proof.** Add `validation/universal/privacy.md`. Disconnect external networking and run the supported lessons. Then monitor the app and model process with external traffic blocked; require zero attempted nonlocal requests in local-only mode. Use synthetic test data and a recording transport for cloud approval, masking, cancel, timeout and quota cases. Report detection misses as well as false masks.
- [ ] **R4. Publish measured support.** Edit `README.md` and `docs/INSTALLATION.md` after R1–R3. List per-app verified actions, manual checks, hardware, setup and remaining limitations. Disable dynamic planning on regression; disable export on privacy failure. Never restore an unguarded provider route.

### Focused checks after adding the proposed tests

From the repository root in Windows PowerShell:

```powershell
.\gradlew.bat test --tests 'adapter.*' --tests 'tutor.TutorControllerTest'
.\gradlew.bat test --tests 'privacy.*' --tests 'inference.*' --tests 'tutor.ScreenshotHelpWorkflowTest'
.\gradlew.bat test --tests 'planning.*' --tests 'tutor.UserGoalPlannerTest' --tests 'tutor.PlanCoverageValidatorTest'
.\gradlew.bat test
```

These are implementation gates, not results of the documentation change.
