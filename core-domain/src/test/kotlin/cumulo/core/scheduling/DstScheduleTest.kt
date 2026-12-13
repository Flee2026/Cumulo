package cumulo.core.scheduling

import java.time.LocalDateTime
import cumulo.core.model.Schedule
import java.time.ZoneId
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * TC-042 / TC-043 / FR-SCH-12：RRULE 在夏令时边界的行为。
 *
 * ### 两个方向的错误都很贵
 *
 * - **不存在时刻（gap）**：spring-forward 当天 02:30 这个墙钟时刻**不存在**。
 *   不处理的后果是提醒在 DST 那天凭空消失一次，且毫无报错。
 * - **重复时刻（fold）**：fall-back 当天 01:30 出现**两次**。
 *   不处理会让同一个待办注册两个闹钟，届时响两次。
 *
 * 项目定案：gap 顺延 1 小时；fold 取第一次（较早的那次）。
 */
class DstScheduleTest {

    private val NY = ZoneId.of("America/New_York")

    @Test
    fun `TC-042 不存在的时刻被识别为 Gap`() {
        // 2024-03-10 02:30 在纽约不存在（02:00 直接跳到 03:00）
        val wall = resolveWall(LocalDateTime.of(2024, 3, 10, 2, 30), NY)
        assertTrue(wall is WallTime.Gap, "2024-03-10 02:30 应被判定为 gap，实际 $wall")
    }

    @Test
    fun `TC-042 Gap 携带顺延后的时刻`() {
        val wall = resolveWall(LocalDateTime.of(2024, 3, 10, 2, 30), NY)
        assertTrue(wall is WallTime.Gap)
        val gap = wall as WallTime.Gap
        // 两层语义，缺一不可：
        //  ① `attempted` 保留用户原本想要的墙钟时刻（02:30），供 UI 解释"这一刻不存在"；
        //  ② `zdt` 是顺延后的真实时刻（03:30），供"顺延 1 小时"这条降级路径使用。
        //  ③ RFC 5545 §3.3.10 要求此类实例 MUST be ignored 且不计入 COUNT——
        //     所以调用方拿到 Gap 后应**跳过**，而不是直接按 zdt 注册。
        assertEquals(LocalDateTime.of(2024, 3, 10, 2, 30), gap.attempted, "attempted 保留原始墙钟")
        assertEquals(3, gap.zdt.hour, "顺延后落在 03:30")
        assertEquals(30, gap.zdt.minute)
    }

    @Test
    fun `TC-043 重复时刻取第一次`() {
        // 2024-11-03 01:30 在纽约出现两次（EDT 与 EST）
        val wall = resolveWall(LocalDateTime.of(2024, 11, 3, 1, 30), NY)
        assertTrue(wall is WallTime.Ok, "重复时刻应判定为 Ok（不报错）")
        val ok = wall as WallTime.Ok
        assertTrue(ok.isFold, "应被标记为本日重复（fold）")
        // 主值取较早一次（B98）；较晚那次由 foldZdt 提供。
        // ⚠ 只注册主值会丢掉第二次：fall-back 当天 01:30 出现两次，
        // 用户只设了一个提醒却只响一次——另一半被静默吞掉。
        val earlier = ok.zdt
        val later = ok.foldZdt
        assertTrue(later != null, "重叠时必须给出较晚那次，否则会丢提醒")
        assertTrue(earlier.toInstant().isBefore(later!!.toInstant()), "主值必须早于另一次")
    }

    @Test
    fun `正常时刻既非 Gap 也非 Fold`() {
        val wall = resolveWall(LocalDateTime.of(2024, 6, 1, 12, 0), NY)
        assertTrue(wall is WallTime.Ok)
        assertTrue(!(wall as WallTime.Ok).isFold)
    }

    @Test
    fun `重复排期保留秒级时刻`() {
        val start = LocalDateTime.of(2024, 1, 1, 2, 30, 42)
        val zone = ZoneId.of("Asia/Shanghai")
        val after = LocalDateTime.of(2024, 1, 1, 0, 0).atZone(zone).toInstant().toEpochMilli()
        val next = SchedulePlanner.nextInstance(
            schedule = Schedule(
                id = "seconds",
                itemId = "seconds",
                startLocal = start.toString(),
                anchorTz = zone.id,
                repeat = RepeatSpec.daily(),
            ),
            afterUtcMs = after,
        )
        assertTrue(next is NextInstance.Found, "秒级壁钟时刻应能排出实例：$next")
        val instance = (next as NextInstance.Found).instance
        assertEquals(
            start.atZone(zone).toInstant().toEpochMilli(),
            instance.dueUtcMs,
            "秒级壁钟时刻必须精确保留",
        )
    }

    @Test
    fun `中国在 DST 边界不存在 gap`() {
        // 中国不实行夏令时，任何墙钟时刻都是唯一且存在的
        val shanghai = ZoneId.of("Asia/Shanghai")
        for (h in 0..23) {
            val w = resolveWall(LocalDateTime.of(2024, 3, 10, h, 30), shanghai)
            assertTrue(w is WallTime.Ok, "上海 $h:30 不应是 gap")
        }
    }

    @Test
    fun `展开出来的候选在 DST 日不丢失也不重复`() {
        // 02:30 由 startLocal 直接表达。展开产出的是**壁钟序列**，
        // 是否 gap 由 resolveWall 判——所以 DST 当天那一格仍必须在候选里，
        // 剔除必须发生在 resolveWall 之后，否则就是静默丢提醒。
        val cands = expandRepeat(
            spec = RepeatSpec.daily(),
            startLocal = LocalDateTime.of(2024, 3, 8, 2, 30),
            fromLocal = LocalDateTime.of(2024, 3, 8, 0, 0),
            limit = 5,
        )
        assertTrue(cands.any { it.toLocalDate() == java.time.LocalDate.of(2024, 3, 10) },
            "DST 当天的候选不应被静默剔除——剔除应发生在 resolveWall 之后")

        // 而整条链路上，gap 确实被跳过一次且不占 ordinal：
        val gapCount = cands.count { resolveWall(it, NY) is WallTime.Gap }
        assertEquals(1, gapCount, "5 天里恰好 1 天是 gap")
    }

    @Test
    fun `最小粒度是天——不存在子日级重复`() {
        // 需求给的三个滚轮里最细的也是"天"。子日级重复（分钟/小时）连同
        // 窗口降级闹钟一起删掉了，所以 RepeatSpec 里没有任何子日参数。
        assertTrue(RepeatSpec.NONE.isNone)
        assertTrue(RepeatSpec(days = 1) != RepeatSpec.NONE, "每天 = 0 年 0 月 1 天")
        assertEquals(AlarmKind.EXACT, SchedulePlanner.kindOf(),
            "不存在子日级重复 ⇒ 闹钟种类恒为精确，没有 FREQ 分支")
    }
}
