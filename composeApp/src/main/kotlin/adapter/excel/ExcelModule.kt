package adapter.excel

import adapter.*
import context.*
import kotlinx.coroutines.CancellationException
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
    override val suggestions = exercises.map { "Enter ${it.formula} in ${it.target}" }
    override val goalHelp = "Save the workbook locally, select the worksheet and detect Excel. Choose " +
        suggestions.joinToString("; ") + ". Keep the original workbook and worksheet open; reselect the target cell before Verify."
    override fun forSession(binding: BoundSession) = ExcelModule(reader, adapter, binding)
    @Volatile private var sheet: ExcelSnapshot? = null
    @Volatile private var controller: TutorController? = null

    override fun recovery(controller: TutorController): LessonRecovery {
        this.controller = controller
        return ModuleRecovery(controller, this)
    }

    override val positioning: DynamicTargetPositioningService
        get() = sheet?.let { DynamicTargetPositioningService(projectionStrategy = ExcelProjectionStrategy(it, reader)) }
            ?: DynamicTargetPositioningService()

    override suspend fun isAvailable(): Boolean {
        val target = binding ?: return false
        val now = reader.read(target.windowId, ExcelCellTarget.B1) ?: return false
        if (!now.hasIdentity() || target.windowId != now.windowId || now.selection.isNullOrBlank() ||
            (target.documentId != null && target.documentId != now.workbook)) return false
        synchronized(this) {
            if (sheet == null) sheet = now.copy(selection = null, formula = null, bounds = null)
            return sheet!!.sameDocument(now)
        }
    }

    private fun exerciseForGoal(goal: String): Exercise? {
        val normalized = goal.trim().lowercase()
        return exercises.firstOrNull { exercise ->
            val function = exercise.function.lowercase()
            val formula = exercise.formula.lowercase()
            val target = exercise.target.address.lowercase()
            normalized in setOf("enter $formula in $target", "$formula in $target",
                "$function a1:a3 in $target", formula, "$function(a1:a3) in $target")
        }
    }

    override fun isGoalRequest(lower: String) = exerciseForGoal(lower) != null

    override fun plan(goal: String, planner: UserGoalPlanner, recovery: LessonRecovery, session: SessionContext): UserGoalPlan? {
        if (session.sessionId != binding?.sessionId || sheet == null) return null
        val exercise = exerciseForGoal(goal) ?: return null
        val outcome = RequiredOutcome(exercise.outcomeId,
            "${exercise.target} contains ${exercise.formula} on the original sheet", expectedState = exercise.expected)
        val plan = UserGoalPlan(goal, application, listOf(exercise.lessonStep()), requiredOutcomes = listOf(outcome))
        return plan.copy(validationResult = planner.validator.validateCoverage(plan))
    }

    override suspend fun verify(expected: ExpectedState): VerificationResult? {
        val exercise = exercises.firstOrNull { it.expected == expected } ?: return null
        val original = sheet ?: return null
        val now = try {
            reader.read(original.windowId, exercise.target)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val status = FormulaVerifier.verify(original, now, exercise.target, exercise.formula)
        val feedback = when (status) {
            VerificationStatus.SUCCESS -> "Verified ${exercise.formula} in ${exercise.target} on the original worksheet."
            VerificationStatus.UNCERTAIN -> "Cannot read the worksheet or selection. Return to the original workbook and select ${exercise.target}."
            VerificationStatus.FAILURE -> "Return to the original sheet, enter ${exercise.formula} in ${exercise.target}, then reselect ${exercise.target}."
        }
        return VerificationResult(status, UUID.randomUUID().toString(), expected.operation, feedback)
    }

    override suspend fun revision(): TargetRevision? = null
    override fun overlayTarget(binding: BoundSession?): OverlayTarget? {
        val owner = this.binding ?: return null
        if (binding != null && binding != owner) return null
        return object : OverlayTarget {
            override suspend fun locate(): OverlaySnapshot {
                val host = controller ?: return OverlaySnapshot.Unavailable
                if (host.activeModule !== this@ExcelModule) return OverlaySnapshot.Unavailable
                val plan = host.activePlan ?: return OverlaySnapshot.Unavailable
                val step = host.currentStep ?: return OverlaySnapshot.Unavailable
                if (exercises.none { it.expected == step.expectedState }) return OverlaySnapshot.Unavailable
                val original = sheet ?: return OverlaySnapshot.Unavailable
                val region = ExcelProjectionStrategy(original, reader).project(step)?.region
                    ?: return OverlaySnapshot.Unavailable
                // A COM read can finish after a lesson, session or application switch.
                if (host.activeModule !== this@ExcelModule || host.activePlan !== plan || host.currentStep != step) {
                    return OverlaySnapshot.Unavailable
                }
                return OverlaySnapshot.Window(owner.windowId, WindowVisibility.FOREGROUND, 0, 0, region)
            }
            override suspend fun activate(windowId: String) = false
        }
    }

    private data class Exercise(val function: String, val target: ExcelCellTarget, val explanation: String) {
        val formula = "=$function(A1:A3)"
        val outcomeId = "excel.${target.address.lowercase()}.${function.lowercase()}"
        val expected = ExpectedState(VerificationOperation.MODIFY, targetName = target.address,
            targetProperty = "Formula", expectedPropertyValue = formula)

        fun lessonStep() = UserGoalPlanStep(1, "$function A1:A3 in $target",
            "Select $target, type $formula, press Enter, then select $target again and click Verify.",
            targetControlName = target.address, expectedState = expected, skillId = "excel.formulas.${function.lowercase()}",
            conceptualHint = "$explanation A matching number alone is not a formula.",
            targetedOutcomeIds = listOf(outcomeId))
    }

    private companion object {
        val exercises = listOf(
            Exercise("SUM", ExcelCellTarget.B1, "SUM adds the numeric values from A1 through A3."),
            Exercise("AVERAGE", requireNotNull(ExcelCellTarget.parse("B2")), "AVERAGE finds the arithmetic mean of numeric values from A1 through A3."),
            Exercise("MAX", requireNotNull(ExcelCellTarget.parse("B3")), "MAX finds the largest numeric value from A1 through A3.")
        )
    }
}
