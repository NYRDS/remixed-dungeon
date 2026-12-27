# Agent Instructions

This project uses **bd** (beads) for issue tracking. Run `bd onboard` to get started.

## RTK (Rust Token Killer) - Token-Optimized Commands

RTK is installed and should be used for bash commands to reduce token usage. It wraps common commands with token-optimized output (60-90% reduction).

**Use RTK commands instead of raw commands:**
```bash
rtk ls              # instead of ls
rtk tree            # instead of tree
rtk grep pattern    # instead of grep
rtk find -name "*.java"  # instead of find
rtk git status      # instead of git status
rtk git log -n 5    # instead of git log
rtk diff            # instead of git diff
rtk read file.txt   # read file with smart filtering
rtk test            # run tests, show only failures
rtk err command     # run command, show only errors
```

**Built-in `Read`, `Grep`, `Glob` tools** bypass RTK and work normally. Use `rtk` for bash shell commands.

## Quick Reference

```bash
bd ready              # Find available work
bd show <id>          # View issue details
bd update <id> --claim  # Claim work atomically
bd close <id>         # Complete work
bd dolt push          # Push beads data to remote
```

## Non-Interactive Shell Commands

**ALWAYS use non-interactive flags** with file operations to avoid hanging on confirmation prompts.

Shell commands like `cp`, `mv`, and `rm` may be aliased to include `-i` (interactive) mode on some systems, causing the agent to hang indefinitely waiting for y/n input.

**Use these forms instead:**
```bash
# Force overwrite without prompting
cp -f source dest           # NOT: cp source dest
mv -f source dest           # NOT: mv source dest
rm -f file                  # NOT: rm file

# For recursive operations
rm -rf directory            # NOT: rm -r directory
cp -rf source dest          # NOT: cp -r source dest
```

**Other commands that may prompt:**
- `scp` - use `-o BatchMode=yes` for non-interactive
- `ssh` - use `-o BatchMode=yes` to fail instead of prompting
- `apt-get` - use `-y` flag
- `brew` - use `HOMEBREW_NO_AUTO_UPDATE=1` env var

## Translated strings & Lua formatting

Gotchas that caused real player crashes (beta.23, 2026-11-30) — do not reintroduce:

- Strings in `RemixedDungeon/src/main/res/values*/strings_all.xml` use **positional
  printf specs** (`%1$d`, `%2$s`) — Android requires them for multi-arg resources.
  Java's `String.format` handles `%n$`. The vendored luaj supports `%n$` too since
  d2bbade (NYRDS/luaj branch `positional-format`), but raw `string.format` then
  still renders StringsManager's auto-quote artifacts (`"3"`), so the next rule
  remains the primary one.
- Never call raw `:format` or `string.format` on `RPD.textById(...)` /
  `StringsManager:maybeId(...)` results in lua scripts. Use
  `RPD.format(id, args...)` (resolves the id, rewrites `%n$`, strips auto-quote
  artifacts) or `RPD.JavaUtils:format(...)` (java-side).
- `json.encode({})` yields `[]` — an array, which the java entity-desc parsers
  reject (`Not an object: []`). An empty lua table as a mob/item descriptor must
  fall back to a dummy object; use `entityDesc()` in `scripts/lib/commonClasses.lua`
  (RPD.spawnMob / RPD.carcass / RPD.createItem already route through it).
- **Assembled text is language aware** (`RemixedDungeon/src/main/java/com/watabou/pixeldungeon/utils/Nlg.java`, see
  `docs/nlg-language-aware-text.md`): pass the entity (`Char`/`Item`), not
  `getName()`, into `Utils.format` / `Nlg.msg` / `RPD.format`; templates address
  slots as `{0}`, `{1:obj}` (name in a grammatical role) and `{0:#Nlg_Points}`
  (count with the plural form). Never build a sentence by concatenating a
  translated fragment with a name or a number.
- Linter: `python3 tools/lint_lua_format.py` — CI runs it in `python-tests.yml`
  (E-rules fail the build). `--report-positionals` lists every `%n$` string id
  and where scripts reference it.

<!-- BEGIN BEADS INTEGRATION v:1 profile:minimal hash:ca08a54f -->
## Beads Issue Tracker

This project uses **bd (beads)** for issue tracking. Run `bd prime` to see full workflow context and commands.

### Quick Reference

```bash
bd ready              # Find available work
bd show <id>          # View issue details
bd update <id> --claim  # Claim work
bd close <id>         # Complete work
```

### Rules

- Use `bd` for ALL task tracking — do NOT use TodoWrite, TaskCreate, or markdown TODO lists
- Run `bd prime` for detailed command reference and session close protocol
- Use `bd remember` for persistent knowledge — do NOT use MEMORY.md files

## Session Completion

**When ending a work session**, you MUST complete ALL steps below. Work is NOT complete until `git push` succeeds.

**MANDATORY WORKFLOW:**

1. **File issues for remaining work** - Create issues for anything that needs follow-up
2. **Run quality gates** (if code changed) - Tests, linters, builds
3. **Update issue status** - Close finished work, update in-progress items
4. **PUSH TO REMOTE** - This is MANDATORY:
   ```bash
   git pull --rebase
   bd dolt push
   git push
   git status  # MUST show "up to date with origin"
   ```
5. **Clean up** - Clear stashes, prune remote branches
6. **Verify** - All changes committed AND pushed
7. **Hand off** - Provide context for next session

**CRITICAL RULES:**
- Work is NOT complete until `git push` succeeds
- NEVER stop before pushing - that leaves work stranded locally
- NEVER say "ready to push when you are" - YOU must push
- If push fails, resolve and retry until it succeeds
<!-- END BEADS INTEGRATION -->
