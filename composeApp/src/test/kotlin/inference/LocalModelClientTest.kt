package inference

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LocalModelClientTest {
    private val configuration = LocalModelConfiguration(
        LocalTarget.Process("approved-llama"), "approved-model", enabled = true
    )
    private val control = ExecutionControl(InferenceBudget(maxMemoryBytes = 1024))

    private class Probes {
        val checks = mutableListOf<ReadinessCheck>()
        val capabilities = mutableListOf<ModelCapability>()
        val readiness = mutableMapOf<ReadinessCheck, ProbeStatus>()
        val support = mutableMapOf<ModelCapability, ProbeStatus>()
        var onCapability: ((ModelCapability) -> Unit)? = null
        fun detector() = ModelCapabilityDetector(
            ReadinessProbe { _, check, _ ->
                checks += check
                readiness[check] ?: ProbeStatus.SUPPORTED
            },
            CapabilityProbe { _, capability, _ ->
                capabilities += capability
                onCapability?.invoke(capability)
                support[capability] ?: ProbeStatus.SUPPORTED
            }
        )
    }

    @Test fun disabledByDefaultDoesNotProbe() {
        val probes = Probes()
        val result = InferenceRouter(probes.detector()).route(
            InferenceOperation.CHAT, LocalModelConfiguration(), control
        )
        assertIs<InferenceRoute.Unavailable>(result)
        assertTrue(probes.checks.isEmpty())
        assertTrue(probes.capabilities.isEmpty())
    }

    @Test fun unknownModelAndUnpinnedDestinationsNeverReachProbes() {
        val targets = listOf<LocalTarget?>(
            null, LocalTarget.Process(""), LocalTarget.PinnedLoopback("example.com", 8080),
            LocalTarget.PinnedLoopback("localhost", 8080),
            LocalTarget.PinnedLoopback("127.0.0.1.evil", 8080),
            LocalTarget.PinnedLoopback("127.0.0.1", 0)
        )
        for (target in targets) {
            val probes = Probes()
            val result = probes.detector().detect(configuration.copy(target = target), control)
            assertEquals(ProbeStatus.UNKNOWN, result.readiness)
            assertTrue(probes.checks.isEmpty())
        }
        val probes = Probes()
        assertEquals(ProbeStatus.UNKNOWN,
            probes.detector().detect(configuration.copy(modelId = null), control).readiness)
        assertTrue(probes.checks.isEmpty())
    }

    @Test fun numericLoopbackStillRequiresAllSafetyChecks() {
        for (host in listOf("127.0.0.1", "::1")) {
            val probes = Probes()
            val result = probes.detector().detect(
                configuration.copy(target = LocalTarget.PinnedLoopback(host, 8080)), control
            )
            assertTrue(result.supports(ModelCapability.TEXT))
            assertEquals(ReadinessCheck.values().toList(), probes.checks)
        }
    }

    @Test fun missingWeightsUnavailableServiceAndUnknownSafetyFailClosed() {
        for (check in ReadinessCheck.values()) {
            for (status in ProbeStatus.values().filter { it != ProbeStatus.SUPPORTED }) {
                val probes = Probes().apply { readiness[check] = status }
                val result = probes.detector().detect(configuration, control)
                assertEquals(status, result.readiness)
                assertFalse(result.supports(ModelCapability.TEXT))
                assertTrue(probes.capabilities.isEmpty())
            }
        }
    }

    @Test fun allCapabilitiesAreProbedSeparatelyWithoutImplication() {
        val probes = Probes().apply {
            support[ModelCapability.TEXT] = ProbeStatus.UNSUPPORTED
            support[ModelCapability.JSON] = ProbeStatus.UNKNOWN
            support[ModelCapability.VISION] = ProbeStatus.TIMED_OUT
        }
        val result = probes.detector().detect(configuration, control)
        assertEquals(ModelCapability.values().toList(), probes.capabilities)
        assertFalse(result.supports(ModelCapability.TEXT))
        assertFalse(result.supports(ModelCapability.JSON))
        assertFalse(result.supports(ModelCapability.VISION))
        assertTrue(result.supports(ModelCapability.GROUNDING))
    }

    @Test fun planningNeedsTextAndJsonButChatDoesNotNeedJson() {
        val probes = Probes().apply { support[ModelCapability.JSON] = ProbeStatus.UNSUPPORTED }
        val router = InferenceRouter(probes.detector())
        assertIs<InferenceRoute.Local>(router.route(InferenceOperation.CHAT, configuration, control))
        assertEquals(InferenceRoute.Unavailable(InferenceOperation.PLAN, ProbeStatus.UNSUPPORTED),
            router.route(InferenceOperation.PLAN, configuration, control))
        probes.support[ModelCapability.JSON] = ProbeStatus.SUPPORTED
        probes.support[ModelCapability.TEXT] = ProbeStatus.UNKNOWN
        assertIs<InferenceRoute.Unavailable>(router.route(InferenceOperation.PLAN, configuration, control))
    }

    @Test fun visionAndGroundingDoNotSubstituteForOneAnother() {
        for ((missing, operation, independent) in listOf(
            Triple(ModelCapability.VISION, InferenceOperation.ANALYZE_IMAGE, InferenceOperation.LOCATE),
            Triple(ModelCapability.GROUNDING, InferenceOperation.LOCATE, InferenceOperation.ANALYZE_IMAGE)
        )) {
            val probes = Probes().apply { support[missing] = ProbeStatus.UNKNOWN }
            val router = InferenceRouter(probes.detector())
            assertIs<InferenceRoute.Unavailable>(router.route(operation, configuration, control))
            assertIs<InferenceRoute.Local>(router.route(independent, configuration, control))
        }
    }

    @Test fun capabilityTimeoutDoesNotDisableUnrelatedChat() {
        val probes = Probes().apply { support[ModelCapability.VISION] = ProbeStatus.TIMED_OUT }
        val router = InferenceRouter(probes.detector())
        assertEquals(InferenceRoute.Unavailable(InferenceOperation.ANALYZE_IMAGE, ProbeStatus.TIMED_OUT),
            router.route(InferenceOperation.ANALYZE_IMAGE, configuration, control))
        assertIs<InferenceRoute.Local>(router.route(InferenceOperation.CHAT, configuration, control))
    }

    @Test fun probeExceptionFailsClosedWithoutLeakingMessage() {
        val detector = ModelCapabilityDetector(
            ReadinessProbe { _, _, _ -> error("private path or provider payload") },
            CapabilityProbe { _, _, _ -> error("must not run") }
        )
        assertEquals(InferenceRoute.Unavailable(InferenceOperation.CHAT, ProbeStatus.FAILED),
            InferenceRouter(detector).route(InferenceOperation.CHAT, configuration, control))
    }

    @Test fun cancellationBeforeDetectionRunsNoProbe() {
        val probes = Probes()
        val cancelled = control.copy(cancellation = CancellationSignal { true })
        assertIs<InferenceRoute.Cancelled>(
            InferenceRouter(probes.detector()).route(InferenceOperation.PLAN, configuration, cancelled))
        assertTrue(probes.checks.isEmpty())
    }

    @Test fun cancellationDuringProbeDiscardsPartialSuccess() {
        var cancelled = false
        val probes = Probes().apply { onCapability = { cancelled = true } }
        val result = InferenceRouter(probes.detector()).route(
            InferenceOperation.CHAT, configuration,
            control.copy(cancellation = CancellationSignal { cancelled })
        )
        assertIs<InferenceRoute.Cancelled>(result)
        assertEquals(listOf(ModelCapability.TEXT), probes.capabilities)
    }

    @Test fun cancellationExceptionIsNotGenericFailure() {
        val probes = Probes().apply {
            onCapability = { throw java.util.concurrent.CancellationException() }
        }
        assertIs<InferenceRoute.Cancelled>(
            InferenceRouter(probes.detector()).route(InferenceOperation.CHAT, configuration, control))
    }

    @Test fun allSupportedRoutesAndFreshProbes() {
        val probes = Probes()
        val router = InferenceRouter(probes.detector())
        for (operation in InferenceOperation.values()) {
            assertEquals(InferenceRoute.Local(operation), router.route(operation, configuration, control))
        }
        probes.readiness[ReadinessCheck.RUNTIME_AVAILABLE] = ProbeStatus.UNSUPPORTED
        assertIs<InferenceRoute.Unavailable>(router.route(InferenceOperation.CHAT, configuration, control))
    }

    @Test fun contractsUseOwnedImagesAndValidatedBounds() {
        val bytes = byteArrayOf(1, 2)
        val image = LocalImage(bytes)
        bytes[0] = 9
        val copy = image.copyBytes()
        assertEquals(1.toByte(), copy[0])
        copy[0] = 8
        assertEquals(1.toByte(), image.copyBytes()[0])
        assertFailsWith<IllegalArgumentException> { LocalImage(byteArrayOf()) }
        assertFailsWith<IllegalArgumentException> { GroundingPoint(Double.NaN, 0.0) }
        assertFailsWith<IllegalArgumentException> { GroundingPoint(1.1, 0.0) }
        assertFailsWith<IllegalArgumentException> { InferenceBudget(0, 1024) }
        assertFailsWith<IllegalArgumentException> { InferenceBudget(100, 0) }
    }
}
