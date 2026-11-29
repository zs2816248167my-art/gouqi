package com.example.shoppinghub.data.tracking

internal object SimpleJson {
    fun parseObject(input: String): Map<String, Any?>? = runCatching {
        val parser = Parser(input)
        val value = parser.readValue()
        value as? Map<String, Any?>
    }.getOrNull()

    fun parseArray(input: String): List<Any?>? = runCatching {
        val parser = Parser(input)
        val value = parser.readValue()
        value as? List<Any?>
    }.getOrNull()

    fun stringifyObject(map: Map<String, String>): String =
        map.entries.joinToString(",", "{", "}") { (k, v) ->
            "\"${escape(k)}\":\"${escape(v)}\""
        }

    private fun escape(text: String): String = buildString(text.length) {
        text.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun readValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) error("Unexpected EOF")
            return when (src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> readNull()
                else -> readNumber()
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++ // {
            val map = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                require(pos < src.length && src[pos] == ':') { "Expected ':'" }
                pos++
                val value = readValue()
                map[key] = value
                skipWhitespace()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == '}') {
                    pos++
                    break
                } else {
                    error("Malformed JSON object")
                }
            }
            return map
        }

        private fun readArray(): List<Any?> {
            pos++ // [
            val list = mutableListOf<Any?>()
            skipWhitespace()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list += readValue()
                skipWhitespace()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == ']') {
                    pos++
                    break
                } else {
                    error("Malformed JSON array")
                }
            }
            return list
        }

        private fun readString(): String {
            require(src[pos] == '"') { "Expected '\"'" }
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) error("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            error("Unterminated string")
        }

        private fun readBoolean(): Boolean = if (src.startsWith("true", pos)) {
            pos += 4
            true
        } else if (src.startsWith("false", pos)) {
            pos += 5
            false
        } else {
            error("Invalid boolean")
        }

        private fun readNull(): Any? {
            require(src.startsWith("null", pos)) { "Invalid null" }
            pos += 4
            return null
        }

        private fun readNumber(): String {
            val start = pos
            while (pos < src.length && src[pos] in "-0123456789.eE+") pos++
            return src.substring(start, pos)
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}
