package overlay

import adapter.blender.BlenderOverlayTarget
import bridge.BlenderWindowInfo
import bridge.BlenderWindowLocator
import bridge.BlenderWindowResult
import java.awt.Point
import java.awt.Rectangle
import kotlinx.coroutines.runBlocking
import models.DirectionalIndicator
import models.HighlightRegion
import kotlin.test.*

class OverlayTargetTest {
    private val region = HighlightRegion(40f, 30f, 100f, 20f, directionalIndicator = DirectionalIndicator())
    private val foreground = OverlaySnapshot.Window("42:17", WindowVisibility.FOREGROUND, -900, 55)
    private val info = BlenderWindowInfo(17, 42, "Workspace", Rectangle(-910, 25, 800, 600),
        true, false, false, true, Point(-900, 55))
    private class Fake(var result: BlenderWindowResult) : BlenderWindowLocator {
        var activated: Long? = null
        override suspend fun locateBlenderWindow() = result
        override suspend fun bringBlenderToForeground(hwnd: Long): Boolean {
            activated = hwnd
            return true
        }
    }

    @Test fun clientAndVirtualOriginsApplyOnceAndPreserveDirection() {
        assertEquals(region.copy(x = 164f, y = 85f, isScreenCoordinates = true),
            overlayRegion(region, foreground, -1024f, 0f))
        val screen = region.copy(isScreenCoordinates = true)
        assertEquals(screen.copy(x = 1064f), overlayRegion(screen, foreground, -1024f, 0f))
    }

    @Test fun noLocatorAllowsOnlyExplicitScreenLocations() {
        assertNull(overlayRegion(region, null))
        val screen = region.copy(isScreenCoordinates = true)
        assertEquals(screen, overlayRegion(screen, null))
    }

    @Test fun neverDrawOnUnverifiedOrBackgroundWindow() {
        for (snapshot in listOf(OverlaySnapshot.Checking, OverlaySnapshot.Missing, OverlaySnapshot.Unavailable,
            foreground.copy(visibility = WindowVisibility.MINIMIZED), foreground.copy(visibility = WindowVisibility.BACKGROUND))) {
            assertNull(overlayRegion(region, snapshot))
            assertNull(overlayRegion(region.copy(isScreenCoordinates = true), snapshot))
        }
    }

    @Test fun adapterMapsNativeStateAndRejectsOtherWindows() = runBlocking {
        val fake = Fake(BlenderWindowResult.Found(info))
        val target = BlenderOverlayTarget("42:17", fake)
        assertEquals(foreground, target.locate())
        fake.result = BlenderWindowResult.Minimized(info)
        assertEquals(foreground.copy(visibility = WindowVisibility.MINIMIZED), target.locate())
        fake.result = BlenderWindowResult.Found(info.copy(isForeground = false))
        assertEquals(foreground.copy(visibility = WindowVisibility.BACKGROUND), target.locate())
        fake.result = BlenderWindowResult.Found(info.copy(processId = 43))
        assertEquals(OverlaySnapshot.Unavailable, target.locate())
        fake.result = BlenderWindowResult.Found(info.copy(hwnd = 88))
        assertEquals(OverlaySnapshot.Unavailable, target.locate())
        fake.result = BlenderWindowResult.NotRunning
        assertEquals(OverlaySnapshot.Missing, target.locate())
        fake.result = BlenderWindowResult.Error("private diagnostic")
        assertEquals(OverlaySnapshot.Unavailable, target.locate())
    }

    @Test fun activationRechecksTheOriginalWindow() = runBlocking {
        val fake = Fake(BlenderWindowResult.Minimized(info))
        val target = BlenderOverlayTarget(null, fake)
        val window = assertIs<OverlaySnapshot.Window>(target.locate())
        fake.result = BlenderWindowResult.Found(info.copy(hwnd = 18))
        assertFalse(target.activate(window.id))
        assertNull(fake.activated)
        fake.result = BlenderWindowResult.Minimized(info)
        assertTrue(target.activate(window.id))
        assertEquals(17L, fake.activated)
    }
}
