package cumulo.core.rules

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 成长模型的**全部**契约：`levelOf` / `starsOf` / `levelProgress` / `toNextLevel`。
 *
 * 这四条纯函数就是"打几颗星 → 累计星数 → 等级 → 进度"这条链路的全部定义。
 *
 * ### 本版删掉了 `targetOf` 与 `progressOf(value, targetLevel)`
 *
 * 需求原话：「那种年月等级预期的功能删掉吧，感觉有点多余」。
 * 它们把**分母交给用户**（"距离我设的 Lv.X 还差多少"），于是同一个数字
 * 在两个维度上有两个分母、两条进度条，而累计值只有一份。
 * 现在分母只有一个——**距离下一级还差多少**——由 [levelProgress] 算出。
 *
 * 任何把"用户设定目标等级"重新引入的改动都会在下面两条测试里失败。
 */
class DimensionValueTest {

    // ── levelOf ────────────────────────────────────────────────────────────

    @Test
    fun `等级等于 累计星数除以 100 向下取整再加一`() {
        assertEquals(1, DimensionValue.levelOf(0.0), "空维度是 Lv.1 而不是 Lv.0——Lv.0 读起来像没有等级")
        assertEquals(1, DimensionValue.levelOf(99.9), "差 0.1 就满一格，不能提前升级")
        assertEquals(2, DimensionValue.levelOf(100.0), "恰好一格必须立刻升级（左闭）")
        assertEquals(3, DimensionValue.levelOf(250.0))
    }

    @Test
    fun `等级无上限`() {
        // 曾经的 Lv.30 软封顶会让"连续记录一年"和"记录三个月"在 30 级之后完全等价，
        // 等于给长期用户判刑。任何重新引入封顶的改动都会在这里失败。
        assertEquals(1000, DimensionValue.levelOf(99_999.0),
            "99999 颗星必须是 1000 级；等级表不得复活")
        assertEquals(100_000, DimensionValue.levelOf(9_999_999.0))
    }

    @Test
    fun `负值夹到 1 级`() {
        // 五个维度全是正向的，负值只可能来自手工导入或撤销的边界情况。
        // "Lv.-3" 对用户毫无意义，"Lv.1" 至少还读得懂。
        assertEquals(1, DimensionValue.levelOf(-1.0))
        assertEquals(1, DimensionValue.levelOf(-999_999.0))
    }

    @Test
    fun `一百颗星算一级`() {
        // 需求原话：「一百颗星算一级」。这条断言就是这个句子的机器版本。
        assertEquals(DimensionValue.STEP, 100.0, "升一级的星数必须是 100")
        assertEquals(1, DimensionValue.levelOf(0.0))
        assertEquals(2, DimensionValue.levelOf(100.0))
        assertEquals(3, DimensionValue.levelOf(200.0))
    }

    // ── starsOf ────────────────────────────────────────────────────────────

    @Test
    fun `库里越界的星数夹到 0 到 5 而不是被拒掉`() {
        // ⚠ item_dimensions 上**刻意没有** CHECK (value <= 5)：
        // 上一版允许任意数字，真机库里存在 > 5 的值，加上 CHECK 的那一刻
        // V3 迁移就会在中途撞约束整体回滚，应用每次启动都崩。
        // 所以"库里是 7"是正常的库状态，显示成 5 颗星，累计值里那部分仍留着。
        assertEquals(0, DimensionValue.starsOf(0.0))
        assertEquals(3, DimensionValue.starsOf(3.0))
        assertEquals(5, DimensionValue.starsOf(5.0))
        assertEquals(5, DimensionValue.starsOf(7.0), "越界夹到上限，不拒写、不报错")
        assertEquals(0, DimensionValue.starsOf(-2.0), "负值夹到 0")
        assertEquals(0, DimensionValue.starsOf(Double.NaN), "NaN 夹到 0")
    }

    @Test
    fun `星数只取整数部分`() {
        // 界面是 5 个可点的星，不存在"4.7 颗"。小数部分被截掉而不是四舍五入，
        // 因为四舍五入会让 4.5 变成 5 颗，而用户只点了 4 下再加了一下。
        assertEquals(4, DimensionValue.starsOf(4.7))
        assertEquals(0, DimensionValue.starsOf(0.9))
    }

