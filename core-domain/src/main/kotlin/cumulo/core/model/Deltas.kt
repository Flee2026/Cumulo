package cumulo.core.model

import cumulo.core.json.JObj
import cumulo.core.json.JNum
import cumulo.core.json.Json
import cumulo.core.rules.Constants

/**
 * `behavior_events.deltas` 的编解码。
 *
 * 形状固定为 `{"body":12.5,"mind":1.0}`——各维度**实际施加**的数值，正负号在值上。
 * 键按字典序输出，这是刻意的：
 *
 * `deltas` 会被写进事件行（不可变）、导出成 md、再导入回库。
 * 若编码顺序依赖 map 的遍历顺序，那么"同一份数据"在重算与增量两条路径上
 * 会得到**不同的字节**，于是任何按字节比对幂等键或校验和的机制都会误判成"数据变了"。
 * 排序把这件事变成不可能。
 */
object Deltas {

    fun encode(deltas: Map<String, Double>): String {
        if (deltas.isEmpty()) return "{}"
        return deltas.entries
            .sortedBy { it.key }
            .joinToString(",", prefix = "{", postfix = "}") { (k, v) ->
                "\"${escape(k)}\":${Constants.fmt6(v)}"
            }
    }

    /**
     * 解码。**任何异常都降级为空 map**。
     *
     * 理由：一条坏事件不该让整个列表页崩掉。
     * 事件不可变，所以坏数据一旦写进去就改不掉（只能追加反向事件），
     * 让它"读不出来但不影响别人"比让它把读取路径整个炸掉要好——
     * 后者意味着用户连别的记录都看不到了。
     */
    fun decode(json: String?): Map<String, Double> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = Json.parse(json) as? JObj ?: return emptyMap()
            val out = LinkedHashMap<String, Double>(obj.map.size)
            for ((k, v) in obj.map) {
                val d = (v as? JNum)?.value ?: continue
                out[k] = d
            }
            out
        }.getOrElse { emptyMap() }
    }

    /** JSON 字符串里的引号与反斜杠必须转义，否则 key 里出现引号就写不出合法 JSON。 */
    private fun escape(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"")
}
