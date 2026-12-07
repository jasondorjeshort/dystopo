---
date: 2026-12-07
kind: chore
---

# For the base: skill steps are referred to by name, not number

Source: coordinator (claude-opus-5-5), an update (Hatchery 173bf9cf to dc4c6389); offered and accepted by the owner (2026-12-07: "I guess we can send these back for review. Not sure if they're good or not."); not sanity-checked by the base.

The update of 2026-12-07 removed the triage skill's sibling-queue step, so the steps after it moved up one, and this
project's `wave` skill still said "the `triage` skill's step 9" for the brainstorm offer, which had become step 8.
Nothing failed; the pointer was silently wrong until the implementer found it by reading.

What the base might take: a stable short name per step that other skills and docs cite (or a check that a cited
"step N" of a named skill still exists and carries the expected heading word). Anchor:
`.claude/skills/triage/SKILL.md` and its citations in a project's skills.
