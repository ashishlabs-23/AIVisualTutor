package privacy

import java.awt.image.BufferedImage
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.abs

/** Immutable half-open bounds; never use mutable AWT rectangles as retained evidence. */
data class RedactionBox(val left: Double, val top: Double, val width: Double, val height: Double)
enum class RedactionCoordinateSpace { CROP_PIXELS, DESKTOP_UNITS, UNKNOWN }
enum class RedactionOcrStatus { SUCCESS, FAILED, UNAVAILABLE, UNKNOWN }

data class RedactionPixelBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * Explicit single-affine-transform contract. For desktop units, captureBounds uses the SAME
 * physical or logical desktop units as the regions; scaleX/Y are raster pixels per such unit.
 * Negative monitor origins are valid. Mixed-DPI captures spanning transforms are NOT supported;
 * split them upstream or reject them. No coordinate-space guessing or silent clipping of evidence.
 */
data class RedactionCoordinateMapper(
    val space: RedactionCoordinateSpace,
    val captureBounds: RedactionBox,
    val pixelWidth: Int,
    val pixelHeight: Int,
    val scaleX: Double,
    val scaleY: Double,
    val confirmed: Boolean = false
) {
    fun isValid(): Boolean {
        if (!confirmed || space == RedactionCoordinateSpace.UNKNOWN || pixelWidth <= 0 || pixelHeight <= 0) return false
        if (!validBox(captureBounds) || !scaleX.isFinite() || !scaleY.isFinite() || scaleX <= 0 || scaleY <= 0) return false
        if (space == RedactionCoordinateSpace.CROP_PIXELS &&
            (captureBounds.left != 0.0 || captureBounds.top != 0.0 || scaleX != 1.0 || scaleY != 1.0)) return false
        return abs(captureBounds.width * scaleX - pixelWidth) <= 1e-7 &&
            abs(captureBounds.height * scaleY - pixelHeight) <= 1e-7
    }

    /** Rounds outward to fully cover fractional edge pixels. Invalid/out-of-bounds means null. */
    fun map(box: RedactionBox): RedactionPixelBox? {
        if (!isValid() || !validBox(box)) return null
        val right = box.left + box.width
        val bottom = box.top + box.height
        if (box.left < captureBounds.left || box.top < captureBounds.top ||
            right > captureBounds.left + captureBounds.width || bottom > captureBounds.top + captureBounds.height) return null
        val x1 = (box.left - captureBounds.left) * scaleX
        val y1 = (box.top - captureBounds.top) * scaleY
        val x2 = (right - captureBounds.left) * scaleX
        val y2 = (bottom - captureBounds.top) * scaleY
        if (listOf(x1, y1, x2, y2).any { !it.isFinite() } ||
            x1 < 0 || y1 < 0 || x2 > pixelWidth || y2 > pixelHeight) return null
        val result = RedactionPixelBox(floor(x1).toInt(), floor(y1).toInt(), ceil(x2).toInt(), ceil(y2).toInt())
        return result.takeIf { it.right > it.left && it.bottom > it.top }
    }

    companion object {
        fun cropPixels(width: Int, height: Int) = RedactionCoordinateMapper(
            RedactionCoordinateSpace.CROP_PIXELS, RedactionBox(0.0, 0.0, width.toDouble(), height.toDouble()),
            width, height, 1.0, 1.0, confirmed = true
        )

        private fun validBox(box: RedactionBox): Boolean =
            listOf(box.left, box.top, box.width, box.height, box.left + box.width, box.top + box.height).all { it.isFinite() } &&
                box.width > 0 && box.height > 0 && box.left + box.width > box.left && box.top + box.height > box.top
    }
}

/**
 * One COMPLETE line/field, not a guessed word-only value box. Upstream must include the whole
 * protected field, including values without text. User exclusions may have empty text and a tag.
 */
data class RedactionRegion(
    val text: String,
    val bounds: RedactionBox?,
    val tags: Set<SensitiveTextKind> = emptySet(),
    val confidence: Double? = null,
    val coordinatesConfirmed: Boolean = false
) {
    override fun toString() = "RedactionRegion(text=<omitted>, tagged=${tags.isNotEmpty()})"
}

/**
 * Caller attests provenance and coverage for the exact frame. Existing OCR/UIA results alone
 * cannot make this attestation. Defaults reject. OCR failure cannot be overridden by UIA tags.
 * fullText must match the ordered regions modulo whitespace; omitted text is rejected.
 */
data class ScreenshotRedactionEvidence(
    val frameId: String,
    val pixelWidth: Int,
    val pixelHeight: Int,
    val ocrStatus: RedactionOcrStatus = RedactionOcrStatus.UNKNOWN,
    val completeCoverage: Boolean = false,
    val fullText: String = "",
    val regions: List<RedactionRegion> = emptyList()
) {
    override fun toString() = "ScreenshotRedactionEvidence(status=$ocrStatus, complete=$completeCoverage, regions=${regions.size})"
}

enum class ScreenshotRedactionFailure {
    FRAME_MISMATCH, OCR_NOT_SUCCESSFUL, INCOMPLETE_EVIDENCE, UNCERTAIN_EVIDENCE, INVALID_COORDINATES
}

