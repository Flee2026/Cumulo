-- Cumulo schema v1 —— 单一事实源
-- 阶段 A（androidx.sqlite）与阶段 B（rusqlite）共用本文件。
-- 约定：
--   * 事实表（behavior_events / captures）永不物理删除，归档只移表
--   * 所有表带 owner_id，默认 'local'，为将来多用户预留，避免重建主键
--   * 时间一律 UTC epoch ms（INTEGER）；本地日期一律 'YYYY-MM-DD'（TEXT）
--   * 数值一律 REAL（含经验/价值/权重/EMA）；本版本**不存货币金额，无整数最小单位列**
--   * 领域数值在累加边界量化到 6 位小数（Constants.NUMERIC_SCALE），与快照 JSON 同精度

PRAGMA foreign_keys = ON;

-- ───────────────────────── 元数据 ─────────────────────────

CREATE TABLE schema_migrations (
  version    INTEGER PRIMARY KEY,
  applied_at INTEGER NOT NULL,
  checksum   TEXT    NOT NULL
);

CREATE TABLE app_meta (
  key       TEXT PRIMARY KEY,
  value     TEXT NOT NULL,
  updated_at INTEGER NOT NULL
);
-- 预置键：last_settled_date | rule_version | owner_id | day_start_hour | timezone

-- ───────────────────────── 配置 ─────────────────────────

-- T01：维度是配置，不是硬编码。原文档缺失此表（冲突 B-1）
CREATE TABLE dimensions (
  key          TEXT PRIMARY KEY,
  name         TEXT NOT NULL,
  kind         TEXT NOT NULL,             -- stock | flow
  color_hex    TEXT NOT NULL,
  icon         TEXT,
  unit_label   TEXT,
  weight       REAL NOT NULL DEFAULT 1.0, -- 综合指数权重
  is_system    INTEGER NOT NULL DEFAULT 1,
  sort_order   INTEGER NOT NULL DEFAULT 0,
  archived_at  INTEGER,
  CHECK (kind IN ('stock','flow'))
);

CREATE TABLE presets (
  id               TEXT PRIMARY KEY,
  group_name       TEXT NOT NULL,
  name             TEXT NOT NULL,
  icon             TEXT,
  color_hex        TEXT,
  item_defaults     TEXT NOT NULL,        -- JSON
  schedule_defaults TEXT NOT NULL,        -- JSON
  ui_shortcuts     TEXT,                  -- QuickAdd 建议来源
  system_origin    INTEGER NOT NULL DEFAULT 0,
  user_editable    INTEGER NOT NULL DEFAULT 1,
  pinned           INTEGER NOT NULL DEFAULT 0,
  sort_key         INTEGER NOT NULL DEFAULT 0,
  owner_id         TEXT NOT NULL DEFAULT 'local'
);

-- ───────────────────────── 实体 ─────────────────────────

CREATE TABLE items (
  id            TEXT PRIMARY KEY,          -- ULID
  owner_id      TEXT NOT NULL DEFAULT 'local',
  kind          TEXT NOT NULL,             -- task | event | plan
  task_subtype  TEXT,                      -- habit | daily | todo
  title         TEXT NOT NULL,
  note          TEXT,
  -- B72：status 原来是裸 TEXT，DDL 里只有 NOT NULL、没有枚举 CHECK，
  -- 而 kind/task_subtype/priority 都有。于是任何字符串都能写进去，
  -- 「顺延」在 Kotlin 侧零引用——状态机图上有这个节点，代码里没有这个值。
  status        TEXT NOT NULL,             -- not_started|in_progress|done|rolled|skipped|abandoned
  parent_id     TEXT REFERENCES items(id),
  period_anchor TEXT,                      -- "2027" | "2027-03" | "2027-W11"
  priority      TEXT NOT NULL DEFAULT 'medium',
  created_at    INTEGER NOT NULL,
  updated_at    INTEGER NOT NULL,
  archived_at   INTEGER,
  deleted_at    INTEGER,                   -- tombstone
  version       INTEGER NOT NULL DEFAULT 1,
  CHECK (kind IN ('task','event','plan')),
  CHECK (kind != 'task' OR task_subtype IS NOT NULL),
  CHECK (task_subtype IS NULL OR task_subtype IN ('habit','daily','todo')),
  CHECK (priority IN ('trivial','easy','medium','hard')),
  CHECK (status IN ('not_started','in_progress','done','rolled','skipped','abandoned'))
);

