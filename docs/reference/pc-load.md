---
verified: 2026-12-20
source: observed
---

# The PC's load: the sampler and the launch gate

`tools/pc-load.ps1` (T550) measures what binds on this PC instead of counting lanes: it samples the machine every 5 s,
and its gate says whether one more lane fits now. It reads counters and process figures only and acts on no process;
process names and command lines only label the figures (finding `docs/findings/2026-10-10-kill-by-command-line-substring.md`).
The lane rule it measures: ADR 0057 and ADR 0070, and the `wave` skill's Coordinator rules.

## Commands

| Command | What it does |
|---|---|
| `powershell -File tools\pc-load.ps1 -Watch` | Samples every 5 s (`-IntervalSeconds`) into `~/.dystopo/pc-load/samples-<UTC yyyyMMddHH>.jsonl`, one JSON line a sample, files past 24 h (`-KeepHours`) deleted. Its PID is in `watch.json` there; it runs until stopped by that PID. A second watcher refuses while the first still writes. |
| `powershell -File tools\pc-load.ps1 -Gate -CostGB <n>` | Prints one JSON object: `verdict` `launch` or `hold`, `reasons`, and the window's figures. Reads the watcher's last 10 minutes (`-WindowMinutes`); with no watcher writing (nothing in the last three intervals) or under a minute of samples it samples 60 s itself (`-SampleSeconds`), `window.source` `sampled`. |
| `... -Gate -CostGB <n> -Samples <file> [-Now <ISO time>]` | Judges a recorded sample file, the window ending at its last sample or at `-Now`. Touches no counter. `python -I tools/test_pc_load.py` (in `run-tool-tests`) drives it. |

