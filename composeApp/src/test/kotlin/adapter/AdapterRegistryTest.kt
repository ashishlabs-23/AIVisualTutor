package adapter

import context.ApplicationContext
import kotlinx.coroutines.runBlocking
import models.ApplicationType
import tutor.TutorController
import kotlin.test.*

class AdapterRegistryTest {
    private val blender = BlenderApplicationAdapter()
    private val excel = ExcelApplicationAdapter(scriptRunner = { error("Discovery must not query COM") })
    private val registry = AdapterRegistry.desktop(blender, excel)
    private val external = ProcessHandle.current().pid() + 1
    private fun window(name: String, hwnd: Long = 12) = ApplicationContext(
        applicationName = "Blender", processName = name, windowTitle = "Blender - Excel",
        pid = external, windowHandle = hwnd
    )
    private fun resolve(name: String) = assertIs<DiscoveryResult.Found>(registry.discover(window(name))).target

    @Test fun exactProcessNamesNotTitles() {
        assertSame(excel, resolve("C:\\Office\\EXCEL.EXE").adapter)
        assertSame(blender, resolve("Blender").adapter)
        assertEquals(ApplicationType.GENERIC, resolve("notblender.exe").application)
        assertEquals(ApplicationType.GENERIC, resolve("excel-helper").application)
    }

    @Test fun unavailableWindowsAreNotBlender() {
        val w = window("blender")
        listOf(null, w.copy(windowHandle = null), w.copy(windowHandle = 0), w.copy(pid = null),
            w.copy(pid = ProcessHandle.current().pid()), w.copy(processName = " ")).forEach {
            assertEquals(DiscoveryResult.Unavailable, registry.discover(it))
        }
    }

    @Test fun bindingRotatesOnWindowDocumentAndRelease() {
        fun bind(hwnd: Long, doc: String) = assertIs<DiscoveryResult.Found>(
            registry.discover(window("excel", hwnd), documentId = doc)).target.binding
        val first = bind(1, "a")
        assertEquals(first, bind(1, "a"))
        val next = bind(2, "a")
        val changed = bind(2, "b")
        registry.forget()
        val reopened = bind(2, "b")
        val sessions = listOf(first, next, changed, reopened)
        assertEquals(4, sessions.map { it.sessionId }.distinct().size)
        assertTrue(sessions.zipWithNext().all { it.first.epoch < it.second.epoch })
    }

    @Test fun customRegistrationsRespectVersionAndRequireExplicitChoice() {
        fun registration(id: String, version: String) = AdapterRegistration(
            object : ApplicationAdapter by GenericDesktopAdapter() {
                override val identity = AdapterIdentity(id, "Reader")
            }, ApplicationType.PDF, setOf("reader"), { it == null || it == version })
        val first = registration("one", "1")
        val second = registration("two", "2")
        assertFailsWith<IllegalArgumentException> { AdapterRegistry(listOf(first, first)) }
        val custom = AdapterRegistry(listOf(first, second))
        val w = window("Reader.exe")
        assertEquals(DiscoveryResult.Choose(listOf("one", "two")), custom.discover(w))
        assertSame(second.adapter, assertIs<DiscoveryResult.Found>(custom.discover(w, choice = "two")).target.adapter)
        assertSame(first.adapter, assertIs<DiscoveryResult.Found>(custom.discover(w, version = "1")).target.adapter)
        assertEquals(DiscoveryResult.Unavailable, custom.discover(w, version = "1", choice = "two"))
        assertIs<GenericDesktopAdapter>(assertIs<DiscoveryResult.Found>(custom.discover(w, version = "3")).target.adapter)
    }

    @Test fun unknownWindowCannotGenerateBlenderPlanOrFakeFacts() = runBlocking {
        val target = resolve("unknown")
        assertTrue(target.adapter.capabilities.isEmpty())
        assertIs<AdapterSnapshotResult.Unavailable>(target.adapter.takeSnapshot())
        val tutor = TutorController()
        assertTrue(tutor.bindTarget(target))
        assertEquals(ApplicationType.GENERIC, tutor.state.selectedApplication)
        assertTrue(tutor.stepsForCurrentApp().isEmpty())
        assertNull(tutor.startUserGoal("create a cube"))
        assertFalse(tutor.requestScreenshotHelp())
        assertTrue(tutor.bindTarget(resolve("EXCEL")))
        assertEquals(ApplicationType.EXCEL, tutor.sessionContext.application)
        assertNull(tutor.startUserGoal("create a cube"))
        assertTrue(tutor.bindTarget(resolve("blender")))
    }

    @Test fun activeLessonIsNotSilentlyRetargeted() {
        val tutor = TutorController(loadMockTutorialByDefault = true)
        val step = tutor.currentStep
        assertFalse(tutor.bindTarget(resolve("excel")))
        assertEquals(step, tutor.currentStep)
        assertEquals(ApplicationType.BLENDER, tutor.state.selectedApplication)
    }
}
