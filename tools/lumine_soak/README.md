# Lumine2 playtest pipeline (bd aj7y/d3f9)

Lumine2 (LumineResearch, 10B game-agent VLM) plays Remixed Dungeon **from
pixels only**; the debug webserver provides run setup and an independent
watchdog. Turn-based cadence: 1 frame -> 1 action -> settle -> repeat.

## Layout

- `lumine_soak.py` — the harness (boot -> start_game -> loop -> bundles).
- Models: `/media/mike/hdd_maxi1/lumine2/models/` (Lumine2-AD-Q6_K.gguf +
  mmproj-Lumine2.gguf, sha-gated).
- llama.cpp CUDA build: `/media/mike/hdd_maxi1/lumine2/llama.cpp/build-cuda/`.

## 1. llama-server (on mike-ai, the 4090)

```bash
cd /media/mike/hdd_maxi1/lumine2/llama.cpp
./build-cuda/bin/llama-server \
  -m /media/mike/hdd_maxi1/lumine2/models/Lumine2-AD-Q6_K.gguf \
  --mmproj /media/mike/hdd_maxi1/lumine2/models/mmproj-Lumine2.gguf \
  --port 8091 -c 16384 -ngl 99 --parallel 1
```

VRAM ~10-11 GB; ComfyUI (2.4 GB idle) coexists fine — restart it only if a
big render job is loaded.

## 2. Playtest session

```bash
python3 tools/lumine_soak/lumine_soak.py --session s1 --seed 424242 \
  --hero WARRIOR --ticks 200 --port 8123
```

Fresh rundir + fresh game per session; `/debug/start_game` skips menus.
Watchdog writes `trace.jsonl` (per-step depth/hp/frame-md5/action), bundles
crashes/stalls into `<work>/<session>/bundles/`, and ends with
`summary.json`.

Requires the desktop jar with `/debug/inject` (bd l2ap, built into
`RemixedDungeonDesktop/build/libs/RemixedDungeon.jar` via
`:RemixedDungeonDesktop:shadowJar`).

## Input mapping

Native Lumine2 grammar (`dx dy wheel` + six 33ms key chunks): dx/dy moves a
virtual cursor drawn on the frame; LB = tap at cursor, RB = longTap (inspect),
each contiguous key hold = one key press (turn-based semantics).
