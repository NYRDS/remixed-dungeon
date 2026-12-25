# Prompt: complete l10n.nyrds.net into a site usable by humans and agents

Paste everything under "The prompt" to the executing agent. The prompt is self-contained: it carries the verified defect list, the order of work, the rules and the acceptance checks, so the agent does not need this session's history.

- Umbrella issue: bd `3wm6` (children are the tickets below; parent epic `3w6j`).
- Design with Mike's rulings: `docs/l10n-site-design.md` (read the Decisions table first - do not relitigate them).
- Source reports: Manifold articles `rpd-l10n-qa-0.1.0` (qwen-qa, two rounds) and `grok-qa-l10n-nyrds`; every item below was re-verified on 2026-12-26 by API probes and an opencli browser pass.

---

## The prompt

You are completing the Remixed Dungeon translation site **https://l10n.nyrds.net** (v0.1.0) so that two kinds of users can do real work in it: a human translator in a browser, and an agent loop through the API. Today the site is read + preview only for humans, and its work queue gives agents no text to translate from. Your job is the code, the tests, the QA and the deploy - end to end.

Work in `/home/mike/StudioProjects/remixed-dungeon` on `master`. Track every step in `bd` (`/home/mike/go/bin/bd`; it is not on PATH); umbrella issue `3wm6`, claim tickets with `bd update <id> --claim`, close them when done.

### 1. What the site is

