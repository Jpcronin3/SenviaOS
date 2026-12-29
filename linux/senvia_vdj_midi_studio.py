#!/usr/bin/env python3
"""
SenviaOS v1.8.5 — Desktop VDJ, Multi-Codec Audio/Video Mixer, 16-Bar Sampler & Synth Studio (:8098).
Zero third-party Python dependencies; runs natively on Raspberry Pi ARM64, Mac mini x86_64,
Lighthouse 64 6.01 & 5.03!

Supported containers & codecs:
  - Browser-native + HTTP Range seeking: MP3, OGG/OGA (Vorbis/Opus), OPUS, FLAC, WAV,
    M4A/AAC, MP4/M4V, WEBM, MOV, OGV.
  - Optional ffmpeg live remux/transcode fallback for legacy desktop containers:
    MPG/MPEG/M1V/M2V/M2P/VOB, AVI/DIVX, MKV, FLV/F4V, TS/M2TS/MTS, WMV/ASF,
    AIFF/AIF/AIFC, AU/SND, MP2, AC3/EAC3, AMR/AWB, MKA.
"""
import argparse
import io
import json
import math
import os
import re
import shutil
import struct
import subprocess
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, urlparse

MEDIA_AUDIO_EXTS = {
    "mp3", "mp2", "ogg", "oga", "opus", "flac", "wav",
    "aiff", "aif", "aifc", "au", "snd", "m4a", "aac",
    "alac", "mka", "amr", "awb", "ac3", "eac3", "mid", "midi",
}
MEDIA_VIDEO_EXTS = {
    "mpg", "mpeg", "m1v", "m2v", "m2p", "vob",
    "avi", "divx", "mp4", "m4v", "mkv", "webm",
    "mov", "qt", "3gp", "3g2", "ts", "m2ts", "mts",
    "ogv", "flv", "f4v", "wmv", "asf",
}
MEDIA_ALL_EXTS = MEDIA_AUDIO_EXTS | MEDIA_VIDEO_EXTS

BROWSER_NATIVE_EXTS = {
    "mp3", "ogg", "oga", "opus", "flac", "wav",
    "m4a", "aac", "mp4", "m4v", "webm", "mov", "ogv",
}
TRANSCODE_FALLBACK_EXTS = MEDIA_ALL_EXTS - BROWSER_NATIVE_EXTS

MIME_BY_EXT = {
    "mp3": "audio/mpeg",
    "mp2": "audio/mpeg",
    "ogg": "audio/ogg",
    "oga": "audio/ogg",
    "opus": "audio/ogg",
    "flac": "audio/flac",
    "wav": "audio/wav",
    "aiff": "audio/aiff",
    "aif": "audio/aiff",
    "aifc": "audio/aiff",
    "au": "audio/basic",
    "snd": "audio/basic",
    "m4a": "audio/mp4",
    "aac": "audio/aac",
    "mp4": "video/mp4",
    "m4v": "video/mp4",
    "mov": "video/quicktime",
    "webm": "video/webm",
    "ogv": "video/ogg",
    "mkv": "video/x-matroska",
    "avi": "video/x-msvideo",
    "divx": "video/x-msvideo",
    "mpg": "video/mpeg",
    "mpeg": "video/mpeg",
    "m1v": "video/mpeg",
    "m2v": "video/mpeg",
    "m2p": "video/mpeg",
    "vob": "video/mpeg",
    "ts": "video/mp2t",
    "m2ts": "video/mp2t",
    "mts": "video/mp2t",
    "flv": "video/x-flv",
    "f4v": "video/x-flv",
    "wmv": "video/x-ms-wmv",
    "asf": "video/x-ms-asf",
    "mid": "audio/midi",
    "midi": "audio/midi",
}


def compute_16bar_slice_ms(bar_idx: int, bpm: float, loop_bars: int = 16) -> int:
    safe_bpm = max(50.0, min(220.0, float(bpm)))
    beat_ms = 60_000.0 / safe_bpm
    step_ms = (beat_ms * 4.0 * max(1, min(16, int(loop_bars)))) / 16.0
    return int(round(max(0, min(15, int(bar_idx))) * step_ms))


