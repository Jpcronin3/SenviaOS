#!/usr/bin/env python3
"""
SenviaOS v1.8.5 — Cross-Platform Linux POTOS Biometric & Human-Coordination Hub.

Provides parity with Android `PotosBiometricBootAndVisor`, `PotosSensorValidationAndPrivacy`,
and `PotosHumanCoordinationHub` using Python 3 stdlib only:
  - Epistemic provenance tags (`MEASURED_VALIDATED`, `MEASURED_LOW_SQI_ABSTAIN`,
    `USER_TACTILE_OR_DECLARED`, `SIMULATED_OR_PREDEFINED`).
  - Kuramoto-coupled cardiac oscillator (`dθ/dt = ω + K·sin(θ_u - θ_s)`).
  - RR-interval SQI & RMSSD HRV validator (`sqi >= 0.65`, `>= 3` RR intervals).
  - RAM-only ephemeral state in `/dev/shm/senvia_potos_ephemeral.json` (never persistent disk).
  - Linux hardware sensor discovery (`/sys/bus/iio/devices`, `/sys/class/backlight`,
    `/dev/ttyACM*`, `/dev/ttyUSB*`, `/dev/hidraw*`).
  - Planckian Kelvin (`2200..6500K`) -> normalized `(R, G, B)` gamma for `xrandr --gamma`.
"""
from __future__ import annotations

import argparse
import glob
import json
import math
import os
from pathlib import Path
from typing import Any

MIN_ACCEPT_SQI = 0.65
MIN_RR_COUNT = 3
HONEST_BASELINE_BPM = 64.0
EPHEMERAL_SHM_PATH = Path("/dev/shm/senvia_potos_ephemeral.json")

PROVENANCE_MEASURED_VALIDATED = "MEASURED_VALIDATED"
PROVENANCE_MEASURED_LOW_SQI_ABSTAIN = "MEASURED_LOW_SQI_ABSTAIN"
PROVENANCE_USER_TACTILE_OR_DECLARED = "USER_TACTILE_OR_DECLARED"
PROVENANCE_SIMULATED_OR_PREDEFINED = "SIMULATED_OR_PREDEFINED"

HEART_DISPLAY_MODES: dict[str, str] = {
    PROVENANCE_SIMULATED_OR_PREDEFINED: "SYNTHETIC_SYSTEM_HEALTH",
    PROVENANCE_MEASURED_LOW_SQI_ABSTAIN: "SYNTHETIC_SYSTEM_HEALTH",
    PROVENANCE_USER_TACTILE_OR_DECLARED: "TACTILE_USER_CADENCE",
    PROVENANCE_MEASURED_VALIDATED: "VALIDATED_BIOMETRIC_SENSOR",
}

COMMUNICATION_STYLES: dict[str, dict[str, Any]] = {
    "neutral_balanced": {
        "label": "Neutral & Balanced",
        "tts_rate_mult": 1.00,
        "directive": "Match clarity and warmth evenly without assuming mood.",
    },
    "concise_analytical": {
        "label": "Concise & Analytical",
        "tts_rate_mult": 1.04,
        "directive": "Be crisp, structured, and technical with minimal fluff.",
    },
    "warm_encouraging": {
        "label": "Warm & Encouraging",
        "tts_rate_mult": 0.96,
        "directive": "Use supportive, gentle phrasing and acknowledge progress.",
    },
    "socratic_educational": {
        "label": "Socratic & Educational",
        "tts_rate_mult": 0.98,
        "directive": "Guide step-by-step with clear principles and reflective prompts.",
    },
    "calm_low_stimulation": {
        "label": "Calm / Low-Stim",
        "tts_rate_mult": 0.90,
        "directive": "Keep replies short, quiet, soothing, and low cognitive load.",
    },
}


