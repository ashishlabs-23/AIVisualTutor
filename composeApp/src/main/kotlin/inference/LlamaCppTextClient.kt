package inference

import privacy.OutboundPolicy
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Text only, OpenAI-compatible llama.cpp server. No discovery, launch, download or retries. */
class LlamaCppTextClient(
    internal val configuration: LocalModelConfiguration,
    private val endpoint: URI,
    private val maxRequestBytes: Int = 32_768,
    private val maxResponseBytes: Int = 65_536,
    private val maxReplyBytes: Int = 16_384,
    private val maxTokens: Int = 512,
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(2)).build()
) : LocalChatClient {
    private val policy = OutboundPolicy.localOnly(endpoint)
    init {
        require(maxRequestBytes in 1..1_048_576 && maxResponseBytes in 1..1_048_576)
        require(maxReplyBytes in 1..maxResponseBytes && maxTokens in 1..4096)
    }

    override fun chat(request: ChatRequest, control: ExecutionControl): InferenceResult<String> {
        fun failure(reason: InferenceFailure) = InferenceResult.Failure(reason)
        if (control.cancellation.isCancelled()) return failure(InferenceFailure.CANCELLED)
        val target = configuration.target as? LocalTarget.PinnedLoopback
        if (!configuration.enabled || configuration.modelId.isNullOrBlank() || target == null ||
            target.host != endpoint.host.orEmpty().removeSurrounding("[", "]") || target.port != endpoint.port ||
            endpoint.rawPath != "/v1/chat/completions" ||
            !policy.allows(endpoint)) return failure(InferenceFailure.UNAVAILABLE)
        // This is an application-buffer envelope, NOT a claim of OS/model memory confinement.
        if (control.budget.maxMemoryBytes / 8 < maxRequestBytes.toLong() + maxResponseBytes) {
            return failure(InferenceFailure.UNAVAILABLE)
        }
        if (request.prompt.isBlank() || request.prompt.length > maxRequestBytes ||
            configuration.modelId.length > maxRequestBytes) return failure(InferenceFailure.INVALID_OUTPUT)
        val body = "{\"model\":" + TextJson.quote(configuration.modelId) +
            ",\"messages\":[{\"role\":\"user\",\"content\":" + TextJson.quote(request.prompt) +
            "}],\"stream\":false,\"temperature\":0,\"max_tokens\":" + maxTokens + "}"
        val bytes = body.toByteArray(Charsets.UTF_8)
        if (bytes.size > maxRequestBytes) return failure(InferenceFailure.INVALID_OUTPUT)
        val started = System.nanoTime()
        var pending: CompletableFuture<HttpResponse<ByteArray>>? = null
        try {
            val httpRequest = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofMillis(control.budget.timeoutMillis))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build()
            // Recheck the actual final URI and injected Java client immediately before dispatch.
            policy.requireAllowed(httpRequest.uri())
            policy.requireSafeClient(httpClient)
            if (control.cancellation.isCancelled()) return failure(InferenceFailure.CANCELLED)
            pending = httpClient.sendAsync(httpRequest, HttpResponse.BodyHandler { BoundedBody(maxResponseBytes) })
            while (true) {
                if (control.cancellation.isCancelled()) return failure(InferenceFailure.CANCELLED)
                if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= control.budget.timeoutMillis) {
                    return failure(InferenceFailure.TIMEOUT)
                }
                val response = try { pending.get(10, TimeUnit.MILLISECONDS) }
                    catch (_: TimeoutException) { continue }
                if (response.statusCode() != 200) return failure(InferenceFailure.UNAVAILABLE)
                if (control.cancellation.isCancelled()) return failure(InferenceFailure.CANCELLED)
                val json = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(response.body())).toString()
                val text = TextJson.reply(json) ?: return failure(InferenceFailure.INVALID_OUTPUT)
                if (text.isBlank() || text.toByteArray(Charsets.UTF_8).size > maxReplyBytes) {
                    return failure(InferenceFailure.INVALID_OUTPUT)
                }
                if (control.cancellation.isCancelled()) return failure(InferenceFailure.CANCELLED)
                if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= control.budget.timeoutMillis) {
                    return failure(InferenceFailure.TIMEOUT)
                }
                return InferenceResult.Success(text)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return failure(InferenceFailure.CANCELLED)
        } catch (error: Exception) {
            val cause = (error as? java.util.concurrent.ExecutionException)?.cause ?: error
            return failure(when {
                control.cancellation.isCancelled() -> InferenceFailure.CANCELLED
                cause is java.net.http.HttpTimeoutException -> InferenceFailure.TIMEOUT
                cause is ResponseLimitException || cause is IllegalArgumentException ||
                    cause is java.nio.charset.CharacterCodingException -> InferenceFailure.INVALID_OUTPUT
                else -> InferenceFailure.UNAVAILABLE
            })
        } finally {
            pending?.cancel(true)
        }
    }

    private class ResponseLimitException : RuntimeException()
    private class BoundedBody(private val limit: Int) : HttpResponse.BodySubscriber<ByteArray> {
        private val result = CompletableFuture<ByteArray>()
        private val bytes = ByteArrayOutputStream()
        private var subscription: Flow.Subscription? = null
        override fun getBody(): CompletionStage<ByteArray> = result
        override fun onSubscribe(value: Flow.Subscription) {
            if (subscription != null) { value.cancel(); return }
            subscription = value
            value.request(1)
        }
        override fun onNext(items: List<ByteBuffer>) {
            for (item in items) {
                if (item.remaining() > limit - bytes.size()) {
                    subscription?.cancel()
                    result.completeExceptionally(ResponseLimitException())
                    return
                }
                val chunk = ByteArray(item.remaining())
                item.get(chunk)
                bytes.write(chunk)
            }
            subscription?.request(1)
        }
        override fun onError(error: Throwable) { result.completeExceptionally(error) }
        override fun onComplete() { result.complete(bytes.toByteArray()) }
    }
}
