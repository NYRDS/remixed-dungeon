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
Uncommitted work left by an earlier maintenance run comes first: run git status in the repo root AND in wiki-data/, and treat every modified or untracked file you find there as unfinished maintenance work (most likely strings_all.xml edits). Review each one against the rules below and tools/insert_translated_string.py validation: keep what is correct, revert what is wrong (git checkout -- <path>), never stash or delete it blindly. This is the work of a previous run of exactly this prompt - it was cut off by a time limit, so finish and verify it before selecting new strings. Then read docs/TRANSLATION_TASK.md, pull repo master, identify a few random missing strings in random languages (use tools/select_random_missing_string.py — it only offers work the locale's grammar can carry), find their context using tools/find_string_usage.py, translate them properly based on the English reference and code context, add translations to the appropriate strings_all.xml files using tools/insert_translated_string.py, verify consistency with existing translations, also select a few random strings and ensure consistency among all languages.
Language aware text (NLG) rules — read the "Slot Templates and NLG Keys" section of TRANSLATION_TASK.md before writing anything:
- a translation of a slot template ({0}, {1:obj}, {0:#Nlg_Points}) keeps exactly the same slot indices and plural-family names; never convert a template to printf %n$ or back; slot order is free, roles are grammar and are never reworded;
- never hand-write generated keys: Nlg_<Family>_<category> plural families (python3 tools/nlg_migrate_templates.py . generates them), <Kind>_Gender tokens, legacy <base>_0/_1/_2 arrays;
- <Kind>_Name_<Role> stored forms and <base>_p2/_m/_f/_n agreement variants are written only through the guided paths (insert_translated_string.py --nlg-forms / --nlg-agreement) — never machine-translate the English name into a stored form;
- the tool prints the instruction for the key family it selected — follow it.
Before committing, run these gates in order and DO NOT push if any fails:
  python3 tools/lint_lua_format.py
  python3 tools/nlg_migrate_templates.py . --check
  python3 tools/nlg_forms.py --check
  python3 tools/validate_translations.py . (run --auto-fix first if it reports escape issues)
  tools/l10n_smoke/L10nSmoke (javac -d /tmp/l10n_smoke_cls tools/l10n_smoke/L10nSmoke.java && java -cp /tmp/l10n_smoke_cls L10nSmoke RemixedDungeon/src/main/res) if a JDK is present
Commit your changes and push. Focus on maintaining consistency with existing translations, proper grammar, cultural appropriateness for target languages, and proper string formatting following Android XML standards.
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

        if [[ -n $(git -C "$REPO_ROOT" status --porcelain) ]]; then
            log "Changes detected, committing..."

            if [ $TASK_CHOICE -eq 0 ]; then
                git -C "$REPO_ROOT" add wiki-data/
                git -C "$REPO_ROOT" add RemixedDungeon/src/main/java/ 2>/dev/null || true
                git -C "$REPO_ROOT" add tools/py-tools/ 2>/dev/null || true
                git -C "$REPO_ROOT" add docs/ 2>/dev/null || true
                COMMIT_MSG="Auto-wiki: Update wiki pages based on maintenance iteration"
            else
                git -C "$REPO_ROOT" add RemixedDungeon/src/main/res/values-*/strings_all.xml
                COMMIT_MSG="Auto-translation: Add missing string translations"
            fi

            git -C "$REPO_ROOT" commit -m "$COMMIT_MSG

Automated commit to $([ $TASK_CHOICE -eq 0 ] && echo 'update wiki pages' || echo 'add missing translations') identified during iteration."

            if git -C "$REPO_ROOT" pull --rebase -q; then
                if git -C "$REPO_ROOT" push origin HEAD; then
                    log "$TASK_NAME changes committed and pushed successfully"
                else
                    log "Failed to push $([ $TASK_CHOICE -eq 0 ] && echo 'wiki' || echo 'translation') changes"
                fi
            else
                log "Rebase against origin failed; leaving changes committed locally"
            fi
        else
            log "No changes detected after $([ $TASK_CHOICE -eq 0 ] && echo 'wiki' || echo 'translation') iteration"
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
