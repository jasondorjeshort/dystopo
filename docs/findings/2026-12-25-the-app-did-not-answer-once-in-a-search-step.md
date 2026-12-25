---
date: 2026-12-25
status: open
area: android / emulator, search
---

# The app's main thread did not answer once in a search step; what held it was not caught

## Question

In T580's second device run, the first `search-map` step (`tools/areas-part.py`) lost the app: `/search/status` did not
answer within the debug routes' 5 s for the main thread, and `/camera` after it did not either. Is it a fault of T580's
search, of the app, or of the emulator?

## What was tried

- The step again, three times, with logcat and stack capture on, once in the recreated state (the same areas and map,
  letters typed just before): green each time.
- Every path of search on the main thread read in the code (T580's judge): the overlay's look for a due build, the state of
  the answers, the coverage line. They share one monitor with the query thread and the debug routes, and its holders work
  in memory only, for milliseconds. No file read, index load, merge or wait for another thread runs there.

## Result

- **The cause is not known.** The script rebooted the emulator before the log was read, so nothing of the hang is kept.
- No cause was found in T580's code. v0.1.60 does the same work on the main thread, and the whole query as well, which T580 moved off it.
- The emulator held 5.9 GB of private bytes when it happened. That may point to a starved guest, but later steps passed at
  7 to 8 GB, so it is not shown either.

## Next

1. When a debug route stops answering, before any reboot: save logcat, `dumpsys activity processes`, the app's stacks
   (`kill -3 <pid>`, then `/data/anr`), `/proc/pressure`, a screenshot and the emulator's private bytes. T578b's run does this.
2. `tools/areas-part.py` does it by itself when a route times out (not built yet).
