package cumulo.data

import android.content.Context
import cumulo.core.md.MdAssets
import cumulo.core.model.Dimension

/** 读 assets 里的 UTF-8 文本。迁移脚本与出厂默认资产共用，避免两份读法各自漂移。 */
internal fun Context.readAssetText(path: String): String =
    assets.open(path).bufferedReader().use { it.readText() }

/**
 * 从 `assets` 读出厂默认。
 *
 * ### 为什么节假日只读"存在的那些文件"
 *
 * `holidays/<year>.md` 每年一个文件，而**未来年份的安排尚未发布**
 * （国务院通常只提前一年发文）。把不存在的年份当错误，
 * 会让应用在跨年之后因为"读不到 2027.md"而启动失败。
 * 缺失是正常状态：没有文件的那一年只有"周末"规则，
 * 而周末是算出来的，不需要数据。
 */
class AssetDefaultsFromAssets(private val context: Context) : AssetDefaults {

    override fun dimensions(): List<Dimension> {
        val rows = MdAssets.parseDimensions(context.readAssetText("dimensions.md"))
        return rows.map {
            Dimension(
                key = it.key,
                name = it.name,
                sortOrder = it.sortOrder,
            )
        }
    }

    override fun holidays(): List<Triple<String, String, String>> {
        val out = ArrayList<Triple<String, String, String>>()
        for (path in listHolidayFiles()) {
            for (row in MdAssets.parseHolidays(context.readAssetText("holidays/$path"), path)) {
                out += Triple(row.localDate, row.name, row.kind)
            }
        }
        return out
    }

    private fun listHolidayFiles(): List<String> =
        context.assets.list("holidays")?.sorted()?.filter { it.endsWith(".md") }.orEmpty()
}
