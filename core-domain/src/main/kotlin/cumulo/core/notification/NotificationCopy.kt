package cumulo.core.notification

/**
 * 对客文案**纯陈述**。
 *
 * ### 禁用词表必须版本化
 *
 * 新增词条即规则变更（原来合规的文案会变不合规），所以词表本身是契约。
 *
 * ### 按钮也算文案
 *
 * 文案天然是动词，但动词**不能带建议性修饰**：`完成` ✅ 而 `去完成` ❌
 * （`去`是祈使趋向）、`记得完成` ❌（`记得`是隐藏祈使）、`先完成` ❌（`先`暗示顺序指令）。
 */

enum class BanCategory {
    /** 应该 / 应当 / 必须 / 需要 / 请 / 别 / 勿 */
    OBLIGATION,

    /** 建议 / 推荐 / 不妨 / 试试 / 考虑 / 值得 / 何不 / 要不要 */
    SUGGESTION,

    /** 快来 / 赶紧 / 马上 / 立即 / 现在就 / 快去 / 打开 / 点击 */
    URGE,

    /** 先 / 再 / 然后 / 第一步 / 记得 / 别忘了 */
    SEQUENCE,

    /** 加油 / 再接再厉 / 继续努力 / 你可以 / 你能行 / 别放弃 / 还差一点 / 坚持 */
    EMOTION,

    /** 你真棒 / 太厉害了 / 太懒了 / 你不行 */
    PERSONALITY,
}

data class CopyViolation(val text: String, val hit: String, val category: BanCategory)

object NotificationCopy {

    /** 禁用词表。**加词即规则变更**，需要同步 `docs/SPEC.md` 与回归测试。 */
    val BANNED: Map<BanCategory, List<String>> = mapOf(
        BanCategory.OBLIGATION to listOf(
            "应该", "应当", "必须", "需", "需要", "务必", "请", "别", "不要", "勿"),
        BanCategory.SUGGESTION to listOf(
            "建议", "推荐", "不妨", "试试", "试一", "考虑", "值得", "何不", "要不要", "可不可以"),
        BanCategory.URGE to listOf(
            "快来", "赶紧", "马上", "立即", "现在就", "快去", "快一点", "去做", "打开", "点击",
            "去完成", "去记一笔"),
        BanCategory.SEQUENCE to listOf(
            "先做", "先去", "先", "再", "然后", "第一步", "记得", "别忘了", "别忘"),
        BanCategory.EMOTION to listOf(
            "加油", "再接再厉", "继续努力", "你可以", "你能行", "别放弃", "还差一点", "就差", "坚持"),
        BanCategory.PERSONALITY to listOf(
            "你真棒", "太厉害", "太懒", "你不行"),
    )

    /**
     * 校验一段文案（正文或按钮）。
     *
     * @return 违规项列表；为空即合规。
     */
    fun lint(text: String): List<CopyViolation> {
        val out = ArrayList<CopyViolation>()
        val normalized = text.replace("！", "!").replace("？", "?")

        // 全角已归一为半角，且 `?!` 也包含 `!`，一次判定即可覆盖全部感叹号写法。
        if (normalized.contains("!")) {
            out += CopyViolation(text, "感叹号", BanCategory.EMOTION)
        }
        for ((cat, words) in BANNED) {
            for (w in words) {
                if (normalized.contains(w)) out += CopyViolation(text, w, cat)
            }
        }
        return out
    }

    /** 按钮。`稍后` 是**单个**按钮，档位由前台 Picker 提供。 */
    object Labels {
        const val COMPLETE = "完成"
        const val SNOOZE = "稍后"
        const val SKIP = "跳过"
    }
}
