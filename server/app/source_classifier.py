"""Harmonic-family source labels for fan, transformer, and pump spectra."""
from __future__ import annotations

from typing import List, Sequence, Tuple


def _near(peaks: Sequence[Tuple[float, float]], hz: float, tol: float):
    best = None
    for f, db in peaks:
        if abs(f - hz) <= tol and (best is None or db > best[1]):
            best = (f, db)
    return best


def _grid_locked(freq: float, grid_hz: float) -> bool:
    if grid_hz <= 0:
        return False
    k = max(1, int(round(freq / grid_hz)))
    return abs(freq - k * grid_hz) < 0.8


def _shaft(peaks: Sequence[Tuple[float, float]], lo: float, hi: float, grid_hz: float):
    best = None
    for f, db in peaks:
        if _grid_locked(f, grid_hz):
            continue
        if lo <= f <= hi and (best is None or db > best[1]):
            best = (f, db)
    return best


def classify(peaks: List[Tuple[float, float]], grid_hz: float = 60.0, mag_at_grid: bool = False, imu_shaft: bool = False) -> dict:
    transformer_hits = sum(1 for k in (2, 4, 6) if _near(peaks, k * grid_hz, 0.6))
    shaft = _shaft(peaks, 8, 120, grid_hz)
    fan_blades = 0
    if shaft:
        best_db = -999
        for b in range(3, 13):
            bpf = _near(peaks, b * shaft[0], 1.0)
            if bpf and bpf[1] > best_db:
                best_db = bpf[1]
                fan_blades = b
    pump_vanes = 0
    pump_shaft = _shaft(peaks, 8, 80, grid_hz)
    if pump_shaft:
        for v in range(3, 13):
            if _near(peaks, v * pump_shaft[0], 1.0):
                pump_vanes = v
                break
    electrical = _near(peaks, 2 * grid_hz, 0.8) is not None
    mech = _shaft(peaks, 8, 80, grid_hz)
    t_conf = 0.55 + 0.1 * transformer_hits + (0.15 if mag_at_grid else 0) if transformer_hits >= 2 and mech is None else 0.1
    if t_conf > 0.95:
        t_conf = 0.95
    f_conf = (0.55 + (0.15 if imu_shaft else 0)) if fan_blades else 0.15
    if fan_blades and shaft and (_near(peaks, fan_blades * shaft[0] + shaft[0], 1.2) or _near(peaks, fan_blades * shaft[0] - shaft[0], 1.2)):
        f_conf += 0.15
    p_conf = 0.6 if pump_vanes else 0.25
    if p_conf > 0.45 and electrical:
        return {"label": "motor-driven pump with electrical hum", "confidence": min(p_conf, max(t_conf, 0.55))}
    best = max(
        (("transformer", t_conf), ("fan or drone", f_conf if shaft else 0.05), ("pump or motor", p_conf if pump_shaft else 0.05)),
        key=lambda x: x[1],
    )
    if best[1] < 0.45:
        return {"label": "ambiguous", "confidence": best[1]}
    out = {"label": best[0], "confidence": min(best[1], 0.95)}
    if shaft and best[0] == "fan or drone":
        out.update({"rpm": 60 * shaft[0], "blades": fan_blades, "bpf_hz": fan_blades * shaft[0]})
    if electrical and best[0] == "pump or motor" and not pump_vanes:
        out["label"] = "VFD or motor, blade structure not resolved"
    return out
