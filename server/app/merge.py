from __future__ import annotations

import csv
import io
import math
from typing import Dict, List

import numpy as np

from .accuracy import report as accuracy_report
from .integrations import gnss_summary, infrapy_status, redvox_export, redvox_import, rtk_baseline
from .processing import coherence, gcc_phat, multilaterate, rtk_hook, speed_of_sound, track_families, welch_power
from .store import session_bundles


def _rows(text: str) -> List[dict]:
    if not text.strip():
        return []
    return list(csv.DictReader(io.StringIO(text)))


def local_xy(lat, lon, lat0, lon0):
    return ((lon - lon0) * 111320.0 * math.cos(math.radians(lat0)), (lat - lat0) * 111320.0)


def merge_session(session_id: str, family_hz: float = 30.0) -> Dict:
    bundles = session_bundles(session_id)
    phones = []
    series = []
    spectra = []
    for b in bundles:
        pos = _rows(b["tables"].get("positions.csv", ""))
        ch = _rows(b["tables"].get("channels.csv", ""))
        if not pos or not ch:
            continue
        lat = float(pos[-1]["lat"])
        lon = float(pos[-1]["lon"])
        phones.append({"device_id": b["device_id"], "lat": lat, "lon": lon, "accuracy_m": float(pos[-1].get("accuracy_m") or -1)})
        # Prefer baro, then accel, then mic.
        key = "baro" if "baro" in ch[0] else "accel_z" if "accel_z" in ch[0] else "mic" if "mic" in ch[0] else None
        if key is None:
            continue
        samples = np.array([float(r[key]) for r in ch], dtype=float)
        try:
            from obspy import Trace
            tr = Trace(data=samples)
            tr.stats.sampling_rate = float(b["manifest"].get("sampleRateHz") or 100)
            tr.stats.station = b["device_id"][:5]
            samples = np.asarray(tr.data, dtype=float)
        except Exception:
            pass
        gps = np.array([int(float(r["gps_ns"])) for r in ch], dtype=np.int64)
        series.append({"device_id": b["device_id"], "channel": key, "gps": gps, "x": samples})
        fs = float(b["manifest"].get("sampleRateHz") or 100)
        freqs, power = welch_power(samples, fs, 1024)
        spectra.append({"device_id": b["device_id"], "channel": key, "freq": freqs.tolist()[:200], "power": power.tolist()[:200]})

    result = {
        "session_id": session_id,
        "phones": phones,
        "spectra": spectra,
        "coherence": [],
        "families": [],
        "source": None,
        "rtk": rtk_hook(),
        "contributors": [],
    }
    if len(phones) < 2 or len(series) < 2:
        result["source"] = {"confidence": "low", "detail": "Need at least two phones with positions and channels."}
        return result

    lat0, lon0 = phones[0]["lat"], phones[0]["lon"]
    xy = [local_xy(p["lat"], p["lon"], lat0, lon0) for p in phones]
    # Align by GPS time index order; bundles are already GPS-stamped.
    ref = series[0]
    tdoa = [0.0]
    fs = 100.0
    for i in range(1, len(series)):
        n = min(len(ref["x"]), len(series[i]["x"]))
        coh = coherence(ref["x"][:n], series[i]["x"][:n], fs, family_hz)
        lag = gcc_phat(ref["x"][:n], series[i]["x"][:n], fs)
        result["coherence"].append({"a": ref["device_id"], "b": series[i]["device_id"], "coherence": coh, "tdoa_s": lag})
        tdoa.append(lag)
        if coh >= 0.2:
            result["contributors"].append(series[i]["device_id"] + "/" + series[i]["channel"])
    if result["contributors"]:
        result["contributors"].insert(0, ref["device_id"] + "/" + ref["channel"])
    fix = multilaterate(xy, tdoa, speed_of_sound(20))
    if fix["confidence"] == "low" or len(result["contributors"]) < 3:
        fix["confidence"] = "low"
    result["source"] = fix
    if spectra:
        freqs = np.array(spectra[0]["freq"])
        power = np.array(spectra[0]["power"])
        result["families"] = track_families(freqs, power, [])
    devices = []
    for i, p in enumerate(xy):
        devices.append({
            "x": p[0], "y": p[1],
            "timing_sigma_s": 0.001,
            "position_sigma_m": phones[i].get("accuracy_m") or 5,
            "snr": 20,
            "coherence": 0.8,
        })
    src = result["source"] or {}
    source_xy = (src.get("x", 0.0), src.get("y", 0.0))
    result["accuracy"] = accuracy_report(devices, source_xy, speed_of_sound(20), family_hz)
    result["rtk"] = rtk_baseline(None)
    result["infrapy"] = infrapy_status()
    if series:
        blob = redvox_export(series[0]["x"], float(bundles[0]["manifest"].get("sampleRateHz") or 100), series[0]["device_id"])
        samples, rate = redvox_import(blob)
        result["redvox"] = {"samples": len(samples), "sample_rate_hz": rate, "roundtrip": len(samples) == len(series[0]["x"])}
    if bundles:
        result["gnss"] = gnss_summary(bundles[0]["tables"].get("gnss.csv", ""))
    if len(series) >= 3:
        try:
            from .integrations import pra_bearing
            sigs = np.vstack([s["x"][:256] for s in series[:3]])
            mics = np.array(xy[:3], dtype=float)
            result["pra_bearing"] = pra_bearing(sigs, mics, 100.0, speed_of_sound(20))
        except Exception as exc:
            result["pra_bearing"] = {"library": "pyroomacoustics", "error": str(exc)}
    return result
