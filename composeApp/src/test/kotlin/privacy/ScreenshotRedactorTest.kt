package privacy

import java.awt.image.BufferedImage
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/** All pixels, text, identifiers and credentials in these tests are synthetic. No file/network IO. */
class ScreenshotRedactorTest {
    private val redactor = ScreenshotRedactor()
    private val white = -1
    private val black = ScreenshotRedactor.OPAQUE_BLACK
    private val box = RedactionBox(4.0, 5.0, 7.0, 3.0)

    @Test
    fun classifiesSensitiveLabelsAndValuesConservatively() {
        val classifier = SensitiveTextClassifier()
        val examples = mapOf(
            SensitiveTextKind.EMAIL to listOf("synthetic@example.invalid", "synthetic @ example.invalid"),
            SensitiveTextKind.PASSWORD to listOf("PASSWORD: synthetic", "passphrase", "pwd=synthetic", "PIN"),
            SensitiveTextKind.ACCOUNT to listOf("account", "acct: synthetic", "IBAN", "routing", "1234 5678 9012"),
            SensitiveTextKind.KEY to listOf("api_key: synthetic", "API\nkey: synthetic", "private key", "key: synthetic",
                "Bearer synthetic", "token", "sk-SYNTHETIC_ONLY", "AKIASYNTHETIC12345678", "ghp_SYNTHETIC_ONLY",
                "-----BEGIN PRIVATE KEY-----\nSYNTHETIC\n-----END PRIVATE KEY-----",
                "SyntheticOpaqueValue123456789000")
        )
        examples.forEach { (kind, texts) -> texts.forEach { assertTrue(kind in classifier.classify(it), "missing $kind") } }
        assertTrue(classifier.classify("Rotate the cube and choose a blue material").isEmpty())
    }

    @Test
    fun sanitizerRemovesWholeFieldsIncludingMultilineAndTaggedUnlabeledValues() {
        val sanitizer = ContextSanitizer()
        for (text in listOf("Password\nSYNTHETIC_CANARY", "email: synthetic@example.invalid",
            "account\nSYNTHETIC_CANARY", "-----BEGIN PRIVATE KEY-----\nSYNTHETIC_CANARY\n-----END PRIVATE KEY-----")) {
            assertEquals(ContextSanitizer.REDACTED, sanitizer.sanitize(text))
        }
        assertEquals(ContextSanitizer.REDACTED, sanitizer.sanitize("unlabeled synthetic", setOf(SensitiveTextKind.USER_MARKED)))
        assertEquals("Move cube", sanitizer.sanitize("Move cube"))
        assertEquals("", sanitizer.sanitize(""))
    }

    @Test
    fun allowlistedContextIsSanitizedWithoutChangingInput() {
        val fields = listOf(
            ContextText(SanitizedContextField.GOAL, "Move cube"),
            ContextText(SanitizedContextField.CHAT_MESSAGE, "password: SYNTHETIC_CANARY"),
            ContextText(SanitizedContextField.WINDOW_TITLE, "synthetic@example.invalid"),
            ContextText(SanitizedContextField.STEP_TITLE, "unlabeled synthetic", setOf(SensitiveTextKind.ACCOUNT))
        )
        val original = fields.toList()
        val result = ContextSanitizer().sanitize(fields)
        assertEquals(fields.map { it.field }, result.map { it.field })
        assertEquals(listOf("Move cube", "[REDACTED]", "[REDACTED]", "[REDACTED]"), result.map { it.text })
        assertEquals(original, fields)
        assertFalse(fields[1].toString().contains("SYNTHETIC_CANARY"))
    }

    @Test
    fun everyTaggedCategoryIsFullyOpaqueWithoutAVisibleLabel() {
        for (kind in SensitiveTextKind.entries) {
            val result = success(listOf(region("unlabeled synthetic", tags = setOf(kind))))
            val image = result.image()
            for (y in 5 until 8) for (x in 4 until 11) assertEquals(black, image.getRGB(x, y))
            assertEquals(black, image.getRGB(3, 4)) // safety margin
            assertEquals(white, image.getRGB(0, 0))
            assertEquals(1, result.maskedRegionCount)
            assertEquals(ContextSanitizer.REDACTED, result.sanitizedText)
        }
    }

