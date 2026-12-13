-- V11 —— 待办手工顺序 + 删除维度颜色。
--
-- 顺序是用户拖出来的，默认值必须与旧查询的 created_at DESC 一致：
-- 越新越大。只给待办（task/todo）回填，其它条目保持 0。
ALTER TABLE items ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0;

UPDATE items
SET sort_order = (
  SELECT COUNT(*) FROM items older
  WHERE older.kind = 'task' AND older.task_subtype = 'todo'
    AND older.deleted_at IS NULL
    AND (older.created_at < items.created_at
         OR (older.created_at = items.created_at AND older.id < items.id))
)
WHERE kind = 'task' AND task_subtype = 'todo';

-- 维度颜色不再被界面、导入导出或门禁使用。颜色不是维度身份。
ALTER TABLE dimensions DROP COLUMN color_hex;
