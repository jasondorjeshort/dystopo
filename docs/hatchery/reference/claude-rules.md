---
verified: 2026-12-04
source: https://code.claude.com/docs/en/memory, observed (`claude -p "/context"`, 2026-12-04)
---

# .claude/rules/ — path-scoped conventions

A rule file here is loaded only when Claude reads, writes, or edits a file matching its `paths:`
frontmatter (a YAML list of globs; see https://code.claude.com/docs/en/memory). That makes rules the
right place for conventions that matter in one part of the tree and would be noise everywhere else.
A rule file without `paths:` loads on every session like `CLAUDE.md`; do not do that here. This
entry lives outside `.claude/rules/` for that reason: any `.md` file in that directory, a README
included, loads by itself (ADR 0030, item 10).

The base ships one rule, `docs.md`, for `docs/**`. It is also the example of the format.

A decanted project adds one rule per language or area once code exists, for example:

```
---
paths:
  - "src/**/*.rs"
  - "crates/**/*.rs"
---
# Rust conventions
- Format with `cargo fmt`; lint with `cargo clippy -D warnings`.
- Error type per crate; no `unwrap` outside tests.
```

Keep each rule short and concrete. Procedures belong in skills; decisions belong in ADRs; a rule is
what to do and not do while editing matching files.

Not verified: whether `paths:` is honoured when Claude Code runs from a git worktree (ADR 0030,
Deferred; the first `/context` run from one answers it here).
