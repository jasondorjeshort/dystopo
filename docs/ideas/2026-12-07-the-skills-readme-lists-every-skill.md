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