    @Test
    fun syntheticEmailPasswordAccountAndKeyAreAutomaticallyCovered() {
        for (text in listOf("synthetic@example.invalid", "password: synthetic", "account: synthetic", "key: synthetic")) {
            val result = success(listOf(region(text)))
            assertEquals(black, result.image().getRGB(4, 5))
            assertEquals(ContextSanitizer.REDACTED, result.sanitizedText)
        }
    }

    @Test
    fun splitLabelsValuesAndEmailsMaskAllAssociatedBoxes() {
        for (tokens in listOf(listOf("API", "key", "SYNTHETIC_CANARY"), listOf("Password", "SYNTHETIC_CANARY"),
            listOf("synthetic", "@", "example.invalid"), listOf("Account", "SYNTHETIC_CANARY"))) {
            val regions = tokens.mapIndexed { index, token -> region(token, RedactionBox(2.0 + index * 9, 3.0, 6.0, 4.0)) }
            val result = success(regions)
            assertEquals(regions.size, result.maskedRegionCount)
            regions.forEach { assertEquals(black, result.image().getRGB(it.bounds!!.left.toInt(), 3)) }
            assertFalse(result.sanitizedText.contains("SYNTHETIC_CANARY"))
        }
    }

    @Test
    fun negativeOriginsAndMultipleIndependentScalesCoverEveryExpectedPixel() {
        for (originX in listOf(-1920.0, 0.0, 1280.0)) for (originY in listOf(-1080.0, 0.0)) {
            for (scaleX in listOf(0.5, 1.0, 1.25, 1.5, 2.0)) for (scaleY in listOf(1.0, 1.5, 2.0)) {
                val width = (40 * scaleX).toInt()
                val height = (20 * scaleY).toInt()
                val mapper = RedactionCoordinateMapper(RedactionCoordinateSpace.DESKTOP_UNITS,
                    RedactionBox(originX, originY, 40.0, 20.0), width, height, scaleX, scaleY, true)
                val r = region("synthetic", RedactionBox(originX + 3.2, originY + 2.4, 8.6, 5.7), setOf(SensitiveTextKind.PASSWORD))
                val result = accepted(redactor.redact(image(width, height), "synthetic-frame", evidence(listOf(r), width, height), mapper))
                val output = result.image()
                for (y in floor(2.4 * scaleY).toInt() until ceil(8.1 * scaleY).toInt()) {
                    for (x in floor(3.2 * scaleX).toInt() until ceil(11.8 * scaleX).toInt()) assertEquals(black, output.getRGB(x, y))
                }
                assertEquals(white, output.getRGB(width - 1, height - 1))
            }
        }
    }

    @Test
    fun mapperRoundsOutwardInsteadOfRoundingWidths() {
        val mapped = RedactionCoordinateMapper.cropPixels(40, 20).map(RedactionBox(1.9, 2.9, 0.2, 0.2))
        assertEquals(RedactionPixelBox(1, 2, 3, 4), mapped)
    }

    @Test
    fun exactImageEdgesAndOverlappingBoxesAreCovered() {
        val regions = listOf(
            region("", RedactionBox(0.0, 0.0, 40.0, 20.0), setOf(SensitiveTextKind.USER_MARKED)),
            region("", box, setOf(SensitiveTextKind.PASSWORD))
        )
        val result = success(regions)
        val output = result.image()
        for (y in 0 until 20) for (x in 0 until 40) assertEquals(black, output.getRGB(x, y))
        assertEquals(2, result.maskedRegionCount)
    }

    @Test
    fun outOfBoundsBoxesRejectRatherThanClampEvenWhenTextIsBenign() {
        for (bad in listOf(RedactionBox(-0.01, 0.0, 2.0, 2.0), RedactionBox(0.0, -1.0, 2.0, 2.0),
            RedactionBox(39.0, 0.0, 1.01, 2.0), RedactionBox(0.0, 19.0, 2.0, 1.01),
            RedactionBox(40.0, 0.0, 1.0, 1.0))) {
            rejected(evidence(listOf(region("Move", bad))), ScreenshotRedactionFailure.INVALID_COORDINATES)
        }
    }

