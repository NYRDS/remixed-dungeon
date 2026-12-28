# l10n.nyrds.net — Fix Implementation Summary (2026-12-28)

**Status:** implemented and **deployed to live** on 2026-12-28 (commits `59f9ae1dc` + follow-up `711895bd9`, pushed to `origin/master`); `python3 tools/l10n_site/tests.py` → **all l10n site tests passed**. See `deploy-verification-2026-12-28.md` §5 for live re-verification; follow-up fixes were required after the first deploy attempt: add `manifest-src 'self'` to CSP (manifest was blocked) and switch stacked locale cells to `display:inline-block` with `nowrap` (inline `nowrap` cells caused 489 px overflow on home).

---

## Implemented in this pass

### Mobile visual / UX fixes
- **Header compacted:** mobile nav is now a wrapping flex row; search takes a full second row; `more` summary left-aligned (no longer indented); secondary nav expands full width. (`site.py` page CSS)
- **Home locale stats:** added `white-space:nowrap` to stacked locale cells so `stale: 0` / `contested: 0` label+value never split across lines. Added legend `units = keys x locales (including generated and covered); done = accepted / units.`
- **Sortbar:** single-row flex layout (select flexes, direction button stays inline); removed the wrapped-second-line `A→Z` button.
- **Touch targets:** added mobile rule making inline content links in paragraphs/lists/definition lists/table cells at least 44 px high (`main p a, main li a, main dl a, main td a, main th a`), covering `all … keys` links, family badges, activity/key links, reference links, usage links, `/help` examples/TOC and `/about` links.
- **Back-to-top overlap:** footer gets `padding-bottom:3.2em` on mobile so the fixed `↑ top` pill no longer covers footer text.

### Content / parser fixes
- **`/about`:** fixed `page_about` bullet parser — continuation lines now stay in their bullet, paragraphs stay intact; bullets no longer truncated. Game link opens in new tab (`target=_blank rel=noopener`).
- **`/help`:** removed literal escaped `<code>` from the width-line heading; fixed the broken “the bat is stored forms…” sentence; counts are now generated from the DB (`keys`, `locales`, `units`) instead of hardcoded 3,200 / 22 / 70,000.
- **Counters:** home page key count now comes from the `keys` table (`COUNT(*)`) instead of the stale meta value; guide numbers are computed; `llms.txt` and the MCP size note no longer say “22 locales”.
- **404 page:** HTML error page shows friendly “Page not found – No page exists at that address” and no longer exposes the internal `no_page` code (JSON/API errors still keep `no_page`).
- **Identity page:** added note that public names are self-declared and QA probe identities may appear.
- **Unit check form:** proposal dry-run check is now `POST /unit` with `action=check` instead of GET; handler renders the preview HTML directly (no translation text in URL), preserves note/ref_lang values and token. API `GET /api/propose?...&dry_run=1` remains unchanged for agents.
- **Meta / SEO:** added meta description, Open Graph tags, `/sitemap.xml` route (static public pages + locale dashboards), sitemap reference in `robots.txt`.

### Backend / security / performance fixes
- **Security headers** on HTML/JSON/redirects: CSP (script hash for inline sort JS + Cloudflare beacon + self; `style-src 'self' 'unsafe-inline'` for inline style attributes; `frame-ancestors 'none'`; `object-src 'none'`), `Strict-Transport-Security` (1 year, includeSubDomains), `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy` (camera/mic/geo/payment off).
- **ETag + 304:** SHA-256-based `ETag` on 200 responses; `If-None-Match` returns 304 with cache/security headers.
- **Static caching:** `/favicon.svg`, `/favicon.ico`, `/manifest.webmanifest` get `Cache-Control: public, max-age=604800`; `/sitemap.xml` gets `max-age=3600`.
- **CSP hash:** computed once from the static inline sort script (`SCRIPT_HASH`); tests verify header hash matches page script.

### Tests added
`tools/l10n_site/tests.py`: updated mobile QA assertion for new `more` alignment; added checks for security headers + CSP script hash, ETag/304, static cache headers, sitemap/meta, fixed `/about` copy, `/help` copy/counts, home legend/CSS polish, friendly 404, identity QA note, `llms.txt` stale count, POST check form + POST preview response.

---

## Remaining open items (not implemented in this pass)
- `/search` shows `l\'épreuve` — data/exporter unescaping issue (`values-fr/strings_all.xml` uses Android `\'` escapes); needs import/export normalization or data cleanup.
- Russian plural categories list missing `other` (`/lang/ru`) — data/build_db locale metadata investigation.
- Public maintainer surfaces (`/review`, `/activity`, RSS) still visible without explanatory note or `noindex`; QA identities remain visible on `/identity` (now annotated).
- Locale code presentation (`in`, `es-rMX`, `pt-rBR`, `zh-rCN`) remains internal-style; clarity improvements optional.
- Tables still lack `<caption>` / `scope`; external beacon kept (allowed in CSP).
- `opencli` live round not run (not installed in this environment).

## Next step
Review diff, commit (`l10n site: ...`), deploy using the documented sequence (tests green → DB backup → install → restart → verify), then re-run the mobile visual check and update the reports.
