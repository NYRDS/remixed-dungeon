# l10n.nyrds.net — Deploy & Live Re-Verification (2026-12-28)

**Scope:** deployed the already-committed local mobile QA fix batch (`7fd194745 l10n site: mobile QA fixes (targets, labels, lang/dir, sorting, pagination)`) to the live site and re-verified it read-only. No code changes were made during this deploy step.

---

## 1. Pre-deploy checks

- **Repo state:** branch `master`, working tree matched `origin/master`; commit `7fd194745` touched `tools/l10n_site/site.py` (+533/−147 total across site/checks/tests), `checks.py`, `tests.py`.
- **Tests:** `python3 tools/l10n_site/tests.py` → **“all l10n site tests passed”** (green before deploy, per site-docs rule).
- **Pre-deploy live baseline (via documented proxy):** `/` returned old markup — `sortbar 0`, `cell-label 0`, `min-height:44px 0`, `skip-link 0`, `rel=icon 0`; 5,498 B, TTFB 5.37 s (proxy).
- **Host/unit discovery (via ssh BatchMode):** `l10n.service` active on `192.168.55.35`; `ExecStart=/usr/bin/python3 /opt/l10n/site.py --host 127.0.0.1 --port 8585 --trust-proxy --db /var/lib/l10n/l10n.db`; install dir `/opt/l10n`; state/DB dir `/var/lib/private/l10n` (`/var/lib/l10n` symlink); user `nyrds` has passwordless sudo.
- **Remote inventory:** `/opt/l10n/site.py` md5 `39ecbde5…`; `/opt/l10n/tools/l10n_site/{site.py,checks.py,tests.py}` md5 `44454fd2…`, `bdd4a1e4…`, `6edcf6f5…` (all pre-fix).

---

## 2. Deploy actions (all completed)

| Step | Result |
|---|---|
| DB backup (online SQLite backup API; `sqlite3` CLI not installed on host) | `/var/lib/private/l10n/backup-20261228-183015.db` — 116,301,824 B, root:root |
| Previous release saved for rollback | `/home/nyrds/l10n-rollback-20261228-183014/` (old `site.py` + `tools/l10n_site/`) |
| Files installed (`0644 root:root`) | `/opt/l10n/site.py`, `/opt/l10n/tools/l10n_site/site.py`, `checks.py`, `tests.py` |
| Installed hashes | `site.py` `393a97ed76221b3fadfda9b93c0b899f`; `checks.py` `d0135eb640581ac59ff4cfbb4b1fee7d`; `tests.py` `021a792cfddeaa484f9c26c3667411fc` (match local) |
| Service restart | `sudo systemctl restart l10n.service` → **active (running)**, PID 417238, `l10n.service`, 18:30:59 UTC |

**Rollback instruction (if needed):**
```bash
ssh 192.168.55.35
sudo cp -a /home/nyrds/l10n-rollback-20261228-183014/site.py /opt/l10n/site.py
sudo cp -a /home/nyrds/l10n-rollback-20261228-183014/l10n_site/. /opt/l10n/tools/l10n_site/
sudo systemctl restart l10n.service
# DB backup available at /var/lib/private/l10n/backup-20261228-183015.db
```

---

## 3. Live re-verification (through documented proxy `http://192.168.55.75:3128`)

### 3.1 Routes and assets

All checked routes returned expected codes after restart (Mobile Chrome UA, `--compressed`):

| Route | Status | TTFB / total (s) | Size (B) |
|---|---|---:|---:|
| `/` | 200 | 2.57 / 2.67 | 7,169 |
| `/keys` | 200 | 2.07 / 2.17 | 7,600 |
| `/lang/ru` | 200 | 4.97 / 5.08 | 6,474 |
| `/lang/ar` | 200 | 3.53 / 3.64 | 6,568 |
| `/work?lang=ru&status=missing` | 200 | 2.77 / 2.87 | 6,490 |
| `/unit?key=AC_Devour&lang=en` | 200 | 1.34 / 1.44 | 6,934 |
| `/identity` | 200 | 1.04 / 1.14 | 6,508 |
| `/review` | 200 | 4.22 / 4.32 | 8,863 |
| `/about` | 200 | 0.78 / 0.89 | 6,433 |
| `/help` | 200 | 0.84 / 0.93 | 11,900 |
| `/favicon.svg` | 200 | 0.79 | 192 |
| `/favicon.ico` | 200 | 0.84 | 192 |
| `/manifest.webmanifest` | 200 | 0.88 | 186 |
| `/api/keys?limit=2` | 200 (JSON, `total: 3236`) | 1.34 | 507 |
| `/nonexistent-qa` | 404 | 0.79 / 0.89 | 5,876 |

