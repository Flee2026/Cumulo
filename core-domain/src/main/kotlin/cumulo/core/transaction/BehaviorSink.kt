package cumulo.core.transaction

import cumulo.core.command.Command

/**
 * 落库出口（端口）。实现由 `data` 层提供（复用 `SettlementTransaction` + `TxPlan`）。
 *
 * ### 为什么端口在领域层
 *
 * `:data` 依赖 `:core-domain`，`:app` 依赖 `:data`——这条方向是单向的。
 * 端口若声明在 `:app`，`:data` 的实现类就必须反向引用上层，直接成环（且当前根本编译不过）。
 * 契约属于领域，实现属于基础设施，这也是 SDD §4.1 分层图里的原意。
 *
 * ### 参数是 `Command` 而不是 `RecordBehavior`
 *
 * 端外入口（小部件、通知）发的是"记一笔"，但**今日页手势也要走同一个 sink**，
 * 而它发的是 `CompleteOccurrence`——「让某个日常当天算完成」是另一件事，
 * 不能拿 `RecordBehavior` 顶替（那会落成 `Capture`，Item 当天并不会算完成）。
 *
 * 若接口只收 `RecordBehavior`，今日页就得另开一条写入路径，
 * 于是幂等键 / seq 出现第二份实现——那正是 I1–I5 要防的。
 * 所以这里收 `Command` 全集：一条写入路径，多种命令。
 *
 * ### 为什么不接收 `TxPlan`
 *
 * 六步顺序与锁序由命令唯一决定（`TxPlan.of(command)`）。曾把 `plan` 作为带默认值的参数
 * 暴露出来，结果是所有调用点都传 `TxPlan.of(command)`——一个永远等于默认值的参数，
 * 只会让人以为"存在一种需要外部指定计划的场景"。
 */
interface BehaviorSink {
    suspend fun record(command: Command)
    suspend fun recordBatch(commands: List<Command>)
}
