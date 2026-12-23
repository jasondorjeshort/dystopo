---
name: release
description: Publish an alpha release of the Android app from main (tag, draft from the release workflow, verify and install from the draft, hand-written notes, publish), or build the same release locally when Actions cannot run. Use after a green post-wave sweep, when asked to release or publish, or when a draft must be checked or replaced.
---

# Release

Moved from `CLAUDE.md` (Android, "Publishing (owner's policy, 2026-10-10)") in T84. The policy (alpha
after every green sweep without asking, GitHub Releases, universal APK only, one key forever, Google
Play for beta) is ADR 0024. The coordinator decides and announces the release, tags and publishes;
everything that builds, downloads or installs is an agent's (ADR 0026). Release build and signing
facts: `docs/reference/android-release.md`.

## Policy in one paragraph

Republish regularly: during alpha the channel is GitHub Releases only (universal APK, in-app updater).
Beta (decided 2026-10-11): Google Play, starting with closed testing, under one developer registration
the owner makes once (a Play Console account; its identity check also covers Google's developer
verification for sideloaded installs), with our own key kept under Play App Signing; sideloading is a
short-lived alpha arrangement. The coordinator publishes at the end of every wave once the sweep on
main is green, without asking again. Green is the summary's `verdict` (T481, ADR 0024's amendment of 2026-12-11): exit 0,
known-red and flaked parts included; exit 3 (tool reds alone) waits for the counted rerun of those parts; exit 1 needs a fix.
Green does not say every step ran: quote each part's `skippedSteps` (the step and its reason) beside the verdict, in the log entry too (T557).
Leaving beta (the first post-beta release): set the scale bar's zoom label off by default (`ScaleBarSettings.ZOOM_LABEL_DEFAULT = false`, T346; the owner, 2026-11-22).

## Steps

Three tiers (ADR 0076): normal (the closing sweep first), fast (only the sweep parts the changes reach) and urgent
(`check` only); every tier keeps every step below. Pick the fastest that meets the owner's time; after a faster one
the full sweep runs the same day, and a red ships as a follow-up release.

The hold on `main` stands from the closing sweep through step 6 (set it here when no sweep set it); the
coordinator clears it once the release is published (`gh release view` read) or abandoned with its tag
deleted (`wave` skill, A hold on main). The hold refuses its setter's pushes too: the coordinator clears it
for the CHANGELOG push of step 1 and sets it again on that commit before tagging.

1. Cut the CHANGELOG section before tagging.
2. Tag `v0.<minor>.<patch>-alpha` on main (patch bumps per wave; the minor bumps when the owner calls
   a milestone), push the tag, and let `release.yml` build the draft (the version name is the tag, the
   version code the commit count, so every build updates over the last).
