package context

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.runBlocking
import models.DirectionalAxis
import models.DirectionalIndicator
import models.HighlightRegion
import models.TutorStep

class TargetProjectionStrategyTest {
    private fun step() = TutorStep(
        id = 1,
        title = "Move Cube Up",
        instruction = "Move along the z-axis up",
        description = "A neutral application target",
        stepNumber = 1,
        totalSteps = 1,
        targetControlName = "Add",
        targetRegion = HighlightRegion(10f, 20f, 40f, 50f)
    )

    private fun appContext() = ApplicationContext(
        applicationName = "Neutral Editor",
        processName = "neutral.exe",
        pid = 1L,
        windowHandle = 2L,
        windowBounds = Rectangle(0, 0, 800, 600)
    )

    @Test
    fun `fake projection runs first and preserves application result without reinterpretation`() = runBlocking {
        val targetStep = step()
        val expected = TargetPositionResult(
            region = HighlightRegion(-20f, 30f, 12f, 15f, isScreenCoordinates = true,
                directionalIndicator = DirectionalIndicator(DirectionalAxis.UP_POSITIVE_Z, "Custom direction")),
            source = TargetLocalizationSource.TARGET_PROJECTION,
            confidence = 0.42,
            isSemanticallyVerified = false,
            candidateName = "Part-7",
            diagnostic = "Neutral projection",
            boundsInScreenCoordinates = Rectangle(-20, 30, 12, 15)
        )
        var calls = 0
        val strategy = object : TargetProjectionStrategy {
            override suspend fun project(step: TutorStep): TargetPositionResult? {
                assertSame(targetStep, step)
                calls++
                return expected
            }
        }
        val service = DynamicTargetPositioningService(
            projectionStrategy = strategy,
            uiaClient = UiAutomationClient { error("UIA must not run after projection") }
        )

        assertSame(expected, service.resolveTarget(targetStep, appContext()))
        assertEquals(1, calls)
    }

    @Test
    fun `authoritative projection suppression blocks UIA and step default`() = runBlocking {
        val expected = TargetPositionResult(
            region = null,
            source = TargetLocalizationSource.TARGET_PROJECTION,
            confidence = 0.0,
            isSemanticallyVerified = false,
            diagnostic = "Target unavailable"
        )
        val service = DynamicTargetPositioningService(
            projectionStrategy = object : TargetProjectionStrategy {
                override suspend fun project(step: TutorStep) = expected
            },
            uiaClient = UiAutomationClient { error("Suppression must not fall through") }
        )

        assertSame(expected, service.resolveTarget(step(), appContext(), allowStepDefaultFallback = true))
        assertNull(service.resolveTarget(step()).region)
    }

    @Test
    fun `null projection continues to ordinary UIA localization`() = runBlocking {
        var projected = false
        val service = DynamicTargetPositioningService(
            projectionStrategy = object : TargetProjectionStrategy {
                override suspend fun project(step: TutorStep): TargetPositionResult? {
                    projected = true
                    return null
                }
            },
            uiaClient = UiAutomationClient {
                assertEquals(true, projected)
                listOf(UiAutomationCandidate(
                    name = "Add", automationId = "add", controlTypeId = 50000,
                    bounds = Rectangle(50, 60, 70, 30), isEnabled = true, isOffscreen = false
                ))
            }
        )

        val result = service.resolveTarget(step(), appContext())
        assertEquals(TargetLocalizationSource.UI_AUTOMATION, result.source)
        assertEquals(50f, result.region?.x)
    }

    @Test
    fun `no-op projection uses step fallback or abstains without application heuristics`() = runBlocking {
        val service = DynamicTargetPositioningService()
        assertNull(service.identifyTargetObject(step()))
        assertEquals(TargetLocalizationSource.STEP_DEFAULT, service.resolveTarget(step()).source)
        assertEquals(TargetLocalizationSource.ABSTAIN,
            service.resolveTarget(step(), allowStepDefaultFallback = false).source)
    }

    @Test
    fun `neutral strategy owns target selection and shared service does not add movement hints`() = runBlocking {
        val region = HighlightRegion(20f, 30f, 40f, 50f, isScreenCoordinates = false)
        val strategy = object : TargetProjectionStrategy {
            override fun identifyTargetObject(step: TutorStep) = "Part-7"
            override suspend fun project(step: TutorStep) = TargetPositionResult(
                region, TargetLocalizationSource.TARGET_PROJECTION, 0.73, true, "Part-7"
            )
        }
        val service = DynamicTargetPositioningService(projectionStrategy = strategy)

        assertEquals("Part-7", service.identifyTargetObject(step()))
        val result = service.resolveTarget(step(), appContext())
        assertSame(region, result.region)
        assertNull(result.region?.directionalIndicator)
        assertEquals(false, result.region?.isScreenCoordinates)
    }
}
