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
- **A second hang, caught the same day in T568's device run: the emulator's graphics, not the app.** `POST /camera` did not
  answer in the step `tickstall`, two minutes after a boot. In both stack dumps, 11 s apart, the app's main thread waits in
  `HardwareRenderer.setStopped` for Android's render thread, and that thread sits in `eglInitialize` >
  `rcGetHostExtensionsString` > `qemu_pipe_read`: its first question to the PC's side of the emulator's graphics, never
  answered. It spun there (29 s of processor time, the guest's `cpu some avg10` at 94%). Android's system UI and another
  system app had been reported as not responding (`am_anr`) from 20 s after the boot, before the step began, and
  `screencap` gave an empty file. The emulator held 4.3 GB of private bytes; 1.5 GB were available in the guest.
- Whether the first hang was the same is not known: it came in the middle of a run, when the app had drawn for minutes,
  and not at its first drawing after a boot.

## Next

1. When a debug route stops answering, before any reboot: save logcat, `dumpsys activity processes`, the app's stacks
   (`kill -3 <pid>`, then `/data/anr`), `/proc/pressure`, a screenshot and the emulator's private bytes. T578b's run does this.
2. `tools/areas-part.py` does it by itself when a route times out (not built yet; T568's run has a script that does).
3. A boot counts as good only when a real screenshot has come and no `am_anr` names the system UI; else the emulator is booted
   again. T568's run does this now. It belongs in the shared boot of `tools/sweep.ps1` before the block alpha's sweep.
