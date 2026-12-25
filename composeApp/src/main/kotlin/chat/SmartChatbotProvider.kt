package chat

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
    private val geminiProvider: ChatbotProvider = GeminiChatbotProvider()
) : ChatbotProvider {

    override suspend fun askTutor(context: ChatContext): ChatResponse {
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
