"""IEC 61672 A/C/Z and ISO 7196 G weightings.

A and C use the analytical expressions from IEC 61672-1 Annex E, the same
formulas published by python-acoustics. G uses the ISO 7196 pole-zero
coordinates, normalized to 0 dB at 10 Hz. python-acoustics is archived and
does not implement G, so the standard expressions are evaluated here.
"""
from __future__ import annotations

import math
from typing import Iterable

import numpy as np

_F1, _F2, _F3, _F4 = 20.60, 107.7, 737.9, 12194.0
_G_POLES = (
    (-0.707, 0.707),
    (-0.707, -0.707),
    (-19.27, 5.16),
    (-19.27, -5.16),
    (-14.11, 14.11),
    (-14.11, -14.11),
    (-5.16, 19.27),
    (-5.16, -19.27),
)


def a_db(freq: float) -> float:
    if freq <= 0:
        return -200.0
    num = (_F4 ** 2) * (freq ** 4)
    den = (freq ** 2 + _F1 ** 2) * math.sqrt(freq ** 2 + _F2 ** 2) * math.sqrt(freq ** 2 + _F3 ** 2) * (freq ** 2 + _F4 ** 2)
    return 20.0 * math.log10(num / den) + 2.000


def c_db(freq: float) -> float:
    if freq <= 0:
        return -200.0
    num = (_F4 ** 2) * (freq ** 2)
    den = (freq ** 2 + _F1 ** 2) * (freq ** 2 + _F4 ** 2)
    return 20.0 * math.log10(num / den) + 0.062


def _g_mag(freq: float) -> float:
    w = 2 * math.pi * freq
    mag = w ** 4
    for pr, pi in _G_POLES:
        mag /= math.hypot(-2 * math.pi * pr, w - 2 * math.pi * pi)
    return mag


def g_db(freq: float) -> float:
    if freq <= 0:
        return -200.0
    return 20.0 * math.log10(_g_mag(freq) / _g_mag(10.0))


def apply_curve(freqs: Iterable[float], weighting: str) -> np.ndarray:
    f = np.asarray(list(freqs), dtype=float)
    key = weighting.upper()
    if key == "A":
        return np.array([a_db(x) for x in f])
    if key == "C":
        return np.array([c_db(x) for x in f])
    if key == "G":
        return np.array([g_db(x) for x in f])
    return np.zeros_like(f)
