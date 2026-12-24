---
date: 2026-12-07
kind: chore
---

# For the base: the skills README is generated from the skills

Source: coordinator (claude-opus-5-5), an update (Hatchery 173bf9cf to dc4c6389); offered and accepted by the owner; not sanity-checked.

Done 2026-12-24: `.claude/skills/README.md` has a row for every skill this project runs and names the base's three
workshop-only skills apart, and ADR 0038 has its departure row.

Left: the table is still kept by hand, so it falls behind with the next skill an update brings
(`pull-from-downstream` and `push-to-downstream` arrived that way after this idea was written). Better, the table
generated from each skill's frontmatter `name` and `description`, so it cannot fall behind (the docs rule: write the
rule that generates a list). That is a script on the base's side (the owner, 2026-12-24: "Hatchery").
Anchor: `.claude/skills/README.md`.
