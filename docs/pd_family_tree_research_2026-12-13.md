# Pixel Dungeon family tree research — what to borrow into Remixed (2026-12-13)

Research round bd `remixed-dungeon-xmbv`. 24 repos obtained (shallow clones, `/tmp/pd_forks/`),
8 parallel analysis streams, every claim below anchored in code (file:line) or a fetched public
counter. Question: **what unique features are worth borrowing into Remixed Dungeon**, with the
long-term goal of making RPD the most popular fork and overtaking Shattered.

---

## 1. The family tree

```
watabou/pixel-dungeon (2012, GPLv3, 4013★, OSS last push 2019)
├─ Remixed Dungeon (NYRDS, 2014 → ALIVE) ................... direct watabou-lineage fork — Shattered's SIBLING, NOT a Shattered child (§8 round 3)
├─ Shattered PD (00-Evan, 2014 → ALIVE v4.0.3) ............ the dominant branch
│  ├─ Rat King PD2 (Zrp200, ALIVE 2025)
│  ├─ Darkest PD (egoal, ALIVE 2026, Kotlin rewrite)
│  ├─ Magic Ling PD (LingASDJ, ALIVE, 363k LOC — largest measured)
│  ├─ Re-ARranged PD (Hoto-Mocha, ALIVE)
│  ├─ Experienced PD Redone + Summoning PD (TrashboxBobylev, 2024)
│  ├─ Cursed PD (Smujb, via own "Yet Another Shattered", dead 2022)
│  ├─ Overgrown PD (AnonymousPD, dead 2019)
│  ├─ Unleashed PD (FthrNature, dead 2015)
│  ├─ Sandbox PD (AlphaDraxonis, ALIVE — in-game map editor)
│  ├─ Shattered-MP client+server (pixel-dungeon-multiplayer, ALIVE — working multiplayer)
│  └─ TooCruel PD (juh9870)
├─ Yet Another PD (ConsideredHamster — watabou-based, frozen 2016-era code)
├─ Sprouted PD (dachhack, 2014-16, GPL-2.0-only, GitHub repo stripped to README)
│  └─ SPS-PD (hmdzl001, alive until 2024, 236k LOC)
└─ Skillful PD (bilbolPrime, ALIVE, commercial Steam+Play — watabou-lineage rebuild)
```

