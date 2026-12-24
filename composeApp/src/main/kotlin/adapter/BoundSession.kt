package adapter

import java.time.Instant

/** A new binding (including a reopen of the same window) must get a new epoch. */
data class BoundSession(
    val adapterId: String,
    val applicationId: String,
    val windowId: String,
    val documentId: String?,
    val sessionId: String,
    val epoch: Long
) {
    init {
        require(listOf(adapterId, applicationId, windowId, sessionId).all { it.isNotBlank() })
        require(documentId == null || documentId.isNotBlank())
        require(epoch >= 0)
    }
}

/** Created by the host, not by the planner. Advance the revision on replan. */
data class EvidenceScope(val session: BoundSession, val planRevision: Long) {
    init { require(planRevision >= 0) }
}

/** One authoritative snapshot, with an inclusive capture interval set by the caller. */
data class FactWindow(
    val scope: EvidenceScope,
    val snapshotVersion: Long,
    val notBefore: Instant,
    val now: Instant
) {
    init {
        require(snapshotVersion >= 0)
        require(!now.isBefore(notBefore))
    }
}
