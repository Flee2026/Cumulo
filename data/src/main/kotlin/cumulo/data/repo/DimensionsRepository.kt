package cumulo.data.repo

import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.calendar.Holidays
import cumulo.core.model.Dimension
import java.time.LocalDate

/**
 * `dimensions` / `dimension_state` / `holidays` 的读写。
 *
 * ### 维度是配置，不是代码
 *
 * 出厂定义来自 `assets/dimensions.md`（首次启动写库），
 * 运行时的增删改全部在计划页完成。**没有任何地方硬编码维度 key 或中文名**——
 * 维度一旦写死在业务代码里，计划页改名就会与显示分岔。
 *
 * ### 月/年预期已删除
 *
 * `periodTotals` / `setExpectation` / 月年预期模型随 V3 一起退场。
 * 需求原话：「那种年月等级预期的功能删掉吧，感觉有点多余」——
 * 它带来的成本是**两个互相打架的百分比**（一个按本月累计算、一个按本年累计算），
 * 而累计值只有一份，两个数字之间没有换算关系，于是两个都得解释一遍。
 * 现在只有一条进度：本级内走了多少（`DimensionValue.levelProgress`）。
 *
 * ### 节假日：一天可以有多条
 *
 * V3 把主键从 `local_date` 单列改成 `(local_date, name)` 复合主键，
 * 所以 [holidaysIn] 返回的是 [Holidays.DeclaredDays]（一个列表）而不是单个值。
 * V6 再把 `kind` 括进主键：2026-05-01 的劳动节同时是 holiday 与 festival 两行，
 * 旧主键下它们互相顶掉（真机现象：只标黄节日、假期不标绿）。
 */
class DimensionsRepository(private val db: SupportSQLiteDatabase) {

    fun all(): List<Dimension> =
        db.query("SELECT * FROM dimensions ORDER BY sort_order, key").use { c ->
            val out = ArrayList<Dimension>()
            while (c.moveToNext()) out += read(c)
            out
        }

    fun totals(): Map<String, Double> {
        val out = LinkedHashMap<String, Double>()
        db.query("SELECT dimension_key, total_value FROM dimension_state").use { c ->
            while (c.moveToNext()) out[c.string("dimension_key")] = c.doubleOrNull("total_value") ?: 0.0
        }
        return out
    }

    fun add(key: String, name: String, sortOrder: Int) {
        db.execSQL(
            "INSERT INTO dimensions (key, name, sort_order) VALUES (?,?,?)",
            arrayOf<Any?>(key, name, sortOrder),
        )
    }

    fun rename(key: String, name: String) {
        db.execSQL("UPDATE dimensions SET name = ? WHERE key = ?", arrayOf<Any?>(name, key))
    }

    /** 删维度。维度数值与累计值由外键 `ON DELETE CASCADE` 一并清掉。 */
    fun delete(key: String): Int = db.delete("dimensions", "key = ?", arrayOf(key))

    // ── 节假日 ──────────────────────────────────────────────────────────

    /**
     * 某段日期区间内的**全部**条目，按日期聚成列表。
     *
     * 同一天可能有多条（2026-02-14 = 春节调休上班 + 情人节；2026-05-01 =
     * 劳动节既放假又过节），所以返回的是 [Holidays.DeclaredDays] 而不是单个值。
     *
     * 排序按 `local_date, name, kind`：`ORDER BY` 是必需的——同一组数据每次查询
     * 的行序必须一致，否则界面上的节日名每次刷新都可能换位置。V6 之后
     * `(日期, 名称)` 下还可能有两行不同 kind，`kind` 进排序键才能保证稳定。
     */
    fun holidaysIn(from: String, to: String): Map<String, Holidays.DeclaredDays> {
        val rows = ArrayList<Triple<String, String, String>>()
        db.query(
            "SELECT local_date, name, kind FROM holidays WHERE local_date BETWEEN ? AND ?" +
                " ORDER BY local_date, name, kind",
            arrayOf(from, to),
        ).use { c ->
            while (c.moveToNext()) {
                rows += Triple(c.string("local_date"), c.string("name"), c.string("kind"))
            }
        }
        if (rows.isEmpty()) return emptyMap()
        return Holidays.declaredBetween(LocalDate.parse(from), LocalDate.parse(to), rows)
    }

    private fun read(c: android.database.Cursor) = Dimension(
        key = c.string("key"),
        name = c.string("name"),
        sortOrder = c.intOrNull("sort_order") ?: 0,
    )
}