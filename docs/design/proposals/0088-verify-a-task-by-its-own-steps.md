# 0088. Verify a task by its own steps; the closing sweep finds the regressions

Date: 2026-12-21
Status: promoted to ADR 0088

## Question

What does the verification of one task branch run on a device? Today the brief runs whole sweep parts, chosen by the
files the branch touches (`-Mapped`, T401). The owner, 2026-12-21, on verifying narrowly and letting the wave's close
find the rest: "Yes, regressions at the wave close are fine." This proposal settles the form of that rule. In ten years a
one-row change should still be verified in the time its own behaviour takes, whatever the sweep has grown to.

## Constraints that matter here

- The owner's ruling above settles the direction: a regression outside the task may surface at the close.
- `./gradlew check` stays whole on every branch: the tests, the goldens and the licence check. Nothing here narrows it.
- The closing sweep stays whole and gates the release (ADR 0024 and its amendments).
- The two steps of ADR 0084 (a runner, then a judge) stay; the judge can only see what the run records.
- One 48 GB PC, two heavy lanes: hours of emulator time in one task hold back every other task.

## Evidence

- T530 (a Flights settings row and the poller's rule): about 12 hours of `features-sky` reruns in its verification, and
  it merged with that part timed out, on the closing sweep's cover (its log entry in `docs/PLANNING.md`).
- T535 (one line and the label placement on the sky plot): `-Mapped` answered 16 parts for its 12 files, because the
  branch touches `tools/android-ui.py`, which nearly every device part runs. Three hours in, the sweep had not reached
  the task's own step, `gnss`, which takes 19 s.
- T559: the map widened one named part to 18.
- In that T535 sweep the reds and stops were `device-tour`, `features`, and `features-sky` stopped by the memory guard;
  in the implementer's own run, `sky-agree` (known) and `peaks-online`. None was traced to T535.

## Prior art

None: the owner's ruling settles what the options rest on.

## Options

### A. Keep the mapped sweep

Finds a regression before the merge. Costs hours per task, mostly spent on parts that judge other features, and those
parts' own flakes and known reds land on a task that did not cause them.
Exit cost: none. Moving parts: none new.

### B. The task's own steps, plus `check`

The device half of a verification runs only what the task's Done when names: its `features` steps, by
`android-ui.py features --feature-steps <names>` (`install-map` and `alive` always run), its a11y screens, its scenario
script. A part with no step filter that the Done when names (`routes`, `update`, ...) runs whole.

- **The brief names the steps.** The coordinator copies them from the Done when, each with its neighbour in the half (the
  next step, or the one before when it is last). The runner gets them as a `-Scenario` script after a Checks entry that
  builds the release APK, until the tool takes them itself (T560). `-Mapped` is no longer passed for a task.
- **A red in a narrow run is a FIX** unless the judge's file shows the machine's cause or a known-red or flaked mark;
  `install-map` and `alive` count as the task's own. Only in a part run wide under an exception may the judge pass a red
  that no changed line reaches. The coordinator may overrule a FIX with its reason in the merge entry.
- **The close finds the suspects itself:** for a red part, the wave's merge commits whose
  `tools/sweep-parts.py --commit <merge>` answer holds it. Nothing is kept by hand.
- **Exceptions, verified wider:** a task that owns `tools/sweep.ps1` or adds a sweep part keeps `-SweepThrough <part>`
  (T296: green alone, red in the order); a launch-path change adds `startup`; a change to a stored format or to the
  upgrade path adds `upgrade`, since user data is lost where a drawing fault is only seen.
- **Who can widen it:** the coordinator, in the brief, by naming more parts with a reason.

Cost: a boot, a build and minutes of steps beside `check`. Risk: more reds meet at the close, where several merged tasks
are suspects at once; the suspects step of the `sweep` skill bounds that search.
Exit cost: put `-Mapped` back in the runner's template; no data or format changes.
Moving parts: a suspects step at the close; one option in `verify-task.ps1` (T560).

### C. The task's own steps, plus one mapped sweep in the middle of the wave

B, with a sweep over the union of the merged tasks' parts at the wave's half. Finds a regression among fewer suspects.
Costs one more near-whole sweep per wave, since the union is close to every part, and holds a lane for hours.
Exit cost: drop the sweep. Moving parts: a second sweep to schedule, read and rule on.

## Recommendation

B, as amended by the critic. It is the owner's ruling with its exceptions written down. C is
worth its sweep only if the closing sweeps show regressions that are hard to place. First step: the `wave` skill's
Verify section, the runner's template and `docs/reference/verifying-a-task.md`; the first use is T535.

## What would change this recommendation

The predictions in ADR 0088, which the triage scan reads: the close's count of reds traced to the wave's own tasks and
the hours to place each (then C), and a task's device time in verification.

## Claims to verify

Checked by the critic (its table, `0088-critic-review.md`). False as first written: the filtered command needs a release
APK the script does not build, and `-UiArgs` carries one token only. True: the filter itself, `install-map` first and
`alive` last, the 900 s ceiling for short steps, and that `gnss` and `view-location` stand alone. The chained map steps
(`routes-list` reads what `route` wrote) do not.

## Critic's objections and responses

1. Blocking, no release APK on a fresh worktree: accepted. A Checks entry builds it now; T560 makes the script do it.
2. Blocking, green with no named step run: accepted. T560 refuses an unknown name and lists the steps run; until then the
   judge reads each named step in the scenario's JSON.
3. Serious, a step added to a part: accepted. The step runs with its neighbour; what only the whole part shows is left
   to the close, said plainly in the ADR.
4. Serious, the changed-line test: accepted. FIX is the default; the test applies to wide parts only.
5. Serious, no reader of the watch list: accepted. The list is dropped; suspects are computed at the close.
6. Serious, conditions that cannot fire: accepted. Predictions with figures the closing entry records.
7. Serious, an exception part beside the own step: accepted. Two runs, the second with `-Skip check`; `startup` comes from
   the map's `launchPath`.
8. Serious, a Done when with no step: accepted. The brief is not sent without a step, script or screen; a change to the
   map screen keeps the tour.
9. Minor, T530's evidence: accepted; most of its hours were the machine's. T535 and T559 carry the case.
10. Minor, the branch form: accepted, `--branch origin/task/Tnn`.
11. Minor, ADR 0084's Decision 8: accepted. A regression outside the recorded steps is not a judge's miss.
12. Minor, the implementer's side: accepted. The implementer runs the same steps, not whole halves.