-- B75：锚点变更审计。TC-116 要求顺延「生成 1 条审计记录」，
-- 但 24 张表里没有任何审计表可落。独立建表而不复用 behavior_events：
-- 后者是**可量化事实**（semantic 只表达 read_pages/run_km 这类数值语义，见 O-2），
-- 而「锚点由 W10 变 W11」不是数值，塞进去会稀释事实表语义。
-- 只追加、不可删，与 behavior_events 同纪律。
CREATE TABLE plan_anchor_audit (
  id             TEXT PRIMARY KEY,          -- ULID
  owner_id       TEXT NOT NULL DEFAULT 'local',
  item_id        TEXT NOT NULL REFERENCES items(id) ON DELETE RESTRICT,
  from_anchor    TEXT,                      -- 变更前；NULL 表示 inbox 首次分类
  to_anchor      TEXT NOT NULL,
  reason         TEXT NOT NULL,             -- explicit_roll | classify | import_suggest
  changed_at     INTEGER NOT NULL,
  -- B76：幂等键。同一命令重复提交只产生一行，不产生第二次移动。
  client_op_id   TEXT NOT NULL,
  UNIQUE (owner_id, client_op_id)
);
CREATE INDEX idx_items_kind   ON items(owner_id, kind, archived_at);
CREATE INDEX idx_items_period ON items(owner_id, period_anchor);
CREATE INDEX idx_items_status ON items(owner_id, status, archived_at);
CREATE INDEX idx_items_parent ON items(parent_id);

-- 任务专属字段（仅 kind=task 有对应行）
CREATE TABLE task_profile (
  item_id             TEXT PRIMARY KEY REFERENCES items(id) ON DELETE CASCADE,
  direction           TEXT NOT NULL DEFAULT 'up',     -- up | down | both；B59：**仅对 subtype=habit 生效**
  metric_type         TEXT NOT NULL DEFAULT 'check',  -- check|count|duration|amount|rating
  target_value        REAL,
  unit                TEXT,
  value               REAL NOT NULL DEFAULT 0.0,      -- ∈ [-47.27, 21.27]
  streak              INTEGER NOT NULL DEFAULT 0,
  best_streak         INTEGER NOT NULL DEFAULT 0,
  last_recorded_at    INTEGER,                   -- B64：最后实际记录行为的时刻（毫秒）
                                                -- 「最近活跃」排序用它，不用 items.updated_at：
                                                -- 后者在改标题/改权重时被刷新，会让长期未执行的条目「变新」
  checklist_threshold REAL NOT NULL DEFAULT 1.0,   -- 结算阈值：**比例** (0,1]，1.0=全部完成
  CHECK (direction IN ('up','down','both')),
  CHECK (checklist_threshold > 0 AND checklist_threshold <= 1),
  CHECK (metric_type IN ('check','count','duration','amount','rating')),
  CHECK (value >= -47.27 AND value <= 21.27)
);

CREATE TABLE item_dimensions (
  owner_id       TEXT NOT NULL DEFAULT 'local',
  item_id        TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  dimension_key  TEXT NOT NULL REFERENCES dimensions(key) ON DELETE RESTRICT,
  weight         REAL NOT NULL,
  PRIMARY KEY (item_id, dimension_key),
  -- B63：副维度下限 0.1（FR-DIM-05：主 1.0、副 0.1–0.5）。原 `> 0` 允许 0.05 这类违规值
  CHECK (weight >= 0.1 AND weight <= 1.0)
);
CREATE INDEX idx_item_dim_key ON item_dimensions(dimension_key);

CREATE TABLE tags (
  id         TEXT PRIMARY KEY,
  owner_id   TEXT NOT NULL DEFAULT 'local',
  name       TEXT NOT NULL,
  color_hex  TEXT,
  sort_order INTEGER NOT NULL DEFAULT 0,
  UNIQUE (owner_id, name)
);

CREATE TABLE item_tags (
  item_id TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  tag_id  TEXT NOT NULL REFERENCES tags(id) ON DELETE CASCADE,
  PRIMARY KEY (item_id, tag_id)
);
CREATE INDEX idx_item_tags_tag ON item_tags(tag_id);

