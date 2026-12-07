---
date: 2026-12-07
kind: chore
---

# For the base: the test-hooks header takes a project's test groups on a line of its own

Source: coordinator (claude-opus-5-5), an update (Hatchery 173bf9cf to dc4c6389); offered and accepted by the owner (2026-12-07: "I guess we can send these back for review. Not sure if they're good or not."); not sanity-checked by the base.

The update of 2026-12-07 had to three-way merge `.claude/hooks/test-hooks.js` by hand because the base edited the
header comment that names the test groups (it added TP and WK) while this project had added its own groups (AM, RS)
to the same comment. Every base edit to that comment will conflict again.

What the base might take: a header line, or a small list the runner reads, that a project appends its own groups to
and the base never edits, so the base's comment and the project's groups live on different lines. Anchor:
`.claude/hooks/test-hooks.js` (the header comment and `--only`).
