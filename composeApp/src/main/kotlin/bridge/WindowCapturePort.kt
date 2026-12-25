package bridge

import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.time.Instant

/** App-neutral boundary for capturing an application's workspace window. */
interface WindowCapturePort {
    suspend fun captureWindow(
        excludeOverlayAction: (suspend () -> Unit)? = null,
        restoreOverlayAction: (suspend () -> Unit)? = null
    ): WindowCaptureResult
}

/** Window metadata independent of any application-specific locator. */
data class WindowCaptureInfo(
    val hwnd: Long,
    val processId: Long,
    val title: String,
    val bounds: Rectangle,
    val isVisible: Boolean,
    val isMinimized: Boolean,
    val isMaximized: Boolean,
    val isForeground: Boolean
)

sealed interface WindowCaptureResult {
    data class Success(
        val image: BufferedImage,
        val pngPath: String,
        val windowInfo: WindowCaptureInfo,
        val capturedAt: Instant = Instant.now()
    ) : WindowCaptureResult

    data class NotRunning(val message: String) : WindowCaptureResult
    data class Minimized(
        val windowInfo: WindowCaptureInfo,
        val message: String
    ) : WindowCaptureResult
    data class WindowNotFound(val message: String) : WindowCaptureResult
    data class CaptureFailed(
        val diagnostic: String,
        val cause: Throwable? = null
    ) : WindowCaptureResult
    data class InvalidImage(val diagnostic: String) : WindowCaptureResult
}