CREATE TABLE checklist_items (
  id         TEXT PRIMARY KEY,
  owner_id   TEXT NOT NULL DEFAULT 'local',
  item_id    TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  text       TEXT NOT NULL,
  sort_order INTEGER NOT NULL DEFAULT 0,
  done_at    INTEGER
);
CREATE INDEX idx_checklist_item ON checklist_items(item_id, sort_order);

-- ───────────────────────── 事实（不可变） ─────────────────────────

CREATE TABLE behavior_events (
  id              TEXT PRIMARY KEY,        -- ULID，客户端生成
  owner_id        TEXT NOT NULL DEFAULT 'local',
  seq             INTEGER NOT NULL UNIQUE, -- 写入序号：事务内 MAX(seq)+1，重建 ORDER BY seq
  occurred_at     INTEGER NOT NULL,        -- UTC ms，用户声明的发生时刻
  recorded_at     INTEGER NOT NULL,        -- 写入时刻；≠occurred_at 即补录
  tz_name         TEXT NOT NULL,
  local_date      TEXT NOT NULL,           -- YYYY-MM-DD
  source          TEXT NOT NULL,           -- 仅审计，不参与幂等（冲突 C-12）
  subject_kind    TEXT NOT NULL,           -- item | capture
  subject_id      TEXT NOT NULL,
  direction       INTEGER NOT NULL,        -- +1 | -1
  metric_value    REAL,
  semantic        TEXT,                   -- 可选语义标签，如 word_count；禁止业务含义推断（O-2）
  unit            TEXT,                   -- semantic 对应单位；与 semantic 同空同非空
  amount          REAL,                   -- semantic 对应量，供「累计 10 万字」类成就；
                                          -- 单位由 (semantic, unit) 决定，**可为小数**，不是整数最小单位
  ratio           REAL NOT NULL DEFAULT 1.0,
  deltas          TEXT NOT NULL,           -- JSON {"body":+3.2}，cap 后实际施加值
  delta_value     REAL NOT NULL,
  cap_reason      TEXT,
  rule_version    INTEGER NOT NULL,
  idempotency_key TEXT NOT NULL UNIQUE,
  CHECK (direction IN (1,-1)),
  CHECK (subject_kind IN ('item','capture')),
  CHECK (source IN ('user','capture','widget','notification','retroactive','import','system')),
  CHECK ((semantic IS NULL) = (unit IS NULL)),
  CHECK ((semantic IS NULL) = (amount IS NULL)),
  CHECK (amount IS NULL OR amount >= 0)
);
CREATE INDEX idx_be_seq    ON behavior_events(owner_id, seq);
CREATE INDEX idx_be_date   ON behavior_events(owner_id, local_date);
CREATE INDEX idx_be_subj   ON behavior_events(subject_id, seq);
CREATE INDEX idx_be_subj_d ON behavior_events(subject_id, local_date, direction);

CREATE TABLE captures (
  id               TEXT PRIMARY KEY,
  owner_id         TEXT NOT NULL DEFAULT 'local',
  name             TEXT NOT NULL,
  metric_value     REAL,
  unit             TEXT,
  occurred_at      INTEGER NOT NULL,
  tz_name          TEXT NOT NULL,
  local_date       TEXT NOT NULL,
  source           TEXT NOT NULL,
  dimension_weights TEXT,                  -- JSON {"body":1.0,"emo":0.3}
  resolved_item_id TEXT REFERENCES items(id) ON DELETE SET NULL,  -- 删 Item 不删 Capture（FR-CAP-11）
  rule_version     INTEGER NOT NULL
);
CREATE INDEX idx_cap_date ON captures(owner_id, local_date);
CREATE INDEX idx_cap_res  ON captures(resolved_item_id);

-- ───────────────────────── 调度 ─────────────────────────

