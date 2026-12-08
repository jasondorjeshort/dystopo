---
date: 2026-12-08
kind: chore
---

# For the base: a conflict on a rowed file is folded, not kept whole, when it touches only a few lines

Source: coordinator (claude-opus-5-5), an update; offered and accepted by the owner; not sanity-checked.

In the update dc4c638..da09e2a the workshop's prepared commit (1a910bb2 here) kept `.claude/hooks/test-hooks.js`
whole as the project's copy, by step 4's rule for a path with a departure row. The conflict was on the
file's header comment only, yet none of the base's 16 hunks (+1160 -12) arrived, and the harness then
failed 12 cases against the new hooks (1012 passed, 12 failed). The same happened, on a smaller scale,
to `.claude/rules/docs.md` and `.claude/skills/handoff/SKILL.md`. The fold, the base's hunks laid onto
the project's copy, then passed 1633 of 1640 with 0 failed (bdc34e30).

What the base could take: in step 4, for a rowed path, take the three-way result with only the
conflicting hunks resolved as HEAD's (the project's side), instead of checking out HEAD's whole file;
or, in the `push-to-downstream` skill, have the workshop do that fold and run the project's hook
harness before it commits the prepared update, so a prepared update never lands red.
