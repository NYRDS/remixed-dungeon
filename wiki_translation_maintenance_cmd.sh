#!/bin/bash

# wiki_translation_maintenance_cmd.sh — Command Code (cmd) variant of the maintenance loop
# Same loop, prompts and gates as wiki_translation_maintenance_hermes.sh,
# but every task run goes through `cmd -p` (headless) on a FREE model.
#
# Differences from the hermes variant:
#   - Tasks run via `cmd -p` with --yolo, --no-session, a turn cap and a wall-clock timeout
#   - Models rotate over CMD_MODELS (free SKUs of the Command Code plan): each TASK (wiki,
#     translation) advances to the next model every time it runs, the index survives restarts
#     (STATE_FILE), and a failed run is retried once on the NEXT model of the rotation instead
#     of `hermes --resume latest` (cmd runs are session-less, so there is nothing to resume)
#   - Uncommitted work of a failed run is NOT stashed: every task prompt opens
#     with "review uncommitted work first", so the next run finishes it
#   - No periodic learning task: it reads hermes state.db and updates hermes skills, neither
#     of which this loop produces
#   - Runs one iteration and exits when ONCE=1 (supervised test), otherwise loops forever

set -u

# Single-instance guard: a second loop would interleave commits and fight over the git index.
exec 9>"${TMPDIR:-/tmp}/cmd_maintenance.lock"
flock -n 9 || { echo "another cmd maintenance loop instance holds ${TMPDIR:-/tmp}/cmd_maintenance.lock; exiting" >&2; exit 0; }

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROMPT_DIR="$(mktemp -d /tmp/cmd_maint.XXXXXX)"
trap 'rm -rf "$PROMPT_DIR"' EXIT

RUN_BUDGET="${RUN_BUDGET:-5400}"    # seconds per task run, incl. the turn cap below (the free models are slow: 25-35 min of silence before work appears)
MAX_TURNS="${MAX_TURNS:-200}"       # cmd exits 8 when the cap is hit
SLEEP_SECONDS="${SLEEP_SECONDS:-3600}"
LOG_FILE="${LOG_FILE:-$HOME/.commandcode/logs/cmd_maintenance.log}"   # outside the repo: must survive repo-side resets and cleans
ONCE="${ONCE:-0}"                   # 1 = run a single iteration (TASK=wiki|translation to choose) and exit
STATE_FILE="${STATE_FILE:-$HOME/.commandcode/maintenance.state}"   # per-task model index of the rotation
CMD_MODELS_DEFAULT=(
    "stealth/crux-alpha:free"
    "stealth/glyph-cluster:free"
    "reflection/beam-contributor:free"
)
read -r -a CMD_MODELS <<< "${CMD_MODELS:-${CMD_MODELS_DEFAULT[*]}}"

# l10n.nyrds.net identity token: export L10N_TOKEN, or put it in ~/.config/l10n/token (chmod 600).
if [ -z "${L10N_TOKEN:-}" ] && [ -r "${HOME}/.config/l10n/token" ]; then
    L10N_TOKEN="$(tr -d '\r\n' < "${HOME}/.config/l10n/token")"
fi
export L10N_TOKEN="${L10N_TOKEN:-}"

mkdir -p "$(dirname "$LOG_FILE")" "$HOME/.commandcode" 2>/dev/null

# Print the rotation index of a task ($1), 0 when the state file has none.
task_model_index() {
    local v
    v="$(grep -E "^$1=" "$STATE_FILE" 2>/dev/null | tail -n 1 | cut -d= -f2)"
    case "$v" in ''|*[!0-9]*) echo 0 ;; *) echo "$((v % ${#CMD_MODELS[@]}))" ;; esac
}

# Advance the rotation index of a task ($1) by one model.
task_model_advance() {
    echo "$1=$(( ($(task_model_index "$1") + 1) % ${#CMD_MODELS[@]} ))" >> "$STATE_FILE"
}

# Look at what an earlier run left uncommitted before starting new work.
dirt_report() {
    local main wd
    main="$(git -C "$REPO_ROOT" status --porcelain 2>/dev/null | grep -v '^ M wiki-data$' | wc -l)"
    wd="$(git -C "$REPO_ROOT/wiki-data" status --porcelain 2>/dev/null | wc -l)"
    echo "Uncommitted work from earlier runs right now: ${main} path(s) in the repo root, ${wd} in wiki-data/."
}


