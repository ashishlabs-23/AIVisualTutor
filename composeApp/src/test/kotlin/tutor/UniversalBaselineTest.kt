package tutor

import bridge.BlenderCaptureResult
import bridge.BlenderScreenCaptureService
import bridge.BlenderWindowInfo
import context.BaselineState
import context.EvidenceObservation
import context.EvidenceSource
import context.ExpectedState
import context.ObjectObservation
import context.ObservedState
import context.StateVerifier
import context.VerificationOperation
import context.VerificationStatus
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.time.Instant
import java.util.Properties
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Stage 00 synthetic component coverage: no Blender, desktop capture, OCR or model calls. */
class UniversalBaselineTest {
    private fun fixture(name: String): Properties = Properties().apply {
        val stream = assertNotNull(UniversalBaselineTest::class.java.getResourceAsStream("/universal/$name.properties"), name)
        stream.use { load(it) }
        assertEquals("00", getProperty("stage"), name)
        assertEquals("synthetic", getProperty("fidelity"), name)
    }

    // Object records: stable ID | name | type | Z location; records are separated by semicolons.
    private fun objects(value: String): List<ObjectObservation> = value.split(';')
        .filter { it.isNotBlank() }.map { record ->
            val fields = record.split('|')
            require(fields.size == 4) { "Malformed synthetic object: $record" }
            ObjectObservation(id = fields[0], name = fields[1], type = fields[2],
                sceneName = "Scene", metadata = mapOf("location.z" to fields[3]))
        }

    private fun verify(p: Properties, afterKey: String = "after", complete: Boolean = true,
                       runId: String = p.getProperty("id"), stale: Boolean = false) =
        StateVerifier().verify(
            ExpectedState(operation = VerificationOperation.valueOf(p.getProperty("operation")),
                targetName = p.getProperty("target"), targetProperty = p.getProperty("property"),
                expectedPropertyValue = p.getProperty("value")),
            BaselineState(runId = p.getProperty("id"), capturedAt = Instant.parse(p.getProperty("baselineAt")),
                applicationName = "Blender", sceneName = "Scene", objects = objects(p.getProperty("before"))),
            ObservedState(runId = runId, capturedAt = Instant.parse(p.getProperty("observedAt")),
                applicationName = "Blender", sceneName = "Scene", objects = objects(p.getProperty(afterKey)),
                isComplete = complete, metadata = if (stale) mapOf("freshness" to "STALE") else emptyMap()),
            listOf(EvidenceObservation(source = EvidenceSource.BLENDER,
                capturedAt = Instant.parse(p.getProperty("observedAt")), available = true))
        )

    @Test fun moveRequiresTargetProgressNotUnrelatedMovement() {
        val p = fixture("move")
        assertEquals(VerificationStatus.SUCCESS, verify(p).status)
        assertEquals(VerificationStatus.FAILURE, verify(p, "unchanged").status)
        assertEquals(VerificationStatus.FAILURE, verify(p, "wrongTarget").status)
        assertEquals(VerificationStatus.FAILURE, verify(p, "wrongDirection").status)
    }

    @Test fun renameRequiresStableIdentityNotANewObjectWithTheDesiredName() {
        val p = fixture("rename")
        val plan = UserGoalPlanner().planGoal(p.getProperty("goal"))
        assertEquals(VerificationOperation.RENAME, plan.steps.last().expectedState?.operation)
        assertEquals(p.getProperty("target"), plan.steps.last().expectedState?.targetName)
        assertEquals(VerificationStatus.SUCCESS, verify(p).status)
        assertEquals(VerificationStatus.FAILURE, verify(p, "unchanged").status)
        assertEquals(VerificationStatus.FAILURE, verify(p, "replacement").status)
    }

    @Test fun deletionRequiresTargetAbsenceInACompleteScene() {
        val p = fixture("delete")
        assertEquals(VerificationStatus.SUCCESS, verify(p).status)
        assertEquals(VerificationStatus.FAILURE, verify(p, "wrongTarget").status)
        assertEquals(VerificationStatus.FAILURE, verify(p, "renamedOnly").status)
        assertEquals(VerificationStatus.UNCERTAIN, verify(p, complete = false).status)
    }

    @Test fun staleResponseCannotVerifyEvenWhenItsFinalStateMatches() {
        val p = fixture("stale-response")
        val result = verify(p)
        assertEquals(VerificationStatus.UNCERTAIN, result.status)
        assertTrue(result.explanation.contains("stale", ignoreCase = true))
    }

