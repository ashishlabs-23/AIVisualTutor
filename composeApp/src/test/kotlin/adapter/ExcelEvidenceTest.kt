package adapter

import adapter.excel.ExcelProjectionStrategy
import adapter.excel.ExcelCellTarget
import adapter.excel.ExcelReader
import adapter.excel.ExcelSnapshot
import adapter.excel.FormulaVerifier
import adapter.excel.WindowsExcelReader
import context.TargetLocalizationSource
import context.VerificationStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import models.TutorStep
import java.awt.Rectangle
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExcelEvidenceTest {
    private val bound = ExcelSnapshot(
        windowId = "42:1001", workbook = "C:\\Lessons\\Totals.xlsx", sheet = "Totals",
        selection = "\$B\$1", formula = "=SUM(A1:A3)", bounds = Rectangle(-800, 150, 90, 24),
        sheetIdentity = "Sheet1"
    )

    private class FakeReader(var snapshot: ExcelSnapshot?) : ExcelReader {
        val requests = mutableListOf<String>()
        val targets = mutableListOf<ExcelCellTarget>()
        override suspend fun read(windowId: String, target: ExcelCellTarget): ExcelSnapshot? {
            requests += windowId
            targets += target
            return snapshot
        }
    }

    private fun step(target: String = "B1") = TutorStep(
        id = 1, title = "Enter total", instruction = "Enter =SUM(A1:A3) in B1",
        description = "Formula exercise", stepNumber = 1, totalSteps = 1, targetControlName = target
    )

    private fun wire(snapshot: ExcelSnapshot = bound): String {
        fun encoded(value: String?) = Base64.getEncoder().encodeToString((value ?: "").toByteArray(Charsets.UTF_8))
        val strings = listOf(snapshot.windowId, snapshot.workbook, snapshot.sheet, snapshot.sheetIdentity,
            snapshot.selection, snapshot.formula, snapshot.target.address).map(::encoded)
        val geometry = snapshot.bounds?.let { listOf(it.x, it.y, it.width, it.height).map(Int::toString) }
            ?: listOf("", "", "", "")
        return (listOf("A4") + strings + geometry).joinToString("|")
    }

    @Test
    fun `exact formula in selected B1 verifies independently of geometry`() {
        assertEquals(VerificationStatus.SUCCESS, FormulaVerifier.verify(bound, bound.copy(bounds = null)))
        assertEquals(VerificationStatus.SUCCESS, FormulaVerifier.verify(bound, bound.copy(selection = "B1")))
        assertEquals(VerificationStatus.SUCCESS, FormulaVerifier.verify(bound.copy(formula = ""), bound))
    }

    @Test
    fun `wrong window full workbook path worksheet or sheet identity never passes`() {
        val wrong = listOf(
            bound.copy(windowId = "43:1001"), bound.copy(windowId = "42:1002"),
            bound.copy(workbook = "C:\\Other\\Totals.xlsx"), bound.copy(sheet = "Other"),
            bound.copy(sheetIdentity = "Sheet2")
        )
        wrong.forEach { assertEquals(VerificationStatus.FAILURE, FormulaVerifier.verify(bound, it)) }
    }

    @Test
    fun `formula matching is exact and not a value or normalization heuristic`() {
        listOf("6", "=sum(A1:A3)", "=SUM( A1:A3)", "=SUM(A1:A2)", "=SUM(A1:A3) ",
            "=SUM(\$A\$1:\$A\$3)", "", "'=SUM(A1:A3)").forEach { formula ->
            assertEquals(VerificationStatus.FAILURE, FormulaVerifier.verify(bound, bound.copy(formula = formula)))
        }
    }

    @Test
    fun `active cell or containing range is not a single B1 selection`() {
        listOf("\$A\$1", "\$B\$1:\$B\$2", "\$A\$1:\$B\$1", "\$B\$1,\$C\$1", "Sheet1!B1").forEach {
            assertEquals(VerificationStatus.FAILURE, FormulaVerifier.verify(bound, bound.copy(selection = it)))
        }
    }

    @Test
    fun `missing current evidence or selection is unknown even with the right formula`() {
        listOf(null, bound.copy(selection = null), bound.copy(selection = ""), bound.copy(selection = " "),
            bound.copy(formula = null)).forEach {
            assertEquals(VerificationStatus.UNCERTAIN, FormulaVerifier.verify(bound, it))
        }
        assertEquals(VerificationStatus.UNCERTAIN,
            FormulaVerifier.verify(bound.copy(workbook = "Totals.xlsx"), bound))
        assertEquals(VerificationStatus.UNCERTAIN, FormulaVerifier.verify(bound, bound.copy(sheetIdentity = "")))
    }

    @Test
    fun `projects fresh B1 physical bounds including negative monitor coordinates`() = runBlocking {
        val fresh = bound.copy(bounds = Rectangle(-700, 175, 110, 28), formula = "", selection = "\$A\$1")
        val reader = FakeReader(fresh)
        val result = assertNotNull(ExcelProjectionStrategy(bound, reader).project(step()))
        assertEquals(listOf(bound.windowId), reader.requests)
        assertEquals(TargetLocalizationSource.TARGET_PROJECTION, result.source)
        assertTrue(result.isSemanticallyVerified)
        assertEquals(-700f, result.region?.x)
        assertEquals(175f, result.region?.y)
        assertEquals(110f, result.region?.width)
        assertEquals(28f, result.region?.height)
        assertEquals(true, result.region?.isScreenCoordinates)
        assertEquals(fresh.bounds, result.boundsInScreenCoordinates)
    }

    @Test
    fun `stale document unknown selection or uncertain geometry authoritatively suppresses highlights`() = runBlocking {
        val unavailable = listOf(
            null, bound.copy(windowId = "42:1002"), bound.copy(workbook = "C:\\Other\\Totals.xlsx"),
            bound.copy(sheet = "Other"), bound.copy(sheetIdentity = "Sheet2"), bound.copy(selection = null),
            bound.copy(bounds = null), bound.copy(bounds = Rectangle(0, 0, 0, 10)),
            bound.copy(bounds = Rectangle(0, 0, 10, -1)), bound.copy(bounds = Rectangle(Int.MAX_VALUE, 0, 20, 10))
        )
        unavailable.forEach { snapshot ->
            val result = assertNotNull(ExcelProjectionStrategy(bound, FakeReader(snapshot)).project(step()))
            assertEquals(TargetLocalizationSource.TARGET_PROJECTION, result.source)
            assertNull(result.region)
            assertNull(result.boundsInScreenCoordinates)
            assertFalse(result.isSemanticallyVerified)
            assertEquals(0.0, result.confidence)
        }
    }

    @Test
    fun `unrelated targets fall through without reading Excel`() = runBlocking {
        val reader = FakeReader(bound)
        val strategy = ExcelProjectionStrategy(bound, reader)
        assertEquals("B1", strategy.identifyTargetObject(step("\$B\$1")))
        assertNull(strategy.project(step("Name box")))
        assertNull(strategy.project(step("Sheet1!B2")))
        assertTrue(reader.requests.isEmpty())
    }

    @Test
    fun `projection handles reader errors without exposing data but preserves cancellation`() = runBlocking<Unit> {
        val broken = object : ExcelReader {
            override suspend fun read(windowId: String, target: ExcelCellTarget): ExcelSnapshot? = error("sensitive details")
        }
        val result = assertNotNull(ExcelProjectionStrategy(bound, broken).project(step()))
        assertNull(result.region)
        assertFalse(result.diagnostic.orEmpty().contains("sensitive"))
        val cancelled = object : ExcelReader {
            override suspend fun read(windowId: String, target: ExcelCellTarget): ExcelSnapshot? = throw CancellationException("cancel")
        }
        assertFailsWith<CancellationException> { ExcelProjectionStrategy(bound, cancelled).project(step()) }
    }

    @Test
    fun `Windows reader decodes bounded evidence off caller thread and binds exact PID HWND`() = runBlocking {
        val caller = Thread.currentThread()
        var calls = 0
        val reader = WindowsExcelReader(timeoutMillis = 250, scriptRunner = { script, budget ->
            assertTrue(Thread.currentThread() !== caller)
            assertEquals(250L, budget)
            assertTrue(script.contains("GetActiveObject('Excel.Application')"))
            assertTrue(script.contains("GetWindowThreadProcessId"))
            assertTrue(script.contains(".HasFormula"))
            assertTrue(script.contains("#NO_FORMULA"))
            assertTrue(script.contains("[long]1001"))
            assertTrue(script.contains("[uint32]42"))
            assertFalse(script.contains("@PID@"))
            assertFalse(script.contains("Workbooks.Open"))
            assertFalse(script.contains(".Activate("))
            assertFalse(script.contains(".Select("))
            calls++
            wire()
        }, isWindows = { true })
        assertEquals(bound, reader.read(bound.windowId))
        assertEquals(1, calls)
        assertNull(WindowsExcelReader(scriptRunner = { _, _ -> wire(bound.copy(windowId = "42:1002")) },
            isWindows = { true }).read(bound.windowId))
    }

    @Test
    fun `reader preserves unknown selection and geometry and unicode delimiter-safe identities`() = runBlocking {
        val snapshot = bound.copy(workbook = "C:\\授業\\Totals|2026.xlsx", sheet = "集計|表", selection = null, bounds = null)
        val reader = WindowsExcelReader(scriptRunner = { _, _ -> wire(snapshot) }, isWindows = { true })
        val result = assertNotNull(reader.read(bound.windowId))
        assertEquals(snapshot, result)
        assertEquals(VerificationStatus.UNCERTAIN, FormulaVerifier.verify(snapshot, result))
    }

    @Test
    fun `invalid IDs and unsupported platforms never start PowerShell`() = runBlocking {
        val reader = WindowsExcelReader(scriptRunner = { _, _ -> error("Must not execute") }, isWindows = { true })
        listOf("", "42", "0:1001", "42:0", "42:-1", "-42:1001", "42:1001;exit", "042:1001",
            "42:1001:2", "4294967296:1001", "42:9223372036854775808").forEach { assertNull(reader.read(it)) }
        assertNull(WindowsExcelReader(scriptRunner = { _, _ -> error("Must not execute") },
            isWindows = { false }).read(bound.windowId))
    }

    @Test
    fun `unavailable malformed oversized or partial PowerShell output fails closed`() = runBlocking {
        listOf(null, "", "ERROR|details", "A4|not-base64", wire() + "\n" + wire(),
            wire().substringBeforeLast('|'), wire(bound.copy(bounds = Rectangle(0, 0, -10, 5))),
            "x".repeat(65_537)).forEach { output ->
            val reader = WindowsExcelReader(scriptRunner = { _, _ -> output }, isWindows = { true })
            assertNull(reader.read(bound.windowId))
        }
        assertNull(WindowsExcelReader(scriptRunner = { _, _ -> throw IllegalStateException("COM unavailable") },
            isWindows = { true }).read(bound.windowId))
    }

    @Test
    fun `reader cancellation is not swallowed and timeout budget must be bounded`() = runBlocking<Unit> {
        assertFailsWith<CancellationException> {
            WindowsExcelReader(scriptRunner = { _, _ -> throw CancellationException("cancel") },
                isWindows = { true }).read(bound.windowId)
        }
        assertFailsWith<IllegalArgumentException> { WindowsExcelReader(timeoutMillis = 0) }
        assertFailsWith<IllegalArgumentException> { WindowsExcelReader(timeoutMillis = 10_001) }
    }

    @Test
    fun `targets canonicalize absolute and lower case addresses within worksheet bounds`() {
        listOf("b2", "B2", "\$b\$2", "B\$2", "\$B2").forEach {
            val target = assertNotNull(ExcelCellTarget.parse(it))
            assertEquals("B2", target.address)
            assertEquals(2, target.row)
            assertEquals(2, target.column)
            assertEquals(ExcelCellTarget.parse("B2"), target)
        }
        val maximum = assertNotNull(ExcelCellTarget.parse("\$XFD\$1048576"))
        assertEquals(16_384, maximum.column)
        assertEquals(1_048_576, maximum.row)
        assertEquals("A1", ExcelCellTarget.parse("A1")?.address)
    }

    @Test
    fun `malformed qualified ranges names overflow and script fragments are not cell targets`() {
        listOf(null, "", " B1", "B1 ", "B01", "B0", "A-1", "1B", "B+1", "XFE1", "A1048577",
            "AAAA1", "A999999999999999999999", "B1:B2", "B1,B2", "Sheet1!B1", "[Book.xlsx]B1",
            "R1C1", "B1;exit", "B1')", "B1\n", "B1\r\n", "Ｂ1", "B١", "\$\$B1", "B\$\$1").forEach {
            assertNull(ExcelCellTarget.parse(it), it)
        }
    }

    @Test
    fun `all exercises require the exact formula selection document and target provenance`() {
        listOf("B1" to "=SUM(A1:A3)", "B2" to "=AVERAGE(A1:A3)", "B3" to "=MAX(A1:A3)").forEach { (address, formula) ->
            val target = assertNotNull(ExcelCellTarget.parse(address))
            val correct = bound.copy(target = target, selection = address, formula = formula)
            assertEquals(VerificationStatus.SUCCESS, FormulaVerifier.verify(bound, correct, target, formula))
            listOf(correct.copy(selection = "A1"), correct.copy(selection = "$address:$address"),
                correct.copy(target = assertNotNull(ExcelCellTarget.parse("C1"))),
                correct.copy(workbook = "C:\\Other\\Totals.xlsx"), correct.copy(sheetIdentity = "AnotherSheet"),
                correct.copy(formula = "6"), correct.copy(formula = formula.lowercase())).forEach {
                assertEquals(VerificationStatus.FAILURE, FormulaVerifier.verify(bound, it, target, formula))
            }
        }
    }

    @Test
    fun `projection requests each canonical target and rejects geometry from a different cell`() = runBlocking {
        listOf("B2", "B3", "XFD1048576").forEach { address ->
            val target = assertNotNull(ExcelCellTarget.parse(address))
            val reader = FakeReader(bound.copy(target = target, selection = "A1", formula = ""))
            val projection = assertNotNull(ExcelProjectionStrategy(bound, reader).project(step(address)))
            assertEquals(listOf(target), reader.targets)
            assertEquals(address, projection.candidateName)
            assertNotNull(projection.region)
            reader.snapshot = bound
            assertNull(ExcelProjectionStrategy(bound, reader).project(step(address))?.region)
        }
    }

    @Test
    fun `COM script uses canonical target and echoed target must match the request`() = runBlocking {
        listOf("B1", "B2", "B3", "XFD1048576").forEach { address ->
            val target = assertNotNull(ExcelCellTarget.parse(address))
            val snapshot = bound.copy(target = target)
            val reader = WindowsExcelReader(scriptRunner = { script, _ ->
                assertTrue(script.contains("Range('$address')"))
                assertTrue(script.contains("\$targetAddress -cne '$address'"))
                assertTrue(script.contains("\$cell.CountLarge -ne 1"))
                assertTrue(script.contains("\$visible.Row -gt [int]\$cell.Row"))
                assertTrue(script.contains("\$afterAddress -cne \$address"))
                assertTrue(script.contains("FullyOnScreen"))
                assertTrue(script.contains("FreezePanes"))
                assertTrue(script.contains("ReleaseComObject"))
                assertFalse(script.contains("@TARGET@"))
                assertFalse(script.contains(".Select("))
                assertFalse(script.contains(".Activate("))
                wire(snapshot)
            }, isWindows = { true })
            assertEquals(snapshot, reader.read(bound.windowId, target))
            val wrong = WindowsExcelReader(scriptRunner = { _, _ -> wire(bound.copy(target =
                assertNotNull(ExcelCellTarget.parse("C1")))) }, isWindows = { true })
            assertNull(wrong.read(bound.windowId, target))
        }
    }
}
