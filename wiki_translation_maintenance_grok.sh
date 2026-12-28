#!/bin/bash

# Script to perform timed runs for both wiki and translation tasks with 1-hour sleep intervals
# Randomly chooses between wiki maintenance and translation tasks
# Uses Grok (headless) instead of Qwen as the AI agent
#
# Important: do NOT store the full CLI line in a string and eval it.
# Unquoted expansion word-splits the prompt; embedded quotes become literal characters,
# so grok sees "pull" as a separate argument (error: unexpected argument 'pull' found).
# Pass the prompt as a properly quoted shell variable instead.
# Grok auto-approve flag is --always-approve (not qwen's -y/--yolo).

set -u

# l10n.nyrds.net identity token: export L10N_TOKEN, or put it in ~/.config/l10n/token (chmod 600).
if [ -z "${L10N_TOKEN:-}" ] && [ -r "${HOME}/.config/l10n/token" ]; then
    L10N_TOKEN="$(tr -d '\r\n' < "${HOME}/.config/l10n/token")"
fi
export L10N_TOKEN="${L10N_TOKEN:-}"

echo "Maintenance script that randomly chooses between wiki and translation tasks (Grok agent)"
echo "Will run a random task, sleep for 1 hour, and repeat indefinitely."
echo "Press Ctrl+C to stop."
echo

WIKI_PROMPT='read @docs/WIKI_DOCUMENTATION.md, pull repo master, pick 5 random wiki pages using tools/pick_random_wiki_pages.sh, analyze them for compliance with wiki standards, identify issues like missing images, invalid headers, incorrect links, improper formatting, run dokuwiki linter on them, fix identified issues based on documentation standards, verify all links point to existing lowercase files, ensure proper image references exist, for mr: namespace pages use tools/find_entity_usage.py to analyze entity implementation and usage in code, also check wiki pages in all supported languages (en, ru, es, fr, de, it, pl, pt-rBR, ja, ko, zh-rCN, zh-rTW, uk, hu, tr, el, in, ms) to ensure consistency with game translations, commit your changes to wiki-data and push it, do not commit or push into main repo. Focus on maintaining consistency with wiki documentation standards.'

TRANSLATION_PROMPT='Read @docs/TRANSLATION_TASK.md, pull repo master for code context, and use the l10n.nyrds.net site as the source of truth. Before acting, fetch the live site contract at https://l10n.nyrds.net/AGENTS.md and https://l10n.nyrds.net/llms.txt; if it differs from this prompt or docs/TRANSLATION_TASK.md, follow the live site and report the drift. All translation writes go through the site API: do NOT edit RemixedDungeon/src/main/res/values-*/strings_all.xml or any XML file, do NOT use tools/insert_translated_string.py, and do NOT commit or push translation changes (the site exporter writes accepted translations to git). Authenticate with the l10n.nyrds.net agent identity token in the X-L10n-Token header: use the token from the L10N_TOKEN environment variable or ~/.config/l10n/token; if neither has a valid token, run python3 tools/l10n_site/agent_identity.py to claim a fresh agent identity and save its token to ~/.config/l10n/token with mode 600, then use the stored token. Never print, log or commit the token; if registration fails, stop and report it. Base URL: https://l10n.nyrds.net; if a response stalls on the direct path, retry with https_proxy and http_proxy set to http://192.168.55.75:3128. Pick 1-2 random non-English target locales and a few missing units (3-6 total) from GET /api/work?lang=<locale>&status=missing&limit=50&ref=ru; skip units with pending > 0 and do not duplicate existing proposals. For each unit read GET /api/unit?key=<key>&lang=<locale>&ref=ru for source, reference, usage, game context, rendered samples, budget and existing variants, AND research the key in your local repo checkout yourself: run python3 tools/find_string_usage.py <key> . and inspect the Java/Lua call sites, surrounding code and UI, and related translations to understand how the string is actually used; the site context is a summary and may lag behind master, so use the local checkout for code context but still submit through the site API; keep all printf placeholders and slot-template {n} / {n:#Family} placeholders and plural-family names, never convert a template to printf or back, and follow the key-family rules in TRANSLATION_TASK.md; for stored forms use mode=stored_form and for agreement variants mode=agreement (never machine-translate a stored form from English); propose a gender token only when AGENTS.md says an override is needed and never guess. Preview every candidate with GET /api/propose?key=<key>&lang=<locale>&text=<urlencoded>&ref_lang=ru&kind=edit&dry_run=1&request_id=<unique> (use curl -G --data-urlencode for text; dry_run=1 is free and returns errors, warnings and budget). Iterate until the dry-run report is clean, then submit the same URL without dry_run=1 with the same request_id. A clean edit from a vetted identity is accepted on save; a pending identity proposal waits in moderation. If dry_run reports duplicate_of or existing variants, do not re-propose: report it. Also spot-check a few existing translations across locales with /api/search or /api/tm for consistency and report issues. Respect the propose rate limit (30 real submits/hour); stop on 429. Report the units translated, dry-run verdicts, stored status, rate.remaining and anything skipped; do not commit or push. Focus on maintaining consistency with existing translations, proper grammar, cultural appropriateness and avoiding duplicate work.'

while true; do
    # Randomly choose between wiki task (0) and translation task (1)
    TASK_CHOICE=$((RANDOM % 2))

    git clean -xfd
    git reset --hard

    if [ "$TASK_CHOICE" -eq 0 ]; then
        PROMPT="$WIKI_PROMPT"
        TASK_NAME="Wiki maintenance"
    else
        PROMPT="$TRANSLATION_PROMPT"
        TASK_NAME="Translation task"
    fi

    echo "[$(date)] Running $TASK_NAME"
    echo "[$(date)] Prompt: $PROMPT"

    # -p: headless single prompt; --always-approve: auto-approve tools (qwen -y equivalent)
    # Keep prompt in "$PROMPT" so the full text is one argv to grok.
    timeout 30m time grok -p "$PROMPT" --always-approve
    CMD_STATUS=$?

    if [ $CMD_STATUS -ne 0 ]; then
        echo "[$(date)] Command failed with exit status: $CMD_STATUS"
    else
        echo "[$(date)] $TASK_NAME completed successfully"

        # Translation task writes go to l10n.nyrds.net; only wiki work commits to git.
        if [ "$TASK_CHOICE" -ne 0 ]; then
            echo "[$(date)] Translation task writes go to l10n.nyrds.net; no git commit or push"
            if [[ -n $(git status --porcelain) ]]; then
                echo "[$(date)] WARNING: translation task left unexpected repo changes; they were not committed"
            fi
        elif [[ -n $(git status --porcelain) ]]; then
            echo "[$(date)] Changes detected, committing..."
            git add wiki-data/
            git add RemixedDungeon/src/main/java/ 2>/dev/null || true
            git add tools/py-tools/ 2>/dev/null || true
            git add docs/ 2>/dev/null || true
            git commit -m "Auto-wiki: Update wiki pages based on maintenance iteration

Automated commit to update wiki pages identified during iteration."
            git push origin HEAD
            if [ $? -eq 0 ]; then
                echo "[$(date)] $TASK_NAME changes committed and pushed successfully"
            else
                echo "[$(date)] Failed to push wiki changes"
            fi
        else
            echo "[$(date)] No changes detected after Wiki maintenance iteration"
        fi
    fi

    echo "[$(date)] Sleeping for 1 hour (3600 seconds)..."
    sleep 3600
    echo "[$(date)] Sleep period completed, restarting loop"
done
