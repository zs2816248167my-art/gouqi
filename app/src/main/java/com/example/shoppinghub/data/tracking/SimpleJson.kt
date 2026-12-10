package com.example.shoppinghub.data.tracking

internal object SimpleJson {
    @Suppress("UNCHECKED_CAST")
    fun parseObject(input: String): Map<String, Any?>? = runCatching { Parser(input).readValue() as? Map<String, Any?> }.getOrNull()
    fun parseArray(input: String): List<Any?>? = runCatching { Parser(input).readValue() as? List<Any?> }.getOrNull()
    fun stringifyObject(map: Map<String, String>): String =
        map.entries.joinToString(",", "{", "}") { (k, v) -> "\"${escape(k)}\":\"${escape(v)}\"" }

    private fun escape(text: String): String = buildString(text.length) {
        text.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\"); '"' -> append("\\\"")
                '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun readValue(): Any? {
            skipWs()
            if (pos >= src.length) error("Unexpected EOF")
            return when (src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> { require(src.startsWith("null", pos)) { "Invalid null" }; pos += 4; null }
                else -> { val s = pos; while (pos < src.length && src[pos] in "-0123456789.eE+") pos++; src.substring(s, pos) }
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++
            val map = linkedMapOf<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') { pos++; return map }
            while (pos < src.length) {
                skipWs(); val key = readString(); skipWs()
                require(pos < src.length && src[pos] == ':') { "Expected ':'" }
                pos++; map[key] = readValue(); skipWs()
                when {
                    pos < src.length && src[pos] == ',' -> pos++
                    pos < src.length && src[pos] == '}' -> { pos++; break }
                    else -> error("Malformed JSON object")
                }
            }
            return map
        }

        private fun readArray(): List<Any?> {
            pos++
            val list = mutableListOf<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') { pos++; return list }
            while (pos < src.length) {
                list += readValue(); skipWs()
                when {
                    pos < src.length && src[pos] == ',' -> pos++
                    pos < src.length && src[pos] == ']' -> { pos++; break }
                    else -> error("Malformed JSON array")
                }
            }
            return list
        }

        private fun readString(): String {
            require(src[pos] == '"') { "Expected '\"'" }
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                when (val ch = src[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) error("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> { sb.append(src.substring(pos, pos + 4).toInt(16).toChar()); pos += 4 }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            error("Unterminated string")
        }

        private fun readBoolean(): Boolean = when {
            src.startsWith("true", pos) -> { pos += 4; true }
            src.startsWith("false", pos) -> { pos += 5; false }
            else -> error("Invalid boolean")
        }

        private fun skipWs() { while (pos < src.length && src[pos].isWhitespace()) pos++ }
    }
}