(Proxy timings are much better than the direct-path measurements in the original QA report, consistent with site docs §5.)

### 3.2 Mobile fix markers verified live

- **Home HTML/CSS:** `sortbar` (6), `cell-label` (5), `min-height:44px` (19), `skip-link` (4), `rel=icon`, `rel=manifest`, `theme-color` (2), `aria-current=page` (2) present; old `min-height:40px` gone.
- **Mobile CSS rules live:** `input:not([type=checkbox]):not([type=radio]), select, textarea{font-size:16px;min-height:44px;box-sizing:border-box}`; `button, input[type=submit]{min-height:44px;min-width:44px;font-size:16px…}`; `nav a{…min-height:44px;min-width:44px…}`; locale link `table.stack.loc td:first-child a{display:flex;align-items:center;gap:.35em;min-height:44px…}`.
- **Rendered mobile check at 390 × 844 (browser):**
  - viewport 390 × 844, document scrollWidth **390** → no horizontal overflow;
  - **55 interactive targets, 0 under 44 px high**;
  - header search input **16 px font / 315 × 44 px**; second input 16 px/44 px;
  - locale link **flex, 357 × 52 px**; “more” summary **50 × 44 px**;
  - `.skip-link` present; `.sortbar` present and `display:flex`;
  - live home now 7,169 B (was 5,498 B; CSS/JS added).
- **`/keys`:** sortbar markers present (6), labels present (`<label class=sr-only for=site-search>`, `search key`, `lang`, `family`), `aria-label` on back-to-top.
- **`/identity`:** labels present around claim/token/recover fields; visible name rule **“1-32 letters, digits, _ or -”**; `autocomplete=username` on claim, `autocomplete=off` on token/recovery; **GET identity forms unchanged by design** (per design notes).
- **Locale scoping (live):** `/lang/ru` and `/lang/ar` now serve `<html lang=en dir=ltr>`; Arabic unit page `/unit?key=CityBossLevel_ChessSign&lang=ar` serves `<html lang=en dir=ltr>` with translated content marked `class=loc-text lang="ar" dir="rtl"`; CSS `.loc-text{direction:rtl;text-align:right}`.
- **Unit page labels:** `sr-only` labels for search, translation input, discussion; `note`, `from`, `token` wrapped in labels; `id=propose` now single on the container.
- **API:** `/api/keys?limit=2` returns JSON 200 with `total: 3236`; no regression seen.
- **OpenCLI round:** `opencli` is not installed in this environment (neither local shell nor dot35); substituted with proxy curl + browser at 390 × 844. Recorded as a deviation from the site-docs round.

### 3.3 Still open after this deploy (tracked in fix-plan Track 1 / not part of commit 7fd194745)

Verified live and still problematic:

- **Security headers still absent:** response has no CSP, HSTS, X-Content-Type-Options, X-Frame-Options, Referrer-Policy, Permissions-Policy; still `cache-control: no-cache`, `cf-cache-status: DYNAMIC`, no ETag/Last-Modified.
- **`/about` still renders truncated/glued copy:** deploying coherent `ABOUT_TEXT` did not fix it — root cause is in `page_about` (`site.py:4742–4754`): for a block with `- ` bullets, continuation lines are collected into a paragraph (dropped from bullets) and only the first line of each bullet becomes an `<li>`. Live still shows fragments like `…corrections are new variants with a parent - nothing is ever overwritten or deleted. (vetted identities) and suggestions. Everyone votes…` and bullets ending mid-sentence.
- **`/help`:** still renders `&lt;code&gt;width 84.2px / limit 110px&lt;/code&gt;` literally and the broken sentence “the bat is stored forms…”.
- **`/unit` proposal form:** still `method=get action=/unit#propose` (translation text in URL).
- **404:** still shows internal `no_page - no page at /nonexistent-qa`.
- **Counters/copy:** local code still has hardcoded “22 languages”, “about 70,000”, “22 locales”; plural categories / data artifacts unchanged (not touched by this deploy).
- **Public maintainer surfaces, `/search` backslash artifact, locale codes, table captions, etc.** — unchanged, still in fix-plan Track 1/2.

