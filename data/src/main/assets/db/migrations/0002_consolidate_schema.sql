-- V2__simplify.sql —— 收敛到「日程 / 习惯 / 计划 / 设置 + 5 维 + 填多少加多少」
--
-- V1 是已发布迁移，**只读不改**。本文件把 24 张表收敛到 11 张，并重写列语义。
--
-- ### 为什么大量「建新表 → 拷贝 → 删旧表 → 改名」而不是 ALTER TABLE DROP COLUMN
--
-- SQLite 拒绝删除被 **CHECK 约束**引用的列（`items.priority`、`dimensions.kind`
-- 都在 CHECK 里），也拒绝被索引/触发器/视图引用的列。
-- 与其为了 DROP COLUMN 先去改 CHECK（改完又立刻要删表），不如直接重建：
-- 顺序固定为「建 → 拷 → 删 → 改名」，每一步都可单独验证。
--
-- ### 为什么开头要关外键
--
-- 本迁移要删的表**正是别的表的外键父表**（items 是 item_dimensions 的父表）。
-- `PRAGMA foreign_keys` 在事务内是空操作，所以执行器必须保证脚本不在事务里跑，
-- 且前后各查一次这个开关，确认真的关掉了——否则删表会在中途报错，
-- 而此时旧表已改名、新表已建好，库会停在半迁移状态。

PRAGMA foreign_keys = OFF;

-- ═══════════════ 1. 清理将被删维度的引用行 ═══════════════
-- emo/drive/act 被 item_dimensions / dimension_state / daily_dimension_scores
-- 以 ON DELETE RESTRICT 引用，不先清引用行就删维度会直接失败。
DELETE FROM item_dimensions        WHERE dimension_key IN ('emo','drive','act');
DELETE FROM dimension_state        WHERE dimension_key IN ('emo','drive','act');
DELETE FROM daily_dimension_scores WHERE dimension_key IN ('emo','drive','act');

-- ═══════════════ 2. 删表 ═══════════════
-- 一次性事实：气泡本身就是 item，「记一笔」不再另落一张表
DROP TABLE IF EXISTS captures;
-- 预制建议：新建气泡不提供阅读/跑步/冥想这类预制项
DROP TABLE IF EXISTS presets;
-- 子任务改用 items.parent_id 自引用，不再需要独立清单表
DROP TABLE IF EXISTS checklist_items;
-- 筛选器随「行为」页一起删除
DROP TABLE IF EXISTS item_tags;
DROP TABLE IF EXISTS tags;
-- 日界固定 00:00 后只剩「错过」一件事，直接标在 occurrences.status 上
DROP TABLE IF EXISTS day_settlement_misses;
DROP TABLE IF EXISTS day_settlements;
-- 计划锚点顺延/分类操作随「计划」页重写而删除
DROP TABLE IF EXISTS plan_anchor_audit;
-- 成就：规则与计数均不可信，且入口已收起
DROP TABLE IF EXISTS user_achievements;
DROP TABLE IF EXISTS achievements;
DROP TABLE IF EXISTS achievement_counters;
-- 计量体系整体退役：数值直接填在维度上
DROP TABLE IF EXISTS task_profile;
DROP TABLE IF EXISTS daily_dimension_scores;

-- ═══════════════ 3. dimensions 重建 ═══════════════
-- 删 kind（5 维全是存量型）/ icon / unit_label / weight / is_system / archived_at，
-- 加月与年预期锚点及等级。
UPDATE dimensions SET name = '体质' WHERE key = 'body';
UPDATE dimensions SET name = '认知' WHERE key = 'mind';
UPDATE dimensions SET name = '幸福' WHERE key = 'lang';
DELETE FROM dimensions WHERE key IN ('emo','drive','act');

CREATE TABLE dimensions_v2 (
  key                 TEXT PRIMARY KEY,
  name                TEXT NOT NULL,
  color_hex           TEXT NOT NULL,
  sort_order          INTEGER NOT NULL DEFAULT 0,
  month_anchor        TEXT,
  month_target_level  INTEGER,
  year_anchor         TEXT,
  year_target_level   INTEGER,
  CHECK (month_target_level IS NULL OR month_target_level >= 1),
  CHECK (year_target_level  IS NULL OR year_target_level  >= 1)
);
INSERT INTO dimensions_v2 (key, name, color_hex, sort_order)
  SELECT key, name, color_hex, sort_order FROM dimensions;
DROP TABLE dimensions;
ALTER TABLE dimensions_v2 RENAME TO dimensions;

-- ═══════════════ 4. items 重建 ═══════════════
-- 删 priority（难度乘区随经验引擎退役）/ archived_at / deleted_at / period_anchor；
-- 加 due_date + due_minute（气泡在时间线上的落位）与 parent_id 自引用（子任务）。
--
-- 归档功能已删除，但旧库里 archived_at 非空的条目**不能集体复活**——
-- 它们是用户明确收起来的东西。所以先并进「已删除」再一起过滤掉。
-- 旧 status 的 in_progress/not_started/rolled/abandoned 都归为 pending：
-- 新模型里「做没做完」只有两态，没有「进行到一半」这种需要单独存储的状态。
-- task_subtype='daily'（每天一次的日常）与 habit 职责重合，且「日常」页已并入日程。
-- ⚠⚠ 自引用外键必须**直接写最终表名**，不能写临时表名。
--
-- 真机首装实测（OnePlus OPD2407）在这里翻车过两次：
--   SQLiteException: no such table: main.items_v2
--   while compiling: INSERT INTO items (...)
--
-- 原因：`ALTER TABLE … RENAME TO …` 会把**别处**对该表的引用改写成新名字，
-- 但对**被改名表自己内部的自引用**，行为依赖 SQLite 构建：
--   - Python 内置的 sqlite（门禁 / 单测用的）：**会**改写 → 门禁全绿
--   - Android 的 SQLite：**不会**改写 → 外键永远指向已不存在的 `items_v2`
-- 于是库建好了、`PRAGMA foreign_key_check` 也是空的（外键目标缺失不算违规），
-- 但**任何一条 INSERT INTO items 都会在解析外键时炸掉**——
-- 而报错里的表名是外键里的那个，不是你 SQL 里的那个，第一反应必然是"我 SQL 写错了"。
--
-- 写法：临时表里的外键**一开始就写最终名字** `items`。
-- 建表时旧 `items` 还在，这个前向引用合法；`DROP TABLE items` 时外键是关着的；
-- 改名之后外键文本仍然是 `REFERENCES items(id)` —— 正是我们要的。
-- 两个 SQLite 行为一致，不依赖任何一方的特殊处理。
CREATE TABLE items_v2 (
  id            TEXT PRIMARY KEY,
  owner_id      TEXT NOT NULL DEFAULT 'local',
  kind          TEXT NOT NULL,             -- task | plan
  task_subtype  TEXT,                      -- habit | todo（仅 kind=task）
  title         TEXT NOT NULL,
  note          TEXT,
  status        TEXT NOT NULL,             -- pending | done | skipped
  parent_id     TEXT REFERENCES items(id) ON DELETE CASCADE,
  due_date      TEXT,                      -- 'YYYY-MM-DD'，气泡落在哪一天
  due_minute    INTEGER,                   -- 0..1439；NULL = 待办（无时刻）
  created_at    INTEGER NOT NULL,
  updated_at    INTEGER NOT NULL,
  version       INTEGER NOT NULL DEFAULT 1,
  CHECK (kind IN ('task','plan')),
  CHECK (kind = 'task' OR task_subtype IS NULL),
  CHECK (task_subtype IS NULL OR task_subtype IN ('habit','todo')),
  CHECK (status IN ('pending','done','skipped')),
  CHECK (due_date IS NULL OR length(due_date) = 10),
  CHECK (due_minute IS NULL OR (due_minute >= 0 AND due_minute < 1440))
);
INSERT INTO items_v2
  (id, owner_id, kind, task_subtype, title, note, status, parent_id,
   due_date, due_minute, created_at, updated_at, version)
SELECT i.id, i.owner_id, i.kind,
       CASE WHEN i.kind = 'task' AND i.task_subtype = 'daily' THEN 'habit' ELSE i.task_subtype END,
       i.title, i.note,
       CASE WHEN i.status = 'done' THEN 'done'
            WHEN i.status = 'skipped' THEN 'skipped' ELSE 'pending' END,
       -- 父行可能在这一轮被过滤掉（已归档/已删除），子任务若仍指向它就成了悬空引用。
       -- LEFT JOIN 的条件必须**同时**判父行是否被过滤——只判等值是不够的：
       -- 父行在旧表里始终存在，"存在"这件事不等于"会被搬进新表"。
       CASE WHEN p.id IS NULL THEN NULL ELSE i.parent_id END,
       -- due_date 只表示「气泡落在哪一天」，必须是 YYYY-MM-DD。
       -- 旧库的 period_anchor 是 'YYYY-MM' 或 'YYYY'，语义完全不同，不能拿来填。
       -- 迁移后所有气泡先落在待办，由用户在日程页指定日期/时间。
       NULL,
       NULL,
       i.created_at, i.updated_at, i.version
FROM items i
LEFT JOIN items p
       ON p.id = i.parent_id
      AND COALESCE(p.deleted_at, p.archived_at) IS NULL
WHERE COALESCE(i.deleted_at, i.archived_at) IS NULL
  AND i.kind IN ('task','plan');
