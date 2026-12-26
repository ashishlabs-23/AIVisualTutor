package adapter

import adapter.blender.BlenderModule
import adapter.blender.BlenderRecoveryCoordinator
import adapter.excel.*
import context.ApplicationContext
import context.TargetLocalizationSource
import java.awt.Rectangle
import kotlinx.coroutines.*
import models.ApplicationType
import overlay.OverlaySnapshot
import overlay.overlayRegion
import tutor.*
import kotlin.test.*

class CrossApplicationTest {
    private val sample = ExcelSnapshot("92:23", "C:\\Demo\\Budget.xlsx", "Summary", "B1", "=SUM(A1:A3)", Rectangle(-80, 30, 40, 16))
    private var current: ExcelSnapshot? = sample
    private var block: CompletableDeferred<Unit>? = null
    private val started = CompletableDeferred<Unit>()
    private val requestedTargets = mutableListOf<ExcelCellTarget>()
    private val reader = object : ExcelReader {
        override suspend fun read(windowId: String, target: ExcelCellTarget): ExcelSnapshot? {
            assertEquals("92:23", windowId)
            requestedTargets += target
            val evidence = current
            block?.let { started.complete(Unit); it.await() }
            return evidence
        }
    }
    private val modules = TutorialModules(BlenderModule(), ExcelModule(reader))
    private val controller = TutorController(modules = modules)
    private val registry = modules.registry()
    private fun discover(name: String) = assertIs<DiscoveryResult.Found>(registry.discover(
        ApplicationContext(applicationName = name, processName = name, windowTitle = "Synthetic", pid = 92, windowHandle = 23))).target
    private suspend fun start() {
        assertTrue(controller.bindTarget(discover("excel.exe")))
        assertNull(controller.startUserGoal("=SUM(A1:A3)"))
        assertTrue(controller.activeModule!!.isAvailable())
        assertNull(controller.startUserGoal("make a cube"))
        val plan = assertNotNull(controller.startUserGoal("Enter =SUM(A1:A3) in B1"))
        assertEquals(ApplicationType.EXCEL, plan.application)
        assertTrue(plan.validationResult!!.isValid, plan.validationResult.toString())
        assertFalse(controller.goalProgressTracker.isGoalCompleted())
    }

    @Test fun excelProjectsAndVerifiesThenRevokesOnEvidenceLoss() = runBlocking {
        start()
        val projection = controller.resolveDynamicTarget()
        assertEquals(TargetLocalizationSource.TARGET_PROJECTION, projection.source)
        assertEquals(-80f, projection.region?.x)
        val locator = controller.activeModule!!.overlayTarget(controller.discoveredTarget!!.binding)!!
        current = sample.copy(bounds = Rectangle(-30, 30, 40, 16))
        assertEquals(70f, overlayRegion(projection.region, locator.locate(), -100f)?.x)
        val recovery = controller.recoveryCoordinator
        assertIs<ClosedLoopRecoveryState.VerifiedSuccess>(recovery.verifyActiveStep())
        assertTrue(controller.goalProgressTracker.isGoalCompleted())
        current = sample.copy(selection = null)
        assertIs<ClosedLoopRecoveryState.NeedsMoreEvidence>(recovery.verifyActiveStep())
        assertEquals(0, recovery.getVerifiedFailuresCount(0))
        assertFalse(controller.isStepIndexCompleted(0))
        assertEquals(OverlaySnapshot.Unavailable, locator.locate())
    }

    @Test fun workbookSheetAndFormulaMismatchNeverComplete() = runBlocking {
        start()
        val recovery = controller.recoveryCoordinator
        for (bad in listOf(sample.copy(workbook = "C:\\Other\\Budget.xlsx"), sample.copy(sheet = "Other"), sample.copy(formula = "=6"))) {
            current = bad
            recovery.verifyActiveStep()
            assertFalse(controller.goalProgressTracker.isGoalCompleted())
        }
        assertIs<ClosedLoopRecoveryState.RetryLimitReached>(recovery.state)
        recovery.resetStepAttempts(0)
        current = sample
        assertIs<ClosedLoopRecoveryState.VerifiedSuccess>(recovery.verifyActiveStep())
        Unit
    }

