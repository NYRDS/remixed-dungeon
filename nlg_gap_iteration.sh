#!/bin/bash

# Timed runs of the NLG gap-fill task (missing grammatical forms) with 1-hour sleep intervals.
# Sibling of translation_iteration.sh: that one fills missing string ids, this one fills the
# forms no en key announces (a kind without <Kind>_Name_Indef in fr, <Kind>_Name_Gen in pl).

SAMPLE=${SAMPLE:-12}

# Hardcoded command to run
COMMAND="qwen -y 'Read @docs/TRANSLATION_TASK.md (Slot Templates and NLG Keys) and @docs/nlg-language-aware-text.md (Where a form comes from, Data), pull repo master for code context, and use the l10n.nyrds.net site as the source of truth. Before acting, fetch the live site contract at https://l10n.nyrds.net/AGENTS.md and https://l10n.nyrds.net/llms.txt; if it differs from this prompt or docs/TRANSLATION_TASK.md, follow the live site and report the drift. All translation writes go through the site API: do NOT edit RemixedDungeon/src/main/res/values-*/strings_all.xml or any XML file, do NOT use tools/insert_translated_string.py, and do NOT commit or push translation changes (the site exporter writes accepted translations to git). Authenticate with the l10n.nyrds.net agent identity token in the X-L10n-Token header: use the token from the L10N_TOKEN environment variable or ~/.config/l10n/token; if neither has a valid token, run python3 tools/l10n_site/agent_identity.py to claim a fresh agent identity and save its token to ~/.config/l10n/token with mode 600, then use the stored token. Never print, log or commit the token; if registration fails, stop and report it. Base URL: https://l10n.nyrds.net; if a response stalls on the direct path, retry with https_proxy and http_proxy set to http://192.168.55.75:3128. Pick a few missing stored-form or agreement-variant units from GET /api/work?lang=<locale>&status=missing&family=stored_form&limit=50&ref=ru and family=agreement_variant; skip units with pending > 0. For each unit read GET /api/unit?key=<key>&lang=<locale>&ref=ru and read the guided context: localized name, gender token, role meaning, same-locale examples, base sentence and suffix help. Also research the entity in the local repo checkout yourself: inspect the entity class/definition, scripts and same-locale forms with tools/find_string_usage.py or grep to verify the name gender and usage; the site context is a summary and may lag behind master, but submit writes through the site API. Decide the grammatical gender of the LOCALIZED name by the language grammar, never from the English-biased gender token column; skip and report when unsure, when the name is a proper name or title, or when the form equals the nominative. For stored forms submit with mode=stored_form; for agreement variants submit with mode=agreement and never copy the base sentence; never machine-translate a stored form from English. Never touch generated Nlg_* plural families, <Kind>_Gender tokens, legacy <base>_0/_1/_2 arrays or slot templates in this task. Preview every candidate with GET /api/propose?key=<key>&lang=<locale>&text=<urlencoded>&ref_lang=ru&kind=edit&mode=<stored_form|agreement>&dry_run=1&request_id=<unique> (use curl -G --data-urlencode for text; dry_run=1 is free and returns errors, warnings and budget). Iterate until the dry-run report is clean, then submit the same URL without dry_run=1 with the same request_id. A clean edit from a vetted identity is accepted on save; a pending identity proposal waits in moderation. If dry_run reports duplicate_of or existing variants, do not re-propose: report it. Respect the propose rate limit (30 real submits/hour); stop on 429. Report the rows filled, dry-run verdicts, stored status, rate.remaining and the rows skipped with the reason; do not commit or push.'"

# l10n.nyrds.net identity token: export L10N_TOKEN, or put it in ~/.config/l10n/token (chmod 600).
if [ -z "${L10N_TOKEN:-}" ] && [ -r "${HOME}/.config/l10n/token" ]; then
    L10N_TOKEN="$(tr -d '\r\n' < "${HOME}/.config/l10n/token")"
fi
export L10N_TOKEN="${L10N_TOKEN:-}"

echo "Will run the NLG gap-fill command, sleep for 1 hour, and repeat indefinitely."
echo "Press Ctrl+C to stop."
echo

while true; do
    # Print current time and run the command
    git pull --rebase

    echo "[$(date)] Running NLG gap-fill command"
    eval 'time $COMMAND'

    # Check exit status of the command
    CMD_STATUS=$?
    if [ $CMD_STATUS -ne 0 ]; then
        echo "[$(date)] Command failed with exit status: $CMD_STATUS"
    else
        echo "[$(date)] NLG gap-fill command completed successfully"

        # Translation writes go to l10n.nyrds.net; nothing to commit here.
        if [[ -n $(git status --porcelain -- RemixedDungeon/src/main/res) ]]; then
            echo "[$(date)] WARNING: unexpected repo changes after NLG gap-fill; not committing"
        else
            echo "[$(date)] NLG gap-fill completed (writes went to l10n.nyrds.net)"
        fi
    fi

    echo "[$(date)] Sleeping for 1 hour (3600 seconds)..."
    sleep 3600
    echo "[$(date)] Sleep period completed, restarting loop"
done
