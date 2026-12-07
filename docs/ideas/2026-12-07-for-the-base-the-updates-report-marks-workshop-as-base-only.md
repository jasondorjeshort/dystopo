---
date: 2026-12-07
kind: chore
---

# For the base: the update's report marks the workshop skill as base-only

Source: coordinator (claude-opus-5-5), an update (Hatchery 173bf9cf to dc4c6389); offered and accepted by the owner (2026-12-07: "I guess we can send these back for review. Not sure if they're good or not."); not sanity-checked by the base.

The update of 2026-12-07 brought `.claude/skills/workshop/` (six files) into this project by design (Hatchery ADR
0031, item 6), though it runs only in the base's workshop and its first step stops anywhere else. This project added a
sentence to its skills README so a session does not try it.

What the base might take: `ownership.js --report` (or the incoming list) names skills that arrive but run only in the
base, so each project need not write its own note. Anchor: `.claude/hooks/ownership.js` (`--report`).
