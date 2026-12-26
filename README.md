# AI Visual Tutor

> **Integration build:** Built-in cloud AI calls are disabled even with API keys. See [outbound policy](docs/B1_OUTBOUND_POLICY.md). On Windows, select **Detect active app** and focus the intended window within three seconds. [Discovery and verification limits](validation/universal/a2-b1.md).

AI Visual Tutor is an intelligent Windows desktop application built with Kotlin, Compose Multiplatform Desktop, and a .NET capture bridge. It combines guided tutorial workflows, transparent click-through screen overlays, closed-loop application state verification, an evidence-adaptive pedagogical fading engine, dynamic target positioning, and an interactive conversational AI framework.

---

## Manual setup and checks (Windows)

1. Install **JDK 17** and set `JAVA_HOME`. Use Windows PowerShell 5.1 for desktop Excel. The optional Windows capture bridge needs the .NET 10 SDK. See [installation](docs/INSTALLATION.md) for the build steps. From the repository root run `.\gradlew.bat :composeApp:run` (first build needs dependency access). No model or cloud API key is required.
2. **Excel:** Open one installed desktop Excel instance, not Excel for the web. Save a disposable `.xlsx` locally. Use a normal worksheet, no split or frozen panes, no merged or hidden target cells, scrolled to A1. Put 1, 2, 3 into A1:A3. Select a cell, click **Detect active app** in the tutor and refocus Excel within three seconds. Wait for connection. Select or type one goal below, then click **Start Tutoring**.

   | Goal | Enter in Excel | Expected display |
   |---|---|---:|
   | `Enter =SUM(A1:A3) in B1` | `=SUM(A1:A3)` in B1 | 6 |
   | `Enter =AVERAGE(A1:A3) in B2` | `=AVERAGE(A1:A3)` in B2 | 2 |
   | `Enter =MAX(A1:A3) in B3` | `=MAX(A1:A3)` in B3 | 3 |

   Return to Excel for the highlight. Enter the formula yourself, press Enter, **reselect the target cell** and click **Verify**. A number or text that looks like a formula is not sufficient. End the lesson before changing documents and detect again. Check that another sheet, a wrong target or a changed formula cannot pass. Verify window movement, focus changes and mixed-DPI alignment manually. Missing geometry hides the outline; it is not a verification result.
