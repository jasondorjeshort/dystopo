---
date: 2026-11-05
status: open
area: android / emulator
---

# An emulator's private bytes grow with every cold launch, to 44 GB in under an hour

## Question

During T228 the owner saw one emulator holding 44 GB, with the PC down to 0.2 GB of RAM free. Its guest RAM was 3072 MB and T190 measured such an emulator at 4.9 GB private. What grew, and does the startup trace cause it?

## What was tried

T228's implementer and the coordinator read the process (`qemu-system-x86_64-headless.exe`, second PC, API 35 `google_apis` x86_64 image, `-gpu host`, `-memory 3072`, `-no-snapshot-save`), and the implementer read its private bytes between steps on later boots, with the trace on and off.

## Result

The peak: 44.6 GB private, 5.7 to 7.4 GB working set, 307 GB virtual, 489 threads, after about 85 cold launches in 51 minutes. Nothing read it during that run. Free RAM on the PC was 0.2 GB with it running and 29.4 GB after the kill, so nearly all of it was charged to the host.

Growth per step, read on later boots:

| Step | Private bytes |
|---|---|
| Boot | to about 4.6 GB |
| Dystopo cold start, debug, trace on or off alike | about +0.5 GB |
| Dystopo cold start, release | about +0.23 GB |
| Another app's cold start | about +0.07 GB |
| Hot return | about 0 |

So the trace does not cause it, and it grows in the host's emulator process, not in the guest. It scales with what a cold start does; a GL or graphics buffer leak in `-gpu host` fits, but that is unproven (T486, below: the other GPU modes grow alike). The log holds 8 `Failed to import memory to ColorBufferGl` lines, not tied to the growth. A build before T228 was not run and other GPU modes were not tried.

Also seen: booting within about 10 s of `emu kill` failed twice with "exited (code 1) before booting", the second after a 5 s wait; waiting 60 s worked.

### A snapshot load against the reboot (T273, 2026-11-13)

