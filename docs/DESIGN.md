# Cumulo 设计

## 架构与平台边界

- Cumulo 是 Android 14+（API 34）、目标 Android 15（API 35）的离线个人成长记录应用。
  应用记录用户输入的事实并呈现结算结果，不提供行为建议或预测。
- 外部应用 ID 与 Android namespace 均为 `app.cumulo.mobile`，Kotlin 包为 `cumulo.*`。应用数据使用当前 Cumulo 标识，不保留旧品牌兼容层。
- 运行路径全在 Kotlin：
  - `core-domain/`：纯 JVM 领域模型、规则与命令（无 Android 依赖）；
  - `data/`：SQLite 实现（迁移、仓储、事务写入、对账网关、Markdown / JSON 落库）；
  - `app/`：Compose UI 与 Android 平台接入（通知、端外入口、开机对账）。
- **SQLite 是运行时存储，Markdown / JSON 是交换格式，Markdown 也是出厂默认格式**。
  首次建库时从 `assets/dimensions.md` 与 `assets/holidays/<year>.md` 灌入出厂值；
  维度与节假日的唯一事实源是这两个 Markdown 资产，不再有 SQL 种子。
- schema 的唯一事实源是 `data/src/main/assets/db/migrations/0001..0011_*.sql`。
  `CumuloDatabase.SCHEMA_VERSION = 11`；已发布脚本一经上线不得改写，只能追加新版本。
  `MigrationIntegrity` 固定 0001–0011 的 SHA-256，运行时迁移和 JVM 检查均校验原始资产。

## 数据模型（11 张表）

| 表 | 装什么 | 为什么留着 |
|---|---|---|
| `schema_migrations` | 迁移账本 | **唯一**记录库经历过哪些版本；清空数据也不删它 |
| `app_meta` | 设置项（通知开关、响铃、时区） | 设置是配置，不是用户数据；`muted` 是「响铃」的内部存储 |
| `dimensions` | 维度定义：key、名称、顺序 | 维度是配置不是代码，增删改在计划页完成 |
| `items` | 气泡与计划条目：`kind(task\|plan)`、`task_subtype(habit\|todo)`、`parent_id`、`due_date`、`due_minute`、`due_second`、`status`、`sort_order` | 一个气泡就是一行；待办顺序直接写在 `sort_order` |
| `item_dimensions` | 一个气泡在各维度上填的数值 | 每维至多一行，值就是用户填的数 |
| `schedules` | 习惯的重复规则（RFC 5545 RRULE） | 只服务会重复的习惯 |
| `occurrences` | 习惯某天的实例：UTC 时刻 + `local_date` / `local_minute` + 状态 | 时间线按「某一天 + 某一分钟」查询，避免每次查询换算时区 |
| `android_alarms` | OS 闹钟租约 | 冷启动 / 改时区 / 权限恢复后需要全量对账 |
| `dimension_state` | 每个维度的 `total_value` | 只存总值；等级现算 |
| `behavior_events` | 行为事实：`seq` / `occurred_at` / `local_date` / `deltas` / `idempotency_key` | 普通操作只追加；隐私永久删除除外 |
| `holidays` | 法定放假日与调休上班日 | 两类都无法按日期推算，必须落库 |

### 刻意的取舍

- **`android_alarms` 只清 `cancelled`。** `cancelled`（取消 / 注册失败）没有任何消费者，
  却会让 `loadLeases()` 的全表扫描随使用时长增长；对账每次运行按
  `Constants.LEASE_RETENTION_MS`（7 天）窗口批量删除阈值前的行，不新增定时器或迁移。
  `scheduled` 是对账唯一消费的状态，`fired` 还承担当日 6 条节流（`fired_bucket`），
  两者都不动；判定与删除共用同一份结果，失败整体回滚且不影响整次对账。
- **一次性任务的时间在 `items` 上，不在 `schedules` 上。** 不重复的事情不需要 RRULE。
- **`occurrences.status` 只有 pending / done / dismissed / missed 四态。**
  `dismissed`（今天不做）与 `missed`（过期没做）在界面上都投影成未完成；
  气泡只有三态，多造显示态会让状态失真。
- **等级不落库。** 派生值现算，避免导入或手工改总值后与等级漂移。
- **`item_dimensions.value` 是用户填的数值本身**，不是主 / 副维度权重。
- **`occurrences.local_display` 已删除**（V10）。它由 `due_at_utc + local_date/local_minute`
  推导，曾有多个写入者且没有读取者；显示时刻统一在渲染边界格式化。
