package cumulo.core.md

import cumulo.core.json.JArr
import cumulo.core.json.JBool
import cumulo.core.json.JNum
import cumulo.core.json.JObj
import cumulo.core.json.JStr
import cumulo.core.json.Json
import cumulo.core.json.JsonView
import cumulo.core.model.ItemStatus
import cumulo.core.scheduling.RepeatSpec
import cumulo.core.time.LocalDateResolver
import java.math.BigDecimal

/**
 * JSON 交换格式 v3。
 *
 * 与 Markdown 共用同一份 [MdImporter.Parsed]：JSON 只是另一种“中转”，
 * 不是第二套数据模型。JSON 追求机器可读与最小体积（紧凑、省略空值），
 * Markdown 仍是可手编格式。
 */
object JsonTransfer {

    const val VERSION = 3

    fun export(s: MdSnapshot, exported: String): String {
        val byId = (s.habits + s.tasks + s.plans).associate { it.id to it.title }
        return buildString {
            append('{')
            field("version", VERSION.toString(), first = true)
            field("exported", quote(exported))
            array("dimensions") {
                for (d in s.dimensions.sortedBy { it.sortOrder }) {
                    obj {
                        field("key", quote(d.key), first = true)
                        field("name", quote(d.name))
                        if (d.sortOrder != 0) field("order", d.sortOrder.toString())
                    }
                }
            }
            array("habits") {
                for (h in s.habits.sortedBy { it.createdAt }) {
                    val repeat = s.schedules[h.id] ?: RepeatSpec.NONE
                    obj {
                        field("title", quote(h.title), first = true)
                        if (!repeat.isNone) rawField("repeat", repeatJson(repeat))
                        timeField(h.dueMinute, h.dueSecond)
                        field("status", quote(jsonStatus(h.status)))
                        valuesField(s.dimensionValues[h.id].orEmpty())
                    }
                }
            }
            array("tasks") {
                for (t in s.tasks.sortedWith(compareBy({ it.sortOrder }, { it.createdAt }))) {
                    obj {
                        field("title", quote(t.title), first = true)
                        t.dueDate?.let { field("date", quote(it)) }
                        timeField(t.dueMinute, t.dueSecond)
                        field("status", quote(jsonStatus(t.status)))
                        valuesField(s.dimensionValues[t.id].orEmpty())
                        t.parentId?.let { parentId ->
                            byId[parentId]?.let { field("parent", quote(it)) }
                        }
                        if (t.sortOrder != 0) field("order", t.sortOrder.toString())
                    }
                }
            }
            array("plans") {
                for (p in s.plans.sortedBy { it.createdAt }) {
                    obj {
                        field("title", quote(p.title), first = true)
                        field("status", quote(jsonStatus(p.status)))
                        valuesField(s.dimensionValues[p.id].orEmpty())
                        p.note?.let { field("table", quote(it)) }
                    }
                }
            }
            if (s.settings.isNotEmpty()) {
                rawField("settings", settingsJson(s.settings))
            }
            append('}')
        }
    }

    fun parse(text: String): MdImporter.Parsed {
        val root = Json.parse(text) as? JObj
            ?: throw MdFormatException("JSON 根节点必须是对象")
        val version = JsonView.num(root.map["version"])?.toInt()
            ?: throw MdFormatException("JSON 缺少 version")
        if (version != VERSION) {
            throw MdFormatException("不支持的 JSON 版本 $version（本版本只接受 $VERSION）")
        }
        val problems = ArrayList<String>()

        val dimensions = array(root, "dimensions", "dimensions").mapIndexed { i, v ->
            val o = obj(v, "dimensions[$i]")
            MdImporter.ParsedDimension(
                key = str(o, "key", "dimensions[$i]"),
                name = str(o, "name", "dimensions[$i]"),
                sortOrder = num(o, "order", "dimensions[$i]")?.toInt() ?: 0,
            )
        }

        val habits = array(root, "habits", "habits").mapIndexed { i, v ->
            val o = obj(v, "habits[$i]")
            val where = "habits[$i]"
            val (minute, second) = time(o, where)
            MdImporter.ParsedHabit(
                title = str(o, "title", where).ifBlank {
                    throw MdFormatException("$where：title 不能为空")
                },
                repeat = repeat(objOrNull(o.map["repeat"], "$where.repeat")),
                dueMinute = minute,
                dueSecond = second,
                status = status(str(o, "status", where), where),
                values = values(o.map["values"], "$where.values"),
            )
        }

        val tasks = array(root, "tasks", "tasks").mapIndexed { i, v ->
            val o = obj(v, "tasks[$i]")
            val where = "tasks[$i]"
            val date = strOrNull(o, "date")
            if (date != null && !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)) {
                throw MdFormatException("$where：date '$date' 非法")
            }
            if (date != null) {
                runCatching { java.time.LocalDate.parse(date) }
                    .getOrElse { throw MdFormatException("$where：date '$date' 不是真实存在的日子") }
            }
            val (minute, second) = time(o, where)
            MdImporter.ParsedTask(
                title = str(o, "title", where).ifBlank {
                    throw MdFormatException("$where：title 不能为空")
                },
                dueDate = date,
                dueMinute = minute,
                dueSecond = second,
                status = status(str(o, "status", where), where),
                values = values(o.map["values"], "$where.values"),
                parentTitle = strOrNull(o, "parent"),
                sortOrder = num(o, "order", where)?.toInt(),
            )
        }

