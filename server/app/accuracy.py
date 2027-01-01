"""Expected location, bearing, tone, and detection accuracy."""
from __future__ import annotations

import math
from typing import Dict, List

import numpy as np


def _timing(dev: dict, freq: float) -> float:
    snr = max(float(dev.get("snr", 1)), 1.0)
    coh = min(1.0, max(0.05, float(dev.get("coherence", 0.5))))
    from_snr = 1.0 / (2 * math.pi * max(freq, 1.0) * math.sqrt(2 * snr) * coh)
    t = float(dev.get("timing_sigma_s", 1e-3))
    pos = float(dev.get("position_sigma_m", 5)) / 343.0
    return math.sqrt(t * t + from_snr * from_snr + pos * pos)


def estimate(devices: List[dict], source, speed: float, freq: float) -> Dict:
    if len(devices) < 3:
        return {"expected_m": None, "note": "Need at least 3 devices."}
    m = len(devices) - 1
    H = np.zeros((m, 2))
    sig = [_timing(d, freq) for d in devices]
    r0 = max(0.2, math.hypot(source[0] - devices[0]["x"], source[1] - devices[0]["y"]))
    for i in range(1, len(devices)):
        ri = max(0.2, math.hypot(source[0] - devices[i]["x"], source[1] - devices[i]["y"]))
        H[i - 1, 0] = ((source[0] - devices[i]["x"]) / ri - (source[0] - devices[0]["x"]) / r0) / speed
        H[i - 1, 1] = ((source[1] - devices[i]["y"]) / ri - (source[1] - devices[0]["y"]) / r0) / speed
    R = np.full((m, m), sig[0] ** 2)
    for i in range(m):
        R[i, i] += sig[i + 1] ** 2
    fisher = H.T @ np.linalg.inv(R) @ H
    cov = np.linalg.inv(fisher)
    expected = float(math.sqrt(max(0.0, cov[0, 0] + cov[1, 1])))
    eig = np.linalg.eigvalsh(cov)
    k95 = math.sqrt(5.991)
    return {
        "expected_m": expected,
        "sigma_x_m": float(math.sqrt(max(0, cov[0, 0]))),
        "sigma_y_m": float(math.sqrt(max(0, cov[1, 1]))),
        "semi_major_1_m": float(math.sqrt(max(0, eig[-1]))),
        "semi_minor_1_m": float(math.sqrt(max(0, eig[0]))),
        "semi_major_95_m": float(math.sqrt(max(0, eig[-1])) * k95),
        "semi_minor_95_m": float(math.sqrt(max(0, eig[0])) * k95),
    }


def bearing(devices, source, loc) -> Dict:
    cx = sum(d["x"] for d in devices) / len(devices)
    cy = sum(d["y"] for d in devices) / len(devices)
    dx, dy = source[0] - cx, source[1] - cy
    rng = max(0.5, math.hypot(dx, dy))
    aperture = max(math.hypot(d["x"] - cx, d["y"] - cy) for d in devices)
    cross = loc.get("semi_minor_1_m") or loc.get("expected_m") or rng
    sigma = math.degrees(math.atan2(cross, rng))
    return {
        "bearing_deg": math.degrees(math.atan2(dy, dx)),
        "sigma_1_deg": sigma,
        "sigma_95_deg": 1.96 * sigma,
        "far_field_only": rng > 8 * max(aperture, 1),
    }


def tone(freq, fs, window, snr, devices, sensors) -> Dict:
    n = max(window, 16)
    snr = max(snr, 1.0)
    sigma1 = fs / (math.pi * n * math.sqrt(max(snr * n / 6.0, 1e-6)))
    combined = max(1, devices) * max(1, sensors)
    return {"sigma_hz_one": sigma1, "sigma_hz": sigma1 / math.sqrt(combined), "combined": combined}


def detection(freq, snr, devices) -> Dict:
    band = "infrasound" if freq < 20 else "low-audio" if freq < 200 else "mid-audio" if freq < 2000 else "high-audio"
    pd = min(0.999, 1.0 - math.exp(-max(snr, 0) * max(devices, 1) / 12.0))
    return {"band": band, "freq_hz": freq, "pd": pd, "pfa": 0.01, "score": pd * 0.99}


def report(devices, source, speed, freq, fs=100.0) -> Dict:
    now = estimate(devices, source, speed, freq)
    snr = devices[0].get("snr", 1) if devices else 1
    return {
        "n": len(devices),
        "location": now,
        "bearing": bearing(devices, source, now) if len(devices) >= 2 else None,
        "tone": tone(freq, fs, 512, snr, len(devices), 1),
        "tone_n1": tone(freq, fs, 512, snr, len(devices) + 1, 1),
        "detection": detection(freq, snr, len(devices)),
        "detection_n1": detection(freq, snr, len(devices) + 1),
        "bands": [detection(f, snr, len(devices)) for f in (10.0, 30.0, 440.0, 4000.0)],
    }
