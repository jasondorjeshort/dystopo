# Hatchery's reference entries

Facts about the tool and the machine that Hatchery's hooks and skills cite. Base-owned, never edited in a project (`../README.md`). The format is that of `docs/reference/README.md`: `verified:` and `source:` frontmatter, a wrong fact fixed in place.

| File | Topic | Verified |
|---|---|---|
| `agreement-loading.md` | How `CLAUDE.md` and its `@.claude/agreement/` imports load: the docs' rules, the sentinel procedure and what it showed, the `InstructionsLoaded` events. | 2026-10-17 |
| `claude-rules.md` | Path-scoped rule files in `.claude/rules/`: the `paths:` frontmatter, an example, why this entry is not in that directory. | 2026-12-04 |
| `claude-swap.md` | The `cswap` account switcher (the `usage.pool` command and ADR 0011 rest on it): where its state and Claude Code's config live, `switch`, `run` and `CLAUDE_CONFIG_DIR`, `auto` and its exit codes, the `list --json` contract, the usage endpoint budget. | 2026-10-16 |
| `model-routing.md` | Why each agent has its model and effort: the routing table with its reasons, the cost ratios, the effort pins and how a level resolves. | 2027-01-01 |
| `claude-code-headless.md` | `claude -p` and forks (cost baseline, the `reasoning_extraction` wording), the compaction and session-end hooks, where auto memory lives. | 2026-12-05 |
| `claude-code-on-windows.md` | Processes, long commands, worktrees, shells, shared state and usage meters for parallel agents on Windows. Ships in the subtree (ADR 0016). | 2026-12-06 |
| `workshop.md` | A base's workshop: a repository of one's own holding the base's clone as an ignored `hatchery/`, what lives there and what is read from there; the `workshop`, `pull-from-downstream` and `push-to-downstream` skills are its procedure (ADRs 0031, 0037). | 2026-12-08 |
