package adapter.excel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.awt.Rectangle
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Attaches only to an already-running Excel ROT object. A different ROT instance is unavailable,
 * not permission to launch Excel, open a workbook, activate a window or change a selection.
 */
class WindowsExcelReader(
    private val timeoutMillis: Long = 3500L,
    private val scriptRunner: (String, Long) -> String? = ::runBoundedPowerShell,
    private val isWindows: () -> Boolean = { System.getProperty("os.name").startsWith("Windows", true) }
) : ExcelReader {
    init { require(timeoutMillis in 1..10_000) }

    override suspend fun read(windowId: String, target: ExcelCellTarget): ExcelSnapshot? = withContext(Dispatchers.IO) {
        if (!validExcelWindowId(windowId) || !isWindows()) return@withContext null
        val (pid, hwnd) = windowId.split(':')
        try {
            coroutineContext.ensureActive()
            val output = scriptRunner(SCRIPT.replace("@PID@", pid).replace("@HWND@", hwnd)
                .replace("@TARGET@", target.address), timeoutMillis)
            coroutineContext.ensureActive()
            output?.let { parse(it, windowId, target) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Never log COM errors, workbook names, paths, formulas or process output.
            null
        }
    }

    private fun parse(output: String, windowId: String, target: ExcelCellTarget): ExcelSnapshot? {
        if (output.length > MAX_OUTPUT_BYTES) return null
        val fields = output.trim().split('|')
        if (fields.size != 12 || fields[0] != "A4") return null
        fun decode(index: Int) = String(Base64.getDecoder().decode(fields[index]), Charsets.UTF_8)
        val actualWindow = decode(1)
        if (actualWindow != windowId || decode(7) != target.address) return null
        val bounds = if (fields.drop(8).all { it.isEmpty() }) null else {
            val coordinates = fields.drop(8).map { it.toIntOrNull() ?: return null }
            val (x, y, width, height) = coordinates
            if (width <= 0 || height <= 0 || x.toLong() + width > Int.MAX_VALUE ||
                y.toLong() + height > Int.MAX_VALUE) return null
            Rectangle(x, y, width, height)
        }
        return ExcelSnapshot(
            actualWindow, decode(2), decode(3), decode(5).ifEmpty { null },
            decode(6).ifEmpty { null }, bounds, decode(4), target
        ).takeIf { it.hasIdentity() }
    }

    private companion object {
        // § keeps the PowerShell variables literal inside this Kotlin string.
        val SCRIPT = """
            §ErrorActionPreference = 'Stop'
            §ProgressPreference = 'SilentlyContinue'
            §excel = §win = §wb = §ws = §selection = §cell = §pane = §visible = §null
            §againWin = §againWb = §againWs = §againSelection = §selectionSheet = §selectionBook = §null
            try {
                Add-Type -TypeDefinition @'
            using System;
            using System.Text;
            using System.Collections.Generic;
            using System.Runtime.InteropServices;
            public static class ExcelA4Native {
                [StructLayout(LayoutKind.Sequential)] public struct Rect { public int Left, Top, Right, Bottom; }
                [StructLayout(LayoutKind.Sequential)] public struct MonitorInfo { public int Size; public Rect Monitor, Work; public uint Flags; }
                public delegate bool ChildProc(IntPtr hwnd, IntPtr parameter);
                [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr hwnd, out uint pid);
                [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
                [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr hwnd);
                [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr hwnd);
                [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr hwnd, out Rect rect);
                [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern int GetClassName(IntPtr hwnd, StringBuilder name, int count);
                [DllImport("user32.dll")] public static extern bool EnumChildWindows(IntPtr hwnd, ChildProc callback, IntPtr parameter);
                [DllImport("user32.dll")] public static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
                [DllImport("user32.dll")] public static extern IntPtr MonitorFromRect(ref Rect rect, uint flags);
                [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern bool GetMonitorInfo(IntPtr monitor, ref MonitorInfo info);
                public static bool FullyOnScreen(int left, int top, int right, int bottom) {
                    var cell = new Rect { Left = left, Top = top, Right = right, Bottom = bottom };
                    var monitor = MonitorFromRect(ref cell, 0);
                    var info = new MonitorInfo { Size = Marshal.SizeOf(typeof(MonitorInfo)) };
                    if (monitor == IntPtr.Zero || !GetMonitorInfo(monitor, ref info)) return false;
                    return left >= info.Monitor.Left && top >= info.Monitor.Top && right <= info.Monitor.Right && bottom <= info.Monitor.Bottom;
                }
                public static Rect[] Grids(IntPtr parent) {
                    var result = new List<Rect>();
                    EnumChildWindows(parent, (hwnd, unused) => {
                        var name = new StringBuilder(256); GetClassName(hwnd, name, name.Capacity);
                        Rect rect;
                        if (name.ToString() == "EXCEL7" && IsWindowVisible(hwnd) && GetWindowRect(hwnd, out rect)) result.Add(rect);
                        return true;
                    }, IntPtr.Zero);
                    return result.ToArray();
                }
            }
            '@
                §expectedHwnd = [IntPtr]::new([long]@HWND@)
                [uint32]§owner = 0
                [void][ExcelA4Native]::GetWindowThreadProcessId(§expectedHwnd, [ref]§owner)
                if (§owner -ne [uint32]@PID@) { exit 1 }
                # GetActiveObject never creates an Excel instance. Never fall back to New-Object/GetObject(path).
                §excel = [Runtime.InteropServices.Marshal]::GetActiveObject('Excel.Application')
                §win = §excel.ActiveWindow
                if (§null -eq §win -or [long]§win.Hwnd -ne [long]@HWND@) { exit 1 }
                §wb = §excel.ActiveWorkbook
                §ws = §excel.ActiveSheet
                if (§null -eq §wb -or §null -eq §ws -or [string]::IsNullOrWhiteSpace([string]§wb.Path)) { exit 1 }
                §book = [string]§wb.FullName
                §sheet = [string]§ws.Name
                §code = [string]§ws.CodeName
                §cell = §ws.Range('@TARGET@')
                §targetAddress = [string]§cell.Address(§false, §false, 1)
                if (§targetAddress -cne '@TARGET@' -or [long]§cell.CountLarge -ne 1) { exit 1 }
                # Range.Formula alone may expose a text constant that looks like a formula.
                §hasFormula = ([bool]§cell.HasFormula)
                §formula = if (§hasFormula) { [string]§cell.Formula } else { '#NO_FORMULA' }
                §address = ''
                §selection = §excel.Selection
                if (§null -ne §selection) {
                    try {
                        §selectionSheet = §selection.Parent
                        §selectionBook = §selectionSheet.Parent
                        if ([string]§selectionBook.FullName -cne §book -or [string]§selectionSheet.CodeName -cne §code) { exit 1 }
                        §address = [string]§selection.Address(§true, §true, 1)
                    } catch { §address = '' }
                }
                §geometry = @('', '', '', '')
                # Unsupported views, frozen/split panes, hidden/merged cells, inactive or minimized windows
                # cannot establish visible physical screen coordinates. Evidence still remains usable.
                try {
                    §dpi = [ExcelA4Native]::SetThreadDpiAwarenessContext([IntPtr]::new(-4))
                    if (§dpi -eq [IntPtr]::Zero) { throw 'geometry' }
                    if ([ExcelA4Native]::GetForegroundWindow() -ne §expectedHwnd -or
                        [ExcelA4Native]::IsIconic(§expectedHwnd) -or -not [ExcelA4Native]::IsWindowVisible(§expectedHwnd) -or
                        [int]§win.View -ne 1 -or §win.FreezePanes -or §win.Split -or [int]§win.Panes.Count -ne 1 -or
                        §cell.MergeCells -or [double]§cell.Width -le 0 -or [double]§cell.Height -le 0) { throw 'geometry' }
                    §pane = §win.ActivePane
                    §visible = §pane.VisibleRange
                    if ([int]§visible.Row -gt [int]§cell.Row -or [int]§visible.Column -gt [int]§cell.Column -or
                        ([int]§visible.Row + [int]§visible.Rows.Count) -le [int]§cell.Row -or
                        ([int]§visible.Column + [int]§visible.Columns.Count) -le [int]§cell.Column -or
                        [int]§pane.ScrollRow -ne 1 -or [int]§pane.ScrollColumn -ne 1) { throw 'geometry' }
                    §grids = @([ExcelA4Native]::Grids(§expectedHwnd))
                    if (§grids.Count -ne 1) { throw 'geometry' }
                    §left = [int]§win.PointsToScreenPixelsX([int][Math]::Floor([double]§cell.Left))
                    §top = [int]§win.PointsToScreenPixelsY([int][Math]::Floor([double]§cell.Top))
                    §right = [int]§win.PointsToScreenPixelsX([int][Math]::Ceiling([double]§cell.Left + [double]§cell.Width))
                    §bottom = [int]§win.PointsToScreenPixelsY([int][Math]::Ceiling([double]§cell.Top + [double]§cell.Height))
                    §grid = §grids[0]
                    if (§right -le §left -or §bottom -le §top -or §left -lt §grid.Left -or §top -lt §grid.Top -or
                        §right -gt §grid.Right -or §bottom -gt §grid.Bottom) { throw 'geometry' }
                    if (-not [ExcelA4Native]::FullyOnScreen(§left, §top, §right, §bottom)) { throw 'geometry' }
                    §geometry = @(§left, §top, (§right - §left), (§bottom - §top))
                } catch { §geometry = @('', '', '', '') }
                # Re-read context after formula and geometry; reject selection/window/document races.
                §againWin = §excel.ActiveWindow
                §againWb = §excel.ActiveWorkbook
                §againWs = §excel.ActiveSheet
                §againSelection = §excel.Selection
                §afterAddress = ''
                if (§null -ne §againSelection) {
                    try { §afterAddress = [string]§againSelection.Address(§true, §true, 1) } catch { §afterAddress = '' }
                }
                [void][ExcelA4Native]::GetWindowThreadProcessId(§expectedHwnd, [ref]§owner)
                if (§owner -ne [uint32]@PID@ -or [long]§againWin.Hwnd -ne [long]@HWND@ -or
                    [string]§againWb.FullName -cne §book -or [string]§againWs.Name -cne §sheet -or
                    [string]§againWs.CodeName -cne §code -or §afterAddress -cne §address -or
                    [string]§cell.Address(§false, §false, 1) -cne §targetAddress -or
                    [bool]§cell.HasFormula -ne §hasFormula -or
                    (§hasFormula -and [string]§cell.Formula -cne §formula)) { exit 1 }
                # Geometry must also survive movement/scroll/zoom and focus changes during the read.
                if ([string]§geometry[0] -ne '') {
                    if ([ExcelA4Native]::GetForegroundWindow() -ne §expectedHwnd -or
                        [int]§win.PointsToScreenPixelsX([int][Math]::Floor([double]§cell.Left)) -ne §geometry[0] -or
                        [int]§win.PointsToScreenPixelsY([int][Math]::Floor([double]§cell.Top)) -ne §geometry[1] -or
                        [int]§win.PointsToScreenPixelsX([int][Math]::Ceiling([double]§cell.Left + [double]§cell.Width)) -ne (§geometry[0] + §geometry[2]) -or
                        [int]§win.PointsToScreenPixelsY([int][Math]::Ceiling([double]§cell.Top + [double]§cell.Height)) -ne (§geometry[1] + §geometry[3])) {
                        §geometry = @('', '', '', '')
                    }
                }
                §fields = @('A4')
                foreach (§value in @('@PID@:@HWND@', §book, §sheet, §code, §address, §formula, §targetAddress)) {
                    §fields += [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes([string]§value))
                }
                [Console]::Out.WriteLine((§fields + §geometry) -join '|')
            } catch { exit 1 } finally {
                foreach (§reference in @(§againSelection, §againWs, §againWb, §againWin, §selectionBook, §selectionSheet,
                    §visible, §pane, §cell, §selection, §ws, §wb, §win, §excel)) {
                    if (§null -ne §reference -and [Runtime.InteropServices.Marshal]::IsComObject(§reference)) {
                        try { [void][Runtime.InteropServices.Marshal]::ReleaseComObject(§reference) } catch { }
                    }
                }
            }
        """.trimIndent().replace('§', '$')
    }
}

private const val MAX_OUTPUT_BYTES = 64 * 1024

/** Enforces an OS-process deadline (a coroutine timeout alone cannot stop blocking COM).
 * Both streams are bounded/discarded; no evidence is persisted to disk or logged.
 */
private fun runBoundedPowerShell(script: String, timeoutMillis: Long): String? {
    val command = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
    val process = ProcessBuilder("powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive", "-STA", "-EncodedCommand", command)
        .redirectError(ProcessBuilder.Redirect.DISCARD).start()
    val output = FutureTask {
        process.inputStream.use { input ->
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (result.size() + count > MAX_OUTPUT_BYTES) error("Excel output limit")
                result.write(buffer, 0, count)
            }
            result.toString(Charsets.UTF_8.name())
        }
    }
    val worker = Thread(output, "excel-evidence-read").apply { isDaemon = true; start() }
    try {
        if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS) || process.exitValue() != 0) return null
        return output.get(100, TimeUnit.MILLISECONDS)
    } finally {
        // Only the PowerShell child belongs to this reader. Never terminate the Excel process.
        if (process.isAlive) process.destroyForcibly()
        process.inputStream.close()
        process.errorStream.close()
        process.outputStream.close()
        output.cancel(true)
        worker.interrupt()
    }
}