def synthesize_demo_wav_bytes(bpm: float = 124.0, bars: int = 2, sample_rate: int = 22050) -> bytes:
    """Renders a clean offline stereo 16-bit PCM WAV loop (kick + warm FM bass + chime) via pure stdlib."""
    beat_sec = 60.0 / max(60.0, min(200.0, bpm))
    dur_sec = beat_sec * 4.0 * max(1, min(4, bars))
    total_frames = int(dur_sec * sample_rate)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(2)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        frames = bytearray(total_frames * 4)
        notes = (110.0, 130.81, 146.83, 164.81)
        for i in range(total_frames):
            t = i / float(sample_rate)
            beat_pos = (t / beat_sec) % 1.0
            step_idx = int((t / (beat_sec * 0.5)) % 4)
            kick_env = math.exp(-beat_pos * 18.0)
            kick_f = 48.0 + 95.0 * math.exp(-beat_pos * 28.0)
            kick = math.sin(2.0 * math.pi * kick_f * t) * kick_env * 0.55
            bf = notes[step_idx]
            bass = (math.sin(2.0 * math.pi * bf * t) + 0.35 * math.sin(4.0 * math.pi * bf * t)) * 0.25
            val_l = max(-0.95, min(0.95, kick + bass))
            val_r = max(-0.95, min(0.95, kick + bass * 0.94))
            struct.pack_into("<hh", frames, i * 4, int(val_l * 32767), int(val_r * 32767))
        wf.writeframes(bytes(frames))
    return buf.getvalue()


def probe_media_magic(raw: bytes, ext: str = "") -> dict:
    """Identifies audio/video container family from leading magic bytes and optional extension."""
    e = (ext or "").lower().lstrip(".")
    n = len(raw)

    def info(container: str, is_video: bool, mime: str, needs_transcode: bool) -> dict:
        return {
            "container": container,
            "is_video": is_video,
            "mime": mime,
            "needs_transcode": needs_transcode,
        }

    if n >= 12 and raw[:4] == b"RIFF" and raw[8:12] == b"WAVE":
        return info("WAV", False, "audio/wav", False)
    if n >= 12 and raw[:4] == b"RIFF" and raw[8:12] in (b"AVI ", b"AVIX"):
        return info("AVI", True, "video/x-msvideo", True)
    if n >= 12 and raw[:4] == b"FORM" and raw[8:12] in (b"AIFF", b"AIFC"):
        return info("AIFF", False, "audio/aiff", True)
    if n >= 4 and raw[:4] == b".snd":
        return info("AU", False, "audio/basic", True)
    if n >= 4 and raw[:4] == b"fLaC":
        return info("FLAC", False, "audio/flac", False)
    if n >= 4 and raw[:4] == b"OggS":
        if b"OpusHead" in raw[:96]:
            return info("OGG_OPUS", False, "audio/ogg", False)
        if b"theora" in raw[:96]:
            return info("OGV", True, "video/ogg", False)
        return info("OGG_VORBIS", False, "audio/ogg", False)
    if n >= 4 and raw[:4] == b"MThd":
        return info("MIDI", False, "audio/midi", True)
    if n >= 4 and raw[:4] == b"FLV\x01":
        return info("FLV", True, "video/x-flv", True)
    if n >= 4 and raw[:4] == b"\x1a\x45\xdf\xa3":
        if b"webm" in raw[:64].lower():
            return info("WEBM", True, "video/webm", False)
        return info("MKV", True, "video/x-matroska", True)
    if n >= 12 and raw[4:8] == b"ftyp":
        brand = raw[8:12].decode("ascii", errors="ignore").lower()
        if brand in ("m4a ", "m4b ", "m4p "):
            return info("M4A", False, "audio/mp4", False)
        if brand == "qt  ":
            return info("MOV", True, "video/quicktime", False)
        return info("MP4", True, "video/mp4", False)
    if n >= 4 and raw[:4] in (b"\x00\x00\x01\xba", b"\x00\x00\x01\xb3", b"\x00\x00\x01\x00"):
        return info("MPEG_PS" if raw[3] == 0xBA else "MPEG_ES", True, "video/mpeg", True)
    if n >= 16 and raw[:16] == b"\x30\x26\xb2\x75\x8e\x66\xcf\x11\xa6\xd9\x00\xaa\x00\x62\xce\x6c":
        return info("ASF_WMV", True, "video/x-ms-wmv", True)
    if n >= 3 and raw[:3] == b"ID3":
        return info("MP3", False, "audio/mpeg", False)
    if n >= 2 and raw[0] == 0xFF and (raw[1] & 0xE0) == 0xE0:
        layer_bits = (raw[1] >> 1) & 0x03
        if layer_bits == 0x02:
            return info("MP2", False, "audio/mpeg", e not in ("mp3",))
        if layer_bits == 0x01:
            return info("MP3", False, "audio/mpeg", False)
        if (raw[1] & 0xF6) == 0xF0:
            return info("AAC_ADTS", False, "audio/aac", False)
    if n >= 189 and raw[0] == 0x47 and raw[188] == 0x47:
        return info("MPEG_TS", True, "video/mp2t", True)
    if e in MEDIA_ALL_EXTS:
        return info(
            e.upper(),
            e in MEDIA_VIDEO_EXTS,
            MIME_BY_EXT.get(e, "application/octet-stream"),
            e in TRANSCODE_FALLBACK_EXTS,
        )
    return info("UNKNOWN", False, "application/octet-stream", False)


