package privacy

/** Heuristics, not a claim that arbitrary secrets or personal information can be detected. */
enum class SensitiveTextKind { EMAIL, PASSWORD, ACCOUNT, KEY, USER_MARKED }

/**
 * Deliberately over-classifies labels, even without a value. Callers must tag protected fields
 * independently of their text (for example a password value with no nearby label).
 * Matches across whitespace so adjacent OCR tokens may be classified together.
 */
class SensitiveTextClassifier {
    fun classify(text: String): Set<SensitiveTextKind> = buildSet {
        if (text.contains('@')) add(SensitiveTextKind.EMAIL)
        if (password.containsMatchIn(text)) add(SensitiveTextKind.PASSWORD)
        if (account.containsMatchIn(text)) add(SensitiveTextKind.ACCOUNT)
        if (key.containsMatchIn(text) || keyValue.containsMatchIn(text)) add(SensitiveTextKind.KEY)
    }

    private val password = Regex("\\b(password|passphrase|passwd|pwd|pin)\\b", RegexOption.IGNORE_CASE)
    private val account = Regex(
        "\\b(account|acct|iban|routing|credit\\s*card|debit\\s*card|bank)\\b|(?:\\d[ -]?){8,}",
        RegexOption.IGNORE_CASE
    )
    private val key = Regex(
        "\\b(api[\\s_-]*key|access[\\s_-]*key|private[\\s_-]*key|secret[\\s_-]*key|" +
            "encryption[\\s_-]*key|ssh[\\s_-]*key|key|token|bearer|secret|credential[s]?)\\b|" +
            "-----BEGIN[ -].*?KEY-----",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val keyValue = Regex(
        "\\b(?:sk-[A-Za-z0-9_-]+|AKIA[A-Z0-9]+|gh[pousr]_[A-Za-z0-9_]+)\\b|" +
            "\\b(?=[A-Za-z0-9_+/=-]{24,}\\b)(?=[A-Za-z0-9_+/=-]*[A-Za-z])" +
            "(?=[A-Za-z0-9_+/=-]*[0-9])[A-Za-z0-9_+/=-]{24,}"
    )
}

/** No arbitrary metadata, source path, telemetry or raw logs are accepted by this allowlist. */
enum class SanitizedContextField { GOAL, STEP_TITLE, STEP_INSTRUCTION, CHAT_MESSAGE, WINDOW_TITLE, OCR_TEXT }

data class ContextText(
    val field: SanitizedContextField,
    val text: String,
    val tags: Set<SensitiveTextKind> = emptySet()
) {
    override fun toString() = "ContextText(field=$field, text=<omitted>)"
}

data class SanitizedContextText(val field: SanitizedContextField, val text: String)

/**
 * Removes the ENTIRE field if any sensitive indicator is found, rather than guessing where a
 * value ends. This also removes multiline private keys and label/value pairs split by newlines.
 * Untagged, unrecognized secrets and paths are not guaranteed to be removed: callers must never
 * put source paths/logs into this API. This value is not approval for any outbound destination.
 */
class ContextSanitizer(private val classifier: SensitiveTextClassifier = SensitiveTextClassifier()) {
    fun sanitize(text: String, tags: Set<SensitiveTextKind> = emptySet()): String =
        if (tags.isNotEmpty() || classifier.classify(text).isNotEmpty()) REDACTED else text

    fun sanitize(fields: List<ContextText>): List<SanitizedContextText> = fields.map {
        SanitizedContextText(it.field, sanitize(it.text, it.tags))
    }

    companion object {
        const val REDACTED = "[REDACTED]"
    }
}
