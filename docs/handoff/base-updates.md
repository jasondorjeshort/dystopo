# Base updates

Updated: 2026-12-19, at commit 133c1fb2, by D58 in the second checkout
Summary: idle; updates from the Hatchery base (`update-from-hatchery` skill) and what each leaves [owner question]
Resume: ADR 0038 (the base line, the excludes, the departure table), the `update-from-hatchery`, `carry-back` and `brief` skills (`chore.md` for how an update runs).
Waiting: the ideas titled `For the base:` kept here; the two owner questions below

## Now

- The base line is cafcf1fc (merge 133c1fb2, pushed and verified). The base's workshop session prepared the update itself on `hatchery-update` in the first clone (two commits, ec46b51..a51c795..cafcf1f); a Haiku verifier repeated test-hooks.js (5074 passed, 0 failed, 9 skipped), claude-check and cap-check (0 FAIL) and `./gradlew check` (green, 54 min) before the merge. Row test-hooks.js (CB1) landed in the base and left ADR 0038.
- The workshop session removes its own worktree; `task/hatchery-cafcf1f` is deleted (checked on the remote).

## Next

1. **[owner question]** The guard's level: the update set the role keys to commit any, integrate any, push any. Keep or tighten.
2. **[owner question]** `git.refusals`: `policy.js` is kept as the project's (ADR 0038, row T190), so the base's level may not apply there.
3. The owner's to delete: the remote branch `carry-back/test-hooks-cb1-skip` (landed in the base).
4. Carried from the update of 639bed16: `UpdateFeedTest.kt:107`'s URL password, brief/chore.md "step 10", `tools/test_verify_task.py` failing in a checkout path with a space, and carrying back `verifier.md`'s PowerShell-tool line (5bd780d8) if the base's brief has it.
5. The skill's step 11 offer (the brainstorm, base and workflow groups), with wave 58's.
