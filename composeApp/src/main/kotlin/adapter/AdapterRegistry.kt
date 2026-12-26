package adapter

import context.ApplicationContext
import models.ApplicationType
import java.util.Locale
import java.util.UUID

private fun executable(name: String): String = name.trim().substringAfterLast('\\').substringAfterLast('/')
    .lowercase(Locale.ROOT).removeSuffix(".exe")

/** Built-ins are registered explicitly. Window titles and document text never select an adapter. */
class AdapterRegistration(
    val adapter: ApplicationAdapter,
    val application: ApplicationType,
    processes: Set<String>,
    val supportsVersion: (String?) -> Boolean = { true }
) {
    internal val names = processes.map(::executable).toSet()
    init { require(names.isNotEmpty() && names.none { it.isBlank() }) }
}

data class DiscoveredTarget(
    val adapter: ApplicationAdapter,
    val application: ApplicationType,
    val binding: BoundSession
)

sealed interface DiscoveryResult {
    data object Unavailable : DiscoveryResult
    data class Choose(val candidates: List<String>) : DiscoveryResult
    data class Found(val target: DiscoveredTarget) : DiscoveryResult
}

/** Owned by the desktop session. Discovery is local metadata matching, not a health or document check. */
class AdapterRegistry(
    registrations: List<AdapterRegistration>,
    private val ownPid: Long = ProcessHandle.current().pid()
) {
    private val entries = registrations.toList()
    private val generic = GenericDesktopAdapter()
    private var epoch = 0L
    private var last: DiscoveredTarget? = null

    init {
        val ids = entries.map { it.adapter.identity.id } + generic.identity.id
        require(ids.distinct().size == ids.size && ids.none { it.isBlank() })
    }

    @Synchronized fun discover(
        window: ApplicationContext?, version: String? = null, documentId: String? = null,
        choice: String? = null
    ): DiscoveryResult {
        val pid = window?.pid ?: return DiscoveryResult.Unavailable
        val handle = window.windowHandle ?: return DiscoveryResult.Unavailable
        val process = executable(window.processName)
        if (pid <= 0 || pid == ownPid || handle == 0L || process.isBlank()) return DiscoveryResult.Unavailable
        val candidates = entries.filter { process in it.names && it.supportsVersion(version) }
        val selected = if (choice != null) {
            candidates.singleOrNull { it.adapter.identity.id == choice } ?: return DiscoveryResult.Unavailable
        } else if (candidates.size > 1) {
            return DiscoveryResult.Choose(candidates.map { it.adapter.identity.id }.sorted())
        } else candidates.singleOrNull()
        val adapter = selected?.adapter ?: generic
        val key = "$pid:$handle"
        val document = documentId?.takeIf { it.isNotBlank() }
        last?.let { cached ->
            val old = cached.binding
            if (cached.adapter === adapter && old.applicationId == process && old.windowId == key &&
                old.documentId == document) return DiscoveryResult.Found(cached)
        }
        val binding = BoundSession(adapter.identity.id, process, key, document, UUID.randomUUID().toString(), ++epoch)
        val target = DiscoveredTarget(adapter, selected?.application ?: ApplicationType.GENERIC, binding)
        last = target
        return DiscoveryResult.Found(target)
    }

    @Synchronized fun forget() { last = null }

    companion object {
        fun desktop(blender: BlenderApplicationAdapter, excel: ExcelApplicationAdapter = ExcelApplicationAdapter()) =
            AdapterRegistry(listOf(
                AdapterRegistration(blender, ApplicationType.BLENDER, setOf("blender")),
                AdapterRegistration(excel, ApplicationType.EXCEL, setOf("excel"))
            ))
    }
}
