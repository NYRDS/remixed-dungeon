# l10n.nyrds.net — Live Mobile QA & UX Report

**Site tested:** https://l10n.nyrds.net (RPD l10n site v0.2.5, Remixed Dungeon strings)  
**Test date:** 28 December 2026  
**Requested scope:** exhaustive QA & UX test from a mobile end-user standpoint — **report only, no fixes applied**  
**Test viewport:** 390 × 844 CSS px (primary mobile), touch interaction inspection, plus static inspection of all main routes  
**Method:** live browser rendering at 390 px (computed DOM/box measurements), server HTML/CSS inspection, read-only HTTP/TLS/header checks, read-only GETs only. No sign-in, no account created, no form that mutates data, no votes/proposals/comments/submissions.  
**Status:** read-only audit complete. Nothing on the site was changed.

**Design notes from site docs (added 2026-12-28 after clarification):**
- **Identity token in GET is by design for agents.** `docs/l10n-site-completion-prompt.md` and `l10n-mobile-qa-report/fix-summary.md` record that the URL token (`?token=...`) and `GET /identity` forms stay as-is so agents keep working; the human path uses the `l10n_session` cookie (`HttpOnly; SameSite=Lax; Path=/; Secure` outside localhost), and `get_identity()` resolves `?token=`, then `X-L10n-Token`, then the session cookie. This finding is therefore **excluded from the fix plan**.
- **Latency is network-path dependent; site docs prescribe the proxy.** `docs/l10n-site-completion-prompt.md` §5 says to use `https_proxy=http://192.168.55.75:3128` for l10n.nyrds.net: on the direct path responses larger than ~16 KB stall mid-body, while through the proxy the same 52 KB response takes <2 s. Latency measurements in this report were taken on the direct path and are therefore qualified (see H5); re-measure through the proxy before treating them as a server defect. A single quick proxy spot-check from this environment returned `/` 200 in 4.37 s TTFB / 4.47 s total (5,498 B), while `/review` timed out at 20 s — so proxy timings still need verification.
- **Fix plan for the remaining issues:** [l10n-mobile-qa-report/fix-plan.md](fix-plan.md).

---

## 1. Executive summary

The site is a lightweight, server-rendered localization workspace with a reasonably mobile-aware CSS baseline: **no horizontal page overflow at 390 px** on tested pages, stacked table layouts, `viewport` allows pinch-zoom, dark mode via `prefers-color-scheme`, `overflow-wrap:anywhere` for long strings, search-query HTML escaping works, and HTTP→HTTPS + TLS + zstd compression are in place.

From a mobile user's standpoint, however, the live site is still hard to use and has several functional/security defects:

