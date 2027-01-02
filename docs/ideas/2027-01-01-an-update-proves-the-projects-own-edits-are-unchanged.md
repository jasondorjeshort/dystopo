---
date: 2027-01-01
kind: feature
related: [2026-11-25-departure-rows-check-themselves.md]
---

# For the base: an update proves that the project's own edits to base files are unchanged

Source: coordinator (claude-opus-5-6), an update; offered and accepted by the owner; not sanity-checked.

On a path with a departure row, step 4 of `.claude/skills/update-from-hatchery/SKILL.md` has the updater read every line of
`git diff <sha> -- <path>` against the rows. In the update to a2de03f the harness applied clean with 666 such lines, and the
updater showed by hand that they were the same lines as before the update.

The idea: a mode of `.claude/hooks/ownership.js` compares, per rowed path, the difference from the old base line before the
apply with the difference from the new one after it, and prints `same` or the lines that changed. Only the changed
lines then need reading against the rows.
