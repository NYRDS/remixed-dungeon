# l10n.nyrds.net — Visual Check of Deployed Mobile Site (2026-12-28)

**Method:** live pages loaded through the documented proxy in headless Chrome (Puppeteer), mobile viewport **390 × 844, DPR 2, touch + mobile**, Mobile Chrome UA; Cloudflare beacon blocked; screenshots are viewport captures (plus full-page captures for `/`, `/keys`, `/unit`, `/about`) and were inspected visually. Read-only — no site changes, no forms submitted.

**Artifacts:** `l10n-mobile-qa-report/after-deploy-screenshots/` — `01-home.png`, `02-keys.png`, `03-lang-ru.png`, `04-work-ru.png`, `05-unit-ru-top.png`, `06-unit-ru-propose.png`, `07-identity.png`, `08-lang-ar.png`, `09-unit-ar-rtl.png`, `10-about.png`, `11-help.png`, `12-home-dark.png`, four `*-full.png` captures, crops, and `metrics.json`.

---

## 1. What looks good on live

- **Layout/overflow:** all 12 captures at 390 px have document `scrollWidth = 390` — no horizontal scroll visible anywhere; long strings wrap.
- **Mobile controls:** search input, filter inputs/selects and the auth/unit forms are visibly 16 px text and 44 px tall; buttons ("go", "check", "comment", "claim") are 44 px tall with comfortable padding. Labels ("search key", "lang", "family", "note", "from", "token") are visible above/beside fields.
- **Home locale rows:** locale code + language name are now one full-width row link (357 × 52 px, flex) — much easier to tap than the old tiny code-only links; stats are color-coded and readable.
- **Sort controls:** the mobile `sort by` select + `A→Z` button is visible on home, `/keys`, `/work`, locale dashboards and the identity list; stacked table rows read as labelled cards.
- **Dark mode:** good contrast; inputs and buttons have visible borders; locale rows and sortbar remain legible.
- **Identity page:** claim/name rules now visible as a sentence ("1-32 letters, digits, _ or -"), labels and autocomplete-friendly inputs; layout clean, 0 under-44 px targets.
- **RTL scoping:** `/lang/ar` keeps the English shell LTR; the Arabic variant on `/unit?...&lang=ar` is right-aligned (`.loc-text lang="ar" dir="rtl"`) with width meter, while form labels stay LTR.
- **Unit page:** single `#propose` anchor, proposal form inputs are full width/44 px, discussion and history sections readable; back-to-top button present.
- **Footer links and top/bottom pagination** are visible; `/about` and `/identity` still show the full app chrome.

---

## 2. Visual / UX issues still seen on the deployed site

1. **Locale stats wrap in the middle of a value pair on home.** In full-page view, rows render like `… missing: 392 stale:` / `0 contested: 0 done: 80%` — the value `0` is separated from its label (`stale:`, also `contested:` for `sr`). Cause: inline stat spans without `white-space: nowrap` per label+value pair. Affects most locale rows; clearly visible in `crop-home-bottom.png`.
2. **Header is very tall and “more” is misaligned.** The four stacked rows (nav links, search+go, sign in, more) use ~400 px of the 844 px fold before the page H1; on `/identity`, `/keys`, `/unit` the main content starts around the middle of the first screen. “more” is indented ~16 px relative to `locales`/`sign in` (centered inside its 44–50 px min-width box), which reads as unintended indentation; there is no chevron/indicator that it expands.
3. **Sortbar wraps awkwardly and appears everywhere.** `sort by` + select fill one line, then the `A→Z` button drops alone to the next line, eating ~110–130 px and leaving empty space to the right. It repeats on tiny tables too (e.g. “recent identities”, “missing by family”), where sorting adds little value.
4. **Primary lists start below the fold.** On `/keys` and `/work` the header + filters + pager + sortbar push the first result row below the first 844 px screen; `/keys` page is **11,399 px tall** for 50 rows (was ~8,391 px before the fix). Visually the stacked rows are clean but low-density, making long scrolling unavoidable.
5. **Residual sub-44 px links (content links, not fixed in this deploy).** Measured live at 390 px:
   - `/keys`: 34 links `<44 px`, e.g. “all Abilities keys” 108 × 17;
   - `/lang/ru`: 5 (`family` badge 42 × 17, `Char_Hit_m` 80 × 17, activity links 17 px, `hermes` 46 × 17);
   - `/lang/ar`: 11 (activity/key links 17 px);
   - `/work`: 5 (checkbox 20 × 20, `plain` badge 42 × 19, hint link 272 × 17);
   - `/unit` (ru/en): 4 (`plain` 42 × 19, reference `de` 15 × 17, `Carcass.lua:15` 121 × 17, `identity` 49 × 17);
   - `/unit` ar: 5 (adds `all keys of CityBossLevel` 183 × 17, ref `ru` 13 × 17);
   - `/about`: 2 (`guide` 36 × 17, `the game` 339 × 35);
   - `/help`: 13 (in-page TOC/example links 16–17 px high);
   - `/` and `/identity`: 0 under 44 px.
   Inline text links look neat, but touch targets remain small.
6. **`/about` visibly broken (unchanged by deploy).** Screenshot confirms glued/truncated paragraphs and list items ending mid-sentence (`…corrections are new variants with a parent - nothing is ever overwritten or deleted. (vetted identities) and suggestions…`; bullets `…takes wiki-style edits`, `…same answers as JSON via`). Root cause remains `page_about` (`site.py:4742–4754`).
7. **Back-to-top button overlaps the footer text.** On `/unit` captures the floating `↑ top` pill sits on top of the footer sentence (“…takes edits a…”), obscuring text at page bottom.
8. **Public test identities visible in “recent identities”.** The `/identity` screenshot shows `zzz-qa-probe-nonexist` and `zcode-qa` listed above real names — confirms the earlier public-maintainer-surface note; no explanation that these are QA entries.
9. **Arabic propose form has mixed alignment.** The Arabic variant is correctly RTL, but the propose textarea placeholder “the translation” is right-aligned while the surrounding note/from labels stay LTR — slightly odd visually (minor; could be intentional for Arabic input).
10. **`/help` and `/unit` residual content defects still visible in lower sections** (from live HTML check): `/help` shows literal `&lt;code&gt;width 84.2px / limit 110px&lt;/code&gt;` and the “the bat is stored forms…” sentence; the `/unit` proposal form is still `GET`. Not newly introduced, tracked in `fix-plan.md`.

---

## 3. Summary

The deployed mobile batch **looks correct in its core goal**: clean 390 px layout, no overflow, 44 px inputs/buttons, tappable locale rows, visible labels, sortbar, dark mode, scoped RTL, readable unit/identity forms. The visual check found **new polish/regression items** worth folding into Track 1 of the fix plan:
- keep label+value stats together (no mid-pair wrap);
- tighten header spacing/alignment and the sortbar one-line layout;
- extend 44 px targets to remaining inline content links (keys “all … keys”, dashboards, work/unit badges, help TOC);
- fix `page_about` parser (visible broken copy);
- move/hide back-to-top so it does not cover footer text;
- annotate or hide test identities on `/identity`.

No code or live-site changes were made during this visual check.
