package adapter

/** A host may offer local OCR and region capture, but no application facts are implied. */
class GenericDesktopAdapter : ApplicationAdapter {
    override val identity = AdapterIdentity("generic-desktop", "Desktop")
    override suspend fun checkHealth() = AdapterHealth(
        AdapterHealthStatus.DEGRADED, identity.id, identity.applicationName,
        diagnostic = "Visual assistance only. Direct verification is unavailable."
    )
    override suspend fun currentSession(): ApplicationSession? = null
    override suspend fun takeSnapshot() = AdapterSnapshotResult.Unavailable("No direct state reader for this window.")
    override suspend fun close() = Unit
}
