---
date: 2026-12-23
status: resolved
area: sweep / emulator settings
promoted_to: .claude/skills/sweep/SKILL.md
---

# An emulator that died inside a step left the rest of a sweep at double text size

## Question

Wave 60's closing sweep `out/sweep-20261222-w60` (main c84023f0) was red on seven device parts. Which merge caused them?

## What was tried

- `a11y.json` and the tour's cards step read: `fontScaleBefore` was "2.0", against "1.0" in wave 59's sweeps.
- The first tour lost its emulator 12 s after its last view, where the cards step sets the text size to 2.0. That the
  step had begun is inferred from the timing; nothing logged it.
- The red parts rerun at 1.0 (`out/sweep-20261223-w60-rerun`), then the parts that had passed at 2.0
  (`out/sweep-20261223-w60-size1`).

## Result

No red was traced to a merge's app code. The text size lives in the emulator's user data, so it outlived the reboot; the retry read
2.0 as the size it found and put 2.0 back, and every later part ran at double size, the green ones too. At 1.0 all
were green but `features-sky`, red on three steps: `horizon-down` (T533's height row pushes the muted Satellites'
reason below the fold; the step did not scroll), `view-height` (the step asked the sweep's own server, stopped by
then, for land) and `sky-agree` (the known case). A sweep's `changes.png` made across two text sizes is of no use.

T594 (merged 2026-12-23): `tools/sweep.ps1` sets text size, display size and rotation to normal before each device part
and after each reboot and says what it found; both sky steps are fixed.
