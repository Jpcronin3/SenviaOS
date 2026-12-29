#!/usr/bin/env python3
"""
SenviaOS v1.8.4 — Native XFCE4 Live Home Tile HUD, Launcher & Sovereign Lock Overlay.
Features:
  - Consolidated Environmental + User State Tile with pulsing Braille Healthy Heart,
    real-calendar Sanctuary season, multi-core CPU/RAM/thermal readout & clickable User State.
  - One-click XFCE launch grid for Sovereign Hub (:8096), Sentia Brain, Sanctuary Grove 3D/OBJ (:8097),
    Desktop VDJ/MIDI Studio (:8098), RPi PID Studio (:8095), Mariner SFS Manager & Terminal.
  - Fullscreen dark-canopy Lock Screen overlay (`--lock`) with live clock & pulsing Braille Heart.
  - Graceful ANSI terminal fallback when Tkinter / X11 DISPLAY is unavailable.
"""
from __future__ import annotations

import argparse
import datetime
import json
import os
import subprocess
import sys
import time
from pathlib import Path

ROOT_DIR = Path(__file__).resolve().parent
if str(ROOT_DIR) not in sys.path:
    sys.path.insert(0, str(ROOT_DIR))

import senvia_os_shell as os_shell
import potos_biometric_hub as potos_hub

USER_STATES = ("ACTIVE", "FOCUSED", "RESTING", "MEDIA", "FIELD_OPS")
_HUD_OSCILLATOR = potos_hub.PotosKuramotoOscillator(system_bpm=72.0, target_user_bpm=potos_hub.HONEST_BASELINE_BPM)

THEMES = {
    "canopy_cyan": {"bg": "#041016", "card": "#081C24", "btn": "#092029", "border": "#14B8A6", "primary": "#22D3EE", "accent": "#FEF08A", "text": "#E2F8FB"},
    "hot_pink": {"bg": "#0D030A", "card": "#180612", "btn": "#2B0B20", "border": "#8A1450", "primary": "#FF2E93", "accent": "#FF9CEE", "text": "#FFF0F7"},
    "dark_red_duo": {"bg": "#0B0204", "card": "#170508", "btn": "#2A080E", "border": "#5C0A16", "primary": "#C41E3A", "accent": "#E35368", "text": "#FAE8EB"},
    "natural_greens": {"bg": "#040B06", "card": "#09160D", "btn": "#102617", "border": "#265336", "primary": "#68B684", "accent": "#B7D39C", "text": "#ECF6EE"},
    "after_dusk": {"bg": "#1B1F24", "card": "#242A30", "btn": "#2E353D", "border": "#434E58", "primary": "#94B4AC", "accent": "#E8CA78", "text": "#E6ECEF"},
    "retro_amber_crt": {"bg": "#030200", "card": "#0D0700", "btn": "#1A0E02", "border": "#7A3E00", "primary": "#FF8C00", "accent": "#FFB000", "text": "#FFE0A3"},
    "retro_green_crt": {"bg": "#010401", "card": "#031004", "btn": "#071F0A", "border": "#116618", "primary": "#33FF33", "accent": "#66FF66", "text": "#CCFFCC"},
    "cognitive_hex_gold": {"bg": "#050C12", "card": "#0A1620", "btn": "#0D2230", "border": "#1B4D5C", "primary": "#29E3F5", "accent": "#F0B849", "text": "#E6F8FC"},
    "biolum_emerald": {"bg": "#02130D", "card": "#052117", "btn": "#0A2E21", "border": "#0F5138", "primary": "#1ED796", "accent": "#6EE7B7", "text": "#E6FFF5"},
    "parchment_amber": {"bg": "#140D05", "card": "#211609", "btn": "#2E1F0D", "border": "#6B4E1B", "primary": "#E5B54F", "accent": "#F59E0B", "text": "#FAF0D7"},
    "alpheu_indigo": {"bg": "#060D1A", "card": "#0C182E", "btn": "#11223E", "border": "#1E3A5F", "primary": "#38BDF8", "accent": "#F59E0B", "text": "#F0F9FF"},
}


