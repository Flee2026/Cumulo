-- ═══════════════ V9. behavior_events 允许 dimension 主题 ═══════════════
-- 长按维度值调整总值也必须是可重建的事件，不能直接 UPDATE dimension_state。
-- 新建同构表只为放开 subject_kind CHECK；其余列、source CHECK、唯一键保持不变。
CREATE TABLE behavior_events_v9 (
  id              TEXT PRIMARY KEY,
  owner_id        TEXT NOT NULL DEFAULT 'local',
  seq             INTEGER NOT NULL UNIQUE,
  occurred_at     INTEGER NOT NULL,
  recorded_at     INTEGER NOT NULL,
  tz_name         TEXT NOT NULL,
  local_date      TEXT NOT NULL,
  source          TEXT NOT NULL,
  subject_kind    TEXT NOT NULL,           -- item | plan | dimension
  subject_id      TEXT NOT NULL,
  deltas          TEXT NOT NULL,           -- JSON {"body":12.5}，正负号在值上
  idempotency_key TEXT NOT NULL UNIQUE,
  CHECK (subject_kind IN ('item','plan','dimension')),
  CHECK (source IN ('user','notification','retroactive','import','system'))
);

INSERT INTO behavior_events_v9
  (id, owner_id, seq, occurred_at, recorded_at, tz_name, local_date, source,
   subject_kind, subject_id, deltas, idempotency_key)
SELECT id, owner_id, seq, occurred_at, recorded_at, tz_name, local_date, source,
       subject_kind, subject_id, deltas, idempotency_key
FROM behavior_events;

DROP TABLE behavior_events;
ALTER TABLE behavior_events_v9 RENAME TO behavior_events;
CREATE INDEX idx_be_seq  ON behavior_events(owner_id, seq);
CREATE INDEX idx_be_date ON behavior_events(owner_id, local_date);
CREATE INDEX idx_be_subj ON behavior_events(subject_id, seq);