    @Test fun delayedReplyCannotCompleteAnotherSession() = runBlocking {
        start()
        controller.toggleScreenAssistance()
        val recovery = controller.recoveryCoordinator
        val gate = CompletableDeferred<Unit>()
        block = gate
        val pending = async(start = CoroutineStart.UNDISPATCHED) { recovery.verifyActiveStep() }
        withTimeout(3000) { started.await() }
        controller.clearUserGoal()
        assertTrue(controller.bindTarget(discover("editor.exe")))
        gate.complete(Unit)
        assertIs<ClosedLoopRecoveryState.Cancelled>(pending.await())
        assertFalse(controller.goalProgressTracker.isGoalCompleted())
        assertNull(controller.activeModule)
        assertIs<ClosedLoopRecoveryState.NeedsMoreEvidence>(controller.recoveryCoordinator.verifyActiveStep())
        assertNull(controller.startUserGoal("create a sphere"))
    }

    @Test fun detachedSceneRecoveryAndGenericManualModeCannotReadExcel() = runBlocking {
        val scene = assertIs<BlenderRecoveryCoordinator>(controller.recoveryCoordinator)
        start()
        assertIs<ModuleRecovery>(controller.recoveryCoordinator)
        assertIs<ClosedLoopRecoveryState.Cancelled>(scene.verifyActiveStep())
        assertFalse(controller.requestScreenshotHelp())
        assertFalse(controller.goalProgressTracker.isGoalCompleted())
    }

    @Test fun eachExerciseProjectsVerifiesAndMovesExistingOverlayLocator() = runBlocking {
        start()
        val module = controller.activeModule!!
        assertEquals(3, module.suggestions.size)
        val locator = module.overlayTarget(controller.discoveredTarget!!.binding)!!
        listOf(Triple("SUM", "B1", 30), Triple("AVERAGE", "B2", 50), Triple("MAX", "B3", 70)).forEach { (function, address, y) ->
            val target = assertNotNull(ExcelCellTarget.parse(address))
            val formula = "=$function(A1:A3)"
            assertTrue(module.goalHelp!!.contains("$formula in $address"))
            val plan = assertNotNull(controller.startUserGoal("Enter $formula in $address"))
            assertTrue(plan.validationResult!!.isValid)
            assertEquals(address, plan.steps.single().targetControlName)
            assertEquals(formula, plan.steps.single().expectedState!!.expectedPropertyValue)
            assertEquals("excel.formulas.${function.lowercase()}", plan.steps.single().skillId)
            assertEquals(1, plan.requiredOutcomes.size)
            assertFalse(controller.goalProgressTracker.isGoalCompleted())
            // Guidance locates the intended cell even before the learner selects or fills it.
            current = sample.copy(target = target, selection = "A1", formula = "", bounds = Rectangle(-80, y, 40, 16))
            val projection = controller.resolveDynamicTarget()
            assertEquals(address, projection.candidateName)
            assertEquals(y.toFloat(), projection.region?.y)
            assertIs<OverlaySnapshot.Window>(locator.locate())
            assertEquals(target, requestedTargets.last())
            current = current!!.copy(selection = address, formula = formula)
            assertIs<ClosedLoopRecoveryState.VerifiedSuccess>(controller.recoveryCoordinator.verifyActiveStep())
            assertTrue(controller.goalProgressTracker.isGoalCompleted())
            assertEquals(target, requestedTargets.last())
        }
        controller.clearUserGoal()
        val before = requestedTargets.size
        assertEquals(OverlaySnapshot.Unavailable, locator.locate())
        assertEquals(before, requestedTargets.size)
        assertTrue(controller.bindTarget(discover("editor.exe")))
        assertEquals(OverlaySnapshot.Unavailable, locator.locate())
    }