        val plans = array(root, "plans", "plans").mapIndexed { i, v ->
            val o = obj(v, "plans[$i]")
            val where = "plans[$i]"
            MdImporter.ParsedPlan(
                title = str(o, "title", where).ifBlank {
                    throw MdFormatException("$where：title 不能为空")
                },
                status = status(str(o, "status", where), where),
                values = values(o.map["values"], "$where.values"),
                tableJson = strOrNull(o, "table"),
            )
        }

        val settings = LinkedHashMap<String, String>()
        objOrNull(root.map["settings"], "settings")?.let { o ->
            JsonView.bool(o.map["notifications"])?.let {
                settings["notifications_enabled"] = if (it) "1" else "0"
            }
            JsonView.bool(o.map["ringing"])?.let {
                settings["muted"] = if (it) "0" else "1"
            }
            for ((jsonKey, key, range) in listOf(
                Triple("reminderRepeatCount", "reminder_repeat_count", 1..99),
                Triple("reminderRepeatIntervalMinutes", "reminder_repeat_interval_minutes", 1..1440),
            )) {
                if (jsonKey !in o.map) continue
                val value = num(o, jsonKey, "settings")
                if (value == null || value % 1.0 != 0.0 || value !in range.first.toDouble()..range.last.toDouble()) {
                    throw MdFormatException("settings.$jsonKey：须为 ${range.first}–${range.last} 的整数")
                }
                settings[key] = value.toInt().toString()
            }
        }

        val taskTitles = tasks.groupingBy { it.title }.eachCount()
        for (t in tasks) {
            val parent = t.parentTitle ?: continue
            if (parent !in taskTitles) {
                problems += "任务：『${t.title}』的父标题『$parent』不在文件里，已按独立任务处理"
            } else if ((taskTitles[parent] ?: 0) > 1) {
                problems += "任务：『${t.title}』的父标题『$parent』不唯一，将使用首个可用父任务"
            }
        }
        for ((title, count) in taskTitles) {
            if (count > 1) problems += "任务：标题『$title』出现 $count 次，将按出现顺序分别匹配已有条目"
        }
        val dupKeys = dimensions.groupingBy { it.key }.eachCount().filterValues { it > 1 }.keys
        for (key in dupKeys) problems += "维度：标识 '$key' 出现多次，只采用第一条"

