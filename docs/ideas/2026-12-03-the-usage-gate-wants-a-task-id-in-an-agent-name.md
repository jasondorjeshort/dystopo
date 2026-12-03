---
date: 2026-12-03
kind: chore
related: []
---

# An agent launched during a wave carries a task id in its name

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked.

`tools/agent-cost.py` counts an agent for a task only when the task id stands in the agent's description; T441's implementer was launched as "Diagnose drive step red on v0.1.53" and is missing from wave 53's reading. Wanted: `.claude/hooks/usage-gate.js` refuses (or warns on) an Agent launch with no `Tnn` word in its description while the board has a wave with open tasks, except chores and critics named as such. Above the bar beside "A cost budget in every brief from past tasks", which needs complete counts to work.
