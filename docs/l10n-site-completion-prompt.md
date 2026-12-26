# Prompt: complete l10n.nyrds.net into a site usable by humans and agents

Paste everything under "The prompt" to the executing agent. The prompt is self-contained: it carries the verified defect list, the order of work, the rules and the acceptance checks, so the agent does not need this session's history.

- Umbrella issue: bd `3wm6` (children are the tickets below; parent epic `3w6j`).
- Design with Mike's rulings: `docs/l10n-site-design.md` (read both Decisions tables first - do not relitigate them; the 2026-12-26 table settles the questions this prompt used to leave open).
- Source reports: Manifold articles `rpd-l10n-qa-0.1.0` (qwen-qa, two rounds) and `grok-qa-l10n-nyrds`; every item below was re-verified on 2026-12-26 by API probes and an opencli browser pass.

---

## The prompt

You are completing the Remixed Dungeon translation site **https://l10n.nyrds.net** (v0.1.0) so that two kinds of users can do real work in it: a human translator in a browser, and an agent loop through the API. Today the site is read + preview only for humans, and its work queue gives agents no text to translate from. Your job is the code, the tests, the QA and the deploy - end to end.

Work in `/home/mike/StudioProjects/remixed-dungeon` on `master`. Track every step in `bd` (`/home/mike/go/bin/bd`; it is not on PATH); umbrella issue `3wm6`, claim tickets with `bd update <id> --claim`, close them when done.

### 1. What the site is

- Code: `tools/l10n_site/` - `site.py` (router, pages, API, one stdlib-only file, SQLite), `checks.py` (validation, families, surface budgets), `build_db.py` (importer from the game's `values*/strings_all.xml`), `exporter.py` (accepted state back to git), `source_sync_job.py`, `spellcheck_worker.py`, `font_widths.py`, `tests.py` (self-test suite: builds a scratch repo + DB, starts the server, exercises endpoints).
- The site is the source of truth for accepted translations; git receives them through the exporter. Agents write through a GET-friendly API with `request_id` idempotency and `dry_run=1`; the one POST door is `/mcp`. Contract files: `/llms.txt`, `/AGENTS.md`, `/openapi.json`, `/agent-card.json`, `/mcp-doc`.
- Keep the architecture: stdlib only, server-rendered HTML, no third-party assets or fonts loaded from other origins. **JS for humans is allowed** (Mike, 2026-12-26): a small script may add the live length meter, inline filtering, a remembered session. The rule that bounds it: the site stays fully agent-accessible - every page is complete without JS, and nothing in the agent contract (the GET API, `/llms.txt`, `/AGENTS.md`, `/openapi.json`, tokens by header or query string) ever depends on a script.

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
| `ggrp` | `llms.txt` promises `?format=json` and `Accept: application/json` on every read endpoint; `/work`, `/unit`, `/lang/<x>`, `/activity`, `/review`, `/leaderboard`, `/glossary`, `/identity` return HTML. `/mcp` has no `initialize`/`tools/list`, errors return `id:null` and `-32000` for an unknown method. | Honour `negotiate()` on the pages (serve the same JSON the `/api/*` twin returns) and list `/api/review`, `/api/moderate`, `/api/glossary`, `/api/export_state` in the contract docs where missing. **`/mcp` becomes a real MCP endpoint (decided):** `initialize` (protocol version + server capabilities), `notifications/initialized`, `tools/list` (one tool per API method with JSON-schema input), `tools/call` mapping to the existing handlers, result content as text + structured JSON; errors echo the request `id`, unknown method `-32601`, bad params `-32602`, tool errors inside `result.isError`. Keep accepting the bare method names (`{"method":"unit"}`) for the existing callers such as `source_sync_job.py`. Prove it with a standard MCP client config in `/mcp-doc`. |
| `bw0k` | (a) A no-op proposal (identical to the accepted text) gets verdict `clean` with only an info `no_op`; an agent obeying "submit only what passes clean" will submit it. (b) Three EN keys are empty in git: shown as missing in all 21 locales and as ghost git variants with empty text; 4 of ru's 7 missing units are EN-blocked. (c) Activity event `git_diverge` (`diverged_units:1`) names no unit. | (a) no-op -> warning at preview, refused on a real submit. (b) **Decided:** `HeroSubClass_DescNone` gets `This hero has not chosen a subclass yet.` and `WndDonate_rubyDonateText2` gets `Also unlocks all character classes and additional content.` - both are live in code (`HeroSubClass.java:57`, `WndDonate.java:125`), commit them to `values/strings_all.xml`. `DevourBuff_Info` and `DevourBuff_Name` are dead: remove them from `values/` and every `values-*/strings_all.xml` **only after a rigorous search** for any `Devour` kind (entity descriptors in `scripts/`, `entities/`, `assets/`, java classes, mods' reference to the ids, the `R.java` generated class is not a reference) - the only hit today is the visual effect class `effects/Devour.java`. Exporter-safe edits: keep the other entries byte-identical (expat spans, not a regex rewrite). On the site: a unit whose EN source is empty is `blocked_by_source`, out of every queue, and empty-text variants are not displayed. (c) Record and list the diverged keys. |

