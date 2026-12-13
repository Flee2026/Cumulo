package cumulo.data.repo

import android.database.Cursor

/**
 * Cursor 取值的空值安全包装。
 *
 * ### 为什么不用 `getString(i)`
 *
 * Android 的 `Cursor.getString` 在列为 NULL 时返回 `String`（非空类型），
 * 于是 Kotlin 认为它一定非空，编译器不拦你——运行时却拿到字面量 `"null"`。
 * 把 NULL 变成字符串 `"null"` 是最坏的一类 bug：它不崩，它显示成界面上，
 * 而且**永远查不出原因**。所以每个读取点都必须显式处理 NULL。
 *
 * 列索引同样要判 `i < 0`：`getColumnIndexOrThrow` 只在**列必须存在**时用；
 * `LEFT JOIN` 出来的可空列用 `getColumnIndex`（找不到返回 −1），
 * 此时下标 −1 会越界。
 *
 * 因此缺列（`getColumnIndex` 返回 −1）与列存在但为 NULL 都要走 fallback，
 * 统一收敛到 [valueIndexOrNull]，读取点不再各自重复判空。
 */
private fun Cursor.valueIndexOrNull(name: String): Int? {
    val i = getColumnIndex(name)
    return if (i < 0 || isNull(i)) null else i
}

internal fun Cursor.stringOrNull(name: String): String? =
    valueIndexOrNull(name)?.let { getString(it) }

/** 按列索引取值：与按列名的版本共用同一套缺列 / NULL 判定。 */
internal fun Cursor.stringOrNull(index: Int): String? =
    if (index < 0 || isNull(index)) null else getString(index)

internal fun Cursor.string(name: String): String = stringOrNull(name).orEmpty()

internal fun Cursor.longOrNull(name: String): Long? =
    valueIndexOrNull(name)?.let { getLong(it) }

internal fun Cursor.intOrNull(name: String): Int? =
    valueIndexOrNull(name)?.let { getInt(it) }

internal fun Cursor.doubleOrNull(name: String): Double? =
    valueIndexOrNull(name)?.let { getDouble(it) }

/** `local_date` 这类列约定用空串而不是 NULL 表示"没有"（V2 迁移就是这么填的）。 */
internal fun Cursor.blankToNull(name: String): String? = stringOrNull(name)?.ifBlank { null }