class PotosKuramotoOscillator:
    """Kuramoto-coupled cardiac oscillator matching Android PotosKuramotoHeartEntrainer."""

    def __init__(
        self,
        system_bpm: float = 72.0,
        target_user_bpm: float = HONEST_BASELINE_BPM,
        coupling_k: float = 2.4,
    ) -> None:
        self.system_phase_rad: float = 0.0
        self.user_phase_rad: float = 1.65
        self.system_bpm: float = max(38.0, min(165.0, float(system_bpm)))
        self.target_user_bpm: float = max(38.0, min(165.0, float(target_user_bpm)))
        self.coupling_k: float = float(coupling_k)
        self.phase_coherence01: float = 0.25
        self.systole_pulse01: float = 0.0

    def step(self, dt_sec: float) -> float:
        dt = max(0.001, min(0.25, float(dt_sec)))
        two_pi = 2.0 * math.pi
        omega_user = two_pi * (self.target_user_bpm / 60.0)
        omega_sys = two_pi * (self.system_bpm / 60.0) + self.coupling_k * math.sin(
            self.user_phase_rad - self.system_phase_rad
        )
        self.user_phase_rad = (self.user_phase_rad + omega_user * dt) % two_pi
        self.system_phase_rad = (self.system_phase_rad + omega_sys * dt) % two_pi
        slew = max(0.0, min(1.0, dt * 0.85))
        self.system_bpm = max(38.0, min(165.0, self.system_bpm + (self.target_user_bpm - self.system_bpm) * slew))
        inst_coh = 0.5 * (1.0 + math.cos(self.user_phase_rad - self.system_phase_rad))
        coh_alpha = max(0.0, min(1.0, dt * 2.2))
        self.phase_coherence01 = max(0.0, min(1.0, self.phase_coherence01 * (1.0 - coh_alpha) + inst_coh * coh_alpha))
        s1 = max(0.0, math.sin(self.system_phase_rad)) ** 6
        s2 = 0.28 * (max(0.0, math.sin(self.system_phase_rad - 0.85)) ** 8)
        self.systole_pulse01 = max(0.0, min(1.15, s1 + s2))
        return self.systole_pulse01


