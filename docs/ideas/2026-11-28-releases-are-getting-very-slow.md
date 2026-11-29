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

Question: which release-speed work goes into the next wave, and against what target?
Options: (1) a set of four tooling tasks with a target of one closing sweep under 90 minutes and under six hours from
the last merge to the publication for a wave of fifteen tasks (recommended: three of the four costs above are whole
sweeps run again after a fix, and none of the four touches the app): (a) the draft's check as one sweep run
(`2026-11-28-the-install-from-the-draft-as-a-sweep-run.md`, planned at this triage); (b) the resting idea
`2026-11-14-the-sweep-reruns-only-parts-whose-inputs-changed.md` woken in its smaller shape, the map from changed
files to sweep parts, used as the release's gate after a fix and by a verifier's sweep (its two `Use:` lines), so a
fix reruns the parts that read it and not the whole; (c) the sweep's six long device parts split over the two
emulators ADR 0070 allows (5,600 s one after another today; no idea file yet); (d) a task's verifier judges what the
closing sweeps found first, the launch stages against their ceilings and the part that runs after a new part.
(2) Only the two cheapest: (a), and (b) as a rule in the `wave` skill with no code, the coordinator choosing the
parts to rerun by hand as it did for T394. (3) Change the gate instead, as an amendment to ADR 0024: a release goes
out on a red sweep and green reruns of its red parts, with no second whole sweep. (4) Not now: features first.

Answer: "Four tooling tasks" (the owner, 2026-11-29, by multiple choice: option 1, the targets as written).
