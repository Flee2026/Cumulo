package cumulo.core.model

/**
 * 气泡状态。**只有三态**，且与 `items.status` 的 CHECK 严格一致。
 *
 * ### 为什么砍到三态
 *
 * 原枚举有六态（未开始/进行中/已完成/顺延/已跳过/放弃），其中
 * `ROLLED`（顺延）依赖「计划锚点 + 顺延上限」整套机制，而那套机制随
 * 计划页重写已经删除；`IN_PROGRESS`（进行中）没有任何入口能设置它——
 * 气泡只有"做了/没做"这一个真实状态，分出"做了一半"没有对应的事实。
 *
 * 三态之下，`DONE` 与 `SKIPPED` 的区别是**必须保留**的：
 * 前者会施加该气泡的维度数值，后者不会。用户明确说了不做的事，
 * 不能在第二天变成一条凭空出现的数值增长。
 */
enum class ItemStatus {
    PENDING,
    DONE,
    SKIPPED,
    ;

    /** 终态：不再接受"完成/跳过"之外的流转。 */
    fun isTerminal(): Boolean = this != PENDING
}

/**
 * 实例状态在气泡上的投影。
 *
 * `dismissed`（用户说今天不做）与 `missed`（过期没做）在时间线上
 * 同一条语义：**没完成**。区分它们需要一个新的显示态，
 * 而气泡只有三态（见 [ItemStatus]）——多造一个是界面骗人。
 */
fun OccurrenceStatus.displayStatus(): ItemStatus =
    if (this == OccurrenceStatus.DONE) ItemStatus.DONE else ItemStatus.PENDING
