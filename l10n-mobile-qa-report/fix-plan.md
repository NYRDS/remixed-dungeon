# l10n.nyrds.net — Fix Plan (from live mobile QA, 2026-12-28)

**Companion report:** [live-mobile-qa-2026-12-28.md](live-mobile-qa-2026-12-28.md)  
**Planning only:** this file records planned work; no site code or live data was changed.

---

## 0. Ground rules and decisions

- **Identity token in GET stays — by design for agents.** Site docs (`docs/l10n-site-completion-prompt.md`, `docs/l10n-site-design.md`, `l10n-mobile-qa-report/fix-summary.md`) record that `?token=…`, `GET /identity` forms, `X-L10n-Token` header and GET API writes with `request_id` remain for agent access. The human path uses the `l10n_session` cookie (`HttpOnly; SameSite=Lax; Path=/; Secure` outside localhost). **Do not change these flows** (H3 is excluded from fixes; optional autocomplete hints are polish only).
- **Latency is path-dependent — verify through the documented proxy.** `docs/l10n-site-completion-prompt.md` §5: `export https_proxy=http://192.168.55.75:3128 http_proxy=http://192.168.55.75:3128` for `l10n.nyrds.net`; direct-path responses > ~16 KB stall mid-body, while the proxy path completes the same 52 KB response in <2 s. My QA timings were direct-path; re-measure all performance items through the proxy before treating them as a server defect. (Single spot-check: `/` via proxy 200 in 4.37 s TTFB / 4.47 s total; `/review` via proxy timed out at 20 s — needs a proper proxy measurement round.)
- **Deployment rules (from site docs):** `python3 tools/l10n_site/tests.py` must be green before deploying; back up the SQLite DB first on `192.168.55.35` (`.backup '<timestamp>.db'`); install `tools/l10n_site/`, restart the `l10n` systemd unit, verify the site is up; keep the previous release for rollback (copy back + restart); commit on `master` in repo style (`l10n site: <what>`), push before finishing, never stage unrelated untracked directories.
- **Source code location:** `tools/l10n_site/site.py` (server/HTML/CSS), `tools/l10n_site/checks.py` (validation), `tools/l10n_site/tests.py` (tests). Live site currently serves the **pre-fix** version; local working tree already holds one fix batch (`fix-summary.md`, modified 28 Dec).

---

## Track 0 — Deploy the existing local mobile QA fix batch (highest priority)

**Status:** already implemented in the local working tree per `fix-summary.md` and confirmed by code markers in `tools/l10n_site/site.py` / `tests.py` (44 px targets, 16 px/44 px inputs, locale-link wrapping, sortbar + `.cell-label`, labels, `lang`/`dir` scoping, contrast tokens, pagination/back-to-top, `aria-current`/skip link, `/unit` duplicate `id=propose` removal, identity UX hints, favicon/manifest/theme-color, gzip). **Deployed and re-verified on live 2026-12-28 18:31 UTC — see [deploy-verification-2026-12-28.md](deploy-verification-2026-12-28.md).**

Tasks:
1. Run `python3 tools/l10n_site/tests.py`; confirm green (fix-summary says green; re-run after any further edits).
2. Review the diff of `tools/l10n_site/site.py`, `checks.py`, `tests.py`; deploy per the docs sequence: DB backup on dot35 → install `tools/l10n_site/` → restart unit → health check.
3. Live verification through the proxy and the opencli mobile round (see §Verification). Re-check the items reported in the live QA report: 390/320 px layout, no horizontal overflow, inputs ≥16 px/≥44 px, targets ≥44 px, sortbar functional, labels present, RTL scoped to locale content, contrast in light/dark, pagination/back-to-top, favicon/manifest/404.
4. Commit (`l10n site: ...`) and push; keep rollback copy.

**Acceptance:** live HTML/CSS matches the local fixed version; opencli round green; no regression in API/agent flows (`/api/*`, `/mcp`, GET token).