**P2 - the human path**

| bd | Defect | Where / what to change |
|---|---|---|
| `wmw3` | The unit form is "check (dry run)" only; after a passing check the page says "passes - submit below" and below is the same form. Variants show "score 0 (0↑/0↓)" with no vote controls. The identity token has no session: it must be hand-edited into the URL, and the comment form's hidden `token` input is empty. `/review` is a maintainer-only JSON list of identities - no pending-proposal queue, no accept/reject. | Build the write path in HTML: a real **Submit** button that appears on a passing check (POST form with token, mode, note, `request_id`), vote up/down links per variant (POST, then redirect), comment with a visible token field that works. **Human session (decided):** a `Set-Cookie` (`HttpOnly; SameSite=Lax; Secure`) on `/identity` after a claim or a token entry, read by `get_identity` as a third source after header and query string; the URL token keeps working for agents. A small script may submit the check live and reveal the Submit button, but the same form has to work from a plain POST without JS. State-changing POSTs require the cookie (or the agent token); nothing state-changing is reachable by a bare GET from a browser. Review view: list pending proposals and pending identities with accept/reject buttons for maintainers. |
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
- Deploy (decided): you deploy yourself whenever `tests.py` is green - no per-deploy approval. The site runs on dot35 (`ssh 192.168.55.35`) as a systemd unit next to flatboard, behind the same doors. Sequence for every deploy: **DB backup first** (`sqlite3 <db> ".backup '<timestamp>.db'"`), install the new `tools/l10n_site/`, restart the unit, check it is up, then run the opencli round on the live site. Find the unit name, the DB path and the install directory before the first deploy (`systemctl list-units | grep -i l10n`, the unit file, shell history on the host); if they are not there, stop and ask Mike - do not invent a deploy path. Keep the previous release's files so a rollback is a copy back plus a restart; if the live round fails, roll back first and debug afterwards.
- Never skip the backup, and never deploy a tree whose `tests.py` is red.
- Network: section 5 - the proxy for l10n.nyrds.net and Manifold, direct for the 10.10.10.x fleet services. The browser round needs Chrome with the OpenCLI extension.
- Commit on `master` with the repo's message style (`l10n site: <what>`), one commit per ticket where practical, push before you finish; `bd dolt push` after ticket changes. Never stage the unrelated untracked directories in the repo root (`rundir*`, `jumpy-rat/`, `wiki-data` submodule changes).

### 4. Acceptance - prove each one, then close the ticket

Agent path (curl through the proxy):

1. `GET /api/work?lang=he&limit=5` - every unit carries non-empty `en` text and a width above 0; `ref=ru` fills `ref.ru` where ru has an accepted text; the response carries a `total` near 1500.
2. `GET /api/propose?key=Char_Hit_m&lang=ru&text={0} бьёт {1:obj}&mode=agreement&dry_run=1` - verdict `clean`; the same text with a missing slot - `refused`. `/api/unit?key=Char_Hit_m&lang=ru` shows the resolved base text, not `@string/Char_Hit`, plus `base` and `role`.
3. `/api/work?lang=ru&status=accepted&over_budget=1` no longer lists units whose EN width exceeds the limit; a proposal on `BlackSkullOfMastery_Title` is not refused for width.
4. `/work?format=json` and `Accept: application/json` on `/work` return JSON; `/mcp` errors echo the request id; on `/mcp`, `initialize` returns server info and capabilities, `tools/list` returns every API method as a tool, `tools/call` with `{"name":"unit","arguments":{"key":"Char_Hit","lang":"ru"}}` returns the unit, and a standard MCP client (configured per `/mcp-doc`) connects and lists the tools; `source_sync_job.py` still works against it.
5. A no-op proposal returns a non-clean verdict at preview.

Human path - the opencli live testing round in section 6, checks 6-9 there.

Final: `tests.py` green, all ten tickets closed with the evidence command or screenshot in the ticket notes, pushed, and a short report to Mike: what shipped, what you had to decide, what is still open.

### 5. Network access