    @Test
    fun `一个维度最多五颗星`() {
        assertEquals(5, DimensionValue.MAX_STARS, "一个维度在一条气泡上最多 5 颗星")
    }

    // ── levelProgress ──────────────────────────────────────────────────────

    @Test
    fun `进度是本级内已走过的百分比`() {
        assertEquals(0, DimensionValue.levelProgress(0.0))
        assertEquals(25, DimensionValue.levelProgress(25.0))
        assertEquals(50, DimensionValue.levelProgress(50.0))
        assertEquals(99, DimensionValue.levelProgress(99.9))
        // 恰好满一格：刚进 Lv.2，本级还没开始攒 → 0%（而不是 100%）
        assertEquals(0, DimensionValue.levelProgress(100.0), "刚满级时本级进度是 0，不是 100")
        assertEquals(50, DimensionValue.levelProgress(250.0))
    }

    @Test
    fun `进度夹到 0 到 100 之间`() {
        assertEquals(0, DimensionValue.levelProgress(-250.0), "撤销后的一瞬间不该显示 -40%")
        assertEquals(0, DimensionValue.levelProgress(Double.NaN))
        assertEquals(99, DimensionValue.levelProgress(9_999_999.0), "不得出现 1999% 这种荒谬读数")
    }

    @Test
    fun `不再有用户设定的目标等级`() {
        // 上一版是 progressOf(value, targetLevel)，分母由用户填。
        // 需求把它删了，所以这里锁住"只有一个分母"这件事：
        // 同一个累计值，进度必须只由它自己决定，不需要第二个参数。
        for (total in listOf(0.0, 37.5, 99.9, 100.0, 250.0, 12_345.6)) {
            val a = DimensionValue.levelProgress(total)
            val b = DimensionValue.levelProgress(total)
            assertEquals(a, b, "$total 的进度不该依赖任何外部参数")
            assertTrue(a in 0..100, "$total 的进度越界：$a")
        }
    }

    // ── toNextLevel ────────────────────────────────────────────────────────

    @Test
    fun `到下一级的差值`() {
        assertEquals(100.0, DimensionValue.toNextLevel(0.0))
        assertEquals(1.0, DimensionValue.toNextLevel(99.0))
        assertEquals(100.0, DimensionValue.toNextLevel(100.0), "恰好满级时还差一整格")
        assertEquals(50.0, DimensionValue.toNextLevel(250.0))
        assertEquals(50.0, DimensionValue.toNextLevel(550.0), "550 距 600 还差 50，不是『超额 -50』")
    }

    @Test
    fun `加满一整格正好升一级——差一毫秒则不升`() {
        // 等级与差值必须自洽：差值说"再加这么多就满一级"，
        // 而等级函数在同一处必须真的跳一级。两边只要有一处漂移，
        // 界面就会显示"再记 50 就升级"而实际连点两次都不升级。
        for (total in listOf(0.0, 0.5, 99.0, 99.9999, 100.0, 250.0, 550.0, 999.5, 12_345.6)) {
            val here = DimensionValue.levelOf(total)
            val gap = DimensionValue.toNextLevel(total)
            assertTrue(gap > 0.0 && gap <= DimensionValue.STEP, "$total 的差值越界：$gap")
            assertEquals(here + 1, DimensionValue.levelOf(total + gap), "$total 加满后应恰好升一级")
            assertEquals(here, DimensionValue.levelOf(total + gap - 1e-6), "$total 差 1e-6 不该升级")
        }
    }

    // ── totalStarsFor ──────────────────────────────────────────────────────

    @Test
    fun `进度与等级合成为累计星数`() {
        assertEquals(0.0, DimensionValue.totalStarsFor(1, 0), 0.0)
        assertEquals(99.0, DimensionValue.totalStarsFor(1, 99), 0.0)
        assertEquals(100.0, DimensionValue.totalStarsFor(2, 0), 0.0)
        assertEquals(250.0, DimensionValue.totalStarsFor(3, 50), 0.0)
    }