def calendar_sanctuary_season(day_of_year: int | None = None) -> str:
    doy = day_of_year if day_of_year is not None else datetime.datetime.now().timetuple().tm_yday
    if doy < 80 or doy >= 355:
        return "Winter Solstice / Deep Dormancy"
    if doy < 172:
        return "Vernal Equinox / Spring Budding"
    if doy < 266:
        return "Summer Canopy / Full Foliage"
    return "Autumn Equinox / Golden Senescence"


def build_hud_state(user_state: str = "ACTIVE") -> dict:
    snap = os_shell.collect_system_snapshot(8095)
    now = datetime.datetime.now()
    st = user_state if user_state in USER_STATES else "ACTIVE"
    _HUD_OSCILLATOR.step(0.12)
    is_night = now.hour >= 22 or now.hour <= 5
    kelvin = potos_hub.evaluate_light_kelvin(_HUD_OSCILLATOR.system_bpm, st, is_night)
    heart_scale = 0.94 + 0.14 * _HUD_OSCILLATOR.systole_pulse01
    return {
        "version": os_shell.SENVIA_VERSION,
        "time_str": now.strftime("%H:%M:%S"),
        "date_str": now.strftime("%A, %b %d"),
        "season": calendar_sanctuary_season(now.timetuple().tm_yday),
        "user_state": st,
        "heart_braille": os_shell.render_braille_heart(14, 7, heart_scale),
        "potos_provenance": potos_hub.PROVENANCE_SIMULATED_OR_PREDEFINED,
        "potos_bpm": round(_HUD_OSCILLATOR.system_bpm, 1),
        "potos_coherence": round(_HUD_OSCILLATOR.phase_coherence01, 2),
        "potos_kelvin": kelvin,
        "cpu_core_count": len(snap["cpu_cores"]),
        "thermal_c": snap["thermal_c"],
        "memory": snap["memory"],
        "disk_root_gb": snap["disk_root_gb"],
        "sfs_count": len(snap["sfs_layers"]),
        "target_id": snap["profile"]["target_id"],
        "mariner_base": snap["profile"]["mariner_base"],
    }


