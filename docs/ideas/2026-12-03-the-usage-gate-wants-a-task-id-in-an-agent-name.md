---
date: 2026-12-03
kind: chore
related: []
---

# An agent launched during a wave carries a task id in its name

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked.

`tools/agent-cost.py` counts an agent for a task only when the task id stands in the agent's description; T441's implementer was launched as "Diagnose drive step red on v0.1.53" and is missing from wave 53's reading. Wanted: `.claude/hooks/usage-gate.js` refuses (or warns on) an Agent launch with no `Tnn` word in its description while the board has a wave with open tasks, except chores and critics named as such. Above the bar beside "A cost budget in every brief from past tasks", which needs complete counts to work.

Question: how should an Agent launch with no `Tnn` word in its description be handled? (a) a warning only: the gate
(`.claude/hooks/usage-gate.js`, base-owned, so a departure row plus a carry-back) adds a note to an allowed launch while
the board has a wave with open tasks, skipping descriptions that start with chore, critic or verify words
(recommended: it fixes the missing counts of `tools/agent-cost.py` without a launch ever being refused over a wording
slip, which at a usage hold would cost a wave more than a missing cost line); (b) a refusal as the idea says, which
guarantees complete counts but can block a launch; (c) leave the gate alone and have `tools/agent-cost.py` also match an
agent by its launch time inside the task's branch window and by the worktree path in its transcript, so a missing id
costs nothing.

Answer: as recommended: a warning only (a departure row and a carry-back, since the gate is base-owned) (the owner, 2026-12-11).
