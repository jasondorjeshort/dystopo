---
date: 2026-12-13
status: resolved
area: android startup, StrictMode
---

# Startup: an undeclared main-thread disk read in the composition stage, intermittent

## Question

Why did 9 of 12 overnight startup-budget runs on the second PC (label `dorje-pc`, runs 5 to 16 at main 0cac8239 and e786b006) end red when every timing sat far inside its ceiling?

## What was tried

- The runs' `summary.json` `parts.startup.reasons`: every red is "stage composition: StrictMode DiskReadViolation, which its declared work does not allow", on one or two of ten launches, a different launch each run.
- A read-only search of every run folder for the StrictMode stack: none is saved. `startup.json` holds only the stage, thread and kind (`"name":"composition","thread":"main","undeclared":["DiskReadViolation"]`); the frames it holds are the CPU sampler's.
- The decision path: `StrictModeCounts.kt` attributes each main-thread violation to a launch stage (`AppLaunch.stageOf`); `AppLaunch.undeclared` flags it when the stage's `work` lacks DISK; `Launch.kt` declares COMPOSITION with no work, so any disk read there is red by design; `tools/android-startup.py` `undeclared()` and `check_budget` turn it into a red reason.
- `--set-budget` (`make_budget`) ignores this check and takes every report's medians, so the red runs' timings remain valid for the budget.

## Result

The read is real and intermittent (about one launch in five to ten on one build), which points to a race: a lazily initialised or cached file read that is usually done off main and sometimes reached first by the first composition. The offending frame is unknown because the harness does not save `GET /debug/strictmode` (`byFrame`). No baseline exists from before wave 57 on this PC, so when it appeared is unknown; wave 57's app merges (T470's Settings screen, T473, T475, T477, T478) are all in every run's build.

**Named (T495, 2026-12-14) and fixed (T509, 2026-12-18).** T495 made `tools/android-startup.py` keep each cold launch's `GET /debug/strictmode` (`strictMode`, with `undeclaredStacks`). Its own test launches caught the composition read once: `PlaceSearch.viewedState(PlaceSearch.kt:324)`, `Context.getFilesDir` (whose `ensurePrivateDirExists` calls `File.exists` on every call) from `PlaceSearch.peek`, from the search box's first refresh (`SearchUi.refresh`, `SearchOverlay.kt:113`) in a Compose frame. Not a SharedPreferences read. The frame shows in `byFrame` on every launch (`DiskReadViolation`, 4 to 6 a launch); the stage it lands in is a race, mostly the declared `style` stage or after the first frame, so the undeclared composition case is rare: 0 of 20 in T495's naming run and 0 of 20 in T509's two runs on the unfixed build, all of them listing the frame.

T509 names the states' files from the package's data dir (`ApplicationInfo.dataDir` + `/files`, what `getFilesDir` returns) cached once, with no disk access, for the map viewed earlier's index and each area's; the index writer already makes its folders on its worker. On the fixed build, two runs of ten cold launches (one warm-up and nine, the sweep's startup flags, untimed on a busy PC: another task's emulator and this task's own `check` running) had no `PlaceSearch` frame in `byFrame` and no undeclared read (`undeclaredSeen` 0, `undeclared` empty). ADR 0070's timed runs, with the PC alone, are the coordinator's verification.

## Next

1. ~~`tools/android-startup.py` saves `GET /debug/strictmode` `byFrame` beside each launch's stages, so a red names its frame.~~ Done by T495.
2. ~~Move the read off main.~~ Done by T509 (above).
