---
date: 2026-12-05
kind: chore
---

# Both PCs as two lanes of one wave at once

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm during wave 55's planning; offered and accepted by the owner; not sanity-checked. Moonshot.

The owner moves between two PCs about monthly (`docs/reference/machines.md`: the 128 GB first PC and the 48 GB second
PC), and a wave runs on the one the owner is at, while the other sits idle or runs a chores session. Both could run
agents for one wave at once: one coordinator, each PC a lane (its own worktrees, emulators and Gradle slots), the
coordinator launching on the far PC through a session there, with `main` guarded by the hold and `push-verified.sh` as
today. Needs: a way for the coordinator to launch and hear from agents on the other PC, the cache shared or each PC's
own, timed parts judged per PC (T454's per-PC budgets), and the merge staying in one place. Long term, the owner's
words: "Multi-pc waves is long term but a good idea."

Waits: at rest. The owner, 2026-12-11: "as recommended: leave at rest".
