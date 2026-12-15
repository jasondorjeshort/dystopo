---
date: 2026-12-03
kind: chore
related: [../findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md]
---

# A sweep step declares the packs it needs and fails at setup without them

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked.

T441: the v0.1.53 draft check's data folder lacked the Mont Blanc packs, and `drive_pack()` in `tools/android-ui.py` fell back without a word to a Rainier drive no sweep had run, which failed for a reason of its own. T441 made that one fixture warn (`driveFixtureMissing` in meta.json). Wanted: every step that reads a pack or a fixture declares it in one table; `sweep.ps1` checks the table at setup and fails the step (not the run) loudly, naming the file and where it looked; no step switches to another fixture on its own. Above the bar beside "A failed tour view saves its own evidence": it stops the cause before the run rather than explaining it after.

Plan: [no-check: the Plan creates tools/sweep-fixtures.json] one implementer (Opus-class), first pass. A table `tools/sweep-fixtures.json` (part, step, file or glob, where it
is looked for: the packs folder, `out/`, the data folder) built from the reads the steps make today (`drive_pack()` and
the other pack reads in `tools/android-ui.py`; the draft check's data folder). `tools/sweep.ps1` checks each selected
part's rows at its setup and fails that step (not the run), writing the missing file and the places looked at into the
step's line in `steps.tsv` and `summary.json`; the part's later steps still run. `drive_pack()` stops falling back to
Rainier: it raises when the Mont Blanc pack is absent (T441's `driveFixtureMissing` warning becomes the failure).
Out of scope: auditing every step for fixtures the table lacks (a follow-up list from the first pass's report), the
failed-tour-view evidence idea. Verify: a unit test of the table check in `tools/`, and a `-Only` run of the drive
step with the Mont Blanc pack moved aside, showing the named failure and the other steps running.