CREATE TABLE schedules (
  id                  TEXT PRIMARY KEY,
  owner_id            TEXT NOT NULL DEFAULT 'local',
  item_id             TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  start_local         TEXT NOT NULL,
  anchor_tz           TEXT NOT NULL,
  rrule               TEXT NOT NULL,       -- RFC 5545
  rdate               TEXT,
  exdate              TEXT,
  reminder_offset_min INTEGER NOT NULL DEFAULT 0,
  end_condition       TEXT NOT NULL DEFAULT 'never',  -- never|until:<iso>|count:N
  window_start        TEXT,
  window_end          TEXT,
  status              TEXT NOT NULL DEFAULT 'active',
  version             INTEGER NOT NULL DEFAULT 1,
  CHECK (status IN ('active','finished','cancelled'))
);
CREATE INDEX idx_sched_item   ON schedules(item_id);
CREATE INDEX idx_sched_status ON schedules(owner_id, status);

CREATE TABLE occurrences (
  id               TEXT PRIMARY KEY,
  owner_id         TEXT NOT NULL DEFAULT 'local',
  schedule_id      TEXT NOT NULL REFERENCES schedules(id) ON DELETE CASCADE,
  ordinal          INTEGER NOT NULL,
  due_at_utc       INTEGER NOT NULL,
  local_display    TEXT NOT NULL,
  status           TEXT NOT NULL,
  snooze_until_utc INTEGER,
  last_action_at   INTEGER,
  notification_id  INTEGER,
  UNIQUE (schedule_id, ordinal),
  CHECK (status IN ('pending','triggered','done','dismissed','missed','archived'))
);
CREATE INDEX idx_occ_due   ON occurrences(due_at_utc, status);
CREATE INDEX idx_occ_sched ON occurrences(schedule_id, status);

CREATE TABLE android_alarms (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_id      TEXT NOT NULL DEFAULT 'local',
  schedule_id   TEXT REFERENCES schedules(id) ON DELETE CASCADE,  -- 系统锚点为 NULL
  occurrence_id TEXT NOT NULL,
  at_ms         INTEGER NOT NULL,
  kind          TEXT NOT NULL,             -- exact | window
  state         TEXT NOT NULL,             -- scheduled | fired | cancelled
  CHECK (kind IN ('exact','window')),
  CHECK (state IN ('scheduled','fired','cancelled'))
);
-- U-7 定案：每个 Schedule 至多 1 条活跃租约（系统锚点 schedule_id 为 NULL，不受此限）
CREATE UNIQUE INDEX uq_alarm_active_sched
  ON android_alarms(schedule_id) WHERE state='scheduled' AND schedule_id IS NOT NULL;
CREATE INDEX idx_alarm_state ON android_alarms(state);
CREATE INDEX idx_alarm_occ   ON android_alarms(occurrence_id);
CREATE INDEX idx_alarm_owner ON android_alarms(owner_id, state);

-- ───────────────────────── 投影（可重建） ─────────────────────────

CREATE TABLE daily_dimension_scores (
  owner_id       TEXT NOT NULL DEFAULT 'local',
  local_date     TEXT NOT NULL,
  dimension_key  TEXT NOT NULL REFERENCES dimensions(key) ON DELETE RESTRICT,
  applied_exp    REAL NOT NULL DEFAULT 0,   -- cap 后实际施加值
  capped_exp     REAL NOT NULL DEFAULT 0,   -- 被日上限截掉的量（供 UI 解释）
  score          REAL NOT NULL DEFAULT 0,   -- 展示分 0–100
  rule_version   INTEGER NOT NULL,
  PRIMARY KEY (owner_id, local_date, dimension_key)
);
CREATE INDEX idx_dds_dim ON daily_dimension_scores(dimension_key, local_date);

CREATE TABLE dimension_state (
  owner_id         TEXT NOT NULL DEFAULT 'local',
  dimension_key    TEXT NOT NULL REFERENCES dimensions(key),
  total_exp        REAL NOT NULL DEFAULT 0,
  level            INTEGER NOT NULL DEFAULT 1,
  exp_in_level     REAL NOT NULL DEFAULT 0,
  ema_score        REAL,                    -- 流量型；NULL = 首输入前显示 —
  ema_initialized  INTEGER NOT NULL DEFAULT 0,
  last_active_date TEXT,
  PRIMARY KEY (owner_id, dimension_key)
);

