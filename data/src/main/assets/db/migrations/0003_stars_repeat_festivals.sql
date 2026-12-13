-- V3__stars_repeat_festivals.sql —— 评星 + 自定义重复 + 节日
--
-- V1 与 V2 都是**已发布迁移，只读不改**：`schema_migrations` 里记着它们的
-- checksum，`CumuloDatabase.verifyChecksum` 每次启动都比对，改一个字就会让
-- 设备上已有的库直接启动失败。所以本轮的三处 schema 变更全部走 V3。
--
-- ── 本轮改三件事 ───────────────────────────────────────────────────────
--
-- 1. `dimensions`：删月锚点/月预期等级/年锚点/年预期等级四列。
--    产品原话「那种年月等级预期的功能删掉吧，感觉有点多余」。
--    进度改由「累计星数 → 等级进度条」单条表达，不再有两个互相打架的百分比。
--
-- 2. `schedules`：RRULE 那一套换成**结构化重复**（RepeatSpec）。
--    删 rrule / rdate / exdate / window_start / window_end / end_condition，
--    加 repeat_years / repeat_months / repeat_days / repeat_weekdays / repeat_monthdays。
--
-- 3. `holidays`：`local_date` 单列主键改复合主键 `(local_date, name)`，
--    kind 加 `festival`，并加 `is_custom` 让用户自己加的节日不被内置数据覆盖。
--
-- ── 为什么又用「建 → 拷 → 删 → 改名」 ─────────────────────────────────
--
-- `dimensions` 的四列**在 CHECK 里**（`month_target_level >= 1`），
-- SQLite 拒绝 DROP 被 CHECK 引用的列。与 V2 里 items / item_dimensions 同理：
-- 与其为了 DROP 先去改 CHECK（改完又立刻要删表），不如直接重建。
--
-- `schedules` 与 `holidays` 的被删列**不在任何 CHECK 里**，理论上可以
-- ALTER TABLE DROP COLUMN；但 `schedules` 要同时加 5 列、`holidays` 要换主键，
-- 一次重建比「5 次 ADD + 6 次 DROP」更容易逐步验证。
--
-- ── 关于 RENAME 与自引用外键 ───────────────────────────────────────────
--
-- V2 的注释已经写过一次，这里复述因为 V3 又碰到了同一件事：
-- `ALTER TABLE … RENAME TO …` 会把**别处**对该表的引用改写成新名字，
-- 但对**被改名表自己内部的自引用**，行为依赖 SQLite 构建
-- （Python 内置 sqlite 会改写，Android 不会）。
--
-- 本文件里两张被重建的表都**没有任何外键**，因此不存在这个分歧；
-- `items.parent_id REFERENCES items(id)` 那个自引用在 V2 里已经是最终表名。
-- 若将来在 V3 里重建 `items`，务必照旧把外键直接写成 `items`。

PRAGMA foreign_keys = OFF;

-- ═══════════════ 1. dimensions：删月/年预期四列 ═══════════════
-- 只剩 key / name / color_hex / sort_order 四列。
-- `color_hex` **必须保留**：界面已改成「维度颜色统一」（见 docs/UI.md 的色彩语义），
-- 但 `tools/a11y_check.py` 仍以这 5 个色值校验明度带 [62%,75%] 与四个表面对比 ≥3:1。
-- 颜色统一是**渲染层**的决定，不是把数据删掉的理由——真删了 a11y 门禁立刻红，
-- 而那五条断言验的是历史实测过的色觉模拟结论。
CREATE TABLE dimensions_v3 (
  key         TEXT PRIMARY KEY,
  name        TEXT NOT NULL,
  color_hex   TEXT NOT NULL,
  sort_order  INTEGER NOT NULL DEFAULT 0
);
INSERT INTO dimensions_v3 (key, name, color_hex, sort_order)
  SELECT key, name, color_hex, sort_order FROM dimensions;
DROP TABLE dimensions;
ALTER TABLE dimensions_v3 RENAME TO dimensions;

