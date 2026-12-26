package inference

enum class ModelCapability { TEXT, JSON, VISION, GROUNDING }
enum class ProbeStatus { SUPPORTED, UNSUPPORTED, UNKNOWN, TIMED_OUT, CANCELLED, FAILED }

/** Identifiers are explicit configuration, not instructions to launch a process or connect. */
sealed interface LocalTarget {
    data class Process(val executableId: String) : LocalTarget
    data class PinnedLoopback(val host: String, val port: Int) : LocalTarget
}

data class LocalModelConfiguration(
    val target: LocalTarget? = null,
    val modelId: String? = null,
    val enabled: Boolean = false
)

/** All checks must pass, including actual runtime/process-tree outbound confinement. */
enum class ReadinessCheck {
    LOCAL_APPROVAL, OUTBOUND_CONFINEMENT, NO_REDIRECTS_OR_PROXY,
    WEIGHTS_PRESENT, RUNTIME_AVAILABLE, MEMORY_BUDGET
}

fun interface ReadinessProbe {
    fun check(configuration: LocalModelConfiguration, check: ReadinessCheck, control: ExecutionControl): ProbeStatus
}

/** Probe behavior, not model names or metadata; JSON success is independent of text success. */
fun interface CapabilityProbe {
    fun check(configuration: LocalModelConfiguration, capability: ModelCapability, control: ExecutionControl): ProbeStatus
}

class ModelCapabilities internal constructor(
    statuses: Map<ModelCapability, ProbeStatus>,
    val readiness: ProbeStatus
) {
    private val statuses = statuses.toMap()
    fun status(capability: ModelCapability): ProbeStatus = statuses[capability] ?: ProbeStatus.UNKNOWN
    fun supports(capability: ModelCapability): Boolean =
        readiness == ProbeStatus.SUPPORTED && status(capability) == ProbeStatus.SUPPORTED
}

/** No filesystem, environment, HTTP, process, or implicit default-provider access. */
class ModelCapabilityDetector(
    private val readinessProbe: ReadinessProbe,
    private val capabilityProbe: CapabilityProbe
) {
    fun detect(
        configuration: LocalModelConfiguration,
        control: ExecutionControl,
        required: Collection<ModelCapability> = ModelCapability.entries
    ): ModelCapabilities {
        fun blocked(status: ProbeStatus) = ModelCapabilities(emptyMap(), status)
        if (control.cancellation.isCancelled()) return blocked(ProbeStatus.CANCELLED)
        if (!configuration.enabled) return blocked(ProbeStatus.UNSUPPORTED)
        if (configuration.modelId.isNullOrBlank() || !validLocalTarget(configuration.target)) {
            return blocked(ProbeStatus.UNKNOWN)
        }
        for (check in ReadinessCheck.values()) {
            val status = guarded(control) { readinessProbe.check(configuration, check, control) }
            if (status != ProbeStatus.SUPPORTED) return blocked(status)
        }
        val statuses = mutableMapOf<ModelCapability, ProbeStatus>()
        for (capability in required) {
            val status = guarded(control) { capabilityProbe.check(configuration, capability, control) }
            if (status == ProbeStatus.CANCELLED) return blocked(status)
            statuses[capability] = status
        }
        if (control.cancellation.isCancelled()) return blocked(ProbeStatus.CANCELLED)
        return ModelCapabilities(statuses, ProbeStatus.SUPPORTED)
    }

    private fun guarded(control: ExecutionControl, probe: () -> ProbeStatus): ProbeStatus {
        if (control.cancellation.isCancelled()) return ProbeStatus.CANCELLED
        val status = try {
            probe()
        } catch (_: java.util.concurrent.CancellationException) {
            ProbeStatus.CANCELLED
        } catch (_: Exception) {
            ProbeStatus.FAILED
        }
        return if (control.cancellation.isCancelled()) ProbeStatus.CANCELLED else status
    }

    private fun validLocalTarget(target: LocalTarget?): Boolean = when (target) {
        is LocalTarget.Process -> target.executableId.isNotBlank()
        is LocalTarget.PinnedLoopback ->
            privacy.OutboundPolicy.isLoopbackTarget(target.host, target.port)
        null -> false
    }
}
