# l10n.nyrds.net — Mobile QA & UX Report

**Site:** https://l10n.nyrds.net  
**Test date:** 28 December 2026  
**Viewports tested:** 390 × 844 (primary mobile), 320 × 844 (small phone), 844 × 390 (landscape), plus dark-mode rendering  
**Scope:** Public pages and read-only flows: `/`, `/keys`, `/search`, `/lang/ru`, `/lang/ar`, `/work`, `/unit`, `/identity`, `/my`, `/review`, `/glossary`, `/languages`, `/activity`, `/leaderboard`, `/help`, `/about`, and a 404 URL.  
**Method:** Live mobile-viewport inspection at 390 px, saved-DOM/computed-layout measurements at 320 and 390 px, landscape-width measurements, CSS/contrast analysis, and read-only HTTP timing checks. No account was created and no proposals, votes, or glossary entries were submitted.  
**Report only — no site changes or fixes were applied.**

---

## Executive summary

The site is lightweight and has a solid responsive baseline: **zero horizontal page overflow at 320, 390, and 844 px** across all tested pages, stacked table layouts, a working dark mode, and useful empty/error states. The payload is small (shared ~7.2 KB inline CSS, ~2.5 KB inline JS, no external fonts/images).

However, mobile usability is significantly held back by:

1. **Primary language links on the home page are tiny, code-only tap targets** — as small as 8 × 17 px.
2. **All text inputs use a 13.33 px font and are ~21 px high**, causing iOS Safari to zoom on focus and making forms hard to operate.
3. **Widespread sub-44 px touch targets**: navigation links, work-queue actions, table links, expanders, checkboxes.
4. **Identity tokens are submitted with GET**, exposing them in URLs, history, and logs.
5. **Locale pages set `lang`/`dir` on the whole document**, mislabeling English UI for screen readers and mirroring the English UI on the Arabic page.
6. **Intermittent server delays and hanging responses** (some pages return a full body but keep the connection open >40 s).
7. **Table sorting is unavailable on phones** because mobile CSS hides the table header row.
8. **Many form fields lack programmatically associated labels.**
9. **Several light-mode colors fail WCAG contrast**, dark-mode input borders are nearly invisible, and many labels/badges are very small (down to ~10.9 px).
10. **Very long pages with no mobile pagination/filtering** (up to ~16,000 px tall) and secondary navigation hidden behind a 17 px-tall “more” summary.

---

## Screenshot gallery

All screenshots are 390 CSS px wide rendered at 2× DPR (780 px wide images). The dark-mode screenshot was captured via forced dark scheme.

### 1. Home — locale list at 390 px

![Home page mobile](screenshots/01-home-locales.png)

The main navigation stacks into several rows. Each locale entry shows a small underlined language code (only the code is a link, 8–48 × 17 px) followed by an unlinked language name and run-on statistics.

### 2. Russian language dashboard at 390 px

![Russian dashboard mobile](screenshots/02-lang-ru-dashboard.png)

The work-queue links (`missing`, `stale`, `contested`, `over budget`, `needs a native speaker`) are 17 px-high inline links. Status numbers and metadata are also small.

### 3. Keys inventory and filters at 390 px

![Keys filters mobile](screenshots/03-keys-filters.png)

Filter fields are full-width but only ~21 px high with 13.33 px text. Stacked result rows display via CSS `data-label` pseudo-elements; the sortable header row is hidden.

### 4. Work queue at 390 px

![Work queue mobile](screenshots/04-work-queue.png)

The filter form works, but inputs/selects are 19–21 px high. Row metadata includes ~10.9 px and ~11.6 px text (`plain`, `136.0px`). The “over budget” checkbox is 13 × 13 px.

### 5. Unit page — propose and discussion area at 390 px

![Unit propose form mobile](screenshots/05-unit-propose.png)

The textarea relies on a placeholder only. Controls are narrow and ~21 px high. The page also has a duplicate `id="propose"` (on both a `<div>` and an `<h2>`).

### 6a. Identity page — top at 390 px

![Identity page top mobile](screenshots/06a-identity-top.png)

Plain-text captions (`name`) are not associated `<label>` elements; inputs are 21 px high with 13.33 px text.

### 6b. Identity page — token and recovery forms at 390 px

