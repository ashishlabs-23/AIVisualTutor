# A3 recovery and A4 Excel validation

Date: 2026-12-26. Repository: [ashishlabs-23/AIVisualTutor](https://github.com/ashishlabs-23/AIVisualTutor). Implementation: [95a6ded](https://github.com/ashishlabs-23/AIVisualTutor/commit/95a6ded). Excel constant-cell guard: [c966c2f](https://github.com/ashishlabs-23/AIVisualTutor/commit/c966c2f).

## Automated evidence

| Run | Passed | Failed | Skipped |
|---|---:|---:|---:|
| [Windows Server 2025, JDK 17, focused, 95a6ded](https://github.com/ashishlabs-23/AIVisualTutor/actions/runs/51932561004) | 255 | 0 | 4 |
| [Windows Server 2025, JDK 17, final c966c2f](https://github.com/ashishlabs-23/AIVisualTutor/actions/runs/51932966263) | 255 | 0 | 4 |
| Linux ARM64, JDK 17, forced rebuild, focused, c966c2f | 474 | 0 | 6 |
| Linux ARM64, JDK 17, headless, full suite, c966c2f | 928 | 10 | 25 |

The Windows job used a disposable Microsoft-hosted runner, not the user's laptop. The [manual workflow](../../.github/workflows/windows-validation.yml) runs on demand with read-only repository permission. It verified native HWND click-through and no-activation style bits on an AWT window, parsed the production Excel PowerShell and loaded its Win32 types without Office, and exercised the absent-Blender locator path. It also ran the overlay, projection, simulated UI Automation, adapter, recovery, avatar, local inference and privacy suites. Four live Blender cases skipped because the required executable was not found. No live workbook or learner screenshots were used.

The focused Windows run includes 84 avatar, 20 legacy recovery, 14 Excel evidence, 4 cross-application, 27 inference and 12 privacy tests. Counts overlap the totals. No model weights were used. See the [B2 validation plan](../../docs/B2_VALIDATION_PLAN.md) for the difference between a loopback fixture and a deployed model.

The full Linux build is **not green**. The ten failures match the prior [baseline](a3-projection-overlay.md): six Tesseract native calls, the two graphical phase runners, headless screen bounds and the Windows-only absent-Blender test. The latter two passed on Windows. Two new Windows-only tests skipped on Linux. Generated reference-image changes were excluded from the commits.

```sh
unset DISPLAY
bash gradlew :composeApp:test --max-workers=3 --rerun-tasks --tests 'adapter.*' --tests 'tutor.*' --tests 'bridge.*RegressionTest' --tests 'overlay.OverlayTargetTest' --tests 'context.*Projection*' --tests 'ui.avatar.*' --tests 'inference.*' --tests 'privacy.*'
bash gradlew test --max-workers=3
```

## What changed

The controller obtains a `LessonRecovery` from the active module. Blender scene diagnosis, baseline capture, prerequisite inference and retries are in `adapter/blender/BlenderRecoveryCoordinator.kt`; the old name is a compatibility alias. Generic assistance does not call a scene verifier. A late spreadsheet verification cannot complete another session. Failed or uncertain spreadsheet rechecks withdraw prior completion. Manual confirmation is visibly unverified and does not award progress.

Excel uses the first coherent saved workbook and worksheet observed after detection. The process ID, window handle, workbook path, sheet name and worksheet CodeName must match. Projection and formula checks are independent: a missing screen rectangle hides the highlight, but verification still requires an actual formula and single-cell selection. The reader neither edits nor opens files. It does not support Excel for the web or silently select another Office instance.

## Remaining interactive acceptance checks

Use synthetic data and a disposable Windows desktop. Do not run legacy capture fixtures against unsaved Blender work: their setup terminates running Blender processes.

1. Follow [the Excel instructions](../../docs/INSTALLATION.md#optional-desktop-exercises-and-local-inference) with a saved workbook, two worksheets and values 1, 2 and 3 in A1:A3. The B1 projection should follow a moved window, including a negative monitor origin. Hide guidance for another foreground application, clipped cells and unsupported panes.
2. Verify the real formula `=SUM(A1:A3)` in selected B1. The number `6`, literal text `'=SUM(A1:A3)`, `=SUM(A1:A2)`, another workbook, another worksheet or a different selected cell must not pass. An unavailable selection must be uncertain, not a learner failure. Recheck after undo and after switching sheets.
3. Close the workbook or switch applications while verification is pending. No old result may advance a new lesson. Unknown targets should expose only visual assistance and manual, unverified confirmation.
4. In a disposable Blender session exercise baseline capture, a mismatch, a retry, successful verification and a target switch during verification. Check real pointer pass-through, focus restoration and mixed-DPI alignment. A native style-bit check alone does not establish those behaviors.
