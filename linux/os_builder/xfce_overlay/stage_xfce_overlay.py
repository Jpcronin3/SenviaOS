#!/usr/bin/env python3
"""
SenviaOS v1.7.8 — Complete XFCE4 Sovereign Desktop Overlay & 7-Theme Stager.
Stages into any Mariner target rootfs (`rpi-arm64`, `x86_64-l64-601`, `x86-lhpup-503`):
  - ALL 7 Official SenviaOS GTK2 (`gtkrc`), GTK3 (`gtk.css`), XFWM4 (`themerc` + XPMs),
    and `xfce4-terminal` themes (`SenviaOS-Canopy`, `SenviaOS-HotPink`, `SenviaOS-DarkRed`,
    `SenviaOS-NaturalGreens`, `SenviaOS-AfterDusk`, `SenviaOS-RetroAmber`, `SenviaOS-RetroGreen`)
  - Full 480p-4K Canopy wallpaper resolution set + themed 1080p wallpapers for all 7 themes
  - Full hicolor icon set (16..256px) + `/usr/share/pixmaps/senvia-os.png`
  - Full XFCE4 per-channel XML configs in BOTH `/etc/xdg/xfce4` and `/root/.config/xfce4`
  - Desktop launchers for ALL modules including Standalone Media Player & 7-Theme Studio (:8104)
"""
import json
import shutil
import stat
import sys
from pathlib import Path

from generate_senvia_xfce_assets import (
    SENVIA_THEMES,
    generate_full_icon_set,
    generate_full_resolution_wallpapers,
    write_xfwm4_xpms,
)


def build_gtk2_rc(t: dict) -> str:
    return f"""# {t['xfce_name']} GTK2 Theme ({t['label']})
gtk-color-scheme = "bg_color:{t['deep']}\\nfg_color:{t['text']}\\nbase_color:{t['bg']}\\ntext_color:{t['text']}\\nselected_bg_color:{t['secondary']}\\nselected_fg_color:{t['accent']}\\ntooltip_bg_color:{t['card_top']}\\ntooltip_fg_color:{t['primary']}"

style "senvia-default" {{
    bg[NORMAL]      = @bg_color
    bg[PRELIGHT]    = "{t['card_top']}"
    bg[ACTIVE]      = "{t['secondary']}"
    bg[SELECTED]    = @selected_bg_color
    bg[INSENSITIVE] = "{t['bg']}"

    fg[NORMAL]      = @fg_color
    fg[PRELIGHT]    = "{t['primary']}"
    fg[ACTIVE]      = "{t['accent']}"
    fg[SELECTED]    = @selected_fg_color
    fg[INSENSITIVE] = "{t['muted']}"

    base[NORMAL]    = @base_color
    base[ACTIVE]    = "{t['card_top']}"
    base[SELECTED]  = @selected_bg_color
    text[NORMAL]    = @text_color
    text[SELECTED]  = @selected_fg_color
    text[ACTIVE]    = "{t['primary']}"
}}

style "senvia-panel" = "senvia-default" {{
    bg[NORMAL]   = "{t['bg']}"
    bg[PRELIGHT] = "{t['card_top']}"
    fg[NORMAL]   = "{t['text']}"
    fg[PRELIGHT] = "{t['primary']}"
}}

class "GtkWidget" style "senvia-default"
widget "*PanelWidget*" style "senvia-panel"
widget "*PanelApplet*" style "senvia-panel"
widget "*XfcePanel*" style "senvia-panel"
"""


