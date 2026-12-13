package cumulo.core.json

import java.math.BigDecimal

/**
 * 极简 JSON 解析（`core-domain` 是纯 JVM，不引任何 JSON 库）。
 *
 * 成就 DSL 与导入验证共享此解析器，避免为相同 JSON 格式维护两份代码。
 * 只实现调用方需要的语法与校验。
 */

sealed interface JsonValue

data class JObj(val map: Map<String, JsonValue>) : JsonValue
data class JArr(val list: List<JsonValue>) : JsonValue
data class JStr(val value: String) : JsonValue
data class JNum(
    /** 精确值；避免 `0.1` 这类二进制浮点失真。 */
    val exact: BigDecimal,
) : JsonValue {
    /** 数值的有效有限双精度值；非有限值已在解析期拒绝。 */
    val value: Double = exact.toDouble()
}
data class JBool(val value: Boolean) : JsonValue
object JNull : JsonValue

/** 解析失败。携带位置，便于指出规则里哪一段写错了。 */
class JsonError(message: String, pos: Int) : IllegalArgumentException("$message (位置 $pos)")

object Json {

    fun parse(text: String): JsonValue {
        val p = Parser(text)
        val v = p.value()
        p.skipWs()
        if (!p.atEnd()) throw JsonError("末尾有多余内容", p.i)
        return v
    }

    /** 嵌套深度上限。 */
    private const val MAX_DEPTH = 100

    private class Parser(val s: String) {
        var i = 0

        fun atEnd() = i >= s.length

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun expect(c: Char) {
            skipWs()
            if (atEnd() || s[i] != c) throw JsonError("期望 '$c'", i)
            i++
        }

        var depth = 0

        fun value(): JsonValue {
            // 深度上限：畸形/恶意输入会栈溢出。成本 3 行，值得一加。
            if (++depth > MAX_DEPTH) throw JsonError("嵌套过深（上限 $MAX_DEPTH）", i)
            try {
                return value0()
            } finally {
                depth--
            }
        }

        private fun value0(): JsonValue {
            skipWs()
            if (atEnd()) throw JsonError("意外结束", i)
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> JStr(string())
                't' -> literal("true", JBool(true))
                'f' -> literal("false", JBool(false))
                'n' -> literal("null", JNull)
                else -> num()
            }
        }

        private fun literal(word: String, v: JsonValue): JsonValue {
            if (!s.startsWith(word, i)) throw JsonError("非法字面量", i)
            i += word.length
            return v
        }

        private fun obj(): JsonValue {
            expect('{')
            val map = LinkedHashMap<String, JsonValue>()
            // 记录首个重复键的位置，把“后值覆盖前值”的静默数据丢失转成显式错误。
            val firstSeen = LinkedHashMap<String, Int>()
            skipWs()
            if (!atEnd() && s[i] == '}') { i++; return JObj(map) }
            while (true) {
                skipWs()
                val k = string()
                val keyPos = i - 1
                expect(':')
                val previous = map.put(k, value())
                if (previous != null) {
                    val first = firstSeen.getValue(k)
                    throw JsonError(
                        "对象中存在重复键 '$k'（首次位于 $first，重复位于 $keyPos）",
                        keyPos,
                    )
                }
                firstSeen[k] = keyPos
                skipWs()
                if (atEnd()) throw JsonError("对象未闭合", i)
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return JObj(map) }
                    else -> throw JsonError("期望 ',' 或 '}'", i)
                }
            }
        }

        private fun arr(): JsonValue {
            expect('[')
            val list = ArrayList<JsonValue>()
            skipWs()
            if (!atEnd() && s[i] == ']') { i++; return JArr(list) }
            while (true) {
                list += value()
                skipWs()
                if (atEnd()) throw JsonError("数组未闭合", i)
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return JArr(list) }
                    else -> throw JsonError("期望 ',' 或 ']'", i)
                }
            }
        }

        private fun string(): String {
            skipWs()
            if (atEnd() || s[i] != '"') throw JsonError("期望字符串", i)
            i++
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) throw JsonError("字符串未闭合", i)
                when (val c = s[i]) {
                    '"' -> { i++; return sb.toString() }
                    '\\' -> {
                        i++
                        if (atEnd()) throw JsonError("转义符后无内容", i)
                        when (s[i]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 >= s.length) throw JsonError("\\u 需要 4 位十六进制", i)
                                // JSON 的 \u 固定 4 位十六进制 = 恰好一个 UTF-16 代码单元，
                                // 而 Kotlin String 本身就是 UTF-16：emoji 写成 \uD83D\uDE00
                                // 时，两次 append(Char) 得到的就是正确的代理对。
                                sb.append(s.substring(i + 1, i + 5).toInt(16).toChar())
                                i += 4
                            }
                            else -> throw JsonError("非法转义 \\${s[i]}", i)
                        }
                        i++
                    }
                    else -> { sb.append(c); i++ }
                }
            }
        }

        private fun num(): JsonValue {
            skipWs()
            val start = i
            if (!atEnd() && (s[i] == '-' || s[i] == '+')) i++
            while (!atEnd() && (s[i].isDigit() || s[i] in "eE+-.")) i++
            if (start == i) throw JsonError("非法数字", i)
            // 保留原始片段：后续序列化用它往返，可避免 0.1、大整数等精度失真。
            val text = s.substring(start, i)
            // `toBigDecimal` 拒绝 NaN/Infinity，也拒绝非法字面量；
            // 这是共享解析器的唯一拦截点，因此不再依赖仅位于导出侧的校验。
            val exact = text.toBigDecimalOrNull()
                ?: throw JsonError("非法数字 '$text'", start)
            // 与 Double 双向无损才允许进入浮点计算路径；
            // 否则 `"1e400"` 等会经 `toDouble` 变成 Infinity，
            // 成就 DSL 用 `gte` 比较时恒真，导致规则永久满足。
            val asDouble = exact.toDouble()
            // 数值相等（而非 equals）：`BigDecimal.equals` 对 scale 敏感，
            // `1` (scale 0) 与 `1.0` (scale 1) 会被判不等，导致整数文本全部被误拒。
            if (!asDouble.isFinite() || exact.compareTo(asDouble.toBigDecimal()) != 0) {
                throw JsonError("数值越界或无法精确表示 '$text'", start)
            }
            return JNum(exact = exact)
        }
    }
}

/** 取值辅助。类型不符返回 `null`，由调用方决定是报错还是按缺值处理。 */
object JsonView {
    fun str(v: JsonValue?): String? = (v as? JStr)?.value
    fun num(v: JsonValue?): Double? = (v as? JNum)?.value
    fun bool(v: JsonValue?): Boolean? = (v as? JBool)?.value
}