def build_default_media_roots(extra_dirs=None) -> list:
    roots = []
    for cand in (
        extra_dirs or []
    ) + [
        os.path.expanduser("~/Music"),
        os.path.expanduser("~/Videos"),
        os.path.expanduser("~/Movies"),
        os.path.expanduser("~/Downloads"),
        os.getcwd(),
    ]:
        if cand and os.path.isdir(cand):
            rp = os.path.realpath(cand)
            if rp not in roots:
                roots.append(rp)
    return roots


def is_safe_media_path(target_path: str, allowed_roots: list) -> bool:
    if not target_path:
        return False
    real = os.path.realpath(target_path)
    if not os.path.isfile(real):
        return False
    ext = os.path.splitext(real)[1].lower().lstrip(".")
    if ext not in MEDIA_ALL_EXTS:
        return False
    for root in allowed_roots:
        r = os.path.realpath(root)
        if real == r or real.startswith(r + os.sep):
            return True
    return False


def scan_host_media(allowed_roots: list, max_items: int = 250, max_depth: int = 3) -> list:
    seen = set()
    items = []
    has_ffmpeg = shutil.which("ffmpeg") is not None
    for root in allowed_roots:
        base_depth = root.rstrip(os.sep).count(os.sep)
        for cur, dirs, files in os.walk(root):
            depth = cur.rstrip(os.sep).count(os.sep) - base_depth
            if depth >= max_depth:
                dirs[:] = []
            else:
                dirs[:] = [d for d in sorted(dirs) if not d.startswith(".") and d not in ("node_modules", ".git", "build")]
            for fn in sorted(files):
                ext = os.path.splitext(fn)[1].lower().lstrip(".")
                if ext not in MEDIA_ALL_EXTS:
                    continue
                fp = os.path.realpath(os.path.join(cur, fn))
                if fp in seen:
                    continue
                seen.add(fp)
                try:
                    head = open(fp, "rb").read(192)
                    st = os.stat(fp)
                except OSError:
                    continue
                probe = probe_media_magic(head, ext)
                items.append({
                    "name": fn,
                    "path": fp,
                    "ext": ext,
                    "size": st.st_size,
                    "container": probe["container"],
                    "is_video": probe["is_video"],
                    "needs_transcode": probe["needs_transcode"],
                    "ffmpeg_available": has_ffmpeg,
                })
                if len(items) >= max_items:
                    return items
    return items