1. **Severe touch-target and input ergonomics problems**: every interactive target measured on the home page (52/52) is under 44 px tall; on `/keys` 157/157 targets are under 44 px, with 143 under 24 px; inputs/selects/textareas render at **13.33 px font and 19–21 px height**, which triggers iOS Safari focus-zoom and makes typing error-prone.
2. **Forms are unlabeled and non-ergonomic**: header search, `/keys` filters, `/search` form, `/work` filters, and `/identity` fields lack programmatically associated labels; validation hints are hidden (e.g. identity `pattern` has no visible rule); the unit proposal form submits translation text via **GET** (text ends up in the URL and a full page reload is needed for “check”).
3. **Identity tokens are sent over GET** (`/identity?token=…`, `?claim=…`, `?recover_token=…`) — **by design for agents per site docs, excluded from fixes** (see Design notes / H3); the human path uses the `l10n_session` cookie.
4. **No standard security headers at all** (no CSP, HSTS, X-Content-Type-Options, X-Frame-Options, Referrer-Policy, Permissions-Policy).
5. **Intermittent high latency and hangs** (TTFB 3.6–17.9 s; some requests receive a partial body then stall >15–90 s; concurrent page loads in this test all timed out at 40 s) — measured on the **direct path**; site docs prescribe the proxy for l10n.nyrds.net, so re-test via proxy before treating as a server defect (see H5). Separate from the path: `cache-control: no-cache` with no ETag/Last-Modified and `cf-cache-status: DYNAMIC`.
6. **Table sorting is effectively unavailable on mobile**: mobile CSS hides the table header row (`table.stack tr:first-child{display:none}`), which contains the sortable `th` controls; there is no mobile sort control, and sort affordances are invisible until clicked, with invalid `aria-sort` on `role=button`.
7. **Whole-document `lang`/`dir` is set from the selected locale**, so English UI chrome on `/lang/ru` is exposed as Russian (screen-reader mispronunciation), and on `/lang/ar` the entire English interface is mirrored right-to-left instead of only the Arabic content.
8. **Content/data-quality defects**: broken/truncated text on `/about`, escaped `<code>` literal and broken sentence on `/help`, stray backslash in `/search`, and mutually inconsistent counters across pages (2938 / 3236 keys, 3911 units, ~3,200, ~70,000 units, “22 languages” vs 35 locales, English locale shown as “75 % done”).
9. **Long, hard-to-navigate pages on a phone**: `/keys` renders 50 rows in an 8,391 px-tall document (out of 3,236 keys) with plain tiny pager links (`?offset=50`, `?offset=3200`); `/search` renders 50 result rows; `/review` and `/work` are similarly long; secondary navigation is hidden behind a **33 × 17 px** “more” summary.
10. **Accessibility gaps**: light-mode `.dim` (#777 on #f7f4ee ≈ 4.08:1), `.warn` (#b60 ≈ 3.82:1), `.ok` (#282 ≈ 4.47:1) fail/borderline WCAG AA for normal text; dark-mode input/button borders `#3a3f45` on `#22262a` ≈ 1.43:1; sortable `th` lacks min tap height; tables lack `<caption>`/`scope`; low-contrast 0.8–0.85em metadata.

**Prior work context:** the repository already contains `l10n-mobile-qa-report/report.md`, `fix-summary.md`, and `after-fixes/` from an earlier local pass. The live site **still serves the pre-fix HTML/CSS**: no mobile sort bar, no `.cell-label` spans, inputs still 13.33 px/21 px, header row still hidden, no skip link/`aria-current`, `/favicon.ico` and `/manifest.json` still 404, token forms still GET. `fix-summary.md` itself notes “Deployment: not deployed to the live site”. This report describes the **live** site, not the local fixes.

---

## 2. Scope, method and limits

**Routes / endpoints inspected:** `/`, `/keys`, `/keys?q=Abilities_&lang=ru`, `/search?q=test`, `/lang/ru`, `/lang/en`, `/lang/ar`, `/work?lang=ru&status=missing`, `/unit?key=AC_Devour&lang=en`, `/unit?key=AC_Devour&lang=ru`, `/identity`, `/my`, `/activity`, `/activity?format=rss`, `/leaderboard`, `/glossary`, `/languages`, `/review`, `/help`, `/about`, a nonexistent path (`/nonexistent-qa-test`), `/robots.txt`, `/sitemap.xml`, `/llms.txt`, `/AGENTS.md`, `/favicon.ico`, `/manifest.json`, `/api/keys?limit=2`, `/search?q=<b>x</b>`.

**Evidence types used:**
- Live DOM measurements at viewport 390 × 844 (element boxes, computed font sizes, target sizes, scroll widths, document heights, forms, inputs, headings, `lang`/`dir`).
- Server HTML/CSS/markup inspection for pages whose browser navigation stalled.
- HTTP/TLS/security-header/timing measurements (mobile Chrome User-Agent, `--compressed`).
- Contrast ratios computed from the live CSS color tokens.

**Limits of this run (honest):**
- Browser navigation/screenshot operations became unreliable during the second half of the run (navigations took 8–16 s; a screenshot call timed out at 25 s; 8 concurrent same-origin iframe page loads all timed out at 40 s). **No new screenshots were captured in this run**; prior screenshots exist under `l10n-mobile-qa-report/screenshots/` and post-fix local references under `after-fixes/`.
- 320 px width, landscape orientation, and forced dark-mode rendering were not re-measured live this run (the live CSS was reviewed directly; the earlier report measured them).
- No account/session was created, so cookie flags (`HttpOnly`, `Secure`, `SameSite`) could not be observed directly on live; no `Set-Cookie` appeared on any public GET.
- Network timing is from this test environment; values fluctuated widely and should be re-measured from a real mobile network before using them as SLAs.

---

## 3. Page-by-page mobile evidence (390 × 844, live)

| Page | Measured at 390 px | Key observations |
|---|---|---|
| `/` (Locales) | 52 interactive targets; **52/52 < 44 px high**; scrollWidth 390 = no horizontal overflow; header search input 315 × 21 px, 13.33 px font; 1 form (`GET /search`); headings: only `H1: Locales`; `lang=en dir=ltr`; 35 locale rows | Locale links are 8–47 × 17 px (`it` 8 px, `fr` 10 px, `ar` 12 px, `es-rMX` 47 px wide); language name is not part of the link; numbers inline; nav links 29 px high; “more” summary 33 × 17 px |
| `/keys` | 157 targets; **157/157 < 44 px**, **143 < 24 px**; doc height 8,391 px; table `stack sortable`, 51 rows (50 keys + header); no horizontal overflow; inputs: q 371 × 21 (13.33 px), lang 371 × 21 (13.33 px), family select 371 × 19 (13.33 px), submit 63 × 40 (16 px); 4 unlabeled fields; 2 forms | 50 keys out of 3,236 total (document says “3236 keys match”); pager links `?offset=50`, `?offset=3200` are tiny; header row hidden on mobile → sorting impossible; key links 17 px high; filter inputs 13.33 px/21 px |
| `/lang/ru` | 31 targets; **18 < 24 px**, 31 < 44 px; doc height 933 px; no overflow; `<html lang="ru" dir="ltr">` with English UI text; table 3 rows; pager-free dashboard | Work-queue links 17 px high (`missing`, `stale`, `contested`, `over budget`, `needs a native speaker`); counts `units 3911, accepted 3130, missing 392, stale 0, contested 0, covered 3` (sum 3,525 — 386 not explained); “plural categories: few many one” (no `other`) |
| `/lang/en` | doc height 844 px; no overflow; `<html lang="en">` | Text short; same nav/search controls |
| `/identity` | 9 controls; inputs claim 185 × 21, token 345 × 21, recover_name 185 × 21, recover_token 345 × 21 (all 13.33 px); submit buttons 70/79/86 × 40 px; header search 315 × 21 px; all forms `method=get`; no horizontal overflow | No `<label>` elements (plain text like “name”/“token” before inputs); claim has `pattern="[A-Za-z0-9_-]{1,32}"` but **no visible rule**; token inputs have autocapitalize/autocorrect/spellcheck off but no `autocomplete`; session cookie flags not visible publicly |
| `/unit?key=AC_Devour&lang=en` (HTML) | `form.tx method=get action=/unit#propose` with textarea `preview`, `note`, `ref_lang`; comment form `method=post` with `ctext` + `token` password; duplicate `id=propose` on `<div>` and `<h2>` | Translation text would be serialized into the URL on “check”; textarea/comment have no label (placeholder only); width meter 24.4 px / limit 110 px; only the key is in `<title>` (no locale) |
| `/unit?key=AC_Devour&lang=ru` (HTML) | `<html lang="ru">` with English UI; same form structure; width meter 36.3 px / 110 px | Badges (`plain`, `button`) are links with 17 px-high targets; `<details class=ctx><summary>context</summary>` tiny |
| `/search?q=test` (HTML) | 50 result rows (`<tr>` 51 incl. header); secondary search form with `q`, `lang` inputs (unlabeled, 21 px high); stack table; localized results shown for en/ar/de/el… | Second search form duplicates the header search; no pagination visible in fetched HTML; stray backslash `l\'épreuve` in a French result |
| `/lang/ar` (HTML) | `<html lang="ar" dir="rtl">`; plural categories `few many one other two zero`; work-queue links, activity (2026-12-26), contributor `hermes` | Whole English shell mirrored RTL; `lang=ar` mislabels English UI for assistive tech |
| `/work?lang=ru&status=missing` (HTML) | Filter form: `lang` size=4, `status` select, `ref` size=4, `family` size=8, `key` size=12, checkbox `over_budget`, submit `filter`; fetch took 10.76 s | Inputs/select have no labels except checkbox; checkbox is default ~13 px; narrow fields |
| `/review`, `/activity`, `/leaderboard`, `/glossary`, `/languages`, `/help`, `/about`, `/my`, 404 | Audited from static HTML + HTTP | `/review` fetch took 10.85 s; 727 “data quality” items; `/activity` RSS exposes raw maintenance events; `/about` text is visibly broken/truncated; `/help` shows literal `<code>` markup and “the bat is stored forms”; 404 is 11 KB with internal code `no_page` |

---

## 4. Findings

Severity scale: **High** = blocks or seriously degrades the core mobile task / security exposure; **Medium** = notable usability, accessibility, content or performance defect; **Low/Observation** = polish or informational.

### HIGH

#### H1. Severe touch-target deficit (primary navigation and content links)
- **Evidence (390 px live):** home page 52 interactive elements, **all 52** under 44 px tall; `/lang/ru` 31/31 under 44 px; `/keys` 157/157 under 44 px, 143 under 24 px. Examples: nav links 29 px high; “more” summary 33 × 17 px; locale links 8–47 × 17 px; key links 17 px high; `/keys` table links 17 px high; only `button`/`input[type=submit]` get `min-height:40px` (still < 44 px Apple HIG; < 48 dp Material).
- **Impact:** mistaps on the primary task (picking a language, opening a key, expanding secondary navigation).

#### H2. Text inputs and selects are 13.33 px / 19–21 px tall on mobile (iOS zoom trap)
- **Evidence:** computed at 390 px: header search `q` 315 × 21, font `13.3333px`; `/identity` claim/token/recover fields 185–345 × 21, font `13.3333px`; `/keys` q/lang 371 × 21, select 371 × 19, all `13.3333px`. Mobile CSS `@media (max-width:640px)` grants `font-size:16px; min-height:40px` only to `button, input[type=submit]`; body `font-size:16px` is not inherited by form controls, and no `font-size` is set for `input[type=text]`, `select`, `textarea`.
- **Impact:** iOS Safari zooms the page whenever any field is focused, leaving the layout zoomed and clipped; typing long translations in a 21 px-high textarea is painful; selects are not thumb-friendly.

#### H3. Identity token in URL/GET — accepted design for agents (not a defect; excluded from fixes)
- **Evidence:** live `/identity` HTML has three `method=get action=/identity` forms (`token` password input, `claim`, `recover_name` + `recover_token`). Site docs (`docs/l10n-site-completion-prompt.md`, `fix-summary.md`) state that the URL token stays working for agents and that the human path uses a `Set-Cookie` session (`l10n_session`; `HttpOnly; SameSite=Lax; Path=/; Secure` outside localhost); `get_identity()` resolves `?token=`, then `X-L10n-Token`, then the session cookie. GET API writes use `request_id` idempotency by design; `robots.txt` has `Disallow: /api/*token=`.
- **Status:** intentional — **do not change** unless the agent contract changes. Optional hygiene polish only (not in the core plan): `autocomplete="off"`/`new-password` hints on token inputs, and a docs reminder not to paste token URLs into third-party chat/referrers.

#### H4. No standard security headers
- **Evidence:** on `/`, `/keys`, `/lang/ru`, `/my`, `/identity`, `/activity`, `/leaderboard`, `/glossary`, `/languages`, `/review`, `/help`, `/about`, `/search`, 404, `/llms.txt`, `/AGENTS.md`: **no** `Content-Security-Policy`, `Strict-Transport-Security`, `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`, `Permissions-Policy`. Present: Cloudflare `server`, `NEL`, `Report-To`, `cache-control: no-cache`, `vary: accept-encoding`, `content-encoding: zstd`, `cf-cache-status: DYNAMIC`, empty `x-robots-tag:` (404 has `noindex`).
- **Positives:** HTTP→HTTPS 301; wildcard cert `*.nyrds.net` (Google Trust Services, valid 26.11.2026–24.02.2027); TLSv1.2 negotiated with ECDHE-ECDSA-CHACHA20-POLY1305; HTTP/2; zstd compression works (`/` 22,612 B → 5,779 B wire).
- **Impact:** no HSTS means an initial HTTP visit can be intercepted before redirect; no CSP is notable because every page has inline CSS/JS plus an external Cloudflare beacon script; clickjacking/referrer leakage unmitigated.

#### H5. Intermittent latency/stalls — likely direct-path network issue; verify via documented proxy
- **Evidence (direct path in this run):** read-only mobile-UA measurements: TTFB `/` 3.59 s (repeat 4.62 s), `/keys` 7.12 s, `/lang/ru` 7.90 s, `/review` **17.86 s**, `/work?lang=ru&status=missing` **10.76 s**, `/my` 0.66–10.68 s (browser `fetch('/my')` measured 10,678 ms), `/activity` 0.75 s, `/leaderboard` 1.98 s; plain `curl /` received 20,508 B then timed out at 90 s; repeated GETs for `/`, `/keys`, `/ledger`, `/lang/zh-rTW`, `/activity` returned headers then stalled >15 s; 8 concurrent iframe loads of public pages all hit a 40 s timeout in-browser; `/lang/en` navigation took 15.8 s.
- **Site-docs context:** `docs/l10n-site-completion-prompt.md` §5 says to export `https_proxy=http://192.168.55.75:3128` for l10n.nyrds.net; on the direct path responses larger than ~16 KB stall mid-body until timeout, while through the proxy the same 52 KB response takes <2 s (`fix-summary.md` also saw ~2.9 s via proxy). A single proxy spot-check from this environment returned `/` 200 TTFB 4.37 s / total 4.47 s (5,498 B) and `/review` timed out at 20 s — so proxy timings are mixed and need a proper measurement round.
- **Impact / classification:** treat as **network-path dependent**, not a confirmed server defect; re-test all timings through the proxy. Separate, real optimisation items that remain: `cache-control: no-cache`, no `ETag`/`Last-Modified`, `cf-cache-status: DYNAMIC` (tracked in the fix plan), so every navigation re-fetches uncached HTML.

#### H6. Table sorting unavailable on phones; sort affordance poor/invalid semantics
- **Evidence:** live CSS `@media (max-width:640px){ table.stack tr:first-child{display:none} }` hides the header row where `th` sort controls live (JS assigns `tabIndex=0`, `role="button"`, `title="sort by this column"`, `aria-sort`). No mobile sort control exists in live HTML. On desktop, no visible sort indicator until a header is clicked; `title` tooltips do not appear on touch; `aria-sort` on `role=button` is invalid (should be on a column header). Sort JS (2.5 KB) is included on every page, including pages without tables (`/help`, `/about`, `/identity`).
- **Impact:** the 35-locale table and 50-row `/keys` table cannot be sorted on a phone; tapping column headers is impossible because they are `display:none`.

#### H7. Form fields lack programmatic labels; validation guidance missing
- **Evidence:** header search = placeholder `search` only; `/keys` filter inputs `q`, `lang`, `family` have text labels outside inputs (not `<label for>`/`aria-label`); `/search` form fields `q`, `lang` same; `/work` filters `lang`, `status`, `ref`, `family`, `key` same (only `over_budget` checkbox is wrapped in `<label>`); `/identity` fields have adjacent plain text; `/unit` `preview` textarea and `ctext` have placeholder only (note/from/token are implicitly wrapped in `<label>`, which is valid). Live `/identity` shows `pattern="[A-Za-z0-9_-]{1,32}"` with **no visible rule text** — users only see a native error after submit. No `aria-label` anywhere on the site.
- **Impact:** screen-reader/touch users cannot tell field purpose reliably; identity claim errors are opaque until a full reload.

#### H8. Proposal form (core translator workflow) uses GET; check requires reload
- **Evidence:** `/unit?...`:
  - `<form class=tx method=get action=/unit#propose>` containing `textarea name=preview`, `note`, `ref_lang`.
  - `<p class=dim>The check runs the same validation as a real submit; if it passes, the Submit button appears below.</p>`
  - `<form method=post action=/unit>` comment form with `ctext` + password `token`.
  - Duplicate `id=propose` on `<div id=propose>` and `<h2 id=propose>`.
- **Impact:** translation text (possibly long, non-ASCII, with special chars) is put into the query string — URL-length truncation risk, text leaks into history/logs/referrers, and the validation round-trip is a full page reload on a variable-latency server. On mobile this adds friction to the very action the site exists for.

#### H9. Inconsistent key/unit/language counters across the site
- **Evidence:**
  - `/`: “2938 keys, 35 locales”; each locale row shows `units 3911`; English row `accepted 2938, missing 0, done 75%`.
  - `/keys`: “this is the whole inventory (3236 keys match)”; `/api/keys?limit=2` reports `total: 3236`.
  - `/help`: “The game has about 3,200 of them and speaks 22 languages.”
  - `/about`: “one unit per key and language - about 70,000 in all” (35 × 3,911 = 136,885).
  - `/llms.txt`: “22 locales” (site lists 35).
  - `/lang/ru`: `units 3911, accepted 3130, missing 392, stale 0, contested 0, covered 3` → sum 3,525, leaving 386 unexplained.
  - No legend on `/` or `/keys` explaining key vs unit; explanation only buried in `/help`; English source locale is shown as only “75 % done”.
- **Impact:** a translator cannot tell how much work actually exists or what “done” means.

#### H10. Locale document `lang`/`dir` applied to the English interface
- **Evidence:** `/lang/ru` serves `<html lang="ru" dir="ltr">` while all navigation, headings, labels and footer are English. `/lang/ar` serves `<html lang="ar" dir="rtl">`, so the whole English UI (nav, search form, headings, footer) is mirrored RTL; only a CSS rule `[dir=rtl] .loc-text` targets translated content, but the global `dir` flips everything.
- **Impact:** screen readers announce English chrome in Russian/Arabic; bidi punctuation in English source lines can display incorrectly; on Arabic pages the familiar header/search layout flips sides unexpectedly.

#### H11. Broken/truncated page copy (visible defects)
- **Evidence:**
  - `/about`: paragraph and `<ul>` items are visibly truncated/glued in the live HTML, e.g. `corrections are new variants with a parent - nothing is ever overwritten or deleted. (vetted identities) and suggestions. Everyone votes; acceptance rules and karma are documented in the design. ... A refused proposal stores nothing. ?format=json; POST /mcp is the MCP door (JSON-RPC).` and list items ending mid-sentence (`...every other language takes wiki-style edits`, `...the same checks the repo tools enforce`, `...the same answers as JSON via`).
  - `/help`: `<h2 id=width>The width line: &lt;code&gt;width 84.2px / limit 110px&lt;/code&gt;</h2>` — user sees literal `<code>...</code>`; phrase “the bat is stored forms” is broken/incomplete.
  - `/search?q=test`: French result shows `l\'épreuve` (stray backslash; HTML `l\&#x27;épreuve`).
  - `/lang/ru`: plural categories list `few many one` without `other` (Russian has one/few/many/other; `/lang/ar` correctly lists all six: zero, one, two, few, many, other).
- **Impact:** visible quality defects erode trust in a site whose purpose is high-quality translations; `/about` reads as if content was lost.

#### H12. Long, unmanageable mobile pages with tiny pagination
- **Evidence:** `/keys` at 390 px is 8,391 px tall for 50 rows (of 3,236 keys) with tiny offset links (`?offset=50`, `?offset=3200`); `/search?q=test` renders 50 result rows in a single column; `/review` had a 10.77 s fetch and 727 quality items; `/work` and `/activity` are long lists; pagination/back-to-top/sticky controls present in local fixes are absent on live; secondary nav is hidden inside a 17 px-tall “more” summary.
- **Impact:** endless scrolling and thumb travel; losing your place after every action or reload.

### MEDIUM

- **M1. Uncached per-page inline assets:** each page inlines the same 7,212 B CSS and 2,543 B JS (32–55% of HTML on small pages); `cache-control: no-cache`, no `ETag`/`Last-Modified`, `cf-cache-status: DYNAMIC`; JS sort shipped even where no table exists; no preload hints; only external request is `static.cloudflareinsights.com/beacon.min.js` (SRI + crossorigin present).
- **M2. Contrast failures and near-invisible controls (light and dark):** computed from live CSS — `.dim #777` on `#f7f4ee` ≈ **4.08:1** (fails AA 4.5; used for stacked cell labels at 0.8em, metadata, footer text); `.warn #b60` ≈ **3.82:1**; `.ok #282` ≈ **4.47:1** (borderline fail); `.err #c33` ≈ 4.68:1 (pass); links `#36b` ≈ 5.09:1 (AA normal pass, AAA fail); `.rt #667` ≈ 5.23:1. Dark theme input/button border `#3a3f45` on input surface `#22262a` ≈ **1.43:1** (from the same live CSS; prior run flagged it) — fields and buttons are barely delineated in dark mode.
- **M3. Small metadata typography on mobile:** `.rt` 0.85em (~13.6 px), `.badge` 0.8em (~12.8 px), stacked `td[data-label]::before` 0.8em (~12.8 px), `.usage details summary` 0.85em, context `pre` 0.82em; `/work` metadata previously measured down to ~10.9 px; footer `.rt` ~13.6 px.
- **M4. Missing mobile/PWA metadata:** `/favicon.ico` 404 (no `<link rel=icon>`), `/manifest.json` 404, `/sitemap.xml` 404, no `meta description`, Open Graph tags, `theme-color`, or `apple-touch-icon`. Browser tab shows generic icon; “Add to Home Screen” has no icon/name; share previews have no description.
- **M5. 404 and footer leak internal terminology:** 404 page is the full 11 KB layout with `no_page - no page at /...`; footer shows `agent contract · llms.txt` and version `v0.2.5` without a “beta” label; duplicate `/identity` link (`sign in` and `identity`) in header; no active-page indicator (`aria-current` absent live).
- **M6. Locale codes confuse web users:** `in` for Indonesian (deprecated ISO code; modern `id`), `es-rMX`, `pt-rBR`, `pt-rPT`, `zh-rCN`, `zh-rTW` (Android resource qualification style with `-r`), `fil`, `nb`, `la`. Internally consistent across `/lang/...` and `?lang=`; still non-standard for web users/translators. Home lists 35 locales with no search; sorting is hidden on mobile (H6).
- **M7. Public maintenance/QA surfaces without explanation:** `/review` (pending proposals and “data quality (727)”), `/activity` (moderation log: `source_sync`, `shots_sync`, `git_diverge`, `moderation ... reject ... export gate failure`, `usage_sync ... at 38148f88a0`, git hashes, usernames), `/activity?format=rss`, and `/identity` “recent identities” list include test/QА names (`zzz-qa-probe-nonexist`, `zcode-qa`, `qa-browser-round`). `/llms.txt` and `/AGENTS.md` list the full API map including maintainer endpoints (`/api/moderate`, `/api/budget`, `/api/review`, `/api/usage_sync`, `/api/shots_sync`, `/api/export_state`) and `GET /api/identity?name=`. No secrets/tokens/internal hosts found in those documents. Likely intentional transparency, but ordinary users see what looks like an admin area.
- **M8. `/work` filter ergonomics:** narrow `size=4/4/8/12` inputs; no labels; default checkbox ~13 px inside a short label; filter button gets 16 px/40 px via CSS but is still under 44 px; page fetch measured 10.76 s.
- **M9. Other small form/input gaps:** no `autocomplete` on identity token (password manager may not fill/save correctly) and comment-form token on `/unit` (also `value=""`); `inputmode`/`enterkeyhint` missing on most fields (header search has `enterkeyhint=search`; unit textarea has `enterkeyhint=done`); header search lacks `type=search` clear button.
- **M10. External link handling / minor semantics:** `/about` GitHub link opens same tab without `target/rel` (unit usage links correctly use `target=_blank rel=noopener`); tables lack `<caption>` and `scope`; home page has only `h1` and no section heading for the table; sort JS reloads/attaches on page load even without tables.
- **M11. `prefers-reduced-motion` / focus styles:** no custom `:focus-visible` styling exists in live CSS (browser default only); no transitions/animations, so reduced-motion is fine.

### LOW / OBSERVATIONS

- TLSv1.2 negotiated on test (certificate valid; TLS1.3 not negotiated by this client probe); HTTP→HTTPS 301 correct; HTTP/2 and zstd good.
- Search query XSS escaped correctly (`q=<b>x</b>` → `&lt;b&gt;x&lt;/b&gt;` in HTML, no raw `<b>`; “nothing found”).
- `viewport` content `width=device-width,initial-scale=1` (pinch-zoom not disabled — good).
- No horizontal overflow detected at 390 px on `/`, `/keys`, `/lang/ru`, `/lang/en`, `/identity` (scrollWidth = 390).
- Good presentational choices worth keeping: `overflow-wrap:anywhere`, `code{word-break:break-all}`, `pre{overflow-x:auto}`, stacked table rows with `data-label`, dark theme support, `aria-sort` update logic, `enterkeyhint` on search/textarea, unique `<title>` per page, exactly one `h1` per audited page, correct search escaping, empty states (e.g. glossary “empty yet - add the first term below”, activity empty state per static audit).
- `/lang/ar`: bidi text renders; `dir=rtl` scope issue covered in H10.
- No `<img>` on public pages audited, so image `alt` is not applicable there (unit pages can include screenshots `figure.shot`; those images carry no `alt` per static review of markup patterns — verify when screenshot feature is populated).
- `x-robots-tag:` empty header on normal pages; robots.txt exists (`Disallow: /api/*token=`), `llms.txt` and `AGENTS.md` return 200.

---

## 5. What works well (keep)

- HTTPS enforcement (301), valid wildcard TLS certificate, HTTP/2, zstd compression on HTML.
- Server-rendered HTML with small payloads (5–10 KB wire per page), no third-party fonts/images; only Cloudflare analytics beacon.
- Zero horizontal overflow at 390 px on all measured pages; long strings break/wrap; non-stacked tables scroll horizontally with gradient hint; stacked table cards with data labels.
- Pinch-zoom remains enabled; mobile CSS raises body text to 16 px and `button`/`input[type=submit]` to 16 px/40 px.
- Dark theme via `prefers-color-scheme`; SSR tables are semantic `<table>` with `th`/`td`; `<html lang>` is present on every page (though wrong for locale pages, see H10); one `h1` per page; unique page titles.
- XSS escaping in search is correct; no secrets found in `/llms.txt` or `/AGENTS.md`; empty states exist; `enterkeyhint` used on header search and translation textarea; unit usage links open new tab with `rel=noopener`.

---

## 6. Suggested remediation order (advisory — no changes made)

**Full prioritised plan with tasks, files and verification steps:** [l10n-mobile-qa-report/fix-plan.md](fix-plan.md). Identity GET (H3) is excluded by design; latency (H5) is retested through the documented proxy.

1. **Fix live deployment gap first:** deploy/verify the local `fix-summary.md` fixes (mobile 16 px/44 px controls, labels, RTL/lang scoping, sort bar, pagination, favicon/manifest, contrast) if they are intended for production; they are absent on live today.
2. **H4 / caching:** add security headers (CSP with nonce/hash for inline assets, HSTS, XCTO, XFO/frame-ancestors, Referrer-Policy, Permissions-Policy), add `ETag`/`Last-Modified` and sensible caching for public HTML/static assets, and measure latency through the documented proxy. Identity GET per H3 stays as designed.
3. **H1 / H2 / H6 / H12:** enlarge touch targets to ≥44 px (especially nav, locale rows, key rows, pagers, summaries), raise input/select/textarea font-size to ≥16 px and height ≥44 px, add a mobile sort control or keep header row accessible, add top+bottom pagination and back-to-top/sticky filter for long lists.
4. **H7 / H8 / M8:** programmatically label all fields; show name rules and inline validation; convert `/unit` “check” to POST (or JS validation) so translation text never enters URLs and avoids full reload; convert state-changing links to POST.
5. **H9 / H10 / H11:** reconcile all counts/labels and define “key vs unit” and “done” once; scope `lang`/`dir` to translated content instead of `<html>`; repair `/about` truncation, `/help` escaped `<code>` and broken phrase, `/search` escaping artifact, Russian `plural categories` list.
6. **M1–M7:** externalize/cache inline CSS/JS, fix light contrast tokens and dark input borders, add favicon/manifest/meta descriptions, clean internal error/agent terminology from end-user surfaces, restrict or label maintainer views and test identities, normalize/reason locale codes if web exposure matters.

---

## 7. Appendix — raw evidence notes

- Browser computed measurements (390 × 844): home 52/52 targets <44 px; `/keys` 157 targets / 143 <24 px / body height 8,391 px; `/lang/ru` 31 targets / 18 <24 px / body height 933 px; `/identity` inputs 13.3333 px font, 21 px height; `/keys` select 19 px height; header search input 315 × 21 px, 13.3333 px.
- Server HTML facts: `<meta name=viewport content="width=device-width,initial-scale=1">`; CSS 7,212 B + JS 2,543 B inline on every fetched page; `table.stack tr:first-child{display:none}` inside `@media (max-width: 640px)`; all `/identity` forms `method=get`; `/unit` propose form `method=get action=/unit#propose`; duplicate `id=propose`; `<html lang=ar dir=rtl>` on `/lang/ar`; `<html lang=ru dir=ltr>` on `/lang/ru`.
- HTTP/TLS facts: `HTTP/1.1 301` http→https; `HTTP/2 200`; `server: cloudflare`; `content-encoding: zstd`; `cache-control: no-cache`; no `Set-Cookie` on public GETs; TLS `*.nyrds.net` GTS WE1 valid 2026-11-26→2027-02-24; `robots.txt` 200; `/llms.txt` 200; `/AGENTS.md` 200; `/favicon.ico`, `/manifest.json`, `/sitemap.xml` 404; 404 page includes `no_page - no page at ...`.
- Timing notes: TTFB `/` 3.59/4.62 s; `/keys` 7.12 s; `/lang/ru` 7.90 s; `/review` 17.86 s (and 10.85 s in another check); `/work?lang=ru&status=missing` 10.76 s; browser `fetch('/my')` 10,678 ms; several requests stalled >15 s after headers; 8 parallel iframe loads timed out at 40 s; `curl /` timed out at 90 s with 20,508 bytes received.
- Existing workspace artifacts referenced: `l10n-mobile-qa-report/report.md` (prior run), `l10n-mobile-qa-report/fix-summary.md` (states deployment not done), `l10n-mobile-qa-report/screenshots/` (prior screenshots), `l10n-mobile-qa-report/after-fixes/` (local verification screenshots). Static-audit evidence file from this run: `/tmp/gigatool/l10n/static-findings.md`.
