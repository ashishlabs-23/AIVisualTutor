package privacy

import java.net.URI
import java.net.http.HttpClient

/** B1 gate: no cloud opt-in exists until redaction and preview approval are implemented. */
class OutboundPolicy private constructor(private val pinnedDestination: String?) {
    val cloudEnabled: Boolean get() = false

    fun allows(destination: URI): Boolean =
        isSafeLocalDestination(destination) && destination.toASCIIString() == pinnedDestination

    fun requireAllowed(destination: URI) {
        if (!allows(destination)) throw OutboundPolicyViolation("outbound_destination_blocked")
    }

    /** An absent proxy is NOT safe: it can inherit the JVM's default ProxySelector. */
    fun requireSafeClient(client: HttpClient) {
        if (client.followRedirects() != HttpClient.Redirect.NEVER ||
            client.proxy().orElse(null) !== HttpClient.Builder.NO_PROXY
        ) {
            throw OutboundPolicyViolation("outbound_client_configuration_blocked")
        }
        // HttpClient's default retries do not replay POST; do not accept a JVM override that enables it.
        if (System.getProperty("jdk.httpclient.enableAllMethodRetry")?.equals("true", ignoreCase = true) == true) {
            throw OutboundPolicyViolation("outbound_retry_configuration_blocked")
        }
    }

    override fun toString(): String = "OutboundPolicy(localOnly=true, pinned=${pinnedDestination != null})"

    companion object {
        val DEFAULT: OutboundPolicy = OutboundPolicy(null)

        /** Invalid/remote pins fail closed, without DNS resolution or exception text containing input. */
        fun localOnly(destination: URI): OutboundPolicy =
            if (isSafeLocalDestination(destination)) OutboundPolicy(destination.toASCIIString()) else DEFAULT

        fun localOnly(destination: String?): OutboundPolicy =
            try { destination?.let { localOnly(URI.create(it)) } ?: DEFAULT } catch (_: Exception) { DEFAULT }

        fun isLoopbackTarget(host: String, port: Int): Boolean =
            host in setOf("127.0.0.1", "::1") && port in 1..65535

        private fun isSafeLocalDestination(uri: URI): Boolean =
            uri.scheme == "http" && isLoopbackTarget(uri.host.orEmpty().removeSurrounding("[", "]"), uri.port) && uri.rawUserInfo == null && uri.rawQuery == null &&
                uri.rawFragment == null && !uri.isOpaque && uri.rawPath.startsWith("/") &&
                uri.rawPath.none { it == '\r' || it == '\n' } &&
                !uri.rawPath.contains('%') && !uri.rawPath.contains('\\') &&
                uri.normalize().rawPath == uri.rawPath
    }
}

/** Safe fixed diagnostic only: deliberately does not carry request data or a nested client exception. */
class OutboundPolicyViolation internal constructor(code: String) : SecurityException(code)
