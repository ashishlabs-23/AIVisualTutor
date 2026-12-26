package inference

import chat.ChatContext
import chat.ChatResponse
import chat.ChatbotProvider
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.*
import kotlinx.coroutines.*
import tutor.TutorController
import tutor.TutorConversationCoordinator

class DesktopInferenceHostTest {
    private val context = ChatContext("question", "private-app", applicationStateSummary = "private-state")
    private val fallback = ChatbotProvider { ChatResponse("native") }
    private fun deployment(
        port: Int = 8080, host: String = "127.0.0.1",
        readiness: ReadinessProbe = ReadinessProbe { _, _, _ -> ProbeStatus.SUPPORTED },
        capabilities: CapabilityProbe = CapabilityProbe { _, _, _ -> ProbeStatus.SUPPORTED }
    ) = DesktopInferenceDeployment(
        LocalModelConfiguration(LocalTarget.PinnedLoopback(host, port), "synthetic", true), readiness, capabilities
    )

    @Test fun disabledUsesExistingGuidanceAndCloseIsFinal(): Unit = runBlocking {
        val host = DesktopInferenceHost(offline = fallback)
        assertFalse(host.textOnly)
        assertEquals("native", host.askTutor(context).replyText)
        host.close(); host.close()
        assertEquals("local-unavailable", host.askTutor(context).providerModel)
    }

    @Test fun invalidPinAndUnattestedServiceNeverFallBack(): Unit = runBlocking {
        val count = AtomicInteger()
        val deny = ReadinessProbe { _, _, _ -> count.incrementAndGet(); ProbeStatus.UNKNOWN }
        for (name in listOf("localhost", "192.0.2.1", "127.0.0.1")) {
            DesktopInferenceHost(deployment(host = name, readiness = deny), fallback).use {
                val result = it.askTutor(context)
                assertEquals("local-unavailable", result.providerModel)
                assertTrue(result.guidanceOnly)
            }
        }
        assertEquals(1, count.get())
    }

    @Test fun controllerSendsOnlyQuestionAndNeverAttachesLessonActions(): Unit = runBlocking {
        val body = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            exchange.use {
                body.set(it.requestBody.bufferedReader().readText())
                val bytes = """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"AUTO_VERIFY"}}]}""".toByteArray()
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            val checks = mutableListOf<ReadinessCheck>()
            val probes = mutableListOf<ModelCapability>()
            val config = deployment(server.address.port,
                readiness = ReadinessProbe { _, check, _ -> checks += check; ProbeStatus.SUPPORTED },
                capabilities = CapabilityProbe { _, cap, _ -> probes += cap; ProbeStatus.SUPPORTED })
            DesktopInferenceHost(config, fallback).use { host ->
                val controller = TutorController(loadMockTutorialByDefault = true, conversationCoordinatorFactory = {
                    TutorConversationCoordinator(it, chatbotProvider = host, coroutineScope = this@runBlocking)
                })
                val chat = controller.conversationCoordinator
                val before = controller.state.currentStepIndex
                var action = false
                chat.askTutor("question", attachVisualContext = true,
                    screenshotCrop = BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), onResponseAction = { action = true })
                val reply = chat.messages.last()
                assertEquals("AUTO_VERIFY", reply.text)
                assertTrue(reply.guidanceOnly); assertNull(reply.targetControl); assertNull(reply.suggestedAction)
                assertFalse(action); assertEquals(before, controller.state.currentStepIndex)
                assertTrue(body.get().contains("question")); assertFalse(body.get().contains("Hello!"))
                assertFalse(body.get().contains("image")); assertFalse(body.get().contains("Blender"))
                assertEquals(ReadinessCheck.entries.toList(), checks)
                assertEquals(listOf(ModelCapability.TEXT), probes)
            }
        } finally { server.stop(0) }
    }

    @Test fun closeDuringReadinessRejectsLateWork(): Unit = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val host = DesktopInferenceHost(deployment(readiness = ReadinessProbe { _, _, _ ->
            started.countDown(); release.await(5, TimeUnit.SECONDS); ProbeStatus.UNKNOWN
        }))
        try {
            val request = async(Dispatchers.Default) { host.askTutor(context) }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            host.close()
            assertEquals("local-unavailable", withTimeout(3000) { request.await() }.providerModel)
        } finally { release.countDown(); host.close() }
    }
}