VDJ_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>SenviaOS v1.8.5 // Desktop VDJ Multi-Codec &amp; Synth Studio</title>
<style>
  body { background:#040c12; color:#e2f8fb; font-family:ui-monospace,monospace; margin:0; padding:14px; }
  h1 { color:#e879f9; font-size:15px; margin:0 0 8px 0; }
  .sub { color:#67e8f9; font-size:11px; margin-bottom:10px; }
  .card { background:#081820; border:1px solid #14b8a6; border-radius:12px; padding:12px; margin-bottom:10px; }
  .decks { display:grid; grid-template-columns:1fr 1fr; gap:10px; }
  .stage { position:relative; width:100%; height:190px; background:#02070a; border:1px solid #164e63; border-radius:8px; overflow:hidden; margin:8px 0; display:flex; align-items:center; justify-content:center; }
  .stage video { width:100%; height:100%; object-fit:contain; display:none; background:#000; }
  .stage canvas { width:100%; height:100%; display:block; }
  .badge { font-size:10.5px; padding:2px 6px; border-radius:6px; background:#10333b; color:#67e8f9; border:1px solid #22d3ee; float:right; }
  .badge.b { color:#fef08a; border-color:#facc15; background:#2a220c; }
  .pads { display:grid; grid-template-columns:repeat(16, 1fr); gap:4px; margin-top:8px; }
  .pad { background:#0c2c38; border:1px solid #22d3ee; color:#f8fafc; border-radius:6px; padding:12px 0; text-align:center; cursor:pointer; font-weight:bold; font-size:11px; }
  .pad.deckB { background:#2a220c; border-color:#facc15; }
  .pad.active { background:#e879f9; color:#040c12; border-color:#ffffff; }
  .drums { display:grid; grid-template-columns:repeat(8, 1fr); gap:6px; margin-top:8px; }
  .drum { background:#11323d; border:1px solid #34d399; color:#a7f3d0; border-radius:8px; padding:12px 4px; text-align:center; cursor:pointer; font-weight:bold; }
  button, a.btn, select { background:#10333b; color:#e2f8fb; border:1px solid #22d3ee; border-radius:8px; padding:6px 10px; font-family:inherit; cursor:pointer; text-decoration:none; font-size:11.5px; margin-right:4px; }
  input[type=range] { width:100%; }
  .row { display:flex; align-items:center; gap:6px; flex-wrap:wrap; margin-top:6px; }
</style>
</head>
<body>
  <h1>🎛 SENVIA OS v1.8.5 // DESKTOP VDJ MULTI-CODEC, 16-BAR SAMPLER &amp; SYNTH STUDIO (:8098)</h1>
  <div class="sub">Direct + Range Seek: MP3, OGG/Opus, FLAC, WAV, M4A, MP4, WebM, MOV, OGV • ffmpeg Fallback: MPG, MPEG, AVI, MKV, FLV, TS, WMV, AIFF, AU, AC3</div>
  <div class="decks">
    <div class="card">
      <span class="badge" id="badgeA">WAV • DEMO</span>
      <strong style="color:#22d3ee;">LEFT DECK A</strong>
      <div class="stage">
        <video id="mediaA" src="/api/demo_loop.wav" loop playsinline controls preload="metadata"></video>
        <canvas id="platterA" width="420" height="190"></canvas>
      </div>
      <div class="row">
        <input type="file" accept=".mp3,.mp2,.ogg,.oga,.opus,.flac,.wav,.aiff,.au,.m4a,.aac,.mp4,.mkv,.webm,.mov,.avi,.mpg,.mpeg,.ts,.m2ts,.flv,.ogv,.wmv,audio/*,video/*" onchange="loadLocalFile('A', this.files[0])"/>
      </div>
      <div class="row">
        <button onclick="togglePlay('A')">▶/⏸ Play A</button>
        <button onclick="capLoop('A')">📥 Cap A</button>
        <button onclick="toggleCut('A')" id="cutA">CUT A</button>
        <select id="libA" onchange="loadHostPath('A', this.value)" style="max-width:220px;"><option value="">Host Media...</option></select>
      </div>
    </div>
    <div class="card">
      <span class="badge b" id="badgeB">WAV • DEMO</span>
      <strong style="color:#facc15;">RIGHT DECK B</strong>
      <div class="stage">
        <video id="mediaB" src="/api/demo_loop.wav" loop playsinline controls preload="metadata"></video>
        <canvas id="platterB" width="420" height="190"></canvas>
      </div>
      <div class="row">
        <input type="file" accept=".mp3,.mp2,.ogg,.oga,.opus,.flac,.wav,.aiff,.au,.m4a,.aac,.mp4,.mkv,.webm,.mov,.avi,.mpg,.mpeg,.ts,.m2ts,.flv,.ogv,.wmv,audio/*,video/*" onchange="loadLocalFile('B', this.files[0])"/>
      </div>
      <div class="row">
        <button onclick="togglePlay('B')">▶/⏸ Play B</button>
        <button onclick="capLoop('B')">📥 Cap B</button>
        <button onclick="toggleCut('B')" id="cutB">CUT B</button>
        <select id="libB" onchange="loadHostPath('B', this.value)" style="max-width:220px;"><option value="">Host Media...</option></select>
      </div>
    </div>
  </div>
  <div class="card">
    <div class="row" style="justify-content:space-between;margin-top:0;">
      <strong>MASTER CROSSFADER (A ━━●━━ B)</strong>
      <div>
        <button onclick="scanLibrary()">↻ Scan Host Library</button>
        <span id="libStatus" style="font-size:11px;color:#94a3b8;">Click Scan to index Music/Videos/Downloads</span>
      </div>
    </div>
    <input id="xf" type="range" min="0" max="100" value="50" oninput="applyMix()"/>
  </div>
  <div class="card">
    <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:6px;">
      <strong style="color:#f5d0fe;">🎹 SINGLE-LINE 16-BAR SAMPLE LOOP &amp; LIVE TAP-PLAY PADS</strong>
      <div>
        <button onclick="cycleTarget()" id="tgtBtn">Target: A</button>
        <button onclick="toggleQSnap()" id="qBtn">⏱ Q-Snap: ON</button>
        <a class="btn" href="/api/demo_loop.wav" download="senvia_mix_loop.wav">⬇ Save Demo WAV</a>
      </div>
    </div>
    <div class="pads" id="padsGrid"></div>
    <div id="padStatus" style="margin-top:6px;color:#67e8f9;font-size:11.5px;">Tap any pad 1..16 to jump &amp; play live!</div>
  </div>
  <div class="card">
    <div style="display:flex;justify-content:space-between;align-items:center;">
      <strong style="color:#34d399;">🥁 FULL-WIDTH DRUM KIT &amp; INDEPENDENT-RATE GENERATIVE SYNTH</strong>
      <label style="font-size:11.5px;">Synth Rate (Independent of BPM): <input id="synthHz" type="range" min="1" max="12" value="4" style="width:120px;"/></label>
    </div>
    <div class="drums" id="drumGrid"></div>
  </div>
<script>
const ctx = new (window.AudioContext || window.webkitAudioContext)();
let targetDeck = 'A', qSnap = true, cutA = false, cutB = false;
let loopStartA = 0, loopStartB = 0;
const deckState = { A:{ angle:0, label:'DEMO LOOP', analyser:null, data:new Uint8Array(32) }, B:{ angle:0, label:'DEMO LOOP', analyser:null, data:new Uint8Array(32) } };

function ensureAnalyser(deck){
  if(deckState[deck].analyser) return;
  try {
    const el = document.getElementById('media' + deck);
    const src = ctx.createMediaElementSource(el);
    const an = ctx.createAnalyser();
    an.fftSize = 64;
    src.connect(an);
    an.connect(ctx.destination);
    deckState[deck].analyser = an;
  } catch(_e){}
}
function syncVisualSurface(deck){
  const el = document.getElementById('media' + deck);
  const cv = document.getElementById('platter' + deck);
  const hasVideo = (el.videoWidth || 0) > 0 && (el.videoHeight || 0) > 0;
  el.style.display = hasVideo ? 'block' : 'none';
  cv.style.display = hasVideo ? 'none' : 'block';
}
['A','B'].forEach(d => {
  const el = document.getElementById('media' + d);
  el.addEventListener('loadedmetadata', () => syncVisualSurface(d));
  el.addEventListener('play', () => syncVisualSurface(d));
});
function loadLocalFile(deck, file){
  if(!file) return;
  const el = document.getElementById('media' + deck);
  el.src = URL.createObjectURL(file);
  el.load();
  const ext = (file.name.split('.').pop() || 'FILE').toUpperCase();
  deckState[deck].label = file.name.slice(0, 26);
  document.getElementById('badge' + deck).textContent = ext + ' • LOCAL';
  syncVisualSurface(deck);
}
function loadHostPath(deck, path){
  if(!path) return;
  const el = document.getElementById('media' + deck);
  el.src = '/api/stream?path=' + encodeURIComponent(path);
  el.load();
  const name = path.split('/').pop() || path;
  deckState[deck].label = name.slice(0, 26);
  fetch('/api/probe?path=' + encodeURIComponent(path)).then(r => r.json()).then(p => {
    const tag = p.needs_transcode ? ' (FFMPEG)' : '';
    document.getElementById('badge' + deck).textContent = p.container + tag;
  }).catch(()=>{});
  syncVisualSurface(deck);
}
async function scanLibrary(){
  const st = document.getElementById('libStatus');
  st.textContent = 'Scanning host media...';
  try {
    const r = await fetch('/api/media_list');
    const list = await r.json();
    ['A','B'].forEach(d => {
      const sel = document.getElementById('lib' + d);
      sel.innerHTML = '<option value="">Host Media (' + list.length + ')...</option>';
      for(const it of list){
        const o = document.createElement('option');
        o.value = it.path;
        o.textContent = `[${it.container}${it.needs_transcode ? '*' : ''}] ${it.name}`;
        sel.appendChild(o);
      }
    });
    st.textContent = `Indexed ${list.length} files (* live ffmpeg fallback)`;
  } catch(e){
    st.textContent = 'Library scan failed: ' + e;
  }
}
function togglePlay(deck){
  ctx.resume();
  ensureAnalyser(deck);
  const el = document.getElementById('media' + deck);
  if(el.paused) el.play().catch(err => {
    document.getElementById('padStatus').textContent = `⚠ Deck ${deck} playback error (codec unsupported or ffmpeg missing): ${err}`;
  });
  else el.pause();
}
function capLoop(deck){
  const el = document.getElementById('media' + deck);
  if(deck === 'A') loopStartA = el.currentTime || 0; else loopStartB = el.currentTime || 0;
  document.getElementById('padStatus').textContent = `📥 Captured Deck ${deck} sample anchor @ ${(el.currentTime||0).toFixed(2)}s`;
}
function toggleCut(deck){
  if(deck === 'A') cutA = !cutA; else cutB = !cutB;
  document.getElementById('cut' + deck).textContent = (deck === 'A' ? cutA : cutB) ? '🔇 CUT ' + deck : 'CUT ' + deck;
  applyMix();
}
function applyMix(){
  const x = document.getElementById('xf').value / 100.0;
  document.getElementById('mediaA').volume = cutA ? 0 : Math.cos(x * Math.PI * 0.5);
  document.getElementById('mediaB').volume = cutB ? 0 : Math.sin(x * Math.PI * 0.5);
}
function cycleTarget(){
  targetDeck = targetDeck === 'A' ? 'B' : (targetDeck === 'B' ? 'AB' : 'A');
  document.getElementById('tgtBtn').textContent = 'Target: ' + targetDeck;
  renderPads();
}
function toggleQSnap(){
  qSnap = !qSnap;
  document.getElementById('qBtn').textContent = qSnap ? '⏱ Q-Snap: ON' : '⚡ Instant';
}
function firePad(i){
  ctx.resume();
  const run = () => {
    for(const d of (targetDeck === 'AB' ? ['A','B'] : [targetDeck])){
      ensureAnalyser(d);
      const el = document.getElementById('media' + d);
      const dur = (isFinite(el.duration) && el.duration > 0.2) ? el.duration : 4.0;
      const anchor = d === 'A' ? loopStartA : loopStartB;
      el.currentTime = (anchor + (i / 16.0) * dur) % dur;
      el.play().catch(()=>{});
    }
    document.getElementById('padStatus').textContent = `🎹 Live ${targetDeck} • Bar/Slice ${i+1}/16`;
  };
  if(qSnap) setTimeout(run, 110); else run();
}
function renderPads(){
  const g = document.getElementById('padsGrid');
  g.innerHTML = '';
  for(let i=0;i<16;i++){
    const b = document.createElement('div');
    b.className = 'pad' + (targetDeck === 'B' ? ' deckB' : '');
    b.textContent = (i+1);
    b.onclick = () => { b.classList.add('active'); setTimeout(()=>b.classList.remove('active'), 180); firePad(i); };
    g.appendChild(b);
  }
}
function drawPlatter(deck, accent){
  const el = document.getElementById('media' + deck);
  const cv = document.getElementById('platter' + deck);
  const g = cv.getContext('2d');
  const w = cv.width, h = cv.height, cx = w * 0.34, cy = h * 0.5, r = 74;
  const st = deckState[deck];
  if(!el.paused) st.angle += 0.055;
  if(st.analyser) st.analyser.getByteFrequencyData(st.data);
  g.fillStyle = '#030a0f'; g.fillRect(0, 0, w, h);
  g.save(); g.translate(cx, cy); g.rotate(st.angle);
  g.fillStyle = '#0f172a'; g.beginPath(); g.arc(0, 0, r, 0, Math.PI*2); g.fill();
  g.strokeStyle = 'rgba(148,163,184,0.22)';
  for(let rr = 28; rr < r - 4; rr += 8){ g.beginPath(); g.arc(0, 0, rr, 0, Math.PI*2); g.stroke(); }
  g.fillStyle = accent; g.beginPath(); g.arc(0, 0, 22, 0, Math.PI*2); g.fill();
  g.fillStyle = '#040c12'; g.fillRect(10, -2, r - 14, 4);
  g.restore();
  // 16-band spectrum bars on the right half
  const bx0 = w * 0.60, bw = 8;
  for(let i = 0; i < 16; i++){
    const v = st.analyser ? (st.data[i] / 255.0) : (el.paused ? 0.08 : (0.2 + 0.5 * Math.abs(Math.sin(st.angle * 2.1 + i * 0.45))));
    const bh = Math.max(4, v * (h - 46));
    g.fillStyle = accent;
    g.fillRect(bx0 + i * 10, h - 24 - bh, bw, bh);
  }
  g.fillStyle = '#cbd5e1'; g.font = '11px monospace';
  g.fillText(st.label, bx0, 22);
}
function animLoop(){
  drawPlatter('A', '#22d3ee');
  drawPlatter('B', '#facc15');
  requestAnimationFrame(animLoop);
}
const drums = [['Kick',58],['Snare',190],['HiHat',920],['Clap',420],['Tom L',95],['Tom H',145],['Rim',640],['Chime',880]];
const dg = document.getElementById('drumGrid');
for(const [name, freq] of drums){
  const b = document.createElement('div');
  b.className = 'drum';
  b.textContent = name;
  b.onclick = () => {
    ctx.resume();
    const osc = ctx.createOscillator(), g = ctx.createGain();
    osc.type = freq > 500 ? 'triangle' : 'sine';
    osc.frequency.setValueAtTime(freq, ctx.currentTime);
    osc.frequency.exponentialRampToValueAtTime(Math.max(30, freq * 0.35), ctx.currentTime + 0.16);
    g.gain.setValueAtTime(0.45, ctx.currentTime);
    g.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.22);
    osc.connect(g); g.connect(ctx.destination); osc.start(); osc.stop(ctx.currentTime + 0.23);
  };
  dg.appendChild(b);
}
renderPads();
applyMix();
animLoop();
</script>
</body>
</html>
"""


class VdjStudioHandler(BaseHTTPRequestHandler):
    allowed_roots = build_default_media_roots()

    def log_message(self, fmt: str, *args) -> None:
        return

    def _send_json(self, payload, status: int = 200) -> None:
        raw = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def _serve_file_with_range(self, fp: str, mime: str) -> None:
        total = os.path.getsize(fp)
        rng = self.headers.get("Range")
        start, end = 0, total - 1
        status = 200
        if rng:
            m = re.match(r"bytes=(\d*)-(\d*)", rng.strip())
            if m:
                s_str, e_str = m.group(1), m.group(2)
                if s_str:
                    start = min(total - 1, int(s_str))
                    end = min(total - 1, int(e_str)) if e_str else total - 1
                elif e_str:
                    length = min(total, int(e_str))
                    start = max(0, total - length)
                    end = total - 1
                status = 206
        length = max(0, end - start + 1)
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Accept-Ranges", "bytes")
        if status == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{total}")
        self.send_header("Content-Length", str(length))
        self.end_headers()
        with open(fp, "rb") as f:
            f.seek(start)
            remaining = length
            while remaining > 0:
                chunk = f.read(min(65536, remaining))
                if not chunk:
                    break
                try:
                    self.wfile.write(chunk)
                except BrokenPipeError:
                    break
                remaining -= len(chunk)

    def _stream_ffmpeg_transcode(self, fp: str, is_video: bool) -> None:
        ffmpeg = shutil.which("ffmpeg")
        if not ffmpeg:
            self._send_json({"error": "ffmpeg not installed for legacy container transcode"}, status=501)
            return
        if is_video:
            cmd = [
                ffmpeg, "-hide_banner", "-loglevel", "error", "-i", fp,
                "-f", "webm", "-c:v", "libvpx", "-deadline", "realtime", "-cpu-used", "8",
                "-b:v", "1500k", "-c:a", "libvorbis", "-b:a", "128k", "pipe:1",
            ]
            mime = "video/webm"
        else:
            cmd = [
                ffmpeg, "-hide_banner", "-loglevel", "error", "-i", fp,
                "-f", "wav", "-acodec", "pcm_s16le", "-ar", "44100", "-ac", "2", "pipe:1",
            ]
            mime = "audio/wav"
        self.send_response(200)
        self.send_header("Content-Type", mime)
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        try:
            assert proc.stdout is not None
            while True:
                chunk = proc.stdout.read(32768)
                if not chunk:
                    break
                try:
                    self.wfile.write(chunk)
                except BrokenPipeError:
                    break
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:
                    proc.wait(timeout=2)
                except subprocess.TimeoutExpired:
                    proc.kill()

    def do_GET(self) -> None:
        parsed = urlparse(self.path)
        qs = parse_qs(parsed.query)
        if parsed.path == "/api/demo_loop.wav":
            wav = synthesize_demo_wav_bytes(124.0, bars=2)
            self.send_response(200)
            self.send_header("Content-Type", "audio/wav")
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(len(wav)))
            self.end_headers()
            self.wfile.write(wav)
            return
        if parsed.path == "/api/media_list":
            self._send_json(scan_host_media(self.allowed_roots))
            return
        if parsed.path == "/api/probe":
            target = (qs.get("path") or [""])[0]
            if not is_safe_media_path(target, self.allowed_roots):
                self._send_json({"error": "path not allowed or missing"}, status=403)
                return
            ext = os.path.splitext(target)[1].lower().lstrip(".")
            with open(target, "rb") as f:
                head = f.read(192)
            res = probe_media_magic(head, ext)
            res["name"] = os.path.basename(target)
            res["size"] = os.path.getsize(target)
            self._send_json(res)
            return
        if parsed.path == "/api/stream":
            target = (qs.get("path") or [""])[0]
            if not is_safe_media_path(target, self.allowed_roots):
                self._send_json({"error": "path not allowed or missing"}, status=403)
                return
            ext = os.path.splitext(target)[1].lower().lstrip(".")
            with open(target, "rb") as f:
                head = f.read(192)
            info = probe_media_magic(head, ext)
            force_ff = (qs.get("ffmpeg") or ["0"])[0] == "1"
            if (force_ff or info["needs_transcode"]) and shutil.which("ffmpeg"):
                self._stream_ffmpeg_transcode(target, info["is_video"])
                return
            self._serve_file_with_range(target, MIME_BY_EXT.get(ext, info["mime"]))
            return
        raw = VDJ_HTML.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)


def run_self_test() -> None:
    assert compute_16bar_slice_ms(4, 120.0, loop_bars=16) == 8000
    assert compute_16bar_slice_ms(4, 120.0, loop_bars=1) == 500
    wav = synthesize_demo_wav_bytes(120.0, bars=1)
    assert wav[:4] == b"RIFF" and len(wav) > 10000
    probes = [
        (b"ID3\x03\x00\x00\x00\x00\x00\x00", "mp3", "MP3"),
        (b"\xff\xfb\x90\x00", "mp3", "MP3"),
        (b"OggS\x00\x02" + b"\x00" * 22 + b"\x01vorbis", "ogg", "OGG_VORBIS"),
        (b"OggS\x00\x02" + b"\x00" * 22 + b"OpusHead", "opus", "OGG_OPUS"),
        (b"fLaC\x00\x00\x00\x22", "flac", "FLAC"),
        (b"RIFF\x24\x00\x00\x00WAVEfmt ", "wav", "WAV"),
        (b"RIFF\x24\x00\x00\x00AVI LIST", "avi", "AVI"),
        (b"FORM\x00\x00\x00\x20AIFFCOMM", "aiff", "AIFF"),
        (b".snd\x00\x00\x00\x18\x00\x00\x00\x00", "au", "AU"),
        (b"\x00\x00\x01\xba\x44\x00\x04\x00", "mpg", "MPEG_PS"),
        (b"FLV\x01\x05\x00\x00\x00\x09", "flv", "FLV"),
        (b"\x1a\x45\xdf\xa3\x93\x42\x82\x84webm", "webm", "WEBM"),
        (b"\x1a\x45\xdf\xa3\x93\x42\x82\x88matroska", "mkv", "MKV"),
        (b"\x00\x00\x00\x18ftypisom\x00\x00\x02\x00", "mp4", "MP4"),
        (b"MThd\x00\x00\x00\x06\x00\x01\x00\x01", "mid", "MIDI"),
        (b"\x47" + b"\x00" * 187 + b"\x47" + b"\x00" * 4, "ts", "MPEG_TS"),
    ]
    for data, ext, expected in probes:
        got = probe_media_magic(data, ext)["container"]
        assert got == expected, f"Expected {expected} for .{ext}, got {got}"
    assert "quote" in globals() and not is_safe_media_path("/etc/passwd", [os.getcwd()])
    print("SENVIA_VDJ_MIDI_SELF_TEST_OK", json.dumps({
        "wav_bytes": len(wav),
        "bar4_120bpm_ms": 8000,
        "magic_probes": len(probes),
        "ffmpeg_available": shutil.which("ffmpeg") is not None,
    }))


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS v1.8.5 Desktop VDJ Multi-Codec & Synth Studio")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8098)
    ap.add_argument("--media-dir", action="append", default=[], help="Extra directory to expose to /api/media_list")
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        run_self_test()
        return

    VdjStudioHandler.allowed_roots = build_default_media_roots(args.media_dir)
    srv = ThreadingHTTPServer((args.host, args.port), VdjStudioHandler)
    print(f"SenviaOS v1.8.5 Desktop VDJ Multi-Codec Studio listening on http://{args.host}:{args.port}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
