#!/usr/bin/env python3
"""
SenviaOS v1.8.3 — Standalone Media Player (Audio/Video + DSP Equation Visualizer) & 7-Theme Studio (:8104).
Zero third-party Python dependencies; runs natively on Raspberry Pi ARM64, Lighthouse 64 6.01 & 5.03!

Features (full parity with SenviaAudioPlayer.kt & SenviaUiChrome.kt):
  - Audio & Video playback (mp3, wav, flac, ogg, m4a, mp4, webm, mkv) with HTTP Range streaming
    for smooth seeking + local folder scanner + drag/drop file loader + offline demo WAV.
  - Transport: Play/Pause, Prev/Next, -10s/+10s Seek, Speed cycle (0.75x..2.0x), Shuffle,
    Repeat (OFF / ALL / ONE), Fullscreen Video, and Queue Inspector.
  - Real-time 16-Band Spectrum Analyzer + Live Mathematical DSP Equation Visualizer y(x, t)
    with all 5 SenviaOS presets + custom equation editor.
  - Built-in Systemwide 7-Theme Studio (Canopy Cyan, Hot Pink, Dark Red Duo, Natural Greens,
    After Dusk, Retro Amber CRT, Retro Green CRT) wired live to senvia-theme-ctl & XFCE4!
"""
import argparse
import io
import json
import math
import mimetypes
import os
import struct
import subprocess
import urllib.parse
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SENVIA_VERSION = "1.8.3"

SENVIA_THEMES = (
    {
        "id": "canopy_cyan",
        "xfce_name": "SenviaOS-Canopy",
        "label": "Canopy Cyan (Default)",
        "bg": "#030B0E",
        "deep": "#071417",
        "card_top": "#0D2227",
        "card_bottom": "#061215",
        "primary": "#63D5D8",
        "specular": "#A7EAF2",
        "secondary": "#1F5E66",
        "accent": "#D9C598",
        "muted": "#486C72",
        "text": "#E4F9FA",
        "retro_crt": False,
    },
    {
        "id": "hot_pink",
        "xfce_name": "SenviaOS-HotPink",
        "label": "Hot Pink",
        "bg": "#0D030A",
        "deep": "#180612",
        "card_top": "#2B0B20",
        "card_bottom": "#14050E",
        "primary": "#FF2E93",
        "specular": "#FF85C2",
        "secondary": "#8A1450",
        "accent": "#FF9CEE",
        "muted": "#9E527B",
        "text": "#FFF0F7",
        "retro_crt": False,
    },
    {
        "id": "dark_red_duo",
        "xfce_name": "SenviaOS-DarkRed",
        "label": "Dark Red Duo (Crimson & Oxblood)",
        "bg": "#0B0204",
        "deep": "#170508",
        "card_top": "#2A080E",
        "card_bottom": "#150307",
        "primary": "#C41E3A",
        "specular": "#E35368",
        "secondary": "#5C0A16",
        "accent": "#8B1A2B",
        "muted": "#7E3B45",
        "text": "#FAE8EB",
        "retro_crt": False,
    },
    {
        "id": "natural_greens",
        "xfce_name": "SenviaOS-NaturalGreens",
        "label": "Natural Greens (Forest & Sage)",
        "bg": "#040B06",
        "deep": "#09160D",
        "card_top": "#102617",
        "card_bottom": "#07130B",
        "primary": "#68B684",
        "specular": "#A8DEC0",
        "secondary": "#265336",
        "accent": "#B7D39C",
        "muted": "#567A61",
        "text": "#ECF6EE",
        "retro_crt": False,
    },
    {
        "id": "after_dusk",
        "xfce_name": "SenviaOS-AfterDusk",
        "label": "After Dusk (Twilight Grey & Fireflies)",
        "bg": "#1B1F24",
        "deep": "#242A30",
        "card_top": "#2E353D",
        "card_bottom": "#1E2329",
        "primary": "#94B4AC",
        "specular": "#C5DBD5",
        "secondary": "#434E58",
        "accent": "#E8CA78",
        "muted": "#8896A0",
        "text": "#E6ECEF",
        "retro_crt": False,
    },
    {
        "id": "retro_amber_crt",
        "xfce_name": "SenviaOS-RetroAmber",
        "label": "Retro Amber CRT (Orange & Black)",
        "bg": "#030200",
        "deep": "#0D0700",
        "card_top": "#1A0E02",
        "card_bottom": "#090400",
        "primary": "#FF8C00",
        "specular": "#FFD07B",
        "secondary": "#7A3E00",
        "accent": "#FFB000",
        "muted": "#9A5B1A",
        "text": "#FFE0A3",
        "retro_crt": True,
    },
    {
        "id": "retro_green_crt",
        "xfce_name": "SenviaOS-RetroGreen",
        "label": "Retro Green CRT (Phosphor & Black)",
        "bg": "#010401",
        "deep": "#031004",
        "card_top": "#071F0A",
        "card_bottom": "#020B03",
        "primary": "#33FF33",
        "specular": "#99FF99",
        "secondary": "#116618",
        "accent": "#66FF66",
        "muted": "#259632",
        "text": "#CCFFCC",
        "retro_crt": True,
    },
)

