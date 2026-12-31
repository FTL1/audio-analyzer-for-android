"""Heavier offline processing for merged multi-phone sessions."""
from __future__ import annotations

import math
from typing import Dict, List, Tuple

import numpy as np


def speed_of_sound(temp_c: float = 20.0) -> float:
    return 331.3 * math.sqrt(1.0 + temp_c / 273.15)


def welch_power(x: np.ndarray, fs: float, nperseg: int = 1024) -> Tuple[np.ndarray, np.ndarray]:
    x = np.asarray(x, dtype=float)
    if x.size < 32:
        return np.array([0.0]), np.array([0.0])
    nperseg = min(nperseg, x.size)
    step = max(1, nperseg // 2)
    window = np.hanning(nperseg)
    acc = None
    count = 0
    for start in range(0, x.size - nperseg + 1, step):
        seg = x[start:start + nperseg] * window
        spec = np.fft.rfft(seg)
        p = (spec.real ** 2 + spec.imag ** 2)
        acc = p if acc is None else acc + p
        count += 1
    if count == 0:
        spec = np.fft.rfft(x * np.hanning(x.size))
        acc = spec.real ** 2 + spec.imag ** 2
        count = 1
        nperseg = x.size
    freqs = np.fft.rfftfreq(nperseg, 1.0 / fs)
    return freqs, acc / count


def coherence(a: np.ndarray, b: np.ndarray, fs: float, freq: float) -> float:
    n = min(len(a), len(b), 2048)
    if n < 32:
        return 0.0
    fa, pa = welch_power(a[:n], fs, min(512, n))
    fb, pb = welch_power(b[:n], fs, min(512, n))
    # Magnitude-squared coherence approximation from aligned segments.
    aa = a[:n] - np.mean(a[:n])
    bb = b[:n] - np.mean(b[:n])
    sa = np.fft.rfft(aa)
    sb = np.fft.rfft(bb)
    freqs = np.fft.rfftfreq(n, 1.0 / fs)
    k = int(np.argmin(np.abs(freqs - freq)))
    num = np.abs(np.conj(sa[k]) * sb[k]) ** 2
    den = (np.abs(sa[k]) ** 2) * (np.abs(sb[k]) ** 2)
    return float(num / den) if den > 0 else 0.0


def gcc_phat(a: np.ndarray, b: np.ndarray, fs: float) -> float:
    n = 1
    need = len(a) + len(b)
    while n < need:
        n <<= 1
    A = np.fft.rfft(a, n)
    B = np.fft.rfft(b, n)
    R = np.conj(A) * B
    R /= np.maximum(np.abs(R), 1e-12)
    cc = np.fft.irfft(R, n)
    k = int(np.argmax(cc))
    if k > n // 2:
        k -= n
    return k / fs


def multilaterate(phones: List[Tuple[float, float]], tdoa: List[float], speed: float) -> Dict:
    if len(phones) < 2:
        return {"x": 0.0, "y": 0.0, "uncertainty_m": 1e9, "confidence": "low", "hyperbola_only": True}
    if len(phones) == 2:
        return {
            "x": (phones[0][0] + phones[1][0]) / 2,
            "y": (phones[0][1] + phones[1][1]) / 2,
            "uncertainty_m": abs(tdoa[1] * speed),
            "confidence": "low",
            "hyperbola_only": True,
        }
    xs = [p[0] for p in phones]
    ys = [p[1] for p in phones]
    best = 1e300
    best_xy = (sum(xs) / len(xs), sum(ys) / len(ys))
    for x in np.linspace(min(xs) - 40, max(xs) + 40, 81):
        for y in np.linspace(min(ys) - 40, max(ys) + 40, 81):
            err = _residual(phones, tdoa, speed, x, y)
            if err < best:
                best = err
                best_xy = (float(x), float(y))
    step = 0.25
    x, y = best_xy
    for _ in range(24):
        moved = False
        for dx, dy in ((step, 0), (-step, 0), (0, step), (0, -step)):
            err = _residual(phones, tdoa, speed, x + dx, y + dy)
            if err < best:
                best = err
                x, y = x + dx, y + dy
                moved = True
        if not moved:
            step *= 0.5
    unc = max(0.5, math.sqrt(best) * speed)
    conf = "high" if unc < 3 else "medium" if unc < 12 else "low"
    return {"x": x, "y": y, "uncertainty_m": unc, "confidence": conf, "hyperbola_only": False}


def _residual(phones, tdoa, speed, x, y) -> float:
    d0 = math.hypot(x - phones[0][0], y - phones[0][1])
    s = 0.0
    for i in range(1, len(phones)):
        di = math.hypot(x - phones[i][0], y - phones[i][1])
        e = (di - d0) / speed - tdoa[i]
        s += e * e
    return s


def track_families(freqs: np.ndarray, power: np.ndarray, previous: List[float]) -> List[Dict]:
    if freqs.size < 3:
        return []
    peaks = []
    for i in range(1, len(power) - 1):
        if power[i] > power[i - 1] and power[i] > power[i + 1] and freqs[i] >= 5:
            peaks.append((float(power[i]), float(freqs[i])))
    peaks.sort(reverse=True)
    families = []
    for _, f0 in peaks[:5]:
        matched = None
        for prev in previous:
            if abs(prev - f0) < 1.5:
                matched = prev
                break
        families.append({"fundamental_hz": f0, "continued_from_hz": matched})
    return families


def rtk_hook(rinex_dir: str | None = None) -> Dict:
    """RTKLIB post-processing hook. Does not bundle RTKLIB."""
    import shutil
    exe = shutil.which("rnx2rtkp")
    if not exe:
        return {
            "status": "stub",
            "detail": "RTKLIB rnx2rtkp is not installed. Carrier-phase post-processing is not run. Install RTKLIB and place RINEX in the session folder to enable this hook.",
        }
    return {"status": "available", "executable": exe, "rinex_dir": rinex_dir}
