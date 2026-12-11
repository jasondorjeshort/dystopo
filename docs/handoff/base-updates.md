# Base updates

Updated: 2026-12-11, at commit 398ba52b, by the main session in the main checkout
Summary: idle; updates from the Hatchery base (`update-from-hatchery` skill) and what each leaves for this project
Resume: ADR 0038 (the base line, the excludes, the departure table), the `update-from-hatchery`, `carry-back` and `brief` skills (`chore.md` for how an update runs).
Waiting: the ideas titled `For the base:` kept here; if the base's workshop does not sit beside this checkout, say "list this checkout" once

## Now

- The base line is 389844a (update 4966e20f, pushed). Its offer is done: two ideas for the base filed (`docs/ideas/2026-12-09-for-the-base-*.md`), and 1851d52e built the two project lines (an update runs on `hatchery-update` in a worktree; the handoff departure shrunk to its real differences).
- No `hatchery-update` branch exists. The full `test-hooks.js` run for this update finished on 2026-12-11: 1656 passed, 0 failed, 7 skipped (no `hatchery` remote, no `pusher` agent file).

## Next

1. The next update from the base runs at the wave close (`wave` skill, Close step 7), as a chore in a worktree on `hatchery-update` (`brief` skill, `chore.md`); the coordinator reviews the tip and merges it `--ff-only`.