CREATE TABLE day_settlements (
  owner_id     TEXT NOT NULL DEFAULT 'local',
  local_date   TEXT NOT NULL,
  due_count    INTEGER NOT NULL DEFAULT 0,
  done_count   INTEGER NOT NULL DEFAULT 0,
  momentum     INTEGER,                     -- 每日全局量（冲突 B-5：原放在日维度表）
  settled_at   INTEGER NOT NULL,
  rule_version INTEGER NOT NULL,
  PRIMARY KEY (owner_id, local_date)
);

-- 冲突 B-6：原 day_settlements.missed_ids 是 JSON 数组
CREATE TABLE day_settlement_misses (
  owner_id   TEXT NOT NULL DEFAULT 'local',
  local_date TEXT NOT NULL,
  item_id        TEXT NOT NULL REFERENCES items(id) ON DELETE CASCADE,
  reason     TEXT NOT NULL DEFAULT 'missed',
  PRIMARY KEY (owner_id, local_date, item_id)
);
CREATE INDEX idx_dsm_item ON day_settlement_misses(item_id, local_date);

-- 冲突 B-4：成就累计器（O(1) 增量）原无表
CREATE TABLE achievement_counters (
  owner_id          TEXT NOT NULL DEFAULT 'local',
  subject_id        TEXT NOT NULL,
  total_count       INTEGER NOT NULL DEFAULT 0,
  current_streak    INTEGER NOT NULL DEFAULT 0,
  best_streak       INTEGER NOT NULL DEFAULT 0,
  last_active_date  TEXT,
  dim_exp_sum       TEXT NOT NULL DEFAULT '{}',  -- JSON {dim: exp}

  -- B71：原 `active_days_bitmap BLOB`（365 天位图）已移除。
  -- 位图必然跨年撞位：yday%365 下 2026-03-01 与 2027-03-01 同为 bit 60；
  -- 相对锚点法下相隔 365 天的两天必然同 bit。于是「最近 365 天去重天数」
  -- 会把整整一年前的那天算进来，且没有任何滚动失效机制。
  -- 改为存真实 ISO 日期集合：一年也就 365 个字符串，既正确又够快。
  active_days       TEXT NOT NULL DEFAULT '[]',  -- JSON ["YYYY-MM-DD", ...]

  -- sum_over_window 需要按窗口求和，单一累计量答不了「最近 365 天」。
  -- 存 date -> field -> value 的稀疏表，窗口求和按日期过滤即可。
  daily_metric      TEXT NOT NULL DEFAULT '{}',  -- JSON {"YYYY-MM-DD": {"field": v}}
  PRIMARY KEY (owner_id, subject_id)
  -- subject_id 异构（item | capture），与 behavior_events 同款：业务层校验，DDL 不强 FK
);


-- ───────────────────────── 成就 ─────────────────────────

CREATE TABLE achievements (
  id            TEXT PRIMARY KEY,
  category      TEXT NOT NULL,
  dimension_key TEXT REFERENCES dimensions(key) ON DELETE RESTRICT,
  title         TEXT NOT NULL,
  description   TEXT NOT NULL,
  tier          TEXT NOT NULL,             -- bronze|silver|gold|special
  icon          TEXT NOT NULL,
  rule_json     TEXT NOT NULL,
  rule_version  INTEGER NOT NULL,
  hidden        INTEGER NOT NULL DEFAULT 0,
  sort_order    INTEGER NOT NULL DEFAULT 0,
  CHECK (tier IN ('bronze','silver','gold','special'))
);
CREATE INDEX idx_ach_cat ON achievements(category, dimension_key);

CREATE TABLE user_achievements (
  owner_id          TEXT NOT NULL DEFAULT 'local',
  achievement_id    TEXT NOT NULL REFERENCES achievements(id) ON DELETE CASCADE,
  rule_version      INTEGER NOT NULL,
  milestone         INTEGER NOT NULL DEFAULT 0,
  unlocked_at       INTEGER NOT NULL,
  progress_json     TEXT NOT NULL,
  achieved_event_id TEXT,                  -- 触发事实，可追溯
  revoked_at        INTEGER,
  PRIMARY KEY (owner_id, achievement_id, milestone)
);

-- ───────────────────────── 同步预留（不实现，见 冲突分析与处置.md O-4） ─────────────────────────

-- 同步为明确非目标（SRS §3 非目标）。`owner_id` 列保留于全表，供未来扩展；同步表不建。