- **Always go through the proxy** for l10n.nyrds.net and manifold.nyrds.net: `export https_proxy=http://192.168.55.75:3128` (and `http_proxy` the same) at the start of every shell command that touches them. No proxy variable is set in your shell by default, and `curl --noproxy '*'` bypasses it - do not use that flag for these hosts.
- **Why it matters:** on the direct path every response larger than about 16 KB stalls mid-body until timeout (`/api/work?...limit=100`, the over-budget queue, Manifold article pages). A fetch that stops at exactly 16384 or 16401 bytes is this trap, not a dead endpoint. Through the proxy the same 52 KB response takes under 2 s.
- In Python, the default opener ignores nothing but be explicit: `urllib.request.build_opener(urllib.request.ProxyHandler({'https': os.environ['https_proxy'], 'http': os.environ['http_proxy']}))`.
- Chrome (the opencli round) uses the system proxy; `opencli` commands inherit `https_proxy` for their own requests, so export it in the same shell.
- The proxy is for nyrds.net hosts only. Keep the reverse rule for the fleet services on the 10.10.10.0/24 network (LanguageTool at `10.10.10.43:8010`, the LLM at `10.10.10.43:8080`): reach them direct with `curl --noproxy '*'`.
- Paginate instead of pulling big pages: keep `limit` at 50 until the `/api/work` payload is fixed, then any size works.

### 6. The opencli live testing round

Run it three times: **before** you change anything (baseline - reproduce every defect and save the evidence), **after** each P1/P2 ticket group on a local server, and **at the end** on the deployed site. A check that was not seen in a browser does not count as passed.

Setup (once per shell):

```bash
export https_proxy=http://192.168.55.75:3128 http_proxy=http://192.168.55.75:3128
opencli doctor                      # must be green: daemon, extension, connectivity
L=https://l10n.nyrds.net            # or http://127.0.0.1:8585 for the local server
o(){ opencli browser l10n "$@"; }   # one session name for the whole round
$o open "$L/" --window background
```

Rules of the round:
- `state` -> act -> `state` after every page change; refs are per snapshot, never reuse them across a navigation.
- `fill` then `get value` for every typed field; `click` the submit button by ref, never submit a form through `eval`.
- Take a screenshot per check and save it under `/tmp/l10n-qa/<check>.png`; attach the path in the ticket note.
- Write tests only under a QA identity you mint for the round, and only on a throwaway key (see the examples table). Read the page back afterwards to confirm what was stored, then remove or comment-mark the test data.
- Test as a signed-out visitor first, then as the QA identity, then as a maintainer (if Mike gave you a maintainer token; otherwise record the maintainer checks as not run).

The round, in order:

1. **Home** - `$o state`; all 22 locales listed including `pt-rBR`, `zh-rCN`, `zh-rTW`; every link resolves to the right page.
2. **Dashboard** - `/lang/he` and `/lang/ru`: counts match `/api/stats`; "recent activity" is either populated or absent, never an empty heading; every queue link opens a non-empty queue.
3. **Work queue** - `/work?lang=he&status=missing`: the English and reference columns show text and a width; page 2 is reachable by a visible link; changing a filter keeps the other filters; check at `limit` of 50 and 200.
4. **Search** - from the nav, search `Close`, `ударил` (Cyrillic), `Rat` and a word from a description; each lands on unit pages; an empty result page says so and offers the queue.
5. **Unit page, read** - open the example keys from section 7 one by one: source, references side by side, usage sites, budget meter, family notes, variants, discussion, history.
6. **Dry run** - `$o fill "form.tx textarea" "<text>" && $o click "form.tx input[type=submit]"`: the preview shows the verdict, the rendered samples and the budget; a refusal names the check and says what to change.
7. **Submit** (QA identity) - a passing check shows the **Submit** button; after it the new variant appears with your name and the page keeps the token session without the token in the URL.
8. **Vote and comment** - up and down links change the score by one and survive a reload; a comment posts and renders.
9. **Review** (maintainer) - pending proposals and identities are listed with accept/reject; accepting changes the unit's accepted text.
10. **Errors** - an unknown key, a bad locale and a malformed query each show an HTML page with a way back; the same URLs with `Accept: application/json` (`$o eval` is not for this - use curl) return JSON.
11. **RTL** - `/unit?key=Wnd_Button_Close&lang=he` and `/lang/ar`: `document.documentElement.dir`, `lang`, and the alignment of the locale's own text.
12. **Responsive** - `$o screenshot /tmp/l10n-qa/home-360.png --width 360` (the flag overrides the viewport width for that shot) on home, work, unit and identity; look at each image for horizontal overflow or clipped controls, and confirm with `$o eval "JSON.stringify({w: innerWidth, sw: document.documentElement.scrollWidth})"`.
13. **Close** - `$o close` to release the tab.

Record the result per check in the umbrella ticket (`bd update 3wm6 --append-notes "..."`): pass, fail (with ticket id), or not run (with reason).

