-- Replace the shared daily quota with a finite, independently scheduled reminder series.
DROP TRIGGER reminder_item_changed;
DROP TRIGGER reminder_item_deleted;
DROP TRIGGER reminder_occurrence_changed;
DROP TRIGGER reminder_occurrence_deleted;
DROP TRIGGER reminder_schedule_changed;
DROP INDEX reminder_pending;
DROP INDEX reminder_posted;

ALTER TABLE reminder_deliveries RENAME TO reminder_deliveries_v12;
CREATE TABLE reminder_deliveries (
    id TEXT PRIMARY KEY NOT NULL,
    alarm_key TEXT NOT NULL,
    item_id TEXT NOT NULL,
    occurrence_id TEXT,
    original_due_at INTEGER NOT NULL,
    scheduled_at INTEGER NOT NULL,
    next_attempt_at INTEGER NOT NULL,
    total_count INTEGER NOT NULL DEFAULT 6 CHECK(total_count BETWEEN 1 AND 99),
    delivered_count INTEGER NOT NULL DEFAULT 0,
    interval_ms INTEGER NOT NULL DEFAULT 180000
        CHECK(interval_ms BETWEEN 60000 AND 86400000 AND interval_ms % 60000 = 0),
    posted_at INTEGER,
    status TEXT NOT NULL CHECK(status IN ('queued','posted','suppressed','cancelled')),
    reason TEXT,
    CHECK(delivered_count BETWEEN 0 AND total_count),
    CHECK((delivered_count = 0) = (posted_at IS NULL)),
    CHECK(status <> 'posted' OR delivered_count = total_count)
);

-- Previously completed/suppressed/cancelled publications stay terminal, never restart as alarms.
INSERT INTO reminder_deliveries
    (id,alarm_key,item_id,occurrence_id,original_due_at,scheduled_at,next_attempt_at,
     total_count,delivered_count,interval_ms,posted_at,status,reason)
SELECT id,alarm_key,item_id,occurrence_id,original_due_at,scheduled_at,next_attempt_at,
       CASE WHEN status='posted' THEN 1 ELSE 6 END,
       CASE WHEN status='posted' THEN 1 ELSE 0 END,
       180000,posted_at,status,reason
FROM reminder_deliveries_v12;
DROP TABLE reminder_deliveries_v12;

CREATE INDEX reminder_pending ON reminder_deliveries(status, next_attempt_at, original_due_at, id);

CREATE TRIGGER reminder_item_changed AFTER UPDATE OF due_date, due_minute, due_second, status, deleted_at ON items
WHEN OLD.due_date IS NOT NEW.due_date OR OLD.due_minute IS NOT NEW.due_minute
  OR OLD.due_second IS NOT NEW.due_second OR OLD.status IS NOT NEW.status OR OLD.deleted_at IS NOT NEW.deleted_at
BEGIN
    UPDATE reminder_deliveries SET status='cancelled', reason='item_changed'
    WHERE item_id=NEW.id AND status='queued';
END;
CREATE TRIGGER reminder_item_deleted AFTER DELETE ON items
BEGIN
    UPDATE reminder_deliveries SET status='cancelled', reason='item_deleted'
    WHERE item_id=OLD.id AND status='queued';
END;
CREATE TRIGGER reminder_occurrence_changed AFTER UPDATE OF due_at_utc, snooze_until_utc, status ON occurrences
WHEN OLD.due_at_utc IS NOT NEW.due_at_utc OR OLD.snooze_until_utc IS NOT NEW.snooze_until_utc OR OLD.status IS NOT NEW.status
BEGIN
    UPDATE reminder_deliveries SET status='cancelled', reason='occurrence_changed'
    WHERE occurrence_id=NEW.id AND status='queued';
END;
CREATE TRIGGER reminder_occurrence_deleted AFTER DELETE ON occurrences
BEGIN
    UPDATE reminder_deliveries SET status='cancelled', reason='occurrence_deleted'
    WHERE occurrence_id=OLD.id AND status='queued';
END;
CREATE TRIGGER reminder_schedule_changed AFTER UPDATE ON schedules
WHEN OLD.version IS NOT NEW.version OR OLD.start_local IS NOT NEW.start_local OR OLD.status IS NOT NEW.status
  OR OLD.anchor_tz IS NOT NEW.anchor_tz
BEGIN
    UPDATE reminder_deliveries SET status='cancelled', reason='schedule_changed'
    WHERE item_id=NEW.item_id AND status='queued';
END;

INSERT OR IGNORE INTO app_meta (key,value,updated_at) VALUES ('reminder_repeat_count','6',0);
INSERT OR IGNORE INTO app_meta (key,value,updated_at) VALUES ('reminder_repeat_interval_minutes','3',0);
DELETE FROM app_meta WHERE key='last_notification_posted_at';
