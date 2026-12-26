package adapter.blender

import adapter.BoundSession
import adapter.AdapterVersionResult
import adapter.BlenderApplicationAdapter
import adapter.TargetRevision
import adapter.TutorialModule
import context.DynamicTargetPositioningService
import kotlinx.coroutines.runBlocking
import models.ApplicationType
import models.SessionContext
import tutor.LessonRecovery
import tutor.UserGoalPlan
import tutor.UserGoalPlanner

class BlenderModule(override val adapter: BlenderApplicationAdapter = BlenderApplicationAdapter()) : TutorialModule {
    override fun recovery(controller: tutor.TutorController) = BlenderRecoveryCoordinator(controller)
    override val application = ApplicationType.BLENDER
    override val processes = setOf("blender")
    private val verification by lazy { context.BlenderVerificationWorkflow() }
    override suspend fun verify(expected: context.ExpectedState): context.VerificationResult =
        verification.autoVerifyAction(verification.captureBaseline(expected))

    override fun overlayTarget(binding: BoundSession?) = BlenderOverlayTarget(binding?.windowId)
    override val supportsDemo = true
    override val supportsCapture = true
    override val positioning = DynamicTargetPositioningService(projectionStrategy = BlenderTargetProjectionStrategy(adapter))
    override val suggestions = listOf("Create a UV sphere", "Make a cube and move it up", "Delete the active object", "Switch to Edit Mode")

    override fun isGoalRequest(lower: String) =
        ((lower.startsWith("create ") || lower.startsWith("make ")) && ("sphere" in lower || "cube" in lower)) ||
            "move" in lower || "delete" in lower || "rename" in lower

    override fun plan(goal: String, planner: UserGoalPlanner, recovery: LessonRecovery,
                      session: SessionContext): UserGoalPlan {
        // Preserve the existing planner's selection fallback until asynchronous planning (C1).
        val workflow = (recovery as? BlenderRecoveryCoordinator)?.workflow
        val current = workflow?.lastObservation
            ?: runBlocking { runCatching { workflow?.provider?.observe() }.getOrNull() }
        val selected = current?.selectedObjects?.firstOrNull()
            ?: current?.objects?.find { it.selected == true }?.name
            ?: current?.objects?.find { it.type == "MESH" }?.name
            ?: session.lastObservedState?.selectedObjects?.firstOrNull()
            ?: session.lastObservedState?.objects?.find { it.type == "MESH" }?.name
        return planner.planGoal(goal, application, activeObjectName = selected)
    }

    override suspend fun revision(): TargetRevision? {
        val info = (adapter.fetchVersion() as? AdapterVersionResult.Success)?.info ?: return null
        return TargetRevision(info.sessionId, info.snapshotVersion, info.eventCounter)
    }
}