---

## Track 1 — Still open in local code (need changes)

### High

1. **Security headers (live H4)** — `site.py` header writer around lines 6179–6184 currently sends only `Content-Type`, `Content-Length`, `X-Robots-Tag`, `Cache-Control: no-cache`. Add on all responses (HTML, JSON, errors, 404; verify API/MCP clients still work):
   - `Content-Security-Policy`: `default-src 'none'; base-uri 'self'; form-action 'self'; img-src 'self' data:; style-src 'self' 'sha256-…'` (hash of the inline CSS) or per-response nonce; `script-src 'self' 'sha256-…'` plus `https://static.cloudflareinsights.com` (or drop the beacon); `connect-src 'self' https://cloudflareinsights.com`; `frame-ancestors 'none'; object-src 'none'`.
   - `Strict-Transport-Security: max-age=31536000; includeSubDomains` (decide `includeSubDomains` for `*.nyrds.net`).
   - `X-Content-Type-Options: nosniff`; `X-Frame-Options: DENY`; `Referrer-Policy: strict-origin-when-cross-origin` or `no-referrer` (tokens can appear in URLs); `Permissions-Policy: camera=(), microphone=(), geolocation=(), payment=()`.
   - Tests in `tests.py`; verify with `curl -sSI` via proxy.
2. **`/unit` dry-run check uses GET (live H8)** — `site.py:3777` `<form class=tx method=get action=/unit#propose>`; textarea/note/from text goes into the URL. Plan: move the HTML check to `POST /unit` (dry-run action) with redirect back to `#propose`, keeping the API `GET /api/propose?...&dry_run=1` for agents; preserve `request_id` idempotency; store nothing on dry-run; add tests (long/Arabic text, no text in URL, validation message shows correctly, no-JS path works).
3. **`/help` literal `<code>` and broken phrase (live H11)** — `site.py:4948` contains `<code>width 84.2px / limit 110px</code>` inside a title that gets escaped (renders literal tags) — remove nested markup or stop double-escaping; `site.py:4841` “the bat is stored forms” — rewrite the sentence properly (e.g. “the gender of the name is stored in the forms and the verbs around the name follow the local gender”). Run LanguageTool per docs rule; add a render test.
4. **`/about` truncation (live H11)** — local `ABOUT_TEXT` (`site.py:4719–4739`) is coherent, but live serves a broken older version; verify the `page_about` parser renders every paragraph/bullet completely locally, add a regression test, and confirm after deploy.
5. **Counter consistency (live H9)** — local still hardcodes “22 languages” (`site.py:4868`), “about 70,000 in all” (`site.py:4900`), “22 locales” (`site.py:5084`, `6394`); `/lang/ru` plural list comes from stored DB categories (`site.py:3209`) and shows `few many one` without `other` (check `build_db.py`/data for Russian CLDR categories incl. `other`). Plan: compute counts from DB in one place (keys, locales, units = keys × locales, accepted/missing/stale/contested/covered/other); use same numbers in `/`, `/keys`, `/help`, `/about`, `/llms.txt`, `/AGENTS.md`; explain “key vs unit” on `/` and `/keys`; explain English “75 % done” denominator; account for the 386-unit gap on `/lang/ru` (accepted 3130 + missing 392 + covered 3 vs units 3911); add consistency tests.
6. **`/search` stray backslash `l\'épreuve` (live H11)** — data/escaping artifact in a French/original string; find the key, fix source/import escaping, add regression check and scan for similar `\'` artifacts.
7. **Caching (live non-network performance item)** — `site.py:6182` sets `Cache-Control: no-cache` for everything; add `ETag`/`Last-Modified` + `If-None-Match`/`304` for HTML/API, long cache for `/favicon.svg`, `/favicon.ico`, `/manifest.webmanifest`; consider a Cloudflare cache rule for public GETs; verify via proxy (`curl -sSI`, repeated GET) and tests. Measure page timings via the documented proxy (not direct path).

