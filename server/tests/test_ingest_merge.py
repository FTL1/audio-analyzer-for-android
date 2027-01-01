import io
import json
import math
import os
import zipfile
from pathlib import Path

import numpy as np
from fastapi.testclient import TestClient

os.environ["IH_DATA"] = str(Path(__file__).resolve().parent / "data")
os.environ["IH_TOKEN"] = "test-token"

from app.main import app
from app.processing import gcc_phat, multilaterate, speed_of_sound


def make_bundle(device, session, lat, lon, delay_s, fs=100.0, n=800, f=30.0):
    t = np.arange(n) / fs
    x = np.sin(2 * np.pi * f * (t - delay_s))
    lines = ["gps_ns,baro"]
    for i, v in enumerate(x):
        lines.append(f"{1_000_000_000 + int(i * 1e9 / fs)},{v:.6f}")
    manifest = {
        "format": "infraharmonic-session-bundle",
        "version": 1,
        "bundleId": device,
        "sessionId": session,
        "deviceId": device,
        "sensors": "baro",
        "sampleRateHz": fs,
        "syncUncertaintyNs": 50,
        "payloadSha256": "test",
    }
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("manifest.json", json.dumps(manifest))
        z.writestr("channels.csv", "\n".join(lines))
        z.writestr("positions.csv", f"gps_ns,lat,lon,accuracy_m\n1000000000,{lat},{lon},3\n")
        z.writestr("gnss.csv", "svid\n")
        z.writestr("chirps.csv", "note\n")
        z.writestr("families.csv", "family\n")
    return buf.getvalue()


def upload(client, bundle_id, session, raw):
    import hashlib
    sha = hashlib.sha256(raw).hexdigest()
    headers = {"Authorization": "Bearer test-token"}
    r = client.post("/v1/bundles", json={"bundleId": bundle_id, "sessionId": session, "sha256": sha, "size": len(raw), "encrypted": False}, headers=headers)
    assert r.status_code == 200
    assert r.json()["status"] in ("ready", "duplicate")
    if r.json()["status"] == "duplicate":
        return "duplicate"
    off = 0
    while off < len(raw):
        chunk = raw[off:off + 1024]
        pr = client.put(f"/v1/bundles/{bundle_id}?offset={off}", content=chunk, headers=headers)
        assert pr.status_code == 200
        off += len(chunk)
    done = client.post(f"/v1/bundles/{bundle_id}/complete", headers=headers)
    assert done.status_code == 200
    return done.json()["status"]


def test_ingest_merge_localization():
    data = Path(os.environ["IH_DATA"])
    if data.exists():
        for p in data.rglob("*"):
            if p.is_file():
                p.unlink()
    client = TestClient(app)
    # 4 phones, source near (3, 4.5) m. 1 deg lat ~ 111320 m.
    phones = [("p0", 0.0, 0.0), ("p1", 0.0, 8.0), ("p2", 8.0, 0.0), ("p3", 8.0, 8.0)]
    source = (3.0, 4.5)
    c = speed_of_sound(20)
    session = "synth1"
    for name, x, y in phones:
        lat = y / 111320.0
        lon = x / (111320.0 * math.cos(0))
        delay = math.hypot(x - source[0], y - source[1]) / c
        raw = make_bundle(name, session, lat, lon, delay)
        assert upload(client, name, session, raw) == "stored"
        # duplicate upload of the same bytes under a new id still dedups by sha only if same sha;
        # re-complete path is covered by posting init again.
        again = client.post("/v1/bundles", json={"bundleId": name + "b", "sessionId": session, "sha256": __import__("hashlib").sha256(raw).hexdigest(), "size": len(raw), "encrypted": False}, headers={"Authorization": "Bearer test-token"})
        assert again.json()["status"] == "duplicate"

    merged = client.get(f"/api/sessions/{session}?family_hz=30").json()
    src = merged["source"]
    err = math.hypot(src["x"] - source[0], src["y"] - source[1])
    centre_err = math.hypot(src["x"] - 4.0, src["y"] - 4.0)
    print(f"server localization error {err:.2f} m confidence {src['confidence']} uncertainty {src['uncertainty_m']:.2f} centre distance {centre_err:.2f} m")
    assert err < 1.0
    assert centre_err > 0.5
    assert err < centre_err
    assert merged["rtk"]["status"] == "needs-rinex"
    assert merged["redvox"]["roundtrip"] is True
    assert merged["infrapy"]["status"] == "available"
    assert merged["gnss"]["parser"] == "gnss_lib_py"
    assert len(merged["phones"]) == 4
    acc = merged["accuracy"]
    print("server expected accuracy", acc["location"]["expected_m"], "bearing", acc["bearing"], "tone", acc["tone"], "detection", acc["detection"])
    assert acc["location"]["expected_m"] > 0
    assert acc["tone"]["sigma_hz"] < acc["tone"]["sigma_hz_one"]
    assert acc["detection"]["pd"] > 0


def test_gcc_and_two_phone_low_confidence():
    fs = 100.0
    n = 400
    t = np.arange(n) / fs
    a = np.sin(2 * np.pi * 30 * t)
    b = np.sin(2 * np.pi * 30 * (t - 0.01))
    lag = gcc_phat(a, b, fs)
    assert abs(abs(lag) - 0.01) < 0.015
    fix = multilaterate([(0, 0), (10, 0)], [0.0, 0.01], 343)
    assert fix["hyperbola_only"] is True
    assert fix["confidence"] == "low"