    @Test
    fun missingDegenerateNonfiniteAndOverflowCoordinatesReject() {
        val badBoxes = listOf(null, RedactionBox(0.0, 0.0, 0.0, 1.0), RedactionBox(0.0, 0.0, -1.0, 1.0),
            RedactionBox(Double.NaN, 0.0, 1.0, 1.0), RedactionBox(0.0, Double.POSITIVE_INFINITY, 1.0, 1.0),
            RedactionBox(0.0, 0.0, Double.POSITIVE_INFINITY, 1.0), RedactionBox(Double.MAX_VALUE, 0.0, Double.MAX_VALUE, 1.0),
            RedactionBox(1e30, 0.0, 1.0, 1.0))
        badBoxes.forEach { rejected(evidence(listOf(region("Move", it))), ScreenshotRedactionFailure.INVALID_COORDINATES) }
    }

    @Test
    fun unconfirmedUnknownOrInconsistentMapperRejects() {
        val good = RedactionCoordinateMapper.cropPixels(40, 20)
        val invalid = listOf(good.copy(confirmed = false), good.copy(space = RedactionCoordinateSpace.UNKNOWN),
            good.copy(scaleX = 2.0), good.copy(scaleY = 0.0), good.copy(scaleX = -1.0),
            good.copy(scaleX = Double.NaN), good.copy(scaleY = Double.POSITIVE_INFINITY),
            good.copy(captureBounds = RedactionBox(-1.0, 0.0, 40.0, 20.0)),
            good.copy(captureBounds = RedactionBox(0.0, 0.0, 0.0, 20.0)))
        invalid.forEach { mapper ->
            assertFalse(mapper.isValid())
            assertEquals(null, mapper.map(box))
            rejected(evidence(listOf(region("Move"))), ScreenshotRedactionFailure.INVALID_COORDINATES, mapper)
        }
    }

    @Test
    fun desktopMapperRejectsBoxesOutsideNegativeOriginCapture() {
        val mapper = RedactionCoordinateMapper(RedactionCoordinateSpace.DESKTOP_UNITS,
            RedactionBox(-40.0, -20.0, 40.0, 20.0), 40, 20, 1.0, 1.0, true)
        for (bad in listOf(RedactionBox(-41.0, -19.0, 2.0, 2.0), RedactionBox(-1.0, -2.0, 2.0, 1.0))) {
            rejected(evidence(listOf(region("password", bad))), ScreenshotRedactionFailure.INVALID_COORDINATES, mapper)
        }
    }

    @Test
    fun ocrFailureUnavailableAndUnknownCannotBeOverriddenByTaggedEvidence() {
        for (status in RedactionOcrStatus.entries.filter { it != RedactionOcrStatus.SUCCESS }) {
            rejected(evidence(listOf(region("synthetic", tags = setOf(SensitiveTextKind.USER_MARKED)))).copy(ocrStatus = status),
                ScreenshotRedactionFailure.OCR_NOT_SUCCESSFUL)
        }
        rejected(ScreenshotRedactionEvidence("synthetic-frame", 40, 20), ScreenshotRedactionFailure.OCR_NOT_SUCCESSFUL)
    }

    @Test
    fun incompleteCoverageAndMissingOrExtraTextReject() {
        val good = evidence(listOf(region("Move cube")))
        rejected(good.copy(completeCoverage = false), ScreenshotRedactionFailure.INCOMPLETE_EVIDENCE)
        rejected(good.copy(fullText = "Move cube password: SYNTHETIC_CANARY"), ScreenshotRedactionFailure.INCOMPLETE_EVIDENCE)
        rejected(good.copy(fullText = ""), ScreenshotRedactionFailure.INCOMPLETE_EVIDENCE)
        rejected(good.copy(regions = emptyList()), ScreenshotRedactionFailure.INCOMPLETE_EVIDENCE)
    }

    @Test
    fun unknownLowOrNonfiniteConfidenceAndUncertainCoordinatesReject() {
        for (confidence in listOf(null, 0.0, -1.0, 0.949, 1.01, Double.NaN, Double.POSITIVE_INFINITY)) {
            rejected(evidence(listOf(region("Move").copy(confidence = confidence))), ScreenshotRedactionFailure.UNCERTAIN_EVIDENCE)
        }
        rejected(evidence(listOf(region("Move").copy(coordinatesConfirmed = false))), ScreenshotRedactionFailure.UNCERTAIN_EVIDENCE)
        rejected(evidence(listOf(region(""))), ScreenshotRedactionFailure.UNCERTAIN_EVIDENCE)
        assertEquals(0, success(listOf(region("Move").copy(confidence = 0.95))).maskedRegionCount)
    }

