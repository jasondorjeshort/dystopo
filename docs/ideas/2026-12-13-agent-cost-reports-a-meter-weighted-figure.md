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

Plan: one Sonnet-class chore, no Gradle. (1) `tools/agent-cost.py` gains a price table per model family (input, 5-minute
and 1-hour cache write, cache read, output, in dollars per million tokens, from Anthropic's public pricing page, its
date in a comment) and prints a `weighted` figure per agent, per task and per wave beside `fresh_tokens`, in
Opus-input-equivalent tokens; an unknown model prints `weighted: null` with the model's name, never a guess. Where the
transcript does not split the cache write's TTL, the 5-minute price is used and the output says so. (2) Its test (a
`tools/test_agent_cost.py`, new or extended) pins the arithmetic on a synthetic transcript. (3) The `wave` skill's
close step (`.claude/skills/wave/SKILL.md`, project-owned) reads the weighted figure against the 7-day meter's move,
one sentence. Verify: the test; the script run on wave 57's T475 and T476 transcripts, both figures in the report with
the meter's 0 to 63. Out of scope: changing the wave's per-task figure (the coordinator does that at a close from the
readings).