WIKI_LANGS="en, ru, es, fr, de, it, pl, pt-rBR, ja, ko, zh-rCN, zh-rTW, uk, hu, tr, el, in, ms, nl, vi, ar, he"

cat > "$PROMPT_DIR/wiki.txt" <<EOF
For tool usage in this task: use your shell tool for commands and your file-editing tool for changes; keep every command non-interactive (no prompts, no pagers, no editors).
Uncommitted work left by an earlier maintenance run comes first: run git status in the repo root AND in wiki-data/, and treat every modified or untracked file you find there as unfinished maintenance work. Review it against the current code and WIKI_DOCUMENTATION.md: keep what is correct and complete it, revert what is wrong (git checkout -- <path>), never stash or delete it blindly. This is the task of a previous run of exactly this prompt - it was cut off by a time limit, so finish what it started before picking new pages. Then read docs/WIKI_DOCUMENTATION.md, pull repo master, pick 5 random wiki pages using ./pick_random_wiki_pages.sh (script lives in the repo root, not tools/), analyze them for compliance with wiki standards, identify issues like missing images, invalid headers, incorrect links, improper formatting, run the dokuwiki linter on them (python3 tools/py-tools/dokuwiki_linter.py <page.txt> — exactly one path per invocation: a page file or a pages directory, nothing else), fix identified issues based on documentation standards, verify all links point to existing lowercase files (from the repo root run: python3 tools/py-tools/find_red_links.py --output red-links — never pass --dir or any other flag, it expects the wiki-data root; --output is a report type, not a file path — the report goes to stdout), ensure proper image references exist. Treat red links on your selected pages as a fix queue, not a statistic: correct misspelled or mis-namespaced targets; create missing pages for real game entities and mechanics (correct type-suffixed naming per WIKI_DOCUMENTATION.md, facts grounded via tools/find_entity_usage.py, only images that exist); for translation-namespace gaps (ru:, mr:, cn:, pt-rBR, ...) where the en: source page exists, fill the gap by translating that source page. Never quote the global red-link count as an achievement — the only numbers that matter in your summary are the red links your five pages emitted before and after your fixes. Lint every selected page exactly once — a \`for\` loop over the page list with one linter invocation per page is the preferred way — and quote each page's one-line linter verdict in your final summary so coverage is verifiable. Verify pages semantically, not only syntactically: for every reviewed page that describes a game entity (mob, item, spell, npc, buff, level object), run tools/find_entity_usage.py for that entity's name and cross-check what the page claims (stats, mechanics, drops, behavior, image) against the current implementation — entities are migrating from Java classes to json+lua data files, so ground against current data; report in your final summary which entities you grounded and whether the page facts matched. For mr: namespace pages, and whenever entity facts are changed on any page, this grounding is mandatory before committing. Also check the reviewed pages across all supported languages (${WIKI_LANGS}) for consistency with game translations. Build coverage incrementally: a missing locale counterpart of a page you reviewed is your next work item — translate the en: source into one missing locale per run (prefer the languages with the largest wiki gaps; type-suffixed naming per locale namespace, facts grounded via tools/find_entity_usage.py, only images that exist, tone per WIKI_DOCUMENTATION.md); one page per run, done well beats done wide. And when find_entity_usage.py shows an implementation change (Java to json+lua migration, updated stats or mechanics), refresh the stale facts in every existing locale version of that page, not only en:. Commit your changes to wiki-data and push it; don't commit or push into the main repo beyond what the task requires. Focus on maintaining consistency with wiki documentation standards.
EOF

cat > "$PROMPT_DIR/translation.txt" <<EOF
For tool usage in this task: use your shell tool for commands and your file-editing tool for changes; keep every command non-interactive (no prompts, no pagers, no editors).
If git status shows uncommitted strings_all.xml edits from an earlier run, leave them untouched and report them; do not commit them. Read @docs/TRANSLATION_TASK.md, pull repo master for code context, and use the l10n.nyrds.net site as the source of truth. Before acting, fetch the live site contract at https://l10n.nyrds.net/AGENTS.md and https://l10n.nyrds.net/llms.txt; if it differs from this prompt or docs/TRANSLATION_TASK.md, follow the live site and report the drift. All translation writes go through the site API: do NOT edit RemixedDungeon/src/main/res/values-*/strings_all.xml or any XML file, do NOT use tools/insert_translated_string.py, and do NOT commit or push translation changes (the site exporter writes accepted translations to git). Authenticate with the l10n.nyrds.net agent identity token in the X-L10n-Token header: use the token from the L10N_TOKEN environment variable or ~/.config/l10n/token; if neither has a valid token, run python3 tools/l10n_site/agent_identity.py to claim a fresh agent identity and save its token to ~/.config/l10n/token with mode 600, then use the stored token. Never print, log or commit the token; if registration fails, stop and report it. Base URL: https://l10n.nyrds.net; if a response stalls on the direct path, retry with https_proxy and http_proxy set to http://192.168.55.75:3128. Pick 1-2 random non-English target locales and a few missing units (3-6 total) from GET /api/work?lang=<locale>&status=missing&limit=50&ref=ru; skip units with pending > 0 and do not duplicate existing proposals. For each unit read GET /api/unit?key=<key>&lang=<locale>&ref=ru for source, reference, usage, game context, rendered samples, budget and existing variants, AND research the key in your local repo checkout yourself: run python3 tools/find_string_usage.py <key> . and inspect the Java/Lua call sites, surrounding code and UI, and related translations to understand how the string is actually used; the site context is a summary and may lag behind master, so use the local checkout for code context but still submit through the site API; keep all printf placeholders and slot-template {n} / {n:#Family} placeholders and plural-family names, never convert a template to printf or back, and follow the key-family rules in TRANSLATION_TASK.md; for stored forms use mode=stored_form and for agreement variants mode=agreement (never machine-translate a stored form from English); propose a gender token only when AGENTS.md says an override is needed and never guess. Preview every candidate with GET /api/propose?key=<key>&lang=<locale>&text=<urlencoded>&ref_lang=ru&kind=edit&dry_run=1&request_id=<unique> (use curl -G --data-urlencode for text; dry_run=1 is free and returns errors, warnings and budget). Iterate until the dry-run report is clean, then submit the same URL without dry_run=1 with the same request_id. A clean edit from a vetted identity is accepted on save; a pending identity proposal waits in moderation. If dry_run reports duplicate_of or existing variants, do not re-propose: report it. Also spot-check a few existing translations across locales with /api/search or /api/tm for consistency and report issues. Respect the propose rate limit (30 real submits/hour); stop on 429. Report the units translated, dry-run verdicts, stored status, rate.remaining and anything skipped; do not commit or push. Focus on maintaining consistency with existing translations, proper grammar, cultural appropriateness and avoiding duplicate work.
EOF

run_task() {
    # $1 = prompt file, $2 = model
    local prompt_file="$1" model="$2"
    (
        cd "$REPO_ROOT" || exit 97
        timeout --kill-after=60 "$RUN_BUDGET" \
            cmd -p "$(cat "$prompt_file")" \
                -m "$model" \
                --yolo \
                --trust \
                --no-session \
                --skip-onboarding \
                --max-turns "$MAX_TURNS" \
                --verbose
    ) >> "$LOG_FILE.cmd" 2>&1
}

log() {
    echo "[$(date)] $*" | tee -a "$LOG_FILE"
}

echo "Command Code maintenance script that randomly chooses between wiki and translation tasks"
echo "Models (rotation per task): ${CMD_MODELS[*]}"
echo "Run budget per task: ${RUN_BUDGET}s, sleep between iterations: ${SLEEP_SECONDS}s"
echo "Log file: $LOG_FILE"
echo "Press Ctrl+C to stop."
echo

LEFTOVER_POSSIBLE=0
ITERATION=0
while true; do
    if [ "$ONCE" = "1" ] && [ -n "${TASK:-}" ]; then
        case "$TASK" in wiki) TASK_CHOICE=0 ;; translation) TASK_CHOICE=1 ;; *) echo "TASK must be wiki or translation" >&2; exit 2 ;; esac
    else
        TASK_CHOICE=$((RANDOM % 2))
    fi
    TASK_KEY="$([ $TASK_CHOICE -eq 0 ] && echo wiki || echo translation)"
    MODEL="${CMD_MODELS[$(task_model_index "$TASK_KEY")]}"
    NEXT_MODEL="${CMD_MODELS[$(( ($(task_model_index "$TASK_KEY") + 1) % ${#CMD_MODELS[@]} )) ]}"

    # Never wipe uncommitted work. Whatever sits in the tree - the partial work
    # of a run that hit its time limit, or anything else - stays where it is:
    # every task prompt opens with "review uncommitted work first", so the
    # next run finishes and verifies it before starting new work.
    if [ "$LEFTOVER_POSSIBLE" -eq 1 ]; then
        log "Failed run left uncommitted changes; the next run reviews them before new work"
    fi
    LEFTOVER_POSSIBLE=0
    log "$(dirt_report)"

    if [ $TASK_CHOICE -eq 0 ]; then
        log "Running wiki maintenance via cmd ($MODEL)"
        PROMPT_FILE="$PROMPT_DIR/wiki.txt"
        TASK_NAME="Wiki maintenance"
    else
        log "Running translation task via cmd ($MODEL)"
        PROMPT_FILE="$PROMPT_DIR/translation.txt"
        TASK_NAME="Translation task"
    fi

    run_task "$PROMPT_FILE" "$MODEL"
    CMD_STATUS=$?

    # Retry once on the next model of the rotation, so one congested or
    # degraded free lane does not cost the iteration.
    if [ $CMD_STATUS -ne 0 ]; then
        log "$TASK_NAME failed with exit status: $CMD_STATUS; retrying once on $NEXT_MODEL"
        run_task "$PROMPT_FILE" "$NEXT_MODEL"
        CMD_STATUS=$?
    fi

    if [ $CMD_STATUS -ne 0 ]; then
        log "$TASK_NAME failed with exit status: $CMD_STATUS (retry exhausted)"
    else
        log "$TASK_NAME completed successfully"

        if [ $TASK_CHOICE -eq 0 ]; then
            if [[ -n $(git -C "$REPO_ROOT" status --porcelain) ]]; then
                log "Changes detected, committing..."
                git -C "$REPO_ROOT" add wiki-data/
                git -C "$REPO_ROOT" add RemixedDungeon/src/main/java/ 2>/dev/null || true
                git -C "$REPO_ROOT" add tools/py-tools/ 2>/dev/null || true
                git -C "$REPO_ROOT" add docs/ 2>/dev/null || true
                COMMIT_MSG="Auto-wiki: Update wiki pages based on maintenance iteration"
                git -C "$REPO_ROOT" commit -m "$COMMIT_MSG

Automated commit to update wiki pages identified during iteration."
                if git -C "$REPO_ROOT" pull --rebase -q; then
                    if git -C "$REPO_ROOT" push origin HEAD; then
                        log "$TASK_NAME changes committed and pushed successfully"
                    else
                        log "Failed to push wiki changes"
                    fi
                else
                    log "Rebase against origin failed; leaving changes committed locally"
                fi
            else
                log "No changes detected after $TASK_NAME iteration"
            fi
        else
            log "Translation task writes go to l10n.nyrds.net; no git commit or push"
            if [[ -n $(git -C "$REPO_ROOT" status --porcelain) ]]; then
                log "WARNING: translation task left unexpected repo changes; they were not committed"
            fi
        fi
    fi

    if [ $CMD_STATUS -ne 0 ] && [ -n "$(git -C "$REPO_ROOT" status --porcelain)" ]; then
        LEFTOVER_POSSIBLE=1
        log "Failed run left uncommitted changes"
    fi

    task_model_advance "$TASK_KEY"

    ITERATION=$((ITERATION + 1))
    if [ "$ONCE" = "1" ]; then
        log "ONCE=1: single iteration finished (exit status $CMD_STATUS)"
        exit "$CMD_STATUS"
    fi

    log "Sleeping for ${SLEEP_SECONDS} seconds..."
    sleep "$SLEEP_SECONDS"
    log "Sleep period completed, restarting loop"
done
