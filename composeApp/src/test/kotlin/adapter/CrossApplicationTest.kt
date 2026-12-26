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
    private val reader = object : ExcelReader {
        override suspend fun read(windowId: String): ExcelSnapshot? {
            assertEquals("92:23", windowId)
            block?.let { started.complete(Unit); it.await() }
            return current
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
}
