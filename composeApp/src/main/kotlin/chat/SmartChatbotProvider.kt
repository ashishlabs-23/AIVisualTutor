package chat

import inference.CancellationSignal
import inference.ChatRequest
import inference.ExecutionControl
import inference.InferenceBudget
import inference.InferenceResult
import inference.LocalInferenceRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Routes to deterministic local guidance in the built-in providers under B1 outbound policy.
 * Keys select a provider but never authorize cloud dispatch. In-memory test doubles remain usable.
 * Provider preference:
 * 1. Groq (ultra-fast Llama-3 / GPT-OSS / Qwen) if `GROQ_API_KEY` is present.
 * 2. Google Gemini if `GEMINI_API_KEY` is present.
 * 3. Graceful offline tutorial knowledge base if no keys are present.
 */
class SmartChatbotProvider(
    private val groqProvider: ChatbotProvider = GroqChatbotProvider(),
    private val geminiProvider: ChatbotProvider = GeminiChatbotProvider(),
    private val localRuntime: LocalInferenceRuntime? = null,
    private val localBudget: InferenceBudget = InferenceBudget(maxMemoryBytes = 4L * 1024 * 1024)
) : ChatbotProvider {

    override suspend fun askTutor(context: ChatContext): ChatResponse {
        val runtime = localRuntime
        if (runtime != null && runtime.enabled) {
            val coroutine = currentCoroutineContext()
            coroutine.ensureActive()
            val result = withContext(Dispatchers.IO) {
                // B2 text scope: no screenshot encoding, file access, history or tool directives.
                runtime.chat(ChatRequest(context.question), ExecutionControl(localBudget,
                    CancellationSignal { coroutine[Job]?.isActive == false }))
            }
            coroutine.ensureActive()
            return when (result) {
                is InferenceResult.Success -> ChatResponse(result.value,
                    explanation = "Local text guidance; not task-completion evidence.",
                    providerModel = "local-text", guidanceOnly = true)
                is InferenceResult.Failure -> ChatResponse(
                    "Local inference is unavailable. Continue with native tutor guidance.",
                    explanation = "Local inference: ${result.reason.name}",
                    confidence = 0.0, providerModel = "local-unavailable", guidanceOnly = true)
            }
        }
        val groqKey = ApiKeyConfig.getGroqApiKey()
        if (groqKey.isNotBlank()) {
            return groqProvider.askTutor(context)
        }

        val geminiKey = ApiKeyConfig.getGeminiApiKey()
        if (geminiKey.isNotBlank()) {
            return geminiProvider.askTutor(context)
        }

        // Built-in providers enforce the same default-deny gate, including direct calls.
        // Default to Groq provider's offline knowledge engine
        return groqProvider.askTutor(context)
    }
}
