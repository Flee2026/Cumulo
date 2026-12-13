-- local_display duplicated a value derivable from due_at_utc + local_date/local_minute.
-- It had three writers and no readers; format at the display edge instead.
ALTER TABLE occurrences DROP COLUMN local_display;