- **`items.note` 承载计划表编码**（`PlanTable`）。计划是目标，不施加维度数值，也不进时间线。
- **待办顺序是 `items.sort_order` 一个整数**（V11）：列表第一条序号最大，新建取 `MAX+1`；
  保留既有排序字段与查询语义，不引入第二张顺序表。日程页长按待办进入全天安排，不再以拖动重写待办顺序。
- **维度不再有颜色**（V11 删除 `color_hex`）：颜色不是维度身份，气泡与选中色是主题属性。

## 5 个维度

| key | 名称 |
|---|---|
| `body` | 体质 |
| `mind` | 认知 |
| `lang` | 幸福 |
| `soc` | 社交 |
| `econ` | 经济 |

- 改显示名、不改 key：key 是 `item_dimensions.dimension_key` 与事件 `deltas` 的关联键。
- 5 个维度全是存量型；维度表只有 key / 名称 / 顺序，维度 key 与中文名不得内联在业务代码里。
- 明暗与对比度契约见 [SPEC.md 的色彩语义](SPEC.md#色彩语义)。

## 时间：日界固定本地 00:00

- `local_date` 由 `(occurredAtUtc, tzName)` 唯一决定，可重算；改时区只重算投影，不改写历史事实。
- **00:00 一过就算第二天**，没有 `day_start_hour` 设置。
- **日窗不写死 24 小时**：夏令时进入日 23h、退出日 25h；日窗按 `ZoneRules` 实算。
- 通知配额桶先换算到本地时间再切。

## 成长模型：一条规则

```
维度值 = 用户填的数字之和（填多少加多少，永不截断）
等  级 = max(1, floor(值 / 100) + 1)     无上限
进  度 = clamp(值 / (预期等级 × 100) × 100, 0, 100)   未设预期时为 null
```

## 数据正确性不变量

1. **普通操作不改写 `behavior_events`。** 派生统计是可重建投影；撤销通过追加反向
   `deltas` 表达。永久删除回收站记录是事件不可变的唯一记录级例外：删除整个条目子树、
   关联事件、排期、实例和闹钟租约，再按剩余事件重建受影响的维度累计值。
   三天过期清理复用同一路径。清空与出厂重置是用户确认的整体数据销毁操作。
2. **事件顺序在事务内分配。** 追加事件取当前 `MAX(seq)+1`；幂等命中和不写事件的命令
   不占序号。永久删除后允许序号空缺，不以序号连续性推断记录完整性。
3. **幂等键唯一。** 写入前先查 `idempotency_key`，同一键最多落一条事件。
4. **单写路径，顺序固定**：`取 seq` → `追加事件` → `累加 dimension_state`，同一
   `BEGIN IMMEDIATE` 事务内完成；行为写入由 `BehaviorSink` 统一处理。
5. **连接级 PRAGMA 对每条连接生效**：`journal_mode=WAL`、`busy_timeout=5000`、`foreign_keys=ON`。
   并发安全来自单写者 + 固定语句顺序 + 幂等键，而不是应用层锁。

连接 / 迁移纪律：

- 新库首次迁移时 `schema_migrations` 尚不存在，先建表再查 checksum；
  返回行的 PRAGMA 必须经查询接口执行，不能用 `execSQL`。
- 0002 迁移开头 `PRAGMA foreign_keys = OFF`，必须在事务外执行；迁移执行器保证脚本不在事务里跑。

## 容器、状态与加载

- `AppGraph` 只负责创建进程内单一 `AppContainer`。容器持有数据库、`CumuloQueries`、
  `CumuloCommands` 与导入导出服务；查询边界集中仓储访问，命令边界委托事务写入器。
  页面不直接持有数据库或仓储，不引入 DI、导航或 ORM 框架。
- `PageState` 是生命周期管理的 `ViewModel`，通过只读 `StateFlow<CumuloUiState>` 发布页面快照，
  Compose 按生命周期收集。数据库查询在 IO 调度器执行，刷新通过互斥边界串行提交。
  写操作按职责拆到 `PageStateItemActions.kt` / `PageStateHabitActions.kt` / `PageStatePlanActions.kt`。
- 激活页面时只加载当前目的地的数据：日程读取日期任务和子任务，习惯读取习惯及统计，
  计划读取维度、计划及年度统计，设置仅在回收站子页读取删除记录。月历另按显示月份查询。
  回收站过期清理由独立命令执行，在首次激活及进入回收站时触发，不要求启动时查询所有页面。
- 多选完成、删除和恢复使用一次批量事务；成功后只刷新和安排提醒对账一次。
  任一条写入失败则整体回滚，界面保留选择并显示错误。
- 提醒先选定实际实例 ID，再向系统注册并提交同一 ID。对账请求串行保留；
  `WARM` 比较变化，`REOPEN` 重建未来提醒并保留迟到投递，`COLD` 在系统闹钟丢失后重建。
  完成实例跳过本次提醒，软删除保留租约供对账取消；投递前复核当前状态、删除标记与时刻。
- `ItemRow` 是页面读取模型；气泡状态 `DONE` 只由当天实例或条目自身决定。
- `MainActivity` 处理 Intent、权限、主题接入和待导入副本的偏好存储；根组合在 `CumuloApp.kt`。Activity 作用域的 `DataTransferState` 管理确认后的数据操作、忙碌状态、结果与待导入 URI，跨 Activity 重建共用同一所有者。
- 设置页路由在 `CumuloApp`，`SettingsPage` 渲染根列表或子页；常规子页与回收站在 `SettingsSections.kt`，外观编辑在 `SettingsAppearance.kt`。
- 目的地、设置子页、列表位置、日期、筛选和选择等轻量界面状态使用 Compose 可保存状态；
  它们不代替数据库事实。通知权限由 Activity 处理，拒绝后提供说明或系统设置入口。
  滑动仍是任务操作入口，并提供对应的无障碍自定义动作。

## 主题与布局

- 产品颜色的事实源为 `app/src/main/res/values/colors.xml`。冻结接口 `ThemeMode` 提供跟随系统、浅色、深色三种模式；`AccentPreset` 提供中性及蓝、青、绿、琥珀、珊瑚、紫七组强调色。`PaletteColors` 分别保存 `primary`、`selection`、`surface`、`card`、`bubble` 五类自定义颜色，配合资源语义色构成运行时 `AppPalette`。
- `ThemeSnapshot` 固定保存模式、强调色与明暗两套 `PaletteColors`；`SavedTheme` 为快照附加稳定 ID 和名称；`ThemeState` 包含当前配置及命名主题列表。这些接口与 `ThemeCustomization` 的公开操作保持稳定。
- `ThemeCustomization` 使用现有 `theme_customization` 偏好存储。每次变更将完整 `ThemeState` 编码为 `theme_state_v3` JSON，与 `theme_version = 4` 在同一个 `SharedPreferences.Editor` 中一次 `apply()` 提交，不拆分保存模式、配色和命名列表。默认跟随系统并采用中性强调色，日间使用近白背景与中灰区块、任务泡，夜间使用深灰背景与更深的区块、任务泡。升级只替换与已知 v3 默认值相同的当前颜色，保留其余改色及所有命名快照；编码结构和旧键不变。
- 命名保存创建独立快照；后续修改当前配置或应用其他主题不改变已保存内容。名称去除首尾空白、限 24 字符，并拒绝空名称和忽略大小写的重名；覆盖和删除均由界面显式确认。应用快照恢复模式与两套配色，同时保留命名主题列表。
- 外观设置将模式和强调色紧凑分列排列，并提供选中语义。五类颜色均用行内可拖动色相条与可编辑 RGB 输入，饱和度、明度在同一行组内展开；不打开颜色输入弹窗。RGB 保留未完成输入及自身提交回显，外部改色和明暗编辑切换同步显示，失焦后规范化。
- `CumuloTheme` 明确设置完整 Material 色槽，根据实际底色推导文字与表面层次；正文与辅助正文按 4.5:1、关键控件按 3:1 校正。`AppPalette.chrome` 从背景与区块中较暗者派生外壳颜色，`onChrome` 提供对应前景。统一 `selectionColor` 优先保证白色 `onSelection` 的 4.5:1，同时尽量区分任务、区块与外壳；`selectionBorder` 为填充色兼容别名。独立派生 `selectionControlBorder`，控件再通过 `controlBorderOn(background)` 按实际周围底色校正 3:1；自定义极端配色不强迫填充同时承担白字和所有外底色的对比度。任务及计划表选中只画外框，不染内部内容。强调、完成、警告、删除、节日各有语义色，系统栏图标随外壳明暗变化；具体契约见 [SPEC.md](SPEC.md#色彩语义)。
- `taskRowHeight()` 使用 Compose 字体单位换算，并按正文实际缩放比例计算非线性字体缩放下的行高，供任务卡片、滑动布局和拖动影子共用。
- 日程页日常显示紧凑列表：日历为独立 `SectionCard`，切换项、时间线或待办列表及批量操作共用另一张 `SectionCard`。`CumuloApp` 保存 `TimelineFilter`，在日程顶栏通过同一菜单选择全部／未完成／已完成；`filterScheduleRows` 同时过滤两个列表，切换列表不重设筛选，通知定位或成功安排后恢复全部。批量操作不另包区块卡，使用共享多选栏自身的高区分表面。
- 日历保持同一已测量节点，由 `CalendarCollapseState` 控制可见高度；`NestedScrollConnection` 先消费向上输入收起月历，余量交给列表，列表顶部的向下输入展开月历。快速释放依方向、其他释放依半高阈值吸附，并提供月历区域直接拖动与无障碍收展动作。任务拖动开始时同步 `freeze()` 停动画、冻结高度；嵌套滚动、月历直接拖动与收展动作均不得改变拖动中的视口，拖动结束后再吸附未完成的收展。
- 页面持有单一 `AllDayDragCoordinator`；冻结接口 `DragSession` 保存源条目、拖动开始时的选中日期、指针与目标槽位，`DropPlan` 仅表达 `NoOp` 或 `Place`。长按时间线或待办后，源列表继续挂载并冻结行快照与自动定位，源行保留手势所有权，全天网格与拖动影子由页面叠层管理。
- `AllDayTimeLayout` 冻结当天完整时间线，参考气泡不受当前完成状态筛选限制，并排除正在拖动的源气泡。时间范围为 00:00–23:55，以五分钟为落点；每小时保留 144dp 时间高度，每个参考气泡另加完整行高与间距，不覆盖或压缩空白时段。气泡带映射回该气泡时刻，空白带扣除之前的气泡高度后映射时间；相同时刻沿用时刻、创建时间和稳定键的顺序。Canvas 绘制 288 条刻度，只布局 24 个小时标签及视口附近的完整参考气泡，不创建 288 个重型 Compose 行。
- `DragScrollTuning` 集中定义滚动参数，按设备密度换算为像素。`DragScrollController` 从起点累计 4dp 位移后锁定初始方向，以 80dp/s 持续滚动；同向上下各 56dp 边缘区按 smoothstep 接近程度平滑加速，最高 480dp/s。从当前方向最远位置回退至少 12dp 后才切换方向，避免单次抖动反转；已有速度在 150ms 内平滑过零至新方向。指针越出视口仍可驱动滚动，但落点无效；到列表边界或滚动未被完整消费时速度归零。松手或取消同步停止滚动帧任务并清会话；返回、切换日期、列表或筛选、布局坐标变化、离开组合以及生命周期 `ON_PAUSE`／`ON_STOP`／`ON_DESTROY` 均取消，不提交旧目标。
- 有效落点直接经 `PageState.placeAt()` 构造单条命令，由 `BehaviorSink` 在单次数据库事务内提交；成功后刷新列表并安排提醒对账，不先移动源卡片。取消、无目标或原分钟未变不写入并保留原秒数；改动时分后秒归零，无日期待办同时写入冻结目标日期和时刻，习惯仅更新当前发生项，并在同一次更新中清除旧 `snooze_until_utc`，不改重复规则。失败回滚并显示操作错误，排序继续使用现有字段。
- 计划页保持单个 `LazyColumn`，按维度、计划表、年度完成度分成三个 lazy item 与三张 `SectionCard`。`PlanSectionHeader` 在各组标题下绘制分割线，计划表名称左对齐并在表格上方另加分割线。维度标题和所有维度行同卡，名称 56dp、等级 48dp，进度占剩余宽度并在 10dp 条上显示百分比；大字号放大固定列并由所有行共享横向滚动状态。计划表标题、操作和所有计划表内容同卡，内部没有额外卡片；年度完成度独立成卡，比例在左、五级图例在右。表格保持横滚及 Markdown 编辑，行列加减按钮方形、无内边距并贴表格，保留按钮角色与至少一行一列约束。回收站仍由单个 `LazyColumn` 逐项加载。
- `SelectionActionBar` 与 `SelectionAction` 统一日程、习惯和回收站的多选布局：已选数量、全选／反选／取消及业务动作分别分组，使用 `FlowRow` 保持至少 48dp 触控高度并适应大字号。背景与前景使用 `chrome`／`onChrome`，描边按实际背景校正，危险动作单独校正删除语义色。`BatchActionBar` 保留页面既有回调和可选全选入口；回收站只提供恢复与永久删除。`retainedSelection` 在列表变化时移除失效 ID，`invertedSelection` 只对当前集合取补集；失败不主动清选择，成功刷新后清理。
- `DialogActions` 在双按钮 `AlertDialog` 的单一操作槽内放置全宽行，左取消、右确认，两枚等宽描边按钮分列两端并至少 48dp 高；保留独立启用态、危险确认色与场景标签。单按钮结果只保留描边关闭按钮；图形表格编辑器仍保留四操作工具行，Markdown 文本编辑把复制移到标题旁并复用底部双按钮。
- 任务和习惯编辑器分别保留保存路径，使用居中的标题、频率与维度名称以及分区 `EditorSection`。`DimensionStarRating` 统一使用 32dp 实心星图标、48dp 触控槽与两端分布，已选数量使用强调色，其余为中性色，再次点击当前值可清零。时、分、秒（HMS）三列与习惯自定义年／月／天间隔三列分别共用一个固定中央 `NumberWheelSelectionFrame`，框以 `selectionColor` 填充、选中数字使用白色 `onSelection`，子列不再各绘选框，数字按离中心的距离缩放与着色。`TimeWheelDraft` 同步合并各列事件，防止同一帧修改多列时覆盖其他分量；滚轮停止时先发布最终吸附值，再解除保存禁用，编辑时间仍保留秒精度。`HabitRepeatDraft` 在用户未改频率控件时保留原始组合重复规则及大间隔值，只在明确编辑后重建规则，`Int.MAX_VALUE` 间隔保留静态值与重设入口。子任务以实际布局宽度自适应，并与父任务共用分组外框。
- 页面最大内容宽度 840dp；主题集中定义排版、间距与圆角，无额外布局框架。

## 导入结果与状态恢复

- `ImportResult<T>` 区分 `Success` 与读取、解析、空内容、备份、写入五类失败；界面文案独立于控制流，不再以中文前缀判定成败。
- 新选择通过已安装文件管理器或系统选择器取得 URI，按块读取并限制为 32 MiB，复制到应用私有 `filesDir/import-staging`。`ImportStaging` 先写 UUID 命名的 `.part`，同步后改名为 `.import`；`stageImport` 在 IO 块中捕获文件归属，取消或交接失败时在不可取消的 IO 清理中移除未认领副本，不删除外部源文件。启动清理遗留临时文件，但保留当前已持久化的待确认副本。
- 待确认状态只在现有偏好键保存私有副本 URI，解析为不可变 `ImportPlan`；确认执行预览中的同一份内容，不重新读取可能变化的原文件。Activity 或进程恢复后从该副本重建预览，不恢复旧报告；历史保存的文档 URI 仍兼容读取，消费后释放旧 SAF 权限。取消、替换或成功导入后删除所属副本；读取失败或无可导入内容时无有效确认入口。格式、自然键匹配和数据库结构保持现有协议：同类同名行按文件出现顺序与已有导出顺序逐一匹配，不足时新增；文件不含稳定 ID，无法唯一消除导出后重排和重名父级的歧义。
- `DataTransferState` 在 Activity 作用域持有待导入 URI、执行状态、结果与主题所有者，确认操作同步设置忙碌门控，再在 `viewModelScope` 中以不可取消区间完成写入及后续刷新。Activity 重建保留同一状态，禁止重复确认与执行中取消；进程恢复只重建待确认预览，不假设仍有旧协程。导入预先备份后在单次事务中写入，失败保留副本与预览供重试。导出格式使用可保存状态跨文件选择器重建保留，格式选择位于内容区，底部取消／导出使用共享双按钮。
- 仅成功导入后刷新数据并安排对账；失败结果明确表示停止或回滚。清空与重置也先备份，重置复用事务并在成功后恢复主题。
- 自动备份统一位于应用备份目录，以 `pre-import-` / `pre-clear-` / `pre-reset-` 区分来源。
  成功操作后清理为最近三份且不超过七天；失败操作保留恢复备份。轮换失败不回滚已提交的数据，
  后续成功操作再尝试清理。用户手动导出不参与轮换。

## 参考

- [`core-domain/`](../core-domain/)：Kotlin 领域模型、命令与规则。
- [`data/`](../data/)：SQLite 持久化、迁移与投影。
- [`app/`](../app/)：Android UI 与平台能力。
- [RFC 5545](https://www.rfc-editor.org/rfc/rfc5545)：重复规则语义。
- 产品取舍参考 Loop Habit Tracker 的低摩擦离线记录、Habitica 的 habit / daily / todo 区分
  （不采用惩罚机制），以及 Super Productivity 对当前事项的聚焦。
