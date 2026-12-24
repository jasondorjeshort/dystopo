---
date: 2026-12-07
kind: chore
---

# The skills README lists every skill

Source: coordinator (claude-opus-5-5), an update (Hatchery 173bf9cf to dc4c6389); offered and accepted by the owner; not sanity-checked.

Done 2026-12-24: `.claude/skills/README.md` has a row for every skill this project runs and names the base's three
workshop-only skills apart, and ADR 0038 has its departure row.

Left: the table is still kept by hand, so it falls behind with the next skill an update brings
(`pull-from-downstream` and `push-to-downstream` arrived that way after this idea was written). Better, the table
generated from each skill's frontmatter `name` and `description`, so it cannot fall behind (the docs rule: write the
rule that generates a list). That is a script on the base's side: to be titled `For the base: ` if the owner wants it.
Anchor: `.claude/skills/README.md`.

Question: the hand-kept table is complete today; who should build the script that generates it, so that it cannot fall
behind? Options:
1. The base: retitle this file `For the base: `, and the base's queue picks it up. (recommended: most of the skills
   arrive from the base, so every project it serves has the same table to keep)
2. This project: one Sonnet-class pass, a script that writes the table from each skill's `name` and `description` and a
   test that fails when they differ, sent back to the base as a carry-back.
3. Nobody: the table stays kept by hand and this file is deleted.
Answer:
