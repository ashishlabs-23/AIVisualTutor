package overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import models.HighlightRegion
import models.TutorState
import ui.Arrow
import ui.Highlight
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Calculates the bounding rectangle spanning all connected monitors (virtual screen).
 */
internal fun getVirtualScreenBounds(): Rectangle {
    val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val screens = environment.screenDevices
    if (screens.isNullOrEmpty()) {
        val size = Toolkit.getDefaultToolkit().screenSize
        return Rectangle(0, 0, size.width, size.height)
    }
    val first = Rectangle(screens[0].defaultConfiguration.bounds)
    return screens.drop(1).fold(first) { acc, screen ->
        acc.union(screen.defaultConfiguration.bounds)
    }
}

/**
 * A full-screen, transparent, undecorated, always-on-top window used to
 * draw guidance over the current target.
 *
 * 1. Skiko on Windows uses DirectComposition DirectX swapchains when transparent=true.
 *    Forcing legacy WS_EX_LAYERED (0x80000) causes Windows DWM to invalidate DirectComposition
 *    and fallback to an uninitialized CPU bitmap, painting the entire screen solid black!
 *    We therefore ONLY apply WS_EX_TRANSPARENT (0x20) so clicks fall through while keeping
 *    the DirectX swapchain 100% transparent.
 * Window-specific tracking is supplied by the active module.
 */
@Composable
fun OverlayWindow(
    tutorState: TutorState,
    activeHighlightRegion: HighlightRegion? = null,
    stepTitle: String? = null,
    stepInstruction: String? = null,
    target: OverlayTarget? = null,
    visible: Boolean = true,
    overlayManager: OverlayManager? = null,
    onCloseRequest: () -> Unit
) {
    val screenBounds = remember { getVirtualScreenBounds() }
    val windowPosition = WindowPosition(x = screenBounds.x.dp, y = screenBounds.y.dp)
    val windowSize = DpSize(screenBounds.width.dp, screenBounds.height.dp)

    val windowState = rememberWindowState(
        position = windowPosition,
        size = windowSize
    )

    var snapshot by remember(target, visible) {
        mutableStateOf<OverlaySnapshot?>(if (target == null) null else OverlaySnapshot.Checking)
    }
    val coroutineScope = androidx.compose.runtime.key(target, visible) { rememberCoroutineScope() }

    val fullscreenPosition = WindowPosition(x = screenBounds.x.dp, y = screenBounds.y.dp)
    // Reduce height by 1px so Windows DWM never treats this borderless window as an exclusive fullscreen target (Direct Flip), guaranteeing desktop alpha composition.
    val fullscreenSize = DpSize(screenBounds.width.dp, (screenBounds.height - 1).coerceAtLeast(100).dp)

    LaunchedEffect(fullscreenPosition, fullscreenSize) {
        windowState.position = fullscreenPosition
        windowState.size = fullscreenSize
    }

    LaunchedEffect(target, visible) {
        if (!visible || target == null) return@LaunchedEffect
        while (true) {
            snapshot = try {
                withContext(Dispatchers.IO) { target.locate() }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                OverlaySnapshot.Unavailable
            }
            delay(500)
        }
    }

    Window(
        onCloseRequest = onCloseRequest,
        state = windowState,
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        visible = visible,
        focusable = false,
        title = "AI Tutor Overlay"
    ) {
        LaunchedEffect(visible, window) {
            if (visible) {
                for (attempt in 0..5) {
                    val applied = WindowsOverlayNativeHelper.setClickThrough(window)
                    if (applied) {
                        overlayManager?.updateClickThrough(true)
                        break
                    }
                    delay(50)
                }
            } else {
                overlayManager?.updateClickThrough(false)
            }
        }

        OverlayWindowContent(
            tutorState = tutorState,
            activeHighlightRegion = activeHighlightRegion,
            stepTitle = stepTitle,
            stepInstruction = stepInstruction,
            snapshot = snapshot,
            onActivate = { id ->
                coroutineScope.launch(Dispatchers.IO) {
                    try { target?.activate(id) }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { /* Next poll updates the banner. */ }
                }
            },
            onCloseRequest = onCloseRequest,
            screenOffsetX = screenBounds.x.toFloat(),
            screenOffsetY = screenBounds.y.toFloat(),
            overlayManager = overlayManager
        )
    }
}

/**
 * The actual overlay drawing surface, aware of application window presence and position.
 */
