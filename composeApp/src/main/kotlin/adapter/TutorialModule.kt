package adapter

import context.DynamicTargetPositioningService
import models.ApplicationType
import models.SessionContext
import tutor.LessonRecovery
import tutor.UserGoalPlan
import tutor.UserGoalPlanner

/** Only a registered module can enable app-specific operations. A detected window alone cannot. */
interface TutorialModule {
    val application: ApplicationType
    val adapter: ApplicationAdapter
    fun forSession(binding: BoundSession): TutorialModule = this
    fun recovery(controller: tutor.TutorController): LessonRecovery = tutor.ModuleRecovery(controller, this)
    val positioning: DynamicTargetPositioningService
    fun overlayTarget(binding: BoundSession?): overlay.OverlayTarget? = null
    val supportsDemo: Boolean get() = false
    val requiresFreshEvidence: Boolean get() = false
    val goalHelp: String? get() = null
    val supportsCapture: Boolean get() = false
    val suggestions: List<String> get() = emptyList()
    fun isGoalRequest(lower: String): Boolean = false
    fun plan(goal: String, planner: UserGoalPlanner, recovery: LessonRecovery,
             session: SessionContext): UserGoalPlan?
    val processes: Set<String> get() = emptySet()
    suspend fun verify(expected: context.ExpectedState): context.VerificationResult? = null
    suspend fun revision(): TargetRevision?
    suspend fun isAvailable(): Boolean = adapter.checkHealth().status == AdapterHealthStatus.HEALTHY
}

data class TargetRevision(val sessionId: String, val version: Long, val event: Long)

class TutorialModules(val primary: TutorialModule, vararg additional: TutorialModule) {
    private val entries = listOf(primary, *additional).associateBy { it.application }
    init { require(entries.size == additional.size + 1) { "Duplicate tutorial module" } }

    fun registry(): AdapterRegistry {
        val registrations = entries.values.filter { it.processes.isNotEmpty() }.map {
            AdapterRegistration(it.adapter, it.application, it.processes)
        }.toMutableList()
        if (ApplicationType.EXCEL !in entries) {
            registrations += AdapterRegistration(ExcelApplicationAdapter(), ApplicationType.EXCEL, setOf("excel"))
        }
        return AdapterRegistry(registrations)
    }

    fun resolve(application: ApplicationType, target: DiscoveredTarget?): TutorialModule? =
        entries[application]?.takeIf { target == null || (target.application == application && target.adapter === it.adapter) }
}

fun desktopTutorialModules() = TutorialModules(adapter.blender.BlenderModule(), adapter.excel.ExcelModule())
