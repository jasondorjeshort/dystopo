---
date: 2026-12-13
kind: chore
---

# `agent-cost.py` reports a meter-weighted figure beside the fresh tokens

Source: coordinator (claude-opus-5-5), a wave close (wave 57); offered and accepted by the owner; not sanity-checked.

At wave 57's close the agents took about 8.0M fresh tokens over 19 tasks (0.42M a task, a third of waves 51 to 53),
while the 7-day meter went from 0 to 63 against about 20 figured. `tools/agent-cost.py` sums input, cache write and
output as "fresh" and prints cache reads apart; the implementers' cache reads ran 18M to 37M a task (T475, T476). The
`wave` skill's sizing therefore kept 1.0 point a task by judgment instead of following the token sums.

The idea: `agent-cost.py` also prints one weighted figure per task and per wave (cache reads, cache writes, input and
output at their relative prices, per model), and the `wave` skill's sizing reads that figure against the meter at each
close. Lever: the per-task figure follows a measured number again, and a wave whose agents sit in long cache-reading
waits shows up as costly before the meter does.
