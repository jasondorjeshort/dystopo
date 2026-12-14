---
date: 2026-12-13
status: open
area: sweep network and update parts, emulator networking
---

# The network and update parts fail only inside a full sweep

## Question

Wave 57's closing sweep (`sweep-20261213-w57`, from db7c4a70) and its counted rerun after T490
(`sweep-20261213-w57-rerunA`, from 1f1eeed9) were both red, identically, in two parts that passed at wave 56's close
on the same PC:

- `network`, step `download-killed`: "the download did not reach 3.0 MB in 120 s (last: Downloading: 0.0 MB of 104.1
  MB)"; the `setup` step against the same server had passed a minute earlier ("Connected: 1 map").
- `update`, step `wrong-checksum`: the app said "The update check did not work" instead of refusing the checksum; its
  updater log reads `java.net.ProtocolException: unexpected end of stream` at `Updater.download` while it fetched the
  68 MB test APK from the sweep's mock releases server (`MockReleases`, `tools/android-ui.py`).

Is it the app, the sweep's tooling or the host?

## What was tried

A Sonnet investigation (2026-12-13), read-only on tracked files:

- `git log v0.1.56-alpha..1f1eeed9` shows no change to the updater or the pack download path; the network part's
  stall proxy and the mock releases server are plain Python HTTP code unchanged in wave 57.
- Neither transfer leaves the PC: the network part's app reads the host's LAN address (the stall proxy in front of the
  sweep's own server, which serves the Rainier packs from its own `out/`); the update part reads `10.0.2.2`. No
  redirect, no upstream fetch; the connections were seen host to host in `netstat`. Windows Firewall and Defender
  (the only antivirus) passed the same transfers; two OS updates landed after wave 56 and did not stop them.
- `sweep.ps1 -Only network,update` and `-Only background,network,update` at 1f1eeed9, each on a fresh emulator: both
  green (`network` 475 s and 330 s, against wave 56's 332 s; `update` 481 s and 609 s).

## Result

Not reproduced in isolation, so the cause is something only a full sweep has: state an earlier part leaves (wave 57
added `features-routes`, T473, ahead of these parts), an emulator up and rebooted for hours, or host load. In both
failing sweeps `network` and `update` ran with no emulator reboot before them; at wave 56, and in the second isolated
run, `update` was rebooted first. Confidence in any one cause is low.

The owner ruled the two parts green by hand for v0.1.57-alpha (2026-12-13: "Release now"), from the two isolated runs
at the release commit.

## Next

Run the parts from `features-routes` through `update` in sweep order (about 1.5 h), halving the list while `network`
stays red; before the failing step save `netstat -ano` for the sweep's ports and `adb logcat -d` while it stalls (the
failed frame only shows "Downloading 0%"). Then fix the part that leaves the state, or reboot before `network`.
