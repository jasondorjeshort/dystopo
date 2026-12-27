---
verified: 2026-12-20
source: observed on this machine; the wave 12 and 13 paragraphs in docs/TASKS.md
---

# Machines, accounts, paths and ports

The development machine is one Windows PC with two user accounts that have both run the coordinator
(`Dorje`, the owner's, for waves 1 to 12 first half and from wave 13; the second account for the second half of
wave 12). Briefs name the account's paths explicitly; when this file and a brief disagree, the brief
wins and this file gets fixed.

## The owner's account (`Dorje`, coordinator from wave 13, 2026-10-13)

| What | Where |
|---|---|
| Main checkout | `C:\Users\Dorje\Documents\src\dystopo` (named `android-app` until 2026-10-13; never edited by a task agent) |
| Task worktrees | `C:\Users\Dorje\Documents\src\dystopo-wt\<task-id>`: `git -C C:\Users\Dorje\Documents\src\dystopo worktree add C:\Users\Dorje\Documents\src\dystopo-wt\<task-id> -b task/<task-id> origin/main`, then copy `local.properties` from the main checkout. Once per clone: `git -C C:\Users\Dorje\Documents\src\dystopo config core.longpaths true` (its worktrees share it; T349: the build's package paths reach 292 characters in a task worktree); remove a worktree with `tools\worktree-remove.ps1 -Path <worktrees>\<task-id> -WorktreeRoot C:\Users\Dorje\Documents\src\dystopo-wt` |
| Shared download cache | `DYSTOPO_CACHE=C:\Users\Dorje\Documents\src\dystopo\cache` in every shell |
| JDK 21 | `JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot` (Git Bash: `/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot`); the git hooks need it too |
| Android SDK | `C:\Users\Dorje\Android\sdk` (named in `local.properties`); its `platform-tools` is on the user PATH from 2026-11-18, so a shell started before then needs the full path to `adb.exe` |
| AVDs | `E:\dystopo-avd` (`-AvdHome E:\dystopo-avd`, shared with the other account; each AVD about 6 GB; remove with `-Stop -Delete`) |
| Node | 22 (`node .claude/hooks/test-hooks.js`) |
| Usage files | `~/.claude/usage-state/<session_id>.json`, one per session, written by the project status line (`.claude/statusline.js`) and read by the usage gate, and beside each `<session_id>.agents.tsv`, the per-agent launch and stop lines (`agent-cost.md`, T298, never pruned; the `.json` files older than a day are pruned; the old `~/.claude/usage-state.json` is left alone and can be deleted once no project on the machine reads it); grant files in `~/.claude/usage-gate-overrides/` when the owner lifts the gate (the legacy `~/.claude/usage-gate-override.json` is still read; ADR 0035). The account-wide status line (`~/.claude/usage-statusline.ps1`, writing `~/.claude/usage.json`) still runs in other projects; nothing here reads that file |
| Hatchery base clone | `C:\Users\Dorje\Documents\src\hatchery` (read it; only its runner commits there) |
| Signing key | `tools\release.keystore` and `tools\release.properties` in this main checkout, the other account's (below), and the `RELEASE_*` Actions secrets (`.claude/skills/release/SKILL.md`) |
| Private terms | `devtool.local.json` in this main checkout; the privacy hooks read it from the main checkout even in worktrees |
| Coordinator's servers | live viewer on 8765 (`serve --live`, Rainier packs in `out/`); PIDs in `out/coordinator-pids.txt` (`live-8765 <pid>`) |
| RAM, CPU, disks | 128 GB, 16 cores (2026-11-09: 98 GB free with no emulator running); C: about 290 GB free, E: about 1.4 TB free. The owner widened ADR 0057's one-Gradle-agent default to two at once for this PC on 2026-11-09 (wave 31's paragraph in `docs/TASKS.md`), and to four from wave 49 with the emulators queued at two (ADR 0070, 2026-11-25; 81 GB free that day with one emulator up); the emulator cap of 2 and the guard stay |
| Machine label | none (T454): a PC with no label reads the startup budget `tools/launch-budget.json`, set here. The label is the environment variable `DYSTOPO_MACHINE`, else `machine` in the gitignored `machine.local.json` at the checkout's or its main checkout's root; a short lower-case word, never the host's name (`tools/android-startup.py --which-budget`; the `sweep` skill, T454) |

