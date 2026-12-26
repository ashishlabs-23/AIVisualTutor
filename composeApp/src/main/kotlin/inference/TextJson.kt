package inference

/** Strict, bounded-by-input JSON reader; no regex extraction of nested or escaped content. */
internal object TextJson {
    fun quote(value: String): String = buildString {
        append('"')
        for (c in value) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            else -> if (c < ' ') append("\\u" + c.code.toString(16).padStart(4, '0')) else append(c)
        }
        append('"')
    }

    fun reply(json: String): String? {
        val root = Reader(json).read() as? Map<*, *> ?: return null
        if (root.containsKey("error")) return null
        val choices = root["choices"] as? List<*> ?: return null
        if (choices.size != 1) return null
        val choice = choices.single() as? Map<*, *> ?: return null
        if (choice["finish_reason"] != "stop") return null
        val message = choice["message"] as? Map<*, *> ?: return null
        if (message["role"] != "assistant") return null
        return message["content"] as? String
    }

    private class Reader(private val input: String) {
        private var position = 0
        fun read(): Any? {
            val value = value(0)
            whitespace()
            require(position == input.length)
            return value
        }
        private fun whitespace() { while (position < input.length && input[position] in " \t\r\n") position++ }
        private fun take(c: Char): Boolean {
            whitespace()
            if (position < input.length && input[position] == c) { position++; return true }
            return false
        }
        private fun value(depth: Int): Any? {
            require(depth <= 32)
            whitespace()
            require(position < input.length)
            return when (input[position]) {
                '"' -> string()
                '{' -> {
                    position++
                    val map = linkedMapOf<String, Any?>()
                    if (!take('}')) {
                        do {
                            whitespace()
                            val key = string()
                            require(!map.containsKey(key) && take(':'))
                            map[key] = value(depth + 1)
                        } while (take(','))
                        require(take('}'))
                    }
                    map
                }
                '[' -> {
                    position++
                    val list = mutableListOf<Any?>()
                    if (!take(']')) {
                        do { list += value(depth + 1) } while (take(','))
                        require(take(']'))
                    }
                    list
                }
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }
        private fun literal(text: String, result: Any?): Any? {
            require(input.startsWith(text, position))
            position += text.length
            return result
        }
        private data class NumberValue(val source: String)
        private fun number(): NumberValue {
            val start = position
            if (position < input.length && input[position] == '-') position++
            require(position < input.length)
            if (input[position] == '0') position++ else {
                require(input[position] in '1'..'9')
                while (position < input.length && input[position] in '0'..'9') position++
            }
            if (position < input.length && input[position] == '.') {
                position++
                digits()
            }
            if (position < input.length && input[position] in "eE") {
                position++
                if (position < input.length && input[position] in "+-") position++
                digits()
            }
            // Numbers are never eligible as text content.
            return NumberValue(input.substring(start, position))
        }
        private fun digits() {
            val start = position
            while (position < input.length && input[position] in '0'..'9') position++
            require(position > start)
        }
        private fun string(): String {
            require(position < input.length && input[position++] == '"')
            val result = StringBuilder()
            while (position < input.length) {
                val c = input[position++]
                if (c == '"') {
                    // Reject unpaired surrogates rather than silently replacing private text.
                    var i = 0
                    while (i < result.length) {
                        val ch = result[i++]
                        if (Character.isHighSurrogate(ch)) {
                            require(i < result.length && Character.isLowSurrogate(result[i++]))
                        } else require(!Character.isLowSurrogate(ch))
                    }
                    return result.toString()
                }
                require(c >= ' ')
                if (c != '\\') { result.append(c); continue }
                require(position < input.length)
                result.append(when (val escaped = input[position++]) {
                    '"', '\\', '/' -> escaped
                    'b' -> '\b'
                    'f' -> '\u000c'
                    'n' -> '\n'
                    'r' -> '\r'
                    't' -> '\t'
                    'u' -> {
                        require(position + 4 <= input.length)
                        val hex = input.substring(position, position + 4)
                        require(hex.all { it in "0123456789abcdefABCDEF" })
                        position += 4
                        hex.toInt(16).toChar()
                    }
                    else -> throw IllegalArgumentException()
                })
            }
            throw IllegalArgumentException()
        }
    }
}