def launch_xfce_app(app_key: str) -> None:
    ctl = Path("/usr/local/bin/senvia-xfce-ctl")
    if not ctl.is_file():
        ctl = ROOT_DIR / "bin" / "senvia-xfce-ctl"
    subprocess.Popen(["sh", str(ctl), "launch", app_key], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def run_tk_lock_screen() -> None:
    import tkinter as tk

    root = tk.Tk()
    root.title("SenviaOS Sovereign Lock Screen")
    root.configure(bg="#02080B")
    root.attributes("-fullscreen", True)

    frame = tk.Frame(root, bg="#02080B")
    frame.place(relx=0.5, rely=0.5, anchor="center")

    badge = tk.Label(
        frame,
        text="🛡 SENVIA OS v1.8.4 // MARINER SOVEREIGN LOCK SCREEN",
        fg="#22D3EE",
        bg="#02080B",
        font=("DejaVu Sans Mono", 11, "bold"),
    )
    badge.pack(pady=(0, 12))

    clock_lbl = tk.Label(frame, text="", fg="#F8FAFC", bg="#02080B", font=("DejaVu Sans Mono", 54, "bold"))
    clock_lbl.pack()

    meta_lbl = tk.Label(frame, text="", fg="#BAE6FD", bg="#02080B", font=("DejaVu Sans Mono", 12))
    meta_lbl.pack(pady=(4, 16))

    heart_lbl = tk.Label(frame, text="", fg="#34D399", bg="#02080B", font=("DejaVu Sans Mono", 11), justify="center")
    heart_lbl.pack(pady=(0, 20))

    unlock_btn = tk.Button(
        frame,
        text="🔓 Unlock SenviaOS XFCE Desktop",
        command=root.destroy,
        bg="#0E3540",
        fg="#FEF08A",
        activebackground="#164E63",
        activeforeground="#FFFFFF",
        relief="flat",
        padx=22,
        pady=10,
        font=("DejaVu Sans Mono", 12, "bold"),
    )
    unlock_btn.pack()
    root.bind("<Escape>", lambda _e: root.destroy())

    phase = [0]

    def tick() -> None:
        now = datetime.datetime.now()
        pulse = _HUD_OSCILLATOR.step(0.18)
        scale = 0.94 + 0.14 * pulse
        clock_lbl.config(text=now.strftime("%H:%M"))
        meta_lbl.config(
            text=(
                f"{now.strftime('%A, %b %d')}  •  {calendar_sanctuary_season()}  •  "
                f"{_HUD_OSCILLATOR.system_bpm:.0f} BPM ({potos_hub.PROVENANCE_SIMULATED_OR_PREDEFINED})"
            )
        )
        heart_lbl.config(text=os_shell.render_braille_heart(16, 8, scale))
        root.after(180, tick)

    tick()
    root.mainloop()


def run_tk_hud(theme_id: str = "canopy_cyan") -> None:
    import tkinter as tk

    pal = THEMES.get(theme_id, THEMES["canopy_cyan"])
    root = tk.Tk()
    root.title(f"SenviaOS v1.8.4 // Sovereign Canopy HUD [{theme_id}]")
    root.configure(bg=pal["bg"])
    root.geometry("460x600")

    state_idx = [0]
    pulse_tick = [0]

    hdr = tk.Label(
        root,
        text="✦ SENVIA OS v1.8.4 // MARINER XFCE HUD",
        fg=pal["primary"],
        bg=pal["bg"],
        font=("DejaVu Sans Mono", 12, "bold"),
    )
    hdr.pack(pady=(12, 6))

    tile = tk.Frame(root, bg=pal["card"], highlightbackground=pal["border"], highlightthickness=1, padx=12, pady=10)
    tile.pack(fill="x", padx=14, pady=6)

    heart_lbl = tk.Label(tile, text="", fg=pal["primary"], bg=pal["card"], font=("DejaVu Sans Mono", 9), justify="center")
    heart_lbl.pack()

    env_lbl = tk.Label(tile, text="", fg=pal["text"], bg=pal["card"], font=("DejaVu Sans Mono", 9), justify="left")
    env_lbl.pack(fill="x", pady=(6, 4))

    def cycle_user_state() -> None:
        state_idx[0] = (state_idx[0] + 1) % len(USER_STATES)
        refresh_tile()

    state_btn = tk.Button(
        tile,
        text="User State: ACTIVE (Tap to Cycle)",
        command=cycle_user_state,
        bg=pal["btn"],
        fg=pal["accent"],
        relief="flat",
        font=("DejaVu Sans Mono", 9, "bold"),
        pady=5,
    )
    state_btn.pack(fill="x", pady=(4, 0))

    grid = tk.Frame(root, bg=pal["bg"])
    grid.pack(fill="both", expand=True, padx=14, pady=10)

    apps = [
        ("✦ Sovereign Hub (:8096)", "hub", "#22D3EE"),
        ("🎵 Media Player & 7 Themes (:8104)", "media", "#67E8F9"),
        ("🧠 Sentia Local Brain (:8099)", "sentia", "#38BDF8"),
        ("🌿 Grove 3D & Braille OBJ (:8097)", "grove", "#34D399"),
        ("🎛 VDJ & MIDI Studio (:8098)", "vdj", "#E879F9"),
        ("🤖 RPi PID / Servo / Motor (:8095)", "pid", "#FACC15"),
        ("📦 Mariner SFS Layer Manager", "sfs", "#FB923C"),
        ("⌨ SenviaOS Dark Terminal", "terminal", "#94A3B8"),
    ]
    for i, (label, key, fg) in enumerate(apps):
        btn = tk.Button(
            grid,
            text=label,
            command=lambda k=key: launch_xfce_app(k),
            bg="#092029",
            fg=fg,
            activebackground="#133A46",
            activeforeground="#FFFFFF",
            relief="flat",
            anchor="w",
            padx=12,
            pady=8,
            font=("DejaVu Sans Mono", 10, "bold"),
        )
        btn.pack(fill="x", pady=3)

    lock_btn = tk.Button(
        root,
        text="🔒 Lock SenviaOS Desktop",
        command=run_tk_lock_screen,
        bg="#3B1220",
        fg="#FECACA",
        relief="flat",
        pady=8,
        font=("DejaVu Sans Mono", 10, "bold"),
    )
    lock_btn.pack(fill="x", padx=14, pady=(0, 12))

    def refresh_tile() -> None:
        st = USER_STATES[state_idx[0]]
        hud = build_hud_state(st)
        pulse = _HUD_OSCILLATOR.step(0.20)
        sc = 0.94 + 0.12 * pulse
        heart_lbl.config(text=os_shell.render_braille_heart(14, 7, sc))
        mem = hud["memory"]
        th = f"{hud['thermal_c']}°C" if hud["thermal_c"] is not None else "n/a"
        env_lbl.config(
            text=(
                f"{hud['date_str']}  {hud['time_str']}  •  {hud['season']}\n"
                f"Target: {hud['target_id']}  •  Cores: {hud['cpu_core_count']}  •  Temp: {th}\n"
                f"POTOS: {hud['potos_bpm']:.0f} BPM • {hud['potos_kelvin']}K • {hud['potos_provenance']}\n"
                f"RAM: {mem['used_mb']}/{mem['total_mb']} MB  •  Disk Free: {hud['disk_root_gb']['free']} GB  •  SFS: {hud['sfs_count']}"
            )
        )
        state_btn.config(text=f"✦ User State: {st}  (Click to Cycle)")
        root.after(2000, refresh_tile)

    refresh_tile()
    root.mainloop()


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS XFCE4 Live Home Tile HUD & Lock Overlay")
    ap.add_argument("--lock", action="store_true", help="Launch fullscreen SenviaOS Lock Screen overlay")
    ap.add_argument("--self-test", action="store_true", help="Run headless HUD & season verification")
    ap.add_argument("--cli", action="store_true", help="Print ANSI terminal HUD snapshot")
    ap.add_argument("--theme", default="canopy_cyan", choices=sorted(THEMES.keys()), help="Select desktop HUD theme preset")
    args = ap.parse_args()

    if args.self_test:
        hud = build_hud_state("FOCUSED")
        assert hud["version"] == os_shell.SENVIA_VERSION
        assert hud["user_state"] == "FOCUSED"
        assert hud["cpu_core_count"] >= 1
        assert len(hud["heart_braille"]) > 40
        assert "Winter" in calendar_sanctuary_season(15)
        assert "Spring" in calendar_sanctuary_season(110)
        assert "Summer" in calendar_sanctuary_season(200)
        assert "Autumn" in calendar_sanctuary_season(300)
        assert hud["potos_provenance"] == potos_hub.PROVENANCE_SIMULATED_OR_PREDEFINED
        assert 2200 <= hud["potos_kelvin"] <= 6500
        for tk_id in ("cognitive_hex_gold", "biolum_emerald", "parchment_amber", "alpheu_indigo"):
            assert tk_id in THEMES and THEMES[tk_id]["primary"].startswith("#")
        print("SENVIA_XFCE_HUD_SELF_TEST_OK", json.dumps({"target": hud["target_id"], "season": hud["season"], "kelvin": hud["potos_kelvin"], "theme": args.theme, "theme_count": len(THEMES)}))
        return

    if args.cli or not os.environ.get("DISPLAY"):
        hud = build_hud_state("ACTIVE")
        print(hud["heart_braille"])
        print(f"SenviaOS v{hud['version']} [{hud['target_id']}] • {hud['date_str']} {hud['time_str']} • {hud['season']} • theme={args.theme}")
        print(f"Cores: {hud['cpu_core_count']} | RAM: {hud['memory']['used_mb']}/{hud['memory']['total_mb']} MB | SFS Layers: {hud['sfs_count']}")
        return

    try:
        if args.lock:
            run_tk_lock_screen()
        else:
            run_tk_hud(args.theme)
    except Exception as exc:
        print(f"[SenviaHUD] GUI fallback ({exc}):", file=sys.stderr)
        hud = build_hud_state("ACTIVE")
        print(hud["heart_braille"])
        print(json.dumps({k: v for k, v in hud.items() if k != "heart_braille"}, indent=2))


if __name__ == "__main__":
    main()
