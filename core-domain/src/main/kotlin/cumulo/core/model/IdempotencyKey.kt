package cumulo.core.model

import java.security.MessageDigest
import java.util.Locale

/**
 * T05：幂等键。
 *
 *   key = subjectId | localDate | 方向 | clientOpId
 *
 * **`source` 不在键里**（冲突 C-12）：同一事实从不同入口进入
 * （时间线气泡 / 通知按钮 / 底栏新建）必须被识别为同一条，
 * 否则"一次完成只计一次"这条保证形同虚设。source 仅作审计。
 *
 * ### 方向为什么留在键里
 *
 * 原设计用 `direction`（UP/DOWN）区分"给某维度加分"与"扣分"，
 * 让同一天同一对象可以既加又扣。计量体系退役后**方向不再是一个字段**——
 * 正负号落在 `deltas` 的值上——但键的形状保留了这个位置：
 * 键的**结构**是契约的一部分，改它会让所有历史事件的键与新算法算出的键不一致，
 * 于是旧事件全部失去幂等匹配（表现为"撤销了一次历史完成，结果又多记了一条"）。
 *
 * ### 确定性约束（I6 的根基）
 *
 * 幂等键必须**从输入事实确定性派生**，绝不能用 `UUID.randomUUID()` 之类运行时随机源。
 * 原因：回放引擎要求"同一事件流 → 同一状态"。若键含随机成分，同一输入重放两次会
 * 得到不同键，幂等判定失效——同一条事件会被当作新事件重复计入。
 */
object IdempotencyKey {

    /** 方向占位。保留位置但恒为 `0`：字段本身已随计量体系退役。 */
    const val DIRECTION_NEUTRAL = 0

    fun of(
        subjectId: String,
        localDate: String,
        direction: Int = DIRECTION_NEUTRAL,
        clientOpId: String,
    ): String = listOf(subjectId, localDate, direction.toString(), clientOpId).joinToString("|")

    /**
     * 确定性派生的 clientOpId。
     *
     * 为什么不用 UUID.randomUUID()：随机源会污染纯函数可重放性——
     * 同一输入重放得到不同键，幂等失效，同一事件被重复计入。
     *
     * 派生方式：对 `(subjectId, seq, clientOpId)` 求 SHA-256，取前 16 位 hex。
     * `clientOpId` 为空时退化为仅由 `(subjectId, seq)` 派生，
     * 保证同一事实永不漂移。
     */
    fun newClientOpId(
        subjectId: String = "",
        seq: Long = 0L,
        clientOpId: String = "",
    ): String {
        val raw = "$subjectId|$seq|$clientOpId"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
            .substring(0, 16)
    }
}