### 7. String usage examples

Real units from the live site (EN and accepted ru as of 2026-12-26). Use them as the fixtures of the checks and the tests; one of each family shows a different validator path. Throwaway writes go to the he row of `Wnd_Button_Close` (missing, one QA variant already there) - never to the ru or en rows, and not to `Rat_Name`/he, which has a real accepted translation.

| Key | Family | EN | ru (accepted) | What it exercises |
|---|---|---|---|---|
| `Wnd_Button_Close` | plain, button, hard 110px | `Close` | `Закрыть` | Shortest case; a real call site (`WndTranslationLoad.java:106`); the row for throwaway write tests. |
| `Rat_Name` | plain, label | `marsupial rat` | `сумчатая крыса` | A stored name - the nominative other keys inflect; a Latin-script fill for ru is refused by the script check. |
| `BlackSkullOfMastery_Title` | plain, "title" 150px | 186-char sentence from `chooseWay.lua:23` | 740px | The surface misclassification: EN is 671px against a 150px hard limit; a correct proposal must not be refused for width (`rfm2`). |
| `Accuracy_Decreased` | template, "label" 130px | `Why\'d I think I could use a {0}? Wrong tool, wrong hands!` | `Зачем я думал, что смогу использовать предмет {0}? ...` | Hero speech (`user.yell(Utils.format(R.string.Accuracy_Decreased, this))`): a bare `{0}` slot plus the same misclassification. |
| `Char_Hit` | template | `{0} hit {1:obj}` | `{0} ударил {1:obj}` | Role slot `obj`: the object name in the grammatical role the locale asks for; the render preview shows `ударил сумчатую крысу` / `скелета` / `гнолла`. |
| `Char_Hit_m`, `Char_Kill_m` | agreement_variant | `@string/Char_Hit` (alias), `@string/Char_Kill` | `ты убил врага` (`Char_Kill_m`) | The alias blocker (`njhw`): the base's slots must be kept, so `Char_Hit_m` takes a template and refuses a slot-less text. `Char_Kill_m`/ru was accepted through the API by a vetted identity - a working example of the write path. |
| `Armor_Info4` | template, description (soft) | `\n\nTypical {0} provides damage absorption up to {1:#Nlg_Points} per attack and requires {2:#Nlg_StrPoints}.` | `\n\nКак правило, {0} обеспечивает поглощение урона вплоть до {1:#Nlg_Points} за удар и требует {2:#Nlg_StrPoints}.` | Two count slots with plural families (`#Nlg_Points`, `#Nlg_StrPoints`): the family names must survive verbatim, the slot order is free. Call sites `EquipableItem.java:1162` and `NlgSweep.java:156`. |
| `Nlg_Points_one`, `Nlg_Points_few`, `Nlg_Points_many` | plural_family (generated) | `{0} point` | `{0} единица` | Refused for hand translation: generated from the family; a proposal here must be rejected with the "generated plural family" finding. |
| `AirElemental_Name_Objective` | stored_form | (he: missing) | - | The `<Kind>_Name_<Role>` stored forms: he has 62 of them missing; the guided `mode=stored_form` editor is the only legal write path; a form equal to the nominative is refused as a no-op. |
| `Acidic_Gender` (`<Kind>_Gender`) | gender_token | `masculine` | `masculine` | Language-neutral tokens: a "translation" is refused. |
| `Affection_Txt` | template | `{0} of affection` | `{0} влечения` | A one-slot template used as a noun phrase - ru translates it as a bare noun pair. |

Known limitation of the preview (not a regression to fix in this round): `/api/render` on `Armor_Info4` reports `unfilled_slot` and shows `{0}` and `{0} единица` in the samples - only object slots are filled in the preview today; the runtime render worker is bd `hvem`/`sm2t`. Keep that finding informative, do not block on it.

### 8. Decisions already made (Mike, 2026-12-26)

Do not ask about these and do not choose differently; the same table is in `docs/l10n-site-design.md` under "Completion round".

1. `/mcp` is a real MCP endpoint (`initialize`, `tools/list`, `tools/call`), with the bare method names kept as an alias.
2. The two live empty EN keys get the English text quoted in `bw0k`; `DevourBuff_Info`/`DevourBuff_Name` are removed after a rigorous search for a `Devour` kind.
3. A human session cookie (`HttpOnly; SameSite=Lax; Secure`) beside the URL/header token; a small amount of JS for humans is fine as long as the site stays fully agent-accessible.
4. You deploy yourself after green tests, DB backup first, then the live browser round.

Still Mike's, if you hit them: changes to the challenger threshold, dispute windows, karma gains, rate limits, or what a `pending`/`vetted` identity may do. Stop and ask before touching those numbers.
