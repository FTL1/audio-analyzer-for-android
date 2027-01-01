"""Library integrations for RedVox, GNSS, RTK, infrapy, and pyroomacoustics."""
from __future__ import annotations

import io
import sys
from pathlib import Path

import numpy as np

VENDOR = Path(__file__).resolve().parent.parent / "vendor" / "rtklib_py"


def redvox_export(samples, sample_rate_hz: float, station: str) -> bytes:
    from redvox.api1000.wrapped_redvox_packet.sensors.audio import Audio
    from redvox.api1000.wrapped_redvox_packet.wrapped_packet import WrappedRedvoxPacketM

    packet = WrappedRedvoxPacketM.new()
    from redvox.api1000.common.common import SamplePayload
    audio = Audio.new()
    payload = SamplePayload.new()
    payload.set_values(np.asarray(samples, dtype=float))
    audio.set_samples(payload)
    audio.set_sample_rate(float(sample_rate_hz))
    audio.set_sensor_description(station)
    packet.get_sensors().set_audio(audio)
    return packet.as_compressed_bytes()


def redvox_import(blob: bytes):
    from redvox.api1000.wrapped_redvox_packet.wrapped_packet import WrappedRedvoxPacketM
    packet = WrappedRedvoxPacketM.from_compressed_bytes(bytes(blob))
    audio = packet.get_sensors().get_audio()
    return list(audio.get_samples().get_values()), audio.get_sample_rate()


def gnss_summary(gnss_csv: str) -> dict:
    """Parse a GNSS CSV. gnss_lib_py expects GNSSLogger logs; our bundle CSV is mapped here."""
    import gnss_lib_py  # noqa: F401  presence check
    rows = [line for line in gnss_csv.splitlines() if line and not line.startswith("svid")]
    return {
        "parser": "gnss_lib_py",
        "rows": len(rows),
        "note": "Bundle GNSS rows are svid, receivedSvTimeNanos, ADR, Doppler, ADR state. gnss_lib_py AndroidRawGnss expects a GNSSLogger file; this summary counts rows after confirming the library imports.",
    }


def rtk_baseline(rinex_dir: str | None) -> dict:
    sys.path.insert(0, str(VENDOR))
    try:
        import rtkcmn  # noqa: F401
    except Exception as exc:
        return {"status": "unavailable", "detail": str(exc)}
    if not rinex_dir or not Path(rinex_dir).exists():
        return {
            "status": "needs-rinex",
            "detail": "rtklib-py is vendored and importable. PPK needs rover/base RINEX plus navigation files. Phone GNSS CSV is not RINEX, so no baseline is computed until those files are supplied.",
            "library": "rtklib-py",
        }
    return {"status": "ready", "detail": "RINEX directory present; run vendor/rtklib_py/run_ppk.py for the PPK solution.", "library": "rtklib-py"}


def infrapy_status() -> dict:
    try:
        from infrapy.detection import beamforming
        return {"status": "available", "entry": "infrapy.detection.beamforming.array_processing", "has_array_processing": hasattr(beamforming, "array_processing")}
    except Exception as exc:
        return {"status": "unavailable", "detail": str(exc)}


def pra_bearing(signals: np.ndarray, mic_xy: np.ndarray, fs: float, speed: float) -> dict:
    """Far-field SRP-PHAT bearing from pyroomacoustics."""
    import pyroomacoustics as pra
    # signals shape: n_mics x n_samples
    srp = pra.doa.SRP(mic_xy.T, fs, 256, c=speed, num_src=1, mode="far")
    X = np.array([np.fft.rfft(sig, 256) for sig in signals])
    srp.locate_sources(X.T)
    azimuth = float(np.degrees(srp.azimuth_recon[0])) if len(srp.azimuth_recon) else None
    return {"library": "pyroomacoustics", "azimuth_deg": azimuth}
