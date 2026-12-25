package inference

import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** Trusted injected probes/client; one operation including all probes shares one deadline. */
class LocalInferenceRuntime(
    val configuration: LocalModelConfiguration,
    private val router: InferenceRouter,
    private val client: LocalChatClient,
    private val maxReplyBytes: Int = 16_384,
    private val maxPromptBytes: Int = 32_768
) : AutoCloseable {
    init { require(maxReplyBytes in 1..1_048_576 && maxPromptBytes in 1..1_048_576) }
    val enabled: Boolean get() = configuration.enabled
    private val busy = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "local-inference").apply { isDaemon = true }
    }

    fun chat(request: ChatRequest, control: ExecutionControl): InferenceResult<String> {
        fun failure(reason: InferenceFailure) = InferenceResult.Failure(reason)
        if (control.cancellation.isCancelled()) return failure(InferenceFailure.CANCELLED)
        if (request.prompt.isBlank() || request.prompt.length > maxPromptBytes ||
            request.prompt.toByteArray(Charsets.UTF_8).size > maxPromptBytes) {
            return failure(InferenceFailure.INVALID_OUTPUT)
        }
        if (!enabled || closed.get() ||
            (client is LlamaCppTextClient && client.configuration != configuration) ||
            !busy.compareAndSet(false, true)) {
            return failure(InferenceFailure.UNAVAILABLE)
        }
        val started = System.nanoTime()
        val stopped = AtomicBoolean(false)
        val lifecycle = Any()
        var activeThread: Thread? = null
        val effective = control.copy(cancellation = CancellationSignal {
            stopped.get() || closed.get() || control.cancellation.isCancelled() ||
                Thread.currentThread().isInterrupted || elapsedMillis(started) >= control.budget.timeoutMillis
        })
        // Busy is released by the worker, not by timeout: an uncooperative extension cannot
        // accumulate queued work. Cancellation before the worker starts still runs its finally.
        val task = try {
            worker.submit<InferenceResult<String>> {
                synchronized(lifecycle) { activeThread = Thread.currentThread() }
                try {
                    when (val route = router.route(InferenceOperation.CHAT, configuration, effective)) {
                        is InferenceRoute.Cancelled -> failure(InferenceFailure.CANCELLED)
                        is InferenceRoute.Unavailable -> failure(
                            if (route.reason == ProbeStatus.TIMED_OUT) InferenceFailure.TIMEOUT
                            else InferenceFailure.UNAVAILABLE)
                        is InferenceRoute.Local -> {
                            if (effective.cancellation.isCancelled()) failure(InferenceFailure.CANCELLED)
                            else client.chat(request, effective)
                        }
                    }
                } catch (_: CancellationException) {
                    failure(InferenceFailure.CANCELLED)
                } catch (_: Exception) {
                    failure(InferenceFailure.UNAVAILABLE)
                } finally {
                    synchronized(lifecycle) { activeThread = null }
                    Thread.interrupted()
                    busy.set(false)
                }
            }
        } catch (_: Exception) {
            busy.set(false)
            return failure(InferenceFailure.UNAVAILABLE)
        }
        try {
            while (true) {
                if (control.cancellation.isCancelled() || closed.get()) return failure(InferenceFailure.CANCELLED)
                if (elapsedMillis(started) >= control.budget.timeoutMillis) return failure(InferenceFailure.TIMEOUT)
                val result = try { task.get(10, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) { continue }
                if (control.cancellation.isCancelled() || closed.get()) return failure(InferenceFailure.CANCELLED)
                if (elapsedMillis(started) >= control.budget.timeoutMillis) return failure(InferenceFailure.TIMEOUT)
                if (result is InferenceResult.Success &&
                    (result.value.isBlank() || result.value.length > maxReplyBytes ||
                        result.value.toByteArray(Charsets.UTF_8).size > maxReplyBytes)) {
                    return failure(InferenceFailure.INVALID_OUTPUT)
                }
                return result
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return failure(InferenceFailure.CANCELLED)
        } catch (_: Exception) {
            return failure(InferenceFailure.UNAVAILABLE)
        } finally {
            stopped.set(true)
            // Interrupt the running worker, but do not cancel the Future before it starts:
            // its finally must release busy even on a scheduling race.
            synchronized(lifecycle) { activeThread?.interrupt() }
        }
    }

    override fun close() {
        closed.set(true)
        worker.shutdown() // A queued task must run its finally; no new requests are accepted.
    }

    private fun elapsedMillis(started: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
}
