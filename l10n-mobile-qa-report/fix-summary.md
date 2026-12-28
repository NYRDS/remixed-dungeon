# l10n.nyrds.net — Mobile QA Fix Summary

**Date:** 2026-12-28  
**Files changed:**
- `tools/l10n_site/site.py`
- `tools/l10n_site/checks.py`
- `tools/l10n_site/tests.py`

**Not changed (by design):** item #4 — identity token forms stay `GET /identity`. Confirmed the human session flow already exists: `/identity` sets `l10n_session` (`HttpOnly; SameSite=Lax; Path=/; Secure` outside localhost), and `get_identity()` resolves `?token=`, then `X-L10n-Token`, then the session cookie.

---

## Fixes applied (all findings except #4)

### High priority
- **H1 Homepage locale links:** the whole locale link now wraps `<code>locale</code>` + language name; mobile rows are full-width flex targets with a 44 px minimum height and a small gap. Verified 357×52 px at 390 px and 287×52 px at 320 px.
- **H2 Input zoom / sizes:** mobile inputs, selects and textareas are 16 px with a 44 px minimum height; inputs have comfortable padding; submit buttons are at least 44 px high/44 px wide.
- **H3 Touch targets:** 44×44 px minimum for nav links, “more” summary and links, queue links, table key/badge links, context summaries, pager links, footer links; checkbox is 20×20 px inside a 44 px-tall label target.
- **H5 Language metadata / RTL scoping:** the UI shell is always `<html lang=en dir=ltr>`; translated content carries its own `lang`/`dir` attributes (unit variants/renders/references/source, search result text, glossary definitions, work reference cells, proposal text, review quality/pending text). `/lang/ar` no longer mirrors the English UI; `.loc-text` applies RTL only to the locale content. Verified on `/lang/ar`, `/unit?...&lang=ar`, and `/search?q=e`.
- **H6 Server behavior:** verified the large-response stalls are on the direct network path (through the documented proxy `/` and `/keys` complete in ~2.9 s). Added origin gzip support for compressible text/JSON/SVG responses when the client accepts gzip, plus an explicit `wfile.flush()`, and a regression test.

### Medium priority
- **M1 Mobile sorting / table accessibility:** added a JS-generated mobile sort bar (`sort by` select + direction button) for stacked tables, wired to the existing sort logic (`aria-sort` updated, row order changes). Stacked cells now include real `.cell-label` spans in the DOM (visible on mobile, hidden on desktop), so screen readers and no-pseudo-content environments get column labels.
- **M2 Labels:** added programmatic labels for header search, `/keys` filters, `/work` filters, `/search` form fields (and hid the duplicate nav search form on `/search`), `/identity` claim/token/recovery fields, and unit translation/discussion fields; submit controls keep accessible names via their values.
- **M3 Contrast:** light palette updated (`.dim #5f6670`, `.ok #1b6b1b`, `.warn #8a4c00`, badge border `#6b7480`, context summary `#586273`); dark input/border updated to `#707b86` (≥3:1 against input and body backgrounds); focus-visible outlines added.
- **M4 Small typography:** `.rt` and `.badge` are `.9em`, nested `.rt .rt`/`.rt .badge` reset to `1em` (fixing the 10.88/11.56 px /work metadata), context summary/pre and captions are `.9em`, mobile stacked cell labels are `.9em`.
- **M5 Long pages / navigation:** pagination added or surfaced top+bottom on `/work`, `/keys`, `/search` (20/page), `/activity` (25/page), `/review` pending and data-quality tables (20/page); pager links are 44 px targets; activity shows an empty-state message; fixed back-to-top button appears after 500 px of scroll; `/help` TOC and language lists get larger touch targets; `/review` now explains maintainer-only actions when signed out. (Full sticky nav was not added to keep the narrow viewport usable; pagination + back-to-top cover the long-page issue.)
- **M6 Unit page:** removed the duplicate `id=propose` (kept the `<div id=propose>` anchor); source links show `File.java:line` with the full path in `title`; `table.src` stacks as blocks on mobile instead of creating a tall two-column squeeze; slot validation messages list `{0}, {1:obj}` instead of raw Python tuples.
- **M7 Identity UX:** added visible name rules (`1-32 letters, digits, _ or -`), `autocomplete=username`/`off` hints, labelled fields, and the review sign-in hint. **GET token flow remains unchanged by design.**

### Low priority / polish
- Added `/favicon.svg` + `/favicon.ico` 200 responses and `<link rel=icon>`.
- Added `/manifest.webmanifest` and light/dark `theme-color` meta tags.
- Added `aria-current=page` active nav state, skip link, `<main id=main>` landmark, unique `toTop` back-to-top control, footer link touch targets, and removed the duplicate search form on `/search`.
- Shortened mobile source-link labels and improved no-table empty state on `/activity`.

---

## Verification

- **Automated tests:** `python3 tools/l10n_site/tests.py` → **all tests passed** (includes new regression checks for mobile CSS/targets, labels, language attributes, pagination, sorting markup, favicon/manifest, gzip, validation wording, and unchanged GET identity flow).
- **Mobile layout verification at 390 px and 320 px:** no horizontal overflow on `/`, `/lang/ar`, `/lang/ru`, `/keys`, `/work`, `/unit` (de/ar), `/identity`, `/review`, `/activity`, `/search`; inputs have font ≥16 px and height ≥44 px; no unlabeled fields; nav/more/locale/queue/table/context/footer/pager targets ≥44 px high; sortbar visible and functional; RTL scoped to locale content; back-to-top works on tall pages.
- **Post-fix screenshots:** `l10n-mobile-qa-report/after-fixes/` (home, Arabic RTL scoping, keys, work queue, unit, identity, review, activity, dark mode).
- **Deployment:** not deployed to the live site in this task (local code + tests + fixture verification only).
