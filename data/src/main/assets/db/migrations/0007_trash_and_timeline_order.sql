-- V7 —— 回收站（软删除）与时间线手动排序
--
-- ### 为什么把 `deleted_at` 加回来
--
-- V1 有这一列，V2 重建 `items` 时把它去掉了（那时"删除即物理删除"是明确裁决）。
-- 现在需求改成"删除先进回收站、3 天后自动清理"，而回收站要能**恢复**——
-- 物理删除之后没有任何数据能支撑恢复。列回来，语义与 V1 一致：
-- 非 NULL = 已删除（进入回收站）的时刻。
--
-- 索引按 `(owner_id, deleted_at)` 建而不是只按 `deleted_at`：
-- 回收站查询是"我的已删除条目"，清理任务则是全表扫 deleted_at IS NOT NULL 的旧行，
-- 前者用得上这个复合索引的第一列。

ALTER TABLE items ADD COLUMN deleted_at INTEGER;

CREATE INDEX idx_items_deleted ON items(owner_id, deleted_at);

-- ### 为什么排序要落一张表而不是加一列
--
-- 时间线的顺序是**某一天**的属性，不是条目的属性：同一个习惯条目今天排第一、
-- 明天可以排第三。把 position 写在 items 上，改今天的顺序就等于改所有天。
-- 一行 = (某天, 某行的键) → 位置；行的键由 UI 生成（条目 id + 实例 id），
-- 因为同一条目在同一天可能有多个习惯实例。
--
-- 不建外键：`row_key` 是 UI 层合成键，不对应任何单一行；
-- 而条目被彻底清理后这里留下的行由 `purgeUnused` 按当天键集合删除。

CREATE TABLE timeline_order (
  owner_id   TEXT NOT NULL DEFAULT 'local',
  local_date TEXT NOT NULL,
  row_key    TEXT NOT NULL,
  position   INTEGER NOT NULL,
  PRIMARY KEY (owner_id, local_date, row_key)
);