A sample holds `availMB` (Memory, Available MBytes), `commitMB` and `commitLimitMB`, `pagesIn` and `pagesOut` (a
second), `cpuPct` (all threads), `queue` (System, Processor Queue Length), `pagefileUsedMB` (what really sits in the
paging files), `compressedMB` (the compressed store's working set), and `procs`: each `qemu-system-*`, `emulator*` and
`java` with `wsMB` (working set) and `privMB` (private bytes), an emulator labelled with its lock's serial and owner
(`~/.dystopo/emulators/`), a java with its role from its command line (`gradle-daemon`, `kotlin-daemon`,
`gradle-worker`, `gradle-client`, `server`, `devtool`, `unreadable` for another session's).

## The rule and its figures

Launch when all three hold over the window; otherwise hold and name each reason:

- **RAM:** the window's minimum available, less `-CostGB`, stays over `-LineGB`, 6 GB (the task's pause line; the
  guard's floor of 4 GB is under it). Paging out came at 8.4 GB available in the recording as at 20, so 6 GB after a
  lane's peak keeps clear of the guard, not of paging.
- **Paging backstops:** the highest one-minute mean of pages input at most `-MaxPagesIn` 32,000 a second, and the
  paging file's used part rising at most `-MaxPagefileRiseMB` 2,560 MB in the window. Both sit at about twice the
  highest figure recorded with no harm: emulator boots read 2,000 to 52,000 pages a second, 16,800 a second over a
  minute with two booting; a file flush wrote 22,500 pages in one read; the paging file rose up to 1,224 MB in ten
  minutes at 16 to 21 GB available, more than the 528 MB it rose at 8.4 GB. The page rates count file reads and writes, and Windows writes
  idle pages out whatever the load, so no paging figure separated pressure from housekeeping here: RAM's line binds.
  Pages output and the compressed store's rise are reported, never judged.
- **CPU:** the processor queue's highest stays under the logical thread count (24 here). The recording's highest was 15,
  for one read, with CPU at 85% (three lanes: a sweep, a `check` and another agent's builds); CPU did not bind.

## What a lane costs (`-CostGB`)

The peak working set a lane adds, from the recording of 2026-12-20 (below) where a row names no other:

| Lane | Peak | `-CostGB` |
|---|---|---|
| A `check` (Gradle daemon, Kotlin daemon, test worker, client) | 11.0 GB working set, 12.0 GB private, while compiling (daemon 6.0, Kotlin daemon 4.4, worker 0.5) | 11 |
| A `check` with `-Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx3g` | 4.2 GB working set (the one daemon) and 0.1 GB the client; 95 of its 177 tasks came from the build cache, so less compiling than a cold one; 47 min 44 s beside a sweep | 5 |
| A light APK build: `:androidApp:assembleDebug --no-daemon` with the same two options | 4.1 GB working set with the app compiled and filtered unit tests in the same run (the daemon 3.7, the test worker 0.3, the client 0.1; 252 s; 6 GB the least left free, beside other lanes); 4.3 GB in a run that compiled `shared` too and stopped at the tests' compile; 3.6 GB and 193 s for the APK alone, little to compile (T578a, 2026-12-24, 5 s samples of its own process tree) | 7 |
| A sweep's emulator, before its reboot, plus its server java | 5.0 to 5.3 GB at the 6 GB private line; 7.9 and 8.7 GB when a part ran past the line before the check between steps; the server 0.5 GB | 9 |
| A verify emulator (boot and tour) | 3.8 GB a minute after boot, 7.1 GB (7.9 private) eight minutes later | 8 |
| A light release APK build: `:androidApp:assembleRelease --no-daemon` with the in-process Kotlin compiler and `-Xmx3g` (R8 included) | 4.3 GB private, 4.2 GB working set, its whole process tree (T569, 2026-12-24, 147 samples 5 s apart); 18 min with `shared` and the app compiled beside an emulator and another lane, 10.2 GB the least left free; a second one the same day 4.1 GB private in 8 min, `shared` already compiled | 7 |

With no lane running the PC keeps about 24 GB available: the owner's programs, the compressed store (2 to 3.5 GB) and
a java in session 0 that is no lane's (running since before the wave; private bytes 7.6 to 8.6 GB, working set 1.2 to
6.7 GB, swinging every ten minutes or so).

## Working set or private bytes

- **Private bytes** is what a process has committed; **working set** is what sits in RAM now. Private over working set
  is commit never touched (no RAM, no disk), or pages trimmed to the compressed store or the paging file.
- What sits paged out is small: the paging files held 0.4 to 1.7 GB through the recording and the compressed store 2
  to 3.5 GB, while the commit charge read 47 to 50 GB on 48 GB of RAM with 8 to 24 GB available. Most of the gap is
  commit never touched; the commit limit (about 308 GB here) does not bind.
- The emulator's gap is steady at 0.9 to 1.3 GB through a reboot cycle (4.0 of 4.9, 5.0 of 6.3, 7.9 of 9.1, 8.7 of 9.9
  GB), so the two readings rank and time it alike. A working set moves with the OS's trimming: the session-0 java fell
  from 6.5 to 1.6 GB in one read with its private bytes unchanged. The emulator guard's backstop and the sweep's
  reboot line read private bytes, which follow the emulator's growth without being moved by a trim; the launch
  decision reads available RAM, where trimmed and untouched memory are already counted out.

## The recording behind the figures

2026-12-20, 06:48 to 08:41 UTC, 5 s samples, on the 48 GB PC with 24 logical threads: a sweep on one emulator with its
server throughout (its emulator rebooted every 10 to 20 minutes), a verify `check` to 07:16
(compiling from 07:09), then that verify's emulator to 07:29; other agents' builds from 07:40; the light `check` above
from 07:53, which the gate launched. The gate at each peak, judged on the recording with `-CostGB 5`:

| At (UTC) | Peak | Window minimum available | Verdict |
|---|---|---|---|
| 07:11:45 | CPU 82% | 14.3 GB | launch (9.3 GB after the lane) |
| 07:13:15 | queue 5 of 24 | 9.8 GB | hold: 4.8 GB after the lane |
| 07:14:15 | available 8.2 GB, the build at 11.0 GB | 8.2 GB | hold: 3.2 GB after the lane |
| 07:16:00 | paging file +528 MB in two minutes | 8.2 GB | hold (the RAM line; the rise is under the backstop) |
| 07:17:30 | pages input 52,000 a second (two boots), the sweep's emulator at 7.9 GB | 8.2 GB | hold (the RAM line) |
| 07:30:16 | live, both emulators up | 11.4 GB | launch at `-CostGB 5`; hold at 11 (0.4 GB after) |
| 07:47:37 | paging file +1,224 MB in ten minutes | 16.2 GB | launch (the rise is housekeeping) |
| 07:53:07 | live, the light `check` started | 14.9 GB | launch at `-CostGB 5` and 6; at 11 it held from 07:30 to 07:52 |
| 08:07:12 | available 11.7 GB with the light `check` | 11.7 GB | launch (6.7 GB after) |
| 08:36:49 | queue 15, CPU 85% | 14.2 GB | launch (9.2 GB after) |
