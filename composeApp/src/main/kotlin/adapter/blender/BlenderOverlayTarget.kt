package adapter.blender

import bridge.BlenderWindowInfo
import bridge.BlenderWindowLocator
import bridge.BlenderWindowResult
import bridge.WindowsBlenderWindowLocator
import overlay.OverlaySnapshot
import overlay.OverlayTarget
import overlay.WindowVisibility

class BlenderOverlayTarget(
    private val boundWindowId: String?,
    private val locator: BlenderWindowLocator = WindowsBlenderWindowLocator()
) : OverlayTarget {
    override suspend fun locate(): OverlaySnapshot = when (val result = locator.locateBlenderWindow()) {
        BlenderWindowResult.NotRunning -> OverlaySnapshot.Missing
        is BlenderWindowResult.Error -> OverlaySnapshot.Unavailable
        is BlenderWindowResult.Minimized -> snapshot(result.window, minimized = true)
        is BlenderWindowResult.Found -> snapshot(result.window, result.window.isMinimized)
    }

    private fun snapshot(info: BlenderWindowInfo, minimized: Boolean): OverlaySnapshot {
        val id = "${info.processId}:${info.hwnd}"
        if (info.processId <= 0 || info.hwnd == 0L || (boundWindowId != null && boundWindowId != id)) {
            return OverlaySnapshot.Unavailable
        }
        val visibility = when {
            minimized -> WindowVisibility.MINIMIZED
            !info.isVisible || info.clientSize.width <= 0 || info.clientSize.height <= 0 -> return OverlaySnapshot.Unavailable
            info.isForeground -> WindowVisibility.FOREGROUND
            else -> WindowVisibility.BACKGROUND
        }
        return OverlaySnapshot.Window(id, visibility, info.clientOrigin.x, info.clientOrigin.y)
    }

    override suspend fun activate(windowId: String): Boolean {
        val current = locate() as? OverlaySnapshot.Window ?: return false
        if (current.id != windowId) return false
        val handle = current.id.substringAfter(':').toLong()
        return locator.isWindowValid(handle) && locator.bringBlenderToForeground(handle)
    }
}
