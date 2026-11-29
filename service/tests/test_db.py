"""The players and sessions database."""
import os
import re
import sqlite3

from slapshot_vision import db


def test_database_from_an_older_version_gets_new_columns(tmp_path, monkeypatch):
    # A database made before the replay video and annotated still were kept: the session tables lack those columns.
    monkeypatch.setenv("SLAPSHOT_DATA_DIR", str(tmp_path))
    old = re.sub(r",(\s*--[^\n]*)?\n\s*(video|image) TEXT[^\n]*", r"\1", db.SCHEMA)
    assert "video TEXT" not in old and "image TEXT" not in old
    con = sqlite3.connect(os.path.join(tmp_path, "slapshot.db"))
    con.executescript(old)
    con.execute("INSERT INTO players (name, birth_year, position, shoots, height_cm, weight_kg, level, created_at) VALUES ('Sam', 2014, 'FORWARD', 'LEFT', 150, 42, 'PEEWEE', 0)")
    con.commit()
    con.close()

    session = db.create_technique(1, "WRIST", "local", "SYNTHETIC")
    assert session["video"] is None
    assert db.list_technique(1)[0]["id"] == session["id"]
    with db.connect() as con:
        assert "image" in {r[1] for r in con.execute("PRAGMA table_info(shooting_sessions)")}
