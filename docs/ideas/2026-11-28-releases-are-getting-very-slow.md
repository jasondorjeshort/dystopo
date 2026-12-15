---
date: 2026-11-28
kind: chore
related: [2026-11-14-the-sweep-reruns-only-parts-whose-inputs-changed.md, 2026-11-10-device-parts-of-the-sweep-on-a-cloud-runner.md, 2026-11-28-the-install-from-the-draft-as-a-sweep-run.md, 2026-11-24-the-closing-sweep-finds-its-own-prev.md, 2026-11-24-the-sweep-emulator-drops-mid-part.md, 2026-11-17-a-ledger-of-what-each-sweep-part-leaves-behind.md]
---

# Releases are getting very slow

Source: the owner, answering a brainstorm offer after v0.1.45-alpha was published.

The owner, 2026-11-28: "We probably do need to do some work to improve the efficiency of our release work soon as
these releases are getting very slow."

Where the time went for v0.1.45-alpha (wave 49; the figures are in the log entries of 2026-11-27 and 2026-11-28):

- From the last planned task's merge (2026-11-27 21:21 UTC) to the publication (2026-11-28 16:18 UTC): 19 hours.
- Three whole closing sweeps, 8,698 s, 8,167 s and 7,753 s (two and a quarter hours each, alone on the PC), and two
  counted reruns of the device tour at about 22 minutes each. A first start of the third sweep was lost after 12
  minutes when one part lost its browser.
- Between the sweeps, four fix tasks, each an implementer and a verifier: two for defects the wave's own
  verification could have caught (start-up stages over their ceilings, which no task had judged; a part verified
  alone that broke a part running after it), one for three assertions, one for the tour's tool.
- Inside one sweep the long parts are `a11y` (1,287 s), `device-tour` (1,233 s), `features` (1,078 s),
  `features-sky` (778 s), `two-maps` (763 s) and `update` (475 s): 5,600 of 7,750 s, one after another on one
  emulator.
- The release itself, from the tag to the publication: 32 minutes (the build 4, the draft's checks, the install
  from the draft about 30 with a hand-built setup).

So the cost is less the release's own steps than a closing sweep that is the first place several kinds of defect
show, run whole after every fix. The related files hold measures already written down; the resting one
(`2026-11-14-the-sweep-reruns-only-parts-whose-inputs-changed.md`) waits on a trigger the owner may now want to
lift.

## Open

- What "slow" should become: a target for the hours from the last merge to a release, and for one closing sweep.
- Which defects must be caught before the closing sweep (by a task's verifier) and which the sweep may find.

2026-11-29 (triage), the next release measured the same way: v0.1.46-alpha (wave 50, one hotfix task) took one
closing sweep of 10,047 s and a counted rerun of 1,010 s, and its draft check about 80 minutes, again without the
setup `features` needs on a fresh emulator (the debug build and its location grant, the Rainier pack, a clean save
folder), as v0.1.45-alpha's had been.

Came up again: 2026-12-13, the owner (claude-opus-5-5), during wave 57's closing sweep: "file an idea to split the sweep across multiple emulators"; the closing sweeps of waves 54, 55 and 56 took 204, 199 and 203 minutes of part time over 31 parts, against 55 minutes over 25 parts at wave 22, so item (c) is still the open lever and the 90-minute target is further off than at the Plan.

Plan: the owner's "Four tooling tasks" (2026-11-29; target one closing sweep under 90 minutes, six hours from the last
merge to publication for fifteen tasks). Landed: (a) the draft's check as one sweep run (T400), (b) the
changed-files-to-parts map (T401), (d) the verifier judging the closing sweep's findings, largely T474 and T481 (ADR
0084). Left, one Opus-class pass in `tools/sweep.ps1` (after wave 58's T492, T498 and T511, which own that file now):
(c) the long device parts split over the two emulators ADR 0070 allows, with the next closing sweep's time against the
target in its report. Taken in from the owner's 2026-12-13 line (the tested set grows and nothing retires a check):
the same pass writes a table into its report, read from the sweep folders and logs since wave 40 that are on the PC,
of each part's median time against the defects it alone caught (a red later fixed in product code, not a flake or a
tool fault), and marks the parts a release could run only when the changed-files map reaches them, with the
closing-sweep cost per task at each wave's size. Which parts to retire or gate, and whether to size waves larger, are
the owner's from that table; the pass changes no part's selection. Out of scope: cloud runners, the per-part
ceilings.
