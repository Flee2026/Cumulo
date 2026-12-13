package cumulo.data

import android.content.Context
import android.net.Uri
import cumulo.core.md.Md

/** 导出格式。导入不看扩展名，只看内容：首个非空白字符 `{` = JSON。 */
enum class ExportFormat { MARKDOWN, JSON }

/**
 * SAF 落盘。**一份文件、一个时间戳**。
 *
 * Markdown 是可手编格式；JSON 是紧凑的机器格式。导入时自动识别，
 * 不要求用户在界面上再选一次格式。
 */
fun MarkdownIo.writeTo(context: Context, target: Uri, format: ExportFormat): Boolean {
    val stamp = exportTimestamp()
    val body = when (format) {
        ExportFormat.MARKDOWN -> exportMarkdown(stamp)
        ExportFormat.JSON -> exportJson(stamp)
    }
    return runCatching {
        context.contentResolver.openOutputStream(target)?.use {
            it.write(body.toByteArray(Charsets.UTF_8))
        } ?: return false
        true
    }.getOrDefault(false)
}

/** Read and validate the complete source without writing to the database. */
const val MAX_IMPORT_BYTES: Int = 32 * 1024 * 1024

fun MarkdownIo.dryRunFrom(context: Context, source: Uri): ImportResult<ImportPlan> {
    val bytes = try {
        context.contentResolver.openInputStream(source)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_IMPORT_BYTES) return ImportResult.Failure(ImportStage.READ, "Import exceeds 32 MiB")
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: return ImportResult.Failure(ImportStage.READ)
    } catch (e: Exception) {
        return ImportResult.Failure(ImportStage.READ, e.message)
    }
    val plan = try {
        prepareSource(bytes.toString(Charsets.UTF_8), MigrationIntegrity.sha256(bytes))
    } catch (e: Exception) {
        return ImportResult.Failure(ImportStage.PARSE, e.message)
    }
    return if (plan.summary.total == 0 && plan.summary.newDimensions == 0 && plan.summary.updatedDimensions == 0) {
        ImportResult.Failure(ImportStage.EMPTY)
    } else {
        ImportResult.Success(plan)
    }
}

internal fun looksLikeJson(text: String): Boolean =
    text.firstOrNull { !it.isWhitespace() } == '{'

/**
 * v3 顶层 front-matter 的 `version`。旧 v2 在每个分节前也各有 front-matter，
 * 但第一处就是文档版本；没有写版本的文件返回 null（按兼容旧手改文件放行）。
 */
internal fun markdownVersion(text: String): Int? {
    val match = Regex("(?m)^version:\\s*(\\S+)\\s*$").find(text) ?: return null
    return match.groupValues[1].toIntOrNull()
        ?: throw cumulo.core.md.MdFormatException("Markdown 的 version 不是整数")
}

/**
 * 按 `##` 分节还原，并把中文标题与旧文件名统一映射到内部文件名。
 *
 * v3 导出是 `## 维度`；旧 v2 是 `## dimensions.md`。两者都接受。
 * 顶部 front-matter 与未知分节被忽略。
 */
internal fun splitSections(text: String): Map<String, String> {
    val out = LinkedHashMap<String, StringBuilder>()
    var current: StringBuilder? = null
    for (line in text.lineSequence()) {
        val heading = if (line.startsWith("## ")) line.removePrefix("## ").trim() else null
        if (heading != null) {
            val section = Md.Section.ofHeading(heading)
            current = section?.let { out.getOrPut(it.fileName) { StringBuilder() } }
            continue
        }
        current?.appendLine(line)
    }
    return out.mapValues { (_, sb) -> sb.toString().trim() + "\n" }
}

/**
 * 出厂默认资产（`assets/dimensions.md` 与 `assets/holidays/<year>.md`）。
 *
 * 抽象成接口是因为“重置软件数据”要能把出厂值写回库，
 * 而那是**从 assets 读**的——读文件需要 `Context`，
 * 而 `MarkdownIo` 自己不该持有 `Context`（它其余部分都是纯数据库访问，
 * 持有 Context 会让它无法在任何纯 JVM 测试里构造）。
 */
interface AssetDefaults {
    fun dimensions(): List<cumulo.core.model.Dimension>
    fun holidays(): List<Triple<String, String, String>>
}
