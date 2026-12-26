package adapter

import context.EvidenceSource
import java.time.Instant
import kotlin.test.*

class AdapterContractTest {
    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private val session = BoundSession("sheet-reader", "sheet", "win1", "book1", "sid", 2)
    private val scope = EvidenceScope(session, 3)
    private val window = FactWindow(scope, 10, now.minusSeconds(1), now)
    private val key = FactKey("sheet1!B1", "sheet.cell.formula")
    private val expected = FactValue.Text("=SUM(A1:A3)")
    private val origin = FactOrigin(scope, "obs", session.adapterId, EvidenceCategory.DIRECT_APPLICATION_STATE,
        now, 10, ObservationFreshness.FRESH)
    private val fact = TypedFact(key, expected, origin)
    private fun check(vararg facts: TypedFact) = window.checkExact(key, expected, facts.asList())

    @Test fun spreadsheetRequiresMatchingIdentityAndFreshness() {
        assertEquals(FactDecision.SATISFIED, EvidenceReconciler().reconcileFacts(window, key, expected, listOf(fact)))
        assertEquals(FactDecision.UNKNOWN, check())
        assertEquals(FactDecision.UNKNOWN, check(fact.copy(key = key.copy(subjectId = "sheet2!B1"))))
        val others = listOf(session.copy(epoch = 1), session.copy(windowId = "win2"),
            session.copy(documentId = "book2"), session.copy(sessionId = "old"), session.copy(applicationId = "other"))
        val invalid = others.map { origin.copy(scope = scope.copy(session = it)) } + listOf(
            origin.copy(scope = scope.copy(planRevision = 2)), origin.copy(sourceId = "other"),
            origin.copy(snapshotVersion = 9), origin.copy(snapshotVersion = 11),
            origin.copy(capturedAt = now.minusSeconds(2)), origin.copy(capturedAt = now.plusSeconds(1)),
            origin.copy(freshness = ObservationFreshness.STALE), origin.copy(freshness = ObservationFreshness.UNKNOWN))
        invalid.forEach { assertEquals(FactDecision.UNKNOWN, check(fact.copy(origin = it)), it.toString()) }
    }

    @Test fun conflictingDirectFactsAbstainAndVisionCannotOverride() {
        val other = fact.copy(value = FactValue.Text("=1"), origin = origin.copy(observationId = "other"))
        assertEquals(FactDecision.UNSATISFIED, check(other))
        assertEquals(FactDecision.UNKNOWN, check(fact, other))
        val vision = fact.copy(origin = origin.copy(category = EvidenceCategory.VISUAL_MODEL_PREDICTION))
        assertEquals(FactDecision.UNKNOWN, check(vision))
        assertEquals(FactDecision.UNSATISFIED, check(vision, other))
    }

    @Test fun scenePreservesProvenanceAndChecksUnits() {
        val scene = EvidenceScope(BoundSession("scene-reader", "3d", "w", "scene", "s", 1), 0)
        val legacy = EvidenceProvenance("sample", EvidenceCategory.DIRECT_APPLICATION_STATE,
            EvidenceSource.BLENDER, now, 17, "s")
        assertNull(legacy.toFactOrigin(scope, session.adapterId))
        assertNull(legacy.copy(error = "offline").toFactOrigin(scene, "scene-reader"))
        val source = assertNotNull(legacy.toFactOrigin(scene, "scene-reader"))
        assertEquals("sample", source.observationId)
        assertEquals(now, source.capturedAt)
        val z = FactKey("object1", "scene.position.z")
        val position = FactValue.Number(2.0, "m")
        val sample = listOf(TypedFact(z, position, source))
        val query = FactWindow(scene, 17, now, now)
        assertEquals(FactDecision.SATISFIED, query.checkExact(z, position, sample))
        assertEquals(FactDecision.UNKNOWN, query.checkExact(z, position.copy(unit = "cm"), sample))
        assertFailsWith<IllegalArgumentException> { FactValue.Number(Double.NaN) }
    }

    @Test fun teachableDoesNotImplyVerifiable() {
        val action = ActionDescriptor("sheet.enter", mapOf("formula" to ArgumentKind.TEXT), emptySet(),
            setOf("formulaMatches"), setOf(AdapterCapability.CELL_FORMULAS), "Type the formula")
        val catalog = ActionCatalog(listOf(action))
        assertNull(catalog["unknown"])
        assertFalse(action.canVerify("formulaMatches", emptySet()))
        assertTrue(action.canVerify("formulaMatches", setOf(AdapterCapability.CELL_FORMULAS)))
        assertFailsWith<IllegalArgumentException> { ActionCatalog(listOf(action, action)) }
    }
}