    @Test fun averageAndMaxRejectWrongCellProvenanceSelectionDocumentAndFormula() = runBlocking {
        start()
        for ((function, address) in listOf("AVERAGE" to "B2", "MAX" to "B3")) {
            val target = assertNotNull(ExcelCellTarget.parse(address))
            val formula = "=$function(A1:A3)"
            assertNotNull(controller.startUserGoal("Enter $formula in $address"))
            val correct = sample.copy(target = target, selection = address, formula = formula)
            val locator = controller.activeModule!!.overlayTarget(controller.discoveredTarget!!.binding)!!
            for (bad in listOf(correct.copy(target = ExcelCellTarget.B1), correct.copy(selection = "B1"),
                correct.copy(workbook = "C:\\Other\\Budget.xlsx"), correct.copy(sheetIdentity = "OtherSheet"),
                correct.copy(formula = "=SUM(A1:A3)"))) {
                controller.recoveryCoordinator.resetStepAttempts(0)
                current = bad
                assertIs<ClosedLoopRecoveryState.VerifiedFailure>(controller.recoveryCoordinator.verifyActiveStep())
                assertFalse(controller.goalProgressTracker.isGoalCompleted())
                if (bad.target != target || bad.workbook != sample.workbook || bad.sheetIdentity != sample.sheetIdentity) {
                    assertEquals(OverlaySnapshot.Unavailable, locator.locate())
                }
            }
            current = correct
            controller.recoveryCoordinator.resetStepAttempts(0)
            assertIs<ClosedLoopRecoveryState.VerifiedSuccess>(controller.recoveryCoordinator.verifyActiveStep())
        }
    }

    @Test fun delayedVerificationCannotCompleteANewExcelExercise(): Unit = runBlocking {
        start()
        val recovery = controller.recoveryCoordinator
        val gate = CompletableDeferred<Unit>()
        block = gate
        val pending = async(start = CoroutineStart.UNDISPATCHED) { recovery.verifyActiveStep() }
        withTimeout(3000) { started.await() }
        assertNotNull(controller.startUserGoal("Enter =AVERAGE(A1:A3) in B2"))
        block = null
        gate.complete(Unit)
        assertIs<ClosedLoopRecoveryState.Cancelled>(pending.await())
        assertFalse(controller.goalProgressTracker.isGoalCompleted())
        current = sample.copy(target = assertNotNull(ExcelCellTarget.parse("B2")), selection = "B2", formula = "=AVERAGE(A1:A3)")
        assertIs<ClosedLoopRecoveryState.VerifiedSuccess>(recovery.verifyActiveStep())
    }

    @Test fun inFlightOverlayIsDiscardedWhenLessonChangesAndLocatorFollowsNewLesson() = runBlocking {
        start()
        val locator = controller.activeModule!!.overlayTarget(controller.discoveredTarget!!.binding)!!
        val gate = CompletableDeferred<Unit>()
        block = gate
        val pending = async(start = CoroutineStart.UNDISPATCHED) { locator.locate() }
        withTimeout(3000) { started.await() }
        assertNotNull(controller.startUserGoal("Enter =MAX(A1:A3) in B3"))
        current = sample.copy(target = assertNotNull(ExcelCellTarget.parse("B3")), selection = "B3", formula = "=MAX(A1:A3)",
            bounds = Rectangle(-80, 80, 40, 16))
        block = null
        gate.complete(Unit)
        assertEquals(OverlaySnapshot.Unavailable, pending.await())
        assertIs<OverlaySnapshot.Window>(locator.locate())
        assertEquals("B3", requestedTargets.last().address)
        controller.clearUserGoal()
        assertEquals(OverlaySnapshot.Unavailable, locator.locate())
    }
}