---

## 4. Summary

- Deploy **succeeded**: backup made first, previous release retained, three changed files installed with matching hashes, service restarted and healthy.
- The live mobile fix batch is **verified in place** at 390 px: 0 sub-44 px targets, 16 px/44 px inputs, working sortbar/skip-link/labels, scoped RTL/lang, favicon/manifest routes, no horizontal overflow.
- Remaining issues from the QA report (security headers, caching, `/about` parser bug, `/help` copy, `/unit` GET check, 404 internals, counters) are **not in this deploy** and remain tracked in `fix-plan.md` Track 1.

---

## 5. Second deploy — visual/content/security/caching fixes (19:41 UTC)

**Commits pushed:** `59f9ae1dc l10n site: visual, content, security and caching fixes` (rebased on `6aa91dcc1`), then follow-up `711895bd9 l10n site: allow web manifest in CSP, keep locale stats on one line`.

**Backup / rollback:** DB backup `/var/lib/private/l10n/backup-20261228-193654.db` (first deploy) and `/var/lib/private/l10n/backup-20261228-194118.db` (follow-up); rollback copies `/home/nyrds/l10n-rollback-20261228-193654/` and `/home/nyrds/l10n-rollback-20261228-194118/`. Final installed `site.py` md5 `e922a70bf3353e015a8e20e7a71aece3`; service active PID 440695 since 19:41:45 UTC.

**Live verification (via proxy + mobile Chrome 390 × 844):**
- **Security headers live:** CSP `default-src 'none'; … manifest-src 'self'; script-src 'self' 'sha256-Cdkc…' https://static.cloudflareinsights.com; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'`, HSTS `max-age=31536000; includeSubDomains`, XCTO `nosniff`, X-Frame-Options `DENY`, Referrer-Policy `strict-origin-when-cross-origin`, Permissions-Policy present. CSP no longer blocks `/manifest.webmanifest` (console violations gone).
- **ETag note:** origin sends `ETag` and conditional 304 (verified in `tests.py` and on `http://127.0.0.1:8585/` via ssh; static `/favicon.svg` exposes `ETag` + `public, max-age=604800` through Cloudflare). **Cloudflare strips `ETag` on dynamic HTML responses** (origin gzips → edge recompresses), so browser-facing HTML 304 is not effective through the live edge — recorded as an edge limitation; HTML stays `cache-control: no-cache`. Static assets are cached as intended.
- **Mobile rendered check:** home viewport `390`, `scrollWidth 390` (earlier draft briefly overflowed to 489 px because `nowrap` inline `<td>` cells could not wrap; fixed with `display:inline-block` and verified), stat cell `white-space:nowrap`, nav height 98 px (was ~400 px), sortbar label + button on one row (both top 228), **0 targets under 44 px** / 55 targets, legend `units = keys x locales` present, footer clearance 46.08 px.
- **Content:** `/about` renders complete sentence/bullets + new-tab game link; `/help` has no literal `<code>` and no “the bat is stored” phrase, dynamic counts show; `/identity` shows QA-probe note; HTML 404 says “Page not found – No page exists at that address” without `no_page`; unit check form is `POST /unit` with `action=check` and live POST returns 200 preview (`ohne slots` + `value="n1"` preserved); `/sitemap.xml` 200 and `/robots.txt` includes `Sitemap: https://l10n.nyrds.net/sitemap.xml`; `/api/keys?limit=2` still 200 `total: 3236`.
- **Tests:** `python3 tools/l10n_site/tests.py` → all l10n site tests passed before each deploy.

**Remaining tracked gaps:** `/search` `l\'épreuve` data escaping, Russian plural `other`, maintainer surfaces/noindex/labels, locale-code presentation, table `caption`/`scope`, Cloudflare ETag-on-HTML stripping.
