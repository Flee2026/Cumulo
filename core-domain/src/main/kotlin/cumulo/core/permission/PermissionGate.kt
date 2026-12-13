/** Phase G — Security audit local (2026-10-16): PermissionGate verified; no Android SDK imports; data repair + notification review preserved.
 *  Runtime permission contracts.
 */
package cumulo.core.permission

/**
 * T28 / FR-NOT-01·02·03：双权限模型。
 *
 * ### 为什么必须分开（FR-NOT-01）
 *
 * `POST_NOTIFICATIONS` 与 `SCHEDULE_EXACT_ALARM` 看起来都是"没权限就提醒不了"，
 * 但它们的**请求路径根本不同**，合并成"权限失败"一定会写错：
 *
 * | | `POST_NOTIFICATIONS` | `SCHEDULE_EXACT_ALARM` |
 * |---|---|---|
 * | 引入版本 | Android 13（API 33） | Android 12（API 31） |
 * | 请求方式 | **运行时弹窗** `requestPermissions` | **没有弹窗**，只能跳设置页 |
 * | "永久拒绝" | 存在（选了"不再询问"） | **不存在**——设置里随时能开回来 |
 * | 缺失后果 | 通知不显示，但闹钟照样响 | 精确闹钟抛 `SecurityException` |
 *
 * 把两者合并，最典型的错法是给 `SCHEDULE_EXACT_ALARM` 也做"永久拒绝后只给设置入口"
 * ——它本来就只能靠设置入口，于是永远没人去申请它。
 *
 * ### minSdk 34 带来的一个必然结论
 *
 * 本项目 `minSdk 34`：Android 14 起，`SCHEDULE_EXACT_ALARM` **不再随安装预授予**
 * （面向 API 33+ 的应用）。所以**装完第一次运行时它默认就是关的**，
 * 默认路径必须是"降级 `setWindow` + 明确提示"，**不能**假设已授权。
 */

enum class PermissionKind {
    POST_NOTIFICATIONS,
    SCHEDULE_EXACT_ALARM,
}

/** 授予状态。 */
sealed interface GrantState {
    object Granted : GrantState

    /**
     * 未授予。
     * @param permanently **只对 `RequestRoute.DIALOG` 有意义**：用户选了"不再询问"。
     *        对 SETTINGS 类恒为 `false`——它没有"不再询问"这回事。
     */
    data class Denied(val permanently: Boolean = false) : GrantState

}

/** 某一时刻的权限快照。**由平台侧读出后传入**，这里不做任何 Android 调用。 */
data class PermissionSnapshot(
    val postNotifications: GrantState,
    val exactAlarm: GrantState,
)

/** 权限请求审计（TC-133：`permission_request_count` 不得增长）。 */
data class RequestLog(val counts: Map<PermissionKind, Int> = emptyMap()) {
    fun countOf(kind: PermissionKind): Int = counts[kind] ?: 0
    fun bump(kind: PermissionKind) = RequestLog(counts + (kind to countOf(kind) + 1))
}