Measured on the owner's PC (128 GB), API 35 `google_apis` x86_64, `-gpu host`, `-memory 3072`, the debug build at ae4da781, under a guard at 16 GB (it stopped nothing; peak 6.2 GB). A snapshot saved by the console (`adb -s emulator-N emu avd snapshot save clean`, OK in 29 to 37 s, a 3.0 GB `ram.bin` in the AVD's `snapshots\` folder) works on an emulator booted with `-no-snapshot-save`, with or without `-no-snapshot-load`: that flag stops only the save at exit. Three rounds, each ten cold launches (`am start -W` after a force-stop, 10 s each) then a load, then ten more then the sweep's reboot (`-Stop`, 60 s, a boot). Private bytes (the qemu process; its commit charge read the same), working set, GB:

| Round | Load: before | 0 s | 5 s | 30 s | Reboot: before | 0 s | 5 s | 30 s |
|---|---|---|---|---|---|---|---|---|
| 1 (process with 4 loads) | 5.84 / 4.18 | 5.74 / 4.23 | 5.35 / 4.12 | 5.24 / 4.14 | 6.10 / 4.22 | 4.20 / 2.71 | 4.28 / 3.03 | 4.46 / 3.72 |
| 2 (fresh boot) | 5.54 / 4.01 | 5.36 / 4.18 | 4.91 / 4.04 | 4.80 / 4.06 | 5.59 / 4.09 | 4.24 / 2.52 | 4.31 / 2.91 | 4.38 / 3.61 |
| 3 (fresh boot) | 5.47 / 3.95 | 5.45 / 4.17 | 5.00 / 4.04 | 4.90 / 4.06 | 5.67 / 4.14 | 4.36 / 2.85 | 4.31 / 3.00 | 4.33 / 3.61 |

0 s is when adb answers `sys.boot_completed` again (load) or when the boot script returns (reboot). The PC's commit charge moved by under 2 GB with other work on it and says nothing either way. A cold launch now adds 0.07 to 0.11 GB (0.72 to 1.09 GB per ten), a fifth of the 0.5 GB above. A load gives back 64 to 78% of what ten launches added and leaves the process 0.3 to 0.8 GB over a reboot's level (4.33 to 4.46); two device tour runs in one process (+0.24 and +0.18 GB) each ended with a load at 4.74 and then 4.85: the load returns the guest's share and keeps a level of its own that creeps up by about 0.1 GB a load. So the growth is mostly tied to the guest's state, but a load does not return a reboot's memory.

Times: a load answers OK in 4.6 to 8.5 s and `sys.boot_completed` reads 1 at 5.2 to 11 s; the app's first frame 10.2 to 13.4 s after the load command (`TotalTime` 3.6 to 6.5 s); `android-emu.ps1 -SnapshotLoad` with the app started, forwarded and its style loaded, 21 to 24 s. The reboot: 108 to 123 s for the stop, the 60 s wait and the boot (37 to 54 s to `sys.boot_completed`), and the first frame 68 to 74 s after the boot started with an install and a push in between (`TotalTime` 7.7 to 11 s). Pitfalls seen in 22 loads: adb offline for minutes after one load, where `adb reconnect` did not help and the same load again did in 2 s; the guest clock at `sys.boot_completed` 0 to 2 s off in most loads and once 47 and once 61 minutes behind (the snapshot's age), corrected later without `-no-snapshot-update-time`; two snapshots saved on a busy or stuck guest (one a minute after an install and a launch on a fresh boot, one after a killed load) whose app did not start for 2 to 6 minutes after their loads, while a snapshot saved 17 s after a boot started its app in 17 s; a KO for a missing name in under a second, leaving an empty folder of that name. The guest's storage after a reboot: `pm path android` and a write to `/sdcard/Android/data` answered on the first poll 9 times in 10 (4 to 11 s after `sys.boot_completed`, the poll itself slow) and on the second once (14 s); an install and a push right after it succeeded 10 times of 10. In T273's sweep runs the wait read 2.7 to 9.9 s on the first poll in three reboots and waited 31 s over 10 polls in a fourth.

Decision (T273): `android-emu.ps1` gains `-SnapshotSave` and `-SnapshotLoad` for the 85 to 100 s they save a measurement loop or a hand session, and the sweep keeps rebooting, since a load does not bring the emulator back to a reboot's level and undoes the guest's disk.

### Three GPU modes, step by step (T486, 2026-12-11)

Second PC (machine label `dorje-pc`, 48 GB, AMD Radeon RX 6750 XT, driver 32.0.21045.29003), API 35 `google_apis`
x86_64, `-memory 3072`, `main` at 0979ec05. Per mode, each from a fresh boot of the task's own emulator: the 20-launch
loop (`am force-stop`, `am start -W`, 10 s, the qemu process's private bytes), then the sweep's `features`, `two-maps`
and `features-routes` parts (`sweep.ps1 -Only <part>` adopting the booted emulator, so it neither reboots it nor changes
its mode; guard at 14 GB) with the private bytes read every 3 s against each step's end line and an `am_proc_start`
logcat for the app's process starts. GB, private bytes:

| | `host` (the default) | `angle_indirect` | `swiftshader_indirect` |
|---|---|---|---|
| Loop: boot, after 20 launches | 4.71 to 11.13 GB | 4.66 to 11.38 GB | 4.70 to 11.39 GB |
| Loop: per launch, mean (range) | 0.32 (0.18 to 0.43) | 0.34 (0.21 to 0.51) | 0.33 (0.28 to 0.47) |
| Loop: `TotalTime`, median | 6210 ms | 8512 ms | 6785 ms |
| `features`: seconds, start to peak | 1925 s, 4.35 to 11.25 (+6.9) | 2007 s, 4.59 to 8.31 (+3.7) | 1612 s, 4.38 to 8.17 (+3.8) |
| `two-maps`: seconds, start to peak | 1076 s, 4.70 to 13.38 (+8.7) | 1095 s, 4.69 to 10.79 (+6.1) | 1222 s, 4.69 to 10.81 (+6.1) |
| `route-build-notified` (`features-routes`) | 627 s, +2.55, 5 starts | 570 s, +1.27, 4 starts | 558 s, +1.26, 4 starts |
| The map frame | all drawn | no text, no dashes, a tile seam | no text, no dashes |

The app's process starts per part are the same wherever they were logged (`features` 12 under the two other modes,
`host`'s run having no log; `two-maps` 18 in all three). Red steps outside the growth:
`angle_indirect` failed `search` and `route-to` in `features`; `swiftshader_indirect` failed `route`, `gpx` and `drive`
there and was red in `two-maps` (not looked into: these modes are diagnosis only). `host`'s `features-routes` lost its
`install-map` to an adb server that did not answer (a tool red; the traced step passed).

Where it grows, in every mode: in `features` a step that starts the app's process grows and one that does not stays
within 0.2 GB; the fifteen steps after `install-map` (`search` to `settings`, about 10 minutes, no process start) add 0.4 GB
or less together; the eight from `search-tiles` to `volume-zoom`, with nine starts of the debug or release build, add
5.3 GB under `host` (`search-tiles` +1.01, `area-routes` +1.21, the rest +0.36 to +0.63 each) and 2.4 to 2.6 GB under the
other two (+0.21 to +0.46 a step). `drive` (591 s under `host`) gave back 0.8 GB. In `two-maps` every collector grows,
0.3 to 1.3 GB under `host` and 0.24 to 0.99 under the others, including two with no process start (`rows-off` +0.46 and
`t354` +0.89 under `host`): drawing new places grows it too; `t359` (about 400 s) peaked at 13.38 GB under `host` and gave
1 GB back. The PC's free RAM never went under 11.5 GB in any part.

What this shows: the 0.33 GB a cold start costs is the same with the host GPU, ANGLE and the software renderer, so it is
not the GPU driver; all three render in the emulator's host process (`_indirect` translates the guest's GL there), and
T273 found most of it returned by a snapshot load, so it is held for the guest's state. On top of it `host` grows up to
twice as much per start in steps that draw a lot of map (`features` +6.9 against +3.7, `two-maps` +8.7 against +6.1);
the two other modes draw no text and no dashes, so whether that extra is the host driver or the work of drawing labels
is not separated. No mode stops the growth, and `angle_indirect` also fails to draw MapLibre's text and dashes on this
emulator, so it is no candidate default; nothing was changed. T475's verify run (`features` killed in `drive` at its
2100 s ceiling, +7.3 GB to 11.9) matches `host` here in growth; it was about 300 s slower before `drive` than this run's
1319 s to `refresh-limit` and wave 56's 1290 s.

## Next

Done: T231 (6f8162ee, 2496dcdc): every boot by `tools/android-emu.ps1` runs a guard that stops that emulator past
`emulators.privateLimitGB` (8 GB) of private bytes or under `freeFloorGB` (4 GB) of free RAM, and a boot waits or
refuses without the RAM it needs (`docs/reference/android-emulator.md`). T233 (232f9c99): the sweep reboots past 6 GB and
runs under a 12 GB limit; every part measured. T273 (4f9b0c58): snapshots (`-SnapshotSave`/`-SnapshotLoad`) give back
most of a loop's growth. T486 (2026-12-11): the three GPU modes measured above; the growth is per app start in every
mode, so no mode is the fix. The growth is mitigated, not explained. What remains open:

- Done, T492 (the owner's "Adaptive stop", 2026-12-13): the guard stops on the PC's free RAM or commit headroom under
  the floor (the larger of two emulators first), with a backstop on private bytes scaled to the RAM in place of the fixed
  limit; the sweep reboots its emulator inside a part at a step boundary past the reboot line, before `features`' steps
  that start the app's process (`search-tiles` on) and between `two-maps`' collectors; `host` kept
  (`docs/reference/android-emulator.md`, The emulator cap). Its run on the second PC (`-Only two-maps,features`, `host`):
  `features` green with five reboots inside it (before `area-routes`, `roads-row`, `cells-resume`, `settings-from-views`,
  `around-held`; 102 to 118 s each), peak 6.9 GB against 11.25 GB above, 2707 s with the reboots; `two-maps` three
  (before `t352`, `t341`, `t356`; 105 to 130 s), peak 8.4 GB, `t359` alone adding 2.2 GB. The time half of "After T486"
  (ceilings per part) stays queued.
- The cause inside the emulator: not separated between the emulator's own per-process cost and the host driver's extra.
  Untried: `-gpu guest` (no host renderer at all), an older emulator release, a build from before T228, and the first
  PC, where T273 read 0.07 to 0.11 GB a launch (its GPU not recorded).
- Loads past ten in one process (not tried), where a load's own level creeps up by about 0.1 GB each.
