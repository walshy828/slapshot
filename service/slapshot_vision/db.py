"""Players, settings and saved sessions for the web app, in one SQLite file on the shared data volume.

The API and the workers run in separate containers but share the volume, so both open the same file. WAL mode lets
one write while the other reads. Field names in the JSON this module returns follow the Android app (camelCase).
"""
from __future__ import annotations

import json
import os
import sqlite3
import time
from contextlib import contextmanager

SCHEMA = """
CREATE TABLE IF NOT EXISTS players (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    birth_year INTEGER NOT NULL,
    position TEXT NOT NULL,
    shoots TEXT NOT NULL,
    height_cm INTEGER NOT NULL,
    weight_kg INTEGER NOT NULL,
    level TEXT NOT NULL,
    years_playing INTEGER NOT NULL DEFAULT 0,
    stick_flex INTEGER,
    goal TEXT NOT NULL DEFAULT '',
    created_at REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS shooting_sessions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    player_id INTEGER NOT NULL REFERENCES players(id) ON DELETE CASCADE,
    created_at REAL NOT NULL,
    status TEXT NOT NULL,              -- processing, done, failed
    job_id TEXT,
    error TEXT,
    progress TEXT,
    setup TEXT NOT NULL,               -- JSON: distances, net size, surface, corners
    shots INTEGER, goals INTEGER, posts INTEGER, misses INTEGER,
    avg_mph REAL, max_mph REAL,
    result TEXT,                       -- JSON: the job result, without the image
    image TEXT                         -- file name of the annotated still, under media/
);
CREATE INDEX IF NOT EXISTS shooting_by_player ON shooting_sessions(player_id, created_at);
CREATE TABLE IF NOT EXISTS technique_sessions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    player_id INTEGER NOT NULL REFERENCES players(id) ON DELETE CASCADE,
    created_at REAL NOT NULL,
    status TEXT NOT NULL,              -- processing, done, failed
    job_id TEXT,
    error TEXT,
    progress TEXT,
    shot_type TEXT NOT NULL,
    mode TEXT NOT NULL,                -- ai or local
    surface TEXT NOT NULL,
    overall REAL,
    model TEXT,
    result TEXT,                       -- JSON: analysis, pose summary, skeleton track, notes
    video TEXT                         -- file name of the replay copy, under media/
);
CREATE INDEX IF NOT EXISTS technique_by_player ON technique_sessions(player_id, created_at);
CREATE TABLE IF NOT EXISTS settings (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
"""

#: What the web app starts with. Most sessions are off-ice at home.
DEFAULT_SETTINGS = {
    "netWidthIn": 72.0, "netHeightIn": 48.0, "postIn": 2.375,
    "surface": "SYNTHETIC", "distanceFt": 15.0, "cameraBehindFt": 6.0,
    # How heights and weights are shown and entered. Players are always stored in cm and kg.
    "units": "IMPERIAL",
}

PLAYER_FIELDS = {  # JSON name -> column
    "name": "name", "birthYear": "birth_year", "position": "position", "shoots": "shoots",
    "heightCm": "height_cm", "weightKg": "weight_kg", "level": "level", "yearsPlaying": "years_playing",
    "stickFlex": "stick_flex", "goal": "goal",
}


def data_dir() -> str:
    return os.environ.get("SLAPSHOT_DATA_DIR", "/data")


def media_dir() -> str:
    """Where kept videos and pictures go: SLAPSHOT_MEDIA_DIR (a folder the stack mounts wherever you choose), or
    media/ on the data volume."""
    path = os.environ.get("SLAPSHOT_MEDIA_DIR", "").strip() or os.path.join(data_dir(), "media")
    os.makedirs(path, exist_ok=True)
    return path


def media_path(name: str) -> str | None:
    """A kept file by name, or None. Also looks in the data volume's media/ folder, where files were kept before a
    separate media folder could be chosen."""
    name = os.path.basename(name)
    for folder in dict.fromkeys([media_dir(), os.path.join(data_dir(), "media")]):
        path = os.path.join(folder, name)
        if os.path.isfile(path):
            return path
    return None


#: Columns added after their table first shipped. CREATE TABLE IF NOT EXISTS leaves a table that already exists as it
#: was, so a database made by an older version gets these added when it is opened. Add new columns here as well as
#: in SCHEMA.
ADDED_COLUMNS = {
    "shooting_sessions": {"image": "TEXT"},
    "technique_sessions": {"video": "TEXT"},
}


def _add_missing_columns(con: sqlite3.Connection) -> None:
    for table, columns in ADDED_COLUMNS.items():
        have = {r[1] for r in con.execute(f"PRAGMA table_info({table})")}
        for name, decl in columns.items():
            if name in have:
                continue
            try:
                con.execute(f"ALTER TABLE {table} ADD COLUMN {name} {decl}")
            except sqlite3.OperationalError as e:
                # The API and the workers open the database at the same time; another one may have just added it.
                if "duplicate column" not in str(e):
                    raise


