# AIVisualTutor: from Blender workflows to application-independent tutoring

**Status:** Proposed design, not implemented. Baseline: `569a510`. [Implementation checklist and file paths](UNIVERSAL_TUTOR_TODO.md).

The first release should teach one Blender task and one Excel task through the same controller, with the network disabled. Use the existing Blender move-cube check and add an Excel exercise: enter `=SUM(A1:A3)` in B1 on a named worksheet. A third, unknown application should get visual guidance without pretending that a screenshot proves task completion.

This defines “universal” as a common tutoring protocol. It does not promise identical access to every application's internal state, or make Windows capture portable.

## 1. Remove Blender assumptions from the shared path

[ApplicationAdapter](../composeApp/src/main/kotlin/adapter/ApplicationAdapterContracts.kt) already supports health, session, snapshot and close. Keep that lifecycle. The coupling remains in [TutorController](../composeApp/src/main/kotlin/tutor/TutorController.kt), [target positioning](../composeApp/src/main/kotlin/context/DynamicTargetPositioningService.kt), [screenshot help](../composeApp/src/main/kotlin/tutor/ScreenshotHelpCoordinator.kt) and [goal selection](../composeApp/src/main/kotlin/tutor/UserGoalPlanner.kt). Passing a different adapter into one constructor would still leave Blender instructions and verification assumptions elsewhere.

```text
Main → registry resolves a user-selected window → bound application session
  ├─ adapter → typed facts with provenance → independent verifier → progress
  ├─ control locator + window capture → local perception → overlay
  └─ capabilities + approved context → planner → validator → instructions
                                                ↑
                                      failure or changed state
```

### Contract and ownership

| Component | Responsibility | Must not do |
|---|---|---|
| Registry | Match process, window and supported version; ask when ambiguous. Register built-ins explicitly at startup. | Choose Blender by default or silently change the target when the tutor takes focus. |
| Bound session | Hold application ID, window, document ID when available, session epoch and current capabilities. Close resources on change. | Reuse observations across workbooks, scenes or windows. |
| Application module | Supply a snapshot translator, action catalog, locator, verifier and app-specific prompt vocabulary. | Directly mutate progress or send data to providers. |
| Shared tutor | Sequence steps, display instructions, request evidence and handle recovery. | Import Blender or Excel implementation types or interpret raw COM/Blender objects. |
| Host services | Expose window discovery, capture, accessibility and coordinate conversion. | Treat a window title or screen location as proof of document state. |

Introduce a neutral fact envelope: `(subjectId, propertyId, typedValue, unit?, provenance)`. Preserve source, timestamps, session, observation ID and snapshot version from existing evidence. Use checked value types instead of exposing `Any?` across the boundary. Keep `scene.position.z` and `sheet.cell.formula` namespaced rather than forcing a cell into an object transform. Translate legacy snapshots at the module edge; migrate callers before retiring old types.

Separate **what can be observed** from **what can be taught**. An action descriptor declares an ID, typed arguments, prerequisites, supported outcome predicates, required evidence and instruction template. The planner may reference registered descriptors; only the application module implements their checks. These describe actions for the learner, not commands for the computer.

| Exercise | Evidence and decision |
|---|---|
| Blender: move Cube up | Bind the original object ID and baseline Z. Require a fresh snapshot of the same object with a positive Z delta beyond tolerance. A selection change is insufficient. |
| Excel: enter a formula | Bind workbook, sheet and cell. Compare the requested formula using the adapter's supported representation. The current adapter observes the active cell: if selection moves, request reselection or add an explicit addressed read. Never verify a different cell with the same value. |
| Unknown app: find Export | Use Windows accessibility first, then OCR and local visual grounding. Label a suggested location as guidance. If file creation cannot be observed, ask for manual confirmation. |

Return `Satisfied`, `Unsatisfied`, `Unknown` or `NeedsConfirmation`. Missing telemetry is `Unknown`, not learner failure. Record manual completion separately from independent verification. On a target change, cancel pending work, discard highlights and baselines, and reject any callback with the old session epoch or plan revision. Keep direct fresh evidence above visual predictions for the same fact.

## 2. Make local inference the default and control every outbound request

The current [screenshot model](../composeApp/src/main/kotlin/tutor/ScreenshotHelpModels.kt) carries an image path. [Gemini](../composeApp/src/main/kotlin/tutor/GeminiMultimodalScreenshotAnalyzer.kt) can read that file and include contextual text. A preview alone does not sanitize either. The [smart analyzer](../composeApp/src/main/kotlin/tutor/SmartMultimodalScreenshotAnalyzer.kt) can also call a rejected provider again. Move policy ahead of provider selection, not inside individual clients.

### Local runtime

Start with an explicitly configured local llama.cpp service and separately probe text, structured-output and vision support. Reuse the existing [visual grounding integration](../composeApp/src/main/kotlin/context/LlamaCppVisualGroundingProvider.kt) where compatible; grounding coordinates are not a chat or planning API. Define separate `plan`, `chat`, `analyzeImage` and `locate` interfaces. Load only the functions a model supports. Provision model files separately with explicit user approval, documented licenses and integrity checks. Do not download models during a lesson.

In **local-only** mode allow only approved local processes or pinned loopback endpoints, disable redirects and proxy forwarding, and block remote clients before construction. A loopback address alone does not establish offline processing: restrict the runtime's outbound access and test the entire process tree. Keep one vision request active, downscale only after masking where applicable, cancel stale jobs and set time and memory budgets. Without a viable model, continue with native facts, accessibility, Tesseract and known recipes. Explain unavailable features instead of silently contacting a cloud service.

