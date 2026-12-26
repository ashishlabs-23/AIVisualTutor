package adapter.excel

import context.VerificationStatus
import java.awt.Rectangle

/** A single coherent read. [workbook] is the saved workbook's full path, never its display name.
 * [sheet] is its worksheet name; [sheetIdentity] is the worksheet's COM CodeName.
 * [formula] and optional physical-screen-pixel [bounds] always refer to B1, not the active cell.
 * Null selection/formula/bounds mean unavailable evidence, not an empty or successful result.
 */
data class ExcelSnapshot(
    val windowId: String,
    val workbook: String,
    val sheet: String,
    val selection: String?,
    val formula: String?,
    val bounds: Rectangle? = null,
    val sheetIdentity: String = sheet
)

interface ExcelReader {
    suspend fun read(windowId: String): ExcelSnapshot?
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

internal fun isB1Selection(selection: String?): Boolean = selection == "B1" || selection == "\$B\$1"

/** Exact Stage A4 goal, intentionally not a general-purpose formula evaluator or normalizer. */
object FormulaVerifier {
    fun verify(bound: ExcelSnapshot, current: ExcelSnapshot?): VerificationStatus {
        if (current == null || !bound.hasIdentity() || !current.hasIdentity()) return VerificationStatus.UNCERTAIN
        if (!bound.sameDocument(current)) return VerificationStatus.FAILURE
        if (current.selection.isNullOrBlank() || current.formula == null) return VerificationStatus.UNCERTAIN
        return if (isB1Selection(current.selection) && current.formula == "=SUM(A1:A3)") {
            VerificationStatus.SUCCESS
        } else {
            VerificationStatus.FAILURE
        }
    }
}
