"""Line protocol for JVM schedule regressions against stdlib's real SQLite.

The Kotlin test sends the SQL produced by production repositories and commands.
Only Android's database transport is replaced; schema, bindings and transactions
are executed by SQLite, using the same migration verifier as the upgrade checks.
"""

import base64
import json
from pathlib import Path
import sqlite3
import sys

sys.path.insert(0, str(Path(sys.argv[1]) / "tools"))
from verify_sqlite_migrations import published_migrations, upgrade


def decode(value):
    return base64.b64decode(value).decode("utf-8")


def argument(value):
    kind, content = value[0], value[1:]
    if kind == "n":
        return None
    if kind == "i":
        return int(content)
    if kind == "f":
        return float(content)
    return decode(content)


db = sqlite3.connect(":memory:", isolation_level=None)
upgrade(db, published_migrations(), 0)
print(json.dumps({"ready": sqlite3.sqlite_version}), flush=True)
for line in sys.stdin:
    fields = line.rstrip("\n").split("\t")
    try:
        cursor = db.execute(decode(fields[1]), [argument(v) for v in fields[2:]])
        result = {"columns": [v[0] for v in cursor.description] if cursor.description else [],
                  "rows": cursor.fetchall(), "changed": cursor.rowcount}
        print(json.dumps(result), flush=True)
    except sqlite3.Error as error:
        print(json.dumps({"error": str(error)}), flush=True)
db.close()
