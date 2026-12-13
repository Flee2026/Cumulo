package cumulo.app

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.transaction.BehaviorSink
import cumulo.data.AssetDefaultsFromAssets
import cumulo.data.BehaviorSinkImpl
import cumulo.data.MarkdownIo
import cumulo.data.CumuloDatabase
import cumulo.data.repo.SettingsRepository
import cumulo.core.command.Command
import cumulo.core.command.ClearAll
import cumulo.core.command.ResetToDefaults
import cumulo.data.repo.DimensionsRepository
import cumulo.data.repo.EventsRepository
import cumulo.data.repo.ItemsRepository
import cumulo.data.repo.OccurrencesRepository
import cumulo.data.repo.SchedulesRepository

class CumuloQueries internal constructor(db: SupportSQLiteDatabase) {
    val settings = SettingsRepository(db)
    val items = ItemsRepository(db)
    val events = EventsRepository(db)
    val schedules = SchedulesRepository(db)
    val occurrences = OccurrencesRepository(db)
    val dimensions = DimensionsRepository(db)
}

class CumuloCommands internal constructor(private val writer: BehaviorSink) : BehaviorSink {
    override suspend fun record(command: Command) = writer.record(command)
    override suspend fun recordBatch(commands: List<Command>) = writer.recordBatch(commands)
}

class AppContainer(context: Context) {
    val db: SupportSQLiteDatabase = CumuloDatabase.open(context.applicationContext)
    val queries = CumuloQueries(db)
    val markdownIo = MarkdownIo(db, AssetDefaultsFromAssets(context.applicationContext))
    val commands = CumuloCommands(BehaviorSinkImpl(db, markdownIo))

    suspend fun clearAll(context: Context): cumulo.data.ClearData.Outcome {
        val backupRoot = CumuloDatabase.backupRoot(context)
        try {
            markdownIo.exportTo(backupRoot, "pre-clear-${System.currentTimeMillis()}")
        } catch (_: Exception) {
            return cumulo.data.ClearData.Outcome(false, listOf("无法创建备份，清空已停止。"))
        }
        try {
            commands.record(ClearAll)
        } catch (_: Exception) {
            return cumulo.data.ClearData.Outcome(false, listOf("清空未完成，已回滚本次更改。"))
        }
        runCatching { markdownIo.rotateAutomaticBackups(backupRoot) }
        return cumulo.data.ClearData.Outcome(true)
    }

    suspend fun resetToDefaults(context: Context): Boolean {
        val backupRoot = CumuloDatabase.backupRoot(context)
        markdownIo.exportTo(backupRoot, "pre-reset-${System.currentTimeMillis()}")
        commands.record(ResetToDefaults)
        runCatching { markdownIo.rotateAutomaticBackups(backupRoot) }
        return true
    }
}

object AppGraph {
    @Volatile
    private var instance: AppContainer? = null

    fun container(context: Context): AppContainer = instance ?: synchronized(this) {
        instance ?: AppContainer(context.applicationContext).also { instance = it }
    }

}
