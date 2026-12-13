package cumulo.core.event

import cumulo.core.model.Deltas
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `behavior_events.deltas` 的编解码。**事件行不可变，坏数据也改不掉**，
 * 所以这里的容错策略与"正确性"同样重要。
 */
class DeltasTest {

    private val KEYS = listOf("body", "emo", "mind", "act", "lang")
    // ── 排序 ────────────────────────────────────────────────────────────────

    @Test
    fun `encode 按键字典序输出`() {
        // 键序若依赖 map 的遍历顺序，同一份数据在重算与增量两条路径上会得到不同的字节，
        // 于是任何按字节比对幂等键或校验和的机制都会误判成"数据变了"。
        val out = Deltas.encode(linkedMapOf("mind" to 1.5, "body" to 3.0, "emo" to 0.25))
        assertEquals("""{"body":3.000000,"emo":0.250000,"mind":1.500000}""", out)
    }

    @Test
    fun `两种输入顺序给出同一串字节`() {
        val a = Deltas.encode(linkedMapOf("body" to 3.0, "mind" to 1.5, "emo" to 0.25))
        val b = Deltas.encode(linkedMapOf("emo" to 0.25, "mind" to 1.5, "body" to 3.0))
        val c = Deltas.encode(linkedMapOf("mind" to 1.5, "emo" to 0.25, "body" to 3.0))
        assertEquals(a, b, "同一份数据的两种遍历顺序必须给出同一串字节")
        assertEquals(a, c)
        assertEquals(1, listOf(a, b, c).toSet().size)
    }

    @Test
    fun `五个维度全满时仍是严格递增的键序`() {
        val shuffled = linkedMapOf("lang" to 5.0, "act" to 4.0, "mind" to 3.0, "emo" to 2.0, "body" to 1.0)
        val out = Deltas.encode(shuffled)
        val order = Regex("\"([a-z]+)\":").findAll(out).map { it.groupValues[1] }.toList()
        assertEquals(KEYS.sorted(), order, "输出顺序必须是字典序：$out")
    }

    @Test
    fun `空 map 编码为空对象`() {
        assertEquals("{}", Deltas.encode(emptyMap()))
    }

    @Test
    fun `键里的引号与反斜杠被转义`() {
        // 不转义就写不出合法 JSON，而这一行一旦写坏就永远读不回来。
        val out = Deltas.encode(linkedMapOf("a\"b" to 1.0, "c\\d" to 2.0))
        assertTrue(out.contains("""a\"b"""), out)
        assertTrue(out.contains("""c\\d"""), out)
        assertEquals(linkedMapOf("a\"b" to 1.0, "c\\d" to 2.0), Deltas.decode(out), "转义必须可逆")
    }

    // ── 往返 ────────────────────────────────────────────────────────────────

    @Test
    fun `decode 还原 encode 的结果`() {
        val original = linkedMapOf(
            "body" to 3.0, "emo" to -0.5, "mind" to 1.0 / 3.0, "act" to 1.234567,
        )
        val decoded = Deltas.decode(Deltas.encode(original))
        for ((k, v) in original) {
            assertEquals(v, decoded.getValue(k), 1e-6, "维度 $k 的值必须往返一致")
        }
        assertEquals(original.keys.toSet(), decoded.keys.toSet())
    }

    @Test
    fun `decode 保留排序后的键序`() {
        // 键序被保留下来的话，decode → encode 得到的仍是同一串字节。
        val json = Deltas.encode(linkedMapOf("mind" to 1.0, "body" to 2.0))
        val decoded = Deltas.decode(json)
        assertEquals(listOf("body", "mind"), decoded.keys.toList())
        assertEquals(json, Deltas.encode(decoded), "decode → encode 必须回到同一串字节")
    }

    @Test
    fun `负值原样保留`() {
        // 撤销是追加一条取负的事件；符号若在解码时丢失，撤销就变成了再加一次。
        assertEquals("""{"body":-1.500000}""", Deltas.encode(mapOf("body" to -1.5)))
        assertEquals(-1.5, Deltas.decode("""{"body":-1.5}""").getValue("body"))
    }

    // ── 降级 ────────────────────────────────────────────────────────────────

    @Test
    fun `坏 JSON 降级为空 map 而不是抛异常`() {
        // 事件不可变，坏数据一旦写进去就改不掉。让它"读不出来但不影响别人"
        // 比让读取路径整个炸掉要好——后者意味着用户连别的记录都看不到了。
        val broken = listOf(
            null, "", "   ", "{", "}", "{oops", """{"body":}""", """{"body":1}垃圾""",
            "[1,2,3]", """{"body":1,"body":2}""", "not json at all",
        )
        for (bad in broken) {
            assertEquals(emptyMap<String, Double>(), Deltas.decode(bad), "坏输入应降级：'$bad'")
        }
    }

    @Test
    fun `非数值的成员被跳过而不是让整条事件不可读`() {
        // 一条事件里有三个维度，其中一个写成了字符串：
        // 丢掉它，好过让这一整条（以及整个列表页）读不出来。
        val out = Deltas.decode("""{"body":1.5,"note":"跑完","mind":2.0}""")
        assertEquals(linkedMapOf("body" to 1.5, "mind" to 2.0), out)
    }

    @Test
    fun `顶层不是对象时降级`() {
        assertEquals(emptyMap<String, Double>(), Deltas.decode("[1,2,3]"))
        assertEquals(emptyMap<String, Double>(), Deltas.decode("\"body\""))
        assertEquals(emptyMap<String, Double>(), Deltas.decode("42"))
    }
}