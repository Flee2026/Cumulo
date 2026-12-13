package cumulo.ui.pages

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import cumulo.core.json.JArr
import cumulo.core.json.JNull
import cumulo.core.json.JNum
import cumulo.core.json.JObj
import cumulo.core.json.JStr
import cumulo.core.json.Json
import cumulo.core.json.JsonValue
import java.io.Closeable
import java.io.File
import java.lang.reflect.Proxy
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Execute production SQL in real SQLite without an Android emulator or a JDBC dependency. */
internal class SqliteScheduleDb : Closeable {
    private val root = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { File(it, "tools/verify_sqlite_migrations.py").isFile }
    private val process = ProcessBuilder(
        System.getenv("CUMULO_TEST_PYTHON")
            ?: if (System.getProperty("os.name")?.startsWith("Windows", ignoreCase = true) == true) "python" else "python3",
        "-u",
        File(root, "app/src/test/python/cumulo/sqlite_schedule_bridge.py").path,
        root.path,
    ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    private val input = process.outputStream.bufferedWriter(Charsets.UTF_8)
    private val output = process.inputStream.bufferedReader(Charsets.UTF_8)
    private var successful = false
    var commits = 0
        private set

    init {
        check("ready" in response()) { "SQLite bridge did not initialize" }
    }

    val db: SupportSQLiteDatabase = Proxy.newProxyInstance(
        SupportSQLiteDatabase::class.java.classLoader,
        arrayOf(SupportSQLiteDatabase::class.java),
    ) { _, method, args ->
        when (method.name) {
            "query" -> cursor(request(args!![0] as String, args.getOrNull(1) as? Array<*>))
            "execSQL" -> { request(args!![0] as String, args.getOrNull(1) as? Array<*>); null }
            "delete" -> {
                val result = request("DELETE FROM ${args!![0]} WHERE ${args[1]}", args[2] as? Array<*>)
                (result.getValue("changed") as JNum).exact.toInt()
            }
            "beginTransaction", "beginTransactionNonExclusive" -> {
                successful = false; request("BEGIN IMMEDIATE"); null
            }
            "setTransactionSuccessful" -> { successful = true; null }
            "endTransaction" -> {
                request(if (successful) "COMMIT" else "ROLLBACK")
                if (successful) commits++
                null
            }
            else -> error("Unexpected database call: ${method.name}")
        }
    } as SupportSQLiteDatabase

    private fun request(sql: String, bindings: Array<*>? = null): Map<String, JsonValue> {
        input.write((listOf("sql", encode(sql)) + bindings.orEmpty().map(::binding)).joinToString("\t"))
        input.newLine()
        input.flush()
        val result = response()
        (result["error"] as? JStr)?.let { error("SQLite: ${it.value}") }
        return result
    }

    private fun response(): Map<String, JsonValue> =
        (Json.parse(output.readLine() ?: error("SQLite bridge exited (${process.exitValue()})")) as JObj).map

    private fun cursor(result: Map<String, JsonValue>): Cursor {
        val columns = (result.getValue("columns") as JArr).list.map { (it as JStr).value }
        val rows = (result.getValue("rows") as JArr).list.map { (it as JArr).list }
        var position = -1
        return Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
            when (method.name) {
                "moveToFirst" -> { position = 0; rows.isNotEmpty() }
                "moveToNext" -> { position++; position < rows.size }
                "getColumnIndex", "getColumnIndexOrThrow" -> columns.indexOf(args!![0]).also {
                    check(it >= 0 || method.name != "getColumnIndexOrThrow") { "Missing column: ${args[0]}" }
                }
                "isNull" -> rows[position][args!![0] as Int] === JNull
                "getString" -> (rows[position][args!![0] as Int] as JStr).value
                "getInt" -> (rows[position][args!![0] as Int] as JNum).exact.toInt()
                "getLong" -> (rows[position][args!![0] as Int] as JNum).exact.toLong()
                "getDouble" -> (rows[position][args!![0] as Int] as JNum).value
                "close" -> null
                else -> error("Unexpected cursor call: ${method.name}")
            }
        } as Cursor
    }

    override fun close() {
        input.close()
        if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly()
        output.close()
    }

    private fun encode(value: String): String = Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))
    private fun binding(value: Any?): String = when (value) {
        null -> "n"
        is Byte, is Short, is Int, is Long -> "i$value"
        is Float, is Double -> "f$value"
        is String -> "s${encode(value)}"
        else -> error("Unsupported SQL binding: $value")
    }
}
