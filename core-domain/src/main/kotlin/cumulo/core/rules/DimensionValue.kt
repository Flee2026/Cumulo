package cumulo.core.rules

import kotlin.math.floor

/**
 * 维度数值 → 星数 → 等级 → 进度。**全部纯函数，零 Android 依赖。**
 *
 * ### 契约（这就是整个成长模型的全部）
 *
 * ```
 * 一条气泡在每个维度上最多打 5 颗星；没打 = 该维度记 0
 * 累计星数 = 所有已完成的气泡上打过的星数之和
 * 等  级 = floor(累计星数 / 100) + 1        无上限
 * 进度   = 累计星数在本级内已走过的百分比
 * ```
 *
 * ### 为什么等级步长还是 100
 *
 * 上一版是「用户直接填数字，满 100 升 1 级」。这一版输入从**任意数字**
 * 变成 **0..5 颗星**，步长仍然是 100：
 * 一条气泡平均打 3 颗星，约 33 次完成升一级——一天一件的话一个月一级，
 * 与"每天认真记录"的节奏相称。若改成 20（一周一级），两周满级之后就毫无意义。
 *
 * ### 为什么月/年预期被删掉
 *
 * 需求原话：「那种年月等级预期的功能删掉吧，感觉有点多余」。
 * 它带来的成本是**两个互相打架的百分比**：一个按本月累计算，一个按本年累计算，
 * 而累计值只有一份——用户看到的"月进度 78%"与"年进度 41%"之间没有换算关系，
 * 于是两个数字都得解释一遍。现在只留**一条**进度：本级内走了多少。
 */
object DimensionValue {

    /** 升一级需要的星数。与 [Constants.LEVEL_STEP] 同源。 */
    const val STEP = Constants.LEVEL_STEP

    /** 一个维度在一条气泡上最多几颗星。界面上是 5 个可点的星。 */
    const val MAX_STARS = 5

    /**
     * 等级。**没有上限**。
     *
     * 负值夹到 1：五个维度都是正向的，负值只可能来自手工导入或撤销的边界情况，
     * 而"Lv.-3"对用户毫无意义，`Lv.1` 至少还读得懂。
     */
    fun levelOf(totalStars: Double): Int =
        maxOf(1, floor(totalStars / STEP).toInt() + 1)

    /**
     * 库里存的星数 → **实际可显示**的星数（夹到 [MAX_STARS]）。
     *
     * ### 为什么必须夹，而不是加 CHECK 拒掉
     *
     * 上一版允许任意数字，真机库里存在 > 5 的值；`item_dimensions` 至今没有
     * `CHECK (value <= 5)`，就是为了不让迁移在中途撞约束而整体回滚
     * （V3 迁移文件里写了理由）。于是"库里是 7"是**正常的库状态**，
     * 不是损坏数据——显示成 5 颗星，累计值里那多出来的部分仍然留着，
     * 用户回去改一格就归位了。删数据才是不可逆的那一步。
     *
     * 负数夹到 0：同上，"这个维度记 -3 颗星"没有任何可显示的形状。
     */
    fun starsOf(value: Double): Int = when {
        value.isNaN() -> 0
        value <= 0.0 -> 0
        value >= MAX_STARS.toDouble() -> MAX_STARS
        else -> value.toInt()
    }

    /**
     * 本级进度百分比（0..100）。**替代**已删除的 `progressOf(value, targetLevel)`。
     *
     * 与旧版的区别在于**分母不再由用户设**：旧版是"距离我设的 Lv.X 还差多少"，
     * 而目标等级一删，分母就只能是"距离下一级还差多少"——
     * 于是进度恒等于 `本级内已走的比例`，不再有 100% 封顶的可解释性问题。
     *
     * `Lv.1` 尚未攒满一整级时，进度就是已攒的星数百分比；
     * 正好攒满 100 星时是 0%（刚进 Lv.2，本级还没开始攒），这与旧版
     * 「Lv.1 的目标是 100」是同一个取值，但这里它**不再**是"进度 100%"。
     */
    fun levelProgress(totalStars: Double): Int {
        if (totalStars.isNaN() || totalStars <= 0.0) return 0
        val inLevel = totalStars % STEP
        return ((inLevel / STEP) * 100.0).toInt().coerceIn(0, 100)
    }

    /**
     * 剩余到下一级还差多少星。返回值落在 `(0, STEP]`。
     *
     * 只用于展示，不参与任何判定。**不会**返回负数——既然已经越了一级，
     * "还差 -37" 就没有意义。
     */
    fun toNextLevel(totalStars: Double): Double =
        STEP - (totalStars - STEP * floor(totalStars / STEP))

    /**
     * 指定等级与等级内进度（0..99）对应的累计星数。
     *
     * 这是 [levelOf] / [levelProgress] 的逆映射：用户长按进度条或等级时，
     * 只需改其中一个分量，另一个保持当前值。进度 100 不属于本级——
     * 它等价于下一级的 0，因此入口处就夹到 99。
     */
    fun totalStarsFor(level: Int, progressPercent: Int): Double {
        val safeLevel = maxOf(1, level)
        val safeProgress = progressPercent.coerceIn(0, 99)
        return (safeLevel - 1) * STEP + (safeProgress / 100.0) * STEP
    }

    /**
     * 把一批填好的星数累加成最终施加值。
     *
     * - 每格都经 [starsOf] 夹到 0..5：库里可能有越界值，
     *   而**施加**时必须夹一次——否则一次完成就能把一个维度顶到 7 颗星，
     *   下一次再打就还是 5，用户会看到"打了没反应"。
     * - 值为 0 的维度**直接剔除**：留一条 0 会让事件多出一个字段，
     *   而"打了 0 颗"和"没打这一格"在业务上无法区分。
     * - 每个值都经 [Constants.quantize]：不加它，浮点尾差会让
     *   "同一天同一次完成"在重算与增量两条路径上差在第 7 位。
     *
     * **负值会被 [starsOf] 丢弃；撤销不得调用它**，用 [retractDeltas]。
     */
    fun normalizeDeltas(values: Map<String, Double>): Map<String, Double> {
        if (values.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Double>(values.size)
        for ((key, raw) in values) {
            val stars = starsOf(raw)
            if (stars == 0) continue
            out[key] = Constants.quantize(stars.toDouble())
        }
        return out
    }

    /**
     * 撤销用：保留符号与量级，绝不再走 [starsOf]。
     *
     * 完成事件的正 delta 已经在 [normalizeDeltas] 里夹到 `0..5`；
     * 补偿只需要逐项取反。若这里复用归一化，负值会被夹成 0，
     * 撤销事件变成 `deltas={}`，累计值永不回退，完整性修复也无法从事件流重算。
     * 只供补偿事件使用；完成事件仍用 [normalizeDeltas]。
     */
    fun retractDeltas(deltas: Map<String, Double>): Map<String, Double> {
        if (deltas.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Double>(deltas.size)
        for ((key, value) in deltas) {
            val negative = Constants.quantize(-value)
            if (negative != 0.0) out[key] = negative
        }
        return out
    }
}
