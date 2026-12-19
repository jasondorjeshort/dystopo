---
date: 2026-12-19
kind: chore
related: []
---

# For the base: the wave's close takes an update branch the base's workshop already prepared

Source: coordinator (claude-opus-5-5), an update; offered and accepted by the owner; not sanity-checked.

Close step 7 of `.claude/skills/wave/SKILL.md` has a chore fetch the base and, when it lists commits, launches an implementer for the update on its own branch. At the close of 2026-12-19 the base's workshop had already prepared this project's update with `push-to-downstream`, on `hatchery-update` in a worktree of the other clone, so step 7 as written would have started a second update of the same range. Wanted: step 7 first looks for a prepared `hatchery-update` branch or worktree in every clone (or asks a running workshop session), and when one exists verifies that branch instead; and it merges such a branch with `--no-ff`, since the workshop cut it from an older `main` (the handoff's "merges it `--ff-only`" no longer fits).
