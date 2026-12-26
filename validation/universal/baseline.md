# Stage 00: baseline and integration results

Linux ARM64, headless, Gradle 8.9, JVM toolchain 17. The original checkout was isolated from the merge candidate. No live Windows, Blender, Excel or local model validation was performed. Full suite status: **not green**.

| Run | Total | Passed | Failed | Skipped |
|---|---:|---:|---:|---:|
| Original `main` (`9770230`) | 749 | 716 | 11 | 22 |
| Avatar-only filter on merge `1eb7377` | 84 | 84 | 0 | 0 |
| Integrated through `6f46b2e`, before rename fix | 892 | 858 | 11 | 23 |
| Integrated after missing-ID fix | 892 | 859 | 10 | 23 |

The failing test names were compared using Gradle's JUnit XML. Every remaining failure was also present on the original main branch. The added skip is `context.LiveBlenderEndToEndTest.testPhase12ModeTransitionInLiveBlender`. Skips are not passes. The full integration run passed all eight [fixture tests](fixtures.md), four A1 contract tests, fourteen [B2 probe/router tests](../../docs/B2_LOCAL_INFERENCE.md) and 84 avatar tests.

`StateVerificationTest.missingIdentityDoesNotInferRenameOrSuccess` previously returned success for an old and a new object of the same type without IDs. The verifier now returns uncertain when it cannot establish target identity. A name change alone does not exclude deletion and replacement.

## Remaining failures

| Suite | Count | Observed limitation |
|---|---:|---|
| `TesseractOcrServiceTest` | 6 | Native runtime unavailable (`UnsatisfiedLinkError`); no valid OCR comparison on this host. |
| `Phase8EndToEndValidationRunner`, `Phase9EndToEndValidationRunner`, `OverlayManagerTest` | 3 | AWT `HeadlessException`; requires an interactive desktop. |
| `LiveDesktopBlenderCaptureIntegrationTest` | 1 | Windows-only lookup returned unsupported-platform error rather than the expected `NotRunning`. |

## Reproduce

From a disposable checkout run `bash gradlew test --max-workers=3` on Linux or `.\gradlew.bat test` on Windows. **Save work and use an isolated Windows test machine**: some existing live tests force-close Blender processes. Tests can regenerate tracked evidence images and reports. Keep those out of implementation commits. Before rerunning a filtered task, archive `composeApp/build/test-results/test` because Gradle replaces its contents.

```powershell
.\gradlew.bat test --tests 'tutor.UniversalBaselineTest' --tests 'adapter.AdapterContractTest' --tests 'inference.*' --tests 'ui.avatar.*' --tests 'context.StateVerificationTest'
```

See [merge review](merge-review.md) for interactive checks. Stage 00 remains open for the Windows run. A1 is an additive contract, not a replacement for the controller or a completed Excel adapter. B2 uses injected probes, not a deployed inference runtime.
