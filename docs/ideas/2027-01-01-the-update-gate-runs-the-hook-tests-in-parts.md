---
date: 2027-01-01
kind: chore
---

# For the base: the update's gate runs the hook tests in parts, side by side

Source: coordinator (claude-opus-5-6), an update; offered and accepted by the owner; not sanity-checked.

Step 8 of `.claude/skills/update-from-hatchery/SKILL.md` asks for one whole run of `node .claude/hooks/test-hooks.js`.
In the update to a2de03f it took 55 minutes, nearly all of the update's time.

The idea: the harness takes `--part <k>/<n>` with a table that gives every case group one part, and the gate runs the
parts at the same time and adds up their totals. A case in no part, or in two, is a failure, so the parts together are
the whole run. This project has both since T561 (`CASE_PARTS` in its `.claude/hooks/test-hooks.js`, four parts, started
by `tools/run-tool-tests.py`), as a departure row of its ADR 0038 marked to send.

Open: whether the selector goes back as a carry-back first and the skill's step after it.
