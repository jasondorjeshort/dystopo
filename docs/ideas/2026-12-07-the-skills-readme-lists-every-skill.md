---
date: 2026-12-07
kind: chore
---

# The skills README lists every skill

Source: coordinator (claude-opus-5-5), an update (Hatchery 173bf9cf to dc4c6389); offered and accepted by the owner; not sanity-checked.

`.claude/skills/README.md` names neither `brainstorm` nor `carry-back`, though both are in `.claude/skills/` and the
`wave` skill sends the coordinator to them. A session reading the README first, as `CLAUDE.md` says to, does not
learn they exist.

Lever: a small chore; better, the README's table generated from each skill's frontmatter `name` and `description`,
so it cannot fall behind (the docs rule: write the rule that generates a list). Anchor: `.claude/skills/README.md`.

Plan: a chore (Haiku-class), `.claude/skills/README.md` only. Add rows for `brainstorm` (offer new ideas after a triage,
a wave close or a base update; run the rest review) and `carry-back` (send a built change to a base-owned path back to
Hatchery) to the table, taking each description from the skill's frontmatter (`workshop` is already named in the closing paragraph);
fix the "Ported from the Hatchery base" sentence to list them. The README is under `.claude/`, which `ownership.json`
makes base-owned and ADR 0038's departure table has no row for it: the change is one new departure row in
`docs/design/decisions/0038-adopted-from-hatchery-after-t121.md` (README text lists this project's own skills) plus a
carry-back (the `carry-back` skill) only if the base's README should also name them. Generating the table from the
frontmatter is the better long-term shape, but it is a base-side script and a different idea: file it as "For the
base: " if wanted. Verify: every directory under `.claude/skills/` has a row (`ls .claude/skills`);
`node .claude/hooks/policy.js --cap-check`.
