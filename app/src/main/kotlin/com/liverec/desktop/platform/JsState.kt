package com.liverec.desktop.platform

/**
 * 从 HTML/JS 脚本片段中按括号配对提取完整的 JS 对象字面量，跳过单/双引号字符串内的花括号。
 */
internal fun extractBalancedJsObject(text: String, openBraceAt: Int): String? {
    if (openBraceAt < 0 || openBraceAt >= text.length || text[openBraceAt] != '{') return null

    var depth = 0
    var quoteChar: Char? = null
    var escaped = false

    for (i in openBraceAt until text.length) {
        val c = text[i]
        if (quoteChar != null) {
            if (escaped) {
                escaped = false
            } else if (c == '\\') {
                escaped = true
            } else if (c == quoteChar) {
                quoteChar = null
            }
            continue
        }

        when (c) {
            '"', '\'' -> quoteChar = c
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) return text.substring(openBraceAt, i + 1)
            }
        }
    }
    return null
}

/**
 * 将 JS 对象字面量中的非标准 JSON token（`undefined`、`NaN`、`Infinity`、`+Infinity`、`-Infinity`
 * 与单引号字符串）清洗为合法 JSON，保持引号内文本原样。
 */
internal fun sanitizeJsObjectLiterals(text: String): String {
    val out = StringBuilder(text.length)
    var quoteChar: Char? = null
    var escaped = false
    var i = 0

    while (i < text.length) {
        val c = text[i]

        if (quoteChar != null) {
            when (quoteChar) {
                '"' -> {
                    out.append(c)
                    when {
                        escaped -> escaped = false
                        c == '\\' -> escaped = true
                        c == '"' -> quoteChar = null
                    }
                }
                '\'' -> {
                    when {
                        escaped -> {
                            escaped = false
                            if (c == '\'') {
                                out.append('\'')
                            } else {
                                out.append('\\').append(c)
                            }
                        }
                        c == '\\' -> escaped = true
                        c == '\'' -> {
                            out.append('"')
                            quoteChar = null
                        }
                        c == '"' -> out.append("\\\"")
                        else -> out.append(c)
                    }
                }
            }
            i++
            continue
        }

        if (c == '"' || c == '\'') {
            quoteChar = c
            out.append('"')
            i++
            continue
        }

        val tokenLen = matchNonJsonNumericOrUndefined(text, i)
        if (tokenLen > 0) {
            out.append("null")
            i += tokenLen
            continue
        }

        out.append(c)
        i++
    }
    return out.toString()
}

private fun matchNonJsonNumericOrUndefined(text: String, at: Int): Int {
    val prevOk = at == 0 || (!isJsIdentChar(text[at - 1]) && text[at - 1] != '.')
    if (!prevOk) return 0

    val c = text[at]
    if ((c == '-' || c == '+') && text.startsWith("Infinity", at + 1)) {
        val end = at + 1 + "Infinity".length
        val nextOk = end >= text.length || !isJsIdentChar(text[end])
        val valueBoundary = at == 0 || text[at - 1] in charArrayOf(':', ',', '[', '(', '=', ' ', '\t', '\n', '\r')
        return if (nextOk && valueBoundary) "Infinity".length + 1 else 0
    }

    val literal = when {
        text.startsWith("undefined", at) -> "undefined"
        text.startsWith("NaN", at) -> "NaN"
        text.startsWith("Infinity", at) -> "Infinity"
        else -> return 0
    }
    val end = at + literal.length
    val nextOk = end >= text.length || !isJsIdentChar(text[end])
    return if (nextOk) literal.length else 0
}

private fun isJsIdentChar(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '$'