def build_gtk3_css(t: dict) -> str:
    return f"""/* {t['xfce_name']} GTK3 Theme ({t['label']}) */
@define-color theme_bg_color {t['deep']};
@define-color theme_fg_color {t['text']};
@define-color theme_base_color {t['bg']};
@define-color theme_text_color {t['text']};
@define-color theme_selected_bg_color {t['secondary']};
@define-color theme_selected_fg_color {t['accent']};
@define-color borders {t['secondary']};

window, dialog, .background {{
    background-color: @theme_bg_color;
    color: @theme_fg_color;
}}

.xfce4-panel {{
    background-color: {t['bg']};
    border-bottom: 1px solid {t['primary']};
    color: {t['text']};
}}

.xfce4-panel button {{
    background: transparent;
    border: 1px solid transparent;
    border-radius: 6px;
    color: {t['text']};
}}

.xfce4-panel button:hover, .xfce4-panel button:checked {{
    background-color: {t['secondary']};
    border-color: {t['primary']};
    color: {t['accent']};
}}

button {{
    background-color: {t['card_top']};
    border: 1px solid {t['secondary']};
    border-radius: 8px;
    color: {t['text']};
    padding: 4px 10px;
}}

button:hover {{
    background-color: {t['secondary']};
    border-color: {t['primary']};
}}

entry, textview, treeview {{
    background-color: {t['bg']};
    color: {t['text']};
    border: 1px solid {t['secondary']};
}}

menu, .menu, popover {{
    background-color: {t['card_bottom']};
    border: 1px solid {t['primary']};
    color: {t['text']};
}}

menuitem:hover {{
    background-color: {t['secondary']};
    color: {t['accent']};
}}
"""


def build_xfwm4_themerc(t: dict) -> str:
    return f"""# {t['xfce_name']} XFWM4 Window Manager Theme
active_text_color={t['primary']}
inactive_text_color={t['muted']}
active_text_shadow_color={t['bg']}
title_shadow_active=true
title_shadow_inactive=false
full_width_title=true
title_horizontal_offset=4
title_vertical_offset_active=0
title_vertical_offset_inactive=0
button_offset=2
button_spacing=2
show_app_icon=true
"""


def build_index_theme(t: dict) -> str:
    return f"""[Desktop Entry]
Type=X-GNOME-Metatheme
Name={t['xfce_name']}
Comment=SenviaOS v1.7.8 {t['label']} XFCE4 Theme (GTK2 + GTK3 + XFWM4)
Encoding=UTF-8

[X-GNOME-Metatheme]
GtkTheme={t['xfce_name']}
MetacityTheme={t['xfce_name']}
IconTheme=Adwaita
CursorTheme=Adwaita
"""


def build_terminal_rc(t: dict) -> str:
    return f"""[Configuration]
ColorForeground={t['text']}
ColorBackground={t['bg']}
ColorCursor={t['primary']}
ColorSelectionBackground={t['secondary']}
ColorPalette={t['deep']};#EF4444;#34D399;{t['accent']};{t['primary']};#E879F9;{t['specular']};{t['text']};{t['muted']};#F87171;#6EE7B7;{t['accent']};{t['specular']};#F0ABFC;{t['primary']};#FFFFFF
FontName=DejaVu Sans Mono 10
MiscMenubarDefault=FALSE
MiscBordersDefault=TRUE
ScrollingLines=4096
"""


XSETTINGS_XML = """<?xml version="1.0" encoding="UTF-8"?>
<channel name="xsettings" version="1.0">
  <property name="Net" type="empty">
    <property name="ThemeName" type="string" value="SenviaOS-Canopy"/>
    <property name="IconThemeName" type="string" value="Adwaita"/>
  </property>
  <property name="Gtk" type="empty">
    <property name="FontName" type="string" value="DejaVu Sans 10"/>
    <property name="MonospaceFontName" type="string" value="DejaVu Sans Mono 10"/>
    <property name="CursorThemeSize" type="int" value="24"/>
  </property>
  <property name="Xft" type="empty">
    <property name="Antialias" type="int" value="1"/>
    <property name="Hinting" type="int" value="1"/>
    <property name="HintStyle" type="string" value="hintslight"/>
  </property>
</channel>
"""

