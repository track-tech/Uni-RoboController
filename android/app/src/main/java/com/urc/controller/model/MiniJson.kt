package com.urc.controller.model

/** 仅用于 bundle.json 的最小 JSON 解析器（纯 JVM，避免依赖 Android org.json stub）。 */
internal object MiniJson {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.value()
        parser.skipWhitespace()
        require(parser.atEnd()) { "JSON 尾部多余字符" }
        return value
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun atEnd() = index >= text.length

        fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        private fun peek(): Char {
            require(index < text.length) { "JSON 意外结束" }
            return text[index]
        }

        fun value(): Any? {
            skipWhitespace()
            return when (peek()) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, result: Any?): Any? {
            require(text.startsWith(word, index))
            index += word.length
            return result
        }

        private fun obj(): Map<String, Any?> {
            index++
            val out = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                index++
                return out
            }
            while (true) {
                skipWhitespace()
                val key = string()
                skipWhitespace()
                require(peek() == ':')
                index++
                out[key] = value()
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return out
                    }
                    else -> error("对象分隔符非法")
                }
            }
        }

        private fun array(): List<Any?> {
            index++
            val out = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                index++
                return out
            }
            while (true) {
                out += value()
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return out
                    }
                    else -> error("数组分隔符非法")
                }
            }
        }

        private fun string(): String {
            require(peek() == '"')
            index++
            val out = StringBuilder()
            while (true) {
                require(index < text.length)
                when (val c = text[index++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        require(index < text.length)
                        when (val esc = text[index++]) {
                            '"', '\\', '/' -> out.append(esc)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                require(index + 4 <= text.length)
                                out.append(text.substring(index, index + 4).toInt(16).toChar())
                                index += 4
                            }
                            else -> error("非法转义 \\$esc")
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun number(): Any {
            val start = index
            if (peek() == '-') index++
            while (index < text.length && text[index].isDigit()) index++
            var float = false
            if (index < text.length && text[index] == '.') {
                float = true
                index++
                while (index < text.length && text[index].isDigit()) index++
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                float = true
                index++
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                while (index < text.length && text[index].isDigit()) index++
            }
            val token = text.substring(start, index)
            require(token.isNotEmpty())
            return if (float) token.toDouble() else token.toLong()
        }
    }
}