Hybrid edges: Magicling merges code from 5+ forks (incl. Cursed's author as advisor); Darkest
merges PD+Shattered; SPS merges sprouted+shattered+skillful+**Remixed**+unleashed. NOTE: Remixed
sits outside all of these — it shares no code with Shattered (disjoint codebases since 2014), so
every "borrow" in §6 is a clean-room re-implementation into RPD's lua/json architecture, never a
Shattered code port.

## 2. The scoreline (popularity, fetched 2026-12-13)

| metric | Shattered | Remixed |
|---|---|---|
| Google Play installs | **5M+** | **1M+** |
| Play rating / reviews | 4.6★ / 175K | 4.4★ / 29K |
| GitHub stars | 6961 | 300 |
| iOS App Store | live, 4.886★, 4309 ratings | **absent** |
| Steam | $9.99, 92% Very Positive (892 reviews) | absent |
| F-Droid | **live (v4.0.3, Nov 2026)** | **absent — despite shipping an fdroid flavor** |
| Releases last 12mo / median gap | 3 / 122 days | 40 / 2 days |
| Official Discord | none *branded* official (Evan: "moderating a big public discord is a nightmare" — Steam discussion), but Evan **founded and solely owns** the Pixel Dungeon Discord (server 296399356196552705, Mar 2017, ~6.8K members) — Shattered's **de-facto Discord** (ownership per Mikhael, server member), and it **formally bans generative-AI-made PD versions since 2026-07-22** (§7.8) | 1,464 members (largest fork-run Discord) |
| Maintainers | 1 (00-Evan) | NYRDS team |

Delisted from Play: Darkest PD, YAPD (verified 404 against their repo applicationIds) — their
audiences are floating. All 18 checked repos are GPL-3.0 **except Sprouted (GPL-2.0-only)**:
borrow *ideas* freely from the whole tree, but do not copy code from the sprouted lineage
without a license review.

## 3. Vanilla baseline (watabou, the family's zero point)

33 mobs + 9 NPCs, ~137 concrete items, ~30 buffs, 4 heroes × 2 subclasses, 5 regions + 5 boss
arenas, 8 traps, 8 plants, 4 single-variant questlines, 11 enchants + 11 glyphs **with no curse
concept**, alchemy = 1 pot (no recipes/energy), score = one formula, ~34 badges, **zero
talents/challenges/dailies**. (Counts from `$V/…` file listings, pd-base clone.)

## 4. Content-scale comparison (counted per repo, method = class-file listings)

| fork | java LOC | mobs | items | heroes/sub | signature system |
|---|---|---|---|---|---|
| vanilla | 40.8k | 33 | ~137 | 4/8 | — |
| shattered | 166k | ~90 | ~330 | 6/12 | 142 talents, alchemy 2.0, dailies |
| **remixed** | 92k java + 37k lua | 126 descs | 227 lua | **9/13** | modding, town, side biomes |
| magicling | 363k | 224 | 607 | 6/13 | daily server, LAN MP, plots |
| sps | 236k | ~160 | 759 | 9/17 | class skills, pet eggs, weather |
| arranged | 250k | 79 | 531 | **12/36** | **488 talents/4 tiers**, guns |
| exp-redone | 208k | 71 | 403 | 6/11 | NG+ cycles, energy currency |
| darkest | 78k (Kotlin-first) | 84 | 347 files | 6/16 | pressure, ghosts/epitaphs |
| skillful | 181k | 107 | 211 | 6/— | 128 skills, mana, essences |
| exp(lineage sprouted) | 137k | ~80 | ~313 | 4/5 | stat allocation, pocket worlds |
| summoning | 187k | 77 | 408 | 5/10 | attunement budget, minions |
| cursed | 109k | 61 | 440 | 5/— | elemental damage table |
| rkpd2 | 161k | 69 | — | 6+RatKing | polymorph ally hero |
| sandbox | 316k | — | — | — | 64k-LOC in-game editor |
| yapd | 60k | 42 | ~100 | 4/8 | off-hand slot, guard/parry |
| moonshine | 108k | ~40 | 240 | 4/8 | guns+attachments, key rebinding |
| overgrown | 91k | 38 | 422 files | 4/8 | descriptor-parameterized mobs |

Observation: RPD's lua/json entity layer is the **highest content-throughput architecture in the
family** (227 items in 37k lua LOC vs 236k-LOC SPS's 759 hardcoded items ≈ same item class count
at 1/6 the code). What RPD lacks is not content volume — it is the **retention systems** layer.

## 5. What Remixed already has (census, bd xmbv census stream)

9 heroes/13 subclasses (data-driven `heroesDesc/*.json`), 227 lua items, 90 mob scripts, 62 lua
buffs, 21 locales, 710 `@LuaInterface` java bindings, quest framework (~8 questlines), alchemy
(17 recipes + VileEssence catalyst), pets/allies/party AI, town hub (10 NPCs), 10 combat biomes
incl. spider/necropolis side-branches, **10 challenges + 4 facilitations, 61 badges, local
rankings + Play Games achievements**, deterministic-seed groundwork (`Dungeon.forceNextGameSeed`),
LuaTaskEngine (off-thread lua compute), per-viewer FOV groundwork (MP step 3a), web mod editor +
in-game mod browser (mods2.json catalog), android (googlePlay/ruStore/fdroid flavors) + desktop +
headless; html module commented out. Absent: talents, dailies, runestones, curse content,
brews/exotics, crafting, skill trees, hunger variants, online leaderboard, iOS.

## 6. THE BORROW LIST (ranked; cost class for RPD's architecture)

### Tier S — retention engines (this is why Shattered wins)

**S1. Talents — 4-tier per-class build system** (shattered `actors/hero/Talent.java`, 1,223 L).
Structure: 4 tiers unlocked at levels {2,7,13,21}; T1-T2 per class, T3-T3/T4 per subclass, 2-4
points each; ~142 player talents; stored as per-hero map in the hero bundle
(`Talent.java:438,962,971,1073`); effects = `hero.hasTalent()` checks inside items/buffs;
Metamorphosis scroll swaps a talent mid-run. *Why:* build variety per run is Shattered's
retention engine (§B4); RPD's 9 heroes currently end their build choices at subclass.
*COST: MEDIUM* — java progression framework + window UI; talent effects route into RPD's existing
lua buffs/hooks. Data surface should be json/lua, not enum — arranged's 488-talent enum
(`Talent.java:165-790`) shows enums don't scale.

**S2. Daily + seeded runs** (shattered v4.0: `Dungeon.seedForDepth(depth,branch)` :418-431, RNG
generator **stack** `SPD-classes/utils/Random.java:47-68`, enterable 9-char seed codes
`DungeonSeed.java:16-24`, daily = day-timestamp seed offset so dailies never collide with user
seeds `Dungeon.java:217-235`, replay-yesterday mode, daily score history; magicling went further:
**daily server** — node/Express + SQLite + replay *validation* + web leaderboard
`server/daily/app.js`, client `services/daily/DailyServiceImpl.java:26`, conduct-based scoring
`Conducts.java`). *Why:* the strongest known retention mechanic in the family; RPD already has
`forceNextGameSeed` groundwork. **The un-copyable twist: daily runs on modded content** — nobody
else in the family can do this; it converts RPD's mod ecosystem into a retention loop.
*COST: MEDIUM* — determinism audit (lua RNG paths), seed UI, then a small server (RPD already
operates web infra).

**S3. Score breakdown 2.0** (shattered `Rankings.calculateScore()` :196-256: progress + treasure
+ explore% + boss + quest components with caps, × win mult × 1.25^challenges; live
`WndScoreBreakdown` :36-69; ~25 tracked Statistics fields). *Why:* transparent optimization
targets turn rankings into a checklist players chase. *COST: CHEAP* — RPD has local rankings
already; formula + window only.

**S4. Guidebook / Document system + Catalog + Bestiary** (shattered `journal/Document.java:64-111`
page state machine; guidebook pages drop as loot when systems unlock `GuidePage.java:36`;
`Catalog.java:127-183` item-seen flags, `Bestiary.java:187-214` kill counters; journal badges
unlock even in seeded runs). *Why:* onboarding-as-content; completionism loop; RPD has 21 locales
to localize lore into. *COST: CHEAP.*

**S5. NG+ / post-victory modes** (shattered Ascension challenge: per-mob HP/dmg multiplier table
`AscensionChallenge.java:70-100`; exp-redone dungeon **cycles**: same hero restarts at floor 1
with virtual depth escalating ×6 tiers `Dungeon.java:342,374 escalatingDepth()` — loot/exp/gold
formulas all read it). *Why:* RPD runs end at the Amulet; the two most-grinded forks built their
entire identity on post-victory continuation. *COST: CHEAP-MEDIUM.*

### Tier A — systems depth (combat/build variety)

**A1. Alchemy energy economy + brews + exotics + runestones** (shattered `Recipe.java:174-215`
36 recipes; energy values per item `ExoticPotion.java:120-122`, EnergyCrystal refundable —
independently reinvented by exp-redone as the hub currency of its grind loop; 6 thrown AoE brews,
12 exotic potion/scroll sidegrades, 12 runestones `items/stones/`). RPD already has alchemy UI +
catalyst — this is the natural next step. *COST: CHEAP* (lua items + recipes json).

**A2. Curses — negative enchant/glyph layer** (shattered 9 weapon + 7-8 armor curses
`items/weapon/curses/`, `items/armor/curses/`; unidentified "?" until removed; CurseInfusion
spell converts a curse into +upgrade level — risk/reward inversion). RPD has 11 enchants + 10
glyphs, all positive. *COST: CHEAP* (lua buffs on the existing enchant/glyph slots).

**A3. Per-class active skill with cooldown (+ optional mana)** — three forks converged on it
independently: SPS `items/skills/ClassSkill.java:47-77` (factory per class, SkillCharger buff,
20-turn cooldown), Skillful (128 skill classes, mana pool `Hero.java:226-251`, gridded trees,
skills even for mercenaries and champion mobs), shattered (18 hero abilities + 30 cleric spells).
For RPD: one active per subclass, effect in lua, shared java quickslot+cooldown hook; mana is a
single hero resource field (sprouted `Scroll.java:146-157` shows MP-gated scrolls + spell scaling
off `magicLevel`). *COST: MEDIUM* (one java hook + lua effects; skip trees for v1).

**A4. Summon budget + minion roles** (summoning PD: attunement = live-minion cost budget growing
via talents `Hero.java:167,177`; MinionClass taxonomy DEFENSE/MELEE/MAGIC/RANGE/SUPPORT
`Minion.java:23`; per-tier stat tables `MinionBalanceTable.java:5`). RPD already has pets/allies/
party AI — this is the anti-spam + composition layer it lacks. Also from same fork: **maxLvl
spawn gating** (`Mob.java:109`, `Bestiary.java:23-35` removes spawn candidates when hero level >
mob maxLvl+2, EXP zeroed past cap) — fixes high-level hero trivializing side biomes. *COST:
CHEAP-MEDIUM* (lua fields + spawn filter).

**A5. Elemental damage/resist table** (cursed `Element.java:66` — ~18 elements, each auto-inflicts
a status, contextual rules; per-mob resist maps IMMUNE/PARTIAL/VULNERABLE `Element.java:277-328`,
`FireDrake.java:70-74`; darkest's cleaner vocabulary: `Damage.kt:13` Type NORMAL/MAGICAL/MENTAL +
Element enum + Feature flags). For RPD: keep the existing damage pipeline, add resist multipliers
as mob-descriptor json fields + an element tag on lua buffs. *COST: CHEAP* for the data layer
(resist fields), MEDIUM for full typed-damage plumbing.

**A6. Trinkets** (shattered 17 passive modifier items, one equipped, alchemy-energy-upgradable,
`Trinket.java:33-69` + hooks inside other systems e.g. `Hunger.java:93`). Cheap tuning knobs that
touch every system. *COST: CHEAP-MEDIUM.*

**A7. Champion enemies** (shattered `ChampionEnemy.java:97-118`: 6 elite variants, spawn ratio
1/8→1/6 with depth; skillful adds champion *skills* `ChampionSkills.java`; SPS has U-tier upgraded
bosses). Elite mobs are pure json/lua in RPD. *COST: CHEAP.*

**A8. Pressure/stress system** (darkest `Pressure.kt:24`: 4 stages CONFIDENT→COLLAPSE; builds
with depth and darkness×midnight via in-game clock `Statistics.Clock`; CONFIDENT +10% dmg,
COLLAPSE scaling PURE damage; perk-modifiable). A unique identity mechanic no other fork has —
would give RPD's Darkness challenge and town/day cycle a spine. *COST: CHEAP-MEDIUM* (lua buff +
java hooks only if MENTAL damage type is wanted).

