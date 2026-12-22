# 0088. Verify a task by its own steps; the closing sweep finds the regressions

Date: 2026-12-21
Status: accepted (the owner's ruling; its form the coordinator's, after the critic)

Record: the owner, 2026-12-21: "Yes, regressions at the wave close are fine."; proposal and critic review 0088. Amends
ADR 0084 (what the runner runs, Decision 8) and the use of T401's `-Mapped` in a task's verification.

## Context

A task's verification ran whole sweep parts, chosen by the files its branch touches. T535, one line on the sky plot, was
mapped to 16 parts because it adds a step to `tools/android-ui.py`; three hours in, the sweep had not reached that step,
which takes 19 s. T559's one named part was widened to 18. The reds on the way belonged to other features, the memory
guard or known cases.

## Decision

1. **`./gradlew check` stays whole** on every branch, and the closing sweep stays whole and gates the release (ADR 0024).
2. **The device half runs what the Done when names:** `features` steps, a11y screens, a scenario script, or a whole part
   that has no step filter. `-Mapped` is not passed for a task. A change to the map screen keeps the device tour.
3. **A step a task adds or moves runs with its neighbour** in its half: the next step, or the one before when it is last.
4. **No step, no brief.** A device task whose Done when names no step, script or screen is completed at planning.
5. **Wider runs**, each a second run with `-Skip check`: `-SweepThrough <part>` for a task that owns `tools/sweep.ps1` or
   adds a part; `startup` when `tools/sweep-parts.py --branch origin/task/Tnn` answers `launchPath`; `upgrade` for a
   change to a stored format or the upgrade path. The coordinator may add a part in the brief, with its reason.
6. **A red is FIX** unless `judge-input.md` shows the machine's cause, or a known-red or flaked mark. `install-map` and
   `alive` count as the task's own. In a wide part (5), the judge may pass a red that no changed line reaches, naming it.
   The judge confirms that each named step ran. The coordinator may overrule a FIX with its reason in the merge entry.
7. **The implementer runs the same steps** before handing over, not whole halves.
8. **At the close,** a red part's suspects are the wave's merge commits whose `tools/sweep-parts.py --commit <merge>`
   answer holds that part (`sweep` skill). The closing log entry gives two figures: reds traced to the wave's own tasks,
   and the hours to place each.
9. **ADR 0084's Decision 8** (back to the single verifier when a judge misses a defect) does not count a regression
   outside the steps the run recorded.
10. **The tool** (T560): `verify-task.ps1 -Steps <names>` builds the release APK, runs the steps and lists them in
    `judge-input.md`; `android-ui.py` refuses an unknown step name. Until it merges, a Checks entry builds the release and
    a `-Scenario` script runs the steps (`docs/reference/verifying-a-task.md`).

Rejected:
- Whole mapped parts before every merge: hours of a shared lane per task, mostly judging other features.
- A mapped sweep at the wave's half: the union of the tasks' parts is near the whole sweep, so it costs another close.
- A hand-kept watch list in the merge entries: nobody reads it at the close; the map answers the same question.

## Consequences

- A task's device time falls from hours to minutes, and lanes free up for the next task.
- Order, memory and release-only defects (what a step leaves for later ones, R8, the baseline profile) are found at the
  close, among several suspects. The owner accepted this.
- The close carries more weight, and it is the least steady run on the PC. A red that cannot be placed holds the release.

- Prediction, check when wave 60 closes: fewer than three reds of the closing sweep trace to the wave's own tasks, and
  each is placed within a day. If not, take the sweep at the wave's half.
- Prediction, check when wave 60 closes: no task verified under this record spent over 60 minutes of emulator time in
  one verification run, waits for a slot left out.
