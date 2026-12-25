package inference

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LlamaCppTextClientTest {
    private val control = ExecutionControl(InferenceBudget(2_000, 4L * 1024 * 1024))
    private val valid = """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"hello\n\"local\""}}]}"""
    private class Fixture(val handler: (HttpExchange) -> Unit) : AutoCloseable {
        val calls = AtomicInteger()
        val redirected = AtomicInteger()
        private val executor = Executors.newCachedThreadPool { task -> Thread(task).apply { isDaemon = true } }
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            this.executor = this@Fixture.executor
            createContext("/v1/chat/completions") { exchange ->
                calls.incrementAndGet()
                try { handler(exchange) } finally { exchange.close() }
            }
            createContext("/redirected") { exchange ->
                redirected.incrementAndGet()
                exchange.sendResponseHeaders(500, -1)
                exchange.close()
            }
            start()
        }
        val endpoint = URI("http://127.0.0.1:${server.address.port}/v1/chat/completions")
        val configuration = LocalModelConfiguration(LocalTarget.PinnedLoopback("127.0.0.1", server.address.port), "synthetic", true)
        fun client() = LlamaCppTextClient(configuration, endpoint)
        override fun close() { server.stop(0); executor.shutdownNow() }
    }
    private fun HttpExchange.reply(status: Int, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    @Test fun realLoopbackSendsOneEscapedTextRequestAndParsesReply() {
        var body = ""
        Fixture { exchange ->
            body = exchange.requestBody.bufferedReader().readText()
            assertEquals("POST", exchange.requestMethod)
            assertEquals(null, exchange.requestHeaders.getFirst("Authorization"))
            exchange.reply(200, valid)
        }.use {
            assertEquals(InferenceResult.Success("hello\n\"local\""), it.client().chat(ChatRequest("q\n\"quoted\""), control))
            assertTrue(body.contains("\"stream\":false"))
            assertTrue(body.contains("q\\u000a\\\"quoted\\\""))
            assertTrue(body.contains("\"model\":\"synthetic\""))
            assertEquals(1, it.calls.get())
        }
    }

    @Test fun redirectsAndHttpErrorsHaveNoRetryOrFallback() {
        for (status in listOf(302, 429, 500)) {
            Fixture { exchange ->
                exchange.responseHeaders.add("Location", "/redirected")
                exchange.reply(status, "private diagnostic")
            }.use {
                assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE), it.client().chat(ChatRequest("q"), control))
                assertEquals(1, it.calls.get())
                assertEquals(0, it.redirected.get())
            }
        }
    }

    @Test fun invalidOutputIsNotExtractedFromMalformedOrTruncatedJson() {
        for (body in listOf("not JSON", "{\"choices\":[]}", valid + "trailing",
            valid.replace("stop", "length"), valid.replace("assistant", "user"),
            """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":42}}]}""",
            """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"x","content":"y"}}]}""")) {
            Fixture { it.reply(200, body) }.use {
                assertEquals(InferenceResult.Failure(InferenceFailure.INVALID_OUTPUT), it.client().chat(ChatRequest("q"), control))
            }
        }
        Fixture { it.reply(200, "x".repeat(65_537)) }.use {
            assertEquals(InferenceResult.Failure(InferenceFailure.INVALID_OUTPUT), it.client().chat(ChatRequest("q"), control))
        }
        Fixture { it.reply(200, valid.replace("hello", "x".repeat(16_385))) }.use {
            assertEquals(InferenceResult.Failure(InferenceFailure.INVALID_OUTPUT), it.client().chat(ChatRequest("q"), control))
        }
    }

    @Test fun unsafePinsMismatchedConfigurationAndUnsafeClientNeverDispatch() {
        Fixture { it.reply(200, valid) }.use { fixture ->
            val badPins = listOf("http://localhost:${fixture.endpoint.port}/v1/chat/completions",
                "https://127.0.0.1:${fixture.endpoint.port}/v1/chat/completions",
                fixture.endpoint.toString() + "?forward=cloud", fixture.endpoint.toString() + "/",
                "http://example.com:80/v1/chat/completions")
            for (pin in badPins) {
                assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE),
                    LlamaCppTextClient(fixture.configuration, URI(pin)).chat(ChatRequest("q"), control))
            }
            for (configuration in listOf(fixture.configuration.copy(enabled = false),
                fixture.configuration.copy(modelId = null),
                fixture.configuration.copy(target = LocalTarget.PinnedLoopback("::1", fixture.endpoint.port)))) {
                assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE),
                    LlamaCppTextClient(configuration, fixture.endpoint).chat(ChatRequest("q"), control))
            }
            for (client in listOf(HttpClient.newHttpClient(), HttpClient.newBuilder()
                .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.ALWAYS).build())) {
                assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE),
                    LlamaCppTextClient(fixture.configuration, fixture.endpoint, httpClient = client).chat(ChatRequest("q"), control))
            }
            assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE), fixture.client().chat(ChatRequest("q"),
                control.copy(budget = control.budget.copy(maxMemoryBytes = 1))))
            assertEquals(InferenceResult.Failure(InferenceFailure.INVALID_OUTPUT), fixture.client().chat(ChatRequest("x".repeat(32_769)), control))
            assertEquals(InferenceResult.Failure(InferenceFailure.CANCELLED), fixture.client().chat(ChatRequest("q"),
                control.copy(cancellation = CancellationSignal { true })))
            assertEquals(0, fixture.calls.get())
        }
    }

    @Test fun bodyStallTimesOutAndCancellationDiscardsReply() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Fixture { exchange ->
            exchange.sendResponseHeaders(200, 0) // Headers alone cannot complete the bounded subscriber.
            entered.countDown()
            release.await()
            exchange.responseBody.write(valid.toByteArray())
        }.use { fixture ->
            try {
                assertEquals(InferenceResult.Failure(InferenceFailure.TIMEOUT), fixture.client().chat(ChatRequest("q"),
                    control.copy(budget = control.budget.copy(timeoutMillis = 500))))
                assertTrue(entered.await(2, TimeUnit.SECONDS))
            } finally { release.countDown() }
        }
        val enteredAgain = CountDownLatch(1)
        val releaseAgain = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val executor = Executors.newSingleThreadExecutor()
        Fixture { exchange -> enteredAgain.countDown(); releaseAgain.await(); exchange.reply(200, valid) }.use { fixture ->
            try {
                val task = executor.submit<InferenceResult<String>> {
                    fixture.client().chat(ChatRequest("q"), control.copy(cancellation = CancellationSignal { cancelled.get() }))
                }
                assertTrue(enteredAgain.await(2, TimeUnit.SECONDS))
                cancelled.set(true)
                assertEquals(InferenceResult.Failure(InferenceFailure.CANCELLED), task.get(2, TimeUnit.SECONDS))
                assertEquals(1, fixture.calls.get())
            } finally { releaseAgain.countDown(); executor.shutdownNow() }
        }
    }

    @Test fun concreteAdapterAndRuntimeMustShareConfiguration() {
        Fixture { it.reply(200, valid) }.use { fixture ->
            val router = InferenceRouter(ModelCapabilityDetector(ReadinessProbe { _, _, _ -> ProbeStatus.SUPPORTED },
                CapabilityProbe { _, _, _ -> ProbeStatus.SUPPORTED }))
            LocalInferenceRuntime(fixture.configuration.copy(modelId = "other"), router, fixture.client()).use {
                assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE), it.chat(ChatRequest("q"), control))
            }
            LocalInferenceRuntime(fixture.configuration, router, fixture.client()).use {
                assertIs<InferenceResult.Success<String>>(it.chat(ChatRequest("q"), control))
            }
            assertEquals(1, fixture.calls.get())
        }
    }
}
