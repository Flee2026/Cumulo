ALTER TABLE items
    ADD COLUMN due_second INTEGER CHECK (
        due_second IS NULL OR (due_second >= 0 AND due_second < 60)
    );

UPDATE items
   SET due_second = 0
 WHERE due_minute IS NOT NULL;

UPDATE schedules
   SET start_local = (
       SELECT strftime('%Y-%m-%d', items.created_at / 1000, 'unixepoch', 'localtime')
              || 'T' || schedules.start_local || ':00'
         FROM items
        WHERE items.id = schedules.item_id
   )
 WHERE length(start_local) = 5
   AND substr(start_local, 3, 1) = ':';

CREATE TRIGGER items_due_second_insert
BEFORE INSERT ON items
WHEN (NEW.due_minute IS NULL) IS NOT (NEW.due_second IS NULL)
BEGIN
    SELECT RAISE(ABORT, 'due_second must be set iff due_minute is set');
END;

CREATE TRIGGER items_due_second_update
BEFORE UPDATE OF due_minute, due_second ON items
WHEN (NEW.due_minute IS NULL) IS NOT (NEW.due_second IS NULL)
BEGIN
    SELECT RAISE(ABORT, 'due_second must be set iff due_minute is set');
END;

DROP INDEX IF EXISTS idx_items_due;
CREATE INDEX idx_items_due
    ON items(owner_id, due_date, due_minute, due_second);