    @Test
    fun frameIdentityAndAllDimensionsMustAgree() {
        val good = evidence(listOf(region("Move")))
        for (bad in listOf(good.copy(frameId = "other-synthetic-frame"), good.copy(pixelWidth = 39), good.copy(pixelHeight = 19))) {
            rejected(bad, ScreenshotRedactionFailure.FRAME_MISMATCH)
        }
        rejected(good, ScreenshotRedactionFailure.FRAME_MISMATCH, RedactionCoordinateMapper.cropPixels(41, 20))
        assertEquals(ScreenshotRedactionResult.Rejected(ScreenshotRedactionFailure.FRAME_MISMATCH),
            redactor.redact(image(), "", good, RedactionCoordinateMapper.cropPixels(40, 20)))
    }

    @Test
    fun benignAndExplicitlyCompleteBlankEvidenceProduceFreshUnmaskedRasters() {
        val benign = success(listOf(region("Move cube")))
        assertEquals("Move cube", benign.sanitizedText)
        assertEquals(0, benign.maskedRegionCount)
        assertEquals(white, benign.image().getRGB(4, 5))
        val blank = success(emptyList())
        assertEquals("", blank.sanitizedText)
        assertEquals(0, blank.maskedRegionCount)
    }

    @Test
    fun whitespaceNormalizationDoesNotLoseSensitiveValues() {
        val regions = listOf(region("Password"), region("SYNTHETIC_CANARY", RedactionBox(15.0, 5.0, 8.0, 3.0)))
        val input = evidence(regions).copy(fullText = "  Password\n\t SYNTHETIC_CANARY  ")
        val result = accepted(redactor.redact(image(), "synthetic-frame", input, RedactionCoordinateMapper.cropPixels(40, 20)))
        assertEquals(2, result.maskedRegionCount)
        assertEquals(ContextSanitizer.REDACTED, result.sanitizedText)
    }

    @Test
    fun sourceEvidenceAndReturnedSnapshotsAreIndependent() {
        val source = image()
        val regions = mutableListOf(region("password: SYNTHETIC_CANARY"))
        val input = evidence(regions)
        val original = regions.toList()
        val result = accepted(redactor.redact(source, "synthetic-frame", input, RedactionCoordinateMapper.cropPixels(40, 20)))
        assertEquals(original, regions)
        for (y in 0 until source.height) for (x in 0 until source.width) assertEquals(white, source.getRGB(x, y))
        source.setRGB(0, 0, 0xff123456.toInt())
        regions.clear()
        val first = result.image()
        first.setRGB(4, 5, white)
        val second = result.image()
        assertNotSame(first, second)
        assertEquals(black, second.getRGB(4, 5))
        assertEquals(white, second.getRGB(0, 0))
        assertFalse(result.toString().contains("SYNTHETIC_CANARY"))
        assertFalse(input.toString().contains("SYNTHETIC_CANARY"))
        assertFalse(original[0].toString().contains("SYNTHETIC_CANARY"))
    }

    @Test
    fun rejectionDoesNotMutateSourceOrLeakSensitiveDiagnostics() {
        val source = image()
        val input = evidence(listOf(region("password: SYNTHETIC_CANARY", RedactionBox(-1.0, 0.0, 4.0, 4.0))))
        val result = redactor.redact(source, "synthetic-frame", input, RedactionCoordinateMapper.cropPixels(40, 20))
        assertTrue(result is ScreenshotRedactionResult.Rejected)
        assertFalse(result.toString().contains("SYNTHETIC_CANARY"))
        for (y in 0 until 20) for (x in 0 until 40) assertEquals(white, source.getRGB(x, y))
    }

    @Test
    fun transparentPixelsLoseHiddenColorAndSourceSubimageIsNotShared() {
        val parent = BufferedImage(50, 30, BufferedImage.TYPE_INT_ARGB)
        parent.setRGB(5, 5, 0x00123456)
        parent.setRGB(6, 5, 0x80ff0000.toInt())
        val source = parent.getSubimage(5, 5, 40, 20)
        val result = accepted(redactor.redact(source, "synthetic-frame", evidence(emptyList()), RedactionCoordinateMapper.cropPixels(40, 20)))
        val output = result.image()
        assertEquals(BufferedImage.TYPE_INT_RGB, output.type)
        assertEquals(white, output.getRGB(0, 0))
        assertEquals(0xffff7f7f.toInt(), output.getRGB(1, 0))
        output.setRGB(0, 0, black)
        assertEquals(0x00123456, parent.getRGB(5, 5))
        assertEquals(white, result.image().getRGB(0, 0))
    }

