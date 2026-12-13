package cumulo.ui.pages

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cumulo.app.boot.ReconcileScheduler
import cumulo.core.command.UpsertItem
import cumulo.core.command.newItem
import cumulo.core.model.ItemKind
import cumulo.core.model.Occurrence
import cumulo.core.model.OccurrenceStatus
import cumulo.core.model.TaskSubtype
import cumulo.core.scheduling.NextInstance
import cumulo.core.scheduling.SchedulePlanner

/**
 * 新建习惯：标题 + 重复规则 + 可选时刻 + 维度数值。
 *
 * 习惯必须重复；不重复的事情请到日程页建任务。调用方若仍传
 * [cumulo.core.scheduling.RepeatSpec.isNone]，这里用每天兜底，绝不降级成待办——
 * 降级会让「新建习惯」在习惯页消失，那正是本轮要修的缺陷。
 */
internal suspend fun PageState.createHabit(
    title: String,
    repeat: cumulo.core.scheduling.RepeatSpec,
    minute: Int?,
    values: Map<String, Double>,
    second: Int? = minute?.let { 0 },
) {
    val now = System.currentTimeMillis()
    val effectiveRepeat = if (repeat.isNone) cumulo.core.scheduling.RepeatSpec.daily() else repeat
    val item = newItem(
        id = java.util.UUID.randomUUID().toString(),
        title = title,
        kind = ItemKind.TASK,
        subtype = TaskSubtype.HABIT,
        nowUtcMs = now,
    )
    sink.record(
        UpsertItem(
            item = item,
            dimensionValues = values,
            schedule = cumulo.core.command.UpsertSchedule(
                id = java.util.UUID.randomUUID().toString(),
                repeat = effectiveRepeat,
                // 有时刻就有起始时刻；没有就从 00:00 起（只标记，不提醒）。
                startLocal = cumulo.core.time.LocalDateResolver.dateTimeLabel(
                    selectedDate,
                    minute ?: 0,
                    second ?: 0,
                ),
                anchorTz = java.time.ZoneId.systemDefault().id,
            ),
        ),
    )
    // 对账只物化"下一次提醒"，而已过时刻的那一次会被 `nextInstance` 跳过。
    // 于是"下午新建每天习惯"在习惯页会显示「今天不安排」，状态圈也点不动。
    // 新建当天先把今天这一次同步落库，用户保存后立刻能打卡；
    // 对账随后仍负责明天起的实例与闹钟。
    materializeTodayOccurrence(item.id)
    // 新建排期之后**必须立刻对账**：实例是 `SqlReconcileGateway.commit` 物化的，
    // 不跑对账就不会有 occurrence 行，于是"新建习惯 → 当天时间线上出现它"
    // 要等到下一次冷启动（那正是审计里那条缺陷）。
    ReconcileScheduler.enqueue(context, cold = false)
    reload()
}

/**
 * 为刚建好的习惯补上"今天这一次"。
 *
 * 只在对账之外补今天，不补历史：`SchedulePlanner.nextInstance` 从今天 00:00 起算，
 * 若规则今天就有实例就落一行；如果规则的下一次在今天之后（例如每周一），
 * 这里什么都不做，交给对账。已存在同排期的今天实例时不重复插入。
 *
 * 这次实例可能是**已经过去的时刻**（下午建了一个 16:09 的每日习惯）。
 * 它不占闹钟——对账仍从 `now` 起注册下一次；但习惯页必须能立刻打卡，
 * 而不是显示「今天不安排」。
 */
private suspend fun PageState.materializeTodayOccurrence(itemId: String) =
    withContext(Dispatchers.IO) {
        val schedule = schedulesRepo.byItem(itemId) ?: return@withContext
        val zone = runCatching { java.time.ZoneId.of(schedule.anchorTz) }.getOrNull()
            ?: return@withContext
        val today = java.time.LocalDate.now(zone)
        val dayStartUtc = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val next = SchedulePlanner.nextInstance(schedule, afterUtcMs = dayStartUtc, ordinalBase = 0)
        if (next !is NextInstance.Found) return@withContext
        val local = java.time.Instant.ofEpochMilli(next.instance.dueUtcMs).atZone(zone)
        if (local.toLocalDate() != today) return@withContext
        if (occRepo.onDate(today.toString()).any { it.scheduleId == schedule.id }) return@withContext
        occRepo.upsert(
            Occurrence(
                id = "${schedule.id}#${next.instance.ordinal}",
                scheduleId = schedule.id,
                ordinal = next.instance.ordinal,
                dueAtUtc = next.instance.dueUtcMs,
                localDate = today.toString(),
                localMinute = local.hour * 60 + local.minute,
                status = OccurrenceStatus.PENDING,
            ),
        )
    }

/** 习惯当前的重复规则。没有排期（导入来的旧数据）返回 null。 */
internal suspend fun PageState.repeatOf(itemId: String): cumulo.core.scheduling.RepeatSpec? =
    withContext(Dispatchers.IO) {
        runCatching { schedulesRepo.repeatOf(itemId) }.getOrNull()
    }

/**
 * 习惯的排期时刻（`minute to second`），没有排期返回 null。
 *
 * **必须从 `schedules.start_local` 读，不能读 `items.due_minute`**：
 * 习惯的时刻是排期属性，条目行永远是空的。编辑弹窗按条目读的时刻会得到
 * "不设时刻"，于是用户打开一次编辑器就会以为习惯没有时间——
 * 而后端又正确地保留了它，界面与数据从此说法不一。
 */