@contextmanager
def connect():
    os.makedirs(data_dir(), exist_ok=True)
    con = sqlite3.connect(os.path.join(data_dir(), "slapshot.db"), timeout=30)
    con.row_factory = sqlite3.Row
    con.execute("PRAGMA journal_mode=WAL")
    con.execute("PRAGMA foreign_keys=ON")
    con.executescript(SCHEMA)
    _add_missing_columns(con)
    try:
        yield con
        con.commit()
    finally:
        con.close()


# --- players ------------------------------------------------------------------------------------------------

def _player(row: sqlite3.Row) -> dict:
    out = {"id": row["id"]}
    for key, col in PLAYER_FIELDS.items():
        out[key] = row[col]
    return out


def list_players() -> list[dict]:
    with connect() as con:
        return [_player(r) for r in con.execute("SELECT * FROM players ORDER BY name COLLATE NOCASE")]


def get_player(player_id: int) -> dict | None:
    with connect() as con:
        row = con.execute("SELECT * FROM players WHERE id = ?", (player_id,)).fetchone()
        return _player(row) if row else None


def save_player(data: dict, player_id: int | None = None) -> dict:
    values = {col: data.get(key) for key, col in PLAYER_FIELDS.items()}
    values["goal"] = values["goal"] or ""
    values["years_playing"] = values["years_playing"] or 0
    with connect() as con:
        if player_id is None:
            cols = list(values) + ["created_at"]
            cur = con.execute(
                f"INSERT INTO players ({', '.join(cols)}) VALUES ({', '.join('?' for _ in cols)})",
                [*values.values(), time.time()],
            )
            player_id = cur.lastrowid
        else:
            con.execute(f"UPDATE players SET {', '.join(f'{c} = ?' for c in values)} WHERE id = ?", [*values.values(), player_id])
    return get_player(player_id)


def delete_player(player_id: int) -> None:
    for s in list_shooting(player_id):
        _remove_image(s.get("image"))
    for t in list_technique(player_id):
        _remove_image(t.get("video"))
    with connect() as con:
        con.execute("DELETE FROM players WHERE id = ?", (player_id,))


# --- settings -----------------------------------------------------------------------------------------------

def get_settings() -> dict:
    out = dict(DEFAULT_SETTINGS)
    with connect() as con:
        for row in con.execute("SELECT key, value FROM settings"):
            if row["key"] in out:
                out[row["key"]] = json.loads(row["value"])
    return out


def save_settings(values: dict) -> dict:
    with connect() as con:
        for key, value in values.items():
            if key in DEFAULT_SETTINGS:
                con.execute("INSERT OR REPLACE INTO settings (key, value) VALUES (?, ?)", (key, json.dumps(value)))
    return get_settings()


# --- shooting sessions --------------------------------------------------------------------------------------

def _session(row: sqlite3.Row, full: bool = False) -> dict:
    out = {
        "id": row["id"], "playerId": row["player_id"], "createdAt": row["created_at"], "status": row["status"],
        "jobId": row["job_id"], "error": row["error"], "progress": row["progress"],
        "setup": json.loads(row["setup"]), "shots": row["shots"], "goals": row["goals"], "posts": row["posts"],
        "misses": row["misses"], "avgMph": row["avg_mph"], "maxMph": row["max_mph"], "image": row["image"],
    }
    if full:
        out["result"] = json.loads(row["result"]) if row["result"] else None
    return out


def create_shooting(player_id: int, setup: dict) -> dict:
    with connect() as con:
        cur = con.execute(
            "INSERT INTO shooting_sessions (player_id, created_at, status, setup, progress) VALUES (?, ?, 'processing', ?, ?)",
            (player_id, time.time(), json.dumps(setup), "Uploading…"),
        )
        session_id = cur.lastrowid
    return get_shooting(session_id)


def set_shooting_job(session_id: int, job_id: str) -> None:
    with connect() as con:
        con.execute("UPDATE shooting_sessions SET job_id = ?, progress = ? WHERE id = ?", (job_id, "Waiting for a worker…", session_id))


def get_shooting(session_id: int, full: bool = True) -> dict | None:
    with connect() as con:
        row = con.execute("SELECT * FROM shooting_sessions WHERE id = ?", (session_id,)).fetchone()
        return _session(row, full) if row else None


def list_shooting(player_id: int) -> list[dict]:
    with connect() as con:
        rows = con.execute("SELECT * FROM shooting_sessions WHERE player_id = ? ORDER BY created_at DESC", (player_id,))
        return [_session(r) for r in rows]


