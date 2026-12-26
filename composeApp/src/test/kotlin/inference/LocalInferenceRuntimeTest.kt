package inference

import chat.ChatContext
import chat.ChatResponse
import chat.ChatbotProvider
import chat.SmartChatbotProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LocalInferenceRuntimeTest {
    private val configuration = LocalModelConfiguration(LocalTarget.Process("approved"), "synthetic", true)
    private val control = ExecutionControl(InferenceBudget(2_000, 4L * 1024 * 1024))
    private fun router(readiness: ReadinessProbe = ReadinessProbe { _, _, _ -> ProbeStatus.SUPPORTED },
                       capability: CapabilityProbe = CapabilityProbe { _, cap, _ ->
                           if (cap == ModelCapability.TEXT) ProbeStatus.SUPPORTED else ProbeStatus.UNSUPPORTED
                       }) = InferenceRouter(ModelCapabilityDetector(readiness, capability))

    @Test fun unavailableAndDisabledNeverExecuteClient() {
        for (status in ProbeStatus.values().filter { it != ProbeStatus.SUPPORTED }) {
            var calls = 0
            LocalInferenceRuntime(configuration, router(ReadinessProbe { _, _, _ -> status }),
                LocalChatClient { _, _ -> calls++; InferenceResult.Success("not allowed") }).use {
                assertIs<InferenceResult.Failure>(it.chat(ChatRequest("hello"), control))
                assertEquals(0, calls)
            }
        }
        LocalInferenceRuntime(configuration.copy(enabled = false),
            router(ReadinessProbe { _, _, _ -> error("no probing") }),
            LocalChatClient { _, _ -> error("no client") }).use {
            assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE), it.chat(ChatRequest("hello"), control))
        }
    }

    @Test fun textDoesNotNeedOtherCapabilitiesAndRejectsUnboundedFakeOutput() {
        for (reply in listOf("hello", "", "x".repeat(9), "é".repeat(5))) {
            LocalInferenceRuntime(configuration, router(), LocalChatClient { _, _ -> InferenceResult.Success(reply) }, 8).use {
                val result = it.chat(ChatRequest("hello"), control)
                if (reply == "hello") assertEquals(InferenceResult.Success(reply), result)
                else assertEquals(InferenceResult.Failure(InferenceFailure.INVALID_OUTPUT), result)
            }
        }
    }

    @Test fun deadlineIncludesUncooperativeReadinessAndBlocksAdditionalWork() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val exited = CountDownLatch(1)
        val runtime = LocalInferenceRuntime(configuration, router(ReadinessProbe { _, _, _ ->
            entered.countDown()
            try {
                while (release.count > 0) {
                    try { release.await() } catch (_: InterruptedException) { /* intentionally uncooperative */ }
                }
                ProbeStatus.SUPPORTED
            } finally { exited.countDown() }
        }), LocalChatClient { _, _ -> error("expired request cannot execute") })
        try {
            assertEquals(InferenceResult.Failure(InferenceFailure.TIMEOUT),
                runtime.chat(ChatRequest("hello"), control.copy(budget = control.budget.copy(timeoutMillis = 500))))
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE), runtime.chat(ChatRequest("second"), control))
        } finally {
            release.countDown()
            assertTrue(exited.await(2, TimeUnit.SECONDS))
            runtime.close()
        }
    }

    @Test fun cancellationDiscardsAnInFlightReplyAndCloseDeniesFurtherCalls() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val executor = Executors.newSingleThreadExecutor()
        val runtime = LocalInferenceRuntime(configuration, router(), LocalChatClient { _, _ ->
            entered.countDown()
            release.await()
            InferenceResult.Success("late")
        })
        try {
            val task = executor.submit<InferenceResult<String>> {
                runtime.chat(ChatRequest("hello"), control.copy(cancellation = CancellationSignal { cancelled.get() }))
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            cancelled.set(true)
            assertEquals(InferenceResult.Failure(InferenceFailure.CANCELLED), task.get(2, TimeUnit.SECONDS))
            runtime.close()
            assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE), runtime.chat(ChatRequest("hello"), control))
        } finally { release.countDown(); runtime.close(); executor.shutdownNow() }
    }

    @Test fun optInProviderUsesOnlyQuestionAndNeverFallsBackOnFailure() = runBlocking {
        var providers = 0
        val fallback = ChatbotProvider { providers++; ChatResponse("default") }
        for (success in listOf(true, false)) {
            LocalInferenceRuntime(configuration, router(), LocalChatClient { request, _ ->
                assertEquals("question", request.prompt)
                if (success) InferenceResult.Success("local") else InferenceResult.Failure(InferenceFailure.UNAVAILABLE)
            }).use { runtime ->
                val response = SmartChatbotProvider(fallback, fallback, runtime).askTutor(
                    ChatContext("question", "app", applicationStateSummary = "not sent", includeVisualContext = true))
                assertEquals(if (success) "local-text" else "local-unavailable", response.providerModel)
                assertEquals(null, response.targetControl)
                assertEquals(null, response.suggestedAction)
            }
        }
        assertEquals(0, providers)
        LocalInferenceRuntime(configuration.copy(enabled = false), router(), LocalChatClient { _, _ -> error("disabled") }).use {
            assertEquals("default", SmartChatbotProvider(fallback, fallback, it).askTutor(ChatContext("q", "app")).replyText)
        }
        assertEquals(1, providers)
        assertEquals("default", SmartChatbotProvider(fallback, fallback).askTutor(ChatContext("q", "app")).replyText)
        assertEquals(2, providers)
    }

    @Test fun coroutineCancellationDoesNotBecomeFallbackGuidance() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var fallbackCalls = 0
        val fallback = ChatbotProvider { fallbackCalls++; ChatResponse("must not run") }
        LocalInferenceRuntime(configuration, router(), LocalChatClient { _, _ ->
            entered.countDown()
            release.await()
            InferenceResult.Success("late")
        }).use { runtime ->
            try {
                val task = async(Dispatchers.Default) {
                    SmartChatbotProvider(fallback, fallback, runtime).askTutor(ChatContext("q", "app"))
                }
                assertTrue(entered.await(2, TimeUnit.SECONDS))
                withTimeout(2_000) { task.cancelAndJoin() }
                assertTrue(task.isCancelled)
                assertEquals(0, fallbackCalls)
            } finally { release.countDown() }
        }
    }

    @Test fun exceptionDiagnosticsAreFixed() {
        LocalInferenceRuntime(configuration, router(), LocalChatClient { _, _ -> error("private prompt") }).use {
            assertEquals(InferenceResult.Failure(InferenceFailure.UNAVAILABLE), it.chat(ChatRequest("q"), control))
        }
    }
}
