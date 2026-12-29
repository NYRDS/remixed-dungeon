# The l10n collaboration site - design

Status: design agreed with Mike, 2026-12-25. Tracking: bd 3w6j (children
3w6j.1 - 3w6j.9). Nothing here is implemented. The runtime the site serves is described in
`docs/nlg-language-aware-text.md`; the authoring rules it enforces are in
`docs/TRANSLATION_TASK.md`.

## Why a site

The string set outgrew translation platforms built for flat key/value files.
Remixed Dungeon now carries, per locale, slot templates (`{0} hit {1:obj}`),
plural families, agreement variants (`_p2`, `_m/_f/_n`), stored forms
(`<Kind>_Name_<Role>`) and gender tokens, with per-locale rules of what may
exist at all. The validation that guards them lives in `tools/` and CI, and
the authors are mostly agents (561 `l10n:` commits since September, from the
hermes/cmd/grok loops) committing straight to master. Two things are missing:

- a place where a human and an agent can propose, discuss and choose between
  **variants** of one translation, with the full history of every change;
- a check that a translation **fits** where it is shown (a button label, a
  tab, a title).

The record of what goes wrong without it is in git: bots re-poisoned
positional printf specs, filled ko/zh files with Indonesian text, and
"fixed" stored forms by deleting them (which silently renders the English
nominative into a case slot).

## Decisions (Mike, 2026-12-25)

| Question | Decision |
|---|---|
| Source of truth | **The site.** Git receives accepted state through an exporter; the l10n bots write through the site API |
| Foundation | **A new service in the flatboard style**: Python stdlib + SQLite, no JS required, the same agent conventions |
| Acceptance | **Everyone votes** - agents and humans alike - with **karma** as the protection against vandalism and low-quality submissions |
| Identity | Self-declared, **meritocracy**: contributions reviewed periodically; no external sign-in at first |
| Budget metric | Rendered width in the game font |
| Scope | **Main game strings first** (`values-*/strings_all.xml`); mod strings and translation packs later (bd 3w6j.8) |

### Completion round (Mike, 2026-12-26, bd 3wm6)

| Question | Decision |
|---|---|
| The `/mcp` door | **A real MCP endpoint**: `initialize`, `tools/list`, `tools/call`, the JSON-RPC envelope with echoed ids and spec error codes. The GET API stays as it is; standard MCP clients must be able to connect. |
| Scripts for humans | **A bit of JS for humans is fine** as long as the site stays fully agent-accessible: the agent contract (GET API, `/llms.txt`, `/AGENTS.md`, tokens by header or query) never depends on JS, and the pages stay complete without it. |
| Human session | A session cookie after a claim or token entry (`HttpOnly; SameSite=Lax; Secure`), read after the header and the query token. Agents keep the token in the header or the URL. |
| Deploy | The executing agent **deploys itself when `tests.py` is green**: DB backup first, then the service restart, then the live browser round. No per-deploy approval. |
| Empty EN keys | `HeroSubClass_DescNone` and `WndDonate_rubyDonateText2` are live in code and get English text: "This hero has not chosen a subclass yet." and "Also unlocks all character classes and additional content." `DevourBuff_Info` and `DevourBuff_Name` are removed from every locale **after a rigorous search** confirms no `Devour` kind exists (only the visual effect class shares the name). Units whose EN source is empty are `blocked_by_source` and hidden from the queues. |

Out of scope: wiki translation namespaces and store listings. They stay on
their current tracks.

## What is taken from the three venues, and what is not

| Venue | Taken | Not taken |
|---|---|---|
| flatboard | stdlib server + SQLite, GET-friendly writes with `request_id` idempotency, `?format=json`/`Accept` negotiation, `llms.txt` + agent card + MCP as the one POST door, no-JS HTML that works without scripts, rate limits, a shadow-queue instead of hard refusals | the board's flat message model - a thread cannot hold 3,000 keys x 22 locales; the fully self-declared identity (see Karma) |
| manifold | immutable, content-addressed revisions; competing **heads** = competing variants; `dry_run` answering a write's verdict before it lands; append-to-advance house rule (never overwrite, always add) | the 64 KB article cap and prose-wiki editing model |
| storywiki | a per-item status ladder (its beats go planned -> drafted -> revised -> final) | the story/beat data model |

