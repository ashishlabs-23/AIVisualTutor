package privacy

import chat.ApiKeyConfig
import chat.ChatContext
import chat.GeminiChatbotProvider
import chat.GroqChatbotProvider
import chat.SmartChatbotProvider
import com.sun.net.httpserver.HttpServer
import context.DefaultHttpTransport
import context.GeminiVisualGroundingProvider
import context.GroundingProviderAvailability
import context.HttpTransport
import context.HttpVisualGroundingConfiguration
import context.HttpVisualGroundingProvider
import context.VisualGroundingRequest
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.net.Authenticator
import java.net.CookieHandler
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import tutor.GeminiMultimodalScreenshotAnalyzer
import tutor.GroqMultimodalScreenshotAnalyzer
import tutor.ScreenshotAnalysisBoundary
import tutor.ScreenshotAnalysisSubmissionResult
import tutor.ScreenshotHelpContext
import tutor.SmartMultimodalScreenshotAnalyzer

class OfflinePolicyTest {
    private val pin = URI.create("http://127.0.0.1:8123/v1/chat/completions")
    private val canary = "SYNTHETIC_SECRET_CANARY"

    @Test
    fun defaultDeniesEvenLoopbackAndCloudCannotBeEnabled() {
        assertFalse(OutboundPolicy.DEFAULT.cloudEnabled)
        assertFalse(OutboundPolicy.DEFAULT.allows(pin))
        assertFalse(OutboundPolicy.localOnly("https://api.groq.com/v1").cloudEnabled)
    }

    @Test
    fun onlyExactPinnedNumericLoopbackDestinationIsAllowed() {
        val policy = OutboundPolicy.localOnly(pin)
        assertTrue(policy.allows(pin))
        val denied = listOf(
            "http://127.0.0.1:8124/v1/chat/completions",
            "http://127.0.0.1:8123/other",
            "http://127.0.0.1:8123/v1/chat/completions/",
            "https://127.0.0.1:8123/v1/chat/completions",
            "http://localhost:8123/v1/chat/completions",
            "http://127.0.0.2:8123/v1/chat/completions",
            "http://127.1:8123/v1/chat/completions",
            "http://2130706433:8123/v1/chat/completions",
            "http://192.168.1.2:8123/v1/chat/completions",
            "http://[::ffff:127.0.0.1]:8123/v1/chat/completions",
            "http://127.0.0.1:8123/v1/chat/completions?key=$canary",
            "http://$canary@127.0.0.1:8123/v1/chat/completions",
            "http://127.0.0.1:8123/v1/chat/completions#$canary",
            "http://127.0.0.1:8123/v1/../chat/completions",
            "http://127.0.0.1:8123/%2e%2e/chat/completions",
            "https://api.groq.com/openai/v1/chat/completions"
        )
        denied.forEach { url ->
            val uri = URI.create(url)
            assertFalse(policy.allows(uri), "unexpected destination allowed")
            val failure = assertFailsWith<OutboundPolicyViolation> { policy.requireAllowed(uri) }
            assertEquals("outbound_destination_blocked", failure.message)
            assertFalse(failure.toString().contains(canary))
        }
        assertTrue(OutboundPolicy.localOnly("http://[::1]:8123/v1").allows(URI.create("http://[::1]:8123/v1")))
        assertFalse(OutboundPolicy.localOnly("not a URI $canary").allows(pin))
    }

    @Test
    fun approvedPayloadCopiesBytesAndDoesNotAuthorizeAnotherDestination() {
        val source = canary.toByteArray()
        val payload = ApprovedPayload.local(OutboundPolicy.localOnly(pin), pin, source)
        source.fill(0)
        val copy = payload.bytes()
        assertEquals(canary, copy.toString(Charsets.UTF_8))
        copy.fill(0)
        assertEquals(canary, payload.bytes().toString(Charsets.UTF_8))
        assertFalse(payload.toString().contains(canary))
        assertFailsWith<OutboundPolicyViolation> {
            ApprovedPayload.local(OutboundPolicy.DEFAULT, pin, source)
        }
    }

    @Test
    fun configurationAndTransportErrorsDoNotExposeSecrets() = runBlocking {
        val configuration = HttpVisualGroundingConfiguration(true, pin.toString(), apiKey = canary)
        assertFalse(configuration.toString().contains(canary))
        assertFalse(configuration.toString().contains(pin.toString()))
        val provider = HttpVisualGroundingProvider(configuration, HttpTransport { _, _, _, _ ->
            throw java.io.IOException("$canary /private/synthetic/path")
        })
        val result = provider.ground(groundingRequest())
        assertEquals("PROVIDER_UNAVAILABLE", result.metadata["failureCategory"])
        assertFalse(result.metadata.toString().contains(canary))
        assertFalse(result.metadata.toString().contains("/private/synthetic/path"))
    }

