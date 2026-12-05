---
date: 2026-12-05
kind: chore
---

# `tools/main-news.sh` stops a chained merge when `origin/main` moved

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm during wave 55's planning; offered and accepted by the owner; not sanity-checked.

The merge sequence runs `bash tools/main-news.sh` and then `git merge --no-ff origin/task/Tnn`. On 2026-12-05 the two
ran in one command: main-news listed six commits another session had pushed, exited 0, and the merge went ahead on
the stale `main`. `tools/push-verified.sh` refused the push (exit 3), and the unpushed merge had to be undone by hand
(`git reset --keep`, since `git-guard` refuses a hard reset) and made again.

A mode (`--require-current`, or the default when stdout is not a terminal) that exits 3 when `origin/main` holds
commits the local `main` lacks, as `push-verified.sh` does, makes the chain `main-news.sh && git merge ...` stop
where the coordinator must read first. The `wave` skill's merge sequence step 3 would name it.