def validate_hr_samples(rr_ms_list: list[float]) -> dict[str, Any]:
    """Validate physiological RR intervals (ms) and compute BPM, RMSSD HRV & SQI."""
    valid_rr = [float(x) for x in rr_ms_list if 350.0 <= float(x) <= 1450.0]
    if len(valid_rr) < MIN_RR_COUNT:
        return {
            "accepted": False,
            "provenance": PROVENANCE_MEASURED_LOW_SQI_ABSTAIN,
            "bpm": None,
            "hrv_rmssd_ms": None,
            "sqi01": round(min(0.55, 0.15 * len(valid_rr)), 3),
            "rr_count": len(valid_rr),
            "reason": f"insufficient_rr_{len(valid_rr)}",
        }
    sr = sorted(valid_rr)
    median_rr = sr[len(sr) // 2]
    mean_rr = sum(valid_rr) / len(valid_rr)
    var_rr = sum((x - mean_rr) ** 2 for x in valid_rr) / len(valid_rr)
    cv = min(1.0, math.sqrt(var_rr) / max(1.0, mean_rr))
    diffs = [(valid_rr[i] - valid_rr[i - 1]) ** 2 for i in range(1, len(valid_rr))]
    rmssd = math.sqrt(sum(diffs) / len(diffs)) if diffs else None
    bpm = max(38.0, min(185.0, 60000.0 / median_rr))
    regularity = max(0.0, min(1.0, 1.0 - cv * 2.6))
    coverage = max(0.5, min(1.0, len(valid_rr) / 5.0))
    sqi = max(0.0, min(1.0, 0.78 * regularity + 0.22 * coverage))
    accepted = sqi >= MIN_ACCEPT_SQI
    return {
        "accepted": accepted,
        "provenance": PROVENANCE_MEASURED_VALIDATED if accepted else PROVENANCE_MEASURED_LOW_SQI_ABSTAIN,
        "bpm": round(bpm, 1) if accepted else None,
        "hrv_rmssd_ms": round(rmssd, 1) if (accepted and rmssd is not None) else None,
        "sqi01": round(sqi, 3),
        "rr_count": len(valid_rr),
        "reason": "valid_rr_lock" if accepted else f"low_sqi_{sqi:.2f}",
    }


def kelvin_to_rgb_gamma(kelvin: float) -> tuple[float, float, float]:
    """Planckian locus approximation mapping 2200..6500K to normalized (R, G, B) gamma."""
    k = max(2200.0, min(6500.0, float(kelvin))) / 100.0
    if k <= 66.0:
        r = 255.0
        g = 99.4708025861 * math.log(k) - 161.1195681661
        b = 0.0 if k <= 19.0 else (138.5177312231 * math.log(k - 10.0) - 305.0447927307)
    else:
        r = 329.698727446 * ((k - 60.0) ** -0.1332047592)
        g = 288.1221695283 * ((k - 60.0) ** -0.0755148492)
        b = 255.0
    rgb = [max(0.15, min(1.0, c / 255.0)) for c in (r, g, b)]
    # Normalize against peak channel so brightness stays faithful while tinting warmth
    peak = max(rgb)
    return (round(rgb[0] / peak, 3), round(rgb[1] / peak, 3), round(rgb[2] / peak, 3))


def evaluate_light_kelvin(bpm: float = HONEST_BASELINE_BPM, user_state: str = "ACTIVE", night: bool = False) -> int:
    if user_state == "RESTING" or night:
        return 2200
    if bpm > 92.0:
        return 2900
    if user_state == "FOCUSED":
        return 5400
    return 4200


def discover_linux_sensors() -> dict[str, list[str]]:
    def _glob(pat: str) -> list[str]:
        return sorted(glob.glob(pat))[:16]

    return {
        "iio_devices": _glob("/sys/bus/iio/devices/iio:device*"),
        "backlights": _glob("/sys/class/backlight/*"),
        "tty_serial": _glob("/dev/ttyACM*") + _glob("/dev/ttyUSB*"),
        "hidraw": _glob("/dev/hidraw*"),
    }


def write_ephemeral_shm_state(state: dict[str, Any]) -> bool:
    """Strictly RAM-only write to /dev/shm; skips silently if tmpfs is unavailable."""
    if not Path("/dev/shm").is_dir():
        return False
    try:
        EPHEMERAL_SHM_PATH.write_text(json.dumps(state), encoding="utf-8")
        return True
    except OSError:
        return False


def zeroize_ephemeral_state() -> bool:
    try:
        if EPHEMERAL_SHM_PATH.exists():
            # Overwrite bytes before unlink
            size = EPHEMERAL_SHM_PATH.stat().st_size
            EPHEMERAL_SHM_PATH.write_bytes(b"\x00" * max(1, size))
            EPHEMERAL_SHM_PATH.unlink()
        return True
    except OSError:
        return False


def build_sentia_directive(style_id: str = "neutral_balanced", provenance: str = PROVENANCE_SIMULATED_OR_PREDEFINED, bpm: float | None = None) -> str:
    st = COMMUNICATION_STYLES.get(style_id, COMMUNICATION_STYLES["neutral_balanced"])
    if provenance == PROVENANCE_MEASURED_VALIDATED and bpm is not None:
        hr_str = f"BPM={bpm:.0f} ({PROVENANCE_MEASURED_VALIDATED})"
    elif provenance == PROVENANCE_USER_TACTILE_OR_DECLARED and bpm is not None:
        hr_str = f"BPM={bpm:.0f} ({PROVENANCE_USER_TACTILE_OR_DECLARED})"
    elif provenance == PROVENANCE_MEASURED_LOW_SQI_ABSTAIN:
        hr_str = "ABSTAIN (LOW_SQI — do not infer heart rate)"
    else:
        hr_str = "BASELINE_ABSTAIN (no live Linux biometric sensor attached)"
    return f"POTOS Biometric/Style: Heart[{hr_str}] | Style={st['label']} ({st['directive']})"


def build_audit_json() -> dict[str, Any]:
    sensors = discover_linux_sensors()
    k = evaluate_light_kelvin()
    return {
        "event": "linux_potos_audit",
        "ram_only_shm_available": Path("/dev/shm").is_dir(),
        "ephemeral_shm_exists": EPHEMERAL_SHM_PATH.exists(),
        "zero_retention_policy": "RAM_ONLY_DEV_SHM",
        "provenance": PROVENANCE_SIMULATED_OR_PREDEFINED,
        "recommended_kelvin": k,
        "recommended_gamma": list(kelvin_to_rgb_gamma(k)),
        "styles": list(COMMUNICATION_STYLES.keys()),
        "sensors": sensors,
        "hardware_status": {
            "ble_hrs_0x180d": "REQUIRES_HARDWARE_TESTING",
            "serial_ppg_arduino": "READY_IF_DEV_TTY_PRESENT" if sensors["tty_serial"] else "MISSING_HARDWARE",
            "ambient_light_iio": "READY_IF_IIO_LUX_PRESENT" if sensors["iio_devices"] else "MISSING_HARDWARE",
        },
    }


def _run_self_test() -> None:
    osc = PotosKuramotoOscillator(system_bpm=72.0, target_user_bpm=64.0)
    for _ in range(120):
        osc.step(0.05)
    assert 60.0 <= osc.system_bpm <= 67.0, f"Kuramoto failed to converge: {osc.system_bpm}"
    assert osc.phase_coherence01 >= 0.65, f"Kuramoto coherence too low: {osc.phase_coherence01}"

    good = validate_hr_samples([930, 945, 928, 940, 936])
    assert good["accepted"] and good["provenance"] == PROVENANCE_MEASURED_VALIDATED and good["sqi01"] >= MIN_ACCEPT_SQI
    assert good["hrv_rmssd_ms"] is not None

    noisy = validate_hr_samples([420, 1290, 480, 1310])
    assert (not noisy["accepted"]) and noisy["provenance"] == PROVENANCE_MEASURED_LOW_SQI_ABSTAIN and noisy["bpm"] is None

    few = validate_hr_samples([920, 940])
    assert (not few["accepted"]) and few["provenance"] == PROVENANCE_MEASURED_LOW_SQI_ABSTAIN

    r_warm, g_warm, b_warm = kelvin_to_rgb_gamma(2900)
    r_cool, g_cool, b_cool = kelvin_to_rgb_gamma(6500)
    assert r_warm > b_warm and r_warm == 1.0, (r_warm, g_warm, b_warm)
    assert abs(r_cool - 1.0) <= 0.05 and abs(b_cool - 1.0) <= 0.05, (r_cool, g_cool, b_cool)

    d = build_sentia_directive("calm_low_stimulation", PROVENANCE_SIMULATED_OR_PREDEFINED, None)
    assert "BASELINE_ABSTAIN" in d and "Calm / Low-Stim" in d
    audit = build_audit_json()
    assert audit["zero_retention_policy"] == "RAM_ONLY_DEV_SHM"
    print("SENVIA_LINUX_POTOS_HUB_SELF_TEST_OK", json.dumps({
        "converged_bpm": round(osc.system_bpm, 2),
        "coherence": round(osc.phase_coherence01, 3),
        "warm_gamma_2900k": [r_warm, g_warm, b_warm],
        "valid_sqi": good["sqi01"],
        "noisy_rejected": not noisy["accepted"],
    }))


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS Cross-Platform Linux POTOS Biometric Hub")
    ap.add_argument("--audit-json", action="store_true", help="Emit Linux POTOS capability & privacy audit JSON")
    ap.add_argument("--gamma", type=float, default=None, help="Output R:G:B gamma triplet for Kelvin (2200..6500)")
    ap.add_argument("--zeroize", action="store_true", help="Zeroize /dev/shm ephemeral POTOS biometric file")
    ap.add_argument("--self-test", action="store_true", help="Run headless verification tests")
    args = ap.parse_args()

    if args.self_test:
        _run_self_test()
        return
    if args.zeroize:
        ok = zeroize_ephemeral_state()
        try:
            import sys
            if str(Path(__file__).resolve().parent) not in sys.path:
                sys.path.insert(0, str(Path(__file__).resolve().parent))
            import senvia_glyphstream_bus as gs_bus
            gs_bus.emit_event("potos_hub", "ZEROIZE", "RAM-only ephemeral state zeroized", {"ok": ok})
        except Exception:
            pass
        print(json.dumps({"event": "linux_potos_zeroize", "ok": ok, "path": str(EPHEMERAL_SHM_PATH)}))
        return
    if args.gamma is not None:
        r, g, b = kelvin_to_rgb_gamma(args.gamma)
        print(f"{r:.3f}:{g:.3f}:{b:.3f}")
        return
    if args.audit_json:
        print(json.dumps(build_audit_json(), indent=2))
        return
    print(json.dumps(build_audit_json(), indent=2))


if __name__ == "__main__":
    main()
