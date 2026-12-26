package overlay

import models.HighlightRegion

/** Window identity uses the same process:handle key as desktop discovery. */
interface OverlayTarget {
    suspend fun locate(): OverlaySnapshot
    suspend fun activate(windowId: String): Boolean
}

enum class WindowVisibility { FOREGROUND, BACKGROUND, MINIMIZED }

sealed interface OverlaySnapshot {
    data object Checking : OverlaySnapshot
    data object Missing : OverlaySnapshot
    data object Unavailable : OverlaySnapshot
    data class Window(
        val id: String,
        val visibility: WindowVisibility,
        val clientX: Int,
        val clientY: Int,
        val freshScreenRegion: HighlightRegion? = null
    ) : OverlaySnapshot
}

/** A null snapshot means no window capability: only explicit screen coordinates are usable. */
fun overlayRegion(region: HighlightRegion?, snapshot: OverlaySnapshot?,
                  screenX: Float = 0f, screenY: Float = 0f): HighlightRegion? {
    val window = snapshot as? OverlaySnapshot.Window
    if (snapshot != null && window?.visibility != WindowVisibility.FOREGROUND) return null
    val target = window?.freshScreenRegion ?: region ?: return null
    if (!target.isScreenCoordinates && window == null) return null
    val x = if (target.isScreenCoordinates) target.x else target.x + checkNotNull(window).clientX
    val y = if (target.isScreenCoordinates) target.y else target.y + checkNotNull(window).clientY
    return target.copy(x = x - screenX, y = y - screenY, isScreenCoordinates = true)
}