        return MdImporter.Parsed(dimensions, habits, tasks, plans, settings, problems)
    }

    // ── 写 ─────────────────────────────────────────────────────────────

    private fun jsonStatus(status: ItemStatus): String = when (status) {
        ItemStatus.PENDING -> "pending"
        ItemStatus.DONE -> "done"
        ItemStatus.SKIPPED -> "skipped"
    }

    private fun repeatJson(r: RepeatSpec): String = buildString {
        append('{')
        var first = true
        fun f(k: String, v: String) {
            if (!first) append(',')
            first = false
            append(quote(k)).append(':').append(v)
        }
        if (r.years != 0) f("years", r.years.toString())
        if (r.months != 0) f("months", r.months.toString())
        if (r.days != 0) f("days", r.days.toString())
        if (r.weekdays.isNotEmpty()) f("weekdays", quote(RepeatSpec.weekdaysCsv(r.weekdays)))
        if (r.monthDays.isNotEmpty()) f("monthDays", quote(r.monthDays.sorted().joinToString(",")))
        if (r.yearMonths.isNotEmpty()) f("yearMonths", quote(r.yearMonths.sorted().joinToString(",")))
        append('}')
    }

    private fun settingsJson(settings: Map<String, String>): String = buildString {
        append('{')
        var first = true
        fun field(key: String, value: String) {
            if (!first) append(',')
            first = false
            append(quote(key)).append(':').append(value)
        }
        val n = settings["notifications_enabled"]
        val m = settings["muted"]
        if (n != null) field("notifications", (n == "1").toString())
        if (m != null) field("ringing", (m != "1").toString())
        settings["reminder_repeat_count"]?.toIntOrNull()?.takeIf { it in 1..99 }
            ?.let { field("reminderRepeatCount", it.toString()) }
        settings["reminder_repeat_interval_minutes"]?.toIntOrNull()?.takeIf { it in 1..1440 }
            ?.let { field("reminderRepeatIntervalMinutes", it.toString()) }
        append('}')
    }

    private fun StringBuilder.valuesField(values: Map<String, Double>) {
        if (values.isEmpty()) return
        rawField("values", valuesJson(values))
    }

    private fun valuesJson(values: Map<String, Double>): String = buildString {
        append('{')
        var first = true
        for ((k, v) in values) {
            if (v == 0.0) continue
            if (!first) append(',')
            first = false
            append(quote(k)).append(':').append(numText(v))
        }
        append('}')
    }

    private fun numText(v: Double): String =
        BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()

    private fun StringBuilder.timeField(minute: Int?, second: Int?) {
        if (minute != null) field("time", quote(LocalDateResolver.timeLabel(minute, second ?: 0)))
    }

    private fun StringBuilder.field(name: String, value: String, first: Boolean = false) {
        if (!first) append(',')
        append(quote(name)).append(':').append(value)
    }

    private fun StringBuilder.rawField(name: String, value: String) {
        append(',').append(quote(name)).append(':').append(value)
    }

    private fun StringBuilder.array(name: String, body: StringBuilder.() -> Unit) {
        append(',').append(quote(name)).append(":[")
        val inner = StringBuilder()
        inner.body()
        // 对象之间由 obj() 自己补逗号；这里只需去掉第一个对象前的逗号。
        append(inner.removePrefix(","))
        append(']')
    }

    private fun StringBuilder.obj(body: StringBuilder.() -> Unit) {
        append(",{")
        body()
        append('}')
    }

    private fun quote(text: String): String {
        val sb = StringBuilder(text.length + 2)
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    // ── 读 ─────────────────────────────────────────────────────────────

    private fun obj(v: cumulo.core.json.JsonValue?, where: String): JObj =
        v as? JObj ?: throw MdFormatException("$where：应为对象")

    private fun objOrNull(v: cumulo.core.json.JsonValue?, where: String): JObj? {
        if (v == null) return null
        return v as? JObj ?: throw MdFormatException("$where：应为对象")
    }

    private fun array(root: JObj, key: String, where: String): List<cumulo.core.json.JsonValue> {
        val v = root.map[key] ?: return emptyList()
        return (v as? JArr)?.list ?: throw MdFormatException("$where：应为数组")
    }

    private fun str(o: JObj, key: String, where: String): String =
        JsonView.str(o.map[key]) ?: throw MdFormatException("$where.$key：缺少字符串")

    private fun strOrNull(o: JObj, key: String): String? = JsonView.str(o.map[key])

    private fun num(o: JObj, key: String, where: String): Double? {
        val v = o.map[key] ?: return null
        return JsonView.num(v) ?: throw MdFormatException("$where.$key：应为数字")
    }

    private fun status(raw: String, where: String): ItemStatus = when (raw.lowercase()) {
        "pending" -> ItemStatus.PENDING
        "done" -> ItemStatus.DONE
        "skipped" -> ItemStatus.SKIPPED
        else -> throw MdFormatException("$where：status '$raw' 不认识")
    }

    private fun repeat(o: JObj?): RepeatSpec {
        if (o == null) return RepeatSpec.NONE
        val years = JsonView.num(o.map["years"])?.toInt() ?: 0
        val months = JsonView.num(o.map["months"])?.toInt() ?: 0
        val days = JsonView.num(o.map["days"])?.toInt() ?: 0
        val weekdays = JsonView.str(o.map["weekdays"]).orEmpty()
        val monthDays = JsonView.str(o.map["monthDays"]).orEmpty()
        val yearMonths = JsonView.str(o.map["yearMonths"]).orEmpty()
        return Md.decodeRepeat(
            years.toString(), months.toString(), days.toString(),
            weekdays, monthDays, "repeat", yearMonths,
        )
    }

    private fun time(o: JObj, where: String): Pair<Int?, Int?> {
        val raw = JsonView.str(o.map["time"]) ?: return null to null
        return MdImporter.parseTime(raw, where)
    }

    private fun values(v: cumulo.core.json.JsonValue?, where: String): Map<String, Double> {
        if (v == null) return emptyMap()
        val o = v as? JObj ?: throw MdFormatException("$where：应为对象")
        val out = LinkedHashMap<String, Double>()
        for ((k, raw) in o.map) {
            val d = JsonView.num(raw) ?: throw MdFormatException("$where.$k：应为数字")
            if (d != 0.0) out[k] = d
        }
        return out
    }
}
