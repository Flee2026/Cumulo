package cumulo.core.rules

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 全项目唯一的事实常驻表。**任何模块不得内联这些数字**。
 *
 * ### 为什么这里只剩这么少
 *
 * 原先这里是经验引擎的全部参数（衰减底数、日上限、等级表、EMA、动量、优先级乘区…）。
 * 那些机制连同它们服务的功能一起被删掉了，参数也就没有存在理由：
 *
     * | 已删 | 原参数 | 为什么不需要 |
     * |---|---|---|
     * | 价值衰减 | `VALUE_DECAY_BASE` / `VALUE_MIN` / `VALUE_MAX` | 打几颗星就是几颗，不做指数衰减 |
     * | 维度日上限 | `DAILY_DIM_CAP` | 截断会**静默吃掉用户打的星**：打 100 只进 40 |
     * | 等级查表 | `LEVEL_SOFT_CAP` | 改成「满 100 星升 1 级、无上限」，不再需要查表与封顶 |
     * | 难度乘区 | `PRIORITY_MUL` | 没有中间层可乘 |
     * | 流量维度 | `EMA_ALPHA` / `EMA_INIT` / `FLOW_ALERT_*` | 5 个维度全是存量型，没有"流量" |
     * | 动量 | `MOMENTUM_*` | 没有"顺延"就没有动量 |
     * | 日界 | `DAY_START_HOUR` | 日界固定 00:00，不是设置项 |
     * | 月/年预期 | （在 `dimensions` 表上，随 V3 删除） | 进度改成"本级内走了多少"，只有一个百分比 |
 *
 * 少一个常量不是少一行代码，而是少一条需要维护、需要测试、并且迟早会和别处
 * 悄悄对不上的事实。
 */
object Constants {

    /** 数值网格：所有累加边界都落到 6 位十进制上（幂等 `q(q(x)) == q(x)`）。 */
    const val NUMERIC_SCALE = 6

    /**
     * 升一级需要的星数：**满 [LEVEL_STEP] 颗星升 1 级，无等级上限**。
     *
     * 单位是**星**而不是任意数字：一条气泡每个维度最多 5 颗，
     * 平均打 3 颗的话约 33 次完成升一级。步长没跟着输入单位变，
     * 因为"一个月升一级"这个节奏本身是对的——见 `DimensionValue` 的类注释。
     *
     * 无上限是刻意的：原来的 Lv.30 软封顶会让"连续记录一年"和"记录三个月"
     * 在第 30 级之后完全等价，等于给长期用户判了刑。
     */
    const val LEVEL_STEP = 100.0

    /**
     * 维度总值手动调整的上限。
     *
     * 这是一个防御性边界：总值来自事件累计，用户长按改总值时只允许落在
     * `0..1_000_000`，避免输入一个会让等级/百分比显示溢出的天文数字。
     */
    const val DIMENSION_TOTAL_MAX = 1_000_000.0

    /**
     * OS 侧闹钟硬上限。系统级限制，与业务无关，注册不下就是注册不下。
     */
    const val ALARM_HARD_CAP = 200

    /**
     * 回收站保留期：**3 天**。
     *
     * 过期条目由 `PurgeTrash` 物理删除。这个数是产品裁决而不是用户设置：
     * 回收站的价值是"手滑删了还能找回来"，3 天足够覆盖周末不打开应用的情形，
     * 而让用户配一个保留期，只会制造"我设了 30 天为什么它还在"的新问题。
     */
    const val TRASH_RETENTION_MS = 3L * 24L * 3600L * 1000L

    /**
     * `android_alarms` 里非活跃租约的保留期：**7 天**。
     *
     * `cancelled`（取消 / 注册失败）没有任何业务消费者；`fired` 只用于当日
     * 6 条通知节流，而节流按本地日桶计数。7 天远大于一天，删掉阈值前的行
     * 既不会动到当日计数，也留足了排查「提醒为什么没响」的窗口。
     */
    const val LEASE_RETENTION_MS = 7L * 24L * 3600L * 1000L

    /** 一天有多少分钟。滚轮选择器用它生成分钟列。 */
    const val MINUTE_PER_DAY = 24 * 60

    /** 一小时有多少分钟。 */
    const val MINUTE_PER_HOUR = 60

    /** 滚轮选择器的分钟粒度。 */
    const val MINUTE_STEP = 5

    /**
     * 全项目唯一的格式化出口（6 位小数、Locale.US、`−0.0` 归一为 `0.0`）。
     *
     * `−0.0` 必须归一：二进制浮点的符号在格式化前被抹掉，否则同一个值写进
     * `deltas` 是 `-0.000000`、写进导出文件是 `0.000000`，两条路径 hash 不同，
     * 会被判成"历史被篡改"。
     */
    fun fmt6(x: Double): String {
        val v = if (x == 0.0) 0.0 else x
        return BigDecimal(v).setScale(NUMERIC_SCALE, RoundingMode.HALF_UP).toString()
    }

    /** 把数值钉到网格上。`fmt6` 的 Double 版。 */
    fun quantize(x: Double): Double = fmt6(x).toDouble()
}