    @Test
    fun resultIsDeterministicAndNotAnOutboundApproval() {
        val regions = listOf(region("key: synthetic"))
        val first = success(regions)
        val second = success(regions)
        assertEquals(first.sanitizedText, second.sanitizedText)
        assertEquals(first.maskedRegionCount, second.maskedRegionCount)
        val firstImage = first.image()
        val secondImage = second.image()
        for (y in 0 until 20) for (x in 0 until 40) assertEquals(firstImage.getRGB(x, y), secondImage.getRGB(x, y))
        // The API contains only in-memory image copies and sanitized text, no destination or file.
        assertFalse(first.toString().contains("synthetic"))
    }

    @Test
    fun protectedFieldsWithNoRecognizableTextStillRequireCompleteCertainGeometry() {
        val tagged = region("", tags = setOf(SensitiveTextKind.PASSWORD))
        rejected(evidence(listOf(tagged.copy(bounds = null))), ScreenshotRedactionFailure.INVALID_COORDINATES)
        rejected(evidence(listOf(tagged.copy(coordinatesConfirmed = false))), ScreenshotRedactionFailure.UNCERTAIN_EVIDENCE)
        rejected(evidence(listOf(tagged)).copy(completeCoverage = false), ScreenshotRedactionFailure.INCOMPLETE_EVIDENCE)
        val regions = listOf(region("Move cube"), tagged.copy(bounds = RedactionBox(20.0, 5.0, 7.0, 3.0)))
        val result = success(regions)
        assertEquals(1, result.maskedRegionCount)
        assertEquals(white, result.image().getRGB(4, 5))
        assertEquals(black, result.image().getRGB(20, 5))
        assertEquals(ContextSanitizer.REDACTED, result.sanitizedText)
    }

    @Test
    fun indexedGrayscaleAndPremultipliedSourcesProduceOpaqueBlackWithoutSourceMutation() {
        for (type in listOf(BufferedImage.TYPE_BYTE_INDEXED, BufferedImage.TYPE_BYTE_GRAY, BufferedImage.TYPE_INT_ARGB_PRE)) {
            val source = BufferedImage(40, 20, type)
            for (y in 0 until 20) for (x in 0 until 40) source.setRGB(x, y, white)
            val result = accepted(redactor.redact(source, "synthetic-frame", evidence(listOf(region("password: synthetic"))),
                RedactionCoordinateMapper.cropPixels(40, 20)))
            val output = result.image()
            assertEquals(BufferedImage.TYPE_INT_RGB, output.type)
            for (y in 5 until 8) for (x in 4 until 11) assertEquals(black, output.getRGB(x, y))
            assertEquals(white, source.getRGB(4, 5))
            assertEquals(white, output.getRGB(0, 0))
        }
    }

    private fun image(width: Int = 40, height: Int = 20): BufferedImage =
        BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).also { image ->
            for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, white)
        }

    private fun region(text: String, bounds: RedactionBox? = box, tags: Set<SensitiveTextKind> = emptySet()) =
        RedactionRegion(text, bounds, tags, confidence = 1.0, coordinatesConfirmed = true)

    private fun evidence(regions: List<RedactionRegion>, width: Int = 40, height: Int = 20) =
        ScreenshotRedactionEvidence("synthetic-frame", width, height, RedactionOcrStatus.SUCCESS, true,
            regions.joinToString(" ") { it.text }, regions)

    private fun success(regions: List<RedactionRegion>): ScreenshotRedactionResult.Redacted =
        accepted(redactor.redact(image(), "synthetic-frame", evidence(regions), RedactionCoordinateMapper.cropPixels(40, 20)))

    private fun accepted(result: ScreenshotRedactionResult): ScreenshotRedactionResult.Redacted {
        assertTrue(result is ScreenshotRedactionResult.Redacted, "Expected masked in-memory result, got $result")
        return result
    }

    private fun rejected(input: ScreenshotRedactionEvidence, reason: ScreenshotRedactionFailure,
        mapper: RedactionCoordinateMapper = RedactionCoordinateMapper.cropPixels(40, 20)) {
        assertEquals(ScreenshotRedactionResult.Rejected(reason), redactor.redact(image(), "synthetic-frame", input, mapper))
    }
}
