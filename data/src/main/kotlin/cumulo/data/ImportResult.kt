package cumulo.data

/** Import control flow stays independent of the text shown by the UI. */
sealed interface ImportResult<out T> {
    data class Success<T>(val value: T) : ImportResult<T>

    data class Failure(
        val stage: ImportStage,
        val detail: String? = null,
    ) : ImportResult<Nothing>
}

enum class ImportStage { READ, PARSE, EMPTY, BACKUP, APPLY }

class ImportPlan internal constructor(
    internal val parsed: cumulo.core.md.MdImporter.Parsed,
    val summary: MarkdownIo.DryRun,
    val contentSha256: String,
)

data class ImportReceipt(
    val summary: MarkdownIo.DryRun,
    val backupPath: String,
)
