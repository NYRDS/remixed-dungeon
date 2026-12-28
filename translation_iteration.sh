#!/bin/bash

# Script to perform timed runs for translation tasks with 1-hour sleep intervals

# Hardcoded command to run
COMMAND="qwen -y 'Read @docs/TRANSLATION_TASK.md, pull repo master for code context, and use the l10n.nyrds.net site as the source of truth. Before acting, fetch the live site contract at https://l10n.nyrds.net/AGENTS.md and https://l10n.nyrds.net/llms.txt; if it differs from this prompt or docs/TRANSLATION_TASK.md, follow the live site and report the drift. All translation writes go through the site API: do NOT edit RemixedDungeon/src/main/res/values-*/strings_all.xml or any XML file, do NOT use tools/insert_translated_string.py, and do NOT commit or push translation changes (the site exporter writes accepted translations to git). Authenticate with the l10n.nyrds.net agent identity token in the X-L10n-Token header: use the token from the L10N_TOKEN environment variable or ~/.config/l10n/token; if neither has a valid token, run python3 tools/l10n_site/agent_identity.py to claim a fresh agent identity and save its token to ~/.config/l10n/token with mode 600, then use the stored token. Never print, log or commit the token; if registration fails, stop and report it. Base URL: https://l10n.nyrds.net; if a response stalls on the direct path, retry with https_proxy and http_proxy set to http://192.168.55.75:3128. Pick 1-2 random non-English target locales and a few missing units (3-6 total) from GET /api/work?lang=<locale>&status=missing&limit=50&ref=ru; skip units with pending > 0 and do not duplicate existing proposals. For each unit read GET /api/unit?key=<key>&lang=<locale>&ref=ru for source, reference, usage, game context, rendered samples, budget and existing variants, AND research the key in your local repo checkout yourself: run python3 tools/find_string_usage.py <key> . and inspect the Java/Lua call sites, surrounding code and UI, and related translations to understand how the string is actually used; the site context is a summary and may lag behind master, so use the local checkout for code context but still submit through the site API; keep all printf placeholders and slot-template {n} / {n:#Family} placeholders and plural-family names, never convert a template to printf or back, and follow the key-family rules in TRANSLATION_TASK.md; for stored forms use mode=stored_form and for agreement variants mode=agreement (never machine-translate a stored form from English); propose a gender token only when AGENTS.md says an override is needed and never guess. Preview every candidate with GET /api/propose?key=<key>&lang=<locale>&text=<urlencoded>&ref_lang=ru&kind=edit&dry_run=1&request_id=<unique> (use curl -G --data-urlencode for text; dry_run=1 is free and returns errors, warnings and budget). Iterate until the dry-run report is clean, then submit the same URL without dry_run=1 with the same request_id. A clean edit from a vetted identity is accepted on save; a pending identity proposal waits in moderation. If dry_run reports duplicate_of or existing variants, do not re-propose: report it. Also spot-check a few existing translations across locales with /api/search or /api/tm for consistency and report issues. Respect the propose rate limit (30 real submits/hour); stop on 429. Report the units translated, dry-run verdicts, stored status, rate.remaining and anything skipped; do not commit or push. Focus on maintaining consistency with existing translations, proper grammar, cultural appropriateness and avoiding duplicate work.'"

# l10n.nyrds.net identity token: export L10N_TOKEN, or put it in ~/.config/l10n/token (chmod 600).
if [ -z "${L10N_TOKEN:-}" ] && [ -r "${HOME}/.config/l10n/token" ]; then
    L10N_TOKEN="$(tr -d '\r\n' < "${HOME}/.config/l10n/token")"
fi
export L10N_TOKEN="${L10N_TOKEN:-}"

echo "Will run the translation command, sleep for 1 hour, and repeat indefinitely."
echo "Press Ctrl+C to stop."
echo

while true; do
    # Print current time and run the command

    git clean -xfd
    git reset --hard

    echo "[$(date)] Running translation command: $COMMAND"
    eval 'time $COMMAND'

    # Check exit status of the command
    CMD_STATUS=$?
    if [ $CMD_STATUS -ne 0 ]; then
        echo "[$(date)] Command failed with exit status: $CMD_STATUS"
    else
        echo "[$(date)] Translation command completed successfully (writes went to l10n.nyrds.net; nothing to commit)"
    fi

    echo "[$(date)] Sleeping for 1 hour (3600 seconds)..."
    sleep 3600
    echo "[$(date)] Sleep period completed, restarting loop"
done