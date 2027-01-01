#!/usr/bin/env python3
"""Aggregate jdk.ObjectAllocationSample weights by the game-code frames of
each allocation stack (jfr truncates stacks with `...`, so we attribute on
whatever game frames are visible, and on the allocated objectClass).

Usage: jfr print --events jdk.ObjectAllocationSample FILE.jfr | python3 -I tools/jfr_alloc_top.py [TOP]
"""
import re
import sys
from collections import defaultdict

SKIP_PREFIXES = ("java.", "jdk.", "org.luaj.vm2.", "com.badlogic", "org.lwjgl")

def parse_weight(text):
    mult = 1
    text = text.strip()
    if text.endswith("GB"):
        mult = 1e9
    elif text.endswith("MB"):
        mult = 1e6
    elif text.endswith("kB"):
        mult = 1e3
    elif text.endswith("bytes"):
        return int(float(text[:-5].strip()))
    elif text.endswith("B"):
        mult = 1
    else:
        return int(text)
    return int(float(text[:-2].strip()) * mult)

def main():
    topn = int(sys.argv[1]) if len(sys.argv) > 1 else 25
    weights = defaultdict(int)
    count = defaultdict(int)
    cur_weight = None
    cur_class = None
    frames = []
    def flush():
        nonlocal cur_weight, frames
        if cur_weight is None:
            return
        if frames:
            key = f"{cur_class}  @  " + " <- ".join(frames[:3])
        else:
            key = f"{cur_class}  @  (jdk/luaj frames only)"
        weights[key] += cur_weight
        count[key] += 1
        cur_weight = None
        frames = []
    for line in sys.stdin:
        ls = line.strip()
        if ls.startswith("objectClass = "):
            cur_class = ls.split("=", 1)[1].split(" ")[0]
        elif ls.startswith("weight = "):
            cur_weight = parse_weight(ls.split("=", 1)[1])
            frames = []
        elif ls == "..." or ls == "]":
            flush()
        elif cur_weight is not None and "(" in ls and "." in ls:
            m = re.match(r"([\w$.]+)\.([\w$<>]+)\(", ls)
            if m and not m.group(1).startswith(SKIP_PREFIXES):
                frames.append(f"{m.group(1)}.{m.group(2)}")
        elif ls == "}" :
            flush()
    total = sum(weights.values())
    print(f"total sampled weight: {total/1e6:.1f} MB")
    for key, w in sorted(weights.items(), key=lambda kv: -kv[1])[:topn]:
        print(f"{w/1e6:8.1f} MB  x{count[key]:6d}  {key}")

if __name__ == "__main__":
    main()