XFWM4_XML = """<?xml version="1.0" encoding="UTF-8"?>
<channel name="xfwm4" version="1.0">
  <property name="general" type="empty">
    <property name="theme" type="string" value="SenviaOS-Canopy"/>
    <property name="title_font" type="string" value="DejaVu Sans Bold 9"/>
    <property name="button_layout" type="string" value="O|HMC"/>
    <property name="use_compositing" type="bool" value="true"/>
    <property name="frame_opacity" type="int" value="96"/>
    <property name="inactive_opacity" type="int" value="94"/>
    <property name="snap_to_border" type="bool" value="true"/>
    <property name="snap_to_windows" type="bool" value="true"/>
    <property name="workspace_count" type="int" value="4"/>
    <property name="workspace_names" type="array">
      <value type="string" value="1: Canopy"/>
      <value type="string" value="2: Sentia AI"/>
      <value type="string" value="3: Media &amp; VDJ"/>
      <value type="string" value="4: Hardware PID"/>
    </property>
  </property>
</channel>
"""

XFCE_DESKTOP_XML = """<?xml version="1.0" encoding="UTF-8"?>
<channel name="xfce4-desktop" version="1.0">
  <property name="backdrop" type="empty">
    <property name="screen0" type="empty">
      <property name="monitor0" type="empty">
        <property name="workspace0" type="empty">
          <property name="color-style" type="int" value="0"/>
          <property name="image-style" type="int" value="5"/>
          <property name="last-image" type="string" value="/usr/share/backgrounds/senvia/senvia_desktop_wallpaper.png"/>
        </property>
      </property>
      <property name="monitorHDMI-1" type="empty">
        <property name="workspace0" type="empty">
          <property name="image-style" type="int" value="5"/>
          <property name="last-image" type="string" value="/usr/share/backgrounds/senvia/senvia_desktop_wallpaper.png"/>
        </property>
      </property>
    </property>
  </property>
  <property name="desktop-icons" type="empty">
    <property name="icon-size" type="uint" value="42"/>
    <property name="file-icons" type="empty">
      <property name="show-home" type="bool" value="true"/>
      <property name="show-filesystem" type="bool" value="true"/>
      <property name="show-removable" type="bool" value="true"/>
    </property>
  </property>
</channel>
"""