-- ═══════════════ 2. item_dimensions：value 变成「星数」 ═══════════════
-- 语义从「用户填的任意数字」变成「这一格打了几颗星」，取值 0..5。
--
-- ⚠⚠ **刻意不加 `CHECK (value BETWEEN 0 AND 5)`**。
--
-- 理由与 V2 里那两条注释同源：真实库里已经存在 > 5 的 value
-- （上一轮模型允许任意数字，V2 把旧的 `weight` 0.1–1.0 也原样搬了过来）。
-- 加上 CHECK 的那一刻，`INSERT … SELECT` 会在迁移途中撞约束，
-- 迁移整体回滚，**应用每次启动都崩**。
-- 而"库里存了 7 颗星"这件事本身不致命：读的时候夹到 5（`DimensionValue.starsOf`），
-- 界面显示 5 颗星，累计值里那多出来的部分保留着——用户可以回去改。
-- 删数据才是不可逆的那一步。
CREATE TABLE item_dimensions_v3 (
  item_id       TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  dimension_key TEXT NOT NULL REFERENCES dimensions(key) ON DELETE CASCADE,
  value         REAL NOT NULL DEFAULT 0,
  PRIMARY KEY (item_id, dimension_key)
);
INSERT INTO item_dimensions_v3 (item_id, dimension_key, value)
  SELECT item_id, dimension_key, value FROM item_dimensions;
DROP TABLE item_dimensions;
ALTER TABLE item_dimensions_v3 RENAME TO item_dimensions;
CREATE INDEX idx_item_dim_key ON item_dimensions(dimension_key);

-- ═══════════════ 3. schedules：RRULE → 结构化重复 ═══════════════
--
-- ### 为什么删掉 RRULE
--
-- 界面要求是「默认 0 年 0 月 0 天（就是不重复），三个数字都可以调」。
-- 这三个数字就是 `repeat_years / repeat_months / repeat_days`：
-- 每天 = 0/0/1，每周 = 0/0/7，每月 = 0/1/0，每年 = 1/0/0。
--
-- 而 RRULE 表达不了**并集**：`FREQ` 只能有一个，
-- 「每周一三五 且 每月 1/2/7 号」无法用单条 RRULE 描述。
-- 结构化的 RepeatSpec 没有 FREQ 这个字段——三段间隔 + 两个选择器，
-- 命中任意一条即成立，所以并集是**自然结果**而不是特例。
--
-- ### end_condition 为什么一起删
--
-- 它装的是 `COUNT` / `UNTIL` 两个 RRULE 专有的终态。
-- 新模型里重复规则只有三个非负整数，没有"做几次为止"，也没有"到哪天为止"；
-- 保留这一列就是保留一个**永远只写着 'never'、没有任何写入方会改成别的值**的死列。
-- `ScheduleStatus` 因此收敛成 active / cancelled 两个值（见 Model.kt）。
--
-- ### 旧 rrule 怎么搬过来
--
-- 只搬**能无损表达**的四种，剩下的退化为「每天」而不是「不重复」——
-- 一条每 90 分钟一次的提醒若被搬成"不重复"，它就永远不再发生了，
-- 而用户看到的是"我明明设了重复"。退化到每天至少还会继续出现。
-- 手写 md 导入可以写 `FREQ=HOURLY;…`（`Md.decodeRule` 允许直接写 RRULE），
-- 所以这一类数据**真的可能存在**，不能假设不存在。
CREATE TABLE schedules_v3 (
  id                  TEXT PRIMARY KEY,
  owner_id            TEXT NOT NULL DEFAULT 'local',
  item_id             TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  start_local         TEXT NOT NULL,
  anchor_tz           TEXT NOT NULL,
  repeat_years        INTEGER NOT NULL DEFAULT 0,
  repeat_months       INTEGER NOT NULL DEFAULT 0,
  repeat_days         INTEGER NOT NULL DEFAULT 0,
  -- RRULE 的 BYDAY 缩写，逗号分隔（'MO,WE,FR'）；空 = 不用星期选择器。
  repeat_weekdays     TEXT NOT NULL DEFAULT '',
  -- 每月几号，逗号分隔（'1,15'）；空 = 不用几号选择器。
  repeat_monthdays    TEXT NOT NULL DEFAULT '',
  reminder_offset_min INTEGER NOT NULL DEFAULT 0,
  status              TEXT NOT NULL DEFAULT 'active',
  version             INTEGER NOT NULL DEFAULT 1,
  CHECK (status IN ('active','cancelled')),
  CHECK (repeat_years >= 0 AND repeat_months >= 0 AND repeat_days >= 0)
);
INSERT INTO schedules_v3
  (id, owner_id, item_id, start_local, anchor_tz,
   repeat_years, repeat_months, repeat_days, repeat_weekdays, repeat_monthdays,
   reminder_offset_min, status, version)
