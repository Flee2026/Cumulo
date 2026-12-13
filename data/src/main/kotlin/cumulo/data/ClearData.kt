package cumulo.data

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.data.repo.SettingsRepository

/**
 * 清空数据 / 重置软件数据。
 *
 * ### 两个动作的区别只有一处，但那一处正是它存在的理由
 *
 * - [clearAll] —— 清空业务数据，**保留**用户定义的维度
 * - [resetToDefaults] —— 清空业务数据，**并**把维度恢复成出厂 5 个
 *
 * 维度管理页已删除（用户可在计划页内改维度），所以一旦用户删掉某个维度，
 * "恢复默认维度"没有别的入口——除非自己准备一份 md 文件导入。
 *
 * ### 必须先导出，且导出失败就不清
 *
 * 这不是提醒一句，而是**导出失败即拒绝清空**。
 * 反过来做（先清后导、或导出失败仍放行）会让"清空"变成不可逆的数据丢失，
 * 而数据只在本机，丢了就真没了。
 *
 * ### 保留 `schema_migrations`
 *
 * 迁移历史是"这个库经历过哪些版本"的唯一记录。删掉它，下次启动会把 V1 重跑一遍——
 * 而 V1 里若含"假设表不存在"的语句就会失败，或者更糟：静默重建出一个结构不同的库。
 */
object ClearData {

    /** 7 张业务表。`schema_migrations` **不在其中**。 */
    private val BUSINESS_TABLES = listOf(
        "reminder_deliveries",
        "android_alarms",
        "dimension_state",
        "behavior_events",
        "occurrences",
        "schedules",
        "item_dimensions",
        "items",
    )

    data class Outcome(
        val ok: Boolean,
        val reasons: List<String> = emptyList(),
    )

    /**
     * 清空全部业务数据。
     *
     * **调用方必须已在事务内**（`ClearAll` 经 `SettlementTransaction` 进入）。
     * 这里只出 SQL，不开事务——跨表的批量删除一旦中途失败，
     * 留下的是"子表清了父表没清"的半清状态，而且**不会报错**
     * （外键只在写入时校验，不会在你删掉父行时报）。
     */
    fun clearAll(db: SupportSQLiteDatabase) {
        for (table in BUSINESS_TABLES) {
            db.delete(table, null, null)
        }
        // 节假日与维度是**配置**，不是"我的数据"——清空数据不该把它们一起清掉。
        // 真要清维度用 resetToDefaults()。
        db.execSQL(
            "INSERT OR IGNORE INTO dimension_state (owner_id, dimension_key, total_value)" +
                " SELECT 'local', key, 0 FROM dimensions",
        )
    }

    /**
     * 重置软件数据：清空业务数据 + 维度恢复出厂。
     *
     * 节假日表一并恢复到出厂：它是**数据**（每年由国务院发文），
     * 用户手工改过也应该一并还原——"重置"的语义就是回到刚装好的样子。
     */
    fun resetToDefaults(db: SupportSQLiteDatabase, mdIo: MarkdownIo) {
        for (table in BUSINESS_TABLES + "holidays") {
            db.delete(table, null, null)
        }
        db.delete("dimensions", null, null)

        // 出厂维度：优先读 assets 的 md（App 才有 Context，这里走已解析的快照）。
        val defaults = mdIo.factoryDimensions()
        for (d in defaults) {
            db.execSQL(
                "INSERT INTO dimensions (key, name, sort_order) VALUES (?,?,?)",
                arrayOf<Any?>(d.key, d.name, d.sortOrder),
            )
        }
        for ((date, name, kind) in mdIo.factoryHolidays()) {
            // is_custom = 0：这些是内置行。注意这里**必须**带上这一列，
            // 因为 V3 之后它是 NOT NULL 且有 CHECK —— 漏掉它会整条 INSERT 失败，
            // 而失败发生在"重置软件数据"这个用户已经确认过的操作里，
            // 症状是"点确认，然后什么都没变，也没报错"。
            db.execSQL(
                "INSERT INTO holidays (local_date, name, kind, is_custom) VALUES (?,?,?,0)",
                arrayOf<Any?>(date, name, kind),
            )
        }
        // 提醒与静音回到默认值（开 / 不静音）。
        val settings = SettingsRepository(db)
        settings.setNotificationsEnabled(true)
        settings.setMuted(false)
        // 时区保留：它是设备派生值，不是用户填的设置。
    }

}
