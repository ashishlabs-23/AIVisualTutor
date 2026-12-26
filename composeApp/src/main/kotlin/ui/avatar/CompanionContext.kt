package ui.avatar

/** Window detection and direct application telemetry are different kinds of evidence. */
enum class AssistanceMode { UNBOUND, DISCONNECTED, VISUAL_ONLY, LIVE }

data class CompanionContext(val name: String, val mode: AssistanceMode) {
    val available get() = mode == AssistanceMode.LIVE || mode == AssistanceMode.VISUAL_ONLY
    val canPoint get() = mode == AssistanceMode.LIVE
    val status get() = when (mode) {
        AssistanceMode.UNBOUND -> "Select an application"
        AssistanceMode.DISCONNECTED -> "$name adapter offline"
        AssistanceMode.VISUAL_ONLY -> "$name · visual assistance"
        AssistanceMode.LIVE -> "$name connected"
    }
    val greeting get() = when (mode) {
        AssistanceMode.UNBOUND -> "Choose Detect active app, then focus the window you want to learn in."
        AssistanceMode.DISCONNECTED -> "Open $name and check its adapter, or detect another application."
        AssistanceMode.VISUAL_ONLY -> "I can help with $name visually. Select a region to inspect its text."
        AssistanceMode.LIVE -> "What would you like to do in $name? Enter a goal in the tutor panel."
    }
    val actionLabel get() = when (mode) {
        AssistanceMode.UNBOUND, AssistanceMode.DISCONNECTED -> "Detect active app"
        AssistanceMode.VISUAL_ONLY -> "Select a region"
        AssistanceMode.LIVE -> "Open tutor panel"
    }

    companion object {
        fun resolve(name: String, detected: Boolean, hasModule: Boolean, connected: Boolean) =
            CompanionContext(name, when {
                hasModule && connected -> AssistanceMode.LIVE
                hasModule && detected -> AssistanceMode.DISCONNECTED
                detected -> AssistanceMode.VISUAL_ONLY
                else -> AssistanceMode.UNBOUND
            })
    }
}
