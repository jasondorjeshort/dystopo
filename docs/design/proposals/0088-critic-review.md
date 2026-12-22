# Critic review of proposal 0088 (verify a task by its own steps)

Date: 2026-12-21
Reviewed: `0088-verify-a-task-by-its-own-steps.md` as it stands uncommitted in the main checkout; `origin/task/T535` at 514ecb8c.
Method: code and docs read; ten `-DryRun` runs of `tools/verify-task.ps1` (PowerShell, `-File`); the killed T535 sweep's
`steps.tsv` and `features.json` read in place. No build, emulator, server or sweep was started, so nothing below was seen
on a device: every "would" is from the code. Not re-argued: `check`, the direction (the owner, 2026-12-21), the two steps.

Verdict in one line: the direction is right and option B is the right option, but not as written: 2 blocking, 6 serious,
4 minor. The recommended command does not run on a fresh verify worktree, and a filtered run can be green without running
the task's step. Both are small to fix.

## Claims to verify

| Claim | Result |
|---|---|
| `-UiArgs "--feature-steps=gnss"` passes through `-File` intact | **True.** Dry run: `python -I tools/android-ui.py features --serial emulator-5620 --port 8694 --out ...\ui\features --feature-steps=gnss`. A list survives too (`--feature-steps=gnss,view-location`, one token). |
| ... and `-UiArgs` can carry more | **False.** Through `-File` it holds one token: `-UiArgs "--feature-steps=gnss","--apk=X.apk"` printed `--feature-steps=gnss,--apk=X.apk` (exit 0, `--apk` silently lost); `-UiArgs --feature-steps,gnss` printed `--feature-steps,gnss`. So no `--apk`, `--server` or pack argument beside the filter. |
| It runs on the APK the script installed | **False for `install-map` and `alive`, true for `gnss`.** `install-map` is `release_with_pack`: `install(dev, apk or args.apk or default_apk(dev))`, and `default_apk` is `androidApp/build/outputs/apk/release/androidApp-<abi>-release.apk`. `verify-task.ps1` builds only the debug APK (`android-emu.ps1 -Build`); the sweep builds the release itself (`assemble-release.log`, "BUILD SUCCESSFUL in 1m 2s"). `gnss_step` uses the debug build the boot installed and refuses without it. See objection 1. |
| `install-map` first, `alive` last | **True** (`if name != "install-map" and args.feature_steps and name not in ...: continue`; `run.step("alive", ...)` after the loop). |
| `REBOOT_BEFORE_STEPS` does no harm | **True.** `reboot_before_step` returns `None` when `DYSTOPO_EMU_REBOOT` is unset; only `tools/sweep.ps1` sets it. |
| A step alone needs no earlier step's state | **True for the debug-route sky steps, false for the chained map steps.** `gnss` (T535), `view-location` (T531), `sky-water` and `settings-search` each check the debug build, cold-start it, pin and restore. `routes-list` reads `st["route"]` and `st["autoName"]` that `route` wrote, so alone it fails falsely. Steps that need the sweep's `--server` or the Mont Blanc packs (`drive`, the routes half) cannot be given them (one token). |
| a11y can run one screen | **The tool can, the runner cannot directly.** `android-a11y.py --screens <names>` filters (`wanted = [s for s in SCREENS if not args.screens or s[0] in args.screens]`), and `gone` baseline entries do not turn it red. `-Parts` runs `android-ui.py` only; `-SweepParts a11y` runs the whole part (1662 s in T535's sweep). Today: a `-Scenario` `.ps1` that runs `python -I tools/android-a11y.py --serial $env:VERIFY_SERIAL --port $env:VERIFY_PORT --font-scales 1.0,2.0 --baseline tools/a11y-baseline.json --dem out\rainier-dem.pmtiles --osm out\rainier-outdoors.pmtiles --screens <names> --out $env:VERIFY_OUT` (not run). |
| 900 s is enough | **True for short steps:** `install-map` 35.1 s and `alive` 3.8 s in T535's `features.json`; `gnss` 19 s is the implementer's figure (the sweep never reached it). Not for `route-build-notified` (about 620 s by the code's comment), which cannot run this way anyway. |

T535's evidence holds: 16 parts by `sweep-parts.py`; `steps.tsv` sums to about 7140 s, two parts red, one `guard-stop`.

## Objections

1. **Blocking: the recommended command is red on a fresh verify worktree.** Evidence: the table's third row; `check`
   makes no release APK (in the T535 verify worktree they are dated 14:33, an hour into the sweep that began 13:32).
   `install` raises `install failed`, `alive` reads "the app is not running", the part exits 1. T535 would pass only by
   accident, on the APKs the killed sweep left in a worktree the handoff plans to remove. "It needs no new tool" is
   false. Resolves it: with no tool change, a Checks entry `{"name":"assemble-release","run":["{wt}/gradlew.bat",
   ":androidApp:assembleRelease","--no-daemon","--console=plain"],"exit":0,"timeout":2400}` and a one-line `-Scenario`
   `.ps1`: `python -I tools/android-ui.py features --serial $env:VERIFY_SERIAL --port $env:VERIFY_PORT --out
   $env:VERIFY_OUT --feature-steps=gnss; exit $LASTEXITCODE` (checks run after the boot and before the scenario; dry run
   exit 0); or the smallest tool change: `verify-task.ps1` builds the release before a `ui-features` step and passes
   `--apk`. A plain `assembleRelease` there is not proven (the sweep passes `-PdystopoVersion` and a version code).
2. **Blocking: a filtered run can be green having run none of the task's steps.** Evidence: `--feature-steps` is never
   checked against `FEATURE_STEPS`; a misspelt name, a name that exists only on another branch (`gnss` is no step on
   `main`), or a second argument glued on by `-File` leaves `install-map` and `alive`, both green, `partOk` true. The
   judge's file carries `partOk` and a log path, not the list of steps run. Resolves it: `android-ui.py` exits 2 on a
   name outside the chosen half; `judge-input.md` lists the steps that ran; the judge's step 3 requires each named step
   present and green.
3. **Serious: the class the exceptions miss is the common one, a step added to an existing part.** T535 appends `gnss`
   to `FEATURES_SKY`; T531 puts `view-location` before `sky-water`. Run alone, a step never meets what the part leaves
   (an emulator at 6 to 9 GB, the release build in front), and nothing shows what it leaves for the next step (a moved
   fix, a replay, pinned settings, a chosen place). That is T296's "green alone, red in the order", one level down; the
   exception covers only a task that owns `sweep.ps1` or adds a part. Resolves it: a task that adds or moves a step runs
   it with its successor in the half (`--feature-steps=<own>,<next>`), or the record says plainly that order defects are
   left to the close and names who places them there (objection 5).
4. **Serious: "the judge can name the changed line that reaches it" is not a test applied the same way twice, and its
   default is MERGE.** A judge that cannot find the line, or does not look, merges. Read literally it also unblocks a red
   `check`, `privacy`, `guard`, `install-map` or `alive` whose line nobody names. In a narrow run almost every red is the
   task's own or one of these. Resolves it: keep `verifier.md`'s existing rule for a narrow run (a red is FIX unless
   `judge-input.md` shows the machine's cause, quoted, or the part reads `known-red` or `flaked`); count `install-map` and
   `alive` as the task's own; keep line-naming only for a part run wide under an exception; say that the coordinator may
   overrule a FIX with a reason in the merge entry (as it did for T530).
5. **Serious: the watch list has no reader.** No skill, tool or reference names one (no match for "watch list" outside
   the proposal); Close the wave, step 2, reads the sweep's summary, and a Haiku-class agent runs the sweep. A noted red
   that later matches `tools/sweep-known.json` reads green and is never opened. Resolves it: drop the hand-kept line and
   compute suspects at the close: for a red part, the wave's merge commits whose `sweep-parts.py --commit <merge>` answer
   holds that part; write that step into the `sweep` skill where a red is read, with who bisects and on which lane.
6. **Serious: two of the three reversal conditions cannot fire.** The second needs a regression a mapped part would have
   caught to reach a release, but the whole closing sweep gates the release and contains every mapped part. The first has
   no counter: nothing at the close records "reds caused by this wave's tasks" or the hours to place one. The third is
   measured by nobody once no verification runs the mapped set. Resolves it: write them as `- Prediction, check ...`
   lines the triage scan reads; the closing log entry gains two figures, reds traced to the wave's tasks and hours to cause.
7. **Serious: an exception part cannot ride with the task's own step.** `-Parts features -SweepParts a11y` exits 2
   ("-Mapped or -SweepParts with -Parts: the sweep runs its parts on its own emulator"); `-SweepParts <part> -Scenario
   <file>` is accepted but the scenario then has no emulator (the sweep stopped its own). So "adds `startup`" or "adds
   `upgrade`" is a second run. The proposal also leaves the choice of exception to memory, though `sweep-parts.py`
   already answers `launchPath` and `every`; a stored-format change has no flag. Resolves it: the template names the two
   runs (the second `-Skip check`), and the brief takes `startup` from the map's `launchPath`, not from recall.
8. **Serious: a task whose Done when names no step gets no device evidence at all.** The template passes `-Skip tour`,
   so with nothing to put in `-Parts` the device half is a boot and a stop. T535's own board entry names its step only
   as "name confirmed at paste". Resolves it: a device task without a named step, script or screen is refused at the
   brief (ADR 0084 already asks this at planning); say whether the tour stays for a change to the map screen.
9. **Minor: T530's evidence is mostly not this problem.** Its log entry: "The first four runs failed on the machine: a
   wrong AVD home and a wedged netsimd"; the fifth timed out at an old ceiling after 7 memory reboots. B still boots.
10. **Minor:** `sweep-parts.py --branch task/Tnn` fails in the main checkout ("ambiguous argument
    'origin/main...task/T535'"); the working form is `--branch origin/task/Tnn`.
11. **Minor:** ADR 0084's Decision 8 sends every task back to the single verifier when "a later sweep" shows a judge's
    miss. Say that a regression outside the steps the run recorded is not one.
12. **Minor:** the implementer's side is unstated (T535's met `sky-agree` and `peaks-online`): whole halves there keep the
    lane's hours. And verification sweeps fed `sweep-times.local.json` (T528); under B only closes do.

## Who lifts what

- `verify-task.ps1`'s refusals (exit 2: `-Parts` with `-SweepParts`, a part name such as `features-sky` in `-Parts`):
  only a tool change, through a task branch; the coordinator cannot patch it by hand (ADR 0026).
- A judge's FIX: the implementer's fix, or the coordinator's overrule in the merge entry (to be written, objection 4).
- A red closing sweep: a fix and the counted rerun, a `sweep-known.json` entry (the coordinator's alone), or the owner
  releasing over it. The hold on `main`: the coordinator, or the owner when its setter is gone. The memory guard's
  stop: nobody during a run; it is repeated. The usage gate: the owner only.

## The case against B, and the best alternative

Against B: it moves every order, memory and release-build defect to one sweep that is already the least reliable run on
the PC (in T535's partial sweep three of eight device parts were red or stopped with no task at fault), with N suspects
and no procedure. C does not answer this: its mid-wave sweep costs the same hours and lacks the same reader. The better
alternative is B made checkable: objections 1 to 6, each a few lines of tool or text.

Pre-mortem: a year on, every UI task has added a step to `features-sky` and none ran beside its neighbours. Each close
arrives with that part red or timed out and fifteen suspects; placing a cause means rebuilding and rerunning an
hour-long part per merge commit, so the coordinator files a finding and a `sweep-known.json` entry to publish. The known
list grows, the watch lines in the merge entries were never read, and a release ships a broken sky view behind a
known red. The line that should have caught it: "The watch list and one merge commit per task bound that search": a
bound with no reader, no procedure and no figure to trip the first reversal condition.

## Recommendation

Take B, amended by objections 1 to 8, and do not promote it before 1 and 2 are answered: they decide whether T535's
first run means anything. The direction is the owner's and is sound; the cost evidence for T535 holds; C is not worth
its sweep. Confidence: high (about 0.9) that 1 and 2 are real, from the code and the dry runs, though neither was run
on a device; moderate (about 0.7) that the successor-step rule is worth its minutes, since no close under B exists yet
to count order defects. Residual risks after the amendments: release-only faults (R8, the baseline profile) wait for
the close, and the close's own flakiness is untouched.
