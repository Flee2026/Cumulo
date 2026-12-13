package cumulo.core.scheduling

import cumulo.core.rules.Constants

/**
 * 失效租约的保留窗口。**纯函数，零 Android 依赖。**
 *
 * `android_alarms` 的行只在 `scheduled` 时参与对账；`fired` 保留作触发审计。
 * 成功通知另有投递记录。只有 `cancelled` 是终态且没有任何消费者：取消动作与
 * 注册失败都写它，之后只会被 `loadLeases()` 全表读出来再丢掉。
 * 因此清理只认 `cancelled`，且必须保留窗口内的行。
 */
object LeaseRetention {

    /** 超过这个时刻的失效租约才允许清理；恰好等于阈值仍保留。 */
    fun cutoffUtcMs(
        nowUtcMs: Long,
        retentionMs: Long = Constants.LEASE_RETENTION_MS,
    ): Long = nowUtcMs - retentionMs

    fun staleLeaseIds(leases: List<AlarmLease>, cutoffUtcMs: Long): List<Long> =
        leases.filter { it.state == LeaseState.CANCELLED && it.atMs < cutoffUtcMs }
            .map { it.id }
}