- Code: `tools/l10n_site/` - `site.py` (router, pages, API, one stdlib-only file, SQLite), `checks.py` (validation, families, surface budgets), `build_db.py` (importer from the game's `values*/strings_all.xml`), `exporter.py` (accepted state back to git), `source_sync_job.py`, `spellcheck_worker.py`, `font_widths.py`, `tests.py` (self-test suite: builds a scratch repo + DB, starts the server, exercises endpoints).
- The site is the source of truth for accepted translations; git receives them through the exporter. Agents write through a GET-friendly API with `request_id` idempotency and `dry_run=1`; the one POST door is `/mcp`. Contract files: `/llms.txt`, `/AGENTS.md`, `/openapi.json`, `/agent-card.json`, `/mcp-doc`.
- Keep the architecture: stdlib only, server-rendered HTML complete without JS (scripts may only add progressive enhancement), no client-side state as the single source of truth, no third-party assets or fonts loaded from other origins.

### 2. Verified defects - your work list

Order = priority. Do the P1 trio first, together they are what makes the site unusable.

**P1 - the site cannot be worked in**

| bd | Defect | Where / what to change |
|---|---|---|
| `njhw` | Agreement variants (`Char_*_m/f/n`, ~11-12 per locale) cannot be filled correctly: the EN value is the alias `@string/Char_Hit`, `structure_checks` treats that literal as plain text, so a slotted proposal is REFUSED and a slot-less one passes clean. `en_width` is measured on the alias. `/api/unit` does not expose base key/text + role although the HTML page shows them. | Resolve `@string/` aliases to the base EN text before structure and budget checks, in `unit_en_text` consumers, `/api/unit` and the work queue; expose `base`, `base_text`, `role` (suffix) in the JSON unit; keep EN itself read-only for these keys. |
| `qpju` | `/api/work` returns `en:null`, `ref:{}` (also with `ref=ru`) and the HTML `/work` page shows empty English/reference columns with `0px` for humans too. `count` is the page size, `limit` silently caps at 200, no total, so queue depth is unknowable. | `do_work` joins `texts` on `substr(units.accepted,1,16)`; every other query goes through `variants.text_hash` - fix the join. Return `total` and `has_more` (or `offset`/`next_offset`); document the 200 cap; make the HTML page show real EN and reference text. |
| `rfm2` | Surfaces are inferred from the key suffix (`SURFACE_RULES` in `checks.py`): any default key is a "hard" 130px label, so the ru over-budget queue is 200 units of which 188 have the English original itself over the limit (e.g. `BlackSkullOfMastery_Title` EN 671px vs 150). New proposals on such keys are refused for an overflow the original has. | Add per-key surface overrides (a DB column the maintainer can set, already supported by `declared_budget`); when EN itself is over the limit the finding is a warning, not a hard error; give long free-form text (scene descriptions, hero speech, dialogue) a non-clipping surface; split the over-budget queue into "EN also over" (not work) and genuine overflow (work). Re-derive budgets with `build_db.py`. |

**P2 - agent loop and contract**

| bd | Defect | Where / what to change |
|---|---|---|
| `ggrp` | `llms.txt` promises `?format=json` and `Accept: application/json` on every read endpoint; `/work`, `/unit`, `/lang/<x>`, `/activity`, `/review`, `/leaderboard`, `/glossary`, `/identity` return HTML. `/mcp` has no `initialize`/`tools/list`, errors return `id:null` and `-32000` for an unknown method. | Honour `negotiate()` on the pages (serve the same JSON the `/api/*` twin returns) and list `/api/review`, `/api/moderate`, `/api/glossary`, `/api/export_state` in the contract docs where missing. `/mcp`: echo the request `id` on errors, use `-32601` for unknown methods and `-32602` for bad params. Then one decision from Mike (ask before building): make `/mcp` a real MCP endpoint (`initialize`, `tools/list`, `tools/call`, JSON-RPC response envelope) - recommended, since standard clients cannot connect today - or keep it a custom mirror and rename/describe it honestly. |
| `bw0k` | (a) A no-op proposal (identical to the accepted text) gets verdict `clean` with only an info `no_op`; an agent obeying "submit only what passes clean" will submit it. (b) Three EN keys are empty in git (`HeroSubClass_DescNone`, `WndDonate_rubyDonateText2`, `DevourBuff_Info`): shown as missing in all 21 locales and as ghost git variants with empty text; 4 of ru's 7 missing units are EN-blocked. (c) Activity event `git_diverge` (`diverged_units:1`) names no unit. | (a) no-op -> warning at preview, refused on a real submit. (b) Mark units whose EN source is empty as `blocked_by_source`, hide them from work queues, drop empty-text variants from display; whether the three EN keys get real English text or are removed is Mike's call - ask, with the usage sites. (c) Record and list the diverged keys. |

**P2 - the human path**

| bd | Defect | Where / what to change |
|---|---|---|
| `wmw3` | The unit form is "check (dry run)" only; after a passing check the page says "passes - submit below" and below is the same form. Variants show "score 0 (0↑/0↓)" with no vote controls. The identity token has no session: it must be hand-edited into the URL, and the comment form's hidden `token` input is empty. `/review` is a maintainer-only JSON list of identities - no pending-proposal queue, no accept/reject. | Build the write path in HTML: a real **Submit** button that appears on a passing check (POST form with token, mode, note, `request_id`), vote up/down links per variant (POST, then redirect), comment with a visible token field that works. Give humans a session: a `Set-Cookie` (`HttpOnly; SameSite=Lax; Secure`) set on `/identity` after a claim or a token entry, read by `get_identity` as a third source after header and query string; keep the token in the URL working for agents. Protect every state-changing POST with the session cookie (no CSRF token needed while the cookie is `SameSite=Lax` and the action needs it). Review view: list pending proposals and pending identities with accept/reject buttons for maintainers. |
| `l131` | No search anywhere (translators think in text, not keys; `/api/work?key=` is silently ignored). Work page shows the first 50 with no next/prev (he has 1500 missing). Unknown key returns a raw JSON 404 blob to a browser. he/ar pages are `<html lang=en>` with no `dir=rtl`. | Add a search box (SQLite FTS over keys, EN text and the current locale's text - the design already reserves FTS for this) on every page and `/search?q=&lang=`. Pagination links (prev/next/first/last with the total) on the work page. Content-negotiated errors: HTML error page with a search link for browsers, JSON for `format=json`/`/api/*`. `<html lang=<locale> dir=rtl|ltr>` per locale (rtl: `he`, `ar`), RTL alignment for the locale's own text column; do not force RTL on the whole page for LTR reference columns. |

**P2 - verification owed**

| bd | Task |
|---|---|
| `2128` | The write path has never been exercised end to end: extend `tests.py` to cover propose (stored) -> votes -> acceptance at +2 -> a `pending` identity waiting in the moderation queue -> moderate accept/reject -> contest on a downvote -> `/api/export` matching the accepted state -> rate limits and `request_id` idempotency on real writes -> stale marking on an EN change. Then run one scripted pass on the live site under a QA identity (`site.py --mint`), on a throwaway key, and clean up after yourself or mark the test data in a comment. |

**P3 - polish**

| bd | Task |
|---|---|
| `rwsc` | Empty "recent activity" heading on a quiet locale; stray empty "width: (derived)" line on the unit page; the design's "top contributors" and "needs a native speaker" filter on the dashboard; home "work queue" link hard-wired to `lang=ru`; responsive CSS - check every page at 360px width; glossary is "empty yet" and API-only while unit pages send translators to it. |
| `imwq` | Activity "data" column is raw escaped JSON - render it as words per event kind; EN pages say "propose a variant" although EN is suggestions-only. |

### 3. Rules

- Read `docs/l10n-site-design.md` before touching validation, voting, karma or identity. The Decisions table is Mike's; `docs/nlg-language-aware-text.md` is the runtime NLG model the families follow.
- Every change to `checks.py`, the router or a page gets a test in `tests.py`. Run `python3 tools/l10n_site/tests.py` after every change; the suite must be green before you move on.
- Any new or edited UI string goes through the local LanguageTool before you ship it: `POST http://10.10.10.43:8010/v2/check?language=en-US&level=picky` with `text=...` (bypass the proxy with `curl --noproxy '*'`). Triage the matches; fix real typos only.
- API compatibility: do not rename or remove a response field that `/llms.txt`, `/openapi.json` or `tests.py` promise. Add fields; change shapes only with a note in `/llms.txt`.
- Deploy: the site runs on dot35 as a systemd unit next to flatboard, behind the same doors, with a DB backup before every deploy. Find the existing unit and deploy steps before the first deploy (service notes, shell history, `systemctl` on the host); if you cannot find them, ask Mike - do not invent a deploy path. Take the backup first, deploy, then run the live checks.
- Access the site and Manifold through the proxy from this machine: `export https_proxy=http://192.168.55.75:3128`. Without it any response over ~16 KB stalls. The browser QA needs Chrome with the OpenCLI extension (`opencli doctor` green).
- Commit on `master` with the repo's message style (`l10n site: <what>`), one commit per ticket where practical, push before you finish; `bd dolt push` after ticket changes. Never stage the unrelated untracked directories in the repo root (`rundir*`, `jumpy-rat/`, `wiki-data` submodule changes).

### 4. Acceptance - prove each one, then close the ticket

Agent path (curl through the proxy):

1. `GET /api/work?lang=he&limit=5` - every unit carries non-empty `en` text and a width above 0; `ref=ru` fills `ref.ru` where ru has an accepted text; the response carries a `total` near 1500.
2. `GET /api/propose?key=Char_Hit_m&lang=ru&text={0} бьёт {1:obj}&mode=agreement&dry_run=1` - verdict `clean`; the same text with a missing slot - `refused`. `/api/unit?key=Char_Hit_m&lang=ru` shows the resolved base text, not `@string/Char_Hit`, plus `base` and `role`.
3. `/api/work?lang=ru&status=accepted&over_budget=1` no longer lists units whose EN width exceeds the limit; a proposal on `BlackSkullOfMastery_Title` is not refused for width.
4. `/work?format=json` and `Accept: application/json` on `/work` return JSON; `/mcp` errors echo the request id.
5. A no-op proposal returns a non-clean verdict at preview.

Human path (opencli, as a user - `opencli browser l10n open <url>`, then `state`, `fill`, `click`, `screenshot`):

6. Claim an identity -> the token is remembered: propose on a unit page with the **Submit** button, vote on a variant, post a comment - all without editing the URL.
7. From `/lang/he` reach the second page of the missing queue through visible links; search for "Close" by text and land on `Wnd_Button_Close`; an unknown key shows an HTML page with a search box.
8. `/unit?key=<he key>&lang=he` is `lang=he dir=rtl` with the Hebrew text right-aligned; screenshots at 360px and 1280px width show no horizontal overflow on home, work, unit and identity pages.
9. `/review` as a maintainer lists pending proposals with accept/reject.

Final: `tests.py` green, all ten tickets closed with the evidence command or screenshot in the ticket notes, pushed, and a short report to Mike: what shipped, what you had to decide, what is still open.

### 5. Decisions that are Mike's - ask, do not guess

- Real MCP handshake on `/mcp` (recommended) or keep the custom JSON-RPC mirror.
- The three empty EN keys: real English text, or removal.
- Human session cookie in addition to the URL token (recommended above; the design only names the URL/header token).
- Anything that changes voting thresholds, karma, rate limits or what "vetted" may do.