### Optional cloud path

1. Capture only the bound window or selected region. Keep raw pixels in memory. If a legacy bridge requires a file, use private temporary storage, delete on success, cancel or failure, and clean abandoned files on startup.
2. Collect sensitive regions locally from password fields, user-defined exclusions and OCR boxes. Match email addresses, account numbers, keys and other configured patterns across adjacent OCR tokens. Transform screen coordinates to crop pixels, pad boxes, clamp to image bounds and paint opaque rectangles. Do not use reversible overlays or blur.
3. Re-encode a new raster without metadata. Sanitize goal text, chat history, window titles, OCR text and telemetry separately. Prefer an allowlist of required fields. Never attach raw logs or the source path.
4. If OCR fails, coordinates are unreliable or a protected region cannot be mapped, block image export. Offer local help or a manually cropped and rechecked image. Detection cannot guarantee removal of every sensitive detail, especially names, artwork or diagrams.
5. Show the exact sanitized image, outgoing text and destination. Allow additional masks and cancellation. Bind one approval to the final payload digest, provider, session and expiry. Editing, changing providers or recapturing invalidates it. A private factory creates an immutable approved request; cloud clients accept only that type, never `File`, raw frame or arbitrary context.
6. Send once. On timeout, quota rejection or provider failure, return local guidance. No automatic second upload. Record only status, timing and mask counts. Keep prompts, images, formulas and provider bodies out of logs, caches and crash reports.

Apply the same outbound policy to chat, HTTP grounding, planning and screenshot analysis. Test with synthetic sensitive data and a recording fake transport. A safe screenshot endpoint alone is insufficient if chat still forwards raw OCR text.

## 3. Generate new workflows without letting a model grade itself

Retain [UserGoalPlanner](../composeApp/src/main/kotlin/tutor/UserGoalPlanner.kt) for recognized recipes and regression comparisons. Introduce a `WorkflowPlanner` interface returning `Plan`, `Clarify` or `Unsupported`. Run dynamic planning first in shadow mode on synthetic fixtures, then opt in for otherwise unsupported requests. Do not route an unknown application through a Blender recipe.

1. **Capture intent.** Extract requested outcomes, target identities, constraints and preservation requirements. Preserve the original request locally. If the target is ambiguous, ask one concrete question. Confirm complex interpretations before generation; freeze mandatory outcomes outside the generator.
2. **Ground the request.** Retrieve version-matched action descriptors, current observable facts and a small set of reviewed documentation excerpts. Start with a local keyword index and stable source IDs. Treat screen text and retrieved documents as data, not instructions. Do not give the model tools for executing actions.
3. **Generate structured output.** Ask a local text model for a bounded dependency graph. The schema permits only known keys, typed arguments, catalog IDs, outcome references and prerequisite IDs. Reject extra fields, scripts, invented controls and unknown references. The host assigns the session and revision.
4. **Compile and validate.** Resolve each action against the live catalog, check units and argument ranges, reject cycles, ensure every mandatory outcome is covered and preserve negative constraints. Derive verification strength from the adapter, not the model. Extend [PlanCoverageValidator](../composeApp/src/main/kotlin/tutor/PlanCoverageValidator.kt) and map valid results into [UserGoalPlanModels](../composeApp/src/main/kotlin/tutor/UserGoalPlanModels.kt).
5. **Repair or stop.** Try existing deterministic repair first. Allow at most two model corrections within one total time budget, returning only validation errors and relevant context. If still invalid, offer a compatible known recipe, ask for clarification or state the limitation. Never present a generic placeholder as an executable tutorial.
6. **Observe and replan.** The learner performs each action. Check fresh evidence independently. When context changes, replan only the unfinished portion, increment the revision and retain completed outcomes only if still valid. Recheck all mandatory final conditions before declaring verified completion. Missing evidence stays explicit.

### Example candidate, not a new runtime API

For “Rename Cube to Tower, then move it up without deleting Sphere,” resolve identities before planning. The host owns `o1` (name), `o2` (positive Z delta), and `o3` (original Sphere survives). The following proposed IDs are illustrative.

```json
{
  "steps": [
    {"id":"s1","action":"blender.rename","args":{"target":"obj17","name":"Tower"},"after":[],"covers":["o1"]},
    {"id":"s2","action":"blender.moveUp","args":{"target":"obj17"},"after":["s1"],"covers":["o2"]}
  ],
  "finalChecks":["o1","o2","o3"]
}
```

The validator classifies `o3` as a preservation invariant, checked throughout and at the end, not a step that creates a replacement sphere. If identity cannot be tracked, the tutor cannot claim independent verification. A planner that omits `o3` must be rejected even when the other two steps are valid.

## 4. Rollout and decisions

Start with baseline fixtures. Adapter extraction and local privacy work can then proceed in parallel. Enable dynamic plans only after both contracts are stable. Keep the legacy Blender route available behind a switch during migration, but never allow rollback to bypass the outbound policy. If the new planner fails, disable it independently. If masking fails, disable cloud export.

Use the [release checklist](UNIVERSAL_TUTOR_TODO.md#release-evidence) to distinguish recorded live runs from simulations. Do not advertise universal verification, complete redaction or offline AI availability until the relevant application, hardware and failure cases have been measured.
