package adapter

import java.time.Instant

sealed interface FactValue {
    data class Text(val value: String) : FactValue
    data class Flag(val value: Boolean) : FactValue
    data class Number(val value: Double, val unit: String? = null) : FactValue {
        init { require(value.isFinite() && (unit == null || unit.isNotBlank())) }
    }
}

data class FactKey(val subjectId: String, val propertyId: String) {
    init { require(subjectId.isNotBlank() && propertyId.isNotBlank()) }
}

data class FactOrigin(
    val scope: EvidenceScope,
    val observationId: String,
    val sourceId: String,
    val category: EvidenceCategory,
    val capturedAt: Instant,
    val snapshotVersion: Long,
    val freshness: ObservationFreshness
) {
    init { require(observationId.isNotBlank() && sourceId.isNotBlank() && snapshotVersion >= 0) }
}

data class TypedFact(val key: FactKey, val value: FactValue, val origin: FactOrigin)

enum class FactDecision { SATISFIED, UNSATISFIED, UNKNOWN, NEEDS_CONFIRMATION }

/** Only adapter facts can prove exact equality. Visual clues can guide but never vote. */
fun FactWindow.checkExact(key: FactKey, expected: FactValue, facts: Iterable<TypedFact>): FactDecision {
    val values = facts.asSequence().filter { fact ->
        val origin = fact.origin
        fact.key == key && origin.scope == scope && origin.snapshotVersion == snapshotVersion &&
            origin.freshness == ObservationFreshness.FRESH && origin.capturedAt in notBefore..now &&
            origin.category == EvidenceCategory.DIRECT_APPLICATION_STATE &&
            origin.sourceId == scope.session.adapterId
    }.map { it.value }.distinct().take(2).toList()
    val actual = values.singleOrNull() ?: return FactDecision.UNKNOWN
    if (actual::class != expected::class) return FactDecision.UNKNOWN
    if (actual is FactValue.Number && expected is FactValue.Number && actual.unit != expected.unit) {
        return FactDecision.UNKNOWN
    }
    return if (actual == expected) FactDecision.SATISFIED else FactDecision.UNSATISFIED
}
