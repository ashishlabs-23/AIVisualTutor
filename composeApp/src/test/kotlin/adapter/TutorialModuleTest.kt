package adapter

import context.ApplicationContext
import context.DynamicTargetPositioningService
import kotlinx.coroutines.*
import models.ApplicationType
import models.SessionContext
import tutor.*
import ui.avatar.*
import kotlin.test.*

class TutorialModuleTest {
    private class SheetModule : TutorialModule {
        override val application = ApplicationType.EXCEL
        override val processes = setOf("sheet")
        override val adapter = ExcelApplicationAdapter(scriptRunner = { error("No COM expected") })
        override val positioning = DynamicTargetPositioningService()
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        override fun plan(goal: String, planner: UserGoalPlanner, recovery: ClosedLoopRecoveryCoordinator,
                          session: SessionContext): UserGoalPlan? = null
        override suspend fun revision(): TargetRevision? {
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        }
    }

    @Test fun switchingWindowsCancelsModuleTracking() = runBlocking {
        val module = SheetModule()
        val controller = TutorController(modules = TutorialModules(module))
        val registry = controller.modules.registry()
        fun target(handle: Long) = assertIs<DiscoveryResult.Found>(registry.discover(ApplicationContext(
            applicationName = "Sheets", processName = "sheet.exe", windowTitle = "Sheet",
            pid = ProcessHandle.current().pid() + 1, windowHandle = handle))).target
        assertTrue(controller.bindTarget(target(11)))
        assertSame(module, controller.activeModule)
        val oldSession = controller.sessionContext.sessionId
        controller.startLiveTargetTracking()
        try {
            withTimeout(3000) { module.started.await() }
            assertTrue(controller.bindTarget(target(12)))
            withTimeout(3000) { module.stopped.await() }
            assertNotEquals(oldSession, controller.sessionContext.sessionId)
            assertNull(controller.state.currentHighlight)
        } finally { controller.stopLiveTargetTracking() }
    }

    @Test fun visualOnlyIsNotLiveOrOffline() {
        val visual = CompanionContext.resolve("Editor", true, false, true)
        assertEquals(AssistanceMode.VISUAL_ONLY, visual.mode)
        assertFalse(visual.canPoint)
        assertEquals(AvatarPresentationState.IDLE, AvatarStateMachine.resolvePresentationState(isTargetAvailable = visual.available))
        assertEquals("Select a region", visual.actionLabel)
        assertTrue(visual.greeting.contains("Editor"))
    }

    @Test fun liveAndDisconnectedAreDistinctFromUnbound() {
        assertEquals(AssistanceMode.UNBOUND, CompanionContext.resolve("Sheets", false, false, false).mode)
        val offline = CompanionContext.resolve("Sheets", true, true, false)
        assertEquals(AssistanceMode.DISCONNECTED, offline.mode)
        assertFalse(offline.available)
        assertTrue(CompanionContext.resolve("Sheets", true, true, true).canPoint)
        assertEquals(AvatarPresentationState.IDLE, AvatarStateMachine.transition(
            AvatarPresentationState.OFFLINE, AvatarDomainEvent.TargetConnectionChanged(true)))
    }
}