3. **Blender:** Follow the [add-on setup](#blender-api-connection--integration-setup) for live verification. Save your work first. Legacy live capture tests can terminate running Blender processes; use a disposable Windows machine or the manual **Windows tutor validation** GitHub Actions workflow, not a working desktop. CI does not prove live Office or Blender behavior.
4. **Local AI:** The stock launcher uses built-in guidance. There is no end-user model switch yet. Starting a server or setting API keys does not activate it. For an approved development build, [wire the deployment](docs/B2_LOCAL_INFERENCE.md#desktop-startup), verify the server process, model integrity/license and outbound isolation, and complete the [Windows hardware and latency checklist](docs/B2_VALIDATION_PLAN.md). The app does not install weights or manage the server. To roll back, launch without a deployment and stop the separately managed server.
5. **Screenshots:** Automatic redaction is a tested component, not yet connected to preview. Use only synthetic data for capture tests. Do not assume sensitive content is masked. Built-in cloud dispatch remains blocked.

## Key Capabilities

* **Unified Tutorial & Real-Time Assistant Interface:**
  * **Header & Workflow Progress:** Displays the active tutorial (e.g. *Blender Tutorial: Create a Sphere*), difficulty badge (*🌱 Beginner*), and multi-step progress bar.
  * **Action Preview Card:** Visual step illustration, action instructions, and direct step navigation controls.
  * **Automated Action Verification Card:** Real-time closed-loop tracking displaying verification status (*"Waiting for your action... The tutor will automatically verify once action is completed"*).
  * **"Need Help?" Scaffolding:** Immediate deterministic recovery via **`[🆘 I'm Stuck on this Step]`** and **`[💡 Give me a Hint]`**.
  * **Interactive Chat & Pedagogical Explanation Tabs:** Chat directly with the tutor or view in-depth conceptual hints, reflection questions, and adaptive guidance rationale.
  * **Current Progress Checklist:** Visual task progression checklist tracking completed steps, current active task, and remaining goals.

* **Conversation and guidance:** The avatar and panel share a conversation coordinator. Approved B2 text replies are guidance only. Legacy provider key indicators do not authorize network traffic.
  * **Deterministic State Mismatch Diagnosis:** When clicking "I'm Stuck", the tutor immediately runs `StateMismatchDiagnosticEngine` to identify discrepancies (e.g., Object Mode vs Edit Mode, active object selection) and provides deterministic recovery guidance even when offline.

* **Layered Dynamic Target Positioning & Visual Glow Overlay:**
  * **Multi-Layer Resolution:** Resolves target coordinates via **UI Automation (UIA) $\rightarrow$ Spatial OCR $\rightarrow$ Multimodal Visual Grounding $\rightarrow$ Window Bounds Validation $\rightarrow$ Graceful Abstention**.
  * **Physical Screen Illumination:** The **`[✨ Show Glow]`** button and tutor guidance directives automatically illuminate glowing highlight rectangles and callout arrows over physical controls on the learner's display.
  * **Transparent Click-Through:** Layered window composites graphics over external applications without intercepting mouse clicks or stealing window focus.

* **Adaptive Pedagogical Engine (Phase 7):** Dynamically adjusts guidance specificity using pedagogical fading:
  * **Stage 1 (Direct Guidance):** Explicit control naming, exact button location, and visual overlay bounding box.
  * **Stage 2 (Conceptual Hint):** High-level task rationale and interface region; withholds low-level clicks to encourage independent recall.
  * **Stage 3 (Reflection Question):** Socratic conceptual prompt with interactive answer input, "Submit Answer" evaluation, and "I'm Stuck" scaffolding step-down.
  * **Scaffolding Recovery:** Automatically steps down to stronger guidance when the learner struggles, while isolating competence across skill domains.

* **Application Adapters & Deep Blender Integration (Phase 8):**
  * Deep application state inspection over loopback HTTP/REST (`127.0.0.1:47629`).
  * Real-time 3D viewport transform tracking (`G`, `R`, `S` modal operations) via a lightweight timer and `/api/v1/version` event counter.
  * Authoritative multi-modal evidence reconciliation: ground-truth application facts take precedence over visual/OCR inferences, and stale or out-of-order snapshots are rejected.
  * Continuous background auto-verification tracking learner progress in real time.

* **Blender Action Semantics & Evidence-Grounded Verification Hardening (Phase 11):**
  * Authoritative verification across `ROTATE`, `DELETE`, `MOVE`, `SCALE`, `CREATE`, `SELECT`, and `RENAME`.
  * Complete false-positive elimination for 3D orientation (e.g. upside-down cube) using 3D Euler coordinate analysis ($\cos\alpha\cos\beta \le -0.5$) rather than naive tool selection or generic delta checks.
  * Robust delete verification guaranteeing that the intended target existed prior to deletion and is absent post-action, preventing deselection or hiding from falsely passing.
  * Safe baseline lifecycle preservation preventing retry attempts from overwriting pre-action states.

* **Workflow Intelligence & Multi-Step Task Verification (Phase 12):**
  * Multi-step workflow planning across compound modeling goals (Create, Move, Scale, Rotate, Rename, Delete with preservation).
  * Dependency-aware step progression ensuring dependent steps remain blocked until prerequisites are verified.
  * Decoupled step-level vs workflow-level verification ensuring all mandatory outcomes must be satisfied in the active Blender scene before final goal completion.

* **Universal Screen Capture Bridge:**
  * High-performance .NET 10 Windows Graphics Capture (WGC) bridge and frozen-snapshot multi-monitor region selector (`Ctrl+Alt+F12` and `Ctrl+Shift+Space`).

---

## System Architecture

```text
+-----------------------------------------------------------------------------------------+
|                                    AIVisualTutor                                        |
|                                                                                         |
|  +---------------------------+       +------------------------+                         |
|  | Windows UI Automation     |       | Visual Context / OCR   |                         |
|  | PerceptionEngine (UIA)    |       | Tesseract & Screenshot |                         |
|  +-------------+-------------+       +-----------+------------+                         |
|                |                                 |                                      |
|                | [SEMANTIC_UI_AUTOMATION]        | [OCR_TEXT / VISUAL_PREDICTION]       |
|                v                                 v                                      |
|       +--------------------------------------------------------+                        |
|       |               EvidenceReconciler                       |                        |
|       |  - Enforces Ground-Truth Precedence                    |                        |
|       |  - Reconciles Mode & Selection Conflicts               |                        |
|       |  - Rejects Stale / Out-of-Order Snapshot Versions      |                        |
|       +---------------------------+----------------------------+                        |
|                                   ^                                                     |
|                                   | [DIRECT_APPLICATION_STATE]                         |
|                                   |                                                     |
|                     +-------------+---------------------+                               |
|                     |     BlenderApplicationAdapter     |                               |
|                     |  - REST API (/api/v1/snapshot)    |                               |
|                     |  - Fast Change (/api/v1/version)  |                               |
|                     +-------------+---------------------+                               |
+-----------------------------------|-----------------------------------------------------+
                                    | Loopback HTTP (127.0.0.1:47629)
                                    v
+-----------------------------------------------------------------------------------------+
|                               Blender 5.2.2 LTS                                         |
|                                                                                         |
|  +-----------------------------------------------------------------------------------+  |
|  | AI Visual Tutor State Add-on (ai_visual_tutor_state v0.2.0)                       |  |
|  | - Main-thread inspection via bpy.app.timers                                       |  |
|  | - Viewport transform timer capturing interactive G/R/S manipulations             |  |
|  | - Stable object session UIDs and versioned state snapshots                        |  |
|  +-----------------------------------------------------------------------------------+  |
+-----------------------------------------------------------------------------------------+
                                    |
                                    v
       +--------------------------------------------------------+
       |           Adaptive Pedagogical Engine (Phase 7)        |
       |  - Pedagogical Fading (Direct -> Hint -> Question)     |
       |  - Scaffolding Recovery on Consecutive Failure         |
       |  - Closed-Loop Action Verification Feedback Loop       |
       +--------------------------------------------------------+
                                    |
                                    v
       +--------------------------------------------------------+
       |         Conversational AI & Overlay Controller         |
       |  - Smart Chatbot Provider (Groq / Gemini / Offline)    |
       |  - Dynamic Target Positioning (UIA -> OCR -> Ground)   |
       |  - Interactive Glow Overlay & Continuous Auto-Verify   |
       +--------------------------------------------------------+
```

---

## Getting Started

### Prerequisites

* **Operating System:** Windows 10 (build 19041+) or Windows 11 (x64)
* **Java Development Kit:** JDK 17 (Microsoft Build of OpenJDK 17 or Eclipse Adoptium Temurin 17 recommended)
* **.NET Runtime:** .NET 10 SDK (for the Windows Graphics Capture bridge)
* **Blender:** Blender 4.0+ (Blender 5.2.2 LTS verified)

### Blender API Connection & Integration Setup

The AI Visual Tutor connects directly to Blender via an embedded, non-blocking state adapter add-on over local loopback (`127.0.0.1:47629`).

#### 1. Add-on Location & Installation
The add-on package is located at `blender/ai_visual_tutor_state/`. To install it in Blender 5.2 (or 4.x):
```powershell
$blenderVersion = "5.2"  # or your installed version (e.g. 4.2, 4.0)
$dest = "$env:APPDATA\Blender Foundation\Blender\$blenderVersion\scripts\addons\ai_visual_tutor_state"
New-Item -ItemType Directory -Force -Path $dest
Copy-Item -Path "blender\ai_visual_tutor_state\*" -Destination $dest -Recurse -Force
```

#### 2. Enable the Add-on in Blender
- **Option A (GUI)**: In Blender, go to **Edit** > **Preferences** > **Add-ons** (or **Legacy Add-ons** in 4.2+), search for **AI Visual Tutor State Adapter**, and enable the checkbox.
- **Option B (Python Console)**: In Blender's Python console workspace, run:
  ```python
  import addon_utils; addon_utils.enable("ai_visual_tutor_state", default_set=True)
  import bpy; bpy.ops.wm.save_userpref()
  ```

#### 3. Communication Bridge Protocols
Once enabled, Blender listens on `127.0.0.1:47629` using `SO_REUSEADDR`:
* **HTTP REST API (v1 Schema)**:
  - `GET /api/v1/health`: Session status, version, and active scene.
  - `GET /api/v1/snapshot`: Complete JSON scene graph snapshot (objects, transforms, active mode, active object, selection).
  - `GET /api/v1/version`: Lightweight sequence tracking (`snapshotVersion`, `eventCounter`, `activeMode`, `selectedCount`).
  - `GET /api/v1/close`: Graceful session disconnection.
* **Raw TCP Streaming**:
  - `AIVT_STATE_V1` TSV snapshot streaming for low-latency Kotlin socket observations.
* **Real-time Event Tracking**:
  - Viewport transform timer polling interactive transformations (`G`, `R`, `S`) every 0.1s.
  - Dependency graph hooks (`depsgraph_update_post` and `load_post`) for scene graph mutations.

#### 4. Automatic Connection & Avatar Feedback
When both Blender and the tutor desktop application are running:
* Telemetry queries `127.0.0.1:47629` every 2.5 seconds.
* The header status badge indicates `● Blender connected (port 47629)` in green.
* The robot avatar wakes up from `OFFLINE` (sleeping) to `IDLE` (warm glowing amber eyes) with target-aware gaze and pointing.

### Installation & Execution

1. **Clone the repository:**
   ```powershell
   git clone https://github.com/ashishlabs-23/AIVisualTutor.git
   cd AIVisualTutor
   ```

2. **Use the offline defaults.** No API key or `.env` file is required. Review the manual checks above before live testing.

3. **Run the Application:**
   ```powershell
   $env:JAVA_HOME = "C:\Path\To\JDK17"
   .\gradlew.bat :composeApp:run
   ```

4. **Run focused tests without Office or model weights:**
   ```powershell
   .\gradlew.bat :composeApp:test --tests 'inference.*' --tests 'privacy.*' --tests 'adapter.Excel*' --tests 'adapter.CrossApplicationTest'
   ```

---

## Global Keyboard Shortcuts

| Shortcut | Action |
| --- | --- |
| `Ctrl+Alt+F12` | Capture previous external application window |
| `Ctrl+Shift+Space` | Launch universal fullscreen region selector |
| `Esc` | Cancel active region selection and restore focus |

---

## Project Documentation & Phase Roadmap

For each phase of development, refer to its comprehensive documentation file:

* [docs/PHASE_0.md](docs/PHASE_0.md) — Research Questions, Empirical Methodology, and Evaluation Framework
* [docs/PHASE_1.md](docs/PHASE_1.md) — Core Tutor Panel, Floating Dock, and Transparent Click-Through Overlay
* [docs/PHASE_2.md](docs/PHASE_2.md) — Windows Graphics Capture Bridge and Frozen Snapshot Selection
* [docs/PHASE_3.md](docs/PHASE_3.md) — Universal Visual Context Acquisition and Coordinate Normalization
* [docs/PHASE_4.md](docs/PHASE_4.md) — Multi-Modal Perception (UIA, Tesseract OCR) and Deterministic Evidence Evaluation
* [docs/PHASE_5.md](docs/PHASE_5.md) — Evidence-Adaptive Grounding, Mode Routing, and Research Evaluation
* [docs/PHASE_6.md](docs/PHASE_6.md) — Closed-Loop State Verification and Initial Loopback TCP Provider
* [docs/PHASE_7.md](docs/PHASE_7.md) — Adaptive Pedagogical Engine, Pedagogical Fading, and Scaffolding Recovery
* [docs/PHASE_8.md](docs/PHASE_8.md) — Application Adapters, Deep Blender Integration, Evidence Provenance, and Real-Time State Verification
* [validation/phase-9/LIVE_VISUAL_ACCEPTANCE_REPORT.md](validation/phase-9/LIVE_VISUAL_ACCEPTANCE_REPORT.md) — Phase 9: Live Visual Acceptance and 3D Highlighting Reliability
* [validation/phase-10/EVIDENCE_ADAPTIVE_TUTORING_REPORT.md](validation/phase-10/EVIDENCE_ADAPTIVE_TUTORING_REPORT.md) — Phase 10: Evidence-Adaptive Visual Tutoring & Closed-Loop Adaptation
* [PHASE_11_BLENDER_VERIFICATION_REPORT.md](PHASE_11_BLENDER_VERIFICATION_REPORT.md) — Phase 11: Blender Action Semantics & Evidence-Grounded Verification Hardening

Technical Remediation & Quality Audits:
* [validation/blender-sync/UNIVERSAL_VERIFY_BUTTON_REPORT.md](validation/blender-sync/UNIVERSAL_VERIFY_BUTTON_REPORT.md) — Universal Verify and State Synchronization Audit
* [docs/remediation/chat-and-provider-audit.md](docs/remediation/chat-and-provider-audit.md) — Provider Discovery, Groq API, and Config Audit
* [docs/remediation/stuck-and-glow-validation.md](docs/remediation/stuck-and-glow-validation.md) — State Mismatch Diagnosis & Dynamic Overlay Validation
* [docs/remediation/feature-status.md](docs/remediation/feature-status.md) — Full Architectural Feature Implementation Status Matrix

---

## Repository Structure

```text
AIVisualTutor/
├── composeApp/
│   ├── src/main/kotlin/
│   │   ├── adapter/            # Reusable ApplicationAdapter contracts, BlenderAdapter, EvidenceReconciler
│   │   ├── bridge/             # Windows Graphics Capture bridge and global hotkey hooks
│   │   ├── chat/               # Conversational AI framework (Groq, Gemini, SmartProvider, ApiKeyConfig)
│   │   ├── context/            # Perception, DynamicTargetPositioningService, OCR, VisualGrounding
│   │   ├── models/             # Application, tutor event, and session models
│   │   ├── overlay/            # Transparent Skiko click-through overlay window
│   │   ├── pedagogy/           # AdaptivePedagogicalEngine, AdaptationPolicy, LearnerStatePersistence
│   │   ├── selection/          # Multi-monitor desktop freezing and region selection
│   │   ├── tutor/              # TutorController, step navigation, and mock curriculum data
│   │   └── ui/                 # Compose Desktop panels: TutorPanel, InstructionCard, ChatbotPanel
│   └── src/test/kotlin/        # 346 comprehensive headless and live integration tests
├── blender/
│   └── ai_visual_tutor_state/  # Blender add-on exposing REST /api/v1/ endpoints and viewport tracking
├── wgc-bridge/                 # .NET 10 Windows Graphics Capture C# native bridge
└── docs/                       # Single specification & validation report for each phase
```