sealed interface ScreenshotRedactionResult {
    data class Rejected(val reason: ScreenshotRedactionFailure) : ScreenshotRedactionResult

    /** In-memory masked raster only: NOT export permission, encoded bytes, consent or approval. */
    class Redacted internal constructor(
        private val raster: BufferedImage,
        val sanitizedText: String,
        val maskedRegionCount: Int
    ) : ScreenshotRedactionResult {
        /** Independent copy, so previews cannot modify this snapshot or the source. */
        fun image(): BufferedImage = copyRaster(raster)
        override fun toString() = "Redacted(width=${raster.width}, height=${raster.height}, maskedRegions=$maskedRegionCount)"
    }
}

/**
 * Pure in-memory, deterministic B3 primitive: no OCR invocation, files, encoding, logging,
 * networking, preview integration or outbound approval. Source raster and evidence are not mutated.
 * Callers must not concurrently mutate input pixels/evidence while redact runs.
 * Heuristic misses (names, unlabeled secrets, imagery, OCR omissions) remain possible even when
 * coverage is asserted. Never promote this result directly into an ApprovedPayload.
 */
class ScreenshotRedactor {
    private val classifier = SensitiveTextClassifier()
    private val sanitizer = ContextSanitizer(classifier)

    fun redact(
        source: BufferedImage,
        frameId: String,
        evidence: ScreenshotRedactionEvidence,
        mapper: RedactionCoordinateMapper
    ): ScreenshotRedactionResult {
        fun reject(reason: ScreenshotRedactionFailure) = ScreenshotRedactionResult.Rejected(reason)
        if (frameId.isBlank() || evidence.frameId != frameId || evidence.pixelWidth != source.width ||
            evidence.pixelHeight != source.height || mapper.pixelWidth != source.width || mapper.pixelHeight != source.height)
            return reject(ScreenshotRedactionFailure.FRAME_MISMATCH)
        if (evidence.ocrStatus != RedactionOcrStatus.SUCCESS) return reject(ScreenshotRedactionFailure.OCR_NOT_SUCCESSFUL)
        if (!evidence.completeCoverage) return reject(ScreenshotRedactionFailure.INCOMPLETE_EVIDENCE)
        val regions = evidence.regions.toList()
        fun normalized(text: String) = text.trim().replace(Regex("\\s+"), " ")
        if (normalized(evidence.fullText) != normalized(regions.joinToString(" ") { it.text }))
            return reject(ScreenshotRedactionFailure.INCOMPLETE_EVIDENCE)
        if (regions.any { !it.coordinatesConfirmed || it.confidence == null || !it.confidence.isFinite() ||
                it.confidence !in MIN_CONFIDENCE..1.0 || (it.text.isBlank() && it.tags.isEmpty()) })
            return reject(ScreenshotRedactionFailure.UNCERTAIN_EVIDENCE)
        if (!mapper.isValid()) return reject(ScreenshotRedactionFailure.INVALID_COORDINATES)
        val mapped = regions.map { region ->
            region.bounds?.let(mapper::map) ?: return reject(ScreenshotRedactionFailure.INVALID_COORDINATES)
        }
        // Join all tokens BEFORE classification; if any indicator appears, mask all text regions.
        // This intentionally sacrifices utility to avoid leaking split label/value or email boxes.
        val combinedSensitive = classifier.classify(regions.joinToString(" ") { it.text }).isNotEmpty()
        val maskIndices = regions.indices.filter { combinedSensitive || regions[it].tags.isNotEmpty() }
        val raster = copyRaster(source)
        for (index in maskIndices) {
            val box = mapped[index]
            // One raster-pixel safety margin; only this added margin may clip to image edges.
            val left = (box.left - 1).coerceAtLeast(0)
            val top = (box.top - 1).coerceAtLeast(0)
            val right = if (box.right < raster.width) box.right + 1 else raster.width
            val bottom = if (box.bottom < raster.height) box.bottom + 1 else raster.height
            for (y in top until bottom) for (x in left until right) raster.setRGB(x, y, OPAQUE_BLACK)
        }
        val text = if (maskIndices.isNotEmpty()) ContextSanitizer.REDACTED else sanitizer.sanitize(evidence.fullText)
        return ScreenshotRedactionResult.Redacted(raster, text, maskIndices.size)
    }

    companion object {
        const val MIN_CONFIDENCE = 0.95
        const val OPAQUE_BLACK: Int = -0x1000000
    }
}

/** Fresh raster has no source properties/metadata, shared subimage buffers or hidden alpha RGB. */
private fun copyRaster(source: BufferedImage): BufferedImage {
    val result = BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_RGB)
    for (y in 0 until source.height) for (x in 0 until source.width) {
        val pixel = source.getRGB(x, y)
        val alpha = pixel ushr 24
        // Flatten transparent pixels onto white without retaining invisible source color channels.
        fun channel(shift: Int): Int = (((pixel ushr shift) and 255) * alpha + 255 * (255 - alpha) + 127) / 255
        result.setRGB(x, y, (channel(16) shl 16) or (channel(8) shl 8) or channel(0))
    }
    return result
}
