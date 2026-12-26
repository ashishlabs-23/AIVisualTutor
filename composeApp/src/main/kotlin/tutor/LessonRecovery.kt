package tutor

import adapter.TutorialModule
import androidx.compose.runtime.*
import context.ExpectedState
import context.ObservedState
import context.VerificationRun
import context.VerificationStatus
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

interface LessonRecovery {
    val state: ClosedLoopRecoveryState
    val policy: RecoveryPolicy
    suspend fun verifyActiveStep(): ClosedLoopRecoveryState
    suspend fun autoVerifyActiveStep(): ClosedLoopRecoveryState = verifyActiveStep()
    suspend fun captureBaseline(): VerificationRun? = null
    fun matches(expected: ExpectedState, observed: ObservedState): Boolean = false
    fun getAttemptsForStep(stepIndex: Int): List<StepRecoveryAttempt>
    fun getVerifiedFailuresCount(stepIndex: Int): Int
    fun retryStep(): Boolean
    fun resetStepAttempts(stepIndex: Int)
    fun cancelVerification()
    fun dismiss()
    fun reset()
    fun onStepChanged(newStepIndex: Int)
    fun isStale(reqId: String, stepIndex: Int, planId: String?): Boolean
}

/** The active module alone supplies evidence. Missing observations never count as success. */
class ModuleRecovery(private val controller: TutorController, private val module: TutorialModule?) : LessonRecovery {
    override val policy = RecoveryPolicy()
    override var state: ClosedLoopRecoveryState by mutableStateOf(ClosedLoopRecoveryState.NotStarted)
        private set
    private val session = controller.sessionContext.sessionId
    private val attempts = mutableMapOf<Int, MutableList<StepRecoveryAttempt>>()
    private var request: String? = null
    private fun attached() = session == controller.sessionContext.sessionId && module === controller.activeModule
    override fun isStale(reqId: String, stepIndex: Int, planId: String?) = !attached() || request != reqId ||
        controller.state.currentStepIndex != stepIndex || controller.activePlan?.planId != planId
    override fun getAttemptsForStep(stepIndex: Int) = attempts[stepIndex]?.toList().orEmpty()
    override fun getVerifiedFailuresCount(stepIndex: Int) = getAttemptsForStep(stepIndex).count {
        it.verificationResult.status == VerificationStatus.FAILURE
    }
    override suspend fun verifyActiveStep(): ClosedLoopRecoveryState {
        if (!attached()) return ClosedLoopRecoveryState.Cancelled()
        if (request != null) return state
        val step = controller.currentStep
        val expected = step?.expectedState
        val index = controller.state.currentStepIndex
        val plan = controller.activePlan?.planId
        val id = UUID.randomUUID().toString()
        if (module == null || step == null || expected == null) {
            state = ClosedLoopRecoveryState.NeedsMoreEvidence(id, index,
                "Manual check only. This action cannot be verified automatically.", canRetry = false)
            return state
        }
        if (getVerifiedFailuresCount(index) >= policy.maxVerifiedFailuresPerStep) return state
        request = id
        state = ClosedLoopRecoveryState.Verifying(id, index, step.title)
        try {
            val result = try { module.verify(expected) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            currentCoroutineContext().ensureActive()
            if (isStale(id, index, plan) || controller.currentStep != step) return ClosedLoopRecoveryState.Cancelled()
            if (result == null || result.operation != expected.operation) {
                state = ClosedLoopRecoveryState.NeedsMoreEvidence(id, index, "Cannot verify this target. Check the selected window.")
                return state
            }
            val history = attempts.getOrPut(index) { mutableListOf() }
            if (result.status != VerificationStatus.UNCERTAIN) history += StepRecoveryAttempt(
                stepIndex = index, stepId = step.id, attemptNumber = history.size + 1,
                verificationResult = result, observedState = null, mismatchCategory = null, recommendation = null)
            val next = when (result.status) {
                VerificationStatus.SUCCESS -> ClosedLoopRecoveryState.VerifiedSuccess(id, index, step.title, result, result.explanation)
                VerificationStatus.UNCERTAIN -> ClosedLoopRecoveryState.NeedsMoreEvidence(id, index, result.explanation)
                VerificationStatus.FAILURE -> if (getVerifiedFailuresCount(index) >= policy.maxVerifiedFailuresPerStep)
                    ClosedLoopRecoveryState.RetryLimitReached(index, step.title, getVerifiedFailuresCount(index), null, result.explanation)
                else ClosedLoopRecoveryState.VerifiedFailure(id, index, step.title, result, null, history.size)
            }
            state = next
            controller.recordVerificationResult(result, expected)
            return next
        } catch (cancelled: CancellationException) {
            if (request == id) cancelVerification()
            throw cancelled
        } finally { if (request == id) request = null }
    }
    override fun cancelVerification() { request = null; state = ClosedLoopRecoveryState.Cancelled() }
    override fun dismiss() { request = null; state = ClosedLoopRecoveryState.NotStarted }
    override fun reset() { attempts.clear(); dismiss() }
    override fun resetStepAttempts(stepIndex: Int) { attempts.remove(stepIndex); dismiss() }
    override fun retryStep() = attached() && controller.currentStep != null &&
        getVerifiedFailuresCount(controller.state.currentStepIndex) < policy.maxVerifiedFailuresPerStep
    override fun onStepChanged(newStepIndex: Int) {
        dismiss()
        controller.currentStep?.let { state = ClosedLoopRecoveryState.AwaitingLearnerAction(newStepIndex, it.title, it.expectedState) }
    }
}