    @Test
    fun remoteGroundingIsBlockedBeforeInjectedTransportReceivesScreenshot() = runBlocking {
        val transport = HttpTransport { _, _, _, _ -> error("unexpected transport invocation") }
        val provider = HttpVisualGroundingProvider(
            HttpVisualGroundingConfiguration(true, "https://api.groq.com/v1", apiKey = canary), transport
        )
        val result = provider.ground(groundingRequest())
        assertEquals(GroundingProviderAvailability.UNAVAILABLE, result.availability)
        assertEquals("OUTBOUND_POLICY_BLOCKED", result.metadata["failureCategory"])
        assertFalse(result.metadata.toString().contains(canary))
    }

    @Test
    fun directTransportDeniesRemoteAndUnpinnedLocalBeforeClientDispatch() = runBlocking {
        val client = UnexpectedClient()
        val transport = DefaultHttpTransport(client)
        for (uri in listOf(pin, URI.create("https://example.com/?key=$canary"))) {
            assertFailsWith<OutboundPolicyViolation> { transport.send(uri, canary, 1000, canary) }
        }
        assertEquals(0, client.calls)
    }

    @Test
    fun absentProxyAndRedirectingInjectedClientsAreRejectedBeforeSend() = runBlocking {
        for (client in listOf(
            UnexpectedClient(proxy = null),
            UnexpectedClient(redirect = HttpClient.Redirect.ALWAYS),
            UnexpectedClient(proxy = ProxySelector.of(InetSocketAddress("127.0.0.1", 9999)))
        )) {
            val transport = DefaultHttpTransport(client, OutboundPolicy.localOnly(pin))
            val failure = assertFailsWith<OutboundPolicyViolation> { transport.send(pin, canary, 1000, canary) }
            assertEquals("outbound_client_configuration_blocked", failure.message)
            assertEquals(0, client.calls)
        }
        OutboundPolicy.DEFAULT.requireSafeClient(HttpClient.newBuilder()
            .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER).build())
    }

    @Test
    fun configuredCloudChatAndPlanningStayOfflineWithUnexpectedClients() = runBlocking {
        val client = UnexpectedClient()
        val context = ChatContext(question = "Plan how to add a cube: $canary", applicationName = "Blender")
        assertEquals("local-offline-tutor", GeminiChatbotProvider({ canary }, httpClient = client).askTutor(context).providerModel)
        assertEquals("offline-tutor", GroqChatbotProvider({ canary }, httpClient = client).askTutor(context).providerModel)
        ApiKeyConfig.setRuntimeGroqKey(canary)
        ApiKeyConfig.setRuntimeKey(canary)
        try {
            assertEquals("offline-tutor", SmartChatbotProvider().askTutor(context).providerModel)
        } finally {
            ApiKeyConfig.setRuntimeGroqKey("")
            ApiKeyConfig.setRuntimeKey("")
        }
        assertEquals(0, client.calls)
    }

    @Test
    fun configuredGeminiGroundingNeverCallsInjectedClient() = runBlocking {
        val client = UnexpectedClient()
        val provider = GeminiVisualGroundingProvider({ canary }, httpClient = client)
        assertEquals(GroundingProviderAvailability.UNAVAILABLE, provider.availability)
        val result = provider.ground(groundingRequest())
        assertEquals("cloud_disabled_by_outbound_policy", result.metadata["status"])
        assertEquals(0, client.calls)
    }

    @Test
    fun configuredScreenshotsAreBlockedForDirectAndSmartProviders() = runBlocking {
        val file = java.io.File.createTempFile("b1-synthetic-", ".png")
        try {
            ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", file)
            val context = screenshotContext(file.absolutePath)
            val client = UnexpectedClient()
            val groq = GroqMultimodalScreenshotAnalyzer({ canary }, httpClient = client)
            val gemini = GeminiMultimodalScreenshotAnalyzer({ canary }, httpClient = client)
            val smart = SmartMultimodalScreenshotAnalyzer(groq, gemini, { canary }, { canary })
            for (provider in listOf(groq, gemini, smart)) {
                val result = provider.submitForAnalysis(context)
                assertTrue(result is ScreenshotAnalysisSubmissionResult.Rejected)
                assertTrue(result.reason.contains("local-only"))
                assertFalse(result.reason.contains(canary))
                assertFalse(result.reason.contains(file.absolutePath))
            }
            assertEquals(0, client.calls)
        } finally { file.delete() }
    }

    @Test
    fun smartScreenshotDoesNotFailOverOrRepeatRejectedSubmission() = runBlocking {
        var calls = 0
        val selected = object : ScreenshotAnalysisBoundary {
            override suspend fun submitForAnalysis(context: ScreenshotHelpContext): ScreenshotAnalysisSubmissionResult {
                calls++
                return ScreenshotAnalysisSubmissionResult.Rejected("HTTP 429")
            }
        }
        val unexpected = object : ScreenshotAnalysisBoundary {
            override suspend fun submitForAnalysis(context: ScreenshotHelpContext): ScreenshotAnalysisSubmissionResult =
                error("unexpected fallback upload")
        }
        val smart = SmartMultimodalScreenshotAnalyzer(selected, unexpected, { canary }, { canary })
        assertTrue(smart.submitForAnalysis(screenshotContext("unused")) is ScreenshotAnalysisSubmissionResult.Rejected)
        assertEquals(1, calls)
    }

    @Test
    fun realLoopbackDispatchRejectsRedirectAndDoesNotRetryQuotaOrServerError() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val calls = AtomicInteger()
        val redirected = AtomicInteger()
        val status = AtomicInteger(302)
        server.createContext("/v1") { exchange ->
            calls.incrementAndGet()
            exchange.requestBody.use { it.readBytes() }
            exchange.responseHeaders.add("Location", "http://127.0.0.1:${server.address.port}/other")
            exchange.sendResponseHeaders(status.get(), 2)
            exchange.responseBody.use { it.write("{}".toByteArray()) }
            exchange.close()
        }
        server.createContext("/other") { exchange ->
            redirected.incrementAndGet()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
        try {
            val uri = URI.create("http://127.0.0.1:${server.address.port}/v1")
            val transport = DefaultHttpTransport(outboundPolicy = OutboundPolicy.localOnly(uri))
            assertFailsWith<OutboundPolicyViolation> { transport.send(uri, "{}", 2000, null) }
            assertEquals(1, calls.get())
            assertEquals(0, redirected.get())
            for (code in listOf(429, 500, 200)) {
                status.set(code)
                assertEquals(code, transport.send(uri, "{}", 2000, null).statusCode)
            }
            assertEquals(4, calls.get())
            assertEquals(0, redirected.get())
        } finally { server.stop(0) }
    }

    private fun groundingRequest() = VisualGroundingRequest(
        BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), null, "Find synthetic target", null, null
    )

    private fun screenshotContext(path: String) = ScreenshotHelpContext(
        requestId = "b1", sessionId = "synthetic", userGoal = "Synthetic goal", planId = "plan",
        stepId = 1, stepIndex = 0, stepTitle = "Synthetic step", stepInstruction = "Observe", expectedOutcome = null,
        capturedAt = Instant.EPOCH, imagePath = path, imageWidth = 8, imageHeight = 8,
        blenderProcessId = 1, blenderWindowBounds = Rectangle(0, 0, 8, 8)
    )

    private class UnexpectedClient(
        private val proxy: ProxySelector? = HttpClient.Builder.NO_PROXY,
        private val redirect: HttpClient.Redirect = HttpClient.Redirect.NEVER
    ) : HttpClient() {
        var calls = 0
        override fun cookieHandler(): Optional<CookieHandler> = Optional.empty()
        override fun connectTimeout(): Optional<Duration> = Optional.empty()
        override fun followRedirects(): HttpClient.Redirect = redirect
        override fun proxy(): Optional<ProxySelector> = Optional.ofNullable(proxy)
        override fun sslContext(): SSLContext = SSLContext.getDefault()
        override fun sslParameters(): SSLParameters = SSLParameters()
        override fun authenticator(): Optional<Authenticator> = Optional.empty()
        override fun version(): HttpClient.Version = HttpClient.Version.HTTP_1_1
        override fun executor(): Optional<Executor> = Optional.empty()
        override fun <T> send(request: HttpRequest, responseBodyHandler: HttpResponse.BodyHandler<T>): HttpResponse<T> {
            calls++
            error("unexpected network dispatch")
        }
        override fun <T> sendAsync(request: HttpRequest, responseBodyHandler: HttpResponse.BodyHandler<T>): CompletableFuture<HttpResponse<T>> = error("unexpected async dispatch")
        override fun <T> sendAsync(request: HttpRequest, responseBodyHandler: HttpResponse.BodyHandler<T>, pushPromiseHandler: HttpResponse.PushPromiseHandler<T>): CompletableFuture<HttpResponse<T>> = error("unexpected async dispatch")
    }
}
