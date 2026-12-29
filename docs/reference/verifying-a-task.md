---
verified: 2026-12-23
source: observed in T246 (tools/verify-task.ps1 run against its own branch on the second PC), T296 (a Checks file run on T289's merge commit), T401 (tools/sweep-parts.py on past merges, -Mapped -DryRun on T395's merge) and T474 (judge-input.md from T467's recorded run, -Checks with -Scenario on its own branch); idea 2026-11-08, cheaper verification
---

# Verifying a task with tools/verify-task.ps1

The verifier's mechanical half as one command (T246): the worktree, the base check, the privacy scan, `check`, the
emulator, the device tour, any `android-ui.py` parts, a scripted scenario, the stop and the guard's figures, and last
`judge-input.md`. Since ADR 0084 a runner agent (Haiku-class) starts it in the background, waits once on its exit and
reports the path of `judge-input.md`; a judge agent (Sonnet-class) reads that file and keeps what needs judgement:
every screenshot, the Done when, the crossing, the review of the diff and the verdict
(`.claude/skills/brief/verifier.md`; the single verifier, which also runs the report's live scenario on a kept
emulator, is the fallback). The measurement of what it saves is the wave's close (the `wave` skill).

**What a task's run covers** (ADR 0088): the whole `check` and the device steps its Done when names, each new step with its
neighbour in the half; not the parts its files map to. `-Mapped` below stays for the gate after a fix and for reading what
the closing sweep should watch. The device steps are `-Steps` (T560; below, The task's own steps). `-UiArgs` through
`-File` carries one token only (critic, 0088).

**`check` may be GitHub's run of the branch** (2026-12-23, wave 61). Every push runs the whole `check`, tool tests
included, on GitHub (`.github/workflows/ci.yml`): 14 minutes there for T584 (run 51488725849), against 66 minutes without
the tool tests on the PC beside other lanes. It counts when all of these hold, read by the coordinator or the judge:
1. The run's `headSha` is the head being merged, and its `build` and `image` jobs are green
   (`gh run list --branch task/Tnn --json databaseId,headSha,status,conclusion`).
2. The `test` tasks of every module the branch changes ran: their lines in `gh run view <id> --log` do not end in
   `FROM-CACHE` or `UP-TO-DATE` (T570 merged with a nine-minute test nobody saw, its results taken from a cache).
3. A branch that changes `.claude/` or a `.ps1` file also runs those tests on Windows: GitHub skips the hook tests.
The PC then runs only the device steps (`-Skip check`). A red run is read before it is run again.
A debug APK for them needs no build on the PC either: `bash tools/ci-apk.sh <commit> <out.apk>` (T607; `devtool-commands.md`, The debug APK from CI).

## Running it

From the main checkout (the script lives there once merged; it runs the branch's own `tools\android-emu.ps1`,
`android-check.py` and `gradlew` from the verify worktree), with the brief's machine facts:
```
powershell -ExecutionPolicy Bypass -File tools\verify-task.ps1 -Task T247 -WorktreeRoot C:\Users\<you>\Documents\src\dystopo-wt `
    -Avd dystopo35-T247v -AvdHome E:\dystopo-avd -EmuPort 5570 -Port 8694 -Out <scratchpad>\T247-verify `
    -JavaHome "C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot" -Cache C:\Users\<you>\Documents\src\dystopo\cache
```
- `-WorktreeRoot` gets `<Task>-verify` (`git worktree add --detach`, at `origin/task/<Task>`). Default: the main
  checkout's sibling `<name>-wt`. A clean one left from an earlier run is moved to the branch's tip instead. An
  empty folder of that name is used as it is: after T246's run `git worktree remove` and the long-path delete
  emptied it, but a process started during the run (likely the shared adb server) still held it as its directory.
- `-Avd`, `-AvdHome`, `-EmuPort`, `-Port`: the emulator of the brief; `-PrivateLimitGB` the guard's backstop when the
  brief gives one, for the boot and as the sweep's `-EmuLimitGB` (else scaled to the PC's RAM; T492); `-Owner` the
  lock's owner (default `<Task>-verify`); `-Server` the app's server for the boot and the tour (default `none`; never the coordinator's 8765, which the script refuses).
- `-JavaHome`, `-Cache`: `JAVA_HOME` and `DYSTOPO_CACHE` for every program it runs (defaults: the environment, then
  the JDK paths of `machines.md` and the main checkout's `cache`). `GRADLE_OPTS` gains `-Dorg.gradle.daemon=false`,
  and (T375) `-Dorg.gradle.jvmargs=-Xmx5g` and `-Dkotlin.compiler.execution.strategy=in-process` unless the caller set
  them (the Kotlin daemon ran out of memory in `check` with two builds on the PC, wave 48).
- `-SlotWaitMinutes` (60; T375): how long the boot, and a sweep's boots, wait for a free emulator slot at the cap
  (`android-emu.ps1 -WaitForSlot`, `android-emulator.md`, The emulator cap).
- `-Parts routes,search` runs `android-ui.py <part> --serial --port --out` after the tour; `-UiArgs` adds arguments
  (the release parts need `--apk`, `release-realism.md`).
- `-Steps sky-names,sky-water` (T560) runs those steps of `android-ui.py features` on a release APK this run builds
  (below, The task's own steps); `-UiArgs` goes to them too (`--server=<url>` for a step of the routes half that needs one).
- `-ReportFile <file>`: the implementer's report as text, scanned with the commit messages.
- `-Out`: where everything goes (default `<worktree>\out\verify`, deleted with the worktree; give the scratchpad). While
  the worktree is not there yet, the files of an `-Out` inside it wait in `%TEMP%\dystopo-verify-<Task>-<id>` and move once
  `git worktree add` passed (T560: it refuses a folder that holds files); a run that fails before that leaves them there and
  prints the path.
- `-SweepThrough <part>` (T296): the sweep from its first part through `<part>`, in sweep order (below, The sweep
  through a part); `-SweepArgs "<args>"` adds `tools\sweep.ps1` arguments (one string, split on spaces: `-BasePort`,
  `-DataDir`, `-Prev`), `-SweepCeilingMinutes` (300) is the whole sweep's ceiling.
- `-Checks <file>` (T296): a Checks file, each check a step `chk-<name>` (below, A Checks file).
- `-Scenario <file>` (T474): a `.py` (run by `python -I`) or `.ps1` (by `powershell -File`) the brief names, run in the
  verify worktree after the checks and before the stop, so on this run's emulator when it booted; `-ScenarioTimeout`
  (1800 s) its ceiling. Its environment: `VERIFY_SERIAL` and `VERIFY_PORT` (only when this run booted: a run with no
  boot, or a sweep that boots and stops its own emulator, has none), `VERIFY_OUT` (`<Out>\scenario`, for its PNGs,
  which join the screenshots), `VERIFY_WT`, `VERIFY_TASK`. For a step of `tools/areas-part.py` the file is
  `tools\areas-scenario.ps1` (T621), with `AREAS_STEPS` set in the calling shell. Its output is quoted in `judge-input.md`; a non-zero exit
  fails the step.
- `-Mapped` and `-SweepParts <parts>` (T401): the sweep parts the branch's files reach, by `tools/sweep-parts.py`,
  beside the brief's named parts, run by `tools\sweep.ps1 -Only` on the brief's emulator (below, The parts a change
  reaches); either alone works, and neither goes with `-SweepThrough` or `-Parts`.
- `-Commit <sha>` (T296): verify that commit instead of `origin/task/<Task>` (a merged task's merge commit, to try a
  Checks file); `base` then only notes how far `main` has moved on, and `privacy` scans no commit messages.
- `-DryRun` prints every command and runs nothing (exit 1 when a step cannot run as given); `-Skip a,b` and `-Only a,b` choose steps
  (`judge-input` runs under any `-Only`; `-Only judge-input` alone rewrites `judge-input.md` from the summary already in
  `-Out`, a recorded run's folder, and runs nothing else); `-Continue` runs on past
  a failure; `-AllowBehind` goes on when `origin/main` moved; `-KeepEmulator` leaves the emulator running.

Exit 0 when every step that ran passed, 1 when one failed, 2 for bad arguments. A run takes as long as `check` (minutes
on a fresh worktree) plus the boot and the tour (about ten minutes); run it in the background and poll its log, or in
the foreground with a ceiling over 40 minutes.

## The steps

| Step | What | Fails when |
|---|---|---|
| `fetch` | `git fetch --prune origin` in the main checkout; the branch's head SHA | no `origin/task/<Task>` |
| `worktree` | the detached worktree (or the existing one moved to the tip) | the folder is not a worktree, or has changes |
| `step-names` | (T560, `-Steps`) each name against `FEATURE_STEPS` of the branch's own `tools/android-ui.py` | a name that is no step there; the list unreadable |
| `base` | `merge-base origin/main origin/task/<Task>`; commits on `main` since | `main` moved (`-AllowBehind` passes) |
| `privacy` | `git log origin/main..origin/task/<Task> --format=%B` (and `-ReportFile`) through `PrivacyCheck.java scan` | any hit |
| `data` | `local.properties` and the Rainier packs copied from the main checkout (never linked) | a source missing |
| `check` | `gradlew check --no-daemon`; counts from every `TEST-*.xml` under `*/build/test-results`, per module | exit not 0 |
| `map` | (T401, `-Mapped` or `-SweepParts`) the set to run: the map's answer and the brief's parts, startup's decision | a `-SweepParts` name not in `-ListParts`, the tool's error |
| `slot` | the console port's shape and owner; the emulators adb lists against the cap as a note (two slots wanted for a sweep through `bothunits`), with no wait (T375: the boot waits); `skipped`, "no emulator wanted", with `stop` and `guard`, when neither `boot` nor a sweep with a device part runs | a port another AVD holds |
| `boot` | `android-emu.ps1 -Build -WaitForSlot <SlotWaitMinutes>` with the brief's AVD and ports, from the worktree: at the cap it waits for a slot, the oldest waiter first | exit not 0 (its last lines named; the cap's refusal after the wait among them) |
| `tour` | `android-check.py --views-file tools/android-tour.txt --server <Server>` into `tour\` | the tour's `ok` false (failed views listed) |
| `ui-<part>` | each `-Parts` entry | the part's `ok` false |
| `release-apk` | (T560, `-Steps`) `gradlew :androidApp:assembleRelease --no-daemon` with the sweep's version properties | exit not 0; no APK for the emulator's ABI (nor a universal one) |
| `steps` | (T560, `-Steps`) `android-ui.py features --feature-steps <names> --apk <that APK>` into `ui\steps\` | exit not 0; no readable result; a named step, `install-map` or `alive` that did not run; any red step; a named step that was skipped; an APK of another head |
| `sweep` | `tools\sweep.ps1` through `-SweepThrough`'s part into the worktree's `outerify-sweep` (its `summary.json`, `steps.tsv`, sheet) | exit not 0 or the summary's `ok` false (failed parts named; T481: exit 1 a product red, 3 tool reds alone, and a part read `known-red` or `flaked` is not failed), a part not in `-ListParts`, a `sweep.ps1` without `-ListParts` |
| `startup` | (T401) the sweep's `startup.json` against the branch's `tools/launch-budget.json`, when startup ran alone; `skipped` with "startup not in the set" or "startup not judged: PC busy (...)" | a median over its ceiling or an undeclared StrictMode kind (runs after a red sweep too) |
| `chk-<name>` | each check of `-Checks`, in the file's order | its exit code, test count or value not as expected |
| `scenario` | (T474, `-Scenario`) the brief's script, its output in `logs\scenario.*.log` | its exit code not 0 |
| `stop` | `android-emu.ps1 -Stop -Delete`, then `adb devices` must not list the serial | either |
| `guard` | the guard log's lowest free RAM, lowest commit headroom (T492) and peak private bytes since the boot; `stop.log` lines naming this emulator | a `stop.log` line |
| `judge-input` | (T474) `<Out>\judge-input.md` from the summary just written (below, The judge's input); runs after a failure too | the summary unreadable |

The run stops at the first failed step and names it; `stop` and `guard` still run when `boot` ran, so no emulator is
left behind, and `judge-input` runs last whatever failed. Each program's wait has a ceiling (`check` 4200 s, above the tool tests' 3600 s ceiling in `tools/run-tool-tests.py`, `boot` 1500 plus the slot wait, `tour` 1500, a part
900, `release-apk` 2400, `steps` 900 and 900 more per name, `stop` 300, the sweep `-SweepCeilingMinutes` plus a slot wait per emulator and one for a reboot; each command in
the summary carries its `ceilingS`); at it the program's process tree is killed by its PID, as `tools\sweep.ps1` does,
and the step fails saying so.

**When `main` moved** the run stops at `base` before the expensive steps. Nobody rebases a pushed branch: the harness
refuses every force push (`--force-with-lease` included; T246 and two proposal agents saw it on 2026-11-09), so a
rewritten branch cannot be pushed. A verifier reruns the same command with `-AllowBehind` and reports "behind by N";
the coordinator's `--no-ff` merge integrates `main`. Only when that merge would conflict does the implementer bring
the branch up to date, by `git merge origin/main` in its own worktree and a plain push.

**The task's own steps** (T560; ADR 0088). `-Skip tour -Steps <own>,<neighbour>` (the tour stays for a change to the map
screen) is the device half of a task's verification. The names are read from the branch's `tools/android-ui.py`, never
kept in the script, and an unknown one stops the run at `step-names`, before `check`. The release build starts after
`check` and the boot's debug build have ended, so one Gradle run is in the worktree at a time, with the version name and
code `tools\sweep.ps1` gives its own release build (`<git describe>-sweep`, the commit count). It carries the debug key: a worktree holds
no release key, and `install-map` uninstalls first, so nothing needs the published one. The part always runs `install-map`
first and `alive` last. A named step that reports `skipped` is red with its reason: `sync` needs `-UiArgs --server=<url>`.
With `-Skip release-apk` the APK already there must carry this head's version. The step's `named`, `ran` (each step's
`name`, `ok`, `seconds`, `error`, `skipped`) and `missing` are in the
summary, and `judge-input.md` lists them under "The task's own steps". `-Steps` goes with `-Parts` (but not `-Parts features`,
which runs them all), `-Checks` and `-Scenario`; with `-SweepThrough`, `-Mapped` or `-SweepParts` it exits 2: the sweep runs
on its own emulator, so a wider run is a second one, with `-Skip check` and another `-Out`. `android-ui.py features
--feature-steps` by hand exits 2 on a name outside its `--features-half`, naming it.

**The sweep through a part** (T296; idea 2026-11-14: `startup` and `a11y` were green alone and red at their first
full sweep, on state the earlier parts left and on the clock). The order comes from the branch's own
`tools\sweep.ps1 -ListParts` (T292), never from this script: every part up to and including the named one runs, every
later part is in `-Skip`, and so is the sweep's own `check` (the `check` step is that one). `-NoBothUnits` is passed
unless the part is `bothunits`, so one verifier takes one emulator slot; `boot`, `tour` and `stop` are skipped (the
sweep boots, tours and stops its own emulator on the brief's `-Avd`, `-EmuPort`, `-Port` and `-AvdHome`) and `guard`
reads the guard log from the sweep's start. T292's retry can run a part twice inside it; the summary's `retried` is
copied into the step. T528: each part's ceiling inside it follows the record of this PC's earlier runs (the `sweep` skill;
`-ListParts` gives `ceilingS` and `source`), and its parts that pass on their first run add their counted times to the
main checkout's `sweep-times.local.json` as a closing sweep's do; `-SweepCeilingMinutes` stays the whole sweep's outer
backstop. A dry run prints the parts it would run and skip. Assumed shape of `-ListParts` (until T292
merged): a JSON list of names, or of objects with `name` and `device`, or an object with that list under `parts`;
without `device` flags a range needs an emulator when it holds `device-boot`. A `sweep.ps1` without the switch is
refused before it runs: it took `-ListParts` for nothing and began a sweep.

**The parts a change reaches** (T401; idea 2026-11-14 in its smaller shape: T360 was verified one part short of
`two-maps`, the part that reads its column, and T392's launch change broke `update`, the last part). `tools/sweep-parts.py`
reads the map `tools/sweep-parts.json` and answers, for a set of changed files, the default sweep parts that read them:
```
python -I tools/sweep-parts.py --branch task/T401          # origin/main...<branch>, or origin/<branch> with no local one (T560); --range A...B, --commit <sha>, --diff <file|->, or files named
python -I tools/sweep-parts.py --commit <fix> --red update --rerun-of out\sweep-<date>   # the gate after a fix
python -I tools/sweep-parts.py --judge-startup out\verify-sweep\startup.json             # exit 1 on a stage over its ceiling
python -I tools/sweep-parts.py --check-map                 # the map against sweep.ps1 -ListParts
python -I tools/sweep-parts.py --unnamed                   # tracked files no rule names
```
- **The grain:** a package of the app (`app/viewshed/`, `app/online/`) and of `shared` is one rule, since a package is
  one feature and the parts exercise features; files are named one by one where a package's files reach different
  parts: the app's root package (the map screen, the loopback server, each debug route file by the tools that call it)
  and the launch path. The tools are named file by file (a tool is one part's, or a known few). A rule's parts are names
  or groups: `@device`, `@debug`, `@release`, `@jvm`, `@all` from the parts' flags, and the map's own (`@launch`: the
  parts that read what a deferred launch stage starts; `@serve`, `@standalone`, `@devtool`), each with its reason.
- **Matching:** the most specific pattern wins (no wildcard beats any glob, then more literal characters, then the
  earlier rule). **Fail closed:** a file no rule names answers every part, and so does a rule marked `every` (the
  build files, `geo/`, `tools/sweep.ps1` and `sweep-summary.py`, whose hunks are not read). Docs, `.claude/`, CI and
  unit tests answer no part: `check` reads them, and `check` is never in an answer, since every verifier runs it and the
  gate always adds it. Opt-in parts (`matrix`, the phone parts) are reported under `optIn`, never run by default; a
  device part implies `device-boot`, which the sweep runs first whenever one is selected.
- **The answer:** `parts` in sweep order, `every`, `everyDevice`, `unmapped`, `launchPath` (a file marked `launch`, or an
  unmapped one), `startup`, `optIn`, and `byFile` (each file's rule). `--check-map` (and `tools/test_sweep_parts.py`)
  fails when the map's copy of the parts differs from `-ListParts` (name, order, device, build, default) or a part is
  named by no rule; a new part therefore needs its rules in the same change.
- **The verifier's sweep:** `-Mapped` computes the set from the branch's own tool and map (`origin/main...` the branch,
  or `-Commit`'s own files) and adds `-SweepParts`. When the answer is every device part, only the brief's parts run and
  the note says the closing sweep's gate covers the rest. When the launch path changed, `startup` joins the set; it runs
  only when the PC is alone (ADR 0070: no emulator but the run's own and bothunits' second, no Gradle build's client
  process, `GradleWrapperMain`), and is judged after the sweep only if the PC is still alone, else the note reads
  "startup not judged: PC busy (...)". An empty set (a docs-only change) runs no sweep and wants no emulator.
- **The gate after a fix** (ADR 0024's amendment of 2026-11-29): `--red <the red parts>` gives `gate.parts` (the fix's
  answer, the red parts and `check`), `gate.command` (`sweep.ps1 -Only ... -RerunOf <folder>`) and `wholeSweep`, true
  when the fix's set is every device part. T481 (its amendment of 2026-12-11): a sweep that exits 3 (tool reds alone,
  `summary.json` `toolRed`) needs no fix: the counted rerun is `-Only <the toolRed parts> -RerunOf <folder>`; known-red
  and flaked parts are green and are not rerun.

**A Checks file** (T296) holds the Done-when items a script can judge, so the agent keeps only what needs an eye:
```
{"checks": [
  {"name": "route-diff-tests", "run": ["python", "-I", "-m", "unittest", "discover", "-s", "tools", "-p", "test_route_diff.py"], "tests": 7},
  {"name": "summary-script", "run": ["python", "-I", "tools/test_sweep_summary.py"], "exit": 0},
  {"name": "list-lines", "run": ["python", "-I", "-c", "print('{\"lines\": 24}')"], "path": "lines", "equals": 24},
  {"name": "sheet-none-failed", "file": "{main}/out/sweep-20261115-2123/summary.json", "path": "routeSheet.failed", "equals": 0}
]}
```
(a bare list works too, and T401's shorthand `{"commands": [["python", "-I", "tools/test_x.py"], ...]}`, each command
a check `cmd-<n>` that must exit 0). Keys: `name` (lower-case, digits, dashes; the step is `chk-<name>`), `about` (a note copied
into the step), `run` (a command as a list, run in the verify worktree; `timeout` seconds, 600), `exit` (expected
exit code, default 0 whenever `run` is given), `tests` or `minTests` (the last `Ran N tests` in the output, unittest's
line; `testsPattern` a regex with one group for another runner), `path` and `equals` (a dotted path into JSON, numbers
indexing a list as in `views.0.ok`; read from `file`, or from the command's stdout without one). `{wt}`, `{main}` and
`{out}` in `run` and `file` become the verify worktree, the main checkout and `-Out`. An unknown key, a missing
`equals` or a duplicate name exits 2 before anything runs. A test count guards against a file that `unittest
discover` reads as zero tests (a script that asserts at import, such as T289's `test_sweep_summary.py`, passes
discover with "Ran 0 tests": give it as a script with `exit`). A task whose Done when is wholly in its Checks block
gets a Haiku-class verifier that runs this script and reports the summary (the `wave` skill, Verify).
T296's own run, on T289's merge commit with its Done-when's machine-readable items (the two test files run by
discover, the summary test as a script, the list's 24 lines, the closing sweep's route counts) and `-Skip
check,boot,tour,stop,guard`: `RESULT: ok (11 steps ok)` in about 25 s, `slot`, `stop` and `guard` skipped, "no
emulator wanted".

**The emulator for the scenario** (the single verifier's way; under ADR 0084 a scripted scenario is `-Scenario`, and a
judge never sees a kept emulator: `.claude/hooks/emulator-stop.js` stops the runner's when the runner ends). With `-KeepEmulator` the `stop` step is `kept` and its note gives the stop command;
run the report's scenario on that emulator, then `-Only stop,guard` with the same arguments: the summary keeps the
earlier steps (each marked `from`) and adds the stop and the guard's figures for the last day.

## The summary

`<Out>\verify-summary.txt` is for reading in one go:
```
verify T246 at 25b41241... (origin/task/T246), worktree ...\dystopo-wt\T246-verify
RESULT: FAILED at step tour
check      ok         333.3 s  4883 tests, 0 failures, 0 errors, 0 skipped in 839 files
slot       ok           2.3 s  0 of 2 slots taken by others
boot       ok         187.3 s  emulator-5570 booted, the branch's debug APK installed, server none
tour       failed     674.7 s  tour not ok (exit 1): 10/10 views ok; sheet ...	our	our-sheet.png; failed steps: cards
stop       ok           3.4 s  emulator-5570 stopped and dystopo35-T246 deleted; adb devices no longer lists it
guard      ok           0.1 s  lowest free 87.2 GB, peak private 5.1 GB, 0 stop.log lines
screenshots: 40 (look at each; the sheet first): ...	our	our-cards-sheet.png, ...	our	our-sheet.png
```
(T246's own run, a tools-only branch: the tour's cards step failed at font scale 2.0 in landscape on the app as it
was on `main`, which the summary names; the whole run took about 20 minutes on the second PC.)
`<Out>\verify-summary.json` has `task`, `branch`, `head`, `worktree`, `ok`, `failedStep`, `seconds`, `screenshots`
(every PNG of the tour and the parts), `commands` (each step's command lines) and `steps`, one object per step with
`name`, `status` (`ok`, `failed`, `not run`, `skipped`, `kept`), `ok`, `seconds`, `note` or `error`, and its figures:
`check` has `tests`, `failures`, `errors`, `skipped`, `testFiles`, `modules`; `base` `mainMovedBy`, `branchCommits`;
`privacy` the scanner's hit counts and `localFile`; `slot` `others`, `cap`, `need`, `waitForSlotMinutes`; `boot` `buildSeconds`;
`tour` `viewsOk`, `viewsTotal`, `tourOk`, `glyphsOk`, `backgroundOk`, `directOk`, `cardsOk`, `failedViews`, `sheet`;
`ui-<part>` `partOk`; `release-apk` `apk`, `version`, `versionCode`; `steps` `named`, `ran`, `missing`, `partOk`; `sweep` `through`, `run`, `skippedParts`, `emulators`, `sweepOk`, `failed`, `ran`, `summary`;
`chk-<name>` `exitCode`, `tests`, `path`, `value`, `expected`; `map` `brief`, `computed`, `run`, `emulators`, `every`,
`everyDevice`, `unmapped`, `launchPath`, `startup`, `busy`; `startup` `judged`, `red`, `stages`, `over`, `closest`; `guard` `lowestFreeGB`, `peakPrivateGB`, `stops`, `log`. Every program's output is in
`<Out>\logs\<step>.out.log` and `.err.log`.

The guard writes a line per new GB of private bytes, so the lowest free RAM is the lowest at those moments, not a
continuous minimum. Without `devtool.local.json` the scanner knows no private terms (`localFile` false, said in the
note): the agent reads the text itself (verifier step 7).

## The judge's input

`<Out>\judge-input.md` is the one file the runner reports and the judge reads first. It is written from
`verify-summary.json` and the files beside it, so `-Only judge-input -Out <folder>` gives the same from a recorded run:
the RESULT line; the summary's text verbatim; each step's verdict with its figures (every key of the step but the
name, status, seconds, note and error, as compact JSON); the first red step's error and the last 40 lines of its
`logs\<step>.out.log` and `.err.log`; with `-Steps`, each step that ran with its result, and each named one that did not
(T560); when a sweep ran, each part of its `summary.json` (ok or red, its seconds, its
red steps, a red part's note) with the fields `kind`, `known` and `flaked` copied as they are when the part carries
them (T481's, `tools/sweep-summary.py`: `kind` product or tool on a red part, `known` the matched entry of
`tools/sweep-known.json` with its finding, `until` and the figure measured on a known-red part, `flaked` the timing rule,
the views and their ratios on a flaked one), and the sweep's `retried` (T486: a verification's sweep gets no `-Prev`, so
its summary has no `durations` and no `WARN duration:` lines; those are the closing sweep's, the `sweep` skill, Output); the scenario's output (300 lines of stdout, 60 of stderr); every PNG (the summary's
screenshots and any under `-Out` and the sweep's folder, sheets first) and every JSON file there.

## Its test

`python -I tools/test_verify_task.py` (or the discover line below) runs the script with `-Fixture <dir>`, which runs no program: exit codes come
from `codes.json`, git and adb answers from `answers.json`, the worktree is `<dir>\wt` and the lock folder
`<dir>\lock`. It checks the summary's shape for a clean run, a failed boot (the stop and the guard still run), the
first failure kept under `-Continue`, `main` moved, a held and an odd console port, a `stop.log` line, a privacy hit,
`-Skip`, a dry run on the real checkout and a bad argument; T296's: `-SweepThrough`'s command line from a `-ListParts`
fixture (the later parts and the sweep's check skipped, `-NoBothUnits` unless `bothunits`, two slots for it, no slot
for a range with no device part, a list of plain names, a part not listed, a red sweep, the dry run's part list, the
real checkout's dry run), a Checks file's three kinds passing and failing by name, a bad Checks file, a task with no
emulator reading `skipped`, and `-Commit`; T375's: the boot's `-WaitForSlot` and its grown ceiling, the sweep's flag and
ceiling, and other emulators at the cap as the slot step's note; T401's: `-Mapped` on the tour tool's files runs
`-Only device-tour`, the brief's parts beside the map, every device part running the brief's alone, an unmapped file,
a launch-path change judged alone (green, and red on a stage over its ceiling), busy before and after the sweep, a
docs-only change with no sweep and no emulator, bad `-SweepParts` and combinations, and `-DryRun` on T395's merge; T474's:
`judge-input.md` after every run (RESULT, the summary, figures, PNGs sheets first), a failed step's log tails, `-Scenario`
after the checks and before the stop (with an emulator and without, `.py` and `.ps1`), a red scenario, a missing or
wrong-kind file, and `-Only judge-input` on T467's recorded summary with a sweep part carrying `kind`, `known` and
`flaked`; T560's: `-Steps` with good names, an unknown one, a named step missing from the result, a red one, no readable
result, no APK, the refused combinations, and the default `-Out` on a fresh worktree (real git in a throwaway repository). In
fixture mode the step names are read from this checkout's `android-ui.py`, and two read-only Python calls still run: `sweep-parts.py` on `answers.json`'s `changedFiles`, and its startup
judge on the fixture's `startup.json`; `busy` and `busyAfter` stand for the PC's other emulators and builds. It is a
unittest module: `python -I -m unittest discover -s tools -p test_verify_task.py`. The map's own test:
`python -I tools/test_sweep_parts.py`.
