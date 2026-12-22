---
date: 2026-12-22
status: open
area: android / emulator, device tour
---

# The app can be gone after the tour's quiet wait on a busy new emulator; what ends it was not caught

## Question

Two of T554's verification tours stopped before their first view: `GET /health` was dropped and logcat had no
`debug server on port` line. Did T554's change end the app, or the machine?

## What was tried

- The two runs' `setup.quiet` windows read again (cores the device used besides the app, and the app's own).
- The same boot and tour on new API 35 emulators with every logcat buffer streamed from the boot, the app's pid watched and
  `dumpsys activity exit-info` read at the end: the branch twice, origin/main (983559cd) twice.

## Result

- The process died inside the wait: its CPU fell from 2 to 3 cores to exactly 0.00 about 85 to 100 s after its start, and
  stayed there (a resting app reads 0.02 to 0.09). `wait_quiet` took that for a quiet device. No launch crash was saved.
- **The reason is not known.** No logcat or exit record of the two runs was kept, and none of the runs made for this finding
  lost the app: in all four the process first toured lived to the end, through waits of 137 to 193 s.
- The guest is overloaded then, whichever APK runs: three of the four boots had 5 or 6 ANRs in the system's own apps (Google
  Play services; Messages once), one of them on origin/main, and the app's main thread skipped up to 907 frames. In one a
  "Messages isn't responding" dialog lay over the app and failed the tour's `planScrollDescribed`.
- The system can kill the app on a busy new emulator without T554's change: on T533's branch the same day, on a busy new emulator, the system
  logged `ANR in` the app, "failed to complete startup", and killed it as `bg anr`. That was during its start, earlier than here, so it shows a possible cause, not the cause of these deaths.
- T554's change adds one index look-up and, on a hit, one cache read to a render job, on the thread that would render. No
  logged lock wait of the runs goes through it. That makes it an unlikely cause; it does not rule it out.

Changed in the tools: the quiet wait ends when the app's process goes away, and the tour then fails with the system's reason
for that pid and saves the whole logcat beside its output (`setup.appGone`, `<out>-app-gone-logcat.txt`). Tried on a device by killing the app in the wait: noticed after 6.5 s, with
`reason=2 (SIGNALED) status=9` and the `am_proc_died` line.

## Next

1. The next tour that loses the app names the reason; take it from there. An `ANR` or a native crash in the app itself is a
   product finding; a `bg anr` beside ANRs in the system's apps is the guest.
2. Worth trying in `android-emu.ps1`: wait for a quiet guest before the app's first start, not only before the first view.
3. A system "isn't responding" dialog over the app: the tour could name it instead of failing the check beneath it.
