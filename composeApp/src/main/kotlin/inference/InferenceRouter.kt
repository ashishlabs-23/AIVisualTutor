package inference

enum class InferenceOperation { PLAN, CHAT, ANALYZE_IMAGE, LOCATE }

sealed interface InferenceRoute {
    data class Local(val operation: InferenceOperation) : InferenceRoute
    /** Continue native facts, accessibility, OCR or known recipes; never a cloud fallback. */
    data class Unavailable(val operation: InferenceOperation, val reason: ProbeStatus) : InferenceRoute
    data class Cancelled(val operation: InferenceOperation) : InferenceRoute
}

/** Selection only: does not construct clients, execute requests, or integrate with the tutor. */
class InferenceRouter(private val detector: ModelCapabilityDetector) {
    fun route(
        operation: InferenceOperation,
        configuration: LocalModelConfiguration,
        control: ExecutionControl
    ): InferenceRoute {
        val required = when (operation) {
            InferenceOperation.PLAN -> listOf(ModelCapability.TEXT, ModelCapability.JSON)
            InferenceOperation.CHAT -> listOf(ModelCapability.TEXT)
            InferenceOperation.ANALYZE_IMAGE -> listOf(ModelCapability.VISION)
            InferenceOperation.LOCATE -> listOf(ModelCapability.GROUNDING)
        }
        val capabilities = detector.detect(configuration, control, required)
        if (control.cancellation.isCancelled() || capabilities.readiness == ProbeStatus.CANCELLED) {
            return InferenceRoute.Cancelled(operation)
        }
        if (capabilities.readiness != ProbeStatus.SUPPORTED) {
            return InferenceRoute.Unavailable(operation, capabilities.readiness)
        }
        for (capability in required) {
            if (!capabilities.supports(capability)) {
                return InferenceRoute.Unavailable(operation, capabilities.status(capability))
            }
        }
        return InferenceRoute.Local(operation)
    }
}
