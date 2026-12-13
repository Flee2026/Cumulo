-- ═══════════════ holidays：主键把 kind 也括进来 ═══════════════
--
-- V3 把主键从 `local_date` 单列改成 `(local_date, name)`，解决"同一天两个节日"。
-- 但它还漏一种同一天：**同名、不同 kind**。
--
-- 2026-05-01 的劳动节在资产里就是两行：
--   | 2026-05-01 | 劳动节 | holiday  |  ← 这天放假
--   | 2026-05-01 | 劳动节 | festival |  ← 这天过节
-- 两行的 `(local_date, name)` 完全相同，于是 `seedHolidays` 的
-- INSERT OR REPLACE 让后写进来的 festival 行**顶掉** holiday 行。
-- 真机上的现象：劳动节只标了黄色节日名，假期那几天不标绿。
--
-- 而 `kind` 才是一行的全部语义——"放假"与"过节"是两件事，
-- 同一天同时成立完全正常。放进主键之后两行各归各家，谁都不顶谁。
--
-- 同一份资产还暴露出第二个症状：`ClearData.resetToDefaults` 写回出厂节假日
-- 用的是**裸 INSERT**（不是 INSERT OR REPLACE）。旧主键下写 (05-01, 劳动节)
-- 两行会直接撞唯一约束——"重置软件数据"这个用户已经确认过的操作会崩。
--
-- 另注：老库里不可能已有"同 (日期, 名称)"的两行（旧主键就不允许），
-- 所以拷贝阶段不会撞主键，也不需要合并策略。

PRAGMA foreign_keys = OFF;

CREATE TABLE holidays_v6 (
  local_date TEXT NOT NULL,
  name       TEXT NOT NULL,
  kind       TEXT NOT NULL,               -- holiday | workday | festival
  is_custom  INTEGER NOT NULL DEFAULT 0,  -- 1 = 用户自己加的，内置播种不得覆盖
  PRIMARY KEY (local_date, name, kind),
  CHECK (kind IN ('holiday','workday','festival')),
  CHECK (is_custom IN (0,1))
);
INSERT INTO holidays_v6 (local_date, name, kind, is_custom)
  SELECT local_date, name, kind, is_custom FROM holidays;
DROP TABLE holidays;
ALTER TABLE holidays_v6 RENAME TO holidays;
CREATE INDEX idx_holidays_date ON holidays(local_date);

PRAGMA foreign_keys = ON;
