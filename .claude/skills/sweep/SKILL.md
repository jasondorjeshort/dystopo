---
name: sweep
description: Run the post-wave sweep (tools/sweep.ps1) through an agent and read its summary. Use after the last merge of a wave, before publishing a release, when asked for a sweep, or when the nightly sweep failed.
---

# Post-wave sweep

Moved from `CLAUDE.md` (Coordinating a wave, Post-wave sweeps) in T84. The coordinator launches the
sweep; it never runs it itself (ADR 0026): a Haiku-class agent runs it when only the JSON summary is
needed, a Sonnet-class agent when a part fails or a sheet must be viewed.

## The command

Before the closing sweep starts, the coordinator sets the hold on `main` and clears it once the summary is
read, after any counted rerun, or keeps it through the release that follows (`wave` skill, A hold on main;
`tools/push-verified.sh` refuses a push of `main` while it stands). A nightly or a task's sweep sets none.

After the last merge of a wave: one command, `powershell -ExecutionPolicy Bypass -File tools\sweep.ps1`
(T71; `-NoDevice` without an emulator, `-Skip`/`-Only <parts>`; `-Out` a folder relative to the checkout,
`out\sweep-<date>` by default, T154: an absolute path or one outside the checkout is refused).

It runs `./gradlew check`, `:server:installDist`, `python -I tools/notices.py --check` (regenerate
`NOTICES.md` when a wave added dependencies or data sources), `tour --zooms 9,12` over the public
areas, the demo tour (`tools/demo-tour.txt`) against `demo-server.py` and against `devtool serve` (the
Android stand-in), one live view per elevation source through `serve --live` (`|src=pack`,
`live-3dep`, `live-swissalti`, `live-kartverket`, `live-bev`, `live-linz`, `live-copernicus`, plus a
British Columbia view where 3DEP outranks HRDEM), `sync-sim` with skew, crash-restarts and paging,
then on a fresh emulator (`-Avd`, default `dystopo35-sweep-<date>`, deleted afterwards unless
`-KeepEmulator`; `-EmuPort` 5640, `-Port` 8990, `-AvdHome`) `android-emu.ps1 -Build`, the device tour
twice (T105: the debug build's server is the sweep's own `serve --live` on `-BasePort`+2, or none with
`-DeviceServer direct`, never the build's default 8765; the first view waits for a quiet device by its
load), the routing and search tours (T81, debug build), `android-probe.py`, `bothunits` (T139: the
scale bar's Both units carried between the debug build on the sweep's emulator and a second one on
`-MatrixEmuPort` through a standalone peer on `-BasePort`+3, about two minutes; a skip with its reason
when the second emulator does not start; T147: in every sweep with a device, `-NoBothUnits` leaves it
out: the default lives in the script, so every caller of it gets the same sweep), the release build (once per
sweep, with `-PdystopoVersion=<describe>-sweep -PdystopoVersionCode=<commit count>` so it installs over
the published release), `android-release.ps1 -Port`, `apk-strings` (the release APK's strings through
`PrivacyCheck`; also with `-NoDevice`), and `first-run` (T79: the release build from a fresh install
with no pack and no assets, driven only by taps through `tools/android-firstrun.py` against the sweep's
own standalone server at the host's LAN IPv4: Settings › Sources, Test shows the catalog count,
"Download the map around me" at a mock fix at Rainier renders contours, then a second fresh install
imports the Rainier pair through the file picker; per-step ok and the screenshots under `first-run` in
`summary.json` and on the sheet; T105: the `--direct` run's steps, timings per place and screenshots too,
under `first-run.direct` and its own section of the sheet), then T81's release realism parts through `tools/android-ui.py`
(`docs/reference/release-realism.md`; T105: every one installs the sweep's own copies of the release
APKs in `apk\`): `features` (T288: its last step `drive` opens Settings > Navigation and tracking at Plan drives for and
its help, then plans one drive under each value on the `montblanc` pack, Les Houches to Chamonix, where the card's fuel
line shows; the pair is the checkout's `out\montblanc-*.pmtiles` (in a worktree copied there from `-DataDir`, T299); without it the step
drives on `rainier` and reports `fuelLine: absent`), `features-sky` (T353: the same tool's steps from `horizon` on, the
sky views and Flight tracking, after its own install of the map; the part was split from `features` when it passed its
ceiling), `recenter` (T105), `diagnostics` (T154: the Diagnostics row by taps,
T143's checks), `permissions`, `upgrade` (from `-PrevRelease`,
default the latest published release, its APK for the emulator's ABI downloaded with `gh`),
`background`, `network` and `update` (T83: the in-app update by taps against a mock releases API on
`-BasePort`+7, from the previous release's universal APK to this build to a second build of the same
commit with versionCode +1 made in the part); with `-Matrix` also `matrix` (font scale 2.0 and dark mode
on the sweep's emulator, then a fresh emulator per `-MatrixDevices` entry, default the minimum API 26
phone and an API 35 tablet in German, on `-MatrixEmuPort` (EmuPort+2) upwards, each deleted afterwards;
slow, so not in every sweep).

`-Known` (empty by default since T91 fixed `overlap:search/Settings`) lists filed defects those parts
report without failing; drop an entry when its fix lands. Its servers use `-BasePort` (8980) to +7 and are
stopped by PID; it refuses 8765, 8686, 8687 and console 5554. The `check` part retries once after
`:androidApp:clean` with `--no-build-cache` when a unit-test compile reports "Unresolved reference" (the
stale build state of finding `docs/findings/2026-10-14-debug-test-compile-loses-internal-after-cache-hit.md`)
and says so on its `steps.tsv` line.

T268: `startup` (debug build, after `bothunits`, before the release phase) runs `tools/android-startup.py --warmup 1 --launches 9` (cold; T306: the warm-up left out of the medians) over a seeded store (52 synthetic Rainier tracks through `POST /tracks/import` and the Rainier packs, seeded after the part's reboot check) and compares each `GET /debug/launch` stage's median, the first frame's and the map drawn's with `tools/launch-budget.json`: red on a median over its ceiling or a StrictMode kind a stage's declared work does not allow; the table is `summary.json` `parts.startup.table`. `android-startup.py --set-budget <eight or more -Only startup reports> --budget tools/launch-budget.json` sets the ceilings (never lower than they were; `docs/reference/android-emulator.md`); lower one by hand when an improvement lands, never raise one without a line in the log. <!-- end T268 -->

T191 (finding `docs/findings/2026-10-31-sweep-hung-when-the-paging-file-ran-out.md`, a 9.5 h hang): every part
has a ceiling, 900 s by default (`-PartTimeout`), with `device-tour` 1200 s a run, `device-boot` 1500, `update` 1500,
`check` 2400 and `matrix` 2400 built in (the release build has 1800 s of its own) and `-PartTimeouts part=seconds`
overriding any (T375: every boot passes `-WaitForSlot`, 60 min by default, and the parts that boot grow by that wait); at the ceiling the running program's process
tree is killed by its PID, the part's `steps.tsv` line reads `timeout` and names the PIDs, and the sweep goes on
(`-InjectHang <part>` replaces a part with a sleeping process tree to test this). Before `device-boot` and the
`bothunits` boot it waits up to 50 s for the console ports to be free and fails the part naming the holder. The
Python device tools bound every subprocess wait (`android_debug.run_bounded`), and a step that cannot start a
process (WinError 1455, the paging file full) fails at once with `hostOutOfMemory`.

T233, under T231's emulator guard: the sweep's boots pass `-EmuLimitGB` (12) to the guard, and before each device part,
each device tour run and first-run's `--direct` run its own emulator is stopped, left 60 s and booted again when the
qemu private bytes read from its lock pass `-EmuRebootGB` (6) or it is gone; each part's `steps.tsv` line gives its
private bytes at the start, peak and end and any reboot (`device\emu-private.tsv`, `device\emu-reboots.log`), and a part
that loses its emulator is killed 20 s later and reads `guard-stop` (with the guard's line) or `emulator-gone`; an
empty report or an error outside the parts no longer keeps the summary and the sheet from being written.

T273: a reboot's line in `device\emu-reboots.log` ends with `android-emu.ps1`'s wait for the guest's storage (the package manager and a writable `/sdcard`, so the next part's install finds it ready); the sweep reboots rather than loading a snapshot (a load leaves the emulator 0.3 to 0.8 GB over a reboot's level and undoes the guest's disk; finding `docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md`).

T270: `a11y` (debug build, after `startup`) runs `tools/android-a11y.py` at font scales 1.0 and 2.0 over about 21 screens (the map with each card up, the pickers, the recording panel, Tracks and routes, Offline maps, Settings and its pages, share, the first-run card) and lists each screen's clickable nodes under 48 dp of touch area (Compose's own, from `GET /semantics`), unlabelled, duplicate or overlapping, text outside its bounds, contrast under 4.5:1 and the map's controls left under a screen; red only on a finding `tools/a11y-baseline.json` does not list (`parts.a11y.new`); view `a11y/a11y-sheet.png` (on the sheet too). A fix strikes its baseline line; a new line needs its reason in the log. T319: a finding matches the line of its screen, kind and label wherever it sits when that label is alone on its screen on both sides, so a card that grows a row no longer turns the accepted lines under it new; a pair past the place tolerances is listed in `baseline.moved` (with `wasDp`) and is never red; twins pair nearest first and unlabelled lines (`-`) by place only; a new label or a changed kind is still new. To read a saved run against another baseline with no device: `python -I tools/android-a11y.py --replay <sweep folder>/a11y.json --baseline <file>` (`counts.new`, `counts.moved`; exit 1 on anything new). <!-- end T270 -->

T339: `two-maps` (debug build, after `a11y`, the last debug part) installs the two-maps fixture (two overlapping Rainier maps; `-DataDir`'s `two-maps\` copied when it holds the same recipe, else built once into `out\two-maps\`), reads what the phone says at four places with the network off and on, writes `two-maps\table.json` (eight rows) and puts the phone back; red only on a row it could not read or a failed restore, plus the assertions the fixing tasks add (`docs/reference/release-realism.md`, The two-maps table).

T292, the retry: a device part whose first run failed for the machine's sake (the `emulator-gone` or `guard-stop`
outcome, or a device-class line: device offline, device not found, an adb or `/sdcard` "Permission denied", the guest's
storage not ready; the list is `DEVICE_LINES` in `tools/sweep-summary.py`) is run once more after a reboot, with a fresh
ceiling; a golden, test, assertion, budget or timeout failure never is. Both runs are in `steps.tsv`, the first run's text
files in `retry\<part>\`; `summary.json` has `retried` (part, reason, the line and its file, the first run's exit) and
`reruns` (per part, whatever the cause), and the sheet marks a part that passed on its retry `ok on retry` in amber.
**Reading a red part:** a part retried and still red is red like any other (read its two lines); one that passed on retry
is green and is a flake to name in the log entry. A `-Only` rerun into a second folder passes `-RerunOf <the first
folder>` so its `reruns` counts it. `-ListParts` prints the parts in run order as JSON (the shape is in the script's
header); `-DiffArgs '<words>'` passes extra arguments to `sweep-diff.py`.

From a task worktree the release-key parts (`diagnostics`, `upgrade`, `update`) run as they do in the main
checkout with nothing copied (T293): the worktree builds without the key, and the sweep re-signs its APK copies
(and the `update` part's second build) through `tools\sign-release.ps1`, which reads the main checkout's key
where it lives and prints only the certificate's SHA-256 (`apk\apks.json` `signedBy`). Never copy the key's
files into a worktree (`release-realism.md`).

## Output

`out\sweep-<date>\summary.json` (per part ok, seconds and the numbers the log entry quotes; paste it
into the log; T154: each device tour run lists under `servedBeforeBaseline` the views whose `tiles`
check counted a tile a pack answered before the view's baseline) and `sheet.png` (every contact sheet and screenshot on one page, the `update` part's
included since T99: view it; T111: the page is fitted into one browser capture, more thumbnail columns
first and a lower scale past that, and `summary.json` `sheetSize` gives the PNG's width and height, the
columns and scale used and `cut`, true when the page still reached the capture limit and its end may
be missing: then view each part's own sheets and screenshots and say so in the log entry; a
`sheetError` instead means no sheet was made), plus each part's log; exit 1 on any failure. `steps.tsv` gets one line
per part as it ends; since T99 it is written with read sharing and retried, so watching it
(`tail -F`, `Get-Content -Wait`) no longer stops the sweep. A sweep agent waits for `steps.tsv` with bounded foreground calls (a loop of a few minutes at most, then look again) and never ends its turn while the sweep or its emulator runs: the stop hook leaves an emulator alone only while the agent has background work registered (finding `docs/findings/2026-11-01-stop-hook-kills-the-emulator-of-an-agent-that-yields-its-turn.md`), and an agent killed after yielding leaves its emulator until the cap refusal names it. The `update` part also keeps the app's
update log, `ui\update\updater-log.txt`. T259: before a release pass `-Prev <the last release's sweep folder>` (and `-First <screen names>` from the merge bodies' "for the owner" lines): `changes.png` and `changes.json` land beside `summary.json`, whose `changes` has the count; view `changes.png`; `-SummaryOnly -Out <folder> -Prev <folder>` redoes only the summary and the diff (`docs/reference/release-realism.md`, The before-and-after sheet). T288: a `-First` name that matches no frame of either sweep turns the sweep red (the step `diff` in `steps.tsv`, `changes.firstMissing` and `diff` under `failed` in `summary.json`, exit 1) and so holds a release: correct the name, or add the step that opens the screen, and rerun with `-SummaryOnly`; a name that matches only unchanged frames is listed as `changes.firstUnchanged`, and new frames a name matches come first among the added. T335: the diff cannot be silent: a call that leaves no `changes.json` newer than its start is run once more and then turns `diff` red with the reason in `steps.tsv` and `summary.json`, and a sweep stopped during the diff leaves `diff` `stopped` there; rerun with `-SummaryOnly`. T319: before launching the sweep, the coordinator runs `python -I tools/sweep-diff.py --check-first <the -First names> --sweep <the last sweep folder>` from `main`: per name the part and step that save a frame of it and whether the sweep runs that part; exit 1 (`missingCount`) on a name no part the sweep runs writes (a debug part's frame such as `flights-slow` is named and still missing), so a wrong name is dropped or corrected before the sweep, not after it. T289: the part `route-sheet` (no device) plans the public routes of `tools/route-sheet.txt` with devtool `route` and draws each; with `-Prev` the summary step compares them by name (`route-changes.png`: each changed route's old and new picture side by side with the figures and their differences; `summary.json` `routeSheet` has the counts changed, new, skipped and removed): view it; a changed route only shows, and a line whose pack is not in `out\` is skipped by name (a worktree gets the `montblanc` pair and its graph copied in from `-DataDir` when missing, T299; `docs/reference/release-realism.md`, The route sheet). `bash tools/sweep.sh` runs the same parts without the device except `route-sheet`, and
`.github/workflows/nightly.yml` runs it every night on main (artifact `sweep-nightly`).

## After it

1. An agent exercises by hand what the wave added (new routes and screens on the device) and reports
   with screenshots.
2. Findings become the next wave's sweep task (T11a, T19, T23 were these); record each with the
   `finding` skill.
3. Green: publish (`release` skill).

T401, red and then a fix: the sweep counts as green after a counted rerun on the new `main` of the set
`python -I tools/sweep-parts.py --range <main before the fix>..<main after it> --red <the red parts> --rerun-of <the red sweep's folder>`
gives (`gate.parts`: the parts the fix's files reach, every red part and `check`; `gate.command` is the `-Only ...
-RerunOf` line to run); `gate.wholeSweep` true, a third fix, or a file the map cannot narrow (it then answers every part)
means a whole sweep again (ADR 0024's amendment of 2026-11-29; the map and its rules: `docs/reference/verifying-a-task.md`,
The parts a change reaches). A new part gets its rules in `tools/sweep-parts.json` in the same change, or
`tools/test_sweep_parts.py` fails. <!-- end T401 -->

T400, the draft's check (the `release` skill's step 5): `-FromDraft <tag>` (or `-Apk <universal APK>`) puts the draft's
APKs in place of the sweep's release build: downloaded with `gh release download` (or read from `-DraftDir`), each held to
its `SHA256SUMS.txt` line before any part runs (a mismatch or a missing line refuses the run, exit 1, with `apk\apks.json`
saying which), installed as published, never re-signed (`apks.json`: `from`, bytes, SHA-256, `expected`, `verified`, the
certificate and the version read from the file; `meta.json` `apkFrom`). With no `-Only` it runs `device-boot`, `upgrade`,
`features`, `features-sky` and `apk-strings`, on a fresh AVD only (an AVD of `-Avd`'s name that exists is refused);
`-PrevRelease` defaults to the release published before the tag; `update` is refused (it builds the tree). Test:
`python -I tools/test_sweep_from_draft.py`. <!-- end T400 -->

T402, the closing sweep in lanes: `powershell -ExecutionPolicy Bypass -File tools\sweep-lanes.ps1 -Prev <the last
release's sweep folder>` (with `-First`, `-DiffArgs`, `-NoDaemon`, `-DataDir`, `-PrevRelease`, `-Skip` as for
`sweep.ps1`; `-ListLanes` prints the plan as JSON). It builds once (`sweep.ps1 -BuildOnly`: the debug APK and the
devtool, server and tilebuild installs, the release copies and the `update` part's second release, into
`<sweep>\apk`), then runs three `sweep.ps1 -Prebuilt` lanes at once into `<sweep>\lanes\<lane>`: `debug` (the debug-build
device parts on console 5640, AVD `<Avd>-debug`), `release` (the release-build device parts on console 5650, AVD
`<Avd>-release`) and `jvm` (`check` and the parts without a device, beside no build). `bothunits` and `startup` wait in
the debug lane for the solo window, which opens when the other two lanes have ended: `bothunits`' second emulator is
the cap's other slot, and `startup` keeps its one-lane budget by running with nothing beside it. The lanes' folders are
then merged into one sweep folder (`steps.tsv` with a lane column, every file at its one-lane path; a file two lanes
wrote differently keeps the second as `<name>.<lane><ext>`), and `-SummaryOnly` writes the one `summary.json`, sheet and
diff: the same shape plus `lane` per part, `alsoIn` on `device-boot` (each device lane boots), `lanes` (per lane its
wall seconds, exit, the guard's peak and reboots, the solo wait; the `build` entry its three builds' seconds) and
`wallSeconds`. Inside a lane the retry, the guard, the ceilings and `-RerunOf` are `sweep.ps1`'s; a counted rerun is
`sweep.ps1 -Only <parts> -RerunOf <the laned folder>` as before. With `-FromDraft` or `-Apk` the runner runs one
`sweep.ps1` (the draft's check is one lane). Tests: `python -I tools/test_sweep_lanes.py` (the plan, the refusals) and
`python -I tools/test_sweep_summary.py` (the merge and its summary). Measured times: `release-realism.md`, The laned
sweep. <!-- end T402 -->