internal suspend fun PageState.scheduledTimeOf(itemId: String): Pair<Int, Int>? =
    withContext(Dispatchers.IO) {
        schedulesRepo.byItem(itemId)?.startLocal?.substringAfter('T', "")
            ?.split(':')
            ?.let { parts ->
                val h = parts.getOrNull(0)?.toIntOrNull() ?: return@let null
                val m = parts.getOrNull(1)?.toIntOrNull() ?: return@let null
                val sec = parts.getOrNull(2)?.toIntOrNull() ?: 0
                h * 60 + m to sec
            }
    }

/**
 * 编辑习惯：标题 / 重复规则 / 时刻 / 维度数值。
 *
 * 复用**已有的排期 id**：新建一个 id 会让旧 `occurrences` 成为孤儿
 * （它们按 schedule_id 关联），而删除旧排期又会让还没发生的实例消失。
 *
 * 重复规则若为空，按每天兜底；习惯不会降级成待办，
 * 旧脏数据重新保存一次即可修复。
 */
internal suspend fun PageState.updateHabit(
    itemId: String,
    title: String,
    repeat: cumulo.core.scheduling.RepeatSpec,
    minute: Int?,
    second: Int?,
    values: Map<String, Double>,
) {
    val existing = withContext(Dispatchers.IO) { itemsRepo.byId(itemId) } ?: return
    val name = title.trim().ifBlank { existing.title }
    val old = withContext(Dispatchers.IO) { schedulesRepo.byItem(itemId) }
    val effectiveRepeat = if (repeat.isNone) cumulo.core.scheduling.RepeatSpec.daily() else repeat
    // 复用**已有的排期 id**：新建一个会让旧 occurrences 变成孤儿
    // （它们按 schedule_id 关联），删旧建新又会让还没发生的实例消失。
    val scheduleId = old?.id ?: java.util.UUID.randomUUID().toString()
    // 起点与锚点时区在这一步**不能漂**：
    // - 日期取原排期起点那一天（不是"今天"）——改个标题不该把已生成的实例
    //   挪到另一个日期基准上；
    // - 时刻为"不设时刻"时保留旧时刻，而不是落成 00:00。
    //   真机上那表现为"编辑一次习惯，它的提醒变成半夜"。
    val oldDate = old?.startLocal?.substringBefore('T')
    val oldMinute = old?.startLocal?.substringAfter('T', "")?.take(5)
        ?.let { hm ->
            val h = hm.substringBefore(':').toIntOrNull()
            val m = hm.substringAfter(':', "").toIntOrNull()
            if (h != null && m != null) h * 60 + m else null
        }
    val oldSecond = old?.startLocal?.substringAfter('T', "")?.split(':')?.getOrNull(2)
        ?.toIntOrNull()
    val startDate = oldDate ?: selectedDate.toString()
    val startMinute = minute ?: oldMinute ?: 0
    val startSecond = if (minute == null) (oldSecond ?: 0) else (second ?: 0)
    val item = newItem(
        id = itemId,
        title = name,
        kind = ItemKind.TASK,
        subtype = TaskSubtype.HABIT,
        nowUtcMs = existing.createdAt,
    )
    sink.record(
        UpsertItem(
            item = item,
            dimensionValues = values,
            schedule = cumulo.core.command.UpsertSchedule(
                id = scheduleId,
                repeat = effectiveRepeat,
                startLocal = cumulo.core.time.LocalDateResolver.dateTimeLabel(
                    java.time.LocalDate.parse(startDate),
                    startMinute,
                    startSecond,
                ),
                anchorTz = old?.anchorTz ?: java.time.ZoneId.systemDefault().id,
            ),
        ),
    )
    // 改时刻要**今天就看得见**：已生成的实例带着自己生成时的 due_at_utc /
    // local_minute，它们在排期落库那一刻就定死了。不跟着改的话，
    // 新时刻只在"以后新生成的实例"上生效，而用户此刻盯着的时间线还是老时间。
    if (minute != null) {
        reschedulePendingOccurrences(
            scheduleId = scheduleId,
            minute = minute,
            second = second ?: 0,
            zoneName = old?.anchorTz ?: java.time.ZoneId.systemDefault().id,
        )
    }
    ReconcileScheduler.enqueue(context, cold = false)
    reload()
}

/**
 * 把某排期下**还没发生**的实例统一挪到新时刻。
 *
 * 逐行算 `startOfDay(local_date) + minute`：UTC 与本地投影必须一起改，
 * 而 startOfDay 依赖时区，SQLite 里算不了，只能一行行来
 * （个人场景一个排期的待发生实例最多几十个）。
 */
private suspend fun PageState.reschedulePendingOccurrences(
    scheduleId: String,
    minute: Int,
    second: Int,
    zoneName: String,
) = withContext(Dispatchers.IO) {
    // 逐行算 `startOfDay(该实例自己的 local_date) + minute`：UTC 与本地投影
    // 必须一起改，而 startOfDay 依赖时区，SQLite 里算不了。
    //
    // 日期取**实例自己的** local_date（为空时按它自己的 UTC 反算），
    // 不取今天：待发生的实例可能落在未来若干天，用今天作基准会把它们
    // 全部压到同一天。时区取排期的 anchor_tz，不是设备时区——
    // 跨时区旅行后改时刻不该把整串实例挪错。
    for (occ in occRepo.pendingOf(scheduleId)) {
        val date = occ.localDate.ifBlank {
            cumulo.core.time.LocalDateResolver.localDate(occ.dueAtUtc, zoneName).toString()
        }
        val dayStart = cumulo.core.time.LocalDateResolver.startOfDayUtcMs(
            java.time.LocalDate.parse(date),
            zoneName,
        )
        val dueAtUtc = dayStart + minute * 60_000L + second * 1_000L
        occRepo.setDue(
            id = occ.id,
            dueAtUtc = dueAtUtc,
            localDate = date,
            localMinute = minute,
        )
    }
}
