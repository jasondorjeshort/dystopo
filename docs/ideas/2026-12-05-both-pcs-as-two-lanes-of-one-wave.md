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

Question: pursue two PCs as lanes of one wave, and when? (a) leave it at rest (recommended: the owner called it "long
term", it needs a channel to launch and hear from agents on another PC that Claude Code does not give a session today,
and T454's per-PC budgets and the cache question are not settled; the smaller risk it carries, two sessions clashing on
`main`, is what the holder line of idea 2026-11-24-one-line-says-which-session-holds-the-wave.md already covers); (b) a
proposal first (`proposal` skill: the launch channel, the cache and the merge place), no code; (c) a small first step now:
the second PC runs only a chores session whose work the coordinator hands over by a `task/*` branch, as the owner already
does by hand, with the handoff line naming it.

Answer: as recommended: leave at rest (the owner, 2026-12-11).
