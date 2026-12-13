// 连续天数与两个网格都由这里算：早前那一版 `computeContinuity` 直接
// `return sorted.size`（把"条目数量"当"连续天数"），而网格把条目 id 当日期。
package cumulo.core.streak

import java.time.LocalDate

/**
 * 打卡连续与热力网格。**纯函数**，输入只有"哪些日子完成过"与"今天是哪天"。
 *
 * ### 连续天数的定义
 *
 * 「到今天为止，往前数有几个连续完成的日子」。今天还没打卡**不算断**——
 * 一天才过了一半，此时把连续归零会让用户在早上看到"你的 30 天连续没了"，
 * 而它只是还没到晚上。所以今天没完成时从昨天起算。
 *
 * 断档、空集都返回 0（含 `today.minusDays` 越界的情形由 while 自然终止）。
 */
object StreakCalculator {

    fun continuity(doneDates: Set<String>, today: LocalDate): Int {
        var cursor = if (today.toString() in doneDates) today else today.minusDays(1)
        var count = 0
        while (cursor.toString() in doneDates) {
            count++
            cursor = cursor.minusDays(1)
        }
        return count
    }

}