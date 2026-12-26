package adapter.excel

import context.TargetLocalizationSource
import context.TargetPositionResult
import context.TargetProjectionStrategy
import kotlinx.coroutines.CancellationException
import models.HighlightRegion
import models.TutorStep
import java.awt.Rectangle

/** Projects explicit cell targets, using fresh evidence in the originally bound document.
 * Missing/stale evidence suppresses fallback highlights for these steps; unrelated steps fall through.
 */
class ExcelProjectionStrategy(
    private val bound: ExcelSnapshot,
    private val reader: ExcelReader
) : TargetProjectionStrategy {
    override fun identifyTargetObject(step: TutorStep): String? {
        val target = step.expectedState?.targetName ?: step.targetControlName ?: return null
        return ExcelCellTarget.parse(target.removePrefix("Cell ").removePrefix("cell "))?.address
    }

    override suspend fun project(step: TutorStep): TargetPositionResult? {
        val target = ExcelCellTarget.parse(identifyTargetObject(step)) ?: return null
        val current = try {
            reader.read(bound.windowId, target)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val bounds = current?.bounds?.let(::Rectangle)
        val reliable = current != null && current.target == target && bound.sameDocument(current) &&
            !current.selection.isNullOrBlank() && bounds != null && bounds.width > 0 && bounds.height > 0 &&
            bounds.x.toLong() + bounds.width <= Int.MAX_VALUE && bounds.y.toLong() + bounds.height <= Int.MAX_VALUE
        // Projection is guidance, not completion verification: a different current cell or an unfinished
        // formula must not prevent locating the target. FormulaVerifier owns that separate decision.
        return if (reliable) {
            TargetPositionResult(
                region = HighlightRegion(bounds.x.toFloat(), bounds.y.toFloat(), bounds.width.toFloat(),
                    bounds.height.toFloat(), isScreenCoordinates = true),
                source = TargetLocalizationSource.TARGET_PROJECTION,
                confidence = 0.99,
                isSemanticallyVerified = true,
                candidateName = target.address,
                boundsInScreenCoordinates = bounds
            )
        } else {
            TargetPositionResult(
                region = null,
                source = TargetLocalizationSource.TARGET_PROJECTION,
                confidence = 0.0,
                isSemanticallyVerified = false,
                candidateName = target.address,
                diagnostic = "Bound Excel target or visible cell geometry is unavailable."
            )
        }
    }
}
