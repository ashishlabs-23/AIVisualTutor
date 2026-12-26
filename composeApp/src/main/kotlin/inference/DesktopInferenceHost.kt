package inference

import chat.ChatContext
import chat.ChatResponse
import chat.ChatbotProvider
import chat.SmartChatbotProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import privacy.OutboundPolicy
import java.net.URI

/** Supplied by an approved deployment, never discovered from an open port or an API key. */
class DesktopInferenceDeployment(
    val configuration: LocalModelConfiguration,
    val readiness: ReadinessProbe,
    val capabilities: CapabilityProbe
)

/** One per desktop composition. Owns the JVM worker, not the externally managed server. */
class DesktopInferenceHost(
    private val deployment: DesktopInferenceDeployment? = null,
    private val offline: ChatbotProvider = SmartChatbotProvider()
) : ChatbotProvider, chat.QuestionOnlyProvider, AutoCloseable {
    private val lock = Any()
    private var runtime: LocalInferenceRuntime? = null
    @Volatile private var closed = false
    override val textOnly = deployment?.configuration?.enabled == true

    // Construct HTTP resources on first use, off the UI thread. No probe or client dispatch
    // runs under the lifecycle lock. Every request still passes the router's readiness gates.
    private fun acquire(): LocalInferenceRuntime? = synchronized(lock) {
        if (closed) return null
        runtime?.let { return it }
        val approved = deployment ?: return null
        val config = approved.configuration
        val target = config.target as? LocalTarget.PinnedLoopback ?: return null
        if (!config.enabled || config.modelId.isNullOrBlank() ||
            !OutboundPolicy.isLoopbackTarget(target.host, target.port)) return null
        val endpoint = URI("http", null, target.host, target.port, "/v1/chat/completions", null, null)
        val detector = ModelCapabilityDetector(approved.readiness, approved.capabilities)
        LocalInferenceRuntime(config, InferenceRouter(detector), LlamaCppTextClient(config, endpoint))
            .also { runtime = it }
    }

    private fun unavailable() = ChatResponse(
        "Local inference is unavailable. Continue with native tutor guidance.",
        confidence = 0.0, providerModel = "local-unavailable", guidanceOnly = true
    )

    override suspend fun askTutor(context: ChatContext): ChatResponse {
        if (closed) return unavailable()
        if (!textOnly) return offline.askTutor(context)
        return try {
            val local = withContext(Dispatchers.IO) { acquire() } ?: return unavailable()
            val reply = SmartChatbotProvider(localRuntime = local).askTutor(context)
            if (closed) unavailable() else reply
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            unavailable()
        }
    }

    override fun close() {
        val owned = synchronized(lock) {
            closed = true
            runtime.also { runtime = null }
        }
        owned?.close()
    }
}