### Tier B — content frameworks & structural ideas

**B1. Plot/dialog framework** (magicling `custom/utils/plot/Plot.java:8` stepped state machine +
WndDialog + bundle persistence; **38 concrete plots** incl. branches). Maps onto RPD's
`quest.lua` + existing windows. *COST: CHEAP-MEDIUM.*
**B2. Journal-page pocket worlds / boss-key portals** (sprouted `OtilukesJournal.java:47-141` 9
collectible pages unlock sokoban/vault/dragon pocket levels; 14 boss-key portal branches
`Dungeon.java:725-746`). RPD has side biomes; the collectible-unlock layer is the missing loop.
*COST: MEDIUM.*
**B3. Chamber modular subdungeon** (arranged 14 self-contained challenge-room classes
`levels/templeChambers/`). Pick-and-mix vault biome from RPD's own level framework. *COST: MEDIUM.*
**B4. Level-up stat allocation** (sprouted `WndLevelUp.java:48-148`: STR/MAGIC/SPEED points per
level; pairs with A3's mana as a magic-power axis). *COST: MEDIUM.*
**B5. Pet eggs + pet leveling** (SPS `items/eggs/Egg.java`, hero-attached petLevel/petExperience
`Hero.java:259-260`, stat formulas in `PET.java:96`). Acquisition loop for RPD's pets. *COST: CHEAP.*
**B6. Guns with attachments** (moonshine `Gun.java:41-260`: ammo stacks, reload, AttachManager,
barrel/lock attachments; arranged extends with 3 mod slots `Gun.java:55-130`). RPD already has
bows/crossbows/arrows — a fire-arm archetype is differentiation, attachments could generalize to
all weapons. *COST: MEDIUM.*
**B7. Off-hand equipment slot** (YAPD `Belongings.java:48-91`: weap2 = dual-wield OR shield OR
ranged ammo; guard/parry defense model `Hero.java:469-518`, `Char.java:170,194`). The one true
engine mechanic nobody else combined. *COST: COSTLY* (java Hero/equipment engine).
**B8. Cross-run unlock meta** (SPS `GiftUnlocks.java` 25 account-wide unlocks; SPS skins
`Skins.java:22-43` — RPD already HAS an accessories system + IAP: skins are a revenue-fit).
*COST: CHEAP-MEDIUM.*
**B9. Small content wins**: donation altars w/ cursed-donation punishment (unleashed
`Donations.java`, `AltarPainter.java`), enemy→ally polymorph (rkpd2 `Ratmogrify.java:44-118`),
usable remains from your corpse (rkpd2 `RemainsItem.java:46-64`), boss treasure bags (exp-redone
`TreasureBag.java:37`), weapon blueprints + potion pills (arranged `BluePrint.java:54`,
`Potion.java:613`), descriptor-parameterized mobs (overgrown `LivingPlant.java:42` — free in RPD's
json+lua), weather blobs (SPS `actors/blobs/weather/`). *COST: CHEAP each.*

### Tier C — platform/engineering

**C1. MP architecture pattern** (SPD-MP: server-authoritative full sim, clients are renderers;
per-viewer `SerializationContext(observer)` presentation-action streaming — 78 action types,
newline-JSON TCP, mDNS LAN discovery + relay; hero-per-uuid persistence, join/rejoin,
pause-when-empty; input replayed through vanilla UI APIs `ClientThread.java:140-290`; client
actor-thread decoupled from render thread `GameScene.java:650-698`). Their 19k LOC of glue exists
because Shattered content is hardcoded classes — **RPD's id-addressable json/lua entities cut the
serializer fleet**; RPD's per-viewer FOV groundwork IS their `UpdateFovAction`. Do not port the
tree; port the shape onto LuaTaskEngine. Honest gaps: no prediction (LAN-first), no auth, no
content mods over the wire (RPD must solve the latter or restrict MP to vanilla floors; their
full-map snapshot fallback is the pattern for modded floors). *COST: COSTLY but de-risked.*
**C2. Mod-editor upgrades** (sandbox: command-pattern undo w/ per-type action parts + 50-step
stacks `Undo.java:12-117`; generate-then-edit templates with scoped RNG
`CustomLevel.java:110-180` — dovetails with RPD's deterministic seeds; Zone region-rule map
`Zone.java:32-62`; `@NotAllowedInLua` allow-list enforcement `LuaRestrictionProxy.java` as the
security pattern for RPD's lua surface). *COST: CHEAP-MEDIUM.*
**C3. Desktop key rebinding UI** (moonshine `WndKeymap.java:39-244`). *COST: MEDIUM.*
**C4. In-game changelog scene** (moonshine `ChangesScene.java`; shattered ships a full changelist
browser). With RPD's 40 releases/yr this is high-leverage polish. *COST: CHEAP.*
**C5. In-game seed finder** (arranged `SeedFinder.java:33`; magicling has a headless worker-pool
version `custom/seedfinder/`). RPD's headless module makes this trivial-ish. *COST: MEDIUM.*
**C6. Async social layer** (darkest: your dead run spawns as a DarkSpirit mob in other players'
worlds + epitaphs on graves, consent-gated REST, **class/hero allowlist over decompressed JSON**
`BundleGuard.kt` = the security pattern). The most original social idea in the family; needs a
small server + java serialization. *COST: COSTLY — design ticket.*

Anti-borrows (explicitly): YAPD wand charge-debt hunger costs (quirk), unleashed upgrade-failure
caps (anti-player), SPS full hit/evade/crit stat sheet (rebalances the entire combat model),
arranged/skillful commercial netcode as-is, magicling LAN co-op (WRONG-FIT before C1 pattern
lands), durability grinds (cursed), ByteBuddy lua-subclassing (sandbox — RPD already has 710
bindings).

## 7. Dethroning Shattered — what the data says

Shattered's moat is **not** content volume (RPD, magicling, SPS all out-content it). It is:

1. **Build-depth per run** (6 heroes × 12 subclasses × 142 talents × 18 abilities × 36 recipes ×
   17 trinkets × 9 challenges) — each knob has visible UI and score impact. → *close with S1,
   A1-A7.*
2. **Engineered determinism** → dailies, seeds, replays = a competitive meta. → *S2 (with the
   modded-daily twist only RPD can do).*
3. **Score transparency** → optimization loops. → *S3.*
4. **Platform reach**: Play + iOS + Steam + F-Droid. RPD is Android-only in practice; the
   **F-Droid gap is self-inflicted** (RPD ships an fdroid flavor but is not published; Shattered
   joined F-Droid Nov 2026). Desktop is built but under-distributed; html module sits commented
   out. iOS/Steam are long-term. → *platform tickets.*
5. **Coherent polish cadence** (122d median release = every release is an event; onboarding as
   content). RPD's 2d-median beta stream is invisible to store browsers — needs release notes
   surfaces (C4) and versioned "event" releases alongside the beta stream.
6. **Community gravity**: r/PixelDungeon ~26K + r/shatteredPD + Mastodon; Evan runs no
   *officially-branded* Discord but owns the de-facto one (Pixel Dungeon server, ~6.8K, now
   AI-hostile, §7.8). RPD runs the largest *fork-run* Discord (1,464) and can compound: mods →
   daily modded seeds → ghosts/epitaphs (C6) are all *social* retention mechanics Shattered
   structurally cannot copy quickly (no modding, no server infra).
7. **Market timing**: darkest + YAPD delisted from Play; sprouted/SPS/unleashed/cursed/overgrown
   dead. The floating grind-fork audience (sprouted lineage = the historically most-grinded
   branch) responds to NG+ cycles, portals/pocket worlds, pet loops — Tier S5/B2/B5 targets it
   directly.
8. **Community climate — Shattered's de-facto Discord walls off AI (2026-07-22)**: the Pixel
   Dungeon server (296399356196552705, ~6.8K members) is Evan-founded and Evan-sole-owned
   (ownership per Mikhael, server member) — with no official-branded Discord it functions as
   Shattered's social space, and Shattered being the de-facto default PD makes it the family's
   center of gravity. That space formally banned generative-AI PD versions. Owner-side
   announcement (2026-07-22,
   discord.com/channels/296399356196552705/543932179571277834/1529483421649211474): *"AI content
   has always been banned on this server… we are experiencing a wave of new PD versions being
   created using generative AI… **Pixel Dungeon versions made using generative AI are not
   welcome here.**"* Same post: invite rules removed, invites + 4+-attachment messages blocked
   (anti-spam-bot). Stated driver: big Shattered update gaps always spawn modding waves; heavy
   AI use is the new part — confirmation of the cadence point above (5). Strategic read: the
   moat owner is personally hardening his ecosystem's borders against AI-made competitors —
   from the inside, the fork wave is seen as a real threat. Implications:
   - **Two-tier family climate.** Shattered-space (Evan's server) = blanket ban ("not welcome");
     r/PixelDungeon (~26K, the biggest venue) = **disclosure regime, not a ban**: AI-assisted
     mod posts must carry the dedicated flairs ("AI-assisted Mod Screenshot" / "AI-assisted Mod
     Announcement", including an AI variant of "Dev Announcement") and disclose AI use, while
     "low effort or buggy AI mods" stay banned regardless (mod update thread 1v9xkiy, posted
     before 2026-12-06 by post-id ordering; ongoing community thread 1ydqs5f is
     mixed-to-positive — AI-assisted mods are seen as drawing players to modded PD). Promotion
     through Shattered-space channels is structurally dead for RPD — agent-assisted end to end
     (lua content, translations, this research) — and invites are blocked there anyway. Announce
     surface = RPD's own Discord/TG/VK + Reddit, where u/NYRDS announces must use the
     AI-disclosure Dev Announcement flair and state AI use up front.
   - **The AI-fork wave is capture fuel, not just noise.** Shattered's gaps keep spawning
     one-shot AI forks; the ban concentrates ambitious *human* modding into fewer venues. RPD's
     lua/json modding + web editor + in-game mod browser is the natural landing spot for modders
     who outgrow those forks — the ban does RPD's positioning for it.
   - **Stance (Mike, 2026-12-13): "We are proud to use openweight AI models. Despite anyone's
     opinions on it."** The counter-positioning is not "hand-made despite AI" — it is openness
     all the way down: GPL code, family-derived pixel assets, and a self-hosted **open-weight**
     model pipeline (local llama.cpp/ComfyUI fleet) that anyone can audit and replicate. The
     one-shot slop forks run closed APIs and cannot say that; neither can Evan's ecosystem.
     RPD's 13 years of hand-authored content, human editorial review and quality gates remain
     the visible quality counter-signal to the low-trust wave — but the AI use itself is stated
     proudly, never hedged. Disclosure where platforms require it (Reddit flair) is compliance,
     not apology.
   - **Borrowed-ground fragility**: Evan's server has reported ownership-adjacent drama
     (doxxing-threat allegations, unverified third-party reports) — one more reason RPD's own
     channels are the durable asset, not borrowed ones.

Realistic framing: 5M→ catching up is a multi-year play. The cheapest large-multiplier moves are
platform distribution (F-Droid now, desktop stores, html), the Tier S retention systems, and
making the mod ecosystem a first-class storefront. Ratings gap (4.4 vs 4.6) closes with the
onboarding/pillars above, not with content volume.

## 8. Method & caveats

Clones: `/tmp/pd_forks/*` (shallow, depth 1; sprouted via esunsatyr gradle mirror because
dachhack's repo was stripped; mp-server cloned by the MP analysis stream). Counts are file-listing
based (concrete classes ≈ files − abstract bases) — approximate ±10%, methods stated per stream.
Line numbers verified at each repo's HEAD on 2026-12-13. Reddit subscriber counts are stale-2023
(api blocked). Play/Steam/Discord fetched via Tor exit (DPI-filtered direct).
Licenses verified per-repo via GitHub API; sprouted lineage is GPL-2.0-only — ideas-only from
that branch unless relicensed upstream.

Round 2 (same day, Mikhael relay): the original stream's "Official Discord: none found" missed
the Pixel Dungeon Discord entirely — Evan founded and solely owns it (per Mikhael, server
member; he brands no Discord official, per a Steam discussion), so it is Shattered's de-facto
Discord. Scoreline row 2 fixed and §7.8 added. The 2026-07-22 AI-ban quote is from a
members-only Discord message relayed by Mikhael (not anonymously fetchable); server creation
date 2017-03-28 from the snowflake; member count ~6.8K from a public server listing.
r/PixelDungeon policy verified by web search 2026-12-13: disclosure-flair regime (mod update
1v9xkiy + wiki modpost directory), NOT a blanket ban; direct reddit fetches are blocked from
this network, so exact rule text is sourced from search excerpts only.

Round 3 (same day, Mikhael caught the error via Dominowood371's mod catalogue): §1 wrongly
placed Remixed UNDER Shattered. Ground truth, all verified: the NYRDS/remixed-dungeon history
opens with watabou's OWN commits ("Initial commit" 2014-07-26 / "actual source files added"
2014-07-27 — the exact dates watabou's GitHub repo was created and its source migrated there,
api.github.com created_at 2014-07-26T17:34:32Z); first fork work = rodriformiga's translation
commits 2014-08-26 (the multi-language "ML" line — Play app id com.nyrds.pixeldungeon.ml;
Dominowood371's list carries the "ML 1.7.2" codebase as its own branch, parent of Pixel
Ponies!, Remake PD, Pixel Dungeon 2); NYRDS/remixed-dungeon created 2014-12-21 (standalone,
fork network detached). Engine packages remain com.watabou.* to this day; the README
self-describes as "fork of Famous Pixel Dungeon". So Remixed is a direct watabou-lineage fork
and Shattered's SIBLING. The old tree's "2013" founding was unverified and is dropped
(earlier Play/VK presence neither confirmed nor refuted). Engineering consequence stands above:
no shared code with Shattered since 2014 — §6 borrows are re-implementations, not ports.