    @Test fun differentRunAndExplicitlyStaleResponsesCannotVerify() {
        val p = fixture("move")
        assertEquals(VerificationStatus.UNCERTAIN, verify(p, runId = "obsolete-run").status)
        assertEquals(VerificationStatus.UNCERTAIN, verify(p, stale = true).status)
    }

    @Test fun unsupportedGoalRetainsManualVerificationLimitInsteadOfInventingTelemetry() {
        val p = fixture("unsupported-goal")
        val plan = UserGoalPlanner().planGoal(p.getProperty("goal"))
        assertEquals(p.getProperty("goal"), plan.goalText)
        assertFalse(plan.isAmbiguous)
        assertTrue(plan.requiredOutcomes.isNotEmpty())
        assertTrue(plan.requiredOutcomes.all { it.verificationStrategy.name == p.getProperty("expectedStrategy") })
        assertTrue(plan.requiredOutcomes.all { !it.limitationNote.isNullOrBlank() })
        assertTrue(plan.steps.isNotEmpty())
        assertTrue(plan.steps.all { it.expectedState == null && it.verificationStrategy == VerificationStrategy.MANUAL_CHECK })
    }

    @Test fun screenshotCancellationIsRepeatableAndDoesNotAnalyzeOrAdvance() = runBlocking {
        screenshotScenario(changeGoal = false)
    }

    @Test fun screenshotFromAnOldGoalIsRejectedBeforeAnalysis() = runBlocking {
        screenshotScenario(changeGoal = true)
    }

    private suspend fun screenshotScenario(changeGoal: Boolean) {
        val p = fixture("screenshot-cancellation")
        val controller = TutorController()
        controller.startUserGoal(p.getProperty("goal"))
        val image = BufferedImage(p.getProperty("width").toInt(), p.getProperty("height").toInt(), BufferedImage.TYPE_INT_ARGB)
        val path = Files.createTempFile("universal-baseline-", ".png")
        var analysisCalls = 0
        val coordinator = ScreenshotHelpCoordinator(controller,
            captureService = object : BlenderScreenCaptureService {
                override suspend fun captureBlenderWorkspace(excludeOverlayAction: (suspend () -> Unit)?,
                    restoreOverlayAction: (suspend () -> Unit)?): BlenderCaptureResult {
                    excludeOverlayAction?.invoke()
                    restoreOverlayAction?.invoke()
                    return BlenderCaptureResult.Success(image, path.toString(), BlenderWindowInfo(
                        hwnd = 1L, processId = 1L, title = "Synthetic Blender",
                        bounds = Rectangle(0, 0, image.width, image.height), isVisible = true,
                        isMinimized = false, isMaximized = false, isForeground = true))
                }
            },
            analysisBoundary = object : ScreenshotAnalysisBoundary {
                override suspend fun submitForAnalysis(context: ScreenshotHelpContext): ScreenshotAnalysisSubmissionResult {
                    analysisCalls++
                    return ScreenshotAnalysisSubmissionResult.Rejected("Unexpected synthetic analysis call")
                }
            })
        try {
            assertTrue(ImageIO.write(image, "png", path.toFile()))
            assertTrue(coordinator.startCapture())
            assertEquals(ScreenshotHelpLifecycleStage.PREVIEW_READY, coordinator.state.stage)
            val originalPlan = assertNotNull(controller.activePlan)
            val originalStep = controller.currentStep
            if (changeGoal) {
                controller.startUserGoal(p.getProperty("replacementGoal"))
                assertFalse(coordinator.confirmScreenshot())
                assertEquals(ScreenshotHelpLifecycleStage.ERROR, coordinator.state.stage)
                assertEquals(p.getProperty("replacementGoal"), controller.activePlan?.goalText)
            } else {
                repeat(p.getProperty("cancelCount").toInt()) { coordinator.cancelHelp() }
                assertFalse(coordinator.confirmScreenshot())
                assertEquals(ScreenshotHelpLifecycleStage.CANCELLED, coordinator.state.stage)
                assertEquals(originalPlan, controller.activePlan)
                assertEquals(originalStep, controller.currentStep)
            }
            assertFalse(Files.exists(path))
            assertEquals(0, analysisCalls)
            assertEquals(0, controller.state.currentStepIndex)
            assertFalse(controller.isStepIndexCompleted(0))
        } finally {
            coordinator.dismiss()
            Files.deleteIfExists(path)
            image.flush()
        }
    }
}
