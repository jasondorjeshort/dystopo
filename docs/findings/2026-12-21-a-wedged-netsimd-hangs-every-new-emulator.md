---
date: 2026-12-21
status: open
area: android / emulator tooling
---

# A wedged netsimd hangs every new emulator, and the tooling waits 60 minutes on it

## Question

On 2026-12-21 two verifications (T555, T530) each had an in-part reboot whose new emulator never booted, and every later
part of the sweep errored; T537's implementer could not boot an emulator in four tries. Why, and how should the tooling
notice and recover?

## What was tried

- Read the emulator, guard and sweep logs of the T530 verify (copies kept in the coordinator's scratchpad), the netsim
  client log `%TEMP%\netsimd\netsim_stderr.log` and `%TEMP%\netsim.ini`; compared them with a healthy boot's log.
- With the owner's word (2026-12-21: "Stop PID 62480"), stopped the machine-wide `netsimd.exe` by PID while no emulator
  ran, then booted a throwaway AVD with `tools/android-emu.ps1 -BootOnly` twice. Emulator 37.2.12, WHPX, the 48 GB PC.

## Result

- **Where it hangs:** after the WHPX checks the hung emulators logged `netsim startup` eight times in about 30 s, then
  nothing: no "Monitoring duration of emulator setup", no "Boot completed"; adb listed them `offline`; the qemu stayed at
  3.6 GB private (a booting guest grows to 4-5 GB within a minute) with 21 GB free. A healthy log has one `netsim startup`
  and goes on within seconds. Other tries crashed at once with exit 0xC0000005.
- **The daemon:** one `netsimd.exe` serves every emulator of the account (one `netsim.ini`); this one had run since
  2026-12-20 21:03, outliving the emulators that started it. The last client log reads "Another netsimd is running. Will
  use its config" and nothing after.
- **Test:** with it stopped, a new AVD booted in 57 s and a same-AVD reboot in 27 s, each with a fresh netsimd, which
  exited when the last emulator exited. So a fresh daemon serves; the old one had probably stopped serving new devices. Probable, not proven: the test also ran with no other emulator and no load, so "fresh netsimd" and "no concurrency" changed together; the 0xC0000005 exits kept no log. How it
  wedged is not known (force-killed emulators, `taskkill /T /F` at a part's ceiling, are the leading guess).
- **Why it cost hours:** `android-emu.ps1` waits up to 60 minutes for `sys.boot_completed` with no sign of progress
  checked, and leaves its own hung qemu holding the console after the timeout; the sweep's second try
  (`Ensure-EmulatorBetween`) then finds the ports held and refuses, so one hung boot errors every later part (19 in T530's
  verify, 9 in T555's).
- **Also seen:** a boot of the same AVD started right after `-Stop` exits code 1 in under 2 s; a 30 s pause avoids it.
  **Cause shown (T558):** on `adb emu kill` the qemu starts `cmd /C emulator -kill <qemu pid> -sleep 20 >nul 2>&1`; that
  helper inherits the log handle of `Start-Detached`'s `> log` redirect and holds `out\emulator-<avd>.log` for its 20 s.
  Measured: 3 s after the kill the qemu, `emulator.exe` and their cmd were gone, the log would not open for write ("being
  used by another process"), cmd's own redirect to it exited 1 with that message, and the boot exited 1 in 2 s; the helper
  (an `emulator.exe` under a cmd whose parent is the qemu) ended 20.4 to 20.6 s after the kill and the log opened again.
  Not the old instance's processes, and not the AVD.

## T558 (2026-12-21)

`tools/android-emu.ps1` now has the three parts of Next (docs/reference/android-emulator.md, "A hung boot and netsimd"):
the netsimd rule before every boot, the boot watchdog, and the stop and one retry of a failed boot; `-Stop` waits for the
qemu, `emulator.exe` and the kill helper (about 21 s), and a boot waits for its log to open. Measured on the 48 GB PC:
- A forced hang (`-TestHangBoot`, the AVD's own qemu started paused with `-qemu -S`) was called hung at 184 s and, on the
  retry, at 183 s: one `netsim startup`, adb `offline`, private 3.6 GB with no growth; the qemu and `emulator.exe` were gone
  by PID and the console ports free and the serial gone from adb 0.1 s after the stop.
- Healthy cold boots of an API 35 AVD: 27 s each with no other emulator (adb `device` at 17 s, private 3.6 to 3.8 GB at
  boot completed), and 28 s (adb `device` at 13 s, 3.6 to 4.1 GB) while another verification's sweep ran its `a11y` part
  on a second emulator; a boot of the same AVD right after `-Stop` booted in 27 s.
- With that sweep's emulator up, the forced hang was called hung at 184 s and the script exited 5, 3 min 7 s after its
  start, with: `boot of dystopo35-T558h on emulator-5648 hung (attempt 1 of 2; exit 5); the netsimd reset is not allowed:
  netsimd pid 64940 (started 2026-12-21 08:30:20) not reset: emulators run (emulator-5604 (dystopo35-T530v, owner
  sweep-...); pid 54180 (emulator.exe); pid 61828 (qemu-system-x86_64-headless.exe)); drain them, then the next boot
  resets it`; its ports were free and its lock gone, the other emulator untouched.
- **The log line is a late sign.** The emulator's own lines reach the log in chunks: polled every 2 s, the log held 145
  lines (up to the netsim `Args` dump) until 24 s, when "Monitoring duration of emulator setup" arrived together with "Boot
  completed". The netsim lines are written by their own logger at once. So a hung log ending after the netsim lines does
  not show that the emulator stopped there: the hung emulators were killed with `taskkill /F`, which loses what was not
  yet written. The eight `netsim startup` lines (one in every healthy log) stay the evidence pointing at netsimd.
- netsimd runs as a child of the qemu that started it. A force stop by PID of this task's own qemu and `emulator.exe`
  (as a part's ceiling does) took its netsimd down within 5 s, with no other emulator up, so a leftover daemon could not
  be made on purpose and the real reset was not run; how 62480 outlived its emulators for ten hours is still not known.

Status stays open: the netsimd cause is probable, not shown. A hung boot now costs about 3 minutes and frees its ports
instead of 60 minutes and every later part; the next wedge's verdict line and `netsimd:` line are the evidence to read.

## Next

T558 (wave 60): in `tools/android-emu.ps1`, stop a leftover netsimd before a boot when no emulator is running; a boot
watchdog that calls a boot with no progress hung after about 3 minutes instead of 60; on a hung or timed-out boot, stop
the script's own qemu and emulator by PID and retry once.
