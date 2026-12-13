package cumulo.core.md

import cumulo.core.model.Dimension
import cumulo.core.model.Item
import cumulo.core.model.ItemKind
import cumulo.core.model.ItemStatus
import cumulo.core.model.TaskSubtype
import cumulo.core.scheduling.RepeatSpec
import java.time.DayOfWeek
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JsonTransferTest {

    private fun item(
        id: String,
        kind: ItemKind,
        subtype: TaskSubtype?,
        title: String,
        order: Int = 0,
        createdAt: Long = 1_000L,
    ) = Item(
        id = id,
        kind = kind,
        taskSubtype = subtype,
        title = title,
        status = ItemStatus.PENDING,
        createdAt = createdAt,
        updatedAt = createdAt,
        sortOrder = order,
    )

    private val snapshot = MdSnapshot(
        dimensions = listOf(Dimension("body", "体质", 10), Dimension("mind", "认知", 20)),
        habits = listOf(item("h1", ItemKind.TASK, TaskSubtype.HABIT, "早睡")),
        tasks = listOf(
            item("t1", ItemKind.TASK, TaskSubtype.TODO, "先做", order = 30),
            item("t2", ItemKind.TASK, TaskSubtype.TODO, "后做", order = 20),
        ),
        plans = listOf(item("p1", ItemKind.PLAN, null, "年度目标")),
        dimensionValues = mapOf("t1" to mapOf("body" to 2.0)),
        schedules = emptyMap(),
        settings = mapOf("notifications_enabled" to "1", "muted" to "0"),
    )

    @Test
    fun `JSON 紧凑且只有一个时间戳`() {
        val text = JsonTransfer.export(snapshot, "2026-10-23T12:00:00+08:00")
        assertFalse(text.contains('\n'), "JSON 应为单行紧凑格式")
        assertEquals(1, Regex("2026-10-23T12:00:00").findAll(text).count())
        assertTrue(text.startsWith("{\"version\":3,\"exported\":"))
    }

    @Test
    fun `待办顺序往返不丢失`() {
        val parsed = JsonTransfer.parse(JsonTransfer.export(snapshot, "2026-10-23T12:00:00+08:00"))
        assertEquals(listOf(20, 30), parsed.tasks.map { it.sortOrder })
        assertEquals(listOf("后做", "先做"), parsed.tasks.map { it.title })
        assertEquals(2.0, parsed.tasks.first { it.title == "先做" }.values["body"])
    }

    @Test
    fun `维度不再带颜色`() {
        val text = JsonTransfer.export(snapshot, "2026-10-23T12:00:00+08:00")
        assertFalse(text.contains("color"), text)
        val parsed = JsonTransfer.parse(text)
        assertEquals(listOf("体质", "认知"), parsed.dimensions.map { it.name })
    }

    @Test
    fun `未知版本直接拒绝`() {
        val text = JsonTransfer.export(snapshot, "2026-10-23T12:00:00+08:00")
            .replace("\"version\":3", "\"version\":99")
        assertThrows(MdFormatException::class.java) { JsonTransfer.parse(text) }
    }

    @Test
    fun `重复提醒偏好往返且不依赖任务数量`() {
        val settings = snapshot.settings + mapOf(
            "reminder_repeat_count" to "8",
            "reminder_repeat_interval_minutes" to "5",
        )
        assertEquals(settings, JsonTransfer.parse(JsonTransfer.export(snapshot.copy(settings = settings), "now")).settings)
    }

    @Test
    fun `重复提醒偏好拒绝越界小数和错误类型`() {
        for (field in listOf(
            "\"reminderRepeatCount\":0", "\"reminderRepeatCount\":100", "\"reminderRepeatCount\":1.5",
            "\"reminderRepeatIntervalMinutes\":0", "\"reminderRepeatIntervalMinutes\":1441",
            "\"reminderRepeatCount\":\"6\"",
        )) {
            assertThrows(MdFormatException::class.java) { JsonTransfer.parse("{\"version\":3,\"settings\":{$field}}") }
        }
    }

    @Test
    fun `多星期规则以字符串CSV往返`() {
        val text = assertRepeatRoundTrip(RepeatSpec(weekdays = setOf(
            DayOfWeek.FRIDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY,
        )))
        assertTrue(text.contains("\"weekdays\":\"MO,WE,FR\""))
    }

    @Test
    fun `多月号规则以字符串CSV往返`() {
        val text = assertRepeatRoundTrip(RepeatSpec(monthDays = setOf(31, 1, 15)))
        assertTrue(text.contains("\"monthDays\":\"1,15,31\""))
    }

    @Test
    fun `年度多月多日规则以字符串CSV往返`() {
        val text = assertRepeatRoundTrip(RepeatSpec(
            years = 2, yearMonths = setOf(12, 6), monthDays = setOf(3, 1),
        ))
        assertTrue(text.contains("\"yearMonths\":\"6,12\""))
        assertTrue(text.contains("\"monthDays\":\"1,3\""))
    }

    @Test
    fun `间隔与全部多值选择器混合规则往返`() {
        val text = assertRepeatRoundTrip(RepeatSpec(
            years = 2, months = 3, days = 5,
            weekdays = setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY),
            monthDays = setOf(31, 1), yearMonths = setOf(11, 2),
        ))
        assertTrue(text.contains("\"weekdays\":\"MO,FR\""))
        assertTrue(text.contains("\"monthDays\":\"1,31\""))
        assertTrue(text.contains("\"yearMonths\":\"2,11\""))
    }

    private fun assertRepeatRoundTrip(repeat: RepeatSpec): String {
        val text = JsonTransfer.export(snapshot.copy(schedules = mapOf("h1" to repeat)), "now")
        assertEquals(repeat, JsonTransfer.parse(text).habits.single().repeat)
        return text
    }
}
