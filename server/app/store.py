from __future__ import annotations

import hashlib
import io
import json
import os
import sqlite3
import zipfile
from pathlib import Path

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

ROOT = Path(os.environ.get("IH_DATA", "/data"))
DB = ROOT / "sessions.sqlite"


def connect():
    ROOT.mkdir(parents=True, exist_ok=True)
    (ROOT / "bundles").mkdir(exist_ok=True)
    (ROOT / "uploads").mkdir(exist_ok=True)
    con = sqlite3.connect(DB)
    con.row_factory = sqlite3.Row
    con.execute(
        """CREATE TABLE IF NOT EXISTS bundles (
            bundle_id TEXT PRIMARY KEY,
            session_id TEXT,
            device_id TEXT,
            sha256 TEXT UNIQUE,
            path TEXT,
            manifest TEXT
        )"""
    )
    con.execute(
        """CREATE TABLE IF NOT EXISTS tokens (
            token TEXT PRIMARY KEY,
            device_id TEXT
        )"""
    )
    con.commit()
    return con


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def decrypt_if_needed(data: bytes, encrypted: bool, session_key_hex: str | None) -> bytes:
    if not encrypted:
        return data
    if not session_key_hex:
        raise ValueError("encrypted bundle needs X-Session-Key")
    key = bytes.fromhex(session_key_hex)
    iv, ct = data[:12], data[12:]
    return AESGCM(key).decrypt(iv, ct, None)


def read_bundle(data: bytes) -> dict:
    z = zipfile.ZipFile(io.BytesIO(data))
    manifest = json.loads(z.read("manifest.json"))
    tables = {}
    for name in ("channels.csv", "gnss.csv", "positions.csv", "chirps.csv", "families.csv"):
        tables[name] = z.read(name).decode("utf-8") if name in z.namelist() else ""
    return {"manifest": manifest, "tables": tables}


def save_bundle(bundle_id: str, session_id: str, device_id: str, sha: str, raw: bytes, manifest: dict) -> str:
    con = connect()
    existing = con.execute("SELECT bundle_id FROM bundles WHERE sha256=?", (sha,)).fetchone()
    if existing:
        return "duplicate"
    path = ROOT / "bundles" / f"{bundle_id}.zip"
    path.write_bytes(raw)
    con.execute(
        "INSERT INTO bundles(bundle_id, session_id, device_id, sha256, path, manifest) VALUES (?,?,?,?,?,?)",
        (bundle_id, session_id, device_id, sha, str(path), json.dumps(manifest)),
    )
    con.commit()
    return "stored"


def list_sessions():
    con = connect()
    rows = con.execute(
        "SELECT session_id, COUNT(*) AS phones FROM bundles GROUP BY session_id ORDER BY session_id"
    ).fetchall()
    return [dict(r) for r in rows]


def session_bundles(session_id: str):
    con = connect()
    rows = con.execute("SELECT * FROM bundles WHERE session_id=?", (session_id,)).fetchall()
    out = []
    for r in rows:
        raw = Path(r["path"]).read_bytes()
        parsed = read_bundle(raw)
        parsed["device_id"] = r["device_id"]
        parsed["bundle_id"] = r["bundle_id"]
        out.append(parsed)
    return out
