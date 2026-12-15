---
date: 2026-12-14
status: open
area: sweep / part ceilings and the in-part reboot
---

# A part's ceiling killed the reboot's adb, not the part; the orphan drove the next run's emulator

## Question

T500's first verify (wave 58) timed out in features-sky. Its second verify, two hours later on the
same AVD and serial, failed every features-sky step at once: the guest's screen black, neither the
release nor the debug package installed, though `device-boot` had installed the debug build minutes
before and the emulator process never stopped. Then removing the verify worktree was refused: a
process held it. Why?

## What was tried

- `tools/verify-task.ps1 -Mapped -SweepParts features-sky` on dorje-pc, emulator-5670 (AVD
  `dystopo35-T500v`), while another task's full verify sweep ran on emulator-5674.
- Read the first verify's `sweep.out.log` and `verify-summary.json` (`<repo>/out/w58/scratch/T500-v/verify/`).
- `tools/worktree-remove.ps1` on the verify worktree; the holder looked up by PID
  (`Get-CimInstance Win32_Process`): its command line, parent and creation time.

## Result

- The first verify's features-sky ran 3116 s wall time with five in-part reboots (T492's reboot hook)
  and hit its 2100 s ceiling. The sweep's note: "timed out at its ceiling of 2100 s: adb.exe (PID
  20692) and its process tree killed by PID (taskkill /T: none reported)". The PID the ceiling acted
  on was an `adb.exe` (already gone), not the part's `python -I tools/android-ui.py features
  --features-half sky --serial emulator-5670 ...`.
- That python process lived on: created 18:15:49 at the part's start, still running at 20:40, its
  parent gone, holding the verify worktree (the refused removal). No other process from the run was
  left.
- The second verify booted a fresh emulator on the same serial at about 19:56. Every features-sky
  step then saw a black guest with no package (17 identical black failure frames, `texts: []`,
  `Activity class ... does not exist`). The orphan, still stepping through its own run against
  emulator-5670, is the likely cause: its steps install, clear and uninstall packages on that serial.
  Its log was not kept, so this link is inferred, not observed; the judge of verify-2 had ruled the
  machine (about 80%) before the orphan was found. Main's commits between the two verifies were
  docs only.
- Later the same day (verify-3, same head, a fresh verify worktree and emulator, the orphan stopped
  before it): features-sky failed identically at `install-map`, with no orphan. So the orphan was not
  the cause of verify-2's empty guest; that cause is open on the T500 lane. The orphan and the
  wrong kill stand as observed.
- Inference about the code: the program a part's ceiling kills (`tools/sweep.ps1` ~`:273`, `Stop-Tree`
  at ~`:718`) is the last one started through the timed runner, and the in-part reboot's `adb`
  calls replace the part's own program as that "last one".

## Next

- In `tools/sweep.ps1`, keep the part's own process (the `android-ui.py` PID) as what the ceiling
  kills, separate from the reboot's `adb` calls; a test that a part with a reboot inside it, killed
  at its ceiling, leaves no child (the `-InjectHang` path of T191 plus a reboot).
- Until then: after any part that times out, look up its `android-ui.py` by the serial in its
  command line, confirm its creation time, and stop it by PID before the next run uses the serial.
