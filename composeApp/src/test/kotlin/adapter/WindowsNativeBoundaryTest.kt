package adapter

import adapter.excel.WindowsExcelReader
import com.sun.jna.Native
import java.awt.EventQueue
import java.awt.Frame
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import overlay.WindowsOverlayNativeHelper
import overlay.WindowsOverlayUser32
import kotlin.test.*

class WindowsNativeBoundaryTest {
    private fun windowsOnly() = assumeTrue(System.getProperty("os.name").startsWith("Windows", true))

    @Test fun clickThroughAndNoActivateAreSetOnARealWindow() {
        windowsOnly()
        EventQueue.invokeAndWait {
            val window = Frame("Synthetic A3 fixture")
            try {
                window.isUndecorated = true
                window.setSize(120, 80)
                window.isVisible = true
                val hwnd = Native.getWindowPointer(window)
                val helper = WindowsOverlayNativeHelper
                assertTrue(helper.setClickThrough(window))
                val style = WindowsOverlayUser32.INSTANCE.GetWindowLongW(hwnd, helper.GWL_EXSTYLE)
                val required = helper.WS_EX_TRANSPARENT or helper.WS_EX_NOACTIVATE
                assertEquals(required, style and required)
            } finally { window.dispose() }
        }
    }

    @Test fun excelScriptParsesAndNativeTypesLoadWithoutOffice() = runBlocking {
        windowsOnly()
        var source = ""
        WindowsExcelReader(scriptRunner = { script, _ -> source = script; null }).read("42:123")
        assertTrue(source.contains("GetActiveObject"))
        // Parse the full production script, but execute only its native type declarations.
        val prefix = source.substringBefore("\$expectedHwnd =")
        assertNotEquals(source, prefix)
        val dir = Files.createTempDirectory("aivt-preflight")
        val full = dir.resolve("reader.ps1")
        val probe = dir.resolve("probe.ps1")
        try {
            Files.writeString(full, source)
            Files.writeString(probe, "[void][scriptblock]::Create((Get-Content -Raw (Join-Path \$PSScriptRoot 'reader.ps1')))\n" +
                prefix + "\n[void][ExcelA4Native]::GetForegroundWindow()\n} catch { Write-Error \$_; exit 1 }\n")
            val process = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-File", probe.toString())
                .redirectErrorStream(true).start()
            try {
                assertTrue(process.waitFor(20, TimeUnit.SECONDS))
                assertEquals(0, process.exitValue(), process.inputStream.bufferedReader().readText())
            } finally { if (process.isAlive) process.destroyForcibly() }
        } finally {
            Files.deleteIfExists(full); Files.deleteIfExists(probe); Files.deleteIfExists(dir)
        }
        Unit
    }
}