XFCE_PANEL_XML = """<?xml version="1.0" encoding="UTF-8"?>
<channel name="xfce4-panel" version="1.0">
  <property name="configver" type="int" value="2"/>
  <property name="panels" type="array">
    <value type="int" value="1"/>
    <value type="int" value="2"/>
    <property name="panel-1" type="empty">
      <property name="position" type="string" value="p=6;x=0;y=0"/>
      <property name="length" type="uint" value="100"/>
      <property name="position-locked" type="bool" value="true"/>
      <property name="size" type="uint" value="30"/>
      <property name="plugin-ids" type="array">
        <value type="int" value="1"/>
        <value type="int" value="2"/>
        <value type="int" value="3"/>
        <value type="int" value="4"/>
        <value type="int" value="5"/>
        <value type="int" value="6"/>
        <value type="int" value="7"/>
      </property>
    </property>
    <property name="panel-2" type="empty">
      <property name="position" type="string" value="p=10;x=0;y=0"/>
      <property name="length" type="uint" value="1"/>
      <property name="position-locked" type="bool" value="true"/>
      <property name="size" type="uint" value="44"/>
      <property name="autohide-behavior" type="uint" value="1"/>
      <property name="plugin-ids" type="array">
        <value type="int" value="10"/>
        <value type="int" value="11"/>
        <value type="int" value="12"/>
        <value type="int" value="13"/>
        <value type="int" value="14"/>
        <value type="int" value="15"/>
        <value type="int" value="16"/>
        <value type="int" value="17"/>
      </property>
    </property>
  </property>
  <property name="plugins" type="empty">
    <property name="plugin-1" type="string" value="applicationsmenu">
      <property name="button-title" type="string" value="✦ SenviaOS"/>
      <property name="button-icon" type="string" value="/usr/share/pixmaps/senvia-os.png"/>
      <property name="show-button-title" type="bool" value="true"/>
    </property>
    <property name="plugin-2" type="string" value="tasklist"/>
    <property name="plugin-3" type="string" value="separator">
      <property name="expand" type="bool" value="true"/>
      <property name="style" type="uint" value="0"/>
    </property>
    <property name="plugin-4" type="string" value="pager"/>
    <property name="plugin-5" type="string" value="systray"/>
    <property name="plugin-6" type="string" value="clock">
      <property name="digital-format" type="string" value="%a %b %d  %H:%M"/>
    </property>
    <property name="plugin-7" type="string" value="actions"/>
    <property name="plugin-10" type="string" value="launcher">
      <property name="items" type="array"><value type="string" value="senvia-desktop.desktop"/></property>
    </property>
    <property name="plugin-11" type="string" value="launcher">
      <property name="items" type="array"><value type="string" value="senvia-sentia-brain.desktop"/></property>
    </property>
    <property name="plugin-12" type="string" value="launcher">
      <property name="items" type="array"><value type="string" value="senvia-rpi-pid.desktop"/></property>
    </property>
    <property name="plugin-13" type="string" value="launcher">
      <property name="items" type="array"><value type="string" value="senvia-grove-console.desktop"/></property>
    </property>
    <property name="plugin-14" type="string" value="launcher">
      <property name="items" type="array"><value type="string" value="senvia-media-player.desktop"/></property>
    </property>
    <property name="plugin-15" type="string" value="launcher">
      <property name="items" type="array"><value type="string" value="senvia-vdj-audio.desktop"/></property>
    </property>
    <property name="plugin-16" type="string" value="launcher">
      <property name="items" type="array"><value type="string" value="senvia-simulators.desktop"/></property>
    </property>
    <property name="plugin-17" type="string" value="launcher">
      <property name="items" type="array"><value type="string" value="senvia-terminal.desktop"/></property>
    </property>
  </property>
</channel>
"""

XFCE_SESSION_XML = """<?xml version="1.0" encoding="UTF-8"?>
<channel name="xfce4-session" version="1.0">
  <property name="general" type="empty">
    <property name="FailsafeSessionName" type="string" value="Failsafe"/>
    <property name="SaveOnExit" type="bool" value="false"/>
  </property>
  <property name="sessions" type="empty">
    <property name="Failsafe" type="empty">
      <property name="IsFailsafe" type="bool" value="true"/>
      <property name="Count" type="int" value="4"/>
      <property name="Client0_Command" type="array"><value type="string" value="xfwm4"/></property>
      <property name="Client1_Command" type="array"><value type="string" value="xfsettingsd"/></property>
      <property name="Client2_Command" type="array"><value type="string" value="xfce4-panel"/></property>
      <property name="Client3_Command" type="array"><value type="string" value="xfdesktop"/></property>
    </property>
  </property>
</channel>
"""

