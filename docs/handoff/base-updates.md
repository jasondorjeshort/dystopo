# Base updates

Updated: 2027-01-01, by the session of the update to a2de03f (main session, first checkout)
Summary: idle; updates from the Hatchery base (`update-from-hatchery` skill) and what each leaves
Resume: ADR 0038 (the base line, the excludes, the departure table), the `update-from-hatchery`, `carry-back` and `brief` skills (`chore.md` for how an update runs).

## Now

- The base line is a2de03f5 (`git log --grep "Update from Hatchery a2de03f"`; the harness whole: 5082 passed, 0 failed, 9 skipped). `carry-back/triage-fitness-only` (6b8d0b4) is sent and still waits for the base.

## Next

1. To carry back: a hook that answers nothing in 30 s should fail as "timed out" in `test-hooks.js` and be tried once more (T595); `verifier.md`'s PowerShell-tool line (5bd780d8) if the base's brief has it.
2. Carried from the update of 639bed16: `UpdateFeedTest.kt:107`'s URL password, brief/chore.md "step 10", `tools/test_verify_task.py` failing in a checkout path with a space.
3. From the update of a2de03f5: the base pins an effort per agent and keeps Fable for critiques of hard-to-reverse choices; the `wave`, `brief` and `proposal` skills here name no effort and say "the most capable model" (the owner was asked on 2027-01-01). `.claude/skills/proposal/template.md` differs from the base with no row in ADR 0038: add the row.
