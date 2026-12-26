package inference

/** Cooperative controls; production adapters must also enforce timeout and memory limits. */
data class InferenceBudget(val timeoutMillis: Long = 30_000, val maxMemoryBytes: Long) {
    init {
        require(timeoutMillis > 0)
        require(maxMemoryBytes > 0)
    }
}

fun interface CancellationSignal {
    fun isCancelled(): Boolean
}

data class ExecutionControl(
    val budget: InferenceBudget,
    val cancellation: CancellationSignal = CancellationSignal { false }
)

enum class InferenceFailure { UNAVAILABLE, TIMEOUT, CANCELLED, INVALID_OUTPUT }

sealed interface InferenceResult<out T> {
    data class Success<T>(val value: T) : InferenceResult<T>
    data class Failure(val reason: InferenceFailure) : InferenceResult<Nothing>
}

data class PlanRequest(val prompt: String, val schema: String)
/** Untrusted JSON candidate: callers must decode and independently validate it. */
data class PlanCandidate(val json: String)
data class ChatRequest(val prompt: String)

/** An owned, in-memory encoded crop, never an arbitrary file path. */
class LocalImage(encodedBytes: ByteArray) {
    private val bytes = encodedBytes.copyOf()
    init { require(bytes.isNotEmpty()) }
    fun copyBytes(): ByteArray = bytes.copyOf()
}

data class ImageRequest(val image: LocalImage, val question: String)
data class LocateRequest(val image: LocalImage, val target: String)

/** Coordinates are normalized to the supplied crop; guidance is not completion evidence. */
data class GroundingPoint(val x: Double, val y: Double) {
    init {
        require(x.isFinite() && y.isFinite())
        require(x in 0.0..1.0 && y in 0.0..1.0)
    }
}

fun interface LocalPlanner {
    fun plan(request: PlanRequest, control: ExecutionControl): InferenceResult<PlanCandidate>
}

fun interface LocalChatClient {
    fun chat(request: ChatRequest, control: ExecutionControl): InferenceResult<String>
}

fun interface LocalImageAnalyzer {
    fun analyzeImage(request: ImageRequest, control: ExecutionControl): InferenceResult<String>
}

fun interface LocalGroundingClient {
    fun locate(request: LocateRequest, control: ExecutionControl): InferenceResult<GroundingPoint>
}