def complete_shooting(session_id: int, result: dict) -> None:
    """Saves a finished job. The annotated still goes to a file; the rest of the result is kept as JSON."""
    import base64

    result = dict(result)
    png = result.pop("annotated_png_b64", None)
    image = None
    if png:
        image = f"shooting_{session_id}.png"
        with open(os.path.join(media_dir(), image), "wb") as f:
            f.write(base64.b64decode(png))
    shots = result.get("shots") or []
    speeds = [s["mph"] for s in shots if s.get("mph") is not None]
    tracked = result.get("vision") is not None and (result["vision"] or {}).get("camera") is not None

    def count(*calls: str) -> int:
        return sum(1 for s in shots if s["call"] in calls)

    with connect() as con:
        con.execute(
            """UPDATE shooting_sessions SET status = 'done', progress = NULL, error = NULL, result = ?, image = ?,
               shots = ?, goals = ?, posts = ?, misses = ?, avg_mph = ?, max_mph = ? WHERE id = ?""",
            (
                json.dumps(result), image, len(shots),
                count("GOAL") if tracked else None, count("POST", "CROSSBAR"), count("MISS") if tracked else None,
                sum(speeds) / len(speeds) if speeds else None, max(speeds) if speeds else None, session_id,
            ),
        )


def fail_shooting(session_id: int, error: str) -> None:
    with connect() as con:
        con.execute("UPDATE shooting_sessions SET status = 'failed', progress = NULL, error = ? WHERE id = ?", (error, session_id))


TABLES = {"shooting": "shooting_sessions", "technique": "technique_sessions"}


def set_progress(session_id: int, progress: str, kind: str = "shooting") -> None:
    with connect() as con:
        con.execute(f"UPDATE {TABLES[kind]} SET progress = ? WHERE id = ? AND status = 'processing'", (progress, session_id))


def delete_shooting(session_id: int) -> None:
    s = get_shooting(session_id, full=False)
    if s:
        _remove_image(s.get("image"))
    with connect() as con:
        con.execute("DELETE FROM shooting_sessions WHERE id = ?", (session_id,))


def _remove_image(name: str | None) -> None:
    if name:
        path = media_path(name)
        if path:
            try:
                os.remove(path)
            except FileNotFoundError:
                pass


# --- technique sessions -------------------------------------------------------------------------------------

def _technique(row: sqlite3.Row, full: bool = False) -> dict:
    result = json.loads(row["result"]) if row["result"] else None
    analysis = (result or {}).get("analysis") or {}
    out = {
        "id": row["id"], "playerId": row["player_id"], "createdAt": row["created_at"], "status": row["status"],
        "jobId": row["job_id"], "error": row["error"], "progress": row["progress"], "shotType": row["shot_type"],
        "mode": row["mode"], "surface": row["surface"], "overall": row["overall"], "model": row["model"],
        "video": row["video"],
        # Enough for lists and trend charts without the whole report.
        "videoUsable": analysis.get("videoUsable"),
        "shotsDetected": analysis.get("shotsDetected"),
        "categories": {c["key"]: c["score"] for c in analysis.get("categories") or [] if "key" in c and "score" in c},
    }
    if full:
        out["result"] = result
    return out


def create_technique(player_id: int, shot_type: str, mode: str, surface: str) -> dict:
    with connect() as con:
        cur = con.execute(
            """INSERT INTO technique_sessions (player_id, created_at, status, shot_type, mode, surface, progress)
               VALUES (?, ?, 'processing', ?, ?, ?, ?)""",
            (player_id, time.time(), shot_type, mode, surface, "Uploading…"),
        )
        session_id = cur.lastrowid
    return get_technique(session_id)


def set_technique_job(session_id: int, job_id: str) -> None:
    with connect() as con:
        con.execute("UPDATE technique_sessions SET job_id = ?, progress = ? WHERE id = ?", (job_id, "Waiting for a worker…", session_id))


def get_technique(session_id: int, full: bool = True) -> dict | None:
    with connect() as con:
        row = con.execute("SELECT * FROM technique_sessions WHERE id = ?", (session_id,)).fetchone()
        return _technique(row, full) if row else None


def list_technique(player_id: int) -> list[dict]:
    with connect() as con:
        rows = con.execute("SELECT * FROM technique_sessions WHERE player_id = ? ORDER BY created_at DESC", (player_id,))
        return [_technique(r) for r in rows]


def complete_technique(session_id: int, result: dict) -> None:
    usable = (result.get("analysis") or {}).get("videoUsable", True)
    with connect() as con:
        con.execute(
            """UPDATE technique_sessions SET status = 'done', progress = NULL, error = NULL, result = ?, overall = ?,
               model = ?, video = ? WHERE id = ?""",
            (json.dumps(result), result.get("overallScore") if usable else None, result.get("model"), result.get("video"), session_id),
        )


def fail_technique(session_id: int, error: str) -> None:
    with connect() as con:
        con.execute("UPDATE technique_sessions SET status = 'failed', progress = NULL, error = ? WHERE id = ?", (error, session_id))


def delete_technique(session_id: int) -> None:
    t = get_technique(session_id, full=False)
    if t:
        _remove_image(t.get("video"))
    with connect() as con:
        con.execute("DELETE FROM technique_sessions WHERE id = ?", (session_id,))


def shooting_results(player_id: int) -> list[dict]:
    """Every finished shooting session with its full result, oldest first, for progress and patterns."""
    with connect() as con:
        rows = con.execute(
            "SELECT * FROM shooting_sessions WHERE player_id = ? AND status = 'done' ORDER BY created_at", (player_id,),
        )
        return [_session(r, full=True) for r in rows]