@Composable
fun OverlayWindowContent(
    tutorState: TutorState,
    activeHighlightRegion: HighlightRegion? = null,
    stepTitle: String? = null,
    stepInstruction: String? = null,
    snapshot: OverlaySnapshot? = null,
    onActivate: ((String) -> Unit)? = null,
    onCloseRequest: () -> Unit = {},
    screenOffsetX: Float = 0f,
    screenOffsetY: Float = 0f,
    overlayManager: OverlayManager? = null
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        val rawRegion = activeHighlightRegion

        val name = tutorState.selectedApplication.displayName
        val status = when (snapshot) {
            OverlaySnapshot.Checking -> "Checking the $name window…"
            OverlaySnapshot.Missing -> "Open $name to resume guidance."
            OverlaySnapshot.Unavailable -> "Cannot verify the selected $name window."
            is OverlaySnapshot.Window -> when (snapshot.visibility) {
                WindowVisibility.MINIMIZED -> "Restore $name to resume guidance."
                WindowVisibility.BACKGROUND -> "Switch to $name to resume guidance."
                WindowVisibility.FOREGROUND -> null
            }
            null -> null
        }
        val adjustedRegion = overlayRegion(rawRegion, snapshot, screenOffsetX, screenOffsetY)
        if (status != null) {
            Row(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp)
                    .background(Color(0xE60F172A), RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0xFFFBBF24), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(status, color = Color(0xFFFDE68A), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                if (snapshot is OverlaySnapshot.Window && onActivate != null) {
                    Text("Bring to front", color = Color(0xFF38BDF8), fontSize = 11.sp,
                        modifier = Modifier.padding(start = 10.dp).clickable { onActivate(snapshot.id) })
                }
            }
        } else if (tutorState.screenAssistanceEnabled && !tutorState.isPaused && adjustedRegion != null) {
            val calloutTitle = stepTitle
                ?: tutorState.adaptiveInstruction?.targetControlName
                ?: "Step ${tutorState.currentStepIndex + 1}"
            val calloutInstruction = stepInstruction
                ?: tutorState.adaptiveInstruction?.instructionText

            val calloutColor = Color(0xFFFBBF24) // Luminous Amber-Gold for maximum contrast on dark backgrounds
            val isTetherActive = overlayManager?.avatarEmitterScreenPoint != null && overlayManager?.isAvatarPointingActive == true

            Highlight(
                region = adjustedRegion,
                color = calloutColor,
                avatarEmitterPoint = overlayManager?.avatarEmitterScreenPoint?.let {
                    if (screenOffsetX != 0f || screenOffsetY != 0f) {
                        it.copy(x = it.x - screenOffsetX, y = it.y - screenOffsetY)
                    } else it
                },
                isAvatarPointing = isTetherActive,
                presentationState = overlayManager?.avatarPresentationState ?: ui.avatar.AvatarPresentationState.IDLE,
                targetLabel = calloutTitle,
                glowEnabled = overlayManager?.isGlowEnabled ?: true
            )

            val isAvatarCompanionPresent = overlayManager?.avatarEmitterScreenPoint != null
            // When tethered guidance is active or the avatar companion window is present with its
            // instruction bubble, avoid rendering a duplicate callout card over the target UI.
            // Only render fallback Arrow when the companion is absent or inactive.
            if (!isTetherActive && !isAvatarCompanionPresent) {
                Arrow(
                    region = adjustedRegion,
                    label = calloutTitle,
                    instruction = calloutInstruction,
                    color = calloutColor
                )
            }
        } else if (tutorState.screenAssistanceEnabled && !tutorState.isPaused && rawRegion == null) {
            // Overlay is active and transparent, but no step has been selected yet
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
                    .background(Color(0xCC0F172A), RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "✨ AI Visual Tutor Active",
                        color = Color(0xFF38BDF8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Text(
                        text = "• Click a step or Hint in the panel to illuminate target control",
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp
                    )
                }
            }
        }

        // Prominent ✕ Close Highlight HUD control in top-right
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 16.dp, end = 24.dp)
                .background(Color(0xE61E2333), RoundedCornerShape(10.dp))
                .border(1.2.dp, Color(0xFFF5792A), RoundedCornerShape(10.dp))
                .clickable { onCloseRequest() }
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "✕",
                    color = Color(0xFFF87171),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Close Highlight",
                    color = Color(0xFFF1F5F9),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/**
 * Applies native transparent click-through safely without DirectComposition swapchain invalidation.
 * Retained for backward compatibility with [Phase14DesktopOverlayTest].
 */
fun enableWindowsClickThrough(window: java.awt.Window? = null): Boolean {
    return if (window != null) {
        WindowsOverlayNativeHelper.setClickThrough(window)
    } else {
        true
    }
}
