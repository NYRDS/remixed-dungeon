#!/bin/bash

# Timed runs of the NLG gap-fill task (missing grammatical forms) with 1-hour sleep intervals.
# Sibling of translation_iteration.sh: that one fills missing string ids, this one fills the
# forms no en key announces (a kind without <Kind>_Name_Indef in fr, <Kind>_Name_Gen in pl).

SAMPLE=${SAMPLE:-12}

# Hardcoded command to run
COMMAND="qwen -y 'read @docs/TRANSLATION_TASK.md (section: Slot Templates and NLG Keys) and @docs/nlg-language-aware-text.md (sections: Where a form comes from, Data). Pull repo master. Run: python3 tools/nlg_gap_list.py --sample $SAMPLE — it prints a random sample of missing grammatical forms (language, role, kind, the localized name, the English name, the gender token). Work through the sample one row at a time. For each row decide the grammatical gender of the LOCALIZED name by the grammar of that language as a native speaker would - never from the gender token column, it is the English-biased token the other locales copy and it disagrees with the translated word in roughly one name in six. Then write the form: Indef = the noun phrase WITH its indefinite article (de ein/eine, fr un/une, es un/una, it un/uno/una, pt-rBR um/uma, nl een/een, el μια/ένας/ένα without a capital unless the name starts the phrase); Dat = the dative noun phrase with its article (de im/der, einem/einer); Gen = the genitive of the name (ru/uk/pl: -а/-я/-у, -a/-i/-u, Polish case endings). Insert ONLY through the guided path: python3 tools/insert_translated_string.py <lang> <Kind>_Name_<Role> \"<form>\" --nlg-forms — read the context it prints (same-locale examples of that role), never edit strings_all.xml by hand for these keys. Skip and move on when: the value equals the plain name (the tool refuses it - that language does not distinguish the form there), the name is a proper name or a title, or you are not sure of the gender - an unsure guess is worse than a gap, the runtime falls back to the nominative. Never touch: Nlg_* plural families, <Kind>_Gender tokens, legacy <base>_0/_1/_2 arrays, <base>_p2/_m/_f/_n variants, slot templates. Before committing run and satisfy: python3 tools/lint_lua_format.py && python3 tools/nlg_migrate_templates.py . --check && python3 tools/nlg_forms.py --check && python3 tools/validate_translations.py . — do NOT commit or push if any fails. Commit your changes, push it. Report the rows filled and the rows skipped with the reason.'"

echo "Will run the NLG gap-fill command, sleep for 1 hour, and repeat indefinitely."
echo "Press Ctrl+C to stop."
echo

while true; do
    # Print current time and run the command
    git pull --rebase

    echo "[$(date)] Remaining gaps: $(python3 tools/nlg_gap_list.py | head -1)"
    echo "[$(date)] Running NLG gap-fill command"
    eval 'time $COMMAND'

    # Check exit status of the command
    CMD_STATUS=$?
    if [ $CMD_STATUS -ne 0 ]; then
        echo "[$(date)] Command failed with exit status: $CMD_STATUS"
    else
        echo "[$(date)] NLG gap-fill command completed successfully"

        # Check for changes in git
        if [[ -n $(git status --porcelain -- RemixedDungeon/src/main/res) ]]; then
            echo "[$(date)] Changes detected, committing..."

            # Add all localization files
            git add RemixedDungeon/src/main/res/values-*/strings_all.xml

            # Commit with a descriptive message
            git commit -m "l10n(nlg): grammatical forms for kinds that had none

            Automated commit of the NLG gap-fill iteration (tools/nlg_gap_list.py sample)."

            # Push the current branch
            git push origin HEAD

            if [ $? -eq 0 ]; then
                echo "[$(date)] NLG forms committed and pushed successfully"
            else
                echo "[$(date)] Failed to push NLG forms"
            fi
        else
            echo "[$(date)] No changes detected after NLG gap-fill iteration"
        fi
    fi

    echo "[$(date)] Sleeping for 1 hour (3600 seconds)..."
    sleep 3600
    echo "[$(date)] Sleep period completed, restarting loop"
done