SELECT id, owner_id, item_id, start_local, anchor_tz,
  CASE WHEN rrule LIKE 'FREQ=YEARLY%'  THEN 1 ELSE 0 END,
  CASE WHEN rrule LIKE 'FREQ=MONTHLY%' THEN 1 ELSE 0 END,
  -- DAILY/WEEKLY 能直接搬；其余（含 MINUTELY / HOURLY / 空串）一律退化成每天。
  CASE WHEN rrule LIKE 'FREQ=DAILY%'  THEN 1
       WHEN rrule LIKE 'FREQ=WEEKLY%' THEN 7
       ELSE 1 END,
  CASE WHEN rrule LIKE 'FREQ=WEEKLY;BYDAY=%'
       THEN replace(rrule, 'FREQ=WEEKLY;BYDAY=', '') ELSE '' END,
  CASE WHEN rrule LIKE 'FREQ=MONTHLY;BYMONTHDAY=%'
       THEN replace(rrule, 'FREQ=MONTHLY;BYMONTHDAY=', '') ELSE '' END,
  reminder_offset_min,
  -- FINISHED 随 end_condition 一起消失；它唯一能被置成的地方就是 COUNT/UNTIL 用尽。
  CASE WHEN status = 'cancelled' THEN 'cancelled' ELSE 'active' END,
  version
FROM schedules;
DROP TABLE schedules;
ALTER TABLE schedules_v3 RENAME TO schedules;
CREATE INDEX idx_sched_item   ON schedules(item_id);
CREATE INDEX idx_sched_status ON schedules(owner_id, status);

-- ═══════════════ 4. holidays：复合主键 + festival ═══════════════
--
-- 原主键是 `local_date` 单列，于是**同一天存不下两个节日**。
-- 现实里 2026-09-25 这天既有法定安排也可能撞上用户自己加的纪念日；
-- 需求也明确「如果同一天有两个节日，就把那个节日也写上去」。
-- 复合主键 `(local_date, name)` 让同一天可以有多行，读取时按日期聚成一个列表。
--
-- `kind` 多一个 `festival`：万圣节 / 圣诞节 / 情人节这类**不是法定放假**
-- 但确实要标出来的日子。它们**不改变休息与否**——万圣节那天还要上班，
-- 所以不能塞进 `holiday`（`Holidays.isGreenDay` 会把它标绿，等于骗人）。
-- `festival` 只提供**名字**：日历格子里用它替换农历日期显示。
--
-- `is_custom` 标记用户自己加的节日。内置数据每次启动都会重播（`seedHolidays` 用
-- INSERT OR REPLACE），若主键只有 `(local_date, name)`，用户加的「结婚纪念日」
-- 会被内置文件里同名或同键的行覆盖；而有了 is_custom，播种就能跳过自定义行。
-- 这也是**不删这个列**的理由——它不是审计字段，它是一次真实的取舍开关。
CREATE TABLE holidays_v3 (
  local_date TEXT NOT NULL,
  name       TEXT NOT NULL,
  kind       TEXT NOT NULL,               -- holiday | workday | festival
  is_custom  INTEGER NOT NULL DEFAULT 0,  -- 1 = 用户自己加的，内置播种不得覆盖
  PRIMARY KEY (local_date, name),
  CHECK (kind IN ('holiday','workday','festival')),
  CHECK (is_custom IN (0,1))
);
INSERT INTO holidays_v3 (local_date, name, kind, is_custom)
  SELECT local_date, name, kind, 0 FROM holidays;
DROP TABLE holidays;
ALTER TABLE holidays_v3 RENAME TO holidays;
CREATE INDEX idx_holidays_date ON holidays(local_date);

PRAGMA foreign_keys = ON;
