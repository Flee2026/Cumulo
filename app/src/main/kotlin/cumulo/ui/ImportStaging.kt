package cumulo.ui

import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Capture ownership before the dispatcher hand-off, which can discard a result on cancellation. */
internal suspend fun stageImport(staging: ImportStaging, openInput: () -> InputStream, onReady: (File) -> Unit) {
    var unclaimed: File? = null
    try {
        withContext(Dispatchers.IO) { openInput().use { unclaimed = staging.stage(it) } }
        onReady(requireNotNull(unclaimed))
        unclaimed = null
    } finally {
        withContext(NonCancellable + Dispatchers.IO) { unclaimed?.let(staging::remove) }
    }
}

/** Owns only private import copies; source documents and database files are never removed here. */
internal class ImportStaging(private val root: File, private val maxBytes: Int) {
    fun stage(input: InputStream): File {
        check(root.isDirectory || root.mkdirs()) { "无法创建导入暂存目录" }
        val name = UUID.randomUUID().toString()
        val partial = File(root, "$name.part")
        val complete = File(root, "$name.import")
        try {
            partial.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= maxBytes) { "文件超过 32 MiB，未导入数据" }
                    output.write(buffer, 0, count)
                }
                output.fd.sync()
            }
            check(partial.renameTo(complete)) { "无法保存导入副本" }
            return complete
        } finally {
            partial.delete()
        }
    }

    fun owns(file: File): Boolean = file.canonicalFile.parentFile == root.canonicalFile &&
        file.name.endsWith(".import")

    fun remove(file: File) {
        if (owns(file)) file.delete()
    }

    /** Run at startup before accepting a new selection; retain the one persisted preview. */
    fun cleanOrphans(active: File?) {
        val keep = active?.takeIf(::owns)?.canonicalFile
        root.listFiles()?.forEach { file ->
            if ((file.name.endsWith(".part") || file.name.endsWith(".import")) && file.canonicalFile != keep) {
                file.delete()
            }
        }
    }
}
