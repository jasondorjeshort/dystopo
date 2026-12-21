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
- **Also seen:** a boot of the same AVD started right after `-Stop` exits code 1 in under 2 s (the old instance is still
  shutting down); a 30 s pause avoids it.

## Next

T558 (wave 60): in `tools/android-emu.ps1`, stop a leftover netsimd before a boot when no emulator is running; a boot
watchdog that calls a boot with no progress hung after about 3 minutes instead of 60; on a hung or timed-out boot, stop
the script's own qemu and emulator by PID and retry once.
