# Stage 00 synthetic regression fixtures

`UniversalBaselineTest` adds eight fixture-driven `kotlin.test` tests for the current planner, state verifier and screenshot-help coordinator. The six fixtures live in `composeApp/src/test/resources/universal/`. No production or UI files are changed.

## Fixture matrix

| Fixture | Production boundary | Expected assertions |
| --- | --- | --- |
| `move.properties` | `StateVerifier` | Upward movement of Cube succeeds. No movement, moving Light instead, and downward movement fail. |
| `rename.properties` | `UserGoalPlanner`, `StateVerifier` | Planner requests RENAME to PlayerMesh. A stable-ID rename succeeds; unchanged state and a replacement object with the desired name fail. |
| `delete.properties` | `StateVerifier` | Removing Cube from a complete scene succeeds. Deleting Light or merely renaming Cube fails. Incomplete post-action scene evidence is uncertain. |
| `unsupported-goal.properties` | `UserGoalPlanner` | Ocean simulation preserves the requested goal and uses MANUAL_CHECK, with a limitation note and no invented ExpectedState. This captures the current general fallback, not an explicit unsupported-goal rejection. |
| `stale-response.properties` | `StateVerifier` | A matching final state captured before the baseline is uncertain. A separate test reuses the move fixture to reject another run ID and explicit STALE metadata. |
| `screenshot-cancellation.properties` | `ScreenshotHelpCoordinator`, `TutorController` | Repeated preview cancellation removes the PNG, blocks confirmation and analysis, and preserves the active plan, step and incomplete progress. A separate test switches goals and rejects the old preview before analysis. |

## Fixture format

Fixtures use Java Properties and require `stage=00` and `fidelity=synthetic`. State records use `id|name|type|location.z`, separated by semicolons. IDs remain stable across a real synthetic transition; the rename replacement control deliberately changes identity. Fixed ISO-8601 timestamps make freshness assertions independent of execution time. Every state assertion supplies available synthetic Blender evidence to exercise authoritative-state semantics without opening Blender.

`after` is the successful-looking post-action state. Named variants such as `wrongTarget`, `unchanged`, `replacement` and `renamedOnly` are negative controls. Screenshot dimensions and cancellation count come from the screenshot fixture. Its test generates a small PNG in a temporary file and removes it in a `finally` block. The fake capture service and rejecting analysis boundary make desktop capture and external model calls unnecessary.

## Baseline execution

Run the existing JVM test task with the filter `tutor.UniversalBaselineTest`, using the project's normal test runner. No dependencies or build configuration were added. See [baseline.md](baseline.md) for the execution environment and results.

This is synthetic component coverage, not live desktop or end-to-end validation. The stale-response checks cover state evidence and old screenshot previews before submission. They do not cover analysis that returns after cancellation or after a goal switch, cancellation while capture is in flight, or restarting the same goal with a new plan identity. Those require dedicated in-flight lifecycle regression coverage.

## Existing coverage inspected

The fixture tests reuse contracts demonstrated in `UserGoalPlannerTest`, `Phase11ActionSemanticsVerificationTest`, `UniversalVerifyAndStateSyncRegressionTest`, `StaleEvidenceGuardTest`, `SelectionCancellationLifecycleTest` and `ScreenshotHelpWorkflowTest`. The new suite provides one compact Stage 00 entry point rather than replacing those broader suites.
