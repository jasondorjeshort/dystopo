# Hatchery's reference entries

Facts about the tool and the machine that Hatchery's hooks and skills cite. Base-owned, never edited in a project (`../README.md`). The format is that of `docs/reference/README.md`: `verified:` and `source:` frontmatter, a wrong fact fixed in place.

| File | Topic | Verified |
|---|---|---|
| `agreement-loading.md` | How `CLAUDE.md` and its `@.claude/agreement/` imports load: the docs' rules, the sentinel procedure and what it showed, the `InstructionsLoaded` events. | 2026-10-17 |
| `claude-rules.md` | Path-scoped rule files in `.claude/rules/`: the `paths:` frontmatter, an example, why this entry is not in that directory. | 2026-12-04 |
| `model-routing.md` | Why each agent has its model: the routing table with its reasons, the cost ratios, the effort pin. | 2026-12-04 |
| `claude-code-on-windows.md` | Processes, long commands, worktrees, shells, shared state and usage meters for parallel agents on Windows. Ships in the subtree (ADR 0016). | 2026-11-25 |
