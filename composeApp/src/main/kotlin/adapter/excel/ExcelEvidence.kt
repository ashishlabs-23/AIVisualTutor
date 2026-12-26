package adapter.excel

import context.VerificationStatus
import java.awt.Rectangle
import java.util.Locale

/** A single unqualified A1 cell, bounded by Excel's worksheet limits. No raw input reaches COM. */
class ExcelCellTarget private constructor(val address: String, val column: Int, val row: Int) {
    override fun equals(other: Any?) = other is ExcelCellTarget && address == other.address
    override fun hashCode() = address.hashCode()
    override fun toString() = address

    companion object {
        val B1 = requireNotNull(parse("B1"))

        fun parse(value: String?): ExcelCellTarget? {
            if (value == null || value.length !in 2..12) return null
            val match = Regex("\\$?([A-Za-z]{1,3})\\$?([1-9][0-9]{0,6})").matchEntire(value) ?: return null
            val letters = match.groupValues[1].uppercase(Locale.ROOT)
            val column = letters.fold(0) { total, letter -> total * 26 + (letter - 'A' + 1) }
            val row = match.groupValues[2].toIntOrNull() ?: return null
            if (column !in 1..16_384 || row !in 1..1_048_576) return null
            return ExcelCellTarget("$letters$row", column, row)
        }
    }
}

/** A single coherent read. [workbook] is the saved workbook's full path, never its display name.
 * [sheet] is its worksheet name; [sheetIdentity] is the worksheet's COM CodeName.
 * [formula] and optional physical-screen-pixel [bounds] refer to [target], not the active cell.
 * Null selection/formula/bounds mean unavailable evidence, not an empty or successful result.
 */
data class ExcelSnapshot(
    val windowId: String,
    val workbook: String,
    val sheet: String,
    val selection: String?,
    val formula: String?,
    val bounds: Rectangle? = null,
    val sheetIdentity: String = sheet,
    val target: ExcelCellTarget = ExcelCellTarget.B1
)

interface ExcelReader {
    suspend fun read(windowId: String, target: ExcelCellTarget = ExcelCellTarget.B1): ExcelSnapshot?
}

internal fun validExcelWindowId(value: String): Boolean {
    val parts = value.split(':')
    if (parts.size != 2) return false
    val pid = parts[0].toLongOrNull() ?: return false
    val hwnd = parts[1].toLongOrNull() ?: return false
    return pid in 1..0xffffffffL && hwnd > 0 && value == "$pid:$hwnd"
}

internal fun ExcelSnapshot.hasIdentity(): Boolean =
    validExcelWindowId(windowId) && workbook.isNotBlank() &&
        // Unsaved workbooks cannot be bound by a document full path.
        (Regex("^[A-Za-z]:[\\\\/].+").matches(workbook) || workbook.startsWith("\\\\")) &&
        sheet.isNotBlank() && sheetIdentity.isNotBlank()

internal fun ExcelSnapshot.sameDocument(other: ExcelSnapshot): Boolean =
    hasIdentity() && other.hasIdentity() && windowId == other.windowId &&
        workbook == other.workbook && sheet == other.sheet && sheetIdentity == other.sheetIdentity

/** Exact matching, intentionally not a general-purpose formula evaluator or normalizer. */
object FormulaVerifier {
    fun verify(bound: ExcelSnapshot, current: ExcelSnapshot?, target: ExcelCellTarget = ExcelCellTarget.B1,
               expectedFormula: String = "=SUM(A1:A3)"): VerificationStatus {
        if (current == null || !bound.hasIdentity() || !current.hasIdentity()) return VerificationStatus.UNCERTAIN
        if (!bound.sameDocument(current) || current.target != target) return VerificationStatus.FAILURE
        if (current.selection.isNullOrBlank() || current.formula == null) return VerificationStatus.UNCERTAIN
        return if (ExcelCellTarget.parse(current.selection) == target && current.formula == expectedFormula) {
            VerificationStatus.SUCCESS
        } else {
            VerificationStatus.FAILURE
        }
    }
}