![Identity token forms mobile](screenshots/06b-identity-token-forms.png)

Both token forms use `method="get"`, placing password/token values in the URL. Recovery inputs are also unlabeled.

### 7. Review page at 390 px

![Review page mobile](screenshots/07-review-queue.png)

Three large stacked tables make this page ~10,772 px tall at 390 px. The “actions” cells are empty when signed out and there is no sign-in hint on this page.

### 8. Arabic dashboard at 390 px — full-page RTL mirroring

![Arabic RTL mobile](screenshots/08-lang-ar-rtl.png)

`<html lang="ar" dir="rtl">` flips the entire English UI into RTL: navigation, search form, and status text are reversed and right-aligned.

### 9. Search results at 390 px

![Search results mobile](screenshots/09-search-results.png)

Search results stack into a tall single column (~4,288 px for 50 rows). There is a second search form in addition to the header search; inputs are unlabeled and 21 px high.

### 10. Home page — dark mode

![Home dark mode mobile](screenshots/10-home-dark.png)

Dark mode is implemented via `prefers-color-scheme` and has good text contrast. However, input/button borders against surfaces are very low contrast (1.43:1).

---

## Findings by severity

### High priority

#### H1. Homepage language selection uses tiny code-only links
Each locale link is rendered as `<a href="/lang/ar">ar</a> <span class="dim">Arabic</span>`. The language name is not clickable and the row is not a link. Measured link sizes at 390 px include:

| Locale code | Link width × height |
|---|---:|
| `it` | 8 × 17 px |
| `tr` | 9 × 17 px |
| `fr` | 10 × 17 px |
| `ar` | 12 × 17 px |
| `es-rMX` | 47 × 17 px |

This is the primary navigation action on the mobile home page.

#### H2. Inputs are 13.33 px and trigger iOS focus zoom
Computed styles across all forms show:

- Text inputs, textareas, and selects: **13.3333 px font**.
- Height: **21 px** for inputs/textareas, **19 px** for selects.
- Submit buttons: **40 px high** (CSS `min-height: 40px`, `min-width: 44px`).
- Mobile CSS sets `body` to 16 px but never sets `input, select, textarea { font-size: 16px; }`.

iOS Safari zooms the viewport automatically when focusing a field below 16 px, causing layout jumps on every form interaction. Affected screens include header search, `/keys`, `/work`, `/search`, `/identity`, `/glossary`, `/languages`, and `/unit`.

#### H3. Widespread undersized touch targets
| Element | Measured size |
|---|---|
| Main nav links | height 29 px |
| “more” `<summary>` | 33 × 17 px |
| Opened “more” links | height 29 px, ~1.6 px vertical spacing |
| Homepage locale links | height 17 px, widths 8–48 px |
| Work-queue links on `/lang/ru` | height 17 px |
| Table key links | height 17 px |
| Unit page context expanders | 331 × 16 px |
| `/work` checkbox | 13 × 13 px |
| Footer links | ~15 px high |

The 1.6 px vertical gaps in the wrapped nav and 16–17 px action links create a high risk of mis-taps on a phone.

#### H4. Identity token submission uses GET
On `/identity`, all identity forms use `method="get"`:

- `claim` form
- `token` form (`type=password`)
- `recover_name` + `recover_token` form (`type=password`)

Tokens therefore appear in the address bar, browser history, screenshots, shared links, server/Cloudflare logs, and referrer headers. These forms should use POST. Token fields also lack autocomplete hints.

#### H5. Document language/direction incorrect on locale pages
- `/lang/ru`, `/work?lang=ru`, `/unit?lang=ru` set `<html lang="ru">` while the entire UI is still English → screen readers pronounce English UI as Russian.
- `/lang/ar` sets `<html lang="ar" dir="rtl">` → the whole English navigation and form layout mirrors to RTL (see screenshot 08).
- Translated strings in table/search results (e.g., Arabic/Russian rows on `/search`) do not have per-element `lang` attributes.

#### H6. Intermittent server delays and hanging responses
Observed on 28 December 2026:

- Some full responses never complete within 40 s:
  - `/` — HTTP 200, TTFB **2.90 s**, 20,508 bytes received, curl timed out at **40.0 s**.
  - `/keys` — HTTP 200, TTFB **2.11 s**, 18,701 bytes received, timed out at **40.0 s**.
  - `/review` — HTTP 200, TTFB **9.29 s**, 20,070 bytes received, timed out at **40.0 s**.
