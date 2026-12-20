#!/usr/bin/env bash
# A submodule pointer (gitlink) bump must be its own commit. The l10n agent
# once shipped a teavm + luaj bump inside a strings commit (c2805003e, bd
# snap-bcv): the teavm pin moved master to a build without the fork's fixes,
# invisible in a diff of translated strings.
#
# FAIL: a non-merge commit that changes a gitlink AND touches res/values*.
# warn: a non-merge commit that changes a gitlink and anything else (bump it
#       separately; a deliberate combined commit can say so in its subject
#       with "gitlink:" and is accepted silently).
#
# Usage: tools/check_gitlink_scope.sh [rev-range...]  (default: HEAD~20..HEAD)
set -u
RANGES=("$@")
[ ${#RANGES[@]} -gt 0 ] || RANGES=("HEAD~20..HEAD")

status=0
for range in "${RANGES[@]}"; do
  while read -r commit; do
    [ -n "$commit" ] || continue
    raw=$(git show --format= --raw "$commit")
    gitlinks=$(echo "$raw" | awk '$2=="160000"{print $NF}')
    [ -n "$gitlinks" ] || continue
    other=$(echo "$raw" | awk '$2!="160000"{print $NF}')
    subject=$(git log -1 --format=%s "$commit" | cut -c1-90)
    if echo "$other" | grep -qE '(^|/)RemixedDungeon/src/main/res/values[^/]*/'; then
      echo "::error::$(git log -1 --format=%h "$commit") bumps submodule(s) $(echo "$gitlinks" | tr '\n' ' ')together with translated strings - split the bump into its own commit ($subject)"
      status=1
    elif [ -n "$other" ] && ! grep -qi 'gitlink:' <<<"$subject"; then
      echo "::warning::$(git log -1 --format=%h "$commit") bumps submodule(s) $(echo "$gitlinks" | tr '\n' ' ')together with other files ($subject)"
    fi
  done < <(git rev-list --no-merges "$range")
done
exit $status