DESKTOP_ENTRIES = {
    "senvia-hud.desktop": (
        "SenviaOS Canopy HUD",
        "Live XFCE Home Tile HUD, Healthy Heart, Theme Switcher & App Launcher",
        "senvia-xfce-ctl launch hud",
        "/usr/share/pixmaps/senvia-os.png",
        "System;Utility;",
        False,
    ),
    "senvia-desktop.desktop": (
        "SenviaOS Sovereign Hub",
        "SenviaOS Mariner Telemetry, Healthy Heart, SFS Manager & Local AI Hub",
        "senvia-xfce-ctl launch hub",
        "/usr/share/pixmaps/senvia-os.png",
        "System;Utility;",
        False,
    ),
    "senvia-sentia-brain.desktop": (
        "Sentia AI Brain Console",
        "Local Offline Sentia LLM & Situational Mind Console",
        "senvia-xfce-ctl launch sentia",
        "/usr/share/pixmaps/senvia-os.png",
        "Development;Utility;",
        False,
    ),
    "senvia-rpi-pid.desktop": (
        "RPi PID / Servo / Motor Studio",
        "Real-Time C11 100Hz PID, PCA9685 Servo & H-Bridge Motor Studio (:8095)",
        "senvia-xfce-ctl launch pid",
        "/usr/share/pixmaps/senvia-os.png",
        "System;Engineering;",
        False,
    ),
    "senvia-grove-console.desktop": (
        "Sanctuary Grove 3D & Braille OBJ",
        "12-Level Quadrivium 3D Orbit, Wavefront OBJ Exporter & Braille Viewer (:8097)",
        "senvia-xfce-ctl launch grove",
        "/usr/share/pixmaps/senvia-os.png",
        "Science;Education;",
        False,
    ),
    "senvia-media-player.desktop": (
        "Senvia Media Player & Themes",
        "Audio/Video Player, Live DSP Equation Visualizer & 7-Theme Studio (:8104)",
        "senvia-xfce-ctl launch media",
        "/usr/share/pixmaps/senvia-os.png",
        "AudioVideo;Player;Settings;",
        False,
    ),
    "senvia-themes.desktop": (
        "SenviaOS 7-Theme Switcher",
        "Switch Canopy Cyan, Hot Pink, Dark Red, Natural Greens, After Dusk & Retro CRT",
        "senvia-xfce-ctl launch themes",
        "/usr/share/pixmaps/senvia-os.png",
        "Settings;DesktopSettings;",
        False,
    ),
    "senvia-vdj-audio.desktop": (
        "Senvia VDJ & Synth Studio",
        "Dual-Deck VDJ, Split L/R 16-Bar Sample Loop & Independent-Rate Synth (:8098)",
        "senvia-xfce-ctl launch vdj",
        "/usr/share/pixmaps/senvia-os.png",
        "AudioVideo;Audio;",
        False,
    ),
    "senvia-sfs-manager.desktop": (
        "Mariner SFS Layer Manager",
        "Inspect & Load/Unload Lighthouse Mariner SquashFS (.sfs) Modules",
        "senvia-xfce-ctl launch sfs",
        "/usr/share/pixmaps/senvia-os.png",
        "System;Settings;",
        True,
    ),
    "senvia-simulators.desktop": (
        "SenviaOS Multi-Simulator Suite",
        "Track Car, MechWarrior, Flight/Orbital & Salish Reef Boating (:8100)",
        "senvia-xfce-ctl launch sims",
        "/usr/share/pixmaps/senvia-os.png",
        "Game;Simulation;",
        False,
    ),
    "senvia-obd-can.desktop": (
        "OBD-II & SocketCAN Diagnostics",
        "Bluetooth ELM327, USB OBD & SocketCAN Vehicle Telemetry (:8101)",
        "senvia-xfce-ctl launch obd",
        "/usr/share/pixmaps/senvia-os.png",
        "System;HardwareSettings;",
        False,
    ),
    "senvia-guard.desktop": (
        "SenviaGuard Network Firewall",
        "Fail-Closed Policy Evaluator & Linux Socket Audit Console (:8102)",
        "senvia-xfce-ctl launch guard",
        "/usr/share/pixmaps/senvia-os.png",
        "System;Security;",
        False,
    ),
    "senvia-cluster-mesh.desktop": (
        "SenviaOS Compute Cluster Mesh",
        "Link RPi, Mac mini, L64, i686 & Android Nodes Over Private LAN (:8105)",
        "senvia-xfce-ctl launch cluster",
        "/usr/share/pixmaps/senvia-os.png",
        "System;Network;",
        False,
    ),
    "senvia-files-cad.desktop": (
        "Files, Photo-to-OBJ & SI Physics",
        "Workspace Files, Photo-to-OBJ Relief Converter & Rigid-Body Bench (:8103)",
        "senvia-xfce-ctl launch files",
        "/usr/share/pixmaps/senvia-os.png",
        "Utility;Graphics;",
        False,
    ),
    "senvia-display.desktop": (
        "Display Resolution & HiDPI (480p-4K)",
        "Switch 480p Touch, 720p, 1080p, 1440p & 4K Profiles + Rotation",
        "senvia-xfce-ctl launch display",
        "/usr/share/pixmaps/senvia-os.png",
        "Settings;HardwareSettings;",
        True,
    ),
    "senvia-lock.desktop": (
        "Lock SenviaOS Desktop",
        "Fullscreen Sovereign Canopy Lock Screen with Pulsing Braille Heart",
        "senvia-xfce-ctl launch lock",
        "/usr/share/pixmaps/senvia-os.png",
        "System;Utility;",
        False,
    ),
    "senvia-terminal.desktop": (
        "SenviaOS Terminal",
        "SenviaOS Canopy Dark Terminal Shell",
        "senvia-xfce-ctl launch terminal",
        "utilities-terminal",
        "System;TerminalEmulator;",
        False,
    ),
}