3. An agent downloads the universal APK from the draft itself (alpha releases ship only the universal
   APK, owner's policy 2026-10-11; per-ABI files return at beta or once a server picks the ABI) and
   checks the certificate (`apksigner verify --print-certs`: "CN=Dystopo release", fingerprint
   `47:31:38:10...`), the version (`aapt dump badging`) and `SHA256SUMS.txt`.
4. The notes: a script writes the mechanical sections, the coordinator the two blocks (T297). T259: the sweep
   run with `-Prev <the last release's sweep folder>` wrote `changes.png` (every screen that changed, before and
   after); view it, copy it as `dystopo-<tag>-changes.png` and attach it to the draft first (`gh release upload
   <tag> <that file>`), so the Files list names it. Then:
   - Run `python -I tools/release-notes.py <tag> --sweep <the release sweep's folder> [--changes <a rebuilt
     changes.json>] --out <notes.md>` (`JAVA_HOME` set). It reads the draft's assets and `SHA256SUMS.txt` through
     `gh` (a checksum that disagrees with an asset's digest exits 3), the sheet's counts from `summary.json`
     `changes` or `--changes` (a sheet rebuilt without some pairs), the CHANGELOG section and the previous
     release's notes, and the open test entries of `docs/operator/` (T549), and writes the opening's fixed sentences, Install on a phone, Files, Checksums and licences
     and the certificate line whole. It runs `PrivacyCheck` on its output and exits 1 on a hit.
   - Write the marked blocks: `to-test` (T549; only when an open "Test on the phone:" entry of `docs/operator/` is
     due by this tag, and then at the very top: cut its prefilled lines to one to three, each "do X, expect Y" in a
     phone user's words; the entries stay until the owner reports, the release deletes none), `what-changed` (the opening's last sentences, then "What changed": keep the
     sheet's line with its link and counts, or the no-sheet line, add what the sheet shows, rewrite the CHANGELOG
     items for a phone user; `hint:` comments name the sweep's red, retried and left-out parts) and `known-limits`
     (the previous notes' limits carried with "Still from <prev>:": strike what landed, add this build's, fill in
     the draft-check line; only the last five releases' "Still from" lines are carried, older ones sit in an `older-limits` block
     after the end marker: move each back or delete it). Every entry of `tools/sweep-known.json` the release sweep read as
     `known-red` (`summary.json` `knownRed`, each part's `known`) is a known limit, named with its finding (T481).
     Delete the marker and hint lines, and that block.
   - Scan again: the same command with `--check <notes.md>` in place of `--out` must exit 0 (the notes equal the
     script's outside the blocks, no marker left, `PrivacyCheck` clean; 4 names the first line that differs).
5. **Install from the draft before publishing** (T81; one sweep run since T400): one agent runs, from a
   checkout at the tag, `powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -FromDraft <tag> -Avd
   <a new AVD name>` (plus its ports, `-DataDir` and `-WaitForSlot` as its brief gives them). The sweep
   downloads the draft's APKs and `SHA256SUMS.txt` with `gh` and refuses the run unless each hash matches,
   installs them as published (never re-signed; `apk\apks.json` has the hash, the certificate read from the
   file, `47:31:38:10...`, and the version), and runs `device-boot`, `upgrade` (from the release published
   before the tag: track, trip, pack and setting survive), `features`, `features-sky` and `apk-strings` on
   a fresh AVD with the sweep's own setup (the debug build beside the release with its location grant, the
   Rainier packs, the sprite, the Sync step's server); an AVD that exists already is refused, and so is
   `update` (it needs a build of the tree). The agent reports `summary.json`'s parts and the wall time and
   views the sheet. When a phone is connected over USB (`adb devices` lists a serial that is not `emulator-*`)
   the same agent also runs `python -I tools/android-firstrun.py --serial <phone serial> --apk <the
   draft's arm64 APK> --server <LAN server> --until test` and `android-ui.py features --serial <phone
   serial> --apk <the draft's arm64 APK>` on it (the steps that inject fixes through `adb emu geo fix`
   work only on emulators; on a phone the track step needs a real fix, so a failed track step there is
   reported, not blocking).
6. Only then `gh release edit <tag> --notes-file <notes> --prerelease --draft=false`, and confirm from
   the remote (`gh release view <tag>`).
7. The push (T549): once step 6's read shows the release published, the coordinator itself (the main session,
   never an agent) calls `PushNotification` with one line under 200 characters and no markdown: the version, the
   one or two `to-test` items shortened, and the release link (`https://github.com/jasondorjeshort/dystopo/releases/tag/<tag>`).
   It reaches the phone only while Remote Control is connected and is skipped when the owner is at the terminal; the
   push that always arrives is GitHub's own release notification (`docs/reference/release-realism.md`, The release
   notification).
8. Record the release in the planning log and the README status line.

A draft that is superseded before publishing is deleted together with its tag.

## When the workflow cannot run

2026-10-11: GitHub Actions billing stopped every job (finding
`docs/findings/2026-10-11-actions-billing-stopped-release.md`). An agent builds the same release
locally:

1. `git worktree add --detach ..\dystopo-rel <tag>` (no key copied: the build signs with the debug key; T293).
2. `./gradlew licenseCheck :androidApp:assembleRelease :server:installDist :devtool:installDist -PdystopoVersion=<tag without v> -PdystopoVersionCode=$(git rev-list --count HEAD)`,
   then re-sign the universal APK with the key where it lives: `powershell -ExecutionPolicy Bypass -File
   tools\sign-release.ps1 -Apk androidApp\build\outputs\apk\release\androidApp-universal-release.apk`; its
   `certSha256` must read `47:31:38:10...` (exit 2: no key in the main checkout).
3. Name and zip the assets as the workflow's "Collect artifacts" and "World tour contact sheet" steps
   do (`dystopo-<tag>-universal.apk` only during alpha, `dystopo-server-<tag>.zip`,
   `dystopo-devtool-<tag>.zip`, `NOTICES.md` from `notices.py --out`, `version.json` as the workflow
   writes it (T83: tag, versionCode, versionName, apk, sha256 of the universal APK), `SHA256SUMS.txt`,
   then the world tour sheet: `devtool tour --zooms 9`, its `out/tour/contact-sheet.png` copied as
   `dystopo-<tag>-world-tour.png` and its checksum appended to `SHA256SUMS.txt`). There is no device
   tour sheet among the assets (T111): the notes link the repository's
   `docs/images/android-tour-sheet.png`, as the workflow's notes template does.
4. `gh release create <tag> --draft --prerelease --verify-tag --notes-file <notes> out/release/*`, then
   verify from the draft and publish as usual (steps 3 to 8).
5. Delete the worktree afterwards (`git-guard` refuses `git worktree remove --force`: delete the directory,
   then `git worktree prune`).

Traps found by the dry run on a fresh Windows PC (2026-10-25, `docs/reference/machines.md`):
- PowerShell splits an unquoted `-PdystopoVersion=0.1.13-alpha` at the first dot (`Task '.1.13-alpha' not found`):
  quote the argument, or run the line from bash or `cmd /c`.
- Git Bash has no `zip`: build the zips with Python `zipfile` and forward-slash entry names (`Compress-Archive`
  writes backslashes). `python3` may be the Store stub: use `python` for `notices.py`.
- The `upgrade` part of `android-ui.py` also needs `out\sprite.json` (`devtool sprite`) and both Rainier packs
  (`rainier-dem.pmtiles`, `rainier-outdoors.pmtiles`) in the `out\` of the tree it runs from; without the
  outdoors pack `create-data` fails ("no route card").
- A fresh machine has an empty `cache\`: the world tour downloads about 73 MB first.
- Planetiler fetches the 931 MB water-polygons zip from osmdata.openstreetmap.de before it starts, even for
  an area that touches none (Rainier), and that host can run at 70 to 130 KB/s. Pre-fetch it with parallel
  `curl -r` range requests, check it with `zipfile.testzip`, and save it as
  `cache\planetiler\water-polygons-split-3857.zip` (not `_inprogress`).
