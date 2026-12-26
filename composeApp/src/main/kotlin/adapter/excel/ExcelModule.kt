package adapter.excel

import adapter.*
import context.*
import models.ApplicationType
import models.SessionContext
import overlay.OverlaySnapshot
import overlay.OverlayTarget
import overlay.WindowVisibility
import tutor.*
import java.util.UUID

/** One instance per discovery session. Only the first coherent, saved worksheet is eligible. */
class ExcelModule(
    private val reader: ExcelReader = WindowsExcelReader(),
    override val adapter: ExcelApplicationAdapter = ExcelApplicationAdapter(),
    private val binding: BoundSession? = null
) : TutorialModule {
    override val application = ApplicationType.EXCEL
    override val processes = setOf("excel")
    override val requiresFreshEvidence = true
    override val goalHelp = "Save the workbook locally, select the worksheet and detect Excel. Choose Enter =SUM(A1:A3) in B1."
    override val suggestions = listOf("Enter =SUM(A1:A3) in B1")
    override fun forSession(binding: BoundSession) = ExcelModule(reader, adapter, binding)
    @Volatile private var sheet: ExcelSnapshot? = null
    private val expected = ExpectedState(VerificationOperation.MODIFY, targetName = "B1",
        targetProperty = "Formula", expectedPropertyValue = "=SUM(A1:A3)")
    override val positioning: DynamicTargetPositioningService
        get() = sheet?.let { DynamicTargetPositioningService(projectionStrategy = ExcelProjectionStrategy(it, reader)) }
            ?: DynamicTargetPositioningService()

    override suspend fun isAvailable(): Boolean {
        val target = binding ?: return false
        val now = reader.read(target.windowId) ?: return false
        if (!now.hasIdentity() || target.windowId != now.windowId || now.selection.isNullOrBlank() ||
            (target.documentId != null && target.documentId != now.workbook)) return false
        synchronized(this) {
            if (sheet == null) sheet = now.copy(selection = null, formula = null, bounds = null)
            return sheet!!.sameDocument(now)
        }
    }

    override fun isGoalRequest(lower: String) = lower.trim().lowercase() in setOf(
        "enter =sum(a1:a3) in b1", "=sum(a1:a3) in b1", "sum a1:a3 in b1", "=sum(a1:a3)", "sum(a1:a3) in b1")

    override fun plan(goal: String, planner: UserGoalPlanner, recovery: LessonRecovery, session: SessionContext): UserGoalPlan? {
        if (session.sessionId != binding?.sessionId || sheet == null || !isGoalRequest(goal)) return null
        val outcome = RequiredOutcome("excel.b1.sum", "B1 contains =SUM(A1:A3) on the original sheet", expectedState = expected)
        val step = lessonStep()
        val plan = UserGoalPlan(goal, application, listOf(step), requiredOutcomes = listOf(outcome))
        return plan.copy(validationResult = planner.validator.validateCoverage(plan))
    }

    private fun lessonStep() = UserGoalPlanStep(1, "Sum A1:A3 in B1",
            "Select B1, type =SUM(A1:A3), press Enter, then select B1 again and click Verify.",
            targetControlName = "B1", expectedState = expected, skillId = "excel.formulas.sum",
            conceptualHint = "SUM adds the numeric values from A1 through A3. A matching number alone is not a formula.",
            targetedOutcomeIds = listOf("excel.b1.sum"))

    override suspend fun verify(expected: ExpectedState): VerificationResult? {
        if (expected != this.expected) return null
        val original = sheet ?: return null
        val now = reader.read(original.windowId)
        val status = FormulaVerifier.verify(original, now)
        val feedback = when (status) {
            VerificationStatus.SUCCESS -> "Verified =SUM(A1:A3) in B1 on the original worksheet."
            VerificationStatus.UNCERTAIN -> "Cannot read the worksheet or selection. Return to the original workbook and select B1."
            VerificationStatus.FAILURE -> "Return to the original sheet, enter =SUM(A1:A3) in B1, then reselect B1."
        }
        return VerificationResult(status, UUID.randomUUID().toString(), expected.operation, feedback)
    }

    override suspend fun revision(): TargetRevision? = null
    override fun overlayTarget(binding: BoundSession?): OverlayTarget? {
        val owner = this.binding ?: return null
        return object : OverlayTarget {
            override suspend fun locate(): OverlaySnapshot {
                // Bounds are exposed only for the foreground, visible, bound worksheet.
                val original = sheet ?: return OverlaySnapshot.Unavailable
                val region = ExcelProjectionStrategy(original, reader).project(lessonStep().toTutorStep(1))?.region
                    ?: return OverlaySnapshot.Unavailable
                return OverlaySnapshot.Window(owner.windowId, WindowVisibility.FOREGROUND, 0, 0, region)
            }
            override suspend fun activate(windowId: String) = false
        }
    }
}