DROP TABLE items;
-- RENAME 会把表内的自引用外键一并改写到新表名（legacy_alter_table 默认 OFF）。
ALTER TABLE items_v2 RENAME TO items;
CREATE INDEX idx_items_kind   ON items(owner_id, kind);
CREATE INDEX idx_items_due    ON items(owner_id, due_date, due_minute);
CREATE INDEX idx_items_parent ON items(parent_id);

-- ═══════════════ 5. item_dimensions：weight → value ═══════════════
-- 原来 weight ∈ [0.1,1.0] 是「主/副维度权重」，决定经验怎么分摊；
-- 现在 value 是**用户填的数值本身**，累加进 dimension_state.total_value。
-- 旧权重直接当作数值迁移：量级差异（0.1–1.0 vs 十几）如实说明，不做人为放大。
CREATE TABLE item_dimensions_v2 (
  item_id       TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  dimension_key TEXT NOT NULL REFERENCES dimensions(key) ON DELETE CASCADE,
  value         REAL NOT NULL DEFAULT 0,
  PRIMARY KEY (item_id, dimension_key)
);
INSERT INTO item_dimensions_v2 (item_id, dimension_key, value)
  SELECT item_id, dimension_key, weight FROM item_dimensions;
DROP TABLE item_dimensions;
ALTER TABLE item_dimensions_v2 RENAME TO item_dimensions;
CREATE INDEX idx_item_dim_key ON item_dimensions(dimension_key);

-- ═══════════════ 6. dimension_state：只留累计值 ═══════════════
-- 等级不落库：level = floor(total_value / 100) + 1 由 `DimensionValue.levelOf` 现算。
-- 存等级必然与 total_value 漂移，而漂移之后没有任何东西会把它纠正回来。
CREATE TABLE dimension_state_v2 (
  owner_id      TEXT NOT NULL DEFAULT 'local',
  dimension_key TEXT NOT NULL REFERENCES dimensions(key) ON DELETE CASCADE,
  total_value   REAL NOT NULL DEFAULT 0,
  PRIMARY KEY (owner_id, dimension_key)
);
INSERT INTO dimension_state_v2 (owner_id, dimension_key, total_value)
  SELECT owner_id, dimension_key, total_exp FROM dimension_state;
DROP TABLE dimension_state;
ALTER TABLE dimension_state_v2 RENAME TO dimension_state;

-- ═══════════════ 7. behavior_events：只留不可变事实 ═══════════════
-- 删 direction（正负号在 deltas 的值上）、metric_value/semantic/unit/amount（计量退役）、
-- ratio/delta_value（都由 deltas 推出）、cap_reason（无上限可截）、rule_version（规则引擎退役）。
-- 保留 seq 写入序与 idempotency_key 幂等锚点。
CREATE TABLE behavior_events_v2 (
  id              TEXT PRIMARY KEY,
  owner_id        TEXT NOT NULL DEFAULT 'local',
  seq             INTEGER NOT NULL UNIQUE,
  occurred_at     INTEGER NOT NULL,
  recorded_at     INTEGER NOT NULL,
  tz_name         TEXT NOT NULL,
  local_date      TEXT NOT NULL,
  source          TEXT NOT NULL,
  subject_kind    TEXT NOT NULL,           -- item | plan
  subject_id      TEXT NOT NULL,
  deltas          TEXT NOT NULL,           -- JSON {"body":12.5}，正负号在值上
  idempotency_key TEXT NOT NULL UNIQUE,
  CHECK (subject_kind IN ('item','plan')),
  CHECK (source IN ('user','notification','retroactive','import','system'))
);
-- ⚠ `source` **必须**和 `subject_kind` 一样做映射，这不是可选项。
--
-- 真机首装实测（OnePlus OPD2407，从 V1 覆盖升级）在此崩过一次：
--   SQLiteConstraintException: CHECK constraint failed:
--   source IN ('user','notification','retroactive','import','system')
-- 原因：旧库的 `source` 里存着 **'capture'**（"记一笔"走的那条入口），
-- 而 V2 只映射了 `subject_kind`，`source` 原样带过来 → 撞上新 CHECK →
-- 迁移整体回滚 → **应用每次启动都崩**。
--
-- 为什么宿主机上的迁移测试没抓到：那些测试用**新 schema 的合法值**造数据，
-- 于是永远撞不到 CHECK。而"迁移要面对的是别人库里已经写进去的历史值"
-- 正是迁移存在的唯一理由——用新值测迁移，等于没测迁移。
-- 现在 `tools/schema_check.py` 里有一条门禁专门用**旧形状**的数据跑 V2。
--
-- 取值映射（`source` 只作审计，**不在幂等键里**，所以映射错了不影响正确性）：
--   capture     → user     「记一笔」本来就是用户动作；捕捉已并入 items
--   widget      → user     小部件长按也是用户动作；小部件已删除
--   其余不在新枚举里的值 → import（"来自当前模型之外"，是诚实的兜底而非编造）
INSERT INTO behavior_events_v2
  (id, owner_id, seq, occurred_at, recorded_at, tz_name, local_date, source,
   subject_kind, subject_id, deltas, idempotency_key)