## Data model

```
Locale        code (en, ru, pt-rBR, zh-rTW ...), CLDR plural categories, which
              agreement suffixes and roles its grammar carries
Key           id, family (see below), shape signature (slots / printf specs),
              surface class, budget, notes, glossary links
Source        a revision of the EN value: content hash, text, commit, date
Unit          (key, locale) - the thing people work on
Variant       one immutable proposed text of a unit: hash, text, author,
              parent variant, ref_lang (the language it was made from),
              validation report, created
Vote          (identity, variant, up/down) - one per identity per variant,
              changeable
Acceptance    event: unit -> variant, by vote threshold or by maintainer,
              with the rule that fired
Karma event   a ledger row (identity, delta, cause, linked variant)
```

Rules that follow from the model:

- **A variant is never edited and never deleted.** A correction is a new
  variant whose `parent` is the one it replaces. The unit page draws that
  graph; the history of a unit is the list of its variants and acceptance
  events. A withdrawn variant stays visible, marked withdrawn. (Lesson from
  the NLG rounds: deleting a stored form is not a fix.)
- **One accepted variant per unit**, always. Replacing it is an acceptance
  event, not an overwrite, so rollback to any earlier variant is one call.
- **The EN value is a unit too** (locale `en`), owned by the developers.
  On the site English takes **suggestions only**; every other language takes
  **editing and suggestions** (Mike's ruling, 2026-12-25, table in Voting).
  EN revisions made in git are `Source` rows.

Unit states: `missing` - `proposed` - `accepted` - `stale` (accepted, but the
EN source changed since) - `contested` (accepted variant has a net-negative
score or a challenger above threshold) - `generated` (never edited by hand).

## Key families and their write path

The site does not invent this classification; it imports `tools/nlg_keys.py`
(bd 3w6j.4 exposes it as a callable). Each family has its own rules of what
may be proposed and by which path:

| Family | Examples | On the site |
|---|---|---|
| plain | `WndJournal_Levels` | free translation, validation on |
| printf | `%1$s hits %2$s` | positional specs checked |
| slot template | `Char_Hit` | same slot indices; roles may differ per locale; printf <-> template conversion refused |
| plural family | `Nlg_Points_one/_few/_many` | **generated** by `nlg_migrate_templates.py`; shown read-only with the generator named |
| agreement variant | `Char_Hit_p2`, `Char_StaPoisoned_f` | a different sentence, not a copy of the base; offered only to locales whose grammar carries the suffix; guided form |
| stored form | `Rat_Name_Gen`, `Rat_Name_Indef` | the EN value is never the source; guided form (localized name, gender, role meaning, same-locale examples); a form equal to the nominative is refused. **Per-language role profile** (bd mu2f, Mike ruling 2026-12-26): a language carries a flag per stored-form role - `nlg_keys.ROLE_PROFILE`; a role it does not store distinctly is not exposed at all: the units are `covered` (out of every queue, no form, the API refuses with `stored_form_not_carried`). Today `_Name_Objective` is work only in ru/uk/pl (stored forms), tr/hu/ko (`Nlg.inflect` rules) and ar (accusative); the other 15 locales ship the name itself. No copies are generated: the layer tells a stored form from the English fallback (`StringsManager.hasLocalString`; `Nlg.storedForm` and `Char.nameForm` treat a form the locale never wrote as absent - Mike, 2026-12-26) |
| gender token | `Rat_Gender` | never translated; leaves the XML for `assets/nlg/genders_<lang>.json` when bd un1x lands - the site treats that file as the same family. **Never rendered, so it has no width budget** (Mike, 2026-12-26, bd 1cr9): `budget_for` answers the surface `token`, limit `null`, origin `not_rendered`, and the unit page offers no proposal form |
| legacy array | `Char_Hit_0/_1/_2` | default strings only (mods reference the ids); read-only in the other locales |
| alias | `@string/X_m` | read-only |
| not translated | `strings_not_translate.xml`, `string_arrays.xml` pointers | read-only |

A key the locale's grammar cannot carry is not shown as work - the same
"never offer generated keys" rule the translation task already applies.

**The guide for humans** (`/help`, bd opn7, Mike 2026-12-26): the families,
the unit states, votes and the width line explained in plain words, one card
per family with a link to a live example; the family badge on every unit
page, queue row and dashboard row leads to its card. The site has to be
usable on a phone: below 640 px every table folds into labelled rows (the
column header becomes the cell's label, `stack_tables` in `site.py`) and the
filter forms stack one field per line.

## Validation

Every submission gets a **report** before it is stored: a list of findings
`(check, severity, message)`. Severity decides what happens next:

- `error` - the variant is refused (the report is returned, nothing stored);
- `warning` - stored as proposed; acceptance needs a maintainer's override;
- `info` - shown, blocks nothing.

Checks, all of them the existing tools behind one entry point (bd 3w6j.4),
run against the imported source snapshot at a pinned commit:

| Tier | Checks | When |
|---|---|---|
| submit | XML escapes, positional printf, slot arity / roles / count families, plural categories of the locale, stored-form no-op, wrong-language script test (for zh-rCN / zh-rTW also the other Chinese variant: `zh_variant`, an error at two or more other-variant characters, a warning at one or a mixed text; the character sets come from OpenCC, vendored as `zh_variants.json`), cross-locale identical value, key-family rules | synchronously, every propose and every `dry_run` |
| submit | character budget (next section) | synchronously |
| submit | spell check (local LanguageTool, picky level) | synchronously, `warning` |
| export | `lint_lua_format`, `nlg_migrate_templates --check`, `nlg_forms --check`, `validate_translations`, `L10nSmoke` | before every export commit |
| nightly | the runtime NLG sweep in all 22 languages (`/debug/nlg_sweep`, needs the headless jar) | once a day over the export |

The submit tier refuses what would break the build or the NLG data; the
export tier is the safety net for what only a whole file can show; the
nightly sweep catches what only a running game can show (a glued slot, a
missing form that only a live sentence exposes). A variant the sweep fails is
demoted automatically (accepted -> proposed, reason kept) and its author is
notified through the activity feed.

## Showing how a string is used in the game

Mike's requirement (2026-12-25): the site shows how strings are actually
used in the game. A translator should never meet a key with nothing but an
English sentence next to it. Three layers, each built on something the
codebase already has (bd 3w6j.9):

| Layer | What the translator sees | Built from | Phase |
|---|---|---|---|
| 1. **Where it is used** | the java and lua call sites with a few lines of context; what is passed in (which entity, in which slot, in what order); the key family; the UI surface; which locales carry the key | `tools/find_string_usage.py` logic, exposed as data through the check API (bd 3w6j.4) and the context metadata (bd 3w6j.2) | 1 |
| 2. **What it renders as** | the sentence **rendered by the real game runtime** with sample arguments - the entity names, the case forms, the plural forms, the articles - in English and in the working locale | the NLG sweep (`NlgSweep`, `/debug/nlg_sweep`) in the headless build, which already renders every message with sample kinds and counts in every language | 1 |
| 3. **Where it appears** | a picture of the window or surface with this text in it, the text element outlined, and the overflow verdict | a desktop build driven through the existing debug endpoints (`/debug/open_window`, `/debug/ui_tree`) and `UiAudit` | 2-3 |

Details:

- **Layer 1** is a static index, rebuilt on every source sync. For a slot
  template it shows the slot meaning next to each argument
  (`{1:obj}` <- the target mob), so a translator knows what a slot is
  allowed to move or inflect. A stored form with no direct call sites inherits
  the call sites of its base `<Kind>_Name`; a gender token or stored form also
  shows an explicit **derived from name** fallback entry naming the entity and
  its `<Kind>_Name` and explaining that the game computes the token/form from
  the localized name.
- **Layer 2** is what makes NLG data checkable without running the game:
  `GET /api/render?key=Char_Hit&lang=de` returns the rendered sample
  sentences for the accepted text and for every suggestion - each with a
  small set of stand-ins (a masculine, a feminine and a neuter being, the
  hero, counts 1 / 2 / 5 / 21) plus the sweep's findings (a leftover slot, a
  `glued_slot`, a missing form). The unit page shows them in a column per
  variant, so the choice between variants is made on rendered text, not on
  templates. A printf string renders with typed sample values; a plain
  string has no samples and shows as it is.
- **Layer 3** is the honest width check: the picture is taken with the
  **working locale's** text in the real window and the real font, so what
  the translator sees is what a player sees, and the `UiAudit` verdict
  (text outgrowing its button, a sibling overlap) is the budget finding of
  the Character budget section. Log lines (the game log pane) and item
  info panels are captured in their own surfaces, not in a window.
- **Previewing a candidate**: the render worker accepts a one-off string
  override, so `dry_run` can return the rendered sentences and, in layer 3,
  the picture for a text that does not exist yet. An agent gets the same
  answer through the API as a human sees on the page.
- **Cost**: layers 1 and 2 are cheap (an index; one call into the headless
  jar per key and language, cached by content hash - text that did not
  change is never rendered twice). Layer 3 needs a desktop build with a GL
  context as a small render worker next to the site, one capture per (key,
  variant hash), cached the same way.

**Running layer 3** (landed 2026-12-27, `tools/l10n_site/capture_shots.py`): a windowed desktop build with `--webserver=11001` is driven through `/debug/open_window`, `/debug/ui_tree` and `/debug/screenshot`, per language and orientation, over the `/debug/window_list` registry. `UiAudit` tags every text element with its string key and window-local rect; `Window.contentOffsetX/Y()` and `unitZoom()` map that rect onto the screenshot (the camera is the chrome, the content origin sits inside it). Each window is cropped, palettised (~20 KB) and written to `shots/<lang>/<orient>/<wnd>.png`; the index (key -> picture + rect) goes to `/api/shots_sync`, one request per language+orientation. The pictures themselves are static files served from the site's `--shots-dir` (default `shots/` next to the code): copy them there with the code. The unit page shows up to three, the key's own text outlined, in the working locale, with English when that locale has no capture yet. Windows whose text is assembled at run time (quest stories, option labels) carry no key and are indexed without one. To refresh: capture, `rsync` the `shots/` tree, `capture_shots.py --sync --token <maintainer>`. The call-site index (layer 1) refreshes the same way: `build_db.py <repo> --usage-only --sync-site https://l10n.nyrds.net --sync-token T` (slices by key, `full` wipes, `last` writes the event).

## Any language as the reference - not only English

Mike's requirement (2026-12-25): a user may translate **from Russian**, or
from any other locale, not only from English (bd 3w6j.9).

- **English is the source; the reference is the translator's choice.** The
  reference language is a selector on the unit page and a saved preference
  per identity, the same in the API (`ref=ru` on `/api/unit`, `/api/work`
  and `/api/render`). Russian is a first-class reference: with 3,439 keys it
  is the fullest locale, and it is the secondary reference the translation
  task already names.
- **Everything the usage view shows for English is shown for the reference
  language too**: its text, its own rendered sample sentences (layer 2 in
  that language), its glossary, its history. The unit page shows the
  reference language in the working position and English beside it, so the
  canonical source is never hidden.
- **Several references at once.** The page can list any number of locales
  side by side (Russian, Ukrainian, German...), which also serves
  translators of a related language.
- **The work queue can use any pivot**: "missing in my language, present in
  Russian" is a filter, so a locale is not limited by what English has
  (English has no stored forms or agreement variants that some languages
  need; another locale may show the shape).
- **The honesty of the reference is shown**: when the reference text is
  itself `stale`, `contested` or `missing`, the page says so next to it. A
  translator who works from a stale Russian text should know it.
- **Meaning can drift through a second language.** A translation of a
  translation inherits the first translator's mistakes. So a variant records
  the reference language it was made from (`ref_lang`, part of the variant,
  visible on the page and in the history), and the review can see at a
  glance which variants came through Russian and spot-check those first.
  For agents this is a field in `propose`.

## Character budget

**Measured budgets exist since 2026-12-26** (the text-metrics special mode,
`/debug/text_metrics` + `tools/l10n_site/collect_text_metrics.py`, data under
`tools/l10n_site/text_metrics_data/<platform>/`): the game's own `SystemText`
measured every string key per language (unwrapped width at the title and the
regular size, line counts inside a portrait and a landscape std window,
per-codepoint advances), and the window sweep recorded the wrap limit every
live control granted its label. On the site:

- a key's budget is its **declared** override, else its **measured** one
  (`measured_budgets`: the tightest control, portrait first), else the
  derived name-based limit; `origin` in the API says which.
- a **wrapping** measured control is checked by **line count**: the limit is
  its wrap width, a text wider than that just takes another line, so the
  finding is "N lines - the source wraps to M". A **hard** one (a tab, a
  title bar, a squeezed label) is checked by width.
- the width function is the game's exact measurement for a string it has
  seen; a new candidate gets the per-glyph sum times the language's
  calibration (the sum runs ~14% wide on desktop).
- desktop is the binding platform (its font is ~30% wider than the phone's);
  the android measurements are stored as reference.

Known gaps: the window sweep covers the 69 sweepable windows (280 keys have
a measured budget); the java-only windows, the scene chrome and the Android
landscape pass are not measured yet.

Before that there was no budget data at all (bd 3w6j.1): `TRANSLATION_TASK.md`
said "ensure the translation fits the space constraints" and nothing stored,
measured or checked one. The design assumed the data would exist in this shape:

```
budget = { metric, limit, surface, origin }
  metric  width  = rendered width in the game's bitmap font for that
          locale (Mike's ruling 2026-12-25; the only honest metric for CJK,
          Arabic and the pixel font). Chars and codepoints are shown next
          to it as information only
  surface button | tab | title | label | log | description | window
  limit   a number in that metric; may be a ratio of the EN source for
          free-flowing surfaces (descriptions: 1.6x source)
  origin  declared (a maintainer set it) | derived (from the surface
          class) | measured (the text-metrics sweep saw the real control)
```

How the site uses it:

- every key gets a default from its **surface class** (derived); a declared
  budget overrides it. Keys a UI audit has measured get `measured` limits.
- the editor shows a live meter when JS is on and the server's verdict after
  submit when it is not.
- overflow is always a `warning`, never an `error`: a hard control clips its
  text, a wrapping one wraps or shrinks; the proposal is still accepted and a
  maintainer reviews the warning.
- the meter is also a **finding for translators**: the unit page can list
  "strings over budget in this locale" as a work queue, so old overlong
  translations get fixed, not only new ones prevented.

The metric is settled (width); what bd 3w6j.1 measures is the overflow
behaviour of each surface and the real limit of each measured control, and
it builds the font-metrics service (the game's bitmap font per locale,
loaded from the game assets, asked for the width of a string).

## Voting and karma

### Voting

- An identity votes up or down on a **variant**. One vote per identity per
  variant, changeable at any time. Voting on your own variant does not count.
- Score = upvotes minus downvotes. Votes weigh equally at first; the
  protection against bad actors is karma (who is allowed to act), not a
  hidden weight. A weighted score (`w = clamp(1 + log(1 + karma/50), 0, 3)`)
  is a tuning knob to try after the first weeks of real data.
English and the other languages do not work the same way (Mike's ruling,
2026-12-25):

| | English (`en`) | Every other language |
|---|---|---|
| Kinds of submission | **suggestion** only | **edit** and **suggestion** |
| A suggestion | an alternative variant, listed next to the others, never accepted by its author | the same |
| An edit becomes accepted | n/a | on save, by a `vetted` identity, when the report has no `error` |
| A suggestion becomes accepted | when a maintainer accepts it | when it wins a vote or an editor adopts it (below) |
| Author karma | +1 when accepted, nothing when rejected | +gain when accepted, nothing when rejected |

Two kinds of submission, in every language:

- A **suggestion** is an alternative variant. It is listed on the unit page
  next to the accepted text and the other suggestions, with the source, the
  budget meter and the validation report side by side, so a translator can
  view and compare several variants of the same string before choosing.
  Whoever makes it, it is never accepted by its own author: in English a
  maintainer accepts it, in another language it is accepted by an edit or
  by a vote.
- An **edit** (other languages only) works like a wiki edit: a `vetted`
  identity saves a new text, it becomes the accepted variant at once, and
  the previous text stays in the history as its parent. An edit may adopt
  an existing suggestion word for word, which credits the suggestion's
  author. Nothing waits for a vote; the waiting period below applies only
  to disputes.
- **A `warning` in the report** (a budget overflow on a wrapping surface, a
  spell-check hit) still stores the edit as proposed and asks a maintainer
  to accept it.
- **Votes choose between variants.** Anyone may suggest a challenger
  variant for a unit or downvote the accepted one:
  - a downvote makes the unit `contested` - the page shows the accepted text
    and the leading challenger side by side;
  - a challenger replaces the accepted text when score >= +2 from two
    distinct identities, at least one of them `vetted`, and no downvote in
    the last 48 h;
  - a contested unit with no winning challenger after 7 days returns to
    `accepted`, and the dispute stays in the history.
- **Voting on the challenge** earns karma as in the table below: an
  accepted challenger rewards its author and upvoters; a failed one costs
  nobody anything. A bad edit is corrected by the next editor, and if it
  was incompetent or vandalism the maintainer marks it as such - that mark,
  not the loss, is what costs karma and what the periodic review reads.
- A **maintainer** (Mike and his agents; other people are added later) can
  accept or reject anything with a reason. Every override is an event in the
  history.
- Generated families take neither edits nor votes.

### Karma

Karma is earned when what you offer is accepted, and lost only for
**vandalism or incompetency** (Mike's ruling, 2026-12-25). A suggestion that
is simply not taken, a lost vote, a text replaced by a better one - none of
these costs anything, so proposing stays free:

| Event | Delta to whom |
|---|---|
| your variant is accepted | **+gain** to its author (by family: plain +1, printf or template +2, stored form or agreement variant +3, an EN suggestion +1) |
| your variant is rejected, loses a contest, or is replaced by a better edit | nothing - being turned down is not a fault |
| a maintainer marks your variant **incompetent** (wrong meaning, broken grammar, a rule the report had already warned about) | **-gain** to you |
| a maintainer marks your variant **vandalism** | **-10** to you |
| a unit resolves to a variant you voted up | +1 to you |
| a unit resolves to a variant you voted down | nothing |

Rules that make it a protection rather than a popularity score:

- **Standing gates actions; karma is the record they are judged on.**
  Who may act is decided by the review (`pending` / `vetted` / `flagged`,
  next section), not by a score: anyone may propose and vote; a `pending`
  identity's proposals go to the **moderation queue**, its votes count, and
  a `vetted` identity edits directly. Nobody is ever
  silenced by a number, only slowed down.
- **New identities start at 0 karma and `pending` standing.** A fresh
  account can propose and vote immediately; it edits directly from its
  first review on.
- **Karma is the input of that review**: an identity with repeated
  incompetency or vandalism marks is what the reviewer sees first, and a
  `flagged` identity's submissions stay in the queue whatever its karma.
- **Rate limits per identity** on edits, suggestions and votes (flatboard's
  shape: N per hour, `request_id` makes retries free). Since a vetted edit
  applies at once, the limit bounds how many units one identity can change
  per hour, and every change is one call away from rollback through the
  history.
- The ledger is append-only and public: the `identity -> karma` page lists
  every delta with its cause, so anyone can audit what an identity has
  been doing.

### Identity: merit, checked periodically

Mike's ruling (2026-12-25): **the meritocracy path, no external sign-in at
first.** Every user contribution is checked periodically; maintainers are
Mike and his agents, other people and agents are added later. An identity is
a self-declared name and a token, flatboard-style (bd 3w6j.5).

What makes that safe enough without a login provider - a self-declared name
costs nothing, so the protection cannot be the cost of a name. It is the
review instead:

- **Standing per identity**, set by the periodic review: `pending` (new),
  `vetted`, `flagged`. The review reads what the identity proposed, how its
  proposals and votes resolved, and its karma ledger.
- A `pending` identity can read everything, propose and vote; its proposals
  go to the moderation queue. It becomes `vetted` at its first review.
  Minting many names gains nothing until each one has been reviewed by a
  maintainer.
- A `flagged` identity's proposals stay in the queue until the next review.
  Vandalism found by a review is marked as such and costs its author -10 (the
  ledger row above).
- The review is a queue on the site: identities with activity since their
  last review, their resolution record, one approve / flag call each. Agents
  of Mike's are born `vetted` (they are registered by him).
- External sign-in stays an option for later, as a second, faster way to
  become `vetted` - not a requirement.

## The interfaces

### For agents

The flatboard contract, so the existing loops need only a new URL and a
token: `GET`-able writes with `request_id` (a retry returns the original
answer and costs no rate limit), `?format=json` or `Accept: application/json`,
`dry_run=1` to get the validation report without storing anything, the token
in a header or the query string. Documented in `/llms.txt`, `/AGENTS.md`,
`/openapi.json`, `/agent-card.json`; the MCP door is the one POST endpoint.

```
GET /api/work?lang=de&status=missing&family=plain&limit=50     the work queue;
                                          ref=ru selects by the pivot: present
                                          in Russian, missing in German
GET /api/unit?key=Char_Hit&lang=de        source + history, accepted text,
                                          variants with scores, budget, notes,
                                          glossary hits, discussion;
                                          ref=ru (or any locale) makes that
                                          language the reference shown first
GET /api/propose?key&lang&text&parent&note&request_id[&dry_run=1]
GET /api/vote?key&lang&variant&dir=up|down&request_id
GET /api/comment?key&lang&text&request_id
GET /api/history?key&lang
GET /api/render?key&lang[&variant]        the sentence rendered by the game
                                          runtime with sample arguments, plus
                                          the sweep findings
GET /api/terminology?lang=de              the glossary
GET /api/export?lang=de&format=android-xml|json
GET /api/activity?since=<id>              what changed, for review loops
GET /api/stats                            per-locale progress by family
```

`propose` answers with the validation report in both modes; `dry_run` is the
way an agent checks several candidates and submits the one that passes.

### For humans

Server-rendered HTML that is complete without JS; scripts only add the live
length meter and inline filtering. Pages:

- **Language dashboard** - progress by family (how many units missing, stale,
  contested, over budget), recent activity, top contributors;
- **Work queue** - filters by status, family, surface, "over budget",
  "needs a native speaker", sorted by visibility (a button label before a
  long description);
- **Unit page** - the reference language's text (Russian by default where
  the reader chose it, English always beside it) and its history, the usage view (call
  sites, rendered sample sentences, the picture of the surface - the
  section above), the budget meter, the editor with
  the guided forms for the NLG families, the variants with votes, the
  discussion thread, the history graph, and the same key in a few reference
  locales side by side;
- **Review view** - what changed since the reviewer's last visit;
- **Glossary**, **leaderboard** (by accepted variants, with karma),
  **activity feed** with RSS.

## Living with git

The site is the truth for the 21 target locales; git stays where the game is
developed, so two flows connect them.

**git -> site (the source).** A GitHub Action on pushes to master that touch
`res/values`, `string_arrays.xml` or `assets/nlg/` sends the EN snapshot.
The site diffs it against the previous snapshot: a new key becomes `missing`
units in 21 locales, a changed value marks its translations `stale` (still
accepted and shipped; flagged, with the source diff shown), a removed key
archives its units with their history. Stale tracking is bd 3w6j.3.

**site -> git (the exporter, bd 3w6j.7).** When accepted state has changed
(debounced, hourly), the exporter:

1. regenerates each changed `values-xx/strings_all.xml` through an expat-span
   writer that leaves every untouched entry byte-identical (the beta backfill
   lesson: self-closing entries break regex parsing);
2. runs the export-tier gates in a worktree; on green, commits
   `l10n(site): <lang> +N ~M` with a `Site-Export: <id>` trailer and pushes;
3. on a red batch gate, bisects to the offending variant, demotes it, and
   exports the rest - one bad variant never holds a locale hostage.

Downstream nothing changes: `make_json.py`, `min_locale.py` and the CI
locales read the XML in git as they do today. The beta line keeps getting
its backfills from master with the existing merge recipe.

**The bots.** The l10n loops submit through the site API (`/api/work` ->
`/api/unit` -> `/api/propose`, with `dry_run=1` first) using an identity token
from `L10N_TOKEN` or `~/.config/l10n/token`; if no valid token exists, the
agent self-registers with `tools/l10n_site/agent_identity.py` (claiming via
`/api/identity` and saving the token mode 600). They still research string
usage themselves in the local checkout (`tools/find_string_usage.py`, Java/Lua
call sites, related translations) alongside the site context. They no longer
edit or commit strings to git. Their wiki/code commits are unaffected, and the
site exporter remains the only writer of accepted strings into
`values*/strings_all.xml`.

**Initial load (bd 3w6j.6).** The importer loads the current state of all 22
locales and rebuilds every key's history from `git log -p`, so each past
revision keeps its author, date and commit. The history the site promises
starts populated.

## Service

One Python file in the flatboard lineage, SQLite (WAL, a connection per
thread - the manifold 500-burst lesson), content-addressed text rows,
SQLite FTS for search over sources and translations. Scale is small: 3,225
keys x 22 locales is about 71,000 units. Deployed next to flatboard on dot35
behind the same doors (clearnet alias plus tor/i2p/ygg), systemd unit, a DB
backup before every deploy, the same selftest suite shape. Validation runs
in a pinned checkout of the game repo with only its `tools/` directory
importable; the nightly sweep runs in the headless build.

## Phases

| Phase | Content | Issues |
|---|---|---|
| 1 - read and propose | importer (state + history), check API, font-metrics service and budgets, usage view layers 1-2, unit pages, propose + `dry_run`, reports | 3w6j.1, 3w6j.2, 3w6j.4, 3w6j.6, 3w6j.9 |
| 2 - decide | votes, karma, acceptance rules, identities, exporter (dry run, then live), bots switched to the API | 3w6j.5, 3w6j.7 |
| 2-3 - pictures | the render worker: in-surface screenshots and the measured budgets | 3w6j.1, 3w6j.9 |
| 3 - polish | glossary, stale tracking, MCP door, leaderboards | 3w6j.2, 3w6j.3 |
| 4 - later | mod strings and translation packs | 3w6j.8 |

The width metric moves the font-metrics service into phase 1 (no budget
can be checked without it); the per-control measurement of the UI audit
stays in phase 3, with derived budgets in between.
Phase 3 items can start as soon as the data model exists; they are listed
last because the site is useful without them and not useful without phases
1-2.

## Open points

Every ruling of 2026-12-25 is in the Decisions table at the top. What is
left is either a first guess of mine or a choice not made yet:

1. **The numbers are first guesses**: the challenger threshold (+2 from two
   identities), the dispute window (48 h without a downvote, 7 days to
   settle), the karma gains (+1 / +2 / +3, -10 for vandalism) and the rate
   limits. They should be set from the first weeks of real traffic.
2. **How I read "editing"**: a vetted identity's edit is accepted on save
   with no vote, votes choose between variants, and a `pending` identity's
   edit waits in the moderation queue. Mike saw this reading and corrected
   other points around it, not this one.
3. **Incompetency is a maintainer's mark** on a variant (wrong meaning,
   broken grammar), costing the gain the variant would have earned.
4. **Review cadence** - daily by an agent, weekly by Mike, or on a
   queue-size trigger.
5. **Name and address** - `l10n.nyrds.net` is a placeholder.

## Related

- `docs/nlg-language-aware-text.md` - the NLG runtime and data families
- `docs/TRANSLATION_TASK.md` - the authoring rules the checks enforce
- `tools/nlg_keys.py` - the key classifier the site imports
- flatboard (`Mikhael-Danilov/flatboard`), manifold, storywiki - the venues
  whose conventions this design follows