- Other pages completed normally:
  - `/work?lang=ru&status=missing` — 2.57 s
  - `/unit?key=Char_Hit_m&lang=ru` — 1.32 s
- Earlier successful requests ranged from **0.5 s to 13.5 s**; several browser navigations produced blank documents and required reload.
- A batch of 16 parallel fetches had **10 timeouts at 7 s**.

Payloads are small; this is server/edge reliability rather than page weight.

---

### Medium priority

#### M1. Sorting is hidden on mobile
The sorting script attaches handlers and `role="button"`/`tabindex="0"` to `<th>` elements. Mobile CSS hides the entire header row:

```css
table.stack tr:first-child { display: none; }
```

Measured `thVisible: false` on `/`, `/keys`, `/work`, `/lang/ru`, `/lang/ar`, `/activity`, `/review`, `/identity`, and `/search`. Mobile users cannot sort any of these tables. The missing header row also drops semantic table headers; stacked cells rely on CSS `::before` content, which assistive technology does not reliably expose as headers.

In landscape (844 × 390), the desktop table header reappears but is only 24 px high — still a small touch target.

#### M2. Missing programmatically associated labels
Fields with no `<label>`, `aria-label`, or `aria-labelledby` (even if visually labeled nearby or placeholder-labeled):

- Header search `q` on every page (placeholder only)
- `/keys`: `q`, `lang`, `family`
- `/work`: `lang`, `status`, `ref`, `family`, `key`
- `/search`: body `q`, `lang`
- `/identity`: `claim`, `token`, `recover_name`, `recover_token`
- `/unit`: `preview` textarea, `ctext` discussion field

Glossary and language request forms mostly wrap inputs in `<label>` correctly. Submit buttons with `value` are omitted here because their value forms an accessible name.

#### M3. Color contrast failures
**Light mode** (body `#f7f4ee`):

| Token | Ratio | Notes |
|---|---:|---|
| `.dim` `#777` | **4.08:1** | Below 4.5:1 AA normal text |
| `.ok` `#228822` | **4.15:1** | Below 4.5:1 |
| `.warn` `#bb6600` | **3.82:1** | Below 4.5:1 |
| Context summary `#8b95a3` | **2.76:1** | Far below AA |
| Badge border `#9999aa` | **2.55:1** | Below 3:1 UI contrast |

Many of these appear at 0.8–0.92 em (~12.8–14.7 px), where 4.5:1 is required. `.err` (4.68:1), links (5.09:1), `.rt` (5.13:1), `.en` (6.79:1), and body text (14.49:1) pass.

**Dark mode:**

- Text contrast is strong: body 13.54:1, links 9.53:1, metadata 7.87:1.
- Input/button border `#3a3f45` vs input background `#22262a` is **1.43:1**; vs body background **1.64:1**. Boundaries of controls are barely visible (3:1 required for UI components).

#### M4. Very small metadata text
- `/work` computed **10.88 px** for `plain` badges and **11.56 px** for pixel-width values.
- Count of elements below 14 px at 390 px: `/review` 62, `/keys` 52, `/unit` 29, `/help` 16, `/work` 14, `/lang/ar` 7, `/lang/ru` 5.
- Stacked table labels are ~12.8 px; `.rt` metadata is ~13.6 px.

#### M5. Extremely long pages with no mobile pagination or in-page filter

| Page | Scroll height at 390 px |
|---|---:|
| `/activity` (100 rows × 6 stacked cells) | **16,005 px** |
| `/review` (3 stacked tables: 6/31/51 rows) | **10,772 px** |
| `/keys` (51 rows) | **8,391 px** |
| `/help` | **7,317 px** |
| `/search` (50 rows) | **4,288 px** |
| `/` (35 locales) | **2,679 px** |

`/activity`, `/review`, and `/search` have no filter or pagination controls on mobile. The navigation is not sticky, there is no back-to-top control, and secondary navigation is hidden behind the 17 px “more” summary. Users must scroll thousands of pixels to search or switch sections.

