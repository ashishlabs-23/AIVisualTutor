package context

import adapter.BlenderApplicationAdapter
import adapter.ProjectedObjectResult
import adapter.blender.BlenderTargetProjectionStrategy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import models.DirectionalAxis
import models.HighlightRegion
import models.TutorStep

class BlenderTargetProjectionStrategyTest {
    private fun step(explicit: Boolean = true) = TutorStep(
        id = 1, title = "Move Cube Up", instruction = "Move the cube up",
        description = "Move cube", stepNumber = 1, totalSteps = 1,
        expectedState = if (explicit) ExpectedState(
            operation = VerificationOperation.MODIFY, targetName = "Cube"
        ) else null
    )

    private fun strategy(result: ProjectedObjectResult) = BlenderTargetProjectionStrategy(
        object : BlenderApplicationAdapter() {
            override suspend fun projectObject(targetName: String): ProjectedObjectResult {
                assertEquals("Cube", targetName)
                return result
            }
        }
    )

    @Test
    fun `preserves all Blender visibility confidence defaults and upward indicator`() = runBlocking {
        for ((visibility, confidence) in listOf(
            "VISIBLE" to 0.99, "PARTIALLY_CLIPPED" to 0.85,
            "POTENTIALLY_OCCLUDED" to 0.50, "UNKNOWN" to 0.90
        )) {
            val result = strategy(ProjectedObjectResult.Success(
                targetName = "Cube", identity = "session:test:cube",
                bounds = HighlightRegion(100f, 150f, 80f, 90f, isScreenCoordinates = false),
                isVisible = true, isSelected = false, visibility = visibility,
                occludedBy = "Sphere"
            )).project(step())!!
            assertEquals(TargetLocalizationSource.TARGET_PROJECTION, result.source)
            assertEquals(confidence, result.confidence)
            assertEquals(DirectionalAxis.UP_POSITIVE_Z, result.region?.directionalIndicator?.axis)
            assertEquals(false, result.region?.isScreenCoordinates)
            assertTrue(result.diagnostic!!.contains("occluded by Sphere"))
        }
    }

    @Test
    fun `ambiguous and unprojectable targets authoritatively suppress highlights`() = runBlocking {
        for (projection in listOf(
            ProjectedObjectResult.AmbiguousViewport("Cube", 2, "ambiguous"),
            ProjectedObjectResult.NotProjected("Cube", "outside viewport")
        )) {
            val result = strategy(projection).project(step())!!
            assertEquals(TargetLocalizationSource.TARGET_PROJECTION, result.source)
            assertNull(result.region)
            assertEquals(0.0, result.confidence)
            assertEquals(false, result.isSemanticallyVerified)
        }
    }

    @Test
    fun `missing explicit target suppresses but missing inferred target falls through`() = runBlocking {
        val strategy = strategy(ProjectedObjectResult.NotFound("Cube", "missing"))
        assertNull(strategy.project(step(false)))
        val result = strategy.project(step())!!
        assertNull(result.region)
        assertTrue(result.diagnostic!!.contains("not found"))
    }

    @Test
    fun `adapter error falls through without manufacturing a highlight`() = runBlocking {
        assertNull(strategy(ProjectedObjectResult.Error("disconnected")).project(step()))
    }
}
