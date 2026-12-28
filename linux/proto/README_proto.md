# SenviaOS Proto (v0.0.1)

This is the earliest SenviaOS environment, reconstructed fully.

## Boot Chain
- Stage1 MBR → loads Stage2
- Stage2 → loads kernel at 0x00100000
- Kernel enters Ritual Prompt

## Ritual Prompt Commands
- `SEED` — create new environment snapshot and render 16x16 grid visualizer  
- `GROVE` — view archive  
- `TOTEM` — create deathmask snapshot and initialize framebuffer graphics mode 13h  

## Symbolic Filesystem
- `/glyphs` — glyph definitions  
- `/seeds` — environment seeds  
- `/grove` — archived states  
- `/totems` — WORM snapshots  
- `/links` — external references  

## Emulator
Run with:

qemu-system-x86_64 -drive file=senvia_proto.img,format=raw -m 256M -serial stdio
