package tutor

import context.DynamicTargetPositioningService
import context.TargetLocalizationSource
import context.TargetPositionResult
import context.TargetProjectionStrategy
import kotlinx.coroutines.runBlocking
import models.HighlightRegion
import models.TutorStep
import kotlin.test.*

class ProjectionDisplayTest {
    @Test fun authoritativeMissBeatsCachedAndRecipeRegionsUntilRecovery() = runBlocking {
        val stale = HighlightRegion(10f, 10f, 30f, 40f)
        var projected: HighlightRegion? = null
        val strategy = object : TargetProjectionStrategy {
            override suspend fun project(step: TutorStep) = TargetPositionResult(
                projected, TargetLocalizationSource.TARGET_PROJECTION, 0.0, false)
        }
        val controller = TutorController(loadMockTutorialByDefault = true,
            targetPositioningService = DynamicTargetPositioningService(projectionStrategy = strategy))
        assertNotNull(controller.currentStep)
        controller.setHighlight(stale)
        controller.resolveDynamicTarget()
        assertNull(controller.displayRegion(stale))
        projected = stale.copy(x = 72f)
        controller.resolveDynamicTarget()
        assertEquals(projected, controller.displayRegion(stale))
        projected = null
        controller.resolveTargetForName("Example")
        assertNull(controller.displayRegion(stale))
    }
}
