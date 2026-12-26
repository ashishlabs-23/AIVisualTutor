package context

import models.TutorStep

/** Application-specific projection, attempted before UIA, OCR, and visual grounding. */
interface TargetProjectionStrategy {
    /** Optional target identity for callers that need to inspect projection selection. */
    fun identifyTargetObject(step: TutorStep): String? = null

    /**
     * Return null to continue ordinary localization. A non-null result is authoritative,
     * including a result with no region when a stale highlight must be suppressed.
     */
    suspend fun project(step: TutorStep): TargetPositionResult?
}

/** Shared positioning does not select scene objects or contact an application adapter. */
object NoTargetProjectionStrategy : TargetProjectionStrategy {
    override suspend fun project(step: TutorStep): TargetPositionResult? = null
}
