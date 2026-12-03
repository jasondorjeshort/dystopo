---
date: 2026-12-03
kind: chore
related: []
---

# A sweep step declares the packs it needs and fails at setup without them

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked.

T441: the v0.1.53 draft check's data folder lacked the Mont Blanc packs, and `drive_pack()` in `tools/android-ui.py` fell back without a word to a Rainier drive no sweep had run, which failed for a reason of its own. T441 made that one fixture warn (`driveFixtureMissing` in meta.json). Wanted: every step that reads a pack or a fixture declares it in one table; `sweep.ps1` checks the table at setup and fails the step (not the run) loudly, naming the file and where it looked; no step switches to another fixture on its own. Above the bar beside "A failed tour view saves its own evidence": it stops the cause before the run rather than explaining it after.
