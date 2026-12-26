package privacy

import java.net.URI

/**
 * B1 local dispatch token, not proof of screenshot redaction or learner consent.
 * There is intentionally no cloud factory; B3/B4 must supply a separate reviewed approval flow.
 */
class ApprovedPayload private constructor(
    val destination: URI,
    private val snapshot: ByteArray
) {
    fun bytes(): ByteArray = snapshot.copyOf()

    override fun toString(): String = "ApprovedPayload(localOnly=true, bytes=${snapshot.size})"

    companion object {
        fun local(policy: OutboundPolicy, destination: URI, bytes: ByteArray): ApprovedPayload {
            policy.requireAllowed(destination)
            return ApprovedPayload(destination, bytes.copyOf())
        }
    }
}
