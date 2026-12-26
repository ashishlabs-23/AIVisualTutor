package tutor

import bridge.BlenderCaptureResult
import bridge.BlenderScreenCaptureService
import bridge.BlenderWindowInfo
import bridge.WindowCaptureInfo
import bridge.WindowCapturePort
import bridge.WindowCaptureResult
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class WindowCapturePortTest {
    @Test
    fun `legacy service maps every result and forwards overlay callbacks`() = runBlocking {
        val image = BufferedImage(32, 24, BufferedImage.TYPE_INT_ARGB)
        val window = BlenderWindowInfo(123L, 456L, "Workspace", Rectangle(1, 2, 32, 24), true, false, true, true)
        val capturedAt = Instant.parse("2026-01-01T00:00:00Z")
        val cause = IllegalStateException("display unavailable")
        var result: BlenderCaptureResult = BlenderCaptureResult.Success(image, "/tmp/capture.png", window, capturedAt)
        var hidden = false
        var restored = false
        val service = object : BlenderScreenCaptureService {
            override suspend fun captureBlenderWorkspace(
                excludeOverlayAction: (suspend () -> Unit)?,
                restoreOverlayAction: (suspend () -> Unit)?
            ): BlenderCaptureResult {
                excludeOverlayAction?.invoke()
                restoreOverlayAction?.invoke()
                return result
            }
        }
        val port: WindowCapturePort = service
        val success = assertIs<WindowCaptureResult.Success>(port.captureWindow(
            excludeOverlayAction = { hidden = true },
            restoreOverlayAction = { restored = true }
        ))
        assertTrue(hidden && restored)
        assertSame(image, success.image)
        assertEquals("/tmp/capture.png", success.pngPath)
        assertEquals(capturedAt, success.capturedAt)
        assertEquals(window.processId, success.windowInfo.processId)
        assertEquals(window.bounds, success.windowInfo.bounds)
        assertEquals(window.hwnd, success.windowInfo.hwnd)
        assertEquals(window.title, success.windowInfo.title)
        assertEquals(window.isForeground, success.windowInfo.isForeground)

        result = BlenderCaptureResult.BlenderNotRunning("launch the app")
        assertEquals(WindowCaptureResult.NotRunning("launch the app"), port.captureWindow())
        result = BlenderCaptureResult.BlenderMinimized(window, "restore the window")
        val minimized = assertIs<WindowCaptureResult.Minimized>(port.captureWindow())
        assertEquals("restore the window", minimized.message)
        assertEquals(success.windowInfo, minimized.windowInfo)
        result = BlenderCaptureResult.WindowNotFound("window missing")
        assertEquals(WindowCaptureResult.WindowNotFound("window missing"), port.captureWindow())
        result = BlenderCaptureResult.InvalidImage("invalid PNG")
        assertEquals(WindowCaptureResult.InvalidImage("invalid PNG"), port.captureWindow())
        result = BlenderCaptureResult.CaptureFailed("capture failed", cause)
        val failed = assertIs<WindowCaptureResult.CaptureFailed>(port.captureWindow())
        assertEquals("capture failed", failed.diagnostic)
        assertSame(cause, failed.cause)
    }

    @Test
    fun `coordinator accepts an app-neutral port using captureService named argument`() = runBlocking {
        val controller = TutorController()
        controller.startUserGoal("Create a UV sphere")
        val image = BufferedImage(32, 24, BufferedImage.TYPE_INT_ARGB)
        val capturedAt = Instant.parse("2026-01-01T00:00:00Z")
        val window = WindowCaptureInfo(7L, 8L, "Other application", Rectangle(1, 2, 32, 24), true, false, false, true)
        val coordinator = ScreenshotHelpCoordinator(
            controller = controller,
            captureService = object : WindowCapturePort {
                override suspend fun captureWindow(
                    excludeOverlayAction: (suspend () -> Unit)?,
                    restoreOverlayAction: (suspend () -> Unit)?
                ) = WindowCaptureResult.Success(image, "", window, capturedAt)
            }
        )
        assertTrue(coordinator.startCapture())
        val preview = assertIs<ScreenshotHelpWorkflowState.PreviewReady>(coordinator.state)
        assertSame(image, preview.image)
        assertEquals(capturedAt, preview.context.capturedAt)
        assertEquals(window.processId, preview.context.blenderProcessId)
        assertEquals(window.bounds, preview.context.blenderWindowBounds)
        coordinator.resetSync()
    }
}