SELECT id, owner_id, seq, occurred_at, recorded_at, tz_name, local_date,
       CASE source
         WHEN 'capture' THEN 'user'
         WHEN 'widget'  THEN 'user'
         WHEN 'user'         THEN 'user'
         WHEN 'notification' THEN 'notification'
         WHEN 'retroactive'  THEN 'retroactive'
         WHEN 'system'       THEN 'system'
         ELSE 'import'
       END,
       CASE WHEN subject_kind = 'capture' THEN 'item' ELSE subject_kind END,
       subject_id, deltas, idempotency_key
FROM behavior_events;
DROP TABLE behavior_events;
ALTER TABLE behavior_events_v2 RENAME TO behavior_events;
CREATE INDEX idx_be_seq  ON behavior_events(owner_id, seq);
CREATE INDEX idx_be_date ON behavior_events(owner_id, local_date);
CREATE INDEX idx_be_subj ON behavior_events(subject_id, seq);

-- ═══════════════ 8. occurrences：补本地日期与时刻 ═══════════════
-- 日程页要按「某一天 + 某一分钟」排时间线，原来只有 UTC 毫秒，
-- 每次查询都得在 Kotlin 侧换算并处理时区，落库一份才能按索引筛。
ALTER TABLE occurrences ADD COLUMN local_date TEXT;
ALTER TABLE occurrences ADD COLUMN local_minute INTEGER;
UPDATE occurrences SET local_date = '' WHERE local_date IS NULL;
CREATE INDEX idx_occ_day ON occurrences(owner_id, local_date, local_minute);

-- ═══════════════ 8b. android_alarms：补触发日桶 ═══════════════
-- 节流阀要问"今天已经发了几条"。答案就是**租约被标成 fired 的条数**，
-- 所以要在标 fired 的那一刻把当天桶号一起写下来。
-- 不另建配额表：那是必须与租约保持同步的第二份派生数据，
-- 而同步失败的表现是"明明没发几条却提示超限"，极难排查。
ALTER TABLE android_alarms ADD COLUMN fired_bucket INTEGER;
CREATE INDEX idx_alarm_bucket ON android_alarms(state, fired_bucket);

-- ═══════════════ 9. app_meta：换掉随功能删除而失效的键 ═══════════════
--
-- ⚠ 必须连 `set.*` 一起删，而且这份清单是**从真机旧库里读出来的**，不是凭记忆列的。
-- 真机（OnePlus OPD2407，升级前）实际存在这 10 个键：
--   day_start_hour(4)          ← V1 种子写入，从来没有写入方（历史 bug）
--   last_settled_date           ← 日结退役
--   owner_id / timezone         ← 保留
--   rule_version(1)             ← 规则引擎退役
--   set.daily_cap(48)           ← 通知上限不再是设置项
--   set.day_start_hour(10)      ← 用户自己改过的日界；日界现已固定 00:00
--   set.quiet_start_min(300)    ← 安静时间删除
--   set.quiet_end_min(1410)     ← 同上
--   set.reduce_motion(false)    ← 动效开关删除，改读系统动画缩放
--
-- 只删前三个会让这 5 个 `set.*` 变成**没有任何写入方也没有读取方的死键**：
-- 它们既不会生效，又留在用户自己的库里，导出时还会被一起写进 settings.md。
-- 留着死键的代价是"以后看到这条记录的人要重新查一遍它到底还有没有用"。
DELETE FROM app_meta WHERE key IN (
  'day_start_hour', 'rule_version', 'last_settled_date',
  'set.daily_cap', 'set.day_start_hour',
  'set.quiet_start_min', 'set.quiet_end_min', 'set.reduce_motion'
);
INSERT OR REPLACE INTO app_meta (key, value, updated_at) VALUES ('notifications_enabled','1',0);
INSERT OR REPLACE INTO app_meta (key, value, updated_at) VALUES ('muted','0',0);

-- ═══════════════ 10. 新表：节假日 ═══════════════
-- 周末不落库：按日期算。落库的只有法定放假日与调休上班日，
-- 因为这两类**无法推算**（每年由国务院单独发文）。
CREATE TABLE holidays (
  local_date TEXT PRIMARY KEY,
  name       TEXT NOT NULL,
  kind       TEXT NOT NULL,                -- holiday | workday
  CHECK (kind IN ('holiday','workday'))
);

PRAGMA foreign_keys = ON;