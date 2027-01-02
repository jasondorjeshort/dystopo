---
date: 2027-01-01
kind: feature
---

# For the base: a section the project rewrote whole stops conflicting at every update

Source: coordinator (claude-opus-5-6), an update; offered and accepted by the owner; not sanity-checked.

Where a project has rewritten a whole section of a base-owned file, each base edit there conflicts, and is folded and left
at the project's side again. In the update to a2de03f all three kept hunks were of this kind, in
`.claude/skills/brief/SKILL.md` and `.claude/skills/proposal/SKILL.md`.

The idea: the project marks such a section (in the file, or in its departure row), and the fold of
`.claude/hooks/ownership.js` keeps the project's side there and prints the base's new text once as something to read,
not as a conflict to settle.

Open: the marker must not hide a base change the project needs, so the report still shows each skipped hunk.
