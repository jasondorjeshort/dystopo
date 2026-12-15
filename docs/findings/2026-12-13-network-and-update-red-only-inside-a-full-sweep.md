---
date: 2026-12-13
status: resolved
promoted_to: docs/reference/release-realism.md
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

T511 (2026-12-14/15, wave 58, on `main` after T492 and T498, dorje-pc, one fresh AVD per run): first the parts learned
to save their evidence at such a failure (`release-realism.md`: the host's `netstat` lines for the part's ports, the
guest's sockets and doze state, `logcat -d`, the stall proxy's bytes per connection, the mock's bytes sent per file).
Then `sweep.ps1 -Only` runs, each with free RAM, CPU and the other lane's processes logged every 20 to 30 s:

| Run | Parts | PC | network | update |
|---|---|---|---|---|
| 1 | features-routes to update | quiet (lane A held; free RAM min 11.6 GB, CPU median 57 %) | ok, no reboot before | ok, rebooted before |
| 2 | release to update | quiet (14.5 GB, 58 %) | ok, no reboot before | ok, rebooted before |
| 3 | the whole order to update | quiet (11.5 GB, 49 %) | ok, rebooted before | ok, no reboot before |
| 4 | features-routes to update | loaded: another task's `gradlew check`, then its emulator (7.0 GB, 68 %) | ok, rebooted before | **red**, no reboot before |
| 5 | update, first fix | load ending (8.4 GB, 72 %) | | ok, two steps 120 s slow (connection reused) |
| 6, 7 | update, fixed | loaded: a `gradlew check` loop and a second emulator (6.7 GB, 80 %; 7.6 GB, 77 %) | | ok, 422 s and 428 s of steps |
| 8 | features-routes to update, fixed | quiet (13.7 GB, 43 %) | ok, no reboot before | ok, rebooted before; 383 s of steps |

Wave 56's sweep, the T498 verification (`network` ok after a reboot) and runs 1 to 3 had `network` green with and
without a reboot before it, and the reds in runs 2 and 3 (`features-sky`'s known `sky-agree`, `a11y`'s flaky
`download-card-over:1.0` entry) were other parts'.

## Result

**update: host load, the emulator's user-mode network, and the mock closing first.** Run 4's `wrong-checksum` failed
as wave 57's did ("The update check did not work", `ProtocolException: unexpected end of stream` at
`Updater.download`, 4 s into the 68 MB APK). The mock had written all 68,400,096 bytes with no write error, and
`netstat` held only `TIME_WAIT` on the mock's port (`127.0.0.1:<BasePort+7>`): the host side sent everything and
closed first, and the guest's stream ended early inside the emulator while it still buffered the body. Three quiet
runs never cut it; no earlier part's state and no missing reboot is needed for it (run 3 ran `update` with no reboot
before it, green). Fix (tool side, `tools/android-ui.py` `MockReleases`, T511): every answer says
`Connection: close`, and after a file's body the mock waits for the app to close (`linger_until_closed`, at most
120 s) instead of closing first. App side, filed for later: `Updater` classes a `ProtocolException` as `OTHER`, which
gets no retry, so a phone whose network truncates the APK sees "did not work" at once.

**network: not reproduced** in four runs, one of them loaded; wave 57's stall (0.0 MB of 104.1 MB in 120 s) stays
unexplained. If it comes back, `download-killed-netstat.txt`, `-guest.txt`, `-logcat.txt` and the step's `proxy`
(whether the app's request reached the proxy and how many bytes went down) say which side held it.

The owner ruled the two parts green by hand for v0.1.57-alpha (2026-12-13: "Release now"), from the two isolated runs
at the release commit.
