---
date: 2026-12-09
kind: chore
---

# For the base: the update's checks run only the hook-test groups the update touched

Source: the update 2026-12-09's chore (claude-sonnet-5-5), offered by the coordinator (claude-opus-5-5) after an update; offered and accepted by the owner; not sanity-checked by the base.

`update-from-hatchery` step 9 asks for "the project's test and lint commands", which here includes the full
`node .claude/hooks/test-hooks.js`. On a Windows machine that run takes more than 30 minutes: group PV spawns
many git subprocesses, about five cases per ten minutes. The update da09e2a..389844a stopped it at PV49l with 953
PASS and 0 FAIL, then ran the groups its paths touch (`--only UB`, `--only WK`) on their own.

Proposal: step 9 names `test-hooks.js --only <group>` for each group whose hook or test cases the update changed
(readable from the incoming diff of `.claude/hooks/`), and leaves the full run to the sweep or the base's CI. The
`--only` prefix filter already exists (`test-hooks.js` header, line 11).
