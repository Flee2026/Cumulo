package cumulo.core.time

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 时区与归属日。
 *
 * 铁律（不变式 I3）：`local_date` 由 `(occurredAtUtc, tzName)` 唯一决定，可重算。
 * 改时区偏好只重算投影，**绝不改写历史事实**。
 *
 * ### 日界是自然日 00:00，且**不是设置项**
 *
 * 原先这里有 `dayStartHour`（默认 04:00，熬夜到 02:00 仍算昨天），并在设置页
 * 提供下拉调整。它被删掉了：
 *  - "今天从几点开始"是个需要用户理解的概念，而"今天就是今天"不需要；
 *  - 它同时污染了三处口径（归属日、通知配额桶、日结），每处都得跟着它变；
 *  - 与"0 点之后就算第二天"这条产品定义直接冲突。
 */
object LocalDateResolver {

    /** UTC epoch ms + IANA 时区 → 归属日。0 点整即换日。 */
    fun localDate(occurredAtUtcMs: Long, tzName: String): LocalDate =
        Instant.ofEpochMilli(occurredAtUtcMs)
            .atZone(ZoneId.of(tzName))
            .toLocalDate()

    /**
     * 某归属日的 `[startUtcMs, endUtcMs)`。
     *
     * **不写死 86400000**：夏令时进入日当地钟跳过一小时，日窗只有 23h；
     * 退出日重播一小时，日窗有 25h。硬编码 24h 会让
     *  - 进入日越过真实终点，把属于次日 00:xx 的事件算进当天；
     *  - 退出日终点被推后一小时，次日 00:xx 的事件被重复计入两天。
     *
     * 用真实偏移差算，则两日窗口天然首尾相接。
     * 注意：即使日界改成 00:00，这段逻辑**也不能删**——
     * 「一天的起点」不再随小时偏移，但它仍要跟着时区的 UTC 偏移走。
     */
    fun dayWindow(date: LocalDate, tzName: String): LongRange {
        val zone = ZoneId.of(tzName)
        val startLocal = date.atStartOfDay(zone)
        val startMs = startLocal.toInstant().toEpochMilli()
        val endMs = startLocal.plusDays(1).toInstant().toEpochMilli()
        // 守卫：非法 ZoneId 或极端时区回退下仍不得产出倒挂窗口，
        // 否则上游用它做范围过滤时会把所有事件一次判定为区间外。
        require(endMs > startMs) { "日窗终点必须晚于起点：$startMs → $endMs（$tzName / $date）" }
        return startMs until endMs
    }

    /** 一天内的第几分钟 → `HH:mm`。日程页与气泡上显示的本地时刻。 */
    fun minuteLabel(minute: Int): String {
        require(minute in 0..1439) { "minute 越界: $minute" }
        return String.format("%02d:%02d", minute / 60, minute % 60)
    }

    /** 一天内分钟 + 秒 → 面向用户的时刻；秒为 0 时保持原有紧凑显示。 */
    fun timeLabel(minute: Int, second: Int): String {
        require(minute in 0..1439) { "minute 越界: $minute" }
        require(second in 0..59) { "second 越界: $second" }
        val base = minuteLabel(minute)
        return if (second == 0) base else "$base:%02d".format(second)
    }

    /** 为重复习惯生成完整壁钟锚点，明确包含当地日期和秒。 */
    fun dateTimeLabel(date: LocalDate, minute: Int, second: Int): String {
        require(minute in 0..1439) { "minute 越界: $minute" }
        require(second in 0..59) { "second 越界: $second" }
        return "%sT%02d:%02d:%02d".format(
            date,
            minute / 60,
            minute % 60,
            second,
        )
    }

    /** `HH:mm` → 一天内的第几分钟。非法输入抛异常而不是回落到 0——0 是 00:00，不是"未知"。 */
    fun parseMinuteLabel(label: String): Int {
        val parts = label.split(':')
        require(parts.size == 2) { "时刻格式应为 HH:mm，收到 '$label'" }
        val h = parts[0].toInt()
        val m = parts[1].toInt()
        require(h in 0..23 && m in 0..59) { "时刻越界: '$label'" }
        return h * 60 + m
    }

    /** 某天的 00:00 在指定时区的 UTC 毫秒。 */
    fun startOfDayUtcMs(date: LocalDate, tzName: String): Long =
        date.atStartOfDay(ZoneId.of(tzName)).toInstant().toEpochMilli()

    /**
     * 惰性时区对象版本，供需要保留时分秒的调用方使用（如气泡的 `dueAtUtc`）。
     */
    fun atZone(occurredAtUtcMs: Long, tzName: String): ZonedDateTime =
        ZonedDateTime.ofInstant(Instant.ofEpochMilli(occurredAtUtcMs), ZoneId.of(tzName))
}
