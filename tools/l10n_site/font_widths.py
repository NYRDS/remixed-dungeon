#!/usr/bin/env python3
"""The font-metrics half of bd 3w6j.1: per-codepoint rendered widths.

The budget metric is rendered width in the game font (Mike's ruling
2026-12-25). The game renders UI text through the platform SystemText at
GuiProperties.titleFontSize()=9 (RedButton et al) with the classic
fonts/pixel_font.ttf; the 1x bitmap font (assets/ui/font1x.png) serves only
the tiny numeric overlays. So the v1 metric is pixel_font.ttf advance widths
at size 9, computed once at import time (build_font_widths) and stored as
char_widths rows; the runtime width_fn on the site is a pure table lookup.

Missing glyphs (CJK etc. are not in the bundled ttf) are estimated: fullwidth
= 1em, else the latin average. The honest measured budgets of phase 3
(UiAudit over real controls) replace these derived numbers later; every
finding carries its origin (derived).
"""

import os
import struct
import unicodedata

TTF = "RemixedDungeon/src/main/assets/fonts/pixel_font.ttf"
FONT_SIZE = 9.0  # GuiProperties.titleFontSize()

_EM = None      # width of one em in px, from the ttf
_avg = None     # average latin advance, the fallback


def _ttf_path(repo):
    return os.path.join(repo, TTF)


def _sfnt_advances(path):
    """(unitsPerEm, {codepoint: advance}) from the hmtx/cmap tables.
    Pure-python sfnt walk - no fonttools dependency (the pinned snapshot on
    the site host stays stdlib-only)."""
    with open(path, "rb") as f:
        data = f.read()
    if data[:4] not in (b"\x00\x01\x00\x00", b"OTTO", b"true"):
        raise ValueError("not an sfnt font")
    num_tables = struct.unpack(">H", data[4:6])[0]
    tables = {}
    for i in range(num_tables):
        off = 12 + 16 * i
        tag = data[off:off + 4]
        toff, tlen = struct.unpack(">II", data[off + 8:off + 16])
        tables[tag] = (toff, tlen)

    def u16(off):
        return struct.unpack(">H", data[off:off + 2])[0]

    def s16(off):
        return struct.unpack(">h", data[off:off + 2])[0]

    # cmap: format 4 (bmp) and format 12 - enough for the game's scripts
    cmap_off = tables[b"cmap"][0]
    n = u16(cmap_off + 2)
    cp_map = {}
    for i in range(n):
        pid, eid, sub_off = struct.unpack(">HHI", data[cmap_off + 4 + 8 * i:cmap_off + 12 + 8 * i])
        sub = cmap_off + sub_off
        fmt = u16(sub)
        if fmt == 4:
            seg_x2 = u16(sub + 6)
            segs = seg_x2 // 2
            ends = [u16(sub + 14 + 2 * s) for s in range(segs)]
            starts = [u16(sub + 16 + seg_x2 + 2 * s) for s in range(segs)]
            deltas = [s16(sub + 16 + 2 * seg_x2 + 2 * s) for s in range(segs)]
            range_off_base = sub + 16 + 3 * seg_x2
            for s in range(segs):
                if starts[s] == 0xFFFF:
                    continue
                ro = struct.unpack(">H", data[range_off_base + 2 * s:range_off_base + 2 * s + 2])[0]
                for cp in range(starts[s], ends[s] + 1):
                    if ro == 0:
                        g = cp + deltas[s]
                    else:
                        gi = range_off_base + 2 * s + ro + 2 * (cp - starts[s])
                        if gi + 1 >= len(data):
                            continue
                        g = struct.unpack(">H", data[gi:gi + 2])[0]
                        if g:
                            g += deltas[s]
                    if g:
                        cp_map.setdefault(cp, g)
        elif fmt == 12:
            ngroups = struct.unpack(">I", data[sub + 12:sub + 16])[0]
            for g_ in range(ngroups):
                s_cp, e_cp, g = struct.unpack(">III", data[sub + 16 + 12 * g_:sub + 28 + 12 * g_])
                for cp in range(s_cp, min(e_cp + 1, s_cp + 0x10000)):
                    cp_map.setdefault(cp, g)

    # hmtx/hhea; unitsPerEm lives in head (+18)
    hhea_off = tables[b"hhea"][0]
    num_hmetrics = u16(hhea_off + 34)
    hmtx_off = tables[b"hmtx"][0]
    advances = {}
    last = 0
    for i in range(num_hmetrics):
        advances[i] = u16(hmtx_off + 4 * i)
        last = i
    default_adv = advances[last]
    for cp, g in cp_map.items():
        advances[cp] = advances.get(g, default_adv)
    head_off = tables[b"head"][0]
    upem = u16(head_off + 18)
    return upem, advances


def build_font_widths(repo):
    """{codepoint: width_px} for the whole BMP + latin-1, from the bundled
    pixel font; missing glyphs estimated by script class. PIL FreeType
    advance widths are exact and preferred (build hosts only); the pure
    stdlib sfnt walk is the fallback."""
    global _EM, _avg
    known = {}
    ttf = _ttf_path(repo)
    if not os.path.exists(ttf):
        # a scratch tree without the game font: uniform estimates (tests);
        # a real import always has the bundled ttf
        _EM = FONT_SIZE
        known = {}
    else:
      try:
        from PIL import ImageFont
        f = ImageFont.truetype(ttf, int(FONT_SIZE))
        for cp in range(0x20, 0x10000):
            try:
                known[cp] = round(f.getlength(chr(cp)), 2)
            except Exception:
                pass
      except ImportError:
        upem, advances = _sfnt_advances(ttf)
        scale = FONT_SIZE / upem
        known = {cp: round(adv * scale, 2) for cp, adv in advances.items()}
    globals()["_EM"] = FONT_SIZE
    latin = [w for cp, w in known.items() if 0x20 <= cp <= 0x7E]
    globals()["_avg"] = round(sum(latin) / max(len(latin), 1), 2) if latin else 5.0
    widths = {}
    for cp in range(0x20, 0xFFFE):
        if cp in (0x7F,):
            continue
        if cp in known and known[cp] > 0:
            widths[cp] = known[cp]
        else:
            cat = unicodedata.category(chr(cp))
            if cat.startswith("C"):
                continue  # control chars have no glyph
            if unicodedata.east_asian_width(chr(cp)) in ("W", "F"):
                widths[cp] = _EM
            elif cat.startswith("M"):  # combining marks: rendered over the base
                widths[cp] = 0.0
            else:
                widths[cp] = _avg
    widths[0x0A] = 0.0  # \n renders as a line break
    return widths


def main():
    import json
    import sys
    repo = sys.argv[1] if len(sys.argv) > 1 else os.getcwd()
    w = build_font_widths(repo)
    total = sum(w.values()) / max(len(w), 1)
    print(f"{len(w)} codepoints, avg {total:.2f}px, em {_EM}px, avg latin {_avg}px")
    print(json.dumps({chr(k): v for k, v in list(w.items()) if 0x20 <= k < 0x7F}, ensure_ascii=False)[:400])


if __name__ == "__main__":
    main()
