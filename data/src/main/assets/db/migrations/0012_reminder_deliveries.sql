-- Successful publications and a durable FIFO queue shared by tasks and habits.
CREATE TABLE reminder_deliveries (
    id TEXT PRIMARY KEY NOT NULL,
    alarm_key TEXT NOT NULL,
    item_id TEXT NOT NULL,
    occurrence_id TEXT,
    original_due_at INTEGER NOT NULL,
    scheduled_at INTEGER NOT NULL,
    next_attempt_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    posted_at INTEGER,
    status TEXT NOT NULL CHECK(status IN ('queued','posted','suppressed','cancelled')),
    reason TEXT,
    CHECK ((status = 'posted') = (posted_at IS NOT NULL))
);
CREATE INDEX reminder_pending ON reminder_deliveries(status, original_due_at, id);
CREATE INDEX reminder_posted ON reminder_deliveries(posted_at);

-- Keep successful publication records for the shared quota even when an item is removed.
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