AUTOSTART_DESKTOP = """[Desktop Entry]
Type=Application
Encoding=UTF-8
Version=1.0
Name=SenviaOS Sovereign XFCE Services
Comment=Starts SenviaOS Services (:8095..:8104) and enforces active SenviaOS XFCE theme
Exec=/usr/local/bin/senvia-xfce-ctl boot-autostart
OnlyShowIn=XFCE;
RunHook=0
StartupNotify=false
Terminal=false
Hidden=false
"""


def write_text(path: Path, content: str, executable: bool = False) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    if executable:
        mode = path.stat().st_mode
        path.chmod(mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)


def stage_xfce_overlay(stage: Path, rpi_dir: Path) -> None:
    # 1) Generate full 480p-4K Canopy wallpapers + 1080p wallpapers for all 7 themes + full hicolor icons
    generate_full_resolution_wallpapers(stage / "usr/share/backgrounds/senvia")
    generate_full_icon_set(stage)

    # 2) Stage ALL 7 Official SenviaOS Themes (GTK2 + GTK3 + XFWM4 + terminalrc + JSON)
    for theme in SENVIA_THEMES:
        theme_root = stage / "usr/share/themes" / theme["xfce_name"]
        write_xfwm4_xpms(theme_root / "xfwm4", theme)
        write_text(theme_root / "index.theme", build_index_theme(theme))
        write_text(theme_root / "gtk-2.0/gtkrc", build_gtk2_rc(theme))
        write_text(theme_root / "gtk-3.0/gtk.css", build_gtk3_css(theme))
        write_text(theme_root / "xfwm4/themerc", build_xfwm4_themerc(theme))
        write_text(stage / f"etc/senvia/themes/{theme['id']}.json", json.dumps(theme, indent=2) + "\n")
        write_text(stage / f"etc/senvia/themes/terminalrc.{theme['id']}", build_terminal_rc(theme))

    write_text(stage / "etc/senvia/active_theme", "canopy_cyan\n")

    # 3) Write XFCE4 per-channel XMLs into BOTH system defaults (/etc/xdg) AND Puppy/Mariner /root/.config
    xml_channels = {
        "xsettings.xml": XSETTINGS_XML,
        "xfwm4.xml": XFWM4_XML,
        "xfce4-desktop.xml": XFCE_DESKTOP_XML,
        "xfce4-panel.xml": XFCE_PANEL_XML,
        "xfce4-session.xml": XFCE_SESSION_XML,
    }
    for base_cfg in (
        stage / "etc/xdg/xfce4/xfconf/xfce-perchannel-xml",
        stage / "root/.config/xfce4/xfconf/xfce-perchannel-xml",
    ):
        for fname, xml_body in xml_channels.items():
            write_text(base_cfg / fname, xml_body)

    # 4) Default Canopy xfce4-terminal config
    default_term = build_terminal_rc(SENVIA_THEMES[0])
    for term_cfg in (
        stage / "etc/xdg/xfce4/terminal/terminalrc",
        stage / "root/.config/xfce4/terminal/terminalrc",
    ):
        write_text(term_cfg, default_term)

    # 5) Install .desktop files in /usr/share/applications AND key shortcuts on /root/Desktop
    apps_dir = stage / "usr/share/applications"
    desk_dir = stage / "root/Desktop"
    panel_launch_dir = stage / "root/.config/xfce4/panel"
    desktop_pins = {
        "senvia-hud.desktop",
        "senvia-desktop.desktop",
        "senvia-sentia-brain.desktop",
        "senvia-grove-console.desktop",
        "senvia-media-player.desktop",
        "senvia-themes.desktop",
        "senvia-vdj-audio.desktop",
        "senvia-simulators.desktop",
        "senvia-rpi-pid.desktop",
        "senvia-files-cad.desktop",
        "senvia-guard.desktop",
        "senvia-sfs-manager.desktop",
    }
    for fname, (name, comment, exec_cmd, icon, cats, term) in DESKTOP_ENTRIES.items():
        body = (
            "[Desktop Entry]\n"
            "Version=1.0\n"
            "Encoding=UTF-8\n"
            "Type=Application\n"
            f"Name={name}\n"
            f"Comment={comment}\n"
            f"Exec={exec_cmd}\n"
            f"Icon={icon}\n"
            f"Categories={cats}\n"
            f"Terminal={'true' if term else 'false'}\n"
            "StartupNotify=true\n"
        )
        write_text(apps_dir / fname, body)
        if fname in desktop_pins:
            write_text(desk_dir / fname, body, executable=True)

    dock_map = {
        "launcher-10": "senvia-desktop.desktop",
        "launcher-11": "senvia-sentia-brain.desktop",
        "launcher-12": "senvia-rpi-pid.desktop",
        "launcher-13": "senvia-grove-console.desktop",
        "launcher-14": "senvia-media-player.desktop",
        "launcher-15": "senvia-vdj-audio.desktop",
        "launcher-16": "senvia-simulators.desktop",
        "launcher-17": "senvia-terminal.desktop",
    }
    for ldir, dname in dock_map.items():
        dst = panel_launch_dir / ldir / dname
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(apps_dir / dname, dst)

    # 6) Window manager default (startxfce4) + XFCE autostart + senvia-xfce-ctl controller
    write_text(stage / "etc/windowmanager", "startxfce4\n")
    write_text(stage / "etc/senvia/desktop_environment", "xfce4\n")
    write_text(stage / "etc/xdg/autostart/senvia-os-desktop.desktop", AUTOSTART_DESKTOP)

    ctl_src = rpi_dir / "bin/senvia-xfce-ctl"
    ctl_dst = stage / "usr/local/senvia-os/bin/senvia-xfce-ctl"
    ctl_dst.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(ctl_src, ctl_dst)
    ctl_dst.chmod(0o755)
    link_dst = stage / "usr/local/bin/senvia-xfce-ctl"
    link_dst.parent.mkdir(parents=True, exist_ok=True)
    if link_dst.exists() or link_dst.is_symlink():
        link_dst.unlink()
    link_dst.symlink_to("/usr/local/senvia-os/bin/senvia-xfce-ctl")


def main() -> None:
    if len(sys.argv) < 2:
        print("Usage: stage_xfce_overlay.py <stage_dir>", file=sys.stderr)
        sys.exit(1)
    stage_dir = Path(sys.argv[1]).resolve()
    rpi_dir = Path(__file__).resolve().parents[2]
    stage_xfce_overlay(stage_dir, rpi_dir)
    print(f"[XFCE] Staged 7-Theme SenviaOS XFCE4 Overlay + Media Player -> {stage_dir}")


if __name__ == "__main__":
    main()
