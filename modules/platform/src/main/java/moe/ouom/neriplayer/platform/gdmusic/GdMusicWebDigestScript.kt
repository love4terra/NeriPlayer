package moe.ouom.neriplayer.platform.gdmusic

/**
 * 从站点公开的压缩校验脚本中提取 MD5 轮常量候选。
 *
 * 站点脚本会更新混淆方式，但当前版本把 64 个轮常量作为调用参数的数值表达式
 * 发出。这里不执行远端脚本，只切词并计算“最后一个参数是纯数字表达式”的
 * 调用参数，供 [GdMusicWebDigest.learnConstantsFromScript] 与标准常量表比较。
 */
internal object GdMusicWebDigestScript {
    private enum class Kind { NUMBER, IDENT, STRING, OP }

    private class Tok(val kind: Kind, val text: String, val number: Long = 0L)

    private val MULTI_OPS = arrayOf(
        ">>>=", ">>>", "===", "!==", "**=", "<<=", ">>=", "&&=", "||=", "??=",
        "...", "=>", "==", "!=", "<=", ">=", "&&", "||", "++", "--", "+=", "-=",
        "*=", "/=", "%=", "&=", "|=", "^=", "<<", ">>", "**", "??", "?."
    )

    fun extractNumericCandidates(script: String): Set<Long>? {
        val tokens = tokenize(script) ?: return null
        val stack = ArrayDeque<Int>()
        val candidates = HashSet<Long>()
        for (i in tokens.indices) {
            val text = tokens[i].text
            when (text) {
                "(", "[", "{" -> stack.addLast(i)
                ")", "]", "}" -> {
                    if (stack.isEmpty()) continue
                    val open = stack.removeLast()
                    if (text != ")" || tokens[open].text != "(") continue
                    val before = tokens.getOrNull(open - 1) ?: continue
                    if (before.kind != Kind.IDENT && before.text != ")" && before.text != "]") continue
                    val args = splitArguments(tokens, open + 1, i)
                    if (args.size < 5) continue
                    val last = args.last()
                    val value = NumericExpressionParser(tokens, last.first, last.second).parse() ?: continue
                    candidates.add(value and 0xffffffffL)
                }
            }
        }
        return candidates
    }

    /** args 为 [start, end) token 下标区间。 */
    private fun splitArguments(
        tokens: List<Tok>,
        start: Int,
        end: Int
    ): List<Pair<Int, Int>> {
        val args = ArrayList<Pair<Int, Int>>()
        var depth = 0
        var argStart = start
        for (i in start until end) {
            when (tokens[i].text) {
                "(", "[", "{" -> depth++
                ")", "]", "}" -> depth--
                "," -> if (depth == 0) {
                    args.add(argStart to i)
                    argStart = i + 1
                }
            }
        }
        args.add(argStart to end)
        return args
    }

    private fun tokenize(script: String): List<Tok>? {
        val out = ArrayList<Tok>(script.length / 2)
        var i = 0
        while (i < script.length) {
            val c = script[i]
            if (c.isWhitespace()) {
                i++
                continue
            }
            if (c == '/' && i + 1 < script.length && script[i + 1] == '/') {
                i += 2
                while (i < script.length && script[i] != '\n' && script[i] != '\r') i++
                continue
            }
            if (c == '/' && i + 1 < script.length && script[i + 1] == '*') {
                i += 2
                while (i + 1 < script.length && !(script[i] == '*' && script[i + 1] == '/')) i++
                i += 2
                continue
            }
            if (c == '\'' || c == '"') {
                val quote = c
                i++
                while (i < script.length) {
                    if (script[i] == '\\') {
                        i += 2
                        continue
                    }
                    if (script[i] == quote) {
                        i++
                        break
                    }
                    i++
                }
                out.add(Tok(Kind.STRING, ""))
                continue
            }
            if (c == '`') {
                i++
                while (i < script.length) {
                    if (script[i] == '\\') i += 2
                    else if (script[i] == '`') {
                        i++
                        break
                    } else i++
                }
                out.add(Tok(Kind.STRING, ""))
                continue
            }
            if (c.isDigit() || (c == '.' && i + 1 < script.length && script[i + 1].isDigit())) {
                val start = i
                if (script[i] == '0' && i + 1 < script.length &&
                    (script[i + 1] == 'x' || script[i + 1] == 'X')
                ) {
                    i += 2
                    while (i < script.length && isHexDigit(script[i])) i++
                } else {
                    while (i < script.length && (script[i].isDigit() || script[i] == '.')) i++
                    if (i < script.length && (script[i] == 'e' || script[i] == 'E')) {
                        i++
                        if (i < script.length && (script[i] == '+' || script[i] == '-')) i++
                        while (i < script.length && script[i].isDigit()) i++
                    }
                }
                val literal = script.substring(start, i)
                val number = parseNumber(literal) ?: return null
                out.add(Tok(Kind.NUMBER, literal, number))
                continue
            }
            if (c == '_' || c == '$' || c.isLetter()) {
                val start = i
                i++
                while (i < script.length &&
                    (script[i] == '_' || script[i] == '$' || script[i].isLetterOrDigit())
                ) i++
                out.add(Tok(Kind.IDENT, script.substring(start, i)))
                continue
            }
            var op: String? = null
            for (candidate in MULTI_OPS) {
                if (script.startsWith(candidate, i)) {
                    op = candidate
                    break
                }
            }
            if (op != null) {
                out.add(Tok(Kind.OP, op))
                i += op.length
            } else {
                out.add(Tok(Kind.OP, c.toString()))
                i++
            }
        }
        return out
    }

    private fun isHexDigit(c: Char): Boolean =
        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun parseNumber(literal: String): Long? {
        return try {
            if (literal.startsWith("0x", ignoreCase = true)) {
                literal.substring(2).toLong(16)
            } else {
                literal.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    /** 只接受当前混淆脚本里出现的数字算术表达式（含一元正负号）。 */
    private class NumericExpressionParser(
        private val tokens: List<Tok>,
        private var pos: Int,
        private val end: Int
    ) {
        fun parse(): Long? {
            val value = parseSum() ?: return null
            return if (pos == end) value else null
        }

        private fun parseSum(): Long? {
            var value = parseProduct() ?: return null
            while (pos < end) {
                val op = tokens[pos].text
                if (op != "+" && op != "-") break
                pos++
                val right = parseProduct() ?: return null
                value = if (op == "+") value + right else value - right
            }
            return value
        }

        private fun parseProduct(): Long? {
            var value = parseUnary() ?: return null
            while (pos < end) {
                val op = tokens[pos].text
                if (op != "*" && op != "/" && op != "%") break
                pos++
                val right = parseUnary() ?: return null
                value = when (op) {
                    "*" -> value * right
                    "/" -> if (right == 0L) return null else value / right
                    else -> if (right == 0L) return null else value % right
                }
            }
            return value
        }

        private fun parseUnary(): Long? {
            if (pos >= end) return null
            val text = tokens[pos].text
            if (text == "+" || text == "-") {
                pos++
                val value = parseUnary() ?: return null
                return if (text == "-") -value else value
            }
            if (text == "(") {
                pos++
                val value = parseSum() ?: return null
                if (pos < end && tokens[pos].text == ")") {
                    pos++
                    return value
                }
                return null
            }
            if (tokens[pos].kind != Kind.NUMBER) return null
            val value = tokens[pos].number
            pos++
            return value
        }
    }
}
