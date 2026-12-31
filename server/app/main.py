from __future__ import annotations

import os
from pathlib import Path

from fastapi import FastAPI, Header, HTTPException, Request
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles

from .merge import merge_session
from .store import connect, decrypt_if_needed, list_sessions, read_bundle, save_bundle, sha256_bytes

app = FastAPI(title="Infraharmonic Detector server", docs_url=None, redoc_url=None)
STATIC = Path(__file__).resolve().parent.parent / "static"
UPLOADS = {}


def authorize(authorization: str | None, session_key: str | None):
    token = os.environ.get("IH_TOKEN", "")
    if token and authorization == f"Bearer {token}":
        return
    if session_key:
        return
    if not token:
        return
    raise HTTPException(401, "token or session key required")


@app.on_event("startup")
def startup():
    connect()
    token = os.environ.get("IH_TOKEN", "")
    if token:
        con = connect()
        con.execute("INSERT OR IGNORE INTO tokens(token, device_id) VALUES (?,?)", (token, "owner"))
        con.commit()


@app.get("/")
def dashboard():
    return FileResponse(STATIC / "index.html")


@app.get("/api/sessions")
def sessions():
    return list_sessions()


@app.get("/api/sessions/{session_id}")
def session_detail(session_id: str, family_hz: float = 30.0):
    return merge_session(session_id, family_hz)


@app.post("/v1/bundles")
async def init_bundle(request: Request, authorization: str | None = Header(default=None), x_session_key: str | None = Header(default=None)):
    authorize(authorization, x_session_key)
    body = await request.json()
    sha = body.get("sha256", "")
    con = connect()
    if con.execute("SELECT 1 FROM bundles WHERE sha256=?", (sha,)).fetchone():
        return {"status": "duplicate", "offset": 0}
    bundle_id = body["bundleId"]
    path = Path(os.environ.get("IH_DATA", "/data")) / "uploads" / f"{bundle_id}.part"
    path.parent.mkdir(parents=True, exist_ok=True)
    offset = path.stat().st_size if path.exists() else 0
    UPLOADS[bundle_id] = {"path": path, "meta": body, "key": x_session_key}
    return {"status": "ready", "offset": offset}


@app.put("/v1/bundles/{bundle_id}")
async def put_chunk(bundle_id: str, request: Request, offset: int = 0, authorization: str | None = Header(default=None), x_session_key: str | None = Header(default=None)):
    authorize(authorization, x_session_key)
    info = UPLOADS.get(bundle_id)
    if not info:
        raise HTTPException(404, "unknown upload")
    path: Path = info["path"]
    current = path.stat().st_size if path.exists() else 0
    if current != offset:
        return JSONResponse({"error": "offset", "offset": current}, status_code=409)
    data = await request.body()
    with path.open("ab") as f:
        f.write(data)
    return {"offset": path.stat().st_size}


@app.post("/v1/bundles/{bundle_id}/complete")
async def complete(bundle_id: str, authorization: str | None = Header(default=None), x_session_key: str | None = Header(default=None)):
    authorize(authorization, x_session_key)
    info = UPLOADS.get(bundle_id)
    if not info:
        raise HTTPException(404, "unknown upload")
    raw_uploaded = info["path"].read_bytes()
    sha = sha256_bytes(raw_uploaded)
    if sha != info["meta"].get("sha256"):
        raise HTTPException(400, "checksum mismatch")
    encrypted = bool(info["meta"].get("encrypted"))
    plain = decrypt_if_needed(raw_uploaded, encrypted, x_session_key or info.get("key"))
    parsed = read_bundle(plain)
    manifest = parsed["manifest"]
    status = save_bundle(
        bundle_id,
        manifest.get("sessionId") or info["meta"].get("sessionId"),
        manifest.get("deviceId") or "unknown",
        sha,
        plain,
        manifest,
    )
    info["path"].unlink(missing_ok=True)
    return {"status": status, "sha256": sha}


if STATIC.exists():
    app.mount("/static", StaticFiles(directory=STATIC), name="static")
