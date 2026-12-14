---
date: 2026-12-13
status: open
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

## Next

1. ~~`tools/android-startup.py` saves `GET /debug/strictmode` `byFrame` beside each launch's stages, so a red names its frame.~~ Done by T495: each cold launch's line keeps the answer as `strictMode`, with `undeclaredStacks` (the first five undeclared main-thread violations' whole stacks, an app frame or none), and the red reason names the frame.
2. One startup run with that; then move the read off main (a slot or a prefetch), or declare DISK on COMPOSITION with an `allowed` reason only if the read must stay on main.