**A second clone on this account** (2026-11-24, the side session's; the coordinator of wave 48 sits in it):
`C:\Users\Dorje\Documents\src\dystopo-2`. It has `core.hooksPath`, `core.longpaths` and `merge.conflictStyle diff3`
set and its own copies of `devtool.local.json` and `local.properties` (both gitignored; copy them again when the main
checkout's change), but no `cache/` and no `out/`: task worktrees are still made from the main checkout
(`dystopo-wt\<task-id>`) and use its cache, the coordinator's merges and pushes happen in the second clone, and a
server or a sweep is started from the main checkout. Two sessions never edit one working tree.

## The other account (second account, wave 12 second half and wave 13 second half)

`~` is that account's home folder; in an env var or a command spell it out (`%USERPROFILE%` in cmd,
`$env:USERPROFILE` in PowerShell, `$HOME` with forward slashes in Git Bash).

| What | Where |
|---|---|
| Main checkout | `~\Documents\src\Dystopo` (never edited by a task agent) |
| Task worktrees | `~\Documents\src\dystopo-wt\<task-id>`: `git -C ~\Documents\src\Dystopo worktree add ~\Documents\src\dystopo-wt\<task-id> -b task/<task-id> origin/main`, then copy `local.properties` from the main checkout |
| Shared download cache | `DYSTOPO_CACHE=~\Documents\src\Dystopo\cache` in every shell |
| JDK 21 | `JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot` (Git Bash: `/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot`); the git hooks need it too |
| Android SDK | `~\Android\sdk` (named in `local.properties`) |
| AVDs | `E:\dystopo-avd` (`-AvdHome E:\dystopo-avd`; each AVD about 6 GB; remove with `-Stop -Delete`) |
| Node | 22 (`node .claude/hooks/test-hooks.js`) |
| Hatchery base clone | `~\Documents\src\hatchery` (read it; only its runner commits there) |
| Signing key | `tools\release.keystore` and `tools\release.properties` in this main checkout (copied by the owner 2026-10-14; gitignored); worktrees do not see them, so the sweep's `upgrade` and `update` parts run from the main checkout |
| Private terms | none: there is no `devtool.local.json` on this account, so the privacy hooks have no private terms to check; use only `areas.json` names and public places in anything written down |
| Coordinator's servers | live viewer on 8765 (`serve --live`, Rainier packs in `out/`), standalone server on 8800 (no token, binds the LAN address); PIDs in `out/coordinator-pids.txt` (`live-8765 <pid>`, `server-8800 <pid>`) |

## The second PC (2026-10-25)

A different Windows PC, set up from nothing on 2026-10-25; the signing key was copied in by the owner. A dry
run of the local release path (fake tag, nothing published) passed here except the device upgrade check.

| What | Where |
|---|---|
| Main checkout | `~\Documents\src\dystopo` |
| Shared download cache | `DYSTOPO_CACHE=~\Documents\src\dystopo\cache` (starts empty; the world tour pulls about 73 MB) |
| JDK 21 | `JAVA_HOME=C:\Program Files\Java\jdk-21` (user variable); the default `java` on PATH is jdk-25, so a shell that lost the variable builds with the wrong JDK |
| Android SDK | `~\Android\sdk` (`local.properties`; build-tools 35.0.0, API 35 `google_apis` x86_64 image, emulator with WHPX working); `ANDROID_HOME` and `platform-tools` are on the user PATH |
| AVDs | `~\Android\avd` (`-AvdHome`); C: has about 190 GB free, E: only about 10 GB (`sweep.ps1` defaults to `E:\dystopo-avd` only where that folder exists, T191; pass `-AvdHome` here) |
| RAM | 48 GB, 24 logical threads. The load is measured, not guessed: `tools/pc-load.ps1 -Gate -CostGB <n>` says whether one more lane fits now (`pc-load.md`, with the recording). Measured 2026-12-20 (T550): about 24 GB available with no lane running (the owner's programs, the compressed store, and a java in session 0 that is no lane's, 1.2 to 6.7 GB working set); a `check` peaks at 11 GB working set while compiling (Gradle daemon 6.0, Kotlin daemon 4.4), a sweep's emulator at 5 GB at its 6 GB private reboot line and up to 8.7 GB when a part runs past it, a verify emulator at 7 GB within ten minutes; a sweep beside a verify took available to 8.2 GB at the worst; CPU peaked at 85% with the queue at 15 of 24 (three lanes), so RAM binds, not CPU. Run every Gradle build with `--no-daemon`, boot emulators with `-Memory 3072`, stop an emulator by serial as soon as its last check is done. Behind these: wave 20 (2026-10-25) ran short with six 4 GB emulators and a Gradle daemon per agent; wave 22 (2026-10-30), five parallel `check` builds beside three emulators ran the Kotlin compiler out of memory several times and once hung it 35 min (`./gradlew check --no-daemon -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx3g` built first time under the same load), and five or six emulators brought "system died" binder crashes and ANR dialogs on the guests; a 3072 cold boot did not finish in 18 minutes at 99.9% CPU with thirteen JVMs up, and booted in 60 s once the load eased (a stuck boot under load is CPU, not RAM). The emulator cap (`emulators.max`, T190) and the guard came from these (`android-emulator.md`, The emulator cap) |
| GitHub CLI | `gh` 2.103 (`C:\Program Files\GitHub CLI\gh.exe`), logged in as the owner's account; a shell started before the install needs the full path |
| Git Bash gaps | no `zip` or 7z (build release zips with Python `zipfile`; `Compress-Archive` writes backslash paths); `python3` is the Microsoft Store stub, use `python` (3.12) |
| Signing key | `tools\release.keystore` and `tools\release.properties` in this main checkout (gitignored); signs identically to the published releases |
| Private terms | the owner's list for every project, `~/.claude/privacy-never.txt`, read by the push scan (the owner, 2026-12-24); no `devtool.local.json` here, so the commit hooks and `PrivacyCheck scan` check no private names |
| Task worktrees | `~\Documents\src\dystopo-wt\<task-id>` (wave 20, 2026-10-25); AVDs `dystopo35-<task>` under `~\Android\avd` |
| Coordinator's servers | live viewer on 8765 from the installed `devtool` distribution; PID in `out\coordinator-pids.txt` (`live-8765 <pid>`) |
| Machine label | `dorje-pc` (the owner, 2026-12-06; T454): the sweep's `startup` part reads the budget `tools/launch-budget-dorje-pc.json` [no-check: set by a later chore] and, until it exists, skips with its reason while `tools/startup-judged.json` allows. Set it as the user variable `DYSTOPO_MACHINE=dorje-pc`, or in `machine.local.json` (`{"machine": "dorje-pc"}`, gitignored by `*.local.*`) at the main checkout's root, which worktrees read too; written by a chore on 2026-12-06 in both clones' roots. Without it this PC reads the first PC's `tools/launch-budget.json` and goes red (finding `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`) |
| Emulator guard | T492: the backstop on one emulator's private bytes is 22 GB here (`max(8, (RAM - floor) / 2)` with 48 GB and the 4 GB floor); the floor holds for free RAM and for commit headroom, which reads about 255 GB here (a commit limit of about 308 GB: a large paging file), so free RAM is the floor that acts. Free RAM read 12 to 15 GB on 2026-12-13 with another agent's emulator and builds up, before T492's own boot |
| Sweep ceilings | T528: these are the tables, the floor under each part's record-based ceiling (the record: `sweep-times.local.json` at the main checkout's root; the `sweep` skill). T488: `tools/sweep.ps1` gives `features` 2700 s and `features-routes` 2100 s where the machine label is `dorje-pc` (T470's `features` stopped at 2100 s in `drive`), and T500 `features-sky` 2700 s (T500's verify stopped it at 2100 s before `panorama-1x`), 5200 s since T555 (wave 59's closing sweeps stopped it at 2700 s; its known `sky-agree` red keeps it out of the record); other PCs keep 2100, 1500 and 2100; T559 `features-routes` 3200 s on `dorje-pc` and 2700 s elsewhere (its verification runs counted 1688 to about 2100 s); `a11y` 2400 s likewise (T481) |
| Home site | the owner's instance (ADR 0052, `home-site.md`): folder `~\.dystopo\site`, server on port 8801; behind the home network's own TLS proxy (`install.ps1 -ExternalProxy`, T606) it listens on every address in plain HTTP with one task, `Dystopo site server`, and a firewall rule for the local subnet; in the Caddy mode it listens on 127.0.0.1 with Caddy on 443 and a second task, `Dystopo site proxy`; installed by the owner. Test instances use `-Root <scratch> -Name " <id>"` and never the default folder or the unsuffixed names. Always-on cost about 0.5 GB (server about 425 MB working set after two live views, heap capped at 2 GB; Caddy about 37 MB) |
| Port 80 | held machine-wide by a `java` in session 0 that is not the site's (2026-11-01; a bind of 127.0.0.1:80 is refused): the site's Caddy needs `DYSTOPO_SITE_AUTO_HTTPS=auto_https disable_redirects` here unless that program moves (`home-site.md`, Port 80) |
| `tilebuild.bat` | the installed distribution's start script fails at once with "The input line is too long" (the classpath exceeds `cmd`'s line limit; from Git Bash and PowerShell alike); build packs with `./gradlew :tilebuild:run --no-daemon --args="..."` from the main checkout, or `java -cp "tilebuild/build/install/tilebuild/lib/*"` on the main class. The Rainier outdoors pack: `--extract <cache>/osm/north-america-us-washington-latest.osm.pbf --bbox -121.95,46.68,-121.45,46.98 --min-zoom 6 --max-zoom 14 --profile outdoors`, 33 s, 2.63 MB, the Paradise to Sunrise drive 82,069 m |
| The Rainier DEM pack | `./gradlew :devtool:run --no-daemon --args="tiles --bbox=-121.95,46.68,-121.45,46.98 --min-zoom 8 --max-zoom 14 --pmtiles out/rainier-dem.pmtiles --verify"` (the outdoors pack's box; 664 tiles, 106 MB, 48 s from the cache). The pack pair the sweep serves is then about 109 MB, as the first PC's was (143 MB): with the `rainier` area's own box at z8 to 13 (8.7 MB, kept as `rainier-dem-small.pmtiles`) the sweep's `network` part saw the whole pair download before its progress line and the device tour's z8 view served no DEM tile from the pack (2026-10-26, the wave 20 sweep) |
| The Mont Blanc drive pair | T498 (the owner, 2026-12-11): a closing sweep (`sweep.ps1 -Closing`, or an `-Out` folder named `-w<n>`) whose parts hold `features` refuses to start with `refused: driveFixtureMissing: ...` unless `montblanc-outdoors.pmtiles` and `montblanc-dem.pmtiles` are in the main checkout's `out\` (or `-DataDir`, or the `out\` beside `DYSTOPO_CACHE`); `sweep.ps1 -DryRun` says which are found. Built once per PC by hand into the main checkout's `out\`, with `DYSTOPO_CACHE` set: the DEM `./gradlew :devtool:run --no-daemon --args="tiles --area mont-blanc --min-zoom 8 --max-zoom 14 --pmtiles out/montblanc-dem.pmtiles --verify"`, the outdoors pack `./gradlew :tilebuild:run --no-daemon --args="--extract europe/alps --area mont-blanc --min-zoom 6 --max-zoom 14 --profile outdoors --out out/montblanc-outdoors.pmtiles"` (as the Rainier outdoors pack above; `--extract` takes one file, a Geofabrik region or a local `.osm.pbf`, and the box spans France and Italy, so the Alps file: about 2.3 GB, 82 min at Geofabrik's pace on 2026-12-16, kept in the cache's extracts folder as `europe-alps-latest.osm.pbf`; `TILEBUILD_HEAP=12g`), then one `devtool route --pack out/montblanc-outdoors.pmtiles --from 45.8905,6.8000 --to 45.9180,6.8650 --mode drive` (Les Houches to Chamonix) writes `montblanc-outdoors-graph.idx` beside it. Built on the second PC 2026-12-16 (T501; Les Houches to Chamonix 8,128.5 m, 455 s from that extract); the walking mode of `route` is `hike`; a pair built from a newer extract may plan the six public drives a little differently from the figures in `devtool-commands.md` [no-check: the pair lives in the gitignored out/, built by hand] |
| Known network trouble | Geofabrik `.osm.pbf` HEAD and ranged GET hung for over a minute on 2026-10-25 while its root answered at once, so `rainier-outdoors.pmtiles` could not be built; retry or place the extract in `cache\osm` (done 2026-10-25; a copy is in `cache\extracts` for the live viewer) |

Neither account can read the other's folders. Shared data is read by absolute path within one account,
or copied, or generated into the worktree's own `out/` (never a junction; `CLAUDE.md`).

## Ports

`powershell -NoProfile -ExecutionPolicy Bypass -File tools\ports.ps1 [-Port <n>] [-Json]` names every listening TCP port with its PID, image (`~` for the profile folder), session and, for java, the main class or jar, and prints a "cannot read" row for a process the shell cannot see into; in the agents' sandbox the listener table omits listeners and owners, so there `-SelfTest` (a port bound in the script's own process, its row shown) is the proof and an elevated run on the PC is the real answer (T205; `sweep.ps1` already binds the wildcard address to test a port, T191).

| Port | Owner | Never |
|---|---|---|
| 8686 | the phone's loopback tile server (device side; host side when forwarded) | used by a host server |
| 8687 | `devtool serve` default | used by a sweep |
| 8765 | the coordinator's live viewer | asked to build by an agent (`--until test` only reads its catalog); stopped by anyone but its starter |
| 8800 | the coordinator's standalone server on this account | stopped by anyone but its starter |
| 8801 | the home site's server (`home-site.md`): every address, plain HTTP, with `-ExternalProxy`; 127.0.0.1 with Caddy in front on 443 otherwise | used by a test instance; stopped by anyone but the owner |
| 443 (and 80) | the home site's Caddy, in the Caddy mode only; a test instance's Caddy while it is installed (one at a time) | taken by a test instance while the owner's site is installed |
| 8841 | the share listener on a phone (`adb forward` for emulator pairs) | |
| 8980 to 8988 | `tools/sweep.ps1` (`-BasePort`, +7 is the mock releases API, +8 the server of the part `areas`). T191: every part has a ceiling (900 s; `device-tour` 1200 s a run, `device-boot` 1500, `update` 1500, `check` 2400, `matrix` 2400, the release build 1800 s of its own; `-PartTimeout`, `-PartTimeouts part=seconds`; T375: `device-boot`, `bothunits` and `matrix` plus `-WaitForSlot`'s wait, 60 min, per boot); at the ceiling the part's running program is killed with its process tree by PID, its `steps.tsv` line reads `timeout` with the PIDs, and the sweep goes on. A port counts as taken when the listener table lists it or a wildcard bind fails: inside the agents' sandbox the table leaves listeners out | |
| 8990, console 5640 | the sweep's emulator (`-Port`, `-EmuPort`; matrix from 5642; `bothunits` on console `-EmuPort`+2). T191: before `device-boot` and the `bothunits` boot the sweep waits up to 50 s for the console pair to be free and adb to list no such serial, then fails the part naming the holder (an emulator by its `-port` command line where the sandbox hides the table's owner) and stops nothing it did not boot. Both boots go through `tools/android-emu.ps1`. A task's own sweep runs on its slot's ports (`-EmuPort`, `-Port`, `-Avd`, `-AvdHome ~\Android\avd`) | |
| 5554 | the default emulator console | used by the sweep or a task |
| 9171 | mock releases API for `android-ui.py update` (`--mock-port`) | |

Per-task ports and emulator console ports are assigned in each brief (for example host 8694 and
console 5570); two agents never share either.

## Hardware notes

- AVDs go on E:: C: ran out of space with eight task AVDs.
- CPU virtualization is enabled (Windows Hypervisor Platform); setup in `android-emulator.md`.
