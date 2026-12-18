#!/usr/bin/env python3
"""Surgical method-block remover for the level-class fold (bd 0p9e slice 3).

Usage: fold_level_class.py <file.java> <marker1> [marker2 ...]
Each marker is the method's first line (tab-indented signature, as in the
source). The whole block from the marker line through its balanced closing
brace is removed, plus a preceding @Override line when present.
"""
import sys


def remove_block(src: str, marker: str) -> str:
    idx = src.find(marker)
    if idx < 0:
        raise SystemExit(f"marker not found: {marker!r}")

    # swallow a preceding @Override / annotation line
    line_start = src.rfind("\n", 0, idx) + 1
    prefix = src[:line_start]
    lines_before = prefix.rstrip("\n").split("\n")
    if lines_before and lines_before[-1].strip() in ("@Override", "@Override "):
        line_start = prefix.rfind(lines_before[-1])

    # brace-match from the marker's opening brace
    i = src.index("{", idx)
    depth = 0
    j = i
    while j < len(src):
        c = src[j]
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                break
        j += 1
    end = j + 1
    # eat trailing newline(s)
    while end < len(src) and src[end] == "\n":
        end += 1
        break
    return src[:line_start] + src[end:]


def main():
    path, *markers = sys.argv[1:]
    src = open(path).read()
    for m in markers:
        src = remove_block(src, m)
    open(path, "w").write(src)
    print(f"{path}: {len(markers)} blocks removed")


if __name__ == "__main__":
    main()
