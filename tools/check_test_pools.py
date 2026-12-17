#!/usr/bin/env python3
"""Check that the autoTestAi baked probe pools cover every script-defined kind.

The 12-17 audit found the baked pools had drifted from the script
directories (testBuffPool missed LibrarianTimer/UnsuitableItem,
testObjectPool missed well/portal_gate/king_archive) - kinds silently lost
their only coverage probe. This tool diffs the pools against the script
trees so the drift fails CI instead of passing silently.

Checks:
  testBuffPool  <-> scripts/buffs/*.lua
  plantPool     <-> scripts/plants/*.lua
  testTrapPool  <-> scripts/traps/*.lua
  testObjectPool<-> RemixedDungeon/src/main/assets/levelObjects/*.json
                   (object pool entries are object_desc kind names, i.e. the
                   json filenames; deco entries included)

Deliberate exclusions (documented in autoTestAi.lua too): Sandbox and
CutScene traps wedge the bot in dev/dialog state and stay out of the pool.

Exit codes: 0 = pools in sync, 1 = drift (stale pool entries or uncovered
script kinds beyond the exclusions).
"""

import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
ASSETS = REPO / "RemixedDungeon" / "src" / "main" / "assets"
AUTOTEST = ASSETS / "scripts" / "userServices" / "autoTestAi.lua"

# kinds intentionally absent from the pools (same rationale as the lua
# comments: the bot cannot drive these without wedging, or they are not
# placeable kinds at all)
EXCLUDED = {
    "traps": {
        # dev/dialog wedges (autoTestAi.lua testTrapPool comment)
        "Sandbox", "CutScene",
        # scripts/traps/LevelActor.lua is the trap hook infrastructure,
        # not a triggerable trap kind
        "LevelActor",
    },
    "objects": {
        # portal gate siblings of portalGate (same script, sender/receiver
        # variants need a real portal link to be meaningful)
        "PortalGateReceiver", "PortalGateSender",
        # engine placeholder / non-placeable kinds
        "Unknown",
    },
    "buffs": {
        # Hunger self-attaches on every hero; a forced affect would just
        # stack a second timer on the one the bot already carries
        "Hunger",
    },
    "plants": set(),
}

# lua pool variable name -> (script dir, file suffix, exclusion key)
POOL_MAP = {
    "testBuffPool": (ASSETS / "scripts" / "buffs", ".lua", "buffs"),
    "plantPool": (ASSETS / "scripts" / "plants", ".lua", "plants"),
    "testTrapPool": (ASSETS / "scripts" / "traps", ".lua", "traps"),
    "testObjectPool": (ASSETS / "levelObjects", ".json", "objects"),
}


def extract_pool(name: str) -> list[str]:
    text = AUTOTEST.read_text(encoding="utf-8")
    m = re.search(rf"local {name}\s*=\s*\{{(.*?)\}}", text, re.S)
    if not m:
        raise SystemExit(f"pool {name} not found in {AUTOTEST}")
    return re.findall(r'"([^"]+)"', m.group(1))


def main() -> int:
    drift = False
    for pool_name, (directory, suffix, key) in POOL_MAP.items():
        pool = set(extract_pool(pool_name))
        on_disk = {p.stem for p in directory.glob(f"*{suffix}") if p.is_file()}
        excluded = EXCLUDED.get(key, set())

        stale = sorted(pool - on_disk)
        missing = sorted(on_disk - pool - excluded)

        if stale:
            drift = True
            print(f"{pool_name}: stale entries (no {directory.name}/{name}{suffix}):")
            for kind in stale:
                print(f"  - {kind}")
        if missing:
            drift = True
            print(f"{pool_name}: kinds on disk never probed (add or exclude):")
            for kind in missing:
                print(f"  - {kind}")
        if not stale and not missing:
            print(f"{pool_name}: OK ({len(pool)} entries, {len(on_disk)} on disk)")

    if drift:
        print("\nPOOL DRIFT: the builtin test pools and the script trees disagree")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