#### M6. Unit page markup and density issues
- **Duplicate `id="propose"`** on `<div id=propose>` and `<h2 id=propose>` — invalid HTML and ambiguous anchor behavior.
- GitHub source links show full long Java paths wrapping 2–3 lines at 390 px; functional but cluttered. They do include `target="_blank" rel="noopener"`.
- Source/reference table (`table.src`) is not stacked on mobile; at 320 px its header cell becomes 133 px tall because the adjacent explanation wraps heavily.
- Translation “check” validation shows useful errors (e.g., slot-template mismatch), but wording is technical for non-developer translators.

#### M7. Identity UX gaps
- Claim-name rules (`[A-Za-z0-9_-]{1,32}`) are enforced by `pattern` but not shown as inline help before submitting.
- No autocomplete hints on claim/token inputs.
- `/review` shows empty “actions” columns when signed out without the explanation that `/my` provides.

---

### Low priority / polish

- `/favicon.ico` returns **404**; no site icon in browser tabs.
- No `theme-color` meta or web app manifest for mobile browser chrome.
- No active-navigation indicator (`aria-current`/class).
- No `<main>` landmark or skip link; navigation comes first in DOM order on every page.
- `/search` has two search forms (header + body).
- Interface is English-only across 35 locale workspaces.
- External GitHub links open in a new tab (good), but long path labels reduce scannability.

---

## What works well

- **Zero horizontal page overflow** at 320, 390, or 844 px across all tested pages. Long code/pre blocks scroll inside their own containers; URLs wrap.
- **Responsive stacked tables** on ≤640 px work structurally; homepage locale stats compress into a compact layout.
- **Viewport meta is present everywhere**: `width=device-width,initial-scale=1`, with no `maximum-scale`/`user-scalable=no` — pinch-zoom remains allowed.
- **Dark mode** is implemented via `prefers-color-scheme`; text contrast is strong (input borders are the exception).
- **Helpful empty/error states**: 404 page has recovery links; empty search shows “nothing found — try the …”; glossary explains its empty state; `/my` explains sign-in.
- **Validation exists**: translation check reports errors and explains that a passing check reveals Submit.
- **Lightweight payload**: ~7.2 KB shared inline CSS, ~2.5 KB inline JS, no external fonts/images; pages ~5–22 KB (review/activity ~38–43 KB).
- **Good input attributes where present**: `enterkeyhint=search` on header search; `enterkeyhint=go`, `autocapitalize=off`, `autocorrect=off`, `spellcheck=false` on claim; `enterkeyhint=done` on the translation textarea.
- **`details.more` navigation works without JavaScript** and stays within 371 px/320 px widths.

---

## Recommended fix order (for whoever implements the fixes)

1. Make the whole locale row/language name tappable; ensure touch targets ≥44 × 44 px.
2. Set form control font-size ≥16 px (prevents iOS zoom) and enlarge input/checkbox/summary hit areas.
3. Change identity token/recovery forms to POST; add visible name-rule hints and autocomplete attributes.
4. Correct `lang`/`dir` scoping and add per-element `lang` attributes for translated strings.
5. Investigate and stabilize server response completion/connection handling (stalls >40 s).
6. Restore mobile sorting via visible controls and preserve accessible table headers.
7. Add proper `<label>` associations; fix contrast and small metadata typography.
8. Improve navigation on long pages (pagination/filter/sticky or back-to-top) and add small polish (favicon, theme-color/manifest, active nav, main landmark).

---

## Test coverage summary

**Pages verified:** `/`, `/keys`, `/search?q=button`, `/search?q=zzzzzzqqq` (empty), `/lang/ru`, `/lang/ar`, `/work?lang=ru&status=missing`, `/unit?key=Char_Hit_m&lang=ru` (including check-form validation response), `/identity`, `/my`, `/review`, `/glossary`, `/languages`, `/activity`, `/leaderboard`, `/help`, `/about`, `/nope` (404).

**Responsive checks:** 320 and 390 px widths across all listed pages; 844 × 390 landscape for home, keys, activity, review, work, unit, identity, languages; no horizontal overflow found. Desktop/landscape sorting headers are visible at 24 px height; mobile stacked headers are hidden.

**Read-only confirmation:** No account claimed, no token entered, no vote or translation submitted, and no site files changed. Screenshots were rendered from pages downloaded from the live site for deterministic mobile capture.