### Medium / Low polish

8. **404 page** — replace user-visible `no_page - no page at /...` with a friendly message and search/help links; keep internal codes only in JSON/API; tests.
9. **Footer/nav polish** — label `agent contract · llms.txt` for end users (or “for agents”); mark version as beta; review duplicate `/identity` (“sign in” + “identity”) in nav; ensure `aria-current` on active section (local batch has it; verify).
10. **Meta/social/sitemap** — local batch added favicon + manifest + theme-color, but no `meta name=description`, Open Graph/Twitter tags, canonical, or `/sitemap.xml`; add for public pages (`/`, `/keys`, `/help`, `/about`, `/languages`, `/glossary`, locale dashboards), reference sitemap in `robots.txt`; tests.
11. **Public maintainer/QA surfaces** — decide policy for `/review`, `/activity`, RSS and `/identity` recent list: remove or label test identities (`zzz-qa-probe-non exist`, `zcode-qa`, `qa-browser-round`), add a short “public moderation log / maintainer view” note, consider `noindex` + `X-Robots-Tag: noindex` on those views; keep `/llms.txt`/`/AGENTS.md` (no secrets found).
12. **Semantics/accessibility polish** — `<caption>`/`scope` for tables; `target=_blank rel=noopener` for the `/about` GitHub link; verify contrast after local token changes (`.dim #5f6670`, `.ok #1b6b1b`, `.warn #8a4c00`, dark borders `#707b86`); verify `/work` checkbox label target ≥44 px; optional `autocomplete` hints on token fields; check screenshot figures have `alt` when shots are present.
13. **Locale code clarity (optional)** — keep internal Android-style codes (`in`, `es-rMX`, `pt-rBR`, `zh-rCN`) for API/export, but show human-readable names or a mapping note in the UI/help to avoid web-user confusion.
14. **External beacon** — decide whether to keep `static.cloudflareinsights.com` script; if kept, allow it in CSP; if removed, smaller payload/privacy win.

---

## Verification and deploy checklist

1. **Unit/regression tests:** `python3 tools/l10n_site/tests.py` — green; add tests for each change (headers, ETag/304, POST dry-run, copy strings, counts, sitemap/meta, 404 wording).
2. **Local server round:** run local site (docs use `http://127.0.0.1:8585`) and check all routes at 390 px and 320 px, landscape and dark mode; confirm no horizontal overflow, ≥16 px/≥44 px inputs, ≥44 px targets, visible sortbar, scoped RTL, labelled fields, readable contrast.
3. **Proxy checks (nyrds hosts only):**
   ```bash
   export https_proxy=http://192.168.55.75:3128 http_proxy=http://192.168.55.75:3128
   curl -sSI https://l10n.nyrds.net/
   ```
   Check TLS/headers, TTFB/page sizes via proxy, conditional GET 304, security headers, sitemap/meta/favicon/manifest. Never use `--noproxy '*'` for nyrds hosts.
4. **OpenCLI live round** per `docs/l10n-site-completion-prompt.md` §6: signed-out visitor → QA identity (only if minted for the round; throwaway key, cleanup) → maintainer if token provided; screenshots per check.
5. **Deploy sequence:** tests green → DB backup on dot35 → install `tools/l10n_site/` → restart systemd unit → health check → live verification; on failure restore previous files + restart.
6. **Git:** commit on `master` (`l10n site: <what>`), push, `bd dolt push` after ticket updates; never stage unrelated untracked files.
7. **Acceptance:** every item above closed with evidence (test name, curl header/output, screenshot/live check); H3 stays unchanged (by design); H5 latency re-tested through the proxy and recorded as path-dependent unless reproduced via proxy.

---

## Tracking

Existing site documents already use bd tickets (e.g. `wmw3`, `l131` in `docs/l10n-site-completion-prompt.md`). Suggested next step: map Track 1 items to new/existing bd tickets and close them with the verification evidence above.
