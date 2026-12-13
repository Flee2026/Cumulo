"""Verify published migration bytes and real SQLite upgrade paths using only stdlib."""

from __future__ import annotations

import argparse
from contextlib import closing
import hashlib
from pathlib import Path
import re
import sqlite3
import tempfile


ROOT = Path(__file__).resolve().parents[1]
MIGRATIONS = ROOT / "data/src/main/assets/db/migrations"
MANIFEST = ROOT / "data/src/main/kotlin/cumulo/data/MigrationIntegrity.kt"
RUNTIME = ROOT / "data/src/main/kotlin/cumulo/data/CumuloDatabase.kt"
LATEST = 13


def require(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def published_migrations() -> list[tuple[str, str, str]]:
    entries = re.findall(r'"(\d{4}_[^"]+\.sql)" to "([a-f0-9]{64})"',
                         MANIFEST.read_text(encoding="utf-8"))
    names = [name for name, _ in entries]
    require(names == sorted(path.name for path in MIGRATIONS.glob("*.sql")),
            "Migration assets do not match MigrationIntegrity")
    require([int(name[:4]) for name in names] == list(range(1, LATEST + 1)),
            f"Migration versions must be exactly 1..{LATEST}")
    result = []
    for name, checksum in entries:
        content = (MIGRATIONS / name).read_bytes()
        require(b"\r" not in content, f"Migration must retain committed LF bytes: {name}")
        require(hashlib.sha256(content).hexdigest() == checksum,
                f"Published bytes changed: {name}")
        result.append((name, checksum, content.decode("utf-8")))
    return result


def statements(script: str):
    pending = ""
    for character in script:
        pending += character
        if character == ";" and sqlite3.complete_statement(pending):
            yield pending
            pending = ""
    if pending.strip():
        yield pending


def execute_migration(db: sqlite3.Connection, script: str) -> None:
    db.execute("PRAGMA foreign_keys=OFF")
    try:
        for statement in statements(script):
            db.execute(statement)
    finally:
        db.execute("PRAGMA foreign_keys=ON")


def verify_recorded(db: sqlite3.Connection, version: int, checksum: str,
                    required: bool) -> None:
    exists = db.execute("SELECT 1 FROM sqlite_master WHERE name='schema_migrations'"
                        " AND type='table'").fetchone()
    row = db.execute("SELECT checksum FROM schema_migrations WHERE version=?",
                     (version,)).fetchone() if exists else None
    require(not required or row is not None, f"V{version}: missing checksum")
    require(row is None or row[0] == checksum, f"V{version}: checksum mismatch")


def repair_legacy_references(db: sqlite3.Connection) -> None:
    match = re.search(r'private const val LEGACY_REFERENCE_REPAIR_SQL = """(.*?)"""',
                      RUNTIME.read_text(encoding="utf-8"), re.DOTALL)
    require(match is not None, "Runtime legacy reference repair SQL was not found")
    for statement in statements(match[1]):
        db.execute(statement)
    require(not db.execute("PRAGMA foreign_key_check").fetchall(),
            "Runtime legacy reference repair left foreign key violations")


def upgrade(db: sqlite3.Connection, scripts: list[tuple[str, str, str]],
            source: int, target: int = LATEST, *, helper_transaction: bool = True,
            repair_legacy: bool = True) -> None:
    # SQLiteOpenHelper begins its upgrade transaction before calling onUpgrade.
    # This app enables foreign keys in onOpen, after that transaction commits.
    db.execute("PRAGMA foreign_keys=OFF")
    if helper_transaction:
        db.execute("BEGIN IMMEDIATE")
    try:
        for version, (_, checksum, script) in enumerate(scripts[:target], start=1):
            verify_recorded(db, version, checksum, version <= source)
            if version <= source:
                continue
            execute_migration(db, script)
            db.execute("INSERT INTO schema_migrations VALUES (?,?,?)",
                       (version, 0, checksum))
        if 0 < source < target == LATEST and repair_legacy:
            repair_legacy_references(db)
        db.execute(f"PRAGMA user_version={target}")
        if helper_transaction:
            db.commit()
    except BaseException:
        if helper_transaction:
            db.rollback()
        raise
    finally:
        db.execute("PRAGMA foreign_keys=ON")


def check_integrity(db: sqlite3.Connection, label: str) -> None:
    require(db.execute("PRAGMA integrity_check").fetchall() == [("ok",)],
            f"{label}: integrity_check failed")
    violations = db.execute("PRAGMA foreign_key_check").fetchall()
    require(not violations, f"{label}: foreign key violations: {violations}")


def seed(db: sqlite3.Connection, version: int) -> None:
    if version == 1:
        db.executemany("INSERT INTO dimensions (key,name,kind,color_hex) VALUES (?,?,?,?)",
                       [(key, key, "stock", "#A0B3C6") for key in ("body", "mind", "emo")])
        db.executemany("INSERT INTO items (id,kind,task_subtype,title,status,parent_id,"
                       "created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)", [
                           ("todo-old", "task", "todo", "Task", "not_started", None, 1000, 1000),
                           ("todo-new", "task", "todo", "Child", "done", "todo-old", 2000, 2000),
                           ("habit", "task", "daily", "Habit", "in_progress", None, 3000, 3000),
                           ("plan", "plan", None, "Plan", "not_started", None, 4000, 4000),
                       ])
        db.execute("INSERT INTO item_dimensions (item_id,dimension_key,weight)"
                   " VALUES ('todo-old','body',0.5)")
        db.execute("INSERT INTO dimension_state (dimension_key,total_exp) VALUES ('body',12.5)")
        db.execute("INSERT INTO dimension_state (dimension_key,total_exp) VALUES ('emo',2.5)")
        db.execute("INSERT INTO schedules (id,item_id,start_local,anchor_tz,rrule)"
                   " VALUES ('schedule','habit','2026-01-02T08:30:00','UTC',"
                   "'FREQ=WEEKLY;BYDAY=MO,WE')")
        db.execute("INSERT INTO occurrences (id,schedule_id,ordinal,due_at_utc,"
                   "local_display,status) VALUES ('occurrence','schedule',1,1767342600000,"
                   "'2026-01-02 08:30','pending')")
        db.execute("INSERT INTO android_alarms (schedule_id,occurrence_id,at_ms,kind,state)"
                   " VALUES ('schedule','occurrence',1767342600000,'exact','scheduled')")
        db.execute("INSERT INTO behavior_events (id,seq,occurred_at,recorded_at,tz_name,"
                   "local_date,source,subject_kind,subject_id,direction,deltas,delta_value,"
                   "rule_version,idempotency_key) VALUES ('event',1,1000,1000,'UTC',"
                   "'2026-01-02','widget','item','todo-old',1,'{\"body\":12.5}',12.5,1,'op')")
        db.executemany("INSERT INTO app_meta VALUES (?,?,?)",
                       [("timezone", "UTC", 0), ("day_start_hour", "4", 0)])
    elif version == 2:
        db.execute("UPDATE items SET due_date='2026-01-02',due_minute=510 WHERE id='todo-old'")
        db.execute("UPDATE item_dimensions SET value=7.5 WHERE item_id='todo-old'")
        db.execute("INSERT INTO holidays VALUES ('2026-05-01','Labor Day','holiday')")
        db.execute("INSERT INTO schedules (id,item_id,start_local,anchor_tz,rrule)"
                   " VALUES ('clock','todo-old','08:30','UTC','FREQ=DAILY')")
    elif version == 3:
        db.execute("INSERT INTO holidays VALUES ('2026-01-02','Personal','festival',1)")
    elif version == 4:
        db.execute("UPDATE items SET due_second=37 WHERE id='todo-old'")
    elif version == 5:
        db.execute("UPDATE schedules SET repeat_yearmonths='1,12' WHERE id='schedule'")
    elif version == 6:
        db.execute("INSERT INTO holidays VALUES ('2026-05-01','Labor Day','festival',0)")
    elif version == 7:
        db.execute("UPDATE items SET deleted_at=5000 WHERE id='todo-new'")
    elif version == 9:
        db.execute("INSERT INTO behavior_events (id,seq,occurred_at,recorded_at,tz_name,"
                   "local_date,source,subject_kind,subject_id,deltas,idempotency_key)"
                   " VALUES ('adjustment',2,2000,2000,'UTC','2026-01-02','user',"
                   "'dimension','body','{\"body\":-1.5}','adjustment-op')")
    elif version == 12:
        db.executemany(
            "INSERT INTO reminder_deliveries (id,alarm_key,item_id,original_due_at,scheduled_at,"
            "next_attempt_at,expires_at,status,posted_at,reason) VALUES (?,?,?,100,100,200,86400000,?,?,?)", [
                ("legacy-queued", "item:todo-old", "todo-old", "queued", None, "minimum_interval"),
                ("legacy-posted", "item:todo-old", "todo-old", "posted", 100, None),
                ("legacy-suppressed", "item:todo-old", "todo-old", "suppressed", None, "daily_quota"),
                ("legacy-cancelled", "item:todo-old", "todo-old", "cancelled", None, "item_changed"),
            ],
        )


def schema(db: sqlite3.Connection) -> list[tuple[str, str, str, str]]:
    return db.execute("SELECT type,name,tbl_name,sql FROM sqlite_master"
                      " WHERE name NOT LIKE 'sqlite_%' ORDER BY type,name").fetchall()


def check_preserved(db: sqlite3.Connection, source: int) -> None:
    require(db.execute("SELECT COUNT(*) FROM schema_migrations").fetchone() == (LATEST,),
            f"Migration history must contain all {LATEST} checksums")
    require(db.execute("SELECT key,value FROM app_meta WHERE key LIKE 'reminder_repeat_%' ORDER BY key").fetchall()
            == [("reminder_repeat_count", "6"), ("reminder_repeat_interval_minutes", "3")],
            "Reminder repeat defaults were not initialized")
    require(db.execute("SELECT 1 FROM app_meta WHERE key='last_notification_posted_at'").fetchone() is None,
            "Retired global notification throttle setting survived")
    if source == 0:
        require(db.execute("SELECT COUNT(*) FROM items").fetchone() == (0,),
                "New SQL-only schema unexpectedly contains items")
        return
    require(db.execute("SELECT id,status,parent_id FROM items ORDER BY id").fetchall() == [
        ("habit", "pending", None), ("plan", "pending", None),
        ("todo-new", "done", "todo-old"), ("todo-old", "pending", None)],
        "Item status/parent migration lost data")
    require(db.execute("SELECT task_subtype FROM items WHERE id='habit'").fetchone() == ("habit",),
            "Legacy daily task was not converted to habit")
    require(db.execute("SELECT source,deltas FROM behavior_events WHERE id='event'").fetchone()
            == ("user", '{"body":12.5}'), "Behavior event was changed or dropped")
    require(db.execute("SELECT total_value FROM dimension_state WHERE dimension_key='body'")
            .fetchone() == (12.5,), "Dimension projection was lost")
    require(db.execute("SELECT key,name FROM dimensions ORDER BY key").fetchall()
            == [("body", "体质"), ("mind", "认知")], "Dimension consolidation differs")
    require(db.execute("SELECT value FROM item_dimensions WHERE item_id='todo-old'").fetchone()
            == (7.5 if source >= 2 else 0.5,), "Dimension value was clamped or dropped")
    require(db.execute("SELECT repeat_days,repeat_weekdays FROM schedules WHERE id='schedule'")
            .fetchone() == (7, "MO,WE"), "Weekly repeat conversion differs")
    require(db.execute("SELECT COUNT(*) FROM occurrences").fetchone() == (1,),
            "Occurrence was lost")
    require(db.execute("SELECT COUNT(*) FROM android_alarms").fetchone() == (1,),
            "Alarm was lost")
    require(db.execute("SELECT value FROM app_meta WHERE key='timezone'").fetchone() == ("UTC",),
            "Timezone setting was lost")
    require(db.execute("SELECT 1 FROM app_meta WHERE key='day_start_hour'").fetchone() is None,
            "Removed legacy setting survived")
    if source >= 2:
        second = 37 if source >= 4 else 0
        require(db.execute("SELECT due_minute,due_second FROM items WHERE id='todo-old'")
                .fetchone() == (510, second), "Minute/second conversion differs")
        clock = db.execute("SELECT start_local FROM schedules WHERE id='clock'").fetchone()[0]
        require(len(clock) == 19 and clock.endswith("T08:30:00"),
                f"Clock-only schedule was not expanded: {clock}")
    if source >= 3:
        require(db.execute("SELECT is_custom FROM holidays WHERE name='Personal'").fetchone()
                == (1,), "Custom holiday was lost")
    if source >= 5:
        require(db.execute("SELECT repeat_yearmonths FROM schedules WHERE id='schedule'")
                .fetchone() == ("1,12",), "Year/month selector was lost")
    if source >= 6:
        require(db.execute("SELECT COUNT(*) FROM holidays WHERE name='Labor Day'").fetchone()
                == (2,), "Same-day holiday/festival pair was lost")
    if source >= 7:
        require(db.execute("SELECT deleted_at FROM items WHERE id='todo-new'").fetchone()
                == (5000,), "Trash timestamp was lost")
    if source >= 9:
        require(db.execute("SELECT subject_kind FROM behavior_events WHERE id='adjustment'")
                .fetchone() == ("dimension",), "Dimension event was lost")
    if source >= 12:
        require(db.execute(
            "SELECT id,status,total_count,delivered_count,posted_at FROM reminder_deliveries "
            "WHERE id LIKE 'legacy-%' ORDER BY id"
        ).fetchall() == [
            ("legacy-cancelled", "cancelled", 6, 0, None),
            ("legacy-posted", "posted", 1, 1, 100),
            ("legacy-queued", "queued", 6, 0, None),
            ("legacy-suppressed", "suppressed", 6, 0, None),
        ], "Series migration restarted a terminal delivery or lost its progress")
    require("local_display" not in [row[1] for row in db.execute("PRAGMA table_info(occurrences)")],
            "Obsolete occurrence display column remains")
    require("color_hex" not in [row[1] for row in db.execute("PRAGMA table_info(dimensions)")],
            "Obsolete dimension color column remains")


def check_legacy_edges(scripts: list[tuple[str, str, str]]) -> None:
    cases = {
        "deleted item dimension": [
            "INSERT INTO item_dimensions (item_id,dimension_key,weight)"
            " VALUES ('todo-new','mind',0.5)",
            "UPDATE items SET deleted_at=5000 WHERE id='todo-new'",
        ],
        "deleted habit schedule": ["UPDATE items SET deleted_at=5000 WHERE id='habit'"],
        "event parent": [
            "INSERT INTO items (id,kind,title,status,created_at,updated_at)"
            " VALUES ('old-event','event','Event','not_started',5000,5000)",
            "UPDATE items SET parent_id='old-event' WHERE id='todo-old'",
        ],
    }
    for name, fixture in cases.items():
        with closing(sqlite3.connect(":memory:", isolation_level=None)) as db:
            upgrade(db, scripts, 0, 1)
            seed(db, 1)
            for statement in fixture:
                db.execute(statement)
            check_integrity(db, f"valid V1 {name}")
            db.execute("UPDATE behavior_events SET subject_id='habit'")
            events = db.execute("SELECT * FROM behavior_events").fetchall()
            # Prove each valid old fixture reproduces the published SQL defect.
            with closing(sqlite3.connect(":memory:", isolation_level=None)) as raw:
                db.backup(raw)
                upgrade(raw, scripts, 1, repair_legacy=False)
                require(bool(raw.execute("PRAGMA foreign_key_check").fetchall()),
                        f"{name}: legacy fixture no longer reproduces its defect")
            upgrade(db, scripts, 1)
            check_integrity(db, f"repaired V1 {name}")
            require(db.execute("SELECT id,subject_id,deltas FROM behavior_events").fetchall()
                    == [(events[0][0], "habit", '{"body":12.5}')],
                    f"{name}: repair changed behavior history")
            expected_dependencies = 0 if name == "deleted habit schedule" else 1
            for table in ("schedules", "occurrences", "android_alarms"):
                require(db.execute(f"SELECT COUNT(*) FROM {table}").fetchone()
                        == (expected_dependencies,), f"{name}: {table} cleanup differs")
    print(f"PASS: {len(cases)} V1 reference defects reproduced and fixed by runtime SQL; "
          "dependent reminders removed, behavior events retained.")


def check_reminder_queue(snapshot: Path) -> None:
    cases = [
        ("task rescheduled", "UPDATE items SET due_second=38 WHERE id='todo-old'", "task"),
        ("task completed", "UPDATE items SET status='done' WHERE id='todo-old'", "task"),
        ("task removed", "UPDATE items SET deleted_at=6000 WHERE id='todo-old'", "task"),
        ("task deleted", "DELETE FROM items WHERE id='todo-old'", "task"),
        ("habit rescheduled", "UPDATE occurrences SET snooze_until_utc=200 WHERE id='occurrence'", "habit"),
        ("habit completed", "UPDATE occurrences SET status='done' WHERE id='occurrence'", "habit"),
        ("habit deleted", "DELETE FROM occurrences WHERE id='occurrence'", "habit"),
        ("schedule edited", "UPDATE schedules SET version=version+1 WHERE id='schedule'", "habit"),
    ]
    for name, statement, cancelled in cases:
        with closing(sqlite3.connect(":memory:", isolation_level=None)) as db:
            with closing(sqlite3.connect(snapshot)) as saved:
                saved.backup(db)
            db.execute("PRAGMA foreign_keys=ON")
            db.executemany(
                "INSERT INTO reminder_deliveries (id,alarm_key,item_id,occurrence_id,"
                "original_due_at,scheduled_at,next_attempt_at,total_count,delivered_count,status,posted_at)"
                " VALUES (?,?,?,?,100,100,180100,?,?,?,?)", [
                    ("task", "item:todo-old", "todo-old", None, 6, 2, "queued", 100),
                    ("habit", "occurrence", "habit", "occurrence", 6, 2, "queued", 100),
                    ("success", "item:todo-old", "todo-old", None, 1, 1, "posted", 100),
                ],
            )
            # Reopening a persisted queue must retain its independent retry clock.
            with closing(sqlite3.connect(":memory:")) as reopened:
                db.backup(reopened)
                require(reopened.execute(
                    "SELECT original_due_at,scheduled_at,next_attempt_at FROM reminder_deliveries WHERE id='task'"
                ).fetchone() == (100, 100, 180100), "Reminder retry clock did not survive reopen")
            db.execute(statement)
            require(db.execute("SELECT status,delivered_count FROM reminder_deliveries WHERE id=?", (cancelled,))
                    .fetchone() == ("cancelled", 2), f"{name}: repeated series was not cancelled intact")
            require(db.execute("SELECT status,posted_at FROM reminder_deliveries WHERE id='success'")
                    .fetchone() == ("posted", 100), f"{name}: completed series record was lost")
            check_integrity(db, name)
    print(f"PASS: reminder series persistence and {len(cases)} cancellation triggers; prior progress retained.")


def repository_sql(method: str) -> str:
    """Run the repository's actual mutation SQL against real SQLite, not a second SQL implementation."""
    source = (ROOT / "data/src/main/kotlin/cumulo/data/repo/ReminderDeliveriesRepository.kt").read_text(encoding="utf-8")
    body = source.split(f"fun {method}(", 1)[1].split("\n    }", 1)[0]
    match = re.search(r'db\.execSQL\(\s*(?:"""(.*?)"""|"([^"\n]+)")', body, re.DOTALL)
    require(match is not None, f"Could not read repository SQL for {method}")
    return match.group(1) or match.group(2)


def check_series_progress(snapshot: Path) -> None:
    record = repository_sql("recordSuccess")
    defer = repository_sql("defer")
    acknowledge = repository_sql("acknowledge")
    with closing(sqlite3.connect(":memory:", isolation_level=None)) as db:
        with closing(sqlite3.connect(snapshot)) as saved:
            saved.backup(db)
        db.execute("INSERT INTO reminder_deliveries (id,alarm_key,item_id,original_due_at,scheduled_at,"
                   "next_attempt_at,total_count,interval_ms,status) VALUES ('series','item:todo-old','todo-old',"
                   "100,100,100,6,180000,'queued')")
        db.execute("INSERT INTO reminder_deliveries (id,alarm_key,item_id,original_due_at,scheduled_at,"
                   "next_attempt_at,total_count,interval_ms,status) VALUES ('other','occurrence','habit',"
                   "100,100,100,2,60000,'queued')")
        for count in range(1, 7):
            now = 100 + (count - 1) * 180000
            db.execute(record, (now, now, "series"))
            require(db.execute("SELECT status,delivered_count,total_count,posted_at,next_attempt_at "
                               "FROM reminder_deliveries WHERE id='series'").fetchone()
                    == ("posted" if count == 6 else "queued", count, 6, now, now + 180000),
                    f"Series success {count} did not persist its independent progress")
            if count == 2:
                with closing(sqlite3.connect(":memory:")) as reopened:
                    db.backup(reopened)
                    require(reopened.execute("SELECT delivered_count,interval_ms,next_attempt_at "
                                             "FROM reminder_deliveries WHERE id='series'").fetchone()
                            == (2, 180000, now + 180000), "Series progress did not survive reopen")
        db.execute(record, (2_000_000, 2_000_000, "series"))
        require(db.execute("SELECT changes()").fetchone() == (0,), "Exhausted series advanced a seventh time")
        require(db.execute("SELECT delivered_count FROM reminder_deliveries WHERE id='other'").fetchone()
                == (0,), "Another task consumed this series count")
        db.execute(defer, (500_000, "publish_failed", "other"))
        require(db.execute("SELECT delivered_count,next_attempt_at FROM reminder_deliveries WHERE id='other'")
                .fetchone() == (0, 500_000), "Failed publication consumed a successful repeat")
        before = db.execute("SELECT status FROM items WHERE id='habit'").fetchone()
        db.execute(acknowledge, ("other",))
        require(db.execute("SELECT changes()").fetchone() == (1,), "Acknowledgement did not stop active series")
        db.execute(record, (600_000, 600_000, "other"))
        require(db.execute("SELECT changes()").fetchone() == (0,), "Acknowledged series repeated")
        db.execute("INSERT INTO reminder_deliveries (id,alarm_key,item_id,original_due_at,scheduled_at,"
                   "next_attempt_at,status) VALUES ('new-series','occurrence','habit',700000,700000,700000,'queued')")
        db.execute(acknowledge, ("other",))
        require(db.execute("SELECT changes()").fetchone() == (0,), "Stale acknowledgement updated another series")
        require(db.execute("SELECT status FROM reminder_deliveries WHERE id='new-series'").fetchone() == ("queued",),
                "Stale acknowledgement cancelled a later reminder of the same habit")
        db.execute(acknowledge, ("series",))
        require(db.execute("SELECT changes()").fetchone() == (1,), "Last ringing repeat could not be acknowledged")
        require(db.execute("SELECT status,delivered_count FROM reminder_deliveries WHERE id='series'")
                .fetchone() == ("cancelled", 6), "Final-repeat acknowledgement lost its completed progress")
        require(db.execute("SELECT status FROM items WHERE id='habit'").fetchone() == before,
                "Acknowledgement marked the user's task complete")
        check_integrity(db, "series progress")
    print("PASS: repository series success 1..6, exhausted guard, independent tasks, retry, reopen and acknowledgement.")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--legacy-edge-cases", action="store_true",
                        help="also verify runtime repair of legacy V1 filtered-item references")
    args = parser.parse_args()
    scripts = published_migrations()
    with tempfile.TemporaryDirectory(prefix="cumulo-migrations-") as directory:
        snapshots = []
        with closing(sqlite3.connect(":memory:", isolation_level=None)) as baseline:
            for version in range(LATEST + 1):
                if version:
                    upgrade(baseline, scripts, version - 1, version)
                    seed(baseline, version)
                    check_integrity(baseline, f"seeded V{version}")
                snapshot = Path(directory) / f"v{version}.db"
                with closing(sqlite3.connect(snapshot, isolation_level=None)) as target:
                    baseline.backup(target)
                snapshots.append(snapshot)
        canonical = None
        paths = 0
        for source, snapshot in enumerate(snapshots):
            for helper_transaction in (True, False):
                with closing(sqlite3.connect(":memory:", isolation_level=None)) as db:
                    with closing(sqlite3.connect(snapshot)) as saved:
                        saved.backup(db)
                    upgrade(db, scripts, source, helper_transaction=helper_transaction)
                    check_integrity(db, f"V{source} -> V{LATEST}")
                    check_preserved(db, source)
                    if canonical is None:
                        canonical = schema(db)
                    require(schema(db) == canonical, f"V{source}: final schema differs")
                    paths += 1
        print(f"PASS: {len(scripts)} published hashes; {LATEST} seeded intermediate schemas; "
              f"{paths} fresh/upgrade/reopen paths; integrity, foreign keys, schema and data.")
        print(f"Runner: Python sqlite3 / SQLite {sqlite3.sqlite_version}.")
        check_reminder_queue(snapshots[-1])
        check_series_progress(snapshots[-1])
    if args.legacy_edge_cases:
        check_legacy_edges(scripts)


if __name__ == "__main__":
    main()