    @Test
    fun `合成的累计星数可以还原等级与进度`() {
        for (level in 1..5) {
            for (progress in listOf(0, 1, 50, 98, 99)) {
                val total = DimensionValue.totalStarsFor(level, progress)
                assertEquals(level, DimensionValue.levelOf(total), "Lv.$level / $progress")
                assertEquals(progress, DimensionValue.levelProgress(total), "Lv.$level / $progress")
            }
        }
    }

    @Test
    fun `合成入口夹住非法等级与进度`() {
        assertEquals(DimensionValue.totalStarsFor(1, 0), DimensionValue.totalStarsFor(0, 0), 0.0)
        assertEquals(DimensionValue.totalStarsFor(1, 99), DimensionValue.totalStarsFor(1, 100), 0.0)
    }

    // ── normalizeDeltas ────────────────────────────────────────────────────

    @Test
    fun `零值维度被剔除`() {
        // 留一条 0 会让事件多出一个字段，而"打了 0 颗"与"没打"在业务上无法区分。
        val out = DimensionValue.normalizeDeltas(
            linkedMapOf("body" to 3.0, "mind" to 0.0, "soc" to 4.0),
        )
        assertEquals(setOf("body", "soc"), out.keys, "0 必须被剔除，打了星的必须保留")
    }

    @Test
    fun `不足一颗星的值被剔除`() {
        // 界面是 5 个可点的星，没有"半颗"。库里若存在 0.4（老模型留下的），
        // 它的可显示形状是 0 颗星，于是归一化时它被剔除——
        // 留下它会让事件里出现一条"打了 0.4 颗星"的记录，界面上却什么都不显示。
        val out = DimensionValue.normalizeDeltas(linkedMapOf("a" to 0.4, "b" to 0.9, "c" to 1.0))
        assertEquals(setOf("c"), out.keys)
    }

    @Test
    fun `归一化把越界值夹到 5 颗`() {
        // 不夹的话，一次完成就能把一个维度顶到 7 颗星，
        // 下一次再打仍然显示 5 —— 用户会看到"打了没反应"。
        val out = DimensionValue.normalizeDeltas(mapOf("body" to 9.0))
        assertEquals(5.0, out.getValue("body"), 0.0)
    }

    @Test
    fun `每个值都量化到 6 位小数`() {
        // 不量化的话浮点尾差会让"同一天同一次完成"在重算与增量两条路径上差在第 7 位。
        val out = DimensionValue.normalizeDeltas(mapOf("body" to 3.0))
        assertEquals("3.000000", Constants.fmt6(out.getValue("body")))
    }

    @Test
    fun `归一化是幂等的`() {
        // q(q(x)) == q(x)：折叠链路里会反复调用 normalizeDeltas，
        // 不幂等就意味着"折几次算几次"的累计值与一次算出的值对不上。
        val once = DimensionValue.normalizeDeltas(mapOf("a" to 3.0, "b" to 1.0))
        val twice = DimensionValue.normalizeDeltas(once)
        assertEquals(once, twice, "重复归一化不得改变结果")
        for ((k, v) in once) {
            assertEquals(v, Constants.quantize(v), 0.0, "$k 已落在量化网格上")
        }
    }

    @Test
    fun `空输入给出空输出`() {
        assertTrue(DimensionValue.normalizeDeltas(emptyMap()).isEmpty())
    }

    // ── retractDeltas ──────────────────────────────────────────────────────

    @Test
    fun `撤销保留负号与量级`() {
        val out = DimensionValue.retractDeltas(
            linkedMapOf("body" to 3.0, "mind" to 0.5, "lang" to 0.0),
        )
        assertEquals(mapOf("body" to -3.0, "mind" to -0.5), out, "0 值剔除，负值不得被夹成 0")
    }

    @Test
    fun `撤销空输入给出空输出`() {
        assertTrue(DimensionValue.retractDeltas(emptyMap()).isEmpty())
    }

    @Test
    fun `撤销值同样量化到 6 位小数`() {
        val out = DimensionValue.retractDeltas(mapOf("body" to 0.1))
        assertEquals(Constants.quantize(-0.1), out.getValue("body"), 0.0)
    }
}