THEME_BY_ID = {t["id"]: t for t in SENVIA_THEMES}

DSP_PRESETS = (
    {
        "name": "Harmonic Lissajous",
        "expr": "sin(x * 3.5 + t * 0.9) * (0.38 + 0.55 * bass) + 0.24 * sin(x * 7.5 - t * 1.15) * mid",
        "color": "#00F0FF",
    },
    {
        "name": "Chladni Standing Wave",
        "expr": "cos(x * 4.5) * sin(t * 0.95 + bass * 1.6) * (0.40 + 0.65 * rms) + 0.18 * cos(x * 10.0 + t * 1.3) * high",
        "color": "#FACC15",
    },
    {
        "name": "Fourier Spirograph",
        "expr": "(sin(x * 2.8 + t * 0.75) + 0.42 * sin(x * 6.5 - t * 1.1) * mid + 0.22 * cos(x * 11.0 + t * 1.4) * high) * (0.42 + 0.58 * rms)",
        "color": "#34D399",
    },
    {
        "name": "Soliton Pulse",
        "expr": "exp(-abs(x) * (1.5 - 0.8 * bass)) * sin(x * 8.0 - t * 1.45) * (0.55 + 0.60 * rms)",
        "color": "#F43F5E",
    },
    {
        "name": "Plasma Interference",
        "expr": "sin(x * 4.8 + t * 0.85) * cos(x * 3.4 - t * 0.72) * (0.45 + 0.65 * mid) + 0.20 * sin(x * 12.0 + t * 1.55) * high",
        "color": "#A855F7",
    },
)

AUDIO_EXTS = {".mp3", ".wav", ".flac", ".ogg", ".oga", ".m4a", ".aac", ".opus"}
VIDEO_EXTS = {".mp4", ".webm", ".mkv", ".mov", ".m4v", ".ogv"}
MEDIA_EXTS = AUDIO_EXTS | VIDEO_EXTS


def get_active_theme() -> dict:
    for p in (
        Path.home() / ".config/senvia/active_theme",
        Path("/etc/senvia/active_theme"),
    ):
        if p.is_file():
            tid = p.read_text(encoding="utf-8", errors="replace").strip()
            if tid in THEME_BY_ID:
                return THEME_BY_ID[tid]
    return SENVIA_THEMES[0]


def set_active_theme(theme_id: str) -> dict:
    theme = THEME_BY_ID.get(theme_id, SENVIA_THEMES[0])
    tid = theme["id"]
    ctl = Path("/usr/local/bin/senvia-theme-ctl")
    if not ctl.is_file():
        ctl = Path(__file__).resolve().parent / "bin/senvia-theme-ctl"
    if ctl.is_file():
        subprocess.run(["sh", str(ctl), "apply", tid], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
    else:
        dst = Path.home() / ".config/senvia/active_theme"
        dst.parent.mkdir(parents=True, exist_ok=True)
        dst.write_text(tid + "\n", encoding="utf-8")
    return theme


def discover_local_media(extra_dir: str = "") -> list[dict]:
    roots = []
    if extra_dir:
        roots.append(Path(extra_dir).expanduser())
    home = Path.home()
    for sub in ("Music", "Videos", "Downloads", "my-documents", "Desktop"):
        cand = home / sub
        if cand.is_dir():
            roots.append(cand)
    items: list[dict] = []
    seen: set[str] = set()
    for root in roots:
        try:
            for p in sorted(root.iterdir()):
                if not p.is_file():
                    continue
                ext = p.suffix.lower()
                if ext in MEDIA_EXTS:
                    rp = str(p.resolve())
                    if rp in seen:
                        continue
                    seen.add(rp)
                    items.append({
                        "name": p.name,
                        "path": rp,
                        "folder": root.name,
                        "is_video": ext in VIDEO_EXTS,
                        "size_kb": max(1, p.stat().st_size // 1024),
                    })
                    if len(items) >= 200:
                        return items
        except OSError:
            continue
    return items


def synthesize_ambient_demo_wav(seconds: float = 4.0, sample_rate: int = 22050) -> bytes:
    """Offline pure-stdlib stereo harmonic chord + gentle pulse demo track."""
    total = int(seconds * sample_rate)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(2)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        frames = bytearray(total * 4)
        for i in range(total):
            t = i / float(sample_rate)
            beat = (t * 2.0) % 1.0
            env = math.exp(-beat * 5.0)
            bass = math.sin(2.0 * math.pi * 110.0 * t) * 0.35 * (0.4 + 0.6 * env)
            pad_l = (
                math.sin(2.0 * math.pi * 220.0 * t) * 0.20
                + math.sin(2.0 * math.pi * 329.63 * t) * 0.16
                + math.sin(2.0 * math.pi * 440.0 * t) * 0.12 * (0.5 + 0.5 * math.sin(2.0 * math.pi * 0.5 * t))
            )
            pad_r = (
                math.sin(2.0 * math.pi * 220.6 * t) * 0.20
                + math.sin(2.0 * math.pi * 329.0 * t) * 0.16
                + math.sin(2.0 * math.pi * 659.25 * t) * 0.10 * (0.5 + 0.5 * math.cos(2.0 * math.pi * 0.5 * t))
            )
            vl = max(-0.95, min(0.95, bass + pad_l))
            vr = max(-0.95, min(0.95, bass + pad_r))
            struct.pack_into("<hh", frames, i * 4, int(vl * 32767), int(vr * 32767))
        wf.writeframes(bytes(frames))
    return buf.getvalue()


MEDIA_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>SenviaOS v1.8.3 // Media Player &amp; 7-Theme Studio</title>
<style>
  :root {
    --sv-bg:#030B0E; --sv-deep:#071417; --sv-card-top:#0D2227; --sv-card-bottom:#061215;
    --sv-primary:#63D5D8; --sv-specular:#A7EAF2; --sv-secondary:#1F5E66;
    --sv-accent:#D9C598; --sv-muted:#486C72; --sv-text:#E4F9FA;
  }
  * { box-sizing:border-box; }
  body {
    background:var(--sv-bg); color:var(--sv-text);
    font-family:ui-monospace, "DejaVu Sans Mono", monospace; margin:0; padding:14px;
    transition: background .25s ease, color .25s ease;
  }
  body.crt::after {
    content:""; position:fixed; inset:0; pointer-events:none; z-index:999;
    background:repeating-linear-gradient(0deg, rgba(0,0,0,0.22) 0px, rgba(0,0,0,0.22) 1px, transparent 1px, transparent 3px);
  }
  h1 { color:var(--sv-primary); font-size:16px; margin:0 0 10px 0; letter-spacing:0.5px; }
  .grid { display:grid; grid-template-columns: 1.35fr 1fr; gap:12px; }
  @media (max-width: 900px) { .grid { grid-template-columns: 1fr; } }
  .card {
    background:linear-gradient(180deg, var(--sv-card-top), var(--sv-card-bottom));
    border:1px solid var(--sv-secondary); border-radius:12px; padding:12px; margin-bottom:12px;
  }
  .row { display:flex; flex-wrap:wrap; gap:6px; align-items:center; }
  button, select, input[type=text] {
    background:var(--sv-deep); color:var(--sv-text); border:1px solid var(--sv-primary);
    border-radius:8px; padding:6px 10px; font-family:inherit; font-size:12px; cursor:pointer;
  }
  button:hover { background:var(--sv-secondary); color:#fff; }
  button.active { background:var(--sv-primary); color:var(--sv-bg); font-weight:bold; }
  .swatch-grid { display:grid; grid-template-columns:repeat(auto-fill, minmax(150px, 1fr)); gap:8px; margin-top:8px; }
  .swatch {
    border-radius:10px; padding:8px 10px; cursor:pointer; border:2px solid transparent;
    display:flex; flex-direction:column; gap:4px; text-align:left;
  }
  .swatch.selected { border-color:#ffffff; box-shadow:0 0 12px var(--sv-primary); }
  .dots { display:flex; gap:5px; }
  .dot { width:14px; height:14px; border-radius:50%; border:1px solid rgba(255,255,255,.35); }
  canvas { width:100%; height:170px; background:var(--sv-bg); border:1px solid var(--sv-secondary); border-radius:10px; display:block; }
  video { width:100%; max-height:300px; background:#000; border-radius:10px; border:1px solid var(--sv-secondary); display:none; margin-bottom:8px; }
  .queue { max-height:240px; overflow-y:auto; margin-top:8px; }
  .qitem {
    display:flex; justify-content:space-between; padding:6px 8px; border-radius:6px;
    border-bottom:1px solid var(--sv-secondary); cursor:pointer; font-size:12px;
  }
  .qitem:hover { background:var(--sv-secondary); }
  .qitem.now { background:var(--sv-secondary); color:var(--sv-accent); font-weight:bold; }
  input[type=range] { width:100%; accent-color:var(--sv-primary); }
</style>
</head>
<body>
  <div class="row" style="justify-content:space-between;margin-bottom:8px;">
    <h1>🎵 SENVIA OS v1.8.3 // MEDIA PLAYER, DSP VISUALIZER &amp; 7-THEME STUDIO (:8104)</h1>
    <div id="activeThemePill" style="font-size:12px;color:var(--sv-accent);">Theme: Canopy Cyan</div>
  </div>

  <!-- 7-THEME STUDIO -->
  <div class="card">
    <div class="row" style="justify-content:space-between;">
      <strong style="color:var(--sv-specular);">🎨 SYSTEMWIDE SENVIA OS THEMES (Applies Live to Browser + XFCE4 GTK2/3 + XFWM4 + Wallpaper)</strong>
      <span id="themeStatus" style="font-size:11.5px;color:var(--sv-accent);">7 Official Presets Ready</span>
    </div>
    <div class="swatch-grid" id="themeGrid"></div>
  </div>

  <div class="grid">
    <!-- MEDIA DECK + DSP VISUALIZER -->
    <div>
      <div class="card">
        <div class="row" style="justify-content:space-between;margin-bottom:6px;">
          <strong id="nowTitle" style="color:var(--sv-primary);">No Track Loaded (Click ▶ for Built-In Demo)</strong>
          <span id="timeReadout" style="font-size:12px;color:var(--sv-accent);">00:00 / 00:00</span>
        </div>
        <video id="videoEl" controls playsinline></video>
        <audio id="audioEl" crossorigin="anonymous"></audio>
        <canvas id="dspCanvas" width="760" height="210"></canvas>
        <input id="seekBar" type="range" min="0" max="1000" value="0" oninput="seekFrac(this.value/1000)" style="margin:8px 0;"/>
        <div class="row">
          <button onclick="prevTrack()">⏮ Prev</button>
          <button onclick="seekDelta(-10)">⏪ -10s</button>
          <button onclick="togglePlay()" id="playBtn" class="active">▶ Play</button>
          <button onclick="seekDelta(10)">⏩ +10s</button>
          <button onclick="nextTrack()">⏭ Next</button>
          <button onclick="cycleSpeed()" id="speedBtn">1.0x</button>
          <button onclick="toggleShuffle()" id="shufBtn">🔀 Off</button>
          <button onclick="cycleRepeat()" id="repBtn">🔁 All</button>
          <button onclick="toggleFullscreen()">⛶ Video FS</button>
        </div>
      </div>

      <div class="card">
        <div class="row" style="justify-content:space-between;margin-bottom:6px;">
          <strong style="color:var(--sv-specular);">∫ LIVE DSP EQUATION VISUALIZER y(x, t)</strong>
          <select id="presetSel" onchange="selectPreset(this.value)"></select>
        </div>
        <div class="row">
          <input id="exprInput" type="text" style="flex:1;" value=""/>
          <button onclick="applyCustomExpr()">Apply y(x,t)</button>
        </div>
        <div id="exprErr" style="font-size:11px;color:#f87171;margin-top:4px;"></div>
      </div>
    </div>

    <!-- LIBRARY & QUEUE -->
    <div class="card">
      <strong style="color:var(--sv-specular);">📂 LOCAL LIBRARY &amp; PLAYBACK QUEUE</strong>
      <div class="row" style="margin-top:8px;">
        <input id="folderInput" type="text" placeholder="Scan folder (e.g. /root/Music)" style="flex:1;"/>
        <button onclick="scanLibrary()">Scan</button>
      </div>
      <div class="row" style="margin-top:6px;">
        <input type="file" id="filePick" accept="audio/*,video/*" multiple onchange="addPickedFiles(this.files)" style="font-size:11.5px;"/>
      </div>
      <div class="queue" id="queueList"></div>
    </div>
  </div>

<script>
const SPEEDS = [0.75, 1.0, 1.25, 1.5, 2.0];
let speedIdx = 1, shuffleOn = false, repeatMode = 'ALL';
let queue = [{ name: 'SenviaOS Canopy Ambient Demo (Stereo WAV)', url: '/api/demo_track.wav', is_video: false, folder: 'Built-in' }];
let curIdx = 0;
let presets = [];
let activeExpr = 'sin(x * 3.5 + t * 0.9) * (0.38 + 0.55 * bass) + 0.24 * sin(x * 7.5 - t * 1.15) * mid';
let activeColor = '#63D5D8';
let evalFn = null;

const audioEl = document.getElementById('audioEl');
const videoEl = document.getElementById('videoEl');
const canvas = document.getElementById('dspCanvas');
const g2d = canvas.getContext('2d');
let actx = null, analyser = null, freqData = null, audioSrcBound = false, videoSrcBound = false;

function activeMedia() { return queue[curIdx] && queue[curIdx].is_video ? videoEl : audioEl; }

function ensureAudioGraph(el) {
  if (!actx) {
    actx = new (window.AudioContext || window.webkitAudioContext)();
    analyser = actx.createAnalyser();
    analyser.fftSize = 256;
    freqData = new Uint8Array(analyser.frequencyBinCount);
    analyser.connect(actx.destination);
  }
  if (actx.state === 'suspended') actx.resume();
  if (el === audioEl && !audioSrcBound) {
    actx.createMediaElementSource(audioEl).connect(analyser);
    audioSrcBound = true;
  } else if (el === videoEl && !videoSrcBound) {
    actx.createMediaElementSource(videoEl).connect(analyser);
    videoSrcBound = true;
  }
}

function compileEquation(expr) {
  try {
    const safe = expr.replace(/\\^/g, '**');
    const fn = new Function('x','t','bass','mid','high','rms',
      'const {sin,cos,tan,abs,sqrt,exp,PI:pi}=Math; return (' + safe + ');');
    const test = fn(0.2, 0.5, 0.3, 0.3, 0.3, 0.3);
    if (!Number.isFinite(test)) throw new Error('Non-finite output');
    evalFn = fn;
    document.getElementById('exprErr').textContent = '';
  } catch (e) {
    document.getElementById('exprErr').textContent = 'Equation error: ' + e.message;
  }
}

function applyThemeToDom(t) {
  const r = document.documentElement.style;
  r.setProperty('--sv-bg', t.bg);
  r.setProperty('--sv-deep', t.deep);
  r.setProperty('--sv-card-top', t.card_top);
  r.setProperty('--sv-card-bottom', t.card_bottom);
  r.setProperty('--sv-primary', t.primary);
  r.setProperty('--sv-specular', t.specular);
  r.setProperty('--sv-secondary', t.secondary);
  r.setProperty('--sv-accent', t.accent);
  r.setProperty('--sv-muted', t.muted);
  r.setProperty('--sv-text', t.text);
  document.body.classList.toggle('crt', !!t.retro_crt);
  activeColor = t.primary;
  document.getElementById('activeThemePill').textContent = 'Theme: ' + t.label + (t.retro_crt ? ' [CRT]' : '');
  document.querySelectorAll('.swatch').forEach(el => el.classList.toggle('selected', el.dataset.id === t.id));
}

async function selectTheme(id) {
  const res = await fetch('/api/theme', {
    method: 'POST', headers: {'Content-Type': 'application/json'},
    body: JSON.stringify({ id })
  });
  const data = await res.json();
  applyThemeToDom(data.active);
  document.getElementById('themeStatus').textContent = 'Applied ' + data.active.xfce_name + ' live!';
}

function renderThemes(list, activeId) {
  const grid = document.getElementById('themeGrid');
  grid.innerHTML = '';
  list.forEach(t => {
    const b = document.createElement('button');
    b.className = 'swatch' + (t.id === activeId ? ' selected' : '');
    b.dataset.id = t.id;
    b.style.background = `linear-gradient(135deg, ${t.card_top}, ${t.bg})`;
    b.style.color = t.text;
    b.style.borderColor = t.id === activeId ? '#ffffff' : t.secondary;
    b.innerHTML = `<div style="font-weight:bold;font-size:11.5px;color:${t.primary};">${t.label}</div>`
      + `<div class="dots">`
      + `<span class="dot" style="background:${t.primary}"></span>`
      + `<span class="dot" style="background:${t.specular}"></span>`
      + `<span class="dot" style="background:${t.accent}"></span>`
      + `<span class="dot" style="background:${t.secondary}"></span>`
      + `</div>`;
    b.onclick = () => selectTheme(t.id);
    grid.appendChild(b);
  });
}

function renderQueue() {
  const box = document.getElementById('queueList');
  box.innerHTML = '';
  queue.forEach((tr, i) => {
    const d = document.createElement('div');
    d.className = 'qitem' + (i === curIdx ? ' now' : '');
    d.innerHTML = `<span>${tr.is_video ? '🎬' : '🎵'} ${tr.name}</span><span style="opacity:.7">${tr.folder||''}</span>`;
    d.onclick = () => loadAndPlay(i);
    box.appendChild(d);
  });
}

function loadAndPlay(idx) {
  audioEl.pause(); videoEl.pause();
  curIdx = (idx + queue.length) % queue.length;
  const tr = queue[curIdx];
  const el = tr.is_video ? videoEl : audioEl;
  videoEl.style.display = tr.is_video ? 'block' : 'none';
  el.src = tr.url;
  el.playbackRate = SPEEDS[speedIdx];
  ensureAudioGraph(el);
  el.play().catch(()=>{});
  document.getElementById('nowTitle').textContent = (tr.is_video ? '🎬 ' : '🎵 ') + tr.name;
  document.getElementById('playBtn').textContent = '⏸ Pause';
  renderQueue();
}

function togglePlay() {
  const el = activeMedia();
  if (!el.src) { loadAndPlay(curIdx); return; }
  ensureAudioGraph(el);
  if (el.paused) { el.play(); document.getElementById('playBtn').textContent = '⏸ Pause'; }
  else { el.pause(); document.getElementById('playBtn').textContent = '▶ Play'; }
}
function nextTrack() {
  if (repeatMode === 'ONE') { loadAndPlay(curIdx); return; }
  const next = shuffleOn ? Math.floor(Math.random() * queue.length) : (curIdx + 1) % queue.length;
  loadAndPlay(next);
}
function prevTrack() { loadAndPlay(curIdx - 1); }
function seekDelta(sec) { const el = activeMedia(); if (el.duration) el.currentTime = Math.max(0, Math.min(el.duration, el.currentTime + sec)); }
function seekFrac(f) { const el = activeMedia(); if (el.duration) el.currentTime = f * el.duration; }
function cycleSpeed() {
  speedIdx = (speedIdx + 1) % SPEEDS.length;
  const sp = SPEEDS[speedIdx];
  audioEl.playbackRate = sp; videoEl.playbackRate = sp;
  document.getElementById('speedBtn').textContent = sp.toFixed(2).replace(/\\.00$/, '.0') + 'x';
}
function toggleShuffle() { shuffleOn = !shuffleOn; document.getElementById('shufBtn').textContent = shuffleOn ? '🔀 On' : '🔀 Off'; }
function cycleRepeat() {
  repeatMode = repeatMode === 'ALL' ? 'ONE' : (repeatMode === 'ONE' ? 'OFF' : 'ALL');
  document.getElementById('repBtn').textContent = '🔁 ' + repeatMode;
}
function toggleFullscreen() { if (videoEl.requestFullscreen && videoEl.style.display !== 'none') videoEl.requestFullscreen(); }

function addPickedFiles(files) {
  for (const f of files) {
    queue.push({ name: f.name, url: URL.createObjectURL(f), is_video: f.type.startsWith('video/'), folder: 'Local Pick' });
  }
  renderQueue();
  if (files.length) loadAndPlay(queue.length - files.length);
}

async function scanLibrary() {
  const dir = document.getElementById('folderInput').value.trim();
  const res = await fetch('/api/library?dir=' + encodeURIComponent(dir));
  const data = await res.json();
  queue = [{ name: 'SenviaOS Canopy Ambient Demo (Stereo WAV)', url: '/api/demo_track.wav', is_video: false, folder: 'Built-in' }];
  data.items.forEach(it => queue.push({
    name: it.name, url: '/api/stream?path=' + encodeURIComponent(it.path),
    is_video: it.is_video, folder: it.folder
  }));
  renderQueue();
}

function selectPreset(idx) {
  const p = presets[idx]; if (!p) return;
  activeExpr = p.expr; activeColor = p.color;
  document.getElementById('exprInput').value = p.expr;
  compileEquation(p.expr);
}
function applyCustomExpr() {
  activeExpr = document.getElementById('exprInput').value.trim();
  compileEquation(activeExpr);
}

audioEl.onended = () => { if (repeatMode !== 'OFF') nextTrack(); };
videoEl.onended = () => { if (repeatMode !== 'OFF') nextTrack(); };

function fmtTime(s) {
  if (!Number.isFinite(s) || s < 0) return '00:00';
  const m = Math.floor(s / 60), r = Math.floor(s % 60);
  return String(m).padStart(2,'0') + ':' + String(r).padStart(2,'0');
}

function drawLoop(ts) {
  const t = ts * 0.001;
  const el = activeMedia();
  if (el.duration) {
    document.getElementById('seekBar').value = Math.round((el.currentTime / el.duration) * 1000);
    document.getElementById('timeReadout').textContent = fmtTime(el.currentTime) + ' / ' + fmtTime(el.duration);
  }
  const W = canvas.width, H = canvas.height;
  g2d.fillStyle = getComputedStyle(document.documentElement).getPropertyValue('--sv-bg') || '#030B0E';
  g2d.fillRect(0, 0, W, H);

  let bass = 0.25, mid = 0.22, high = 0.16, rms = 0.24;
  const bands = new Array(16).fill(0.12);
  if (analyser && !el.paused) {
    analyser.getByteFrequencyData(freqData);
    let sB=0, sM=0, sH=0, sAll=0;
    for (let b = 0; b < 16; b++) {
      const idx = Math.min(freqData.length - 1, b * 4);
      const v = freqData[idx] / 255.0;
      bands[b] = v; sAll += v;
      if (b < 4) sB += v; else if (b < 10) sM += v; else sH += v;
    }
    bass = sB / 4; mid = sM / 6; high = sH / 6; rms = sAll / 16;
  } else {
    for (let b = 0; b < 16; b++) bands[b] = 0.12 + 0.08 * Math.sin(t * 2.2 + b * 0.55);
  }

  // 16-band spectrum bars
  const bw = (W - 24) / 16;
  const secCol = getComputedStyle(document.documentElement).getPropertyValue('--sv-secondary') || '#1F5E66';
  for (let b = 0; b < 16; b++) {
    const bh = Math.max(4, bands[b] * (H * 0.62));
    g2d.fillStyle = secCol;
    g2d.fillRect(12 + b * bw + 3, H - bh - 6, bw - 6, bh);
  }

  // Live DSP y(x, t) curve
  if (evalFn) {
    g2d.strokeStyle = activeColor;
    g2d.lineWidth = 2.4;
    g2d.beginPath();
    for (let i = 0; i <= 120; i++) {
      const xn = (i / 120) * 2.0 - 1.0;
      let yv = 0;
      try { yv = evalFn(xn, t, bass, mid, high, rms); } catch(_) {}
      if (!Number.isFinite(yv)) yv = 0;
      yv = Math.max(-1.2, Math.min(1.2, yv));
      const px = (i / 120) * W;
      const py = H * 0.48 - yv * (H * 0.36);
      if (i === 0) g2d.moveTo(px, py); else g2d.lineTo(px, py);
    }
    g2d.stroke();
  }
  requestAnimationFrame(drawLoop);
}

async function boot() {
  const [tRes, pRes] = await Promise.all([fetch('/api/themes'), fetch('/api/presets')]);
  const tData = await tRes.json();
  presets = (await pRes.json()).presets;
  renderThemes(tData.themes, tData.active.id);
  applyThemeToDom(tData.active);

  const sel = document.getElementById('presetSel');
  presets.forEach((p, i) => {
    const o = document.createElement('option'); o.value = i; o.textContent = p.name; sel.appendChild(o);
  });
  document.getElementById('exprInput').value = presets[0].expr;
  compileEquation(presets[0].expr);
  scanLibrary();
  requestAnimationFrame(drawLoop);
}
boot();
</script>
</body>
</html>
"""


class MediaPlayerHandler(BaseHTTPRequestHandler):
    def log_message(self, fmt: str, *args) -> None:
        return

    def _send_json(self, obj: dict, code: int = 200) -> None:
        raw = json.dumps(obj, indent=2).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def _stream_file_range(self, path: Path) -> None:
        size = path.stat().st_size
        ctype = mimetypes.guess_type(str(path))[0] or "application/octet-stream"
        rng = self.headers.get("Range")
        start, end = 0, size - 1
        status = 200
        if rng and rng.startswith("bytes="):
            parts = rng[6:].split("-", 1)
            if parts[0].isdigit():
                start = int(parts[0])
            if len(parts) > 1 and parts[1].isdigit():
                end = min(size - 1, int(parts[1]))
            status = 206
        length = max(0, end - start + 1)
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(length))
        if status == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        with path.open("rb") as f:
            f.seek(start)
            rem = length
            while rem > 0:
                chunk = f.read(min(65536, rem))
                if not chunk:
                    break
                self.wfile.write(chunk)
                rem -= len(chunk)

    def do_GET(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        qs = urllib.parse.parse_qs(parsed.query)
        if parsed.path in ("/", "/index.html"):
            raw = MEDIA_HTML.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
        elif parsed.path == "/api/themes":
            self._send_json({"themes": list(SENVIA_THEMES), "active": get_active_theme()})
        elif parsed.path == "/api/presets":
            self._send_json({"presets": list(DSP_PRESETS)})
        elif parsed.path == "/api/library":
            extra = qs.get("dir", [""])[0]
            self._send_json({"items": discover_local_media(extra)})
        elif parsed.path == "/api/demo_track.wav":
            wav = synthesize_ambient_demo_wav(4.0, 22050)
            self.send_response(200)
            self.send_header("Content-Type", "audio/wav")
            self.send_header("Content-Length", str(len(wav)))
            self.end_headers()
            self.wfile.write(wav)
        elif parsed.path == "/api/stream":
            raw_p = qs.get("path", [""])[0]
            p = Path(raw_p)
            if p.is_file() and p.suffix.lower() in MEDIA_EXTS:
                self._stream_file_range(p)
            else:
                self._send_json({"error": "media_file_not_found"}, 404)
        else:
            self._send_json({"error": "not_found"}, 404)

    def do_POST(self) -> None:
        if self.path == "/api/theme":
            n = int(self.headers.get("Content-Length", "0"))
            body = json.loads(self.rfile.read(n).decode("utf-8") or "{}")
            active = set_active_theme(str(body.get("id", "canopy_cyan")))
            self._send_json({"ok": True, "active": active})
        else:
            self._send_json({"error": "not_found"}, 404)


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS Standalone Media Player & 7-Theme Studio (:8104)")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8104)
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        wav = synthesize_ambient_demo_wav(2.0, 22050)
        assert wav[:4] == b"RIFF" and len(wav) > 100000
        assert len(SENVIA_THEMES) == 7
        assert sum(1 for t in SENVIA_THEMES if t["retro_crt"]) == 2
        assert len(DSP_PRESETS) == 5
        print("SENVIA_MEDIA_PLAYER_SELF_TEST_OK", json.dumps({
            "themes": len(SENVIA_THEMES),
            "dsp_presets": len(DSP_PRESETS),
            "demo_wav_bytes": len(wav),
            "active_theme": get_active_theme()["id"],
        }))
        return

    srv = ThreadingHTTPServer((args.host, args.port), MediaPlayerHandler)
    print(f"SenviaOS Media Player & 7-Theme Studio listening on http://{args.host}:{args.port}/")
    srv.serve_forever()


if __name__ == "__main__":
    main()
