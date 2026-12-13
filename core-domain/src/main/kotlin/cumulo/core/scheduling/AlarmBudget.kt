package cumulo.core.scheduling

/** `android_alarms` 租约状态。 */
enum class LeaseState {
    SCHEDULED,
    FIRED,
    CANCELLED,
}

/** 对账使用的 `android_alarms` 行；`scheduleId = null` 表示系统锚点。 */
data class AlarmLease(
    val id: Long = 0,
    val scheduleId: String?,
    val occurrenceId: String,
    val atMs: Long,
    val kind: AlarmKind,
    val state: LeaseState = LeaseState.SCHEDULED,
)
