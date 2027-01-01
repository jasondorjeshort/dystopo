# The post-wave sweep as one command (T71). Runs, in order:
#   check        ./gradlew check (T105: once more after :androidApp:clean with --no-build-cache when a unit-test compile
#                reports Unresolved reference, the stale build state of the 2026-10-14 finding; steps.tsv says so)
#   server       ./gradlew :server:installDist
#   notices      python -I tools/notices.py --check (after check, which writes the licence reports it reads)
#   roads-fitness T436 (no device, network): layer B's fitness line (ADR 0073 task 5): tools/roads-fitness.py run surveys the
#                z7 tiles of the Seattle to Yakima box with devtool roads-survey under the source's build stamp and judges
#                the survey against tools/roads-b-baseline.json: red on a change outside its bands, the steps.tsv note
#                naming the verdict ("regression" on the baseline's build, "new build: re-baseline" on another)
#   tour         devtool tour --zooms 9,12 over the public areas of areas.json (never devtool.local.json's)
#   demo-static  demo-check.py --views-file tools/demo-tour.txt against tools/demo-server.py (static page)
#   demo-serve   the same tour against devtool serve (pack mode: the phone style, the Android stand-in)
#   live         demo-check.py against devtool serve --live: one view per elevation source, |src= checked
#   sync-sim     sync-sim with clock skew, crash-restarts and paged pulls, 20 seeds
#   route-sheet  T289 (no device): tools/route-diff.py run plans every line of tools/route-sheet.txt (the six public drives
#                under time, fuel and quick, the rainier hikes and the ride) with devtool route on this checkout's out\
#                packs: route-sheet\<name>.png (the route on its map), .gpx and .json; a line whose pack is not in out\ is
#                skipped by name (in a worktree the montblanc pair and its graph are copied in like the Rainier packs,
#                T299), a route not found fails the part. The nightly tools/sweep.sh does not run it.
#   device-boot  android-emu.ps1 -Build on a fresh emulator (own AVD, console port and host port). T105: the debug
#                build's server is the sweep's own (-DeviceServer: live, its serve --live on -BasePort+2 as 10.0.2.2, or
#                direct, none), set before the app's first start and named in steps.tsv; never the build's default 8765
#   device-tour  android-check.py --views-file tools/android-tour.txt --server <the same> (twice by default; token from
#                logcat; T105: the first view waits until the device's load besides the app has settled)
#   probe        android-probe.py
#   startup      (T268, debug build, after bothunits) the launch budget: tools/android-startup.py --warmup 1 --launches 9
#                (cold; T306: the warm-up is measured and left out of the medians) over a
#                seeded store (52 synthetic tracks through POST /tracks/import, the Rainier packs), each stage's median of
#                GET /debug/launch, the first frame's and the map drawn's against tools/launch-budget.json: red on a median
#                over its ceiling or a StrictMode kind a stage's declared work does not allow. Report startup.json; the
#                table in summary.json. Runs after the reboot check every device part gets (-EmuRebootGB), and seeds after it.
#                T454: the budget is the PC's (android-startup.py --which-budget, startup-budget.json: tools/launch-budget-<label>.json
#                for the label DYSTOPO_MACHINE or machine.local.json gives, launch-budget.json with none); a PC with none of its
#                own skips with the reason, or reads red (no-budget) once tools/startup-judged.json counts two skipped closes.
#   a11y         (T270, debug build, after startup) tools/android-a11y.py at font scales 1.0 and 2.0: every screen's clickable
#                nodes under 48 dp of touch area, unlabelled, duplicate or overlapping, text outside its bounds, low contrast,
#                the map's controls left under a screen, from GET /semantics, uiautomator dump and a screencap; red only on a
#                finding tools/a11y-baseline.json does not list. Report a11y.json, the outlined frames and a11y/a11y-sheet.png.
#   two-maps     (T339, debug build, after a11y) tools/two-maps-part.py: the two-maps fixture (two overlapping Rainier maps,
#                tools/two-maps-fixture.py) in place of the phone's maps, and at four places with the network off and on the
#                answers of /firstrun, /online, /areas/rows, /packs, /debug/startup, /horizon and /panorama: two-maps\table.json
#                (eight rows) and two-maps\raw\. Red on a row not read or a failed restore (and the fixing tasks' assertions).
#                T454: two-maps-fixture.py restore runs before the part and after it whatever its exit (a kill by PID skips the
#                part's own restore): two-maps\restore-before.json and two-maps\restore.json; table.json's memory traces the
#                emulator's private bytes and the app's PSS after each collector.
#   areas        (T571, debug build, after two-maps, the last debug part) tools/areas-part.py: the offline areas kept as tiles,
#                over Rainier from a server of its own (T610: -BasePort+8, cut off from the public map host, of the swept commit's devtool; refused without one): a 5 km circle at Full, one of two overlapping circles removed, the
#                held z14 view opened cold with the network off, a circle cleared, downloaded again and read after a kill (T593). Report areas.json (one entry per step), pictures in areas\.
#                Skipped with -DeviceServer other than live: the part never reads the public map host.
#   bothunits    (T139, T129's follow-up; T147: in every device sweep, -NoBothUnits leaves it out) android-ui.py bothunits: the scale bar's Both units choice set on
#                the sweep's emulator (debug build) reaches a second one through a sync peer and back. The second emulator
#                is booted on the matrix pattern (AVD <Avd>-b, console -MatrixEmuPort, default -EmuPort+2, debug forward
#                -Port+2, the same debug build) and stopped and deleted afterwards; the peer is the standalone server on
#                -BasePort+3 (all interfaces; 10.0.2.2 to both emulators). A second emulator that does not start is a
#                skip with its reason in steps.tsv and summary.json, not a failure. JSON bothunits.json, screenshots of
#                both phones after each carry in ui\bothunits\.
#   release      android-release.ps1 -Build -Port: the release smoke tour, tiles 401 / debug 404 without a token
#   first-run    T79: the release build from a fresh install with no map and no assets, driven only by taps
#                (tools/android-firstrun.py): Settings > Sources with the host's LAN address and the sweep's own
#                server (the standalone server on -BasePort+3, bound to all interfaces), Test shows the catalog count,
#                "Download the map around me" at a mock fix at Rainier, a map with contours; then a second fresh
#                install imports the Rainier pair through the system file picker. Screenshots in first-run\.
#                T91: then the same release with no server (android-firstrun.py --direct: the map straight from the
#                public sources at Rainier and Mont Blanc, mobile data only, the phone's own download, offline);
#                its report is first-run-direct.json, screenshots in first-run\direct\.
# T81, release realism (tools/android-ui.py; everything on the RELEASE build by taps unless noted):
#   routes       (debug build, after the device tour) tools/routing-tour.txt: public routes, distance, ascent, trails
#   search       (debug build) tools/search-tour.txt: each query's expected top hit
#   apk-strings  (no device) every string in the release APK through PrivacyCheck: no private term or local pair
#   features     search, a route kept as a trip (T105: the route card with its line and the kept trip's line in
#                screenshots), the Routes list, a recorded track, GPX export, sync with the sweep's server, the sync
#                sheet, the Share screen, Settings; T288: Plan drives for and its help, then a drive under each of its
#                values on the montblanc pair (this checkout's out\, else -DataDir's by path; rainier without it); no crash
#                T353: install-map to drive (android-ui.py features --features-half map), screenshots in ui\features\.
#   features-sky T353: the rest of the features steps, after its own install-map: the Horizon view, the Panorama, the
#                List view, Flight tracking's rows and the Horizon view's Flights (--features-half sky; ui\features-sky\)
#   features-routes T473: after its own install-map, the route network built under the download's notification
#                (route-build-notified, about 620 s, on the debug build: the rainier area downloaded from the UI parts'
#                server, --server; --features-half routes; ui\features-routes\). A part of its own: it took features
#                past its 2100 s ceiling, and at features-sky's end the emulator grew past the guard's 12 GB.
#   recenter    T105 (T93's follow-up): pan away from the fix, one tap on Recenter, the puck back where it was
#   diagnostics  T154 (T143's follow-up): Settings > About and advanced > Diagnostics on the sweep's release build (the
#                release key, Gradle's in the main checkout, tools\sign-release.ps1's from a worktree, T293): every line, the max heap equal to dalvik.vm.heapsize,
#                Copy report, Refresh, then after a force-stop "Last session" names how it ended. Screenshots in ui\diagnostics\.
#   upgrade      the previous published release (-PrevRelease, default the latest on GitHub) with a track, a trip,
#                the pack and metric units, then this build installed over it: all of it survives. T91: the
#                downloaded APK is pinned (tag, file and SHA-256 in ui\previous\previous.json) and must match its
#                release's SHA256SUMS.txt, else the part stops (the update part checks its copy the same way).
#   permissions  location denied and allowed from the system dialog, notifications at the first recording
#   background   recording through forced doze with the app in the background
#   network      the emulator throttled, the server killed mid-download and (through a stall proxy) mid-sync,
#                then retries once it is back
#   update       T83, the in-app update: the previous published release with data, then this build over it, both pointed
#                at a mock releases API (127.0.0.1:-BasePort+7): a lower release quiet (this build's start-up check asks
#                the mock although the previous release checked minutes before, T99), a wrong SHA256SUMS.txt and an APK
#                signed with a throwaway key refused, a second build of this commit (versionCode +1, built here) offered
#                on the map and installed through the system installer by taps, data intact; the real GitHub API read
#                only. Screenshots in ui\update\ (on the sheet), the app's DystopoUpdate log in ui\update\updater-log.txt.
#   matrix       (-Matrix only) font scale 2.0 and dark mode on the sweep's emulator, then fresh emulators per
#                -MatrixDevices entry (default: the minimum API 26 phone, an API 35 tablet in German), each
#                checked with android-ui.py matrix and deleted afterwards
# T303, the owner's phone (-Phone <serial>, opt-in; after the emulator parts, on that serial, with the debug build only):
#   phone-attach       the serial must be listed by `adb devices` as `device` (else this step fails and names why, and the
#                      phone parts after it are skips); it must not be the sweep's own emulator. Reads the model, Android
#                      and the release install's facts (installed, versionCode, first install and last update times, and
#                      where `su` works, as on an emulator, a digest of its data files' listing) into phone\attach.json.
#   phone-install      builds the debug APK when no device part did, checks with aapt2 that its package is the debug
#                      build's own (<release id>.debug), `adb install -r -g` it (a debug build signed by another key is
#                      refused by name, never uninstalled) and pushes the Rainier map files to the debug app (run-as).
#   phone-tour         android-check.py --views-file tools/android-tour.txt --server none --fix <Paradise>: the fix is sent
#                      as POST /location on the debug port after every restart (never `adb emu geo fix`); --no-offline
#                      and --no-cards, which switch airplane mode, the font scale, rotation and density of the phone.
#   phone-startup      android-startup.py --launches 5 (cold) over the seeded store, as the startup part but reported
#                      against no budget (the ceilings are the emulator's): phone\startup.json.
#   phone-diagnostics  GET /diagnostics on the debug port (tools/android_debug.py get): phone\diagnostics.json.
#   phone-release      the release install's facts again: red when it was removed, replaced or updated during the run;
#                      a changed listing digest is a note (the owner may use the app meanwhile): phone\release.json.
# Safety as code: the phone parts' programs run with DYSTOPO_PHONE_GUARD=<serial> (tools/android_debug.py), under which any
# adb call to the phone that installs, uninstalls or clears, or names the release package or its data, is refused; the
# sweep's own adb calls to the phone go through Phone-Adb, which applies the same rule. Nothing read off the phone is
# written outside the sweep folder (out\). The debug app stays on the phone for the next run. -PhonePort (default -Port+3)
# is the host port forwarded to its debug server. summary.json gets a `phone` section and the sheet a Phone section.
# T304 (wireless debugging stalls): phone-attach also needs `adb shell echo ok` to answer within 15 s (after one `adb -s
# <serial> reconnect` when it does not); a release fact whose adb read failed is retried twice (each retry after the probe
# passes) and otherwise fails the part with "could not read" / "could not re-read the release install", never "changed";
# after a phone part that did not pass, the probe runs (with one reconnect), and when the phone does not answer the
# later phone parts are skips, "adb stopped answering", and phone-release only probes once; a part that exits non-zero
# carries its error log's last line (else its output's) in its note.
# The release build is made once with -PdystopoVersion=<describe>-sweep -PdystopoVersionCode=<commit count>, as
# release.yml does, so it installs over the published release (a versionCode 1 build cannot). T105: its APKs are copied
# to apk\ (apks.json: file, bytes, SHA-256, signedBy; T293: from a worktree, which has no key, each copy is first re-signed
# by tools\sign-release.ps1 with the main checkout's key) and every release part installs those copies, since the update part's
# second build overwrites androidApp\build\outputs\apk\release.
# and writes out\sweep-<date>\: steps.tsv, each part's log and JSON, summary.json and sheet.png (a contact
# sheet of the contact sheets) through tools/sweep-summary.py. Exit 1 when any part failed.
# T481 (ADR 0024's amendment of 2026-12-11): exit 0 when the only reds are known-red parts (tools/sweep-known.json, -KnownFile)
# and flaked ones (the device tour's timing flake: run 1 at most 1.5x its budget, run 2 clean), 1 on a product red, 3 on tool
# reds alone (a part's ceiling, a guard stop, an emulator gone, a device-class line, a harness error, the diff); summary.json's
# `verdict`, `kind` per red part and the sheet's first line say which. A tool-red sweep does not publish: its tool-red parts
# are rerun as the counted rerun (-Only <parts> -RerunOf <this folder>).
# T259: with -Prev <previous sweep folder>, then tools/sweep-diff.py: changes.png (the changed screenshots before and
# after, with the differing pixels in red; -First <screen names> puts the owner's first) and changes.json, and the
# count in summary.json's `changes`. -SummaryOnly -Out <existing sweep folder> -Prev <folder> redoes just those steps.
# T288: the diff is the step `diff` in steps.tsv; a -First name that matches no frame of either sweep turns the sweep red
# (changes.firstMissing, `diff` failed in summary.json; T481: a tool red, exit 3) until the name is corrected or a step opens
# that screen; T481: a name met only in frames T295 left out is changes.firstLeftOut, a note.
# T289: with -Prev and a route-sheet folder, tools/route-diff.py diff runs before the summary: route-changes.png (each
# changed route's old and new picture side by side with the figures and their differences, then the new routes) and
# route-changes.json; summary.json's routeSheet has the counts (changed, new, skipped, removed). A changed route only shows.
# T292, the retry: a device part whose first run failed for the machine's sake is run once more, after a reboot of the
# sweep's emulator and with a fresh ceiling. The machine's sake is the Part function's outcome code emulator-gone or
# guard-stop, or a device-class line (device offline, device not found, an adb or /sdcard "Permission denied", the guest's
# storage not ready after a boot, adb's daemon gone) in the part's note, its logs' last 100 lines or its reports' error strings; the list is
# DEVICE_LINES in tools/sweep-summary.py, which decides (--retry-check). A golden, test, assertion or budget failure, a
# timeout, a skip and a refused boot are never retried, nor is a part without a device. steps.tsv keeps both runs (the first
# line's note starts "retried once (<reason>: <line> [<file>]", the second's "the retry after <reason>, with a fresh ceiling
# of <n> s"), the first run's text files are copied to retry\<part>\ (PNGs are not), and retries.json records it;
# summary.json's `retried` lists each retry, `reruns` counts per part the runs after the first whatever the cause, and the
# sheet marks a part that passed on its retry. -RerunOf <earlier sweep folder> on a -Only rerun into a second folder counts
# its parts as reruns of that folder's (meta.json rerunOf; with -SummaryOnly it is written into an existing folder's meta).
# -DiffArgs '<words>' passes extra arguments to the sweep-diff.py call (with -Prev; double quotes keep a value whole).
# T400, the release's check of a draft as one sweep run: -FromDraft <tag> downloads the draft's APKs and SHA256SUMS.txt
# (gh release download; -DraftDir <folder> reads files downloaded earlier instead) into apk\ and refuses the run, before any
# part, unless each APK's SHA-256 is the line SHA256SUMS.txt gives it; -Apk <universal APK> takes a local file as it is.
# Either replaces the release build (Build-Release builds nothing, Release-Apk picks among those files): installed as they
# are, never re-signed; apks.json records each file's bytes and SHA-256, the signing certificate read from the file
# (apksigner verify --print-certs), the version read from it (aapt2) and from ('draft <tag>' or the path); meta.json apkFrom.
# With no -Only the parts are the release skill's step 5: device-boot, upgrade, features, features-sky, apk-strings, on a
# fresh AVD (an AVD of -Avd's name that exists already is refused: a kept emulator remembers the save dialog's folder and
# the app's state), with the sweep's own setup (the debug build of this checkout beside the release with its location grant,
# the Rainier packs and the sprite, the Sync step's server). -PrevRelease defaults to the release published before the
# draft's tag (never the draft's own release once it is published). A part that needs a build of the tree is refused before
# anything runs (update: its offered build is a second release of the tree, versionCode +1).
# -ListParts prints one JSON object and exits, running nothing:
#   {"schema":1,"machine":"<label>","times":"<record file>","parts":[{"order":1,"name":"check","device":false,"build":null,
#    "default":true,"ceilingS":2400,"phone":false,"source":"table","tableS":2400,"recordS":null,"recordBased":true}, ...]}
# one entry per part in the order the script runs them (not $allParts: startup and a11y after bothunits, apk-strings last);
# device: needs the sweep's emulator; build: "debug", "release" (the release APK) or null; default: runs in a sweep with no
# -Only (matrix is opt-in; bothunits is on unless -NoBothUnits); ceilingS: the part's ceiling as it would run (T528: the
# record and -PartTimeouts applied), source: table, record, cap or override, tableS the table's (the floor), recordS the
# record's R (null with none), recordBased false for the parts that keep the table; times null under -NoRecord.
# New fields may be added; schema changes only when one is renamed or removed.
#
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1                     # everything
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -NoDevice           # no emulator on this machine
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -Skip check,tour    # parts by name
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -Only live          # just these parts
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -Only a11y -RerunOf out\sweep-<date>   # T292: a counted rerun
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -ListParts          # T292: the parts in run order, JSON
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -NoBothUnits        # no second emulator (T147: bothunits is on by default)
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -NoDaemon -EmuMemory 3072   # T170: no Gradle daemon left running, 3 GB emulators
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -PartTimeouts update=2000      # T191: one part's ceiling in seconds
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -Only server,notices -InjectHang server -PartTimeouts server=30   # T191: test the ceiling
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -ListParts -TimesFile tools\sweep-times-fixture.jsonl   # T528: ceilings from a fixture record
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -Only server -InjectSlow server -InjectSlowS 45 -PartTimeout 30 -TimesFile <record>   # T528
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -FromDraft v0.1.46-alpha -Avd dystopo35-draft   # T400: the release's draft check
#   powershell -ExecutionPolicy Bypass -File tools\sweep.ps1 -Out out\sweep-20261214-w58 -DryRun   # T498: the data plan and the closing rule, nothing run
#
# Time limits (T191, finding 2026-10-31: one stuck child once held the sweep 9.5 h). Every part has a ceiling,
# -PartTimeout (900 s) unless the table $ceilings below (device-tour 1200 s a run, device-boot 1500, update 1500, check
# 2400, matrix 2400, a11y 1200, features 1500) or -PartTimeouts says otherwise (the release build has 1800 s of its own, not the part's); the programs a part runs are waited on with WaitForExit(ms) up to its deadline, and
# at the deadline the running program's process tree is killed by its PID (taskkill /PID <pid> /T /F), the part's
# steps.tsv line reads "timeout" with what was killed, and the sweep goes on with the next part. Cleanup after a part
# (stopping its own emulator) has 300 s of its own. Before device-boot (and the bothunits boot) the sweep waits up to
# a minute for the console port pair to be free (a just-killed emulator lets go of it slowly), then fails the part
# naming the PID that holds it; nothing it did not boot is stopped. Every boot goes through tools\android-emu.ps1.
# T528 (wave 59): the table is the floor, and a part's ceiling follows the record of its own counted times on this machine
# label: min(2 x table, max(table, 1.5 x R)), R the largest of its last three eligible runs (the rule, the record and its
# eligibility: the comment above Get-Ceiling below). device-boot, bothunits, matrix and device-tour keep the table;
# -PartTimeouts wins over all; -NoRecord reads and writes no record; -TimesFile names it. Each part's steps.tsv line ends
# "ceiling <n> s (<source>), counted <n> s".
# T375 (ADR 0070): every boot passes -WaitForSlot (default 60 minutes), so at the machine's emulator cap it waits for a
# slot, the oldest waiter first, instead of being refused: device-boot, the reboot of the sweep's emulator before a part
# (it frees its slot first and may wait for it again), bothunits' second emulator and the matrix's. The ceilings of
# device-boot, bothunits and matrix grow by the wait (one per boot), and the reboot's own 1500 s too. At the limit the
# refusal reads cap-refused on device-boot's and bothunits' lines (two sweeps that each hold one emulator and wait for a
# second end there).
#
# Ports and processes. The script starts its own servers (demo-server.py on -BasePort, serve on +1, serve
# --live on +2, for the live part and then for the debug device parts, and T610's of the part areas on +8) and its own emulator (-Avd, console -EmuPort, debug forward -Port, release probe -Port+1),
# records their PIDs and stops exactly those (taskkill /T on the recorded PID), never by name. It refuses the
# coordinator's ports (8765 for the live viewer, 8686/8687, console 5554) and any host port already listening.
# The default AVD is new each day (dystopo35-sweep-<yyyyMMdd>) and is deleted afterwards (-KeepEmulator keeps it).
#
# Data: the Rainier packs (rainier-dem, rainier-outdoors; rainier-osm optional). In the main checkout they are
# out\ itself; in a worktree they are copied (never linked) from -DataDir, default the main checkout's out\.
# T299: the montblanc pair (montblanc-outdoors, montblanc-dem) and its graph (montblanc-outdoors-graph.idx) too, when
# -DataDir has them and out\ does not, so route-sheet's drives and the features drive step run on a copy: devtool
# route writes graph and overlay files beside a pack, and a worktree's code must never write into the main out\.
# Only those files are copied, so packs of other places in the main out\ never reach a worktree.
# T498: rainier-dem-small.pmtiles is copied the same way when present (optional, never warned about). The plan (each file
# present, copied from where, or absent) is made before the sweep's folder: -DryRun prints it with the closing rule's answer,
# the parts, the server of areas and its ceiling's sum (T610) as one JSON object and exits. A closing sweep (-Closing, or an -Out folder named -w<n>) whose parts hold
# features refuses to start, "refused: driveFixtureMissing: ...", while the Mont Blanc pair is in none of those folders (the
# owner, 2026-12-11; built once per PC by hand, docs/reference/machines.md); any other sweep warns and drives on rainier.
# T594, before each device part and after every reboot: text size 1.0, the panel's own display size, upright with auto-rotate on;
# what was not normal is named on the part's line (`before a11y: found text size 2.0; set to normal`; device\screen-normal.log).
# T610, after every boot of the sweep's emulator: a whole screenshot must come and no am_anr line of the first 80 s name the system
# UI, else it is stopped and booted again, at most twice; the reasons are on the part's line, and three bad boots are an error. The
# am_anr lines of a reboot before a part are read when the part has ended; if one is there the part's result does not count, green
# or red, and it is run once more as after a lost emulator (T292). Other boots (inside a part, before a second run) wait the 80 s.
# T498, before each device part (after its reboot check): another app's error dialog on the sweep's emulator (an ANR, "keeps
# stopping", "has stopped") is closed by its Close app button and named on the part's steps.tsv line, never a red; the app's
# own is left and named (device\system-dialogs.log). After features' sync step or network's setup or sync-retry fails, the
# part's lan log (<part>-lan.log) gets the host's adapters and addresses, the host's and the guest's GET of the server's
# /healthz (the guest by toybox nc, at the LAN address and at 10.0.2.2) and a ping; when the server answers on the host and
# the guest gets nothing at the LAN address, the note says so as a device-class line and the part is retried once (T292).
# DYSTOPO_CACHE defaults to the main checkout's cache\ and JAVA_HOME to the JDK 21 named in docs/reference/machines.md.
# T292 (the coordinator's ask): an unknown parameter is refused before anything runs (exit 1, no sweep folder made); before,
# it fell into $args and a real sweep started. No positional arguments either (a stray word bound to -Date).
[CmdletBinding(PositionalBinding = $false)]
param(
    [string]$Date = (Get-Date -Format 'yyyyMMdd-HHmm'),
    # Relative to the checkout only (T154); default out\sweep-<Date>.
    [string]$Out = '',
    [switch]$NoDevice,
    [string[]]$Skip = @(),
    [string[]]$Only = @(),
    [string]$Zooms = '9,12',
    [int]$BasePort = 8980,
    [string]$Avd = '',
    [int]$EmuPort = 5640,
    [int]$Port = 8990,
    [string]$AvdHome = '',
    [int]$DeviceTourRuns = 2,
    [switch]$KeepEmulator,
    [string]$DataDir = '',
    # T81: the published release the upgrade part starts from ('' = the latest on GitHub, through gh).
    [string]$PrevRelease = '',
    # T400: the release's draft (a tag) or a local universal APK in place of the sweep's own release build (header).
    [string]$FromDraft = '',
    [string]$DraftDir = '',
    [string]$Apk = '',
    # T81: the device matrix (slow: one boot per entry). Entries are api:device[:locale].
    [switch]$Matrix,
    [string[]]$MatrixDevices = @('26:pixel_6', '35:pixel_tablet:de-DE'),
    [int]$MatrixEmuPort = 0,
    # T139: the two-emulator both-units check (a second boot, about two minutes); its emulator takes -MatrixEmuPort, its
    # peer -BasePort+3. T147: part of every device sweep; -NoBothUnits leaves it out, -BothUnits is kept for old command lines.
    [switch]$BothUnits,
    [switch]$NoBothUnits,
    # T303: the owner's phone (a serial from `adb devices`): the phone parts after the emulator parts (header). '' = none.
    [string]$Phone = '',
    [int]$PhonePort = 0,
    # T170 (T154's follow-up): no Gradle daemon for any build of the sweep, its own and those of the scripts it runs
    # (android-emu.ps1 -Build, android-push-pack.ps1, android-release.ps1): GRADLE_OPTS gains -Dorg.gradle.daemon=false,
    # which every child inherits, so each build runs in a single-use daemon that ends with it.
    [switch]$NoDaemon,
    # T170: the RAM in MB of every emulator the sweep boots (android-emu.ps1 -Memory; the AVD's hw.ramSize too); 0 keeps
    # android-emu.ps1's default (3072, T190).
    [int]$EmuMemory = 0,
    # T233, T492: the sweep keeps its emulator under T231's guard, which stops it on the PC's headroom (free RAM or commit
    # headroom under policy.json's floor, the larger emulator first) or past a backstop on its private bytes scaled to the
    # PC's RAM (tools\android-emu-guard.ps1); -EmuLimitGB, when given, is that backstop for every emulator the sweep
    # boots (android-emu.ps1 -PrivateLimitGB), 0 the scaled one. Before each device part (and each device tour run, and
    # first-run's --direct run) an emulator of the sweep's own whose qemu private bytes are past -EmuRebootGB is stopped,
    # left 60 s, and booted again, as is one that is gone; T492: so is it inside a part, before a step that starts the
    # app's process (android-ui.py's REBOOT_BEFORE_STEPS) or between two-maps' collectors, when the part asks
    # (DYSTOPO_EMU_REBOOT, tools\android_emu_reboot.py; Answer-RebootRequest). 0 takes the default, measured in T233: a
    # boot ends at 4.4 to 4.8 GB, every small part adds 0 to 1.5 GB, so 6 GB to reboot (a boot plus a GB or so)
    # (docs/reference/android-emulator.md, The emulator cap).
    [double]$EmuLimitGB = 0,
    [double]$EmuRebootGB = 0,
    # T191 (finding 2026-10-31, a 9.5 h hang): the ceiling in seconds of every part, the wait on its programs done with
    # WaitForExit(ms); at the ceiling the program's process tree is killed by its PID (taskkill /PID <pid> /T /F, never by
    # name), the part's steps.tsv line says "timeout" and names what was killed, and the sweep goes on. -PartTimeouts
    # overrides a part ('name=seconds', comma-separated works); the built-in overrides are below ($ceilings).
    [int]$PartTimeout = 900,
    [string[]]$PartTimeouts = @(),
    # T375: minutes every boot waits for a free emulator slot at the cap (android-emu.ps1 -WaitForSlot); 0 refuses at once.
    [double]$WaitForSlot = 60,
    # T191, for testing the ceiling only: the named part runs a child process tree that sleeps instead of its body.
    [string]$InjectHang = '',
    # T528, for testing the record-based ceiling only: the named part runs a child that prints a line every 5 s for
    # -InjectSlowS seconds and exits 0, instead of its body. A sweep with -InjectHang or -InjectSlow writes no record.
    [string]$InjectSlow = '',
    [int]$InjectSlowS = 60,
    # T528: the record of part times the ceilings follow (JSON lines; relative to the checkout or absolute), in place of
    # DYSTOPO_SWEEP_TIMES or the main checkout's sweep-times.local.json; -NoRecord neither reads nor writes one (every
    # ceiling is the table's), so a test pins ceilingS with a fixture (-TimesFile) or with the table (-NoRecord).
    [string]$TimesFile = '',
    [switch]$NoRecord,
    # T81: known defects (filed follow-ups) the android-ui.py parts report without failing; '' for none.
    [string]$Known = '', # T91: overlap:search/Settings fixed (the map chips cap their font scale at 1.3)
    # T587: the upgrade part's steps that are skipped, in whole or in part, are red (android-ui.py --no-skips); the closing sweep leaves it out.
    [switch]$NoSkips,
    # T481: the known reds sweep-summary.py reads (a failed step whose error matches an entry reads known-red, not red);
    # relative to the checkout or absolute. -Known above stays as it was, android-ui.py's per-step keys, beside it.
    [string]$KnownFile = 'tools\sweep-known.json',
    # T259: the previous sweep's folder (relative to the checkout, or absolute: it is only read). After the summary,
    # tools/sweep-diff.py pairs every screenshot with its namesake there and writes changes.png and changes.json into
    # -Out; summary.json gets `changes` (the count and the paths). -First names the screens the merge bodies flag for
    # the owner (shown first). -SummaryOnly runs only the summary and the diff over an existing -Out: no part, no build.
    # T486: the summary also gets it (--prev): a part over 1.25 times its time there on the same machine warns, never red.
    [string]$Prev = '',
    [string[]]$First = @(),
    [switch]$SummaryOnly,
    # T292: extra arguments for the sweep-diff.py call, one string split at spaces (double quotes keep a value whole).
    [string]$DiffArgs = '',
    # T292: the sweep folder this one reruns (a -Only rerun into a second folder; relative to the checkout or absolute, only
    # read): meta.json's rerunOf, so summary.json's reruns counts each part run again here against that folder.
    [string]$RerunOf = '',
    # T292: print the parts in the order they run as JSON and exit (the shape is in the header).
    [switch]$ListParts,
    # T498: a closing sweep (a wave's close or its counted rerun): -Closing, or an -Out folder named -w<n> as the closing
    # sweeps' are (out\sweep-<date>-w57; sweep-summary.py reads the wave there too). One whose parts hold features refuses
    # to start, driveFixtureMissing, while the Mont Blanc drive pair is in none of the folders the data step looks in (the
    # owner, 2026-12-11: the pair is built once per PC by hand; docs/reference/machines.md).
    [switch]$Closing,
    # T498: print the data step's plan (each file copied, present or absent), the closing rule's answer and the parts as one
    # JSON object and exit: nothing copied, run or made. Exit 1 when the run would be refused (driveFixtureMissing).
    [switch]$DryRun,
    # Playwright browser channel for demo-check.py and the sheet ('' = bundled chromium).
    [string]$Channel = 'chrome',
    # T105: the server the debug build's device parts use, set in the app before its first start (android-emu.ps1 -Server)
    # and again by the device tour (android-check.py --server): 'live' is the sweep's own devtool serve --live on
    # -BasePort+2 (the emulator's 10.0.2.2), 'direct' is no server (the packs and the public sources). Never the debug
    # build's default, the host's 8765 (the coordinator's live viewer).
    [ValidateSet('live', 'direct')] [string]$DeviceServer = 'live',
    # One view per elevation source for the live part; labels are public places from areas.json.
    # Comma-separated works too (powershell -File passes an array as one string).
    [string[]]$LiveViews = @(
        '12/46.853/-121.760:rainier|src=pack',
        '12/36.10/-112.11:grand-canyon|src=live-3dep',
        '12/46.537/7.963:jungfrau|src=live-swissalti',
        '12/61.636/8.313:galdhopiggen|src=live-kartverket',
        '12/47.074/12.695:grossglockner|src=live-bev',
        # No |src= here: 3DEP reaches this far into British Columbia and outranks HRDEM in the label.
        '12/49.851/-123.005:garibaldi-hrdem',
        '12/-43.595/170.142:aoraki|src=live-linz',
        '11/27.988/86.925:everest|src=live-copernicus'
    )
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
Set-Location $repo

$allParts = @('check', 'server', 'notices', 'tour', 'demo-static', 'demo-serve', 'live', 'sync-sim', 'route-sheet', 'device-boot', 'device-tour',
    'routes', 'search', 'probe', 'bothunits', 'release', 'apk-strings', 'first-run', 'features', 'features-sky', 'features-routes', 'recenter', 'diagnostics', 'upgrade', 'permissions', 'background', 'network',
    'update', 'matrix')
$deviceParts = @('device-boot', 'device-tour', 'routes', 'search', 'probe', 'bothunits', 'release', 'first-run', 'features', 'features-sky', 'features-routes', 'recenter', 'diagnostics', 'upgrade', 'permissions',
    'background', 'network', 'update', 'matrix')
$Skip = @($Skip | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$Only = @($Only | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$LiveViews = @($LiveViews | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$MatrixDevices = @($MatrixDevices | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
# T268: the launch budget's part, a debug-build device part
$allParts += 'startup'; $deviceParts += 'startup'
# end T268
# T270: the accessibility part, a debug-build device part
$allParts += 'a11y'; $deviceParts += 'a11y'
# end T270
# T339: the two-maps table, a debug-build device part
$allParts += 'two-maps'; $deviceParts += 'two-maps'
# end T339
# T571: the offline areas' device steps, a debug-build device part
$allParts += 'areas'; $deviceParts += 'areas'
# end T571
# T303: the owner's phone, opt-in with -Phone; not device parts (the sweep's emulator is not theirs).
$phoneParts = @('phone-attach', 'phone-install', 'phone-tour', 'phone-startup', 'phone-diagnostics', 'phone-release')
$allParts += $phoneParts
# end T303
# T436: layer B's fitness line, a network part with no device
$allParts += 'roads-fitness'
# end T436
foreach ($p in $Skip + $Only + @($InjectHang, $InjectSlow | Where-Object { $_ })) { if ($allParts -notcontains $p) { throw "unknown part '$p' (parts: $($allParts -join ', '))" } }

# T191: the per-part ceilings, from the parts' timings in the sweeps of waves 20 to 23 (steps.tsv of out\sweep-w20,
# -w21, -wave22, -20261031-0254 and its reruns): no other part took more than 322 s (features), so 900 s is the default,
# about 2.8 times the slowest. device-tour took 500 to 565 s for its two runs, so 750 s a run (1500 s for the default two); T275: T264's world views
# took a run to about 650 s (the sweep of fb0a6463 killed its second run at 1500 s), so 1200 s a run (2400 s for two);
# update took 230 to 513 s and builds a second release APK inside the part, which alone takes minutes under load: 1500 s;
# check took 27 to 246 s warm, but a fresh worktree compiles everything and the part may run check twice (the
# stale-compile retry after :androidApp:clean): 2400 s; matrix has no timing on record and boots two fresh emulators
# (one an API 26 image) around three runs: 2400 s. device-boot took 123 to 159 s in those sweeps, but it builds the debug
# APK, boots and waits up to five minutes for the app inside android-emu.ps1: 786 s in T191's run on the loaded second
# PC (a 226 s boot and the whole style wait), so 1500 s. Code outside a part (the devtool build, the cleanup) gets 1800 s,
# and the release build its own 1800 s wherever it runs (Build-Release).
if ($PartTimeout -lt 1) { throw '-PartTimeout must be a number of seconds' }
$ceilings = @{ 'device-tour' = 1200 * [math]::Max(1, $DeviceTourRuns); 'update' = 1500; 'check' = 2400; 'matrix' = 2400; 'device-boot' = 1500 }
$releaseBuildS = 1800
# T270: two font scales of 21 screens took 311 to 372 s in six -Only a11y sweeps (each screen 5 to 10 s, the first-run
# card's two restarts about 25 s); 1200 s leaves room for a loaded emulator and the routing graph's first build (about 125 s).
$ceilings['a11y'] = 1200
# end T270
# T360: 43 screens at two scales took 1,181 s of screens alone in a sweep after the device tour (a rebooted emulator, 86
# screens at 6 to 18 s), and the part timed out at 1200 s on its last screen: 1800 s.
$ceilings['a11y'] = 1800
# end T360
# T481: the a11y part's ceiling per machine (the label DYSTOPO_MACHINE or machine.local.json gives, as the startup part's
# budget): wave 55's a11y took 1538 s against 1800 on dorje-pc and timed out once, so 2400 s there; any other PC keeps 1800.
$a11yCeilingByMachine = @{ 'dorje-pc' = 2400 }
$machineLabel = "$env:DYSTOPO_MACHINE".Trim()
if (-not $machineLabel) {
    $labelRoots = @($repo)
    $cd = (& git -C $repo rev-parse --path-format=absolute --git-common-dir 2>$null)
    if ($cd) { $labelRoots += (Split-Path -Parent ($cd.Trim() -replace '/', '\')) }
    foreach ($root in $labelRoots) {
        $mf = Join-Path $root 'machine.local.json'
        if (-not $machineLabel -and (Test-Path -LiteralPath $mf)) { try { $machineLabel = "$((Get-Content -Raw -LiteralPath $mf | ConvertFrom-Json).machine)".Trim() } catch { } }
    }
}
if ($machineLabel -and $a11yCeilingByMachine.ContainsKey($machineLabel)) { $ceilings['a11y'] = $a11yCeilingByMachine[$machineLabel] }
# end T481
# T339: two-maps took 86 to 154 s in six runs on the implementer's emulator with the fixture already built (each view
# waits up to 30 s; the online horizon outside both maps took 15 to 47 s), and a build of the four archives adds about
# 140 s; 1500 s leaves room for a first build in a fresh checkout and a loaded emulator.
# T591: the part has grown by many tasks' rows since, and waits for the maps to be read: 874 s, green, with six reboots (1200 s, not
# counted) and the fixture built before: twice that, up to a whole 100 s.
$ceilings['two-maps'] = 1800
# end T339
# T571, T610: the ceiling of areas is the sum of its steps' times, times 1.5 (T528's factor for a record), up to a whole 100 s:
# a sum that nobody has to keep in step by hand, and -DryRun prints it. A step that tools/areas-part.py gains needs its line
# here (tools/test_sweep_fixes.py says so). Seconds of the slowest whole run on dorje-pc's emulators, green unless said; `est`:
# never run whole on a device, an estimate from the downloads and restarts in the step. Reboots inside the part are not counted.
$areasSteps = [ordered]@{
    'server and setup' = @{ s = 120; from = 'est: the server, its map pieces, the setup, the restore' }
    'circle-full' = @{ s = 85; from = 'T571; T565a, T572a and T580 41 to 50' }
    'overlap-remove' = @{ s = 65; from = 'T571; 47 to 62 since' }
    'held-view' = @{ s = 207; from = 'T571; 117 to 149 since' }
    'clear-restart' = @{ s = 93; from = 'T568; 346 once in T593, which tries up to three times' }
    'blocks-area' = @{ s = 100; from = 'T572a' }
    'refresh-difference' = @{ s = 300; from = 'est: T583b, one circle, four restarts and five refreshes' }
    'reconcile' = @{ s = 300; from = 'est: three circles and a restart' }
    'grant' = @{ s = 318; from = 'T573c, red runs that went to the end' }
    'unfinished' = @{ s = 263; from = 'T573a' }
    'asks' = @{ s = 116; from = 'T573c' }
    'edit-shape' = @{ s = 350; from = 'T619: one area with three edits, three widened, one that the budget stops' }
    'list-states' = @{ s = 420; from = 'est: T576, four downloads, removals and frames' }
    'list-opens' = @{ s = 420; from = 'T618: 409 s; 20,572 blocks made up, four openings and a slow download' }
    'whole-blocks' = @{ s = 640; from = 'T620: 512 and 634 s, 1,183 with the PC at 90% load; 34,089 blocks made up, six starts, two counts, asks under a slow download' }
    'import-area' = @{ s = 400; from = 'T585: 181 s; 122 to 275 s in three runs before it had the halfway and shared parts' }
    'area-readers' = @{ s = 403; from = 'T567; T568 264 to 314' }
    'route-pieces' = @{ s = 114; from = 'T578c; 146 in a red run' }
    'server-pieces' = @{ s = 900; from = 'est: T583a, four circles with their routes and an offline map' }
    'pieces-on-use' = @{ s = 146; from = 'T578c' }
    'pieces-waits' = @{ s = 244; from = 'T578c' }
    'pieces-plan' = @{ s = 266; from = 'T578c' }
    'silent-server' = @{ s = 900; from = 'est: T630a, two circles with their routes, the major roads, a long drive three times' }
    'joined' = @{ s = 900; from = 'est: T578e, two circles with their routes, the major roads, a long drive four times' }
    'search-shards' = @{ s = 106; from = 'T580' }
    'search-detail' = @{ s = 44; from = 'T580' }
    'search-box' = @{ s = 91; from = 'T580' }
    'search-map' = @{ s = 72; from = 'T580' }
    'search-lakes' = @{ s = 65; from = 'T580, a red run; 25 green' }
}
# Skipped here, for they need an argument that the sweep does not pass (--old-apk, --long, --other-server).
$areasNotRun = @('blocks-move', 'blocks-move-long', 'parts-older', 'search-other-server')
$areasSumS = 0; foreach ($e in $areasSteps.Values) { $areasSumS += $e.s }
$ceilings['areas'] = 100 * [int][math]::Ceiling(1.5 * $areasSumS / 100)
# end T610 areas
# end T571
# T288: features took 322 to 421 s before its drive step; the step (Plan drives for, its help and three drives on the
# montblanc pack, with the pack's push, a cold start and the phone's first routing graph) took 283 to 328 s alone on the
# implementer's emulator, so about 750 s for the part: 1500 s, twice that, for a loaded emulator and a slow graph build.
# T353 (the owner, 2026-11-23: "Raise and split now"): the steps added since took the part to 1170 s (wave 42), 1404 s
# (wave 46) and past 1500 s (wave 47, killed after its last step, twice). Split in two: features (install-map to drive,
# about 820 s in wave 46's timings) and features-sky (install-map, then the sky views, about 760 s); each keeps 2100 s,
# the stopgap the owner chose, well over twice either half. T473: features had grown to about 1550 s and its route build
# (about 620 s) took it past 2100 s; at features-sky's end the emulator reached the guard's 12 GB in it. The route build is
# the part features-routes (install-map and the step, about 700 s): 1500 s, twice that.
$ceilings['features'] = 2100
$ceilings['features-sky'] = 2100
# T559: features-routes has 11 steps now. Its counted time was 1455 and 1427 s before T559 (wave 59's sweeps,
# route-build-notified 520 s in them); T559's scenarios take that step to 650 to 880 s, and T559's verification runs counted
# 1688 and 1903 s, a third about 2100 s: the old 1500 and 2100 s had no margin. 1.5 times (T528's rule) the slowest counted
# run is 3150, so 3200 s on dorje-pc; elsewhere 2700 s, 1.5 times the 1455 s with the longest T559 step in it.
$ceilings['features-routes'] = 2700
# T488: per machine as T481's a11y (the label read above): T470's mapped verification stopped features at 2100 s during drive
# with 16 steps unrun (T475's needed about 2200 s, settings-from-views adds about 110 s), and the later tasks' route steps go
# to features-routes (FEATURES_ROUTES in tools/android-ui.py): 2700 s and 2100 s on dorje-pc; any other PC keeps 2100 and 1500
# (features-routes raised by T559, above).
# T500: features-sky counted about 2060 s at T497's verify with 4 reboots (their time moves the deadline on, not counted)
# and panorama-1x adds about 110 s plus a reboot, so 2700 s on dorje-pc too; any other PC keeps 2100.
# T555 (wave 59's close): features-sky's steps alone now sum to about 2575 s before sky-water (both closing sweeps; the
# reboots already left out), and the draft check's run (-PartTimeouts features-sky=4200) counted 3025 s to its end. The
# record cannot lift it: the part exits 1 on sky-agree's known case (tools/sweep-known.json, until wave 61), and only a
# run that exits 0 is recorded. No split: the halves are android-ui.py's (--features-half). T555's own run beside another
# lane's emulator counted 3441 s (7 restarts inside it, 1283 s not counted). So 5200 s on dorje-pc: T528's 1.5 times the
# slowest counted run, with room for T535's gnss step.
$featuresCeilingByMachine = @{ 'dorje-pc' = @{ 'features' = 2700; 'features-routes' = 3200; 'features-sky' = 5200 } }
if ($machineLabel -and $featuresCeilingByMachine.ContainsKey($machineLabel)) { foreach ($k in $featuresCeilingByMachine[$machineLabel].Keys) { $ceilings[$k] = $featuresCeilingByMachine[$machineLabel][$k] } }
# end T488
# T587b: upgrade had 900 s, which the record lifts to 1800 at most; with the map files' steps and the searches in four states
# it counted 2308 and 2613 s on dorje-pc (its three reboots not counted): 4000 s, T528's 1.5 times the slowest counted run.
$ceilings['upgrade'] = 4000
# end T587b
# T289: the route sheet's 24 routes took 104 s on the implementer's PC with the graph files built (3 to 6 s a route, mostly
# the JVM's start and the picture); a graph file built anew adds about a minute a pack, so 600 s.
$ceilings['route-sheet'] = 600
# T303: the phone's tour is one run of the device tour's views without the offline and card steps; a phone may be slower.
$ceilings['phone-tour'] = 1200
# T375: the parts that boot grow by the wait for a slot, one per boot (an explicit -PartTimeouts entry below still wins).
$slotWaitS = [int][math]::Ceiling(60 * [math]::Max(0, $WaitForSlot))
$ceilings['device-boot'] += $slotWaitS
$ceilings['bothunits'] = $PartTimeout + $slotWaitS
$ceilings['matrix'] += $slotWaitS * [math]::Max(1, @($MatrixDevices | ForEach-Object { $_ -split ',' } | Where-Object { $_ }).Count)
# end T375
# T528 (the critic's rule, wave 59): the table above is the floor and the record moves a part's ceiling up from it:
# ceiling = min(2 x table, max(table, 1.5 x R)), R the largest counted time of the part's last three eligible runs on this
# machine label (the label read above; an unlabelled PC's lines match each other). An empty record gives the table, as
# before; the cap bounds every hang at twice the table. Counted seconds are the part's elapsed time less the time its
# deadline was moved on (the reboots inside a part, Ensure-EmulatorBetween, and the release build, Build-Release), not
# steps.tsv's wall time. The record is JSON lines, one per part run that ended 0 on its first attempt (not retried) in a
# sweep with no -InjectHang or -InjectSlow: {part, machine, countedS, commit, date}; the file is -TimesFile, else
# DYSTOPO_SWEEP_TIMES, else the untracked sweep-times.local.json at the main checkout's root (the git common dir's parent,
# so every worktree of the checkout shares it); -NoRecord neither reads nor writes it. Not record-based (products of runs
# or devices): device-boot, bothunits, matrix and device-tour keep the table. -PartTimeouts wins over all (source
# override). -TimeoutS, $outsideTimeoutS, $releaseBuildS, the reboot's 1500 s and adb's 60 s stay fixed.
$partOverrides = @{}
foreach ($kv in @($PartTimeouts | ForEach-Object { $_ -split ',' } | Where-Object { $_ })) {
    if ($kv -notmatch '^\s*([\w-]+)\s*=\s*(\d+)\s*$' -or $allParts -notcontains $Matches[1] -or [int]$Matches[2] -lt 1) {
        throw "-PartTimeouts entries are part=seconds with a known part (got '$kv')"
    }
    $partOverrides[$Matches[1]] = [int]$Matches[2]
}
if ($InjectSlowS -lt 1) { throw '-InjectSlowS must be a number of seconds' }
$recordExempt = @('device-boot', 'bothunits', 'matrix', 'device-tour')
$timesPath = ''
if (-not $NoRecord) {
    if ($TimesFile) { $timesPath = if ([IO.Path]::IsPathRooted($TimesFile)) { $TimesFile } else { Join-Path $repo $TimesFile } }
    elseif ("$env:DYSTOPO_SWEEP_TIMES".Trim()) { $timesPath = "$env:DYSTOPO_SWEEP_TIMES".Trim() }
    else {
        $tcd = (& git -C $repo rev-parse --path-format=absolute --git-common-dir 2>$null)
        $timesPath = Join-Path $(if ($tcd) { Split-Path -Parent ($tcd.Trim() -replace '/', '\') } else { $repo }) 'sweep-times.local.json'
    }
}
# Pure: R per part from the record's lines (in the order written) for one machine label: the largest counted time of the
# part's last three lines. A line that is not JSON, or lacks a part or a number of seconds, is passed over.
function Get-RecordTimes([string[]]$lines, [string]$machine) {
    $byPart = @{}
    foreach ($l in $lines) {
        if (-not "$l".Trim()) { continue }
        $o = $null
        try { $o = "$l" | ConvertFrom-Json } catch { continue }
        $s = $o.countedS -as [double]
        if (-not $o -or -not "$($o.part)" -or $null -eq $s -or $s -le 0 -or "$($o.machine)".Trim() -ne $machine) { continue }
        if (-not $byPart.ContainsKey("$($o.part)")) { $byPart["$($o.part)"] = New-Object System.Collections.Generic.List[double] }
        $byPart["$($o.part)"].Add($s)
    }
    $r = @{}
    foreach ($k in $byPart.Keys) { $v = $byPart[$k]; $r[$k] = ($v.GetRange([math]::Max(0, $v.Count - 3), [math]::Min(3, $v.Count)) | Measure-Object -Maximum).Maximum }
    $r
}
# Pure: the rule. Returns the ceiling and where it came from (table, record, cap, override).
function Get-Ceiling([int]$table, $record, $override, [bool]$exempt) {
    if ($null -ne $override) { return [ordered]@{ ceilingS = [int]$override; source = 'override' } }
    if ($exempt -or $null -eq $record) { return [ordered]@{ ceilingS = $table; source = 'table' } }
    $want = [int][math]::Ceiling(1.5 * [double]$record)
    if ($want -le $table) { return [ordered]@{ ceilingS = $table; source = 'table' } }
    if ($want -ge 2 * $table) { return [ordered]@{ ceilingS = 2 * $table; source = 'cap' } }
    [ordered]@{ ceilingS = $want; source = 'record' }
}
$recordTimes = @{}
$script:timesReadError = ''
if ($timesPath -and (Test-Path -LiteralPath $timesPath -PathType Leaf)) {
    try {
        # Read with write sharing: another sweep may be appending.
        $fs = [IO.FileStream]::new($timesPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
        try { $rd = New-Object IO.StreamReader($fs, [Text.Encoding]::UTF8); $text = $rd.ReadToEnd() } finally { $fs.Dispose() }
        $recordTimes = Get-RecordTimes @($text -split "`r?`n") $machineLabel
    } catch { $script:timesReadError = "the record $timesPath was not read: $($_.Exception.Message)"; Write-Host "[sweep] $($script:timesReadError); the table's ceilings hold" }
}
function Table-Ceiling([string]$name) { if ($ceilings.ContainsKey($name)) { [int]$ceilings[$name] } else { $PartTimeout } }
function Part-CeilingInfo([string]$name) {
    $c = Get-Ceiling (Table-Ceiling $name) $(if ($recordTimes.ContainsKey($name)) { $recordTimes[$name] } else { $null }) $(if ($partOverrides.ContainsKey($name)) { $partOverrides[$name] } else { $null }) ($recordExempt -contains $name)
    $c['tableS'] = Table-Ceiling $name
    $c['recordS'] = $(if ($recordTimes.ContainsKey($name)) { [math]::Round([double]$recordTimes[$name], 1) } else { $null })
    $c
}
function Part-Ceiling([string]$name) { (Part-CeilingInfo $name).ceilingS }
# end T528
$outsideTimeoutS = 1800

# T292: the order the Part calls below run in (not $allParts: startup and a11y run after bothunits, apk-strings last);
# tools/test_sweep_summary.py checks it against the calls. -ListParts prints it (the header gives the shape) and exits.
$runOrder = @('check', 'server', 'notices', 'roads-fitness', 'tour', 'demo-static', 'demo-serve', 'live', 'sync-sim', 'route-sheet', 'device-boot', 'device-tour', 'routes', 'search', 'probe', 'bothunits', 'startup', 'a11y', 'two-maps', 'areas', 'release', 'first-run', 'features', 'features-sky', 'features-routes', 'recenter', 'permissions', 'diagnostics', 'upgrade', 'background', 'network', 'update', 'matrix', 'phone-attach', 'phone-install', 'phone-tour', 'phone-startup', 'phone-diagnostics', 'phone-release', 'apk-strings')
if ($ListParts) {
    $debugBuild = @('device-boot', 'device-tour', 'routes', 'search', 'probe', 'bothunits', 'startup', 'a11y', 'two-maps', 'areas', 'phone-install', 'phone-tour', 'phone-startup', 'phone-diagnostics')
    $i = 0
    $list = foreach ($p in $runOrder) {
        $i++
        $ci = Part-CeilingInfo $p # T528: the ceiling, its source (table, record, cap, override), the table and R
        [ordered]@{ order = $i; name = $p; device = ($deviceParts -contains $p)
            build = $(if ($debugBuild -contains $p) { 'debug' } elseif ($deviceParts -contains $p -or $p -eq 'apk-strings') { 'release' } else { $null })
            default = ($p -ne 'matrix' -and $phoneParts -notcontains $p); ceilingS = $ci.ceilingS; phone = ($phoneParts -contains $p) # T303: phone parts need -Phone
            source = $ci.source; tableS = $ci.tableS; recordS = $ci.recordS; recordBased = ($recordExempt -notcontains $p) }
    }
    [ordered]@{ schema = 1; machine = $machineLabel; times = $(if ($timesPath) { $timesPath } else { $null }); parts = @($list) } | ConvertTo-Json -Depth 4 -Compress
    exit 0
}

# T400: the draft's APKs (or a local one) in place of the release build. Refused here, before any folder or build: both
# sources at once, -DraftDir without -FromDraft, a missing -Apk, and a part that needs a build of the tree.
$draftMode = [bool]($FromDraft -or $Apk)
if ($FromDraft -and $Apk) { throw '-FromDraft and -Apk together: name one source of the release APK' }
if ($DraftDir -and -not $FromDraft) { throw '-DraftDir is the folder of a -FromDraft download; pass -FromDraft <tag> with it' }
if ($Apk) {
    if (-not (Test-Path -LiteralPath $Apk -PathType Leaf)) { throw "-Apk is not a file: '$Apk'" }
    $Apk = (Resolve-Path -LiteralPath $Apk).Path
}
if ($DraftDir) {
    if (-not (Test-Path -LiteralPath $DraftDir -PathType Container)) { throw "-DraftDir is not a folder: '$DraftDir'" }
    $DraftDir = (Resolve-Path -LiteralPath $DraftDir).Path
}
$draftDefaultParts = @('device-boot', 'upgrade', 'features', 'features-sky', 'apk-strings') # the release skill's step 5
$treeBuildParts = [ordered]@{ 'update' = 'it builds a second release of this tree (versionCode +1) as the update it offers, which no draft stands for; run it in the closing sweep' }
if ($draftMode) {
    if (-not $Only.Count) { $Only = $draftDefaultParts }
    foreach ($p in $Only) {
        if ($treeBuildParts.Contains($p)) { throw "refused: -Only $p with $(if ($FromDraft) { "-FromDraft $FromDraft" } else { '-Apk' }): $($treeBuildParts[$p])" }
    }
}
# end T400

# --- environment -------------------------------------------------------------------------------------------
foreach ($jdk in @('C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot', 'C:\Program Files\Java\jdk-21')) { # the two PCs (machines.md)
    if (-not $env:JAVA_HOME -and (Test-Path $jdk)) { $env:JAVA_HOME = $jdk }
}
if ($NoDaemon -and "$env:GRADLE_OPTS" -notmatch 'org\.gradle\.daemon=false') { $env:GRADLE_OPTS = ("$env:GRADLE_OPTS -Dorg.gradle.daemon=false").Trim() } # T170
if ($EmuMemory -lt 0) { throw '-EmuMemory must be a size in MB, or 0 for the default' }
$emuMemoryArgs = @(if ($EmuMemory -gt 0) { '-Memory'; "$EmuMemory" }) # T170: every emulator the sweep boots (an empty array, never null)
# T233: the reboot threshold, and (T492) the guard's backstop when given (0: the guard scales it to the PC's RAM; the
# param block says why).
if ($EmuLimitGB -lt 0 -or $EmuRebootGB -lt 0) { throw '-EmuLimitGB and -EmuRebootGB are sizes in GB, or 0 for the defaults' }
if (-not $EmuRebootGB) { $EmuRebootGB = 6 }
if ($EmuLimitGB -and $EmuRebootGB -ge $EmuLimitGB) { throw "-EmuRebootGB ($EmuRebootGB) must be under -EmuLimitGB ($EmuLimitGB)" }
if ($EmuLimitGB) { $emuMemoryArgs += @('-PrivateLimitGB', "$EmuLimitGB") }
if ($env:JAVA_HOME) { $env:PATH = (Join-Path $env:JAVA_HOME 'bin') + ';' + $env:PATH }
$commonDir = (& git rev-parse --path-format=absolute --git-common-dir 2>$null)
$mainCheckout = if ($commonDir) { Split-Path -Parent ($commonDir.Trim() -replace '/', '\') } else { $repo }
if (-not $env:DYSTOPO_CACHE -and (Test-Path (Join-Path $mainCheckout 'cache'))) { $env:DYSTOPO_CACHE = Join-Path $mainCheckout 'cache' }
if (-not $DataDir) { $DataDir = Join-Path $mainCheckout 'out' }
if (-not $Avd) { $Avd = 'dystopo35-sweep-' + (Get-Date -Format 'yyyyMMdd') }
if (-not $AvdHome) {
    # T191: the folder, not the drive: on the second PC E: is a small drive the AVDs must not fill (machines.md).
    if ($env:DYSTOPO_AVD_HOME) { $AvdHome = $env:DYSTOPO_AVD_HOME } elseif (Test-Path 'E:\dystopo-avd') { $AvdHome = 'E:\dystopo-avd' }
}
# T400: a draft is checked on a fresh AVD only. One that exists already (a kept emulator, or another run's of the same name)
# remembers what earlier runs left: the system save dialog's last folder (v0.1.46-alpha's check lost `route` and `gpx` to an
# earlier kept-folder run's), the app's data and its granted permissions. Where android-emu.ps1 keeps AVDs: -AvdHome, else
# ANDROID_AVD_HOME, else <sdk>\avd.
if ($draftMode -and -not $NoDevice -and @($Only | Where-Object { $deviceParts -contains $_ -and $Skip -notcontains $_ }).Count) {
    $avdRoot = if ($AvdHome) { $AvdHome } elseif ($env:ANDROID_AVD_HOME) { $env:ANDROID_AVD_HOME } else {
        Join-Path $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:USERPROFILE 'Android\sdk' }) 'avd' }
    $held = @("$Avd.ini", "$Avd.avd" | Where-Object { Test-Path -LiteralPath (Join-Path $avdRoot $_) })
    if ($held.Count) { throw "refused: the AVD $Avd exists already under $avdRoot ($($held -join ', ')); a draft is checked on a fresh AVD (its save dialog, data and permissions start clean): pass -Avd <a new name>" }
}
# end T400
if (-not $Out) { $Out = Join-Path 'out' "sweep-$Date" }
# T154 (T147's follow-up): -Out is a folder under the checkout, given relative to it; an absolute path used to throw
# inside GetFullPath (Join-Path glued it onto the repo path), and a folder outside the checkout is refused the same way.
if ([IO.Path]::IsPathRooted($Out)) { throw "-Out must be relative to the checkout (such as out\sweep-w21), not '$Out'" }
$Out = [IO.Path]::GetFullPath((Join-Path $repo $Out))
if (-not $Out.StartsWith($repo.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase)) { throw "-Out must stay inside the checkout ($repo), not '$Out'" }
# T259: the summary (sweep-summary.py), then with -Prev the before-and-after sheet (sweep-diff.py, which adds `changes`
# to summary.json). T288: the diff is a step of its own: its line ('diff', its exit code, seconds and note) is appended to
# steps.tsv after it runs (a 'diff' line left by an earlier run is dropped first, so a -SummaryOnly rerun with corrected
# -First names clears it), and its exit code joins the sweep's: 1 when a -First name matched no frame (sweep-diff.py has
# then written changes.firstMissing and a failed result into summary.json itself), 2 on an error.
$First = @($First | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
if ($Prev) {
    $Prev = if ([IO.Path]::IsPathRooted($Prev)) { [IO.Path]::GetFullPath($Prev) } else { [IO.Path]::GetFullPath((Join-Path $repo $Prev)) }
    if (-not (Test-Path -LiteralPath $Prev -PathType Container)) { throw "-Prev is not a folder: '$Prev'" }
}
# T292: -DiffArgs split into words for sweep-diff.py; -RerunOf resolved like -Prev and checked to be a sweep folder.
$extraDiffArgs = @([regex]::Matches($DiffArgs, '"([^"]*)"|(\S+)') | ForEach-Object { if ($_.Groups[1].Success) { $_.Groups[1].Value } else { $_.Groups[2].Value } })
if ($RerunOf) {
    $RerunOf = if ([IO.Path]::IsPathRooted($RerunOf)) { [IO.Path]::GetFullPath($RerunOf) } else { [IO.Path]::GetFullPath((Join-Path $repo $RerunOf)) }
    if (-not (Test-Path -LiteralPath (Join-Path $RerunOf 'steps.tsv'))) { throw "-RerunOf is not a sweep folder (no steps.tsv): '$RerunOf'" }
}
function Write-Summary {
    $stepsFile = Join-Path $Out 'steps.tsv'
    if ($Prev -and (Test-Path -LiteralPath $stepsFile)) {
        $kept = @([IO.File]::ReadAllLines($stepsFile) | Where-Object { ($_ -split "`t", 2)[0] -ne 'diff' })
        [IO.File]::WriteAllText($stepsFile, (@($kept | ForEach-Object { "$_`r`n" }) -join ''), (New-Object Text.UTF8Encoding $false))
    }
    # T289: with -Prev and a route sheet in this sweep, its comparison first, so the summary reads route-changes.json. A
    # changed route only shows; an error is written into route-changes.json and shown in summary.json's routeSheet.
    if ($Prev -and (Test-Path -LiteralPath (Join-Path $Out 'route-sheet') -PathType Container)) {
        & python -I (Join-Path $repo 'tools\route-diff.py') diff $Prev $Out --channel $Channel | Out-Host
        if ($LASTEXITCODE -ne 0) { Write-Host "[sweep] route-diff.py failed (exit $LASTEXITCODE); see route-changes.json" }
    }
    # T481: the known file (-KnownFile) for the known-red parts; the summary's exit is 0, 1 on a product red, 3 on tool reds alone.
    $knownPath = if ([IO.Path]::IsPathRooted($KnownFile)) { $KnownFile } else { Join-Path $repo $KnownFile }
    # T486: with -Prev, each part's time against the previous sweep's (warning lines after the JSON, never a red).
    $summaryArgs = @('-I', (Join-Path $repo 'tools\sweep-summary.py'), $Out, '--channel', $Channel, '--known-file', $knownPath)
    if ($Prev) { $summaryArgs += @('--prev', $Prev) }
    & python @summaryArgs | Out-Host
    $code = $LASTEXITCODE
    if ($Prev) {
        $diffArgs = @('-I', (Join-Path $repo 'tools\sweep-diff.py'), $Prev, $Out, '--channel', $Channel)
        if ($First.Count) { $diffArgs += @('--first', ($First -join ',')) }
        $diffArgs += $extraDiffArgs # T292: -DiffArgs, as given
        # T335: the step cannot be silent. Before the call a `running` line goes into steps.tsv and summary.json (a sweep
        # stopped during the diff leaves it red, not quiet); the call's own result replaces it. T438: it read `stopped`,
        # "started at ... and did not finish", until 2026-12-02, and a sweep agent that took the `diff` line for the sweep's
        # end read that placeholder as a diff that never finished (the full sweep's diff took 79 s, the network rerun's 1.6 s,
        # so only the long ones were caught); a line reading `running` is not the end. After the call changes.json
        # must exist and be newer than the call's start; when it is not, the call runs once more, and a second miss is
        # `diff` failed with the reason in both files (exit 2 when sweep-diff.py itself said 0).
        $diffPy = Join-Path $repo 'tools\sweep-diff.py'
        $changesFile = Join-Path $Out 'changes.json'
        function Set-DiffLine([string]$c, [double]$s, [string]$n) {
            $kept = @([IO.File]::ReadAllLines($stepsFile) | Where-Object { ($_ -split "`t", 2)[0] -ne 'diff' })
            $kept += "diff`t$c`t$([math]::Round($s, 1))`t$($n -replace '[\t\r\n]', ' ')"
            [IO.File]::WriteAllText($stepsFile, (@($kept | ForEach-Object { "$_`r`n" }) -join ''), (New-Object Text.UTF8Encoding $false))
        }
        function Record-DiffFailure([string]$c, [double]$s, [string]$n) {
            & python -I $diffPy --record-failure $Out --code $c --seconds ([math]::Round($s, 1)) --note ($n -replace '"', "'") | Out-Null
        }
        $d0 = Get-Date
        $stoppedNote = "sweep-diff.py running since $($d0.ToString('HH:mm:ss')); this line stays only when the sweep stopped during the diff"
        Set-DiffLine 'running' 0 $stoppedNote
        Record-DiffFailure 'running' 0 $stoppedNote
        $misses = @()
        foreach ($try in 1, 2) {
            $t = Get-Date
            & python @diffArgs | Out-Host
            $diffCode = $LASTEXITCODE
            $item = Get-Item -LiteralPath $changesFile -ErrorAction SilentlyContinue
            $miss = if (-not $item) { "sweep-diff.py exit $diffCode and no changes.json" }
                elseif ($item.LastWriteTime -lt $t.AddSeconds(-1)) { "sweep-diff.py exit $diffCode and changes.json not rewritten (still from $($item.LastWriteTime.ToString('HH:mm:ss')))" }
                else { '' }
            if (-not $miss) { break }
            $misses += "try ${try}: $miss"
            Write-Host "[sweep] the diff wrote no changes.json (try $try): $miss"
        }
        $diffNote = ''
        if ($diffCode -ne 0 -or $miss) {
            try { $diffNote = "$(((Get-Content -Raw -LiteralPath (Join-Path $Out 'summary.json') | ConvertFrom-Json).parts.diff).note)" } catch { }
            if ($diffNote -eq $stoppedNote) { $diffNote = '' }
            if (-not $diffNote) { $diffNote = "sweep-diff.py exit $diffCode" }
        }
        if ($miss) {
            if ("$diffCode" -eq '0') { $diffCode = 2 }
            $diffNote = "no changes.json written, retried once: $($misses -join '; ')$(if ($diffNote -notmatch '^sweep-diff.py exit') { " ($diffNote)" })"
            Record-DiffFailure "$diffCode" ((Get-Date) - $d0).TotalSeconds $diffNote
        } elseif ($misses.Count) {
            $diffNote = "retried once: $($misses -join '; ')$(if ($diffNote) { "; $diffNote" })"
        }
        if ($diffCode -ne 0) { Write-Host "[sweep] sweep-diff.py failed (exit $diffCode): $diffNote" }
        Set-DiffLine "$diffCode" ((Get-Date) - $d0).TotalSeconds $diffNote
        # T481: the diff never turns a sweep product-red: sweep-diff.py judged the summary again with its part in (a red
        # diff is a tool red), so the summary's own exit is the sweep's; unread, a red diff alone gives 3.
        $judged = $null
        try { $judged = (Get-Content -Raw -LiteralPath (Join-Path $Out 'summary.json') | ConvertFrom-Json).exit } catch { }
        if ($null -ne $judged -and "$judged" -match '^\d+$') { $code = [int]$judged }
        elseif ($diffCode -ne 0 -and "$code" -eq '0') { $code = 3 }
    }
    $code
}
if ($SummaryOnly) {
    if (-not (Test-Path -LiteralPath (Join-Path $Out 'steps.tsv'))) { throw "-SummaryOnly needs an existing sweep folder as -Out (no steps.tsv in '$Out')" }
    if ($RerunOf) { # T292: named after the run, for the summary's reruns
        $mf = Join-Path $Out 'meta.json'
        $m = [ordered]@{}
        if (Test-Path -LiteralPath $mf) { (Get-Content -Raw -LiteralPath $mf | ConvertFrom-Json).PSObject.Properties | ForEach-Object { $m[$_.Name] = $_.Value } }
        $m['rerunOf'] = $RerunOf
        $m | ConvertTo-Json -Depth 4 | Set-Content -Encoding utf8 $mf
    }
    exit (Write-Summary)
}
$script:bootImplied = $false
$script:planned = @{} # T454: a part decided before the device parts (startup's budget plan): skipped or red, never run
function Want([string]$part) {
    if ($script:planned.ContainsKey($part)) { return $false } # T454: Part reports it; nothing boots for it
    if ($part -eq 'device-boot' -and $script:bootImplied) { return -not $NoDevice } # T79: implied by device parts
    if ($part -eq 'matrix' -and -not $Matrix -and $Only -notcontains 'matrix') { return $false } # T81: opt-in
    if ($part -eq 'bothunits' -and $NoBothUnits) { return $false } # T139, T147: on unless -NoBothUnits (a second emulator)
    if ($phoneParts -contains $part) {
        # T303: only with -Phone; -Only filters them only when it names one of them (-Only device-tour -Phone x runs both).
        if (-not $Phone -or $Skip -contains $part) { return $false }
        if ($Only.Count -and @($Only | Where-Object { $phoneParts -contains $_ }).Count -and $Only -notcontains $part -and $part -ne 'phone-attach') { return $false }
        return $true
    }
    if ($Only.Count -and $Only -notcontains $part) { return $false }
    if ($Skip -contains $part) { return $false }
    if ($NoDevice -and $deviceParts -contains $part) { return $false }
    $true
}

# --- T498: the data step's plan and the closing rule, before the sweep's folder is made ---------------------------------
# T87: rainier-osm.pmtiles (the OpenMapTiles profile) is optional: copied when present, never warned about, because no part
# needs it (the demo page reads it only with ?osm=openmaptiles). T299: the montblanc pair and its graph (the route sheet's
# drives, the features drive step) are optional too. T498: so is rainier-dem-small.pmtiles, the by-hand small DEM pack
# (machines.md, The Rainier DEM pack) a worktree's out\ lacked in T467's runs.
$packs = @('rainier-dem.pmtiles', 'rainier-outdoors.pmtiles')
$optionalPacks = @('rainier-osm.pmtiles', 'rainier-dem-small.pmtiles', 'montblanc-outdoors.pmtiles', 'montblanc-dem.pmtiles', 'montblanc-outdoors-graph.idx')
$drivePair = @('montblanc-outdoors.pmtiles', 'montblanc-dem.pmtiles')
$localOut = Join-Path $repo 'out'
# T441: the montblanc files are also looked for in the main checkout's out\ and in the out\ beside DYSTOPO_CACHE (the
# checkout whose cache the sweep shares), after -DataDir: the v0.1.53 draft sweep's -DataDir held only the Rainier
# pair, so the features drive step fell back to rainier, a drive no sweep had run before.
$extraDirs = @((Join-Path $mainCheckout 'out')) + $(if ($env:DYSTOPO_CACHE) { @(Join-Path (Split-Path -Parent $env:DYSTOPO_CACHE) 'out') } else { @() })
# Per file: present (in out\ already), copy (from the first folder that has it; never linked, and never a file onto itself)
# or absent. The data step below runs the copies; -DryRun prints the plan.
function Get-DataPlan([string]$outDir, [string]$dataDir, [string[]]$extra, [string[]]$needed, [string[]]$optional) {
    foreach ($f in @($needed) + @($optional)) {
        $dst = Join-Path $outDir $f
        $e = [ordered]@{ file = $f; needed = ($needed -contains $f); action = 'absent'; from = $null }
        if (Test-Path -LiteralPath $dst) { $e.action = 'present' }
        else {
            $dirs = @($dataDir) + $(if ($f -like 'montblanc-*') { @($extra) } else { @() })
            foreach ($dir in $dirs | Where-Object { $_ }) {
                $src = Join-Path $dir $f
                if ((Test-Path -LiteralPath $src) -and ([IO.Path]::GetFullPath($src) -ne [IO.Path]::GetFullPath($dst))) { $e.action = 'copy'; $e.from = $dir; break }
            }
        }
        [pscustomobject]$e
    }
}
$dataPlan = @(Get-DataPlan $localOut $DataDir $extraDirs $packs $optionalPacks)
$noDrive = @($dataPlan | Where-Object { $drivePair -contains $_.file -and $_.action -eq 'absent' } | ForEach-Object { $_.file })
# A closing sweep: -Closing, or the -Out folder's -w<n> (sweep-summary.py's sweep_wave reads the same).
$closingWhy = if ($Closing) { '-Closing' } elseif ((Split-Path -Leaf $Out) -match '-w(\d+)(?:\D|$)') { "-Out $(Split-Path -Leaf $Out), wave $($Matches[1])" } else { '' }
$refusal = ''
if ($closingWhy -and $noDrive.Count -and (Want 'features')) {
    $looked = @(); foreach ($d in @($localOut, $DataDir) + $extraDirs) { if ($d -and @($looked | Where-Object { $_ -eq [IO.Path]::GetFullPath($d) }).Count -eq 0) { $looked += [IO.Path]::GetFullPath($d) } }
    $refusal = "refused: driveFixtureMissing: this closing sweep ($closingWhy) runs features, whose drive step needs the Mont Blanc pair; " +
        "$($noDrive -join ', ') found in none of $($looked -join ', '). Build the pair once on this PC (docs/reference/machines.md, " +
        'The Mont Blanc drive pair), or pass -Skip features and say so in the log'
}
# T610: the server that the part areas has to itself, on -BasePort+8. The phone's vector tiles must come from what this PC holds,
# never from the public map host, so every host is behind a proxy that nobody answers but the elevation sources' (the head of
# tools/areas-part.py). With its graph pass on (no --no-build-graphs): only a server that has made its map's routes says that the
# map's pieces are complete, which the step server-pieces needs. Its sync database is its own. T621: and so is its tile cache, which
# holds one version of the public map ([cacheDir], tools/areas-cache.py): the shared one goes on to a new version every week and then
# holds next to nothing of it. tools/areas-scenario.ps1 reads these functions and Wait-MapPieces out of this file.
$areasPort = $BasePort + 8
function Find-AreasCache([string[]]$dirs) { # the first folder of [dirs] with a set in it, else where make puts one
    foreach ($d in $dirs) { $c = Join-Path $d 'areas-cache'; if (Test-Path (Join-Path $c 'openfreemap\planet.json')) { return $c } }
    Join-Path $dirs[0] 'areas-cache'
}
function Assert-AreasCache([string]$python, [string]$dir) { # refuses in areas-cache.py's words, which name the command to run
    $said = & $python -I tools/areas-cache.py check --dir $dir
    $set = try { "$said" | ConvertFrom-Json } catch { $null }
    if (-not $set) { throw "refused: tools/areas-cache.py check said nothing about $dir" }
    if (-not $set.ok) { throw "refused: $($set.why)" }
}
function Complete-AreasElevation([string]$python, [string]$dir, [int]$port) { # what the set has no rendered elevation of, this server makes now: a step counts it as lacking
    $r = try { "$(& $python -I tools/areas-cache.py render --dir $dir --server "http://127.0.0.1:$port")" | ConvertFrom-Json } catch { $null }
    if (-not $r) { return 'the elevation tiles were not asked for' }
    $lost = $r.asked - $r.rendered
    $names = if ($lost) { " ($((@($r.notGiven) | Select-Object -First 5) -join ', ')$(if ($lost -gt 5) { ', ...' }))" }
    "elevation: $($r.rendered) tile(s) made in $($r.seconds) s, $lost not given$names$(if ($r.notAsked) { ", $($r.notAsked) of them not asked for: the limit of $($r.limitS) s" })"
}
function Get-AreasServer([int]$port, [string]$packDir, [string]$outDir, [string]$cacheDir) {
    $dead = (@('https', 'http') | ForEach-Object { "-D$_.proxyHost=127.0.0.1 -D$_.proxyPort=9" }) -join ' '
    [ordered]@{ name = 'areas-server'; port = $port; phone = "http://10.0.2.2:$port"
        argv = @('serve', '--live', '--port', "$port", '--dem', (Join-Path $packDir 'rainier-dem.pmtiles'), '--osm', (Join-Path $packDir 'rainier-outdoors.pmtiles'))
        env = @{ DEVTOOL_OPTS = $dead + ' "-Dhttp.nonProxyHosts=localhost|127.*|prd-tnm.s3.amazonaws.com|tnmaccess.nationalmap.gov|copernicus-dem-30m.s3.amazonaws.com|cdn.proj.org"'
            DYSTOPO_SYNC_DB = (Join-Path $outDir 'areas-server.db')
            DYSTOPO_CACHE = $cacheDir; DYSTOPO_TILE_CACHE = $cacheDir } } # both: source elevation is kept under the first, and the shared cache is only read
}
$areasCache = Find-AreasCache (@($localOut, $DataDir) + $extraDirs)
if ($DryRun) {
    $as = Get-AreasServer $areasPort $localOut $Out $areasCache
    [ordered]@{ dryRun = $true; out = $Out; closing = [bool]$closingWhy; closingWhy = $closingWhy; data = $dataPlan
        driveFixtureMissing = $noDrive; refused = $(if ($refusal) { $refusal } else { $null })
        servers = @([ordered]@{ name = $as.name; port = $as.port; run = [bool]($DeviceServer -eq 'live' -and (Want 'areas')); command = "devtool.bat $($as.argv -join ' ')"; env = $as.env }) # T610
        areasCeiling = [ordered]@{ sumS = $areasSumS; ceilingS = (Part-Ceiling 'areas'); steps = @($areasSteps.Keys | ForEach-Object { [ordered]@{ step = $_; s = $areasSteps[$_].s; from = $areasSteps[$_].from } }); notRun = $areasNotRun }
        parts = @($runOrder | ForEach-Object { [ordered]@{ name = $_; run = [bool](Want $_) } }) } | ConvertTo-Json -Depth 4 -Compress
    exit $(if ($refusal) { 1 } else { 0 })
}
if ($refusal) { throw $refusal }
# end T498

New-Item -ItemType Directory -Force $Out | Out-Null
$steps = Join-Path $Out 'steps.tsv'
# T99: steps.tsv is written through Write-Steps (below), never Add-Content: Add-Content opens the file without read
# sharing, so a reader holding it open (tail -F, an editor) made every append throw and the whole sweep die
# (2026-10-14). Lines are also kept in memory; a line that could not be written is written with the rest at the end.
$script:stepLines = New-Object System.Collections.Generic.List[string]
$script:stepsBehind = $false
function Write-Steps([string[]]$lines, [switch]$Rewrite) {
    $mode = if ($Rewrite) { [IO.FileMode]::Create } else { [IO.FileMode]::Append }
    for ($i = 0; $i -lt 20; $i++) {
        try {
            $fs = [IO.FileStream]::new($steps, $mode, [IO.FileAccess]::Write, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
            try {
                $bytes = [Text.Encoding]::UTF8.GetBytes((@($lines | ForEach-Object { "$_`r`n" }) -join ''))
                $fs.Write($bytes, 0, $bytes.Length)
            } finally { $fs.Dispose() }
            return $true
        } catch { Start-Sleep -Milliseconds 250 }
    }
    Write-Host "[sweep] could not write $steps after 20 tries; its lines are kept and written at the end"
    $false
}
$null = Write-Steps @() -Rewrite
$serial = "emulator-$EmuPort"

# --- ports: never the coordinator's, never one already in use ----------------------------------------------
$reserved = @(8765, 8686, 8687)
$ports = [ordered]@{ 'demo-server' = $BasePort; 'serve' = $BasePort + 1; 'serve-live' = $BasePort + 2; 'firstrun-server' = $BasePort + 3
    'ui-server' = $BasePort + 4; 'network-server' = $BasePort + 5; 'network-proxy' = $BasePort + 6; 'update-mock' = $BasePort + 7
    'areas-server' = $BasePort + 8 } # T610
if (-not $NoDevice) { $ports['debug-forward'] = $Port; $ports['release-probe'] = $Port + 1; $ports['bothunits-forward'] = $Port + 2 }
if (-not $PhonePort) { $PhonePort = $Port + 3 } # T303
if ($Phone) { $ports['phone-forward'] = $PhonePort }
if (-not $NoDevice -and $EmuPort -eq 5554) { throw "-EmuPort 5554 is the coordinator's emulator; pick another" }
if (-not $MatrixEmuPort) { $MatrixEmuPort = $EmuPort + 2 }
if (($Matrix -or -not $NoBothUnits) -and -not $NoDevice -and $MatrixEmuPort -eq 5554) { throw "-MatrixEmuPort 5554 is the coordinator's emulator; pick another" }
if ($BothUnits -and $NoBothUnits) { throw '-BothUnits and -NoBothUnits together' }

# T105: only the ports of the parts that will run are checked, so a -BasePort range may hold a reserved or busy port that
# no selected part uses (-BasePort 8760 puts the network part's server on 8765, the coordinator's viewer).
$portParts = @{ 'demo-server' = @('demo-static'); 'serve' = @('demo-serve'); 'firstrun-server' = @('first-run', 'bothunits')
    'serve-live' = @('live') + $(if ($DeviceServer -eq 'live') { $deviceParts } else { @() })
    'ui-server' = @('features', 'features-routes', 'permissions', 'upgrade'); 'network-server' = @('network'); 'network-proxy' = @('network'); 'update-mock' = @('update')
    'areas-server' = $(if ($DeviceServer -eq 'live') { @('areas') } else { @() }) # T610
    'debug-forward' = $deviceParts; 'release-probe' = $deviceParts; 'bothunits-forward' = @('bothunits'); 'phone-forward' = $phoneParts }
# T191: whether a TCP port is taken. The listener table first; then a bind of the wildcard address with exclusive use,
# which fails while any socket holds the port: inside the agents' sandbox the table leaves out listeners (a listener
# held by python on 127.0.0.1, even the asking process's own, was missing from GetActiveTcpListeners, netstat and
# Get-NetTCPConnection alike on 2026-10-31), so the table alone said free and the boot went on to fail.
function Test-PortHeld([int]$p) {
    if (@([System.Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners() | Where-Object { $_.Port -eq $p }).Count) { return $true }
    $sock = [Net.Sockets.Socket]::new([Net.Sockets.AddressFamily]::InterNetwork, [Net.Sockets.SocketType]::Stream, [Net.Sockets.ProtocolType]::Tcp)
    try { $sock.ExclusiveAddressUse = $true; $sock.Bind([Net.IPEndPoint]::new([Net.IPAddress]::Any, $p)); $false } catch { $true } finally { $sock.Close() }
}

foreach ($k in $ports.Keys) {
    if (-not @($portParts[$k] | Where-Object { Want $_ }).Count) { continue }
    $p = $ports[$k]
    if ($reserved -contains $p) { throw "$k port $p is reserved for the coordinator (8765 live viewer, 8686/8687); pick another -BasePort/-Port" }
    if (Test-PortHeld $p) { throw "$k port $p is already in use; pick another -BasePort/-Port" } # T191: the table or a bind
}

function Step([string]$name, $code, [double]$seconds, [string]$note = '') {
    $line = "$name`t$code`t$([math]::Round($seconds, 1))`t$($note -replace '[\t\r\n]', ' ')"
    $script:stepLines.Add($line)
    if ($script:stepsBehind) { $script:stepsBehind = -not (Write-Steps $script:stepLines.ToArray() -Rewrite) }
    else { $script:stepsBehind = -not (Write-Steps @($line)) }
    Write-Host ("[sweep] {0,-12} {1,-5} {2,7:N1} s {3}" -f $name, $(if ("$code" -eq '0') { 'ok' } elseif ("$code" -eq 'skip') { 'skip' } else { "exit $code" }), $seconds, $note)
}

function Skipped([string]$name, [string]$why) { Step $name 'skip' 0 $why }

function Quote([string]$a) {
    if ($a -eq '') { return '""' }
    if ($a -match '[\s"]') { return '"' + ($a -replace '"', '\"') + '"' }
    $a
}

# T191: kills one process and its descendants by the recorded PID (taskkill /T walks the tree from it; nothing is
# matched by name). Returns the PIDs taskkill reported terminated, for the steps.tsv note.
function Stop-Tree([int]$id) {
    $eap = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
    try {
        $out = @(& taskkill.exe /PID $id /T /F 2>&1 | ForEach-Object { "$_" })
    } catch { $out = @("taskkill failed: $($_.Exception.Message)") } finally { $ErrorActionPreference = $eap }
    $killed = @($out | ForEach-Object { if ($_ -match 'PID (\d+)') { $Matches[1] } })
    if (-not $killed.Count) { try { (Get-Process -Id $id -ErrorAction Stop).Kill(); $killed = @("$id") } catch { } }
    $killed -join ', '
}

# T191: the part running now: its ceiling and its deadline (set by Part), and the note of a part that hit it.
$script:partDeadline = $null
$script:partCeiling = 0
$script:partCeilingSource = 'table' # T528
$script:partMovedS = 0.0 # T528: the seconds the running part's deadline was moved on (not counted)
$script:partReboots = 0 # T555: the emulator restarts inside the running part (their time is in partMovedS)
$script:partTimedOut = ''

# T528: one line of the record per eligible part run (Part decides: exit 0 on the first attempt, not retried), appended
# with read sharing and retried as steps.tsv's lines are; none with -NoRecord, -InjectHang or -InjectSlow. A line that
# cannot be written is a warning, never a red.
$script:recordCommit = $null
$script:recordOff = $(if ($NoRecord) { '-NoRecord' } elseif ($InjectHang -or $InjectSlow) { 'an injected part (-InjectHang or -InjectSlow)' } elseif (-not $timesPath) { 'no record file' } else { '' })
function Add-TimesRecord([string]$name, [double]$countedS, [int]$restarts = 0, [double]$movedS = 0) {
    if ($script:recordOff) { return }
    if ($null -eq $script:recordCommit) { $script:recordCommit = "$(& git -C $repo rev-parse --short HEAD 2>$null)".Trim() }
    # T555: restarts and movedS (the restarts inside the part and the seconds left out, release build included) beside the
    # counted time; Get-RecordTimes reads countedS alone.
    $line = [ordered]@{ part = $name; machine = $machineLabel; countedS = [math]::Round($countedS, 1); restarts = $restarts; movedS = [math]::Round($movedS, 1); commit = $script:recordCommit; date = (Get-Date).ToString('s') } | ConvertTo-Json -Compress
    try {
        $dir = Split-Path -Parent $timesPath
        if ($dir -and -not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force $dir | Out-Null }
        for ($i = 0; $i -lt 20; $i++) {
            try {
                $fs = [IO.FileStream]::new($timesPath, [IO.FileMode]::Append, [IO.FileAccess]::Write, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
                try { $bytes = [Text.Encoding]::UTF8.GetBytes("$line`n"); $fs.Write($bytes, 0, $bytes.Length) } finally { $fs.Dispose() }
                return
            } catch { if ($i -eq 19) { throw }; Start-Sleep -Milliseconds 250 }
        }
    } catch { Write-Host "[sweep] ${name}: its time was not recorded in ${timesPath}: $($_.Exception.Message)" }
}

# Runs one program to completion with stdout and stderr in files; returns the exit code. Start-Process
# -Wait would also wait for the Gradle daemon the wrapper leaves behind, so wait on the process itself.
# T191: the wait is bounded, by the part's deadline inside a part (-TimeoutS shortens it), by -TimeoutS alone for a
# -Cleanup call (it runs after a part's deadline too: stopping the part's own emulator), and by $outsideTimeoutS
# elsewhere. At the deadline the program's process tree is killed by its PID; at a part's deadline Run throws and the
# part ends with "timeout" on its steps.tsv line; at its own -TimeoutS it returns 'timeout'.
function Run([string]$exe, [string[]]$argv, [string]$stdout, [string]$stderr, [int]$TimeoutS = 0, [switch]$Cleanup) {
    $own = if ($TimeoutS -gt 0) { (Get-Date).AddSeconds($TimeoutS) } elseif ($Cleanup -or -not $script:partDeadline) { (Get-Date).AddSeconds($outsideTimeoutS) } else { $null }
    $byPart = (-not $Cleanup) -and $script:partDeadline -and (-not $own -or $script:partDeadline -le $own)
    $deadline = if ($byPart) { $script:partDeadline } else { $own }
    $p = Start-Process -FilePath $exe -ArgumentList (($argv | ForEach-Object { Quote $_ }) -join ' ') -NoNewWindow -PassThru `
        -RedirectStandardOutput $stdout -RedirectStandardError $stderr -WorkingDirectory $repo
    $null = $p.Handle  # makes ExitCode available after the wait
    # T233: while a device part runs, the wait is cut into 2 s slices (the guard reads every 2 s too) and the emulator's private bytes read between them.
    while ($true) {
        $ms = [math]::Max(0, [math]::Min([double][int]::MaxValue, ($deadline - (Get-Date)).TotalMilliseconds))
        $slice = if ($script:emuWatch) { [math]::Min($ms, 2000) } else { $ms }
        if ($p.WaitForExit([int]$slice)) { return $p.ExitCode }
        if ($slice -ge $ms) { break }
        # T492: a reboot the part asked for at a step boundary; its time moves the part's deadline on (Ensure-EmulatorBetween).
        # T555 (finding 2026-12-14): whatever the reboot throws, this program goes first, by its PID, so no part's program
        # outlives the part waiting for an answer that will not come.
        try { $answered = (-not $Cleanup -and $script:emuWatch -eq $true -and (Answer-RebootRequest)) }
        catch {
            $killed = Stop-Tree $p.Id
            $null = $p.WaitForExit(30000)
            throw "$($_.Exception.Message); $([IO.Path]::GetFileName($exe)) (PID $($p.Id)) killed by PID (taskkill /T: $(if ($killed) { $killed } else { 'none reported' }))"
        }
        if ($answered -and $byPart) { $deadline = $script:partDeadline }
        if (-not $Cleanup -and (Test-EmuLost)) {
            $killed = Stop-Tree $p.Id
            $null = $p.WaitForExit(30000)
            throw "$($script:emuLost); $([IO.Path]::GetFileName($exe)) (PID $($p.Id)) killed by PID (taskkill /T: $(if ($killed) { $killed } else { 'none reported' }))"
        }
    }
    $killed = Stop-Tree $p.Id
    $gone = $p.WaitForExit(30000)
    $what = "$([IO.Path]::GetFileName($exe)) (PID $($p.Id)) and its process tree killed by PID (taskkill /T: $(if ($killed) { $killed } else { 'none reported' })$(if (-not $gone) { '; still running 30 s later' }))"
    if ($byPart) {
        $script:partTimedOut = "timed out at its ceiling of $($script:partCeiling) s: $what"
        throw $script:partTimedOut
    }
    Write-Host "[sweep] $([IO.Path]::GetFileName($exe)) did not finish within its time: $what"
    'timeout'
}

# T191: the trimmed stdout of a short program (adb, gh) under a bounded wait; '' when it failed or ran out of time.
$script:toolRuns = 0
function Tool-Text([string]$exe, [string[]]$argv, [int]$TimeoutS = 60, [switch]$Cleanup) {
    $dir = Join-Path $Out 'tool'
    New-Item -ItemType Directory -Force $dir | Out-Null
    $script:toolRuns++
    $o = Join-Path $dir "$($script:toolRuns).out.log"
    $code = Run $exe $argv $o (Join-Path $dir "$($script:toolRuns).err.log") -TimeoutS $TimeoutS -Cleanup:$Cleanup
    if ("$code" -ne '0' -or -not (Test-Path $o)) { return '' }
    "$(Get-Content -Raw $o)".Trim()
}

# T191: who holds a console port pair, for a message: the listener table's owners, else (the sandbox hides them there)
# the processes whose command line names "-port <console port>", which is how an emulator is started. Read only:
# nothing is ever stopped by this (CLAUDE.md: never stop a process found by name or command line).
function Describe-PortHolder([int[]]$ports, [int]$consolePort) {
    $ids = @(foreach ($port in $ports) { Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | ForEach-Object { $_.OwningProcess } })
    $ids = @($ids | Where-Object { $_ } | Sort-Object -Unique)
    if (-not $ids.Count) {
        $ids = @(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue | Where-Object { $_.CommandLine -match "(^|\s)-port\s+$consolePort(\s|$)" } | ForEach-Object { $_.ProcessId })
    }
    $who = @($ids | ForEach-Object { $n = (Get-Process -Id $_ -ErrorAction SilentlyContinue).ProcessName; "PID $_$(if ($n) { " ($n)" })" })
    if ($who.Count) { $who -join ', ' } else { 'a process the listener table does not show' }
}

# T191 (finding 2026-10-31: a rerun lost device-boot to the killed run's console ports, "ports 5640/5641 are in use",
# 35 s in): before a boot, waits up to $timeoutS (50 s, so the part ends within a minute) for the console port pair
# (<port>, <port>+1) to be free and for adb to list no emulator-<port>. Returns '' then, or at once when that serial already runs this very AVD (android-emu.ps1
# reuses it); otherwise the reason, naming the serial adb lists and each holder's PID. The caller boots nothing then,
# and stops nothing it did not start.
function Wait-ConsolePorts([int]$emuPort, [string]$avdName, [int]$timeoutS = 50) {
    $pair = @($emuPort, ($emuPort + 1))
    $s = "emulator-$emuPort"
    $t0 = Get-Date
    while ($true) {
        $listed = ''
        if ((Tool-Text $adbExe @('devices') 30) -match "(?m)^$([regex]::Escape($s))\s+(\S+)") {
            $listed = $Matches[1]
            if ($listed -eq 'device') {
                $name = @((Tool-Text $adbExe @('-s', $s, 'emu', 'avd', 'name') 30) -split "`r?`n")[0].Trim()
                if ($name -eq $avdName) { return '' }
                if ($name) { $listed = "device, AVD $name" }
            }
        }
        $held = @($pair | Where-Object { Test-PortHeld $_ })
        $waited = ((Get-Date) - $t0).TotalSeconds
        if (-not $held.Count -and -not $listed) {
            if ($waited -ge 1) { Write-Host ("[sweep] console ports {0} free after {1:N0} s" -f ($pair -join '/'), $waited) }
            return ''
        }
        if ($waited -ge $timeoutS) { break }
        Start-Sleep -Seconds 2
    }
    $parts = @(if ($held.Count) { "$($held -join ' and ') held by $(Describe-PortHolder $pair $emuPort)" })
    if ($listed) { $parts += "adb lists $s ($listed)" }
    "console ports $($pair -join '/') not free after $timeoutS s ($($parts -join '; ')); not booting $s on them"
}

# --- T233: the sweep's emulator under T231's guard ----------------------------------------------------------
# The qemu PID comes from the emulator's lock (emulators.lockDir of .claude/hooks/policy.json, emulator-<EmuPort>.json),
# checked to still run an emulator image, never found by name. While a device part runs, Run reads its private bytes
# every 2 s; the part's steps.tsv line gets the figures and device\emu-private.tsv a row. Before each device part (and
# each device tour run after the first) an emulator the sweep booted is stopped and booted again when its private bytes
# are past -EmuRebootGB, or when it is gone (its guard or a hand stopped it); a part whose emulator went away while it
# ran is killed after 20 s and ends failed, with the guard's line when the guard stopped it.
$emuImage = '^(qemu-system-[\w.-]+|emulator\d*)(\.exe)?$'
function Get-EmuLockFile {
    $dir = '~/.dystopo/emulators'
    try { $e = (Get-Content -Raw (Join-Path $repo '.claude\hooks\policy.json') | ConvertFrom-Json).emulators; if ($e -and $e.lockDir) { $dir = [string]$e.lockDir } } catch { }
    if ($dir -eq '~' -or $dir -match '^~[\\/]') { $dir = Join-Path $env:USERPROFILE $dir.Substring(1).TrimStart('\', '/') }
    Join-Path $dir "emulator-$EmuPort.json"
}
$emuLockFile = Get-EmuLockFile
function Format-Gb($bytes) { if ($null -eq $bytes) { 'none' } else { '{0:n1} GB' -f ($bytes / 1GB) } }
$script:emuWatch = $false     # a device part runs: Run samples
$script:emuSeen = $false      # the emulator ran at some point of this part
$script:emuPeak = 0.0         # this part's peak private bytes
$script:emuRunPeak = 0.0      # the device tour run's peak
$script:emuGoneSince = $null
$script:emuLost = ''          # why this part lost its emulator, for its steps.tsv line
$script:emuBroken = ''        # a reboot failed: the device parts after it fail with this
$script:emuReboots = 0
$script:emuPhase = 'debug'    # 'release' from the release part on: a reboot then boots with -BootOnly
# The sweep's emulator's qemu private bytes, or $null when it does not run. Updates the peaks while a part watches.
function Read-EmuPrivate {
    $l = $null
    try { $l = Get-Content -Raw -LiteralPath $emuLockFile -ErrorAction Stop | ConvertFrom-Json } catch { }
    if (-not $l -or -not $l.pid -or $l.serial -ne $serial -or $l.avd -ne $Avd) { return $null }
    $p = Get-Process -Id ([int]$l.pid) -ErrorAction SilentlyContinue
    if (-not $p -or "$($p.ProcessName).exe" -notmatch $emuImage) { return $null }
    $b = [double]$p.PrivateMemorySize64
    if ($script:emuWatch) {
        $script:emuSeen = $true
        if ($b -gt $script:emuPeak) { $script:emuPeak = $b }
        if ($b -gt $script:emuRunPeak) { $script:emuRunPeak = $b }
    }
    $b
}
# The guard's log of the sweep's AVD (android-emu.ps1 writes it in this checkout's out\) and its stop lines since $skip.
function Get-GuardLog { Join-Path $repo "out\emulator-guard-$Avd.log" }
function Get-GuardLineCount { $f = Get-GuardLog; if (Test-Path $f) { @(Get-Content $f).Count } else { 0 } }
function Get-GuardStops([int]$skip) {
    $f = Get-GuardLog
    if (-not (Test-Path $f)) { return @() }
    @(Get-Content $f | Select-Object -Skip $skip | Where-Object { $_ -match "guard pid \d+: $([regex]::Escape($serial)) \(" } |
        ForEach-Object { ($_ -replace '^\S+\s+', '').Trim() })
}
# Called by Run between its 2 s slices: once the emulator a part was using is gone for 20 s, the part has lost it.
function Test-EmuLost {
    if (-not $script:emuWatch -or $script:emuLost) { return $false }
    $b = Read-EmuPrivate
    if (-not $script:emuSeen -or "$($script:emuWatch)" -eq 'boot') { return $false } # device-boot: android-emu.ps1 reports its own. T292: as a string; $true -eq 'boot' is True in PowerShell, so a lost emulator was never seen mid-part, only after the body ended
    if ($null -ne $b) { $script:emuGoneSince = $null; return $false }
    if (-not $script:emuGoneSince) { $script:emuGoneSince = Get-Date; return $false }
    if (((Get-Date) - $script:emuGoneSince).TotalSeconds -lt 20) { return $false }
    $script:emuLost = Describe-EmuLost
    $true
}
function Describe-EmuLost {
    $g = @(Get-GuardStops $script:guardSkip)
    if ($g.Count) { "the emulator's guard stopped $serial while the part ran: $($g[-1])" }
    else { "$serial stopped while the part ran, not by its guard (no stop line in out\emulator-guard-$Avd.log)" }
}
# T610 (finding 2026-12-25-the-app-did-not-answer-once-in-a-search-step): a boot can end with sys.boot_completed and yet be no
# phone to test on: its graphics never answered the host, so no app drew, `screencap` gave nothing, and the system UI was
# reported 72 s after the boot. A boot is good only when a whole picture has come and no am_anr line of the event log names the
# system UI. The line of another app (the messaging app has one after most good boots) is no fault.
$bootPictureTries = 6 # 5 s apart
$bootSettleS = 80     # from the end of the boot to the look at the event log
$bootTries = 3        # the boot and at most two more
function Find-PictureFault([string]$file) {
    $b = [byte[]]@()
    try { $b = [IO.File]::ReadAllBytes($file) } catch { }
    $text = [Text.Encoding]::GetEncoding(28591).GetString($b)
    $size = if ($text.Length -ge 24) { [int]$b[18] * 256 + $b[19]; [int]$b[22] * 256 + $b[23] } else { 0, 0 }
    if ($size[0] -and $size[1] -and $text.StartsWith("$([char]0x89)PNG`r`n$([char]0x1a)`n", [StringComparison]::Ordinal) -and $text.Substring(12, 4) -ceq 'IHDR' -and
        $text.Substring($text.Length - 8, 4) -ceq 'IEND') { return '' }
    "no picture from the phone ($(if ($text.Length) { "$($text.Length) bytes that are no whole PNG" } else { 'empty' }))"
}
# $bootS: the guest's clock (epoch s) at the boot's end; a line later than $bootSettleS after it is no fault of the boot. Without a time it counts.
function Find-SystemUiFault([string]$events, [long]$bootS = 0) {
    if (-not $events.Trim()) { return 'the event log was not read' }
    foreach ($m in [regex]::Matches($events, '(?m)^[ \t]*(?:(\d{9,})\.)?.*\bam_anr\s*:\s*\[\d+,\d+,com\.android\.systemui[,:\]]')) {
        $after = if ($bootS -and $m.Groups[1].Success) { [long]$m.Groups[1].Value - $bootS } else { $null }
        if ($null -eq $after -or $after -le $bootSettleS) { return "the system UI did not respond (am_anr com.android.systemui$(if ($null -ne $after) { ", $after s after the boot" }))" }
    }
    ''
}
# The check of the boot that has just ended: '' or what is wrong with it. Every wait is bounded; the picture and the event log
# stay in device\ as <name>.png and <name>-events.log. -Later: only the picture now; Settle-Boot looks at the event log.
$script:bootPending = $null
function Test-Boot([string]$name, [switch]$Later) {
    $boot = @{ name = $name; until = (Get-Date).AddSeconds($bootSettleS); guestS = 0 }
    if ("$(Tool-Text $adbExe @('-s', $serial, 'shell', 'date', '+%s') 30 -Cleanup)" -match '^\d{9,}$') { $boot.guestS = [long]$Matches[0] }
    $file = Join-Path $dev "$name.png"
    foreach ($i in 1..$bootPictureTries) {
        if ($i -gt 1) { Start-Sleep -Seconds 5 }
        $null = Run $adbExe @('-s', $serial, 'exec-out', 'screencap', '-p') $file (Join-Path $dev "$name-picture.err.log") -Cleanup -TimeoutS 20
        $fault = Find-PictureFault $file
        if (-not $fault) { break }
    }
    if ($fault) { return "$fault, $bootPictureTries tries" }
    if (-not $Later) { return Read-BootEvents $boot }
    $null = Tool-Text $adbExe @('-s', $serial, 'logcat', '-b', 'events', '-G', '16M') 30 -Cleanup # so that a long part does not push the boot's lines out
    $script:bootPending = $boot
    ''
}
function Read-BootEvents($boot) {
    Start-Sleep -Seconds ([math]::Max(0, [math]::Ceiling(($boot.until - (Get-Date)).TotalSeconds)))
    $argv = @('-s', $serial, 'logcat', '-d', '-b', 'events', '-v', 'epoch')
    $events = Tool-Text $adbExe $argv 60 -Cleanup
    if (-not $events) { $events = Tool-Text $adbExe $argv 60 -Cleanup }
    [IO.File]::WriteAllText((Join-Path $dev "$($boot.name)-events.log"), $events)
    if ($boot.guestS -and $events -match '(?m)^[ \t]*(\d{9,})\.' -and [long]$Matches[1] -gt $boot.guestS + $bootSettleS) {
        $script:partNote = (@($script:partNote, "the event log no longer held the first $bootSettleS s after the boot") | Where-Object { $_ }) -join '; ' }
    Find-SystemUiFault $events $boot.guestS
}
# The look at the event log that Test-Boot -Later left: when the part has ended, or before a reboot inside it takes the log away.
# The fault stays in $script:bootFault until Part reads it. A lost emulator has no log, and is T292's.
function Settle-Boot {
    $boot = $script:bootPending; $script:bootPending = $null
    if ($boot -and $null -ne (Read-EmuPrivate)) { $script:bootFault = Read-BootEvents $boot }
}
# end T610
# Before a device part or tour run: reboots the sweep's own emulator when it is past -EmuRebootGB or gone. Returns
# @{ Ok; Note }: Note is the reboot's line ('' when none was needed); Ok false when the reboot failed.
# T292: -Retry <reason> reboots whatever the private bytes: the part is run again after a device-class failure, and a fresh
# boot is the state its first run should have had.
# T492: -InPart, a reboot at a step boundary inside a part: always -BootOnly (the guest's disk keeps the builds, their
# data and the part's packs; a full boot's install and push would undo what the part set up, two-maps' fixture among it).
# T610: every boot is checked (Test-Boot); a bad one is stopped and booted again, at most $Tries boots in all, then the reboot has failed.
# -Later (Part, before a part's first run): the look at the event log waits for the part's end; $script:bootLeft boots are left then.
function Ensure-Emulator([string]$before, [string]$Retry = '', [switch]$InPart, [int]$Tries = $bootTries, [switch]$Later) {
    if ($script:emuBroken) { return @{ Ok = $false; Note = $script:emuBroken } }
    if (-not $script:emulatorStarted) { return @{ Ok = $true; Note = '' } } # one the sweep did not boot is left as it is
    $b = Read-EmuPrivate
    if (-not $Retry -and $null -ne $b -and $b -le $EmuRebootGB * 1GB) { return @{ Ok = $true; Note = '' } }
    $why = if ($null -eq $b) { "$serial was not running" } elseif ($Retry) { "the retry after $Retry" } else { "private $(Format-Gb $b) over $EmuRebootGB GB" }
    $script:emuReboots++
    $n = $script:emuReboots
    $sw = [Diagnostics.Stopwatch]::StartNew()
    Write-Host "[sweep] rebooting $serial before ${before}: $why"
    Settle-Boot # T610: a reboot inside a part
    $null = Run 'powershell.exe' ($emuArgs + @('-Stop')) (Join-Path $dev "emu-reboot$n-stop.log") (Join-Path $dev "emu-reboot$n-stop.err.log") -Cleanup -TimeoutS 300
    # Two tries, each after 60 s (the finding of 2026-11-05: a boot within about 10 s of a kill can exit at once; 60 s
    # worked). In T233's measuring run one boot 60 s after a stop found the console ports listening again although the
    # wait just before had found them free ("ports 5640/5641 are in use"); the second try is for that.
    $bootArgs = if ($InPart -or $script:emuPhase -eq 'release') { @('-BootOnly') } else { @('-Dem', $dem, '-Osm', $osm, '-Server', $deviceServerArg) }
    $fails = @()
    $after = $null
    $failed = 0
    foreach ($try in 1..$Tries) {
        Start-Sleep -Seconds 60
        $w = Wait-ConsolePorts $EmuPort $Avd
        $log = Join-Path $dev "emu-reboot$n-$try"
        $c = if ($w) { $w } else { Run 'powershell.exe' ($emuArgs + $bootArgs) "$log.log" "$log.err.log" -Cleanup -TimeoutS (1500 + $slotWaitS) } # T375: plus the wait for its slot
        $after = Read-EmuPrivate
        if ("$c" -eq '0' -and $null -ne $after) {
            $script:bootLeft = $Tries - $try
            $bad = Test-Boot "emu-reboot$n-$try" -Later:($Later -and $script:bootLeft -gt 0) # T610: the last boot is waited for
            if (-not $bad) { break }
            $fails += "try ${try}: a bad boot, $bad"
            Write-Host "[sweep] reboot of $serial, $($fails[-1])"
            $after = $null
            if ($try -lt $Tries) { $null = Run 'powershell.exe' ($emuArgs + @('-Stop')) "$log-stop.log" "$log-stop.err.log" -Cleanup -TimeoutS 300 }
            continue
        }
        $first = @(Get-Content "$log.err.log" -ErrorAction SilentlyContinue | Where-Object { $_ -match '\S' }) | Select-Object -First 1
        $fails += "try $try$(if ($w) { ": $w" } else { ": android-emu.ps1 exit $c$(if ($first) { " ($($first.Trim()))" }), device\emu-reboot$n-$try.err.log; console ports held by $(Describe-PortHolder @($EmuPort, ($EmuPort + 1)) $EmuPort)" })"
        Write-Host "[sweep] reboot of $serial, $($fails[-1])"
        $after = $null
        if (++$failed -ge 2) { break } # T233's two tries for a boot that does not come up
    }
    if ($null -eq $after) {
        $script:emuBroken = "the reboot of $serial before $before ($why) failed: $($fails -join '; ')"
        Add-Content -Encoding ascii (Join-Path $dev 'emu-reboots.log') "$(Get-Date -Format s) $($script:emuBroken)"
        return @{ Ok = $false; Note = $script:emuBroken }
    }
    $line = "rebooted $serial before ${before}: $why; stopped and booted again in $([math]::Round($sw.Elapsed.TotalSeconds)) s with the 60 s wait$(if ($fails.Count) { " (after $($fails -join '; '))" }), private $(Format-Gb $after)"
    # T273: android-emu.ps1 waits for the guest's storage (the package manager and a writable /sdcard) before it returns,
    # so the next part's install and push find it ready (features failed once at install-map on "Permission denied"
    # right after a reboot); its line goes on the reboot's. A snapshot load is not the sweep's path: measured in T273, a
    # load leaves the emulator 0.3 to 0.8 GB over a reboot's level and undoes the guest's disk (finding
    # docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md), so the reboot stays.
    $storage = @(Get-Content "$log.log" -ErrorAction SilentlyContinue | Where-Object { $_ -match '^guest storage ready' }) | Select-Object -Last 1
    if ($storage) { $line += "; $($storage.Trim())" }
    # end T273
    $screen = Set-ScreenNormal $before # T594
    if ($screen) { $line += "; $screen" }
    # T492: a reboot inside a part hands the step a guest up at least $inPartUptimeS s. The app's use-based timers count from
    # the guest's boot (SystemClock.elapsedRealtime) and start at 0, so within its first minute they have not run out: the
    # search index's recheck (PlaceSearch, RECHECK_MS 60 s) skipped a POST /search/recheck and features' search-cache
    # failed right after a reboot (T492's verification). Inside the reboot's time, so the part's deadline moves with it.
    if ($InPart) {
        $w0 = Get-Date; $up = $null
        while ($true) {
            if ("$(Tool-Text $adbExe @('-s', $serial, 'shell', 'cat', '/proc/uptime') 30)" -match '^\s*([\d.]+)') { $up = [double]$Matches[1] }
            if (($null -ne $up -and $up -ge $inPartUptimeS) -or ((Get-Date) - $w0).TotalSeconds -ge 120) { break }
            Start-Sleep -Seconds 2
        }
        $line += "; guest up $(if ($null -ne $up) { "$([math]::Round($up)) s" } else { 'not read' }) after $([math]::Round(((Get-Date) - $w0).TotalSeconds)) s of waiting (at least $inPartUptimeS s)"
    }
    Add-Content -Encoding ascii (Join-Path $dev 'emu-reboots.log') "$(Get-Date -Format s) $line"
    Write-Host "[sweep] $line"
    @{ Ok = $true; Note = $line }
}
# Inside a part, between two runs that each grow the emulator by about as much as a part (the device tour's runs, and
# first-run's two installs): the same check, its reboot's minutes moving the part's deadline on, as the release build's
# do. The reboot's line goes on the part's steps.tsv line. Returns false when the reboot failed.
function Ensure-EmulatorBetween([string]$before, [switch]$InPart, [switch]$Full, [string]$Retry = '', [int]$Tries = $bootTries) {
    # T555 (finding 2026-12-14, and wave 59's closing sweep): the part's deadline is off while the reboot runs, as the release
    # build's is. Before, a reboot that began within about 150 s of the deadline met it in its own adb calls (the guest's
    # uptime poll, Tool-Text without -Cleanup): the ceiling counted the reboot's minutes so far, killed that adb, not the
    # part's program, and left the part's android-ui.py running on as an orphan waiting for the reboot's answer.
    $savedDeadline = $script:partDeadline; $script:partDeadline = $null; $tb = Get-Date
    try { $r = Ensure-Emulator $before -Retry $Retry -InPart:$InPart -Tries $Tries }
    finally { if ($savedDeadline) { $moved = (Get-Date) - $tb; $script:partDeadline = $savedDeadline + $moved; $script:partMovedS += $moved.TotalSeconds } } # T528: not counted
    if ($savedDeadline -and $r.Note) { $script:partReboots++ } # T555: the restarts inside the part, on its line
    if ($r.Note) { $script:partNote = (@($script:partNote, $r.Note) | Where-Object { $_ }) -join '; ' }
    if ($r.Ok -and $r.Note) { $script:emuSeen = $false; $script:emuGoneSince = $null } # a new qemu process
    if ($Full) { return $r }
    $r.Ok
}

# T492: a part's request for a reboot at a step boundary (tools\android_emu_reboot.py, through DYSTOPO_EMU_REBOOT, set
# below once the device folder is known). The part writes device\emu-reboot-request.json ({id, step, reason, privateGb})
# when the emulator is past -EmuRebootGB before a step that starts the app's process, and waits; Run reads it between its
# 2 s slices, and this reboots the emulator as between parts (Ensure-Emulator -InPart: the same check, -BootOnly), moves
# the part's deadline on by the reboot's time, puts its line on the part's steps.tsv line, and answers in
# device\emu-reboot-done.json ({id, ok, rebooted, note}). Below the line it answers at once with no reboot.
$script:rebootRequestFile = ''
$inPartUptimeS = 75 # the app's 60 s timers (RECHECK_MS) run out, with 15 s to spare (Ensure-Emulator -InPart)
$script:rebootDoneFile = ''
$script:partName = ''
function Answer-RebootRequest {
    $f = $script:rebootRequestFile
    if (-not $f -or -not (Test-Path -LiteralPath $f)) { return $false }
    $req = $null
    try { $req = Get-Content -Raw -LiteralPath $f -ErrorAction Stop | ConvertFrom-Json } catch { return $false } # being written: the next slice
    Remove-Item -LiteralPath $f -Force -ErrorAction SilentlyContinue
    Write-Host "[sweep] $($script:partName) asks for a reboot before its step $($req.step): $($req.reason)"
    # Not watched while it reboots: the emulator is meant to be gone, and a Run inside (Wait-ConsolePorts' adb) must not
    # read that as the part losing it.
    $watch = $script:emuWatch
    $script:emuWatch = $false
    try { $r = Ensure-EmulatorBetween "$($script:partName)'s step $($req.step)" -InPart -Full } finally { $script:emuWatch = $watch }
    $answer = [ordered]@{ id = "$($req.id)"; ok = [bool]$r.Ok; rebooted = [bool]($r.Ok -and $r.Note); note = "$($r.Note)" }
    $tmp = "$($script:rebootDoneFile).tmp"
    [IO.File]::WriteAllText($tmp, ($answer | ConvertTo-Json -Compress))
    Move-Item -LiteralPath $tmp -Destination $script:rebootDoneFile -Force
    $true
}

# T498 (finding 2026-12-07, item 6): another app's error dialog left on the sweep's emulator ("Messages isn't responding",
# "Bluetooth keeps stopping") covers the screen until it is answered, so before each device part it is closed by its Close
# app button and named on the part's steps.tsv line, never a red; the app's own (Dystopo's, either build) is left for the
# part to meet and only named. The focused window says whether one is up (Android titles the dialogs "Application Not
# Responding: <process>" and "Application Error: <process>"); the dump gives the dialog's title and the button.
$ownPackage = 'io.github.jasondorjeshort.dystopo'
$dialogFocusRx = 'mCurrentFocus=Window\{\S+ u\d+ (Application (?:Not Responding|Error)): ([\w.:]+)\}'
# Pure: the dialog from `dumpsys window`'s focus line and a uiautomator dump, or $null when the focus is no error dialog.
function Find-SystemDialog([string]$focus, [string]$xml, [string]$own) {
    if ($focus -notmatch $dialogFocusRx) { return $null }
    $process = $Matches[2]
    $kind = if ($Matches[1] -eq 'Application Not Responding') { 'anr' } else { 'crash' }
    $title = ''; $tap = $null
    foreach ($m in [regex]::Matches("$xml", '<node [^>]*>')) {
        $a = @{}
        foreach ($kv in [regex]::Matches($m.Value, '([\w-]+)="([^"]*)"')) { $a[$kv.Groups[1].Value] = [Net.WebUtility]::HtmlDecode($kv.Groups[2].Value) }
        if ($a['resource-id'] -eq 'android:id/alertTitle') { $title = $a['text'] }
        $close = ($a['resource-id'] -eq 'android:id/aerr_close') -or ($a['text'] -eq 'Close app' -and $a['package'] -eq 'android')
        if ($close -and -not $tap -and $a['bounds'] -match '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') {
            $tap = '{0} {1}' -f [int](([int]$Matches[1] + [int]$Matches[3]) / 2), [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
        }
    }
    $package = ($process -split ':')[0]
    [ordered]@{ kind = $kind; process = $process; title = $(if ($title) { $title } else { "$process ($kind)" }); ours = ($package -eq $own -or $package -like "$own.*"); tap = $tap }
}
# Up to three dialogs, one after another; returns the note for the part's line ('' when none was up). Each is logged in
# device\system-dialogs.log.
function Close-SystemDialogs([string]$before) {
    $notes = @()
    for ($i = 0; $i -lt 3; $i++) {
        $focus = Tool-Text $adbExe @('-s', $serial, 'shell', 'dumpsys window | grep mCurrentFocus') 30 -Cleanup
        if ($focus -notmatch $dialogFocusRx) { break }
        $xml = Tool-Text $adbExe @('-s', $serial, 'exec-out', 'uiautomator', 'dump', '/dev/tty') 60 -Cleanup
        $d = Find-SystemDialog $focus $xml $ownPackage
        if (-not $d) { break }
        if ($d.ours) { $notes += "left the app's own dialog '$($d.title)' ($($d.process)) for the part"; break }
        if (-not $d.tap) { $notes += "a system dialog '$($d.title)' ($($d.process)) had no Close app button to tap"; break }
        $null = Tool-Text $adbExe (@('-s', $serial, 'shell', 'input', 'tap') + ($d.tap -split ' ')) 30 -Cleanup
        Start-Sleep -Seconds 1
        $notes += "closed a system dialog '$($d.title)' ($($d.process), $($d.kind)) by Close app"
    }
    if (-not $notes.Count) { return '' }
    $line = "before ${before}: $($notes -join '; ')"
    Add-Content -Encoding utf8 (Join-Path $dev 'system-dialogs.log') "$(Get-Date -Format s) $line"
    Write-Host "[sweep] $line"
    $line
}

# T594 (wave 60's close): the emulator died inside the device tour's cards step, which sets text size 2.0, and the setting
# outlives a reboot: every part after it ran at 2.0. So before each device part, and after every reboot (inside a part too),
# text size, display size and rotation are set to normal, and what was not normal is named on the part's steps.tsv line.
$screenRead = 'for k in font_scale user_rotation accelerometer_rotation; do echo $k=$(settings get system $k); done; wm density'
# Pure: what $screenRead's answer shows off normal, @{ found; fix }: the words for the note and the shell commands that set them.
# A setting never set ("null") is the system's default. Nothing readable in the answer: $null.
function Find-ScreenOffNormal([string]$text) {
    if ($text -notmatch '(?m)^font_scale=') { return $null }
    $r = [ordered]@{ found = @(); fix = @() }
    foreach ($s in @(@('font_scale', 1.0, 'text size', '1.0'), @('user_rotation', 0.0, 'rotation', '0'), @('accelerometer_rotation', 1.0, 'auto-rotate', '1'))) {
        if ($text -notmatch "(?m)^$($s[0])=([\d.]+)\s*$") { continue }
        if ([double]::Parse($Matches[1], [Globalization.CultureInfo]::InvariantCulture) -ne $s[1]) {
            $r.found += "$($s[2]) $($Matches[1])"; $r.fix += "settings put system $($s[0]) $($s[3])"
        }
    }
    if ($text -match '(?m)^Override density: (\d+)') { $r.found += "display size $($Matches[1]) dpi"; $r.fix += 'wm density reset' }
    $r
}
# Sets what is off normal on the sweep's emulator and reads it back; returns the note ('' when all was normal).
function Set-ScreenNormal([string]$before) {
    $off = Find-ScreenOffNormal (Tool-Text $adbExe @('-s', $serial, 'shell', $screenRead) 30 -Cleanup)
    if ($null -eq $off) { return "before ${before}: the text size, display size and rotation were not read" }
    if (-not $off.found.Count) { return '' }
    $null = Tool-Text $adbExe @('-s', $serial, 'shell', ($off.fix -join '; ')) 30 -Cleanup
    Start-Sleep -Seconds 3 # the configuration change recreates the app on screen
    $left = Find-ScreenOffNormal (Tool-Text $adbExe @('-s', $serial, 'shell', $screenRead) 30 -Cleanup)
    $line = "before ${before}: found $($off.found -join ', '); " +
        $(if ($null -eq $left) { 'set to normal, not read back' } elseif ($left.found.Count) { "still $($left.found -join ', ') after setting it to normal" } else { 'set to normal' })
    Add-Content -Encoding ascii (Join-Path $dev 'screen-normal.log') "$(Get-Date -Format s) $line"
    Write-Host "[sweep] $line"
    $line
}

# T498 (finding 2026-12-07, item 5): the emulator lost the host's LAN address in network and features once (a coordinator's
# note; cause unknown). When the step of such a part that needs the sweep's server over the LAN fails (Part's -LanSync), the
# part's lan log gets the host's IPv4 addresses, its adapters, the host's own GET of the server's /healthz at the LAN URL,
# and at 127.0.0.1, and the guest's ping and HTTP request (toybox nc) to the LAN address and to 10.0.2.2. When the server
# answers on the host and the guest gets nothing at the LAN address, the note says "the emulator could not reach the sweep's server", a device-class line (DEVICE_LINES in
# tools/sweep-summary.py), so the part is retried once after a reboot as T292 retries any; otherwise the failure is the
# part's own and stands (the log still says what was seen).
# Pure: the failed step of the part's report (android-ui.py's JSON) that is one of $steps, as @{ step; error }, or $null.
function Get-LanFailedStep([string]$text, [string[]]$steps) {
    $r = $null
    try { $r = "$text" | ConvertFrom-Json } catch { }
    if (-not $r) { foreach ($l in @("$text" -split "`n") | Where-Object { $_.Trim().StartsWith('{') }) { try { $r = $l | ConvertFrom-Json } catch { } } }
    foreach ($s in @($r.steps)) {
        if ($s -and $s.ok -eq $false -and $steps -contains "$($s.step)") { return [ordered]@{ step = "$($s.step)"; error = "$($s.error)" } }
    }
    $null
}
# Pure: the verdict from what was seen, each $true when it got an HTTP status line from the server: the host at the LAN URL
# and at 127.0.0.1, the guest at the LAN address and at 10.0.2.2 (the emulator's alias for the host).
function Get-LanVerdict([bool]$hostLan, [bool]$hostLoop, [bool]$guestLan, [bool]$guestAlias, [string]$where) {
    if ($guestLan) { return "the emulator reached $where afterwards: the failure stands as the part's" }
    if (-not $hostLan -and -not $hostLoop) { return "the server answered neither at $where nor at 127.0.0.1 on the host: the server's, not the network's" }
    "the emulator could not reach the sweep's server at $where (the host $(if ($hostLan) { 'could' } else { 'could only at 127.0.0.1: the LAN address did not answer' }); " +
        "10.0.2.2 from the emulator $(if ($guestAlias) { 'answered' } else { 'did not answer either' }))"
}
function Test-LanSync([string]$name, [hashtable]$lan, [int]$attempt) {
    $rep = Join-Path $Out "$name.json"
    $failed = Get-LanFailedStep "$(Get-Content -Raw -LiteralPath $rep -ErrorAction SilentlyContinue)" $lan.Steps
    if (-not $failed) { return '' }
    $log = Join-Path $Out "$name-lan$(if ($attempt -gt 1) { "-$attempt" }).log"
    $say = { param($t) Add-Content -Encoding utf8 $log $t }
    & $say "$(Get-Date -Format s) $name, step $($failed.step) failed: $($failed.error)"
    $probe = $null
    try {
        $probe = & $lan.Probe
        $url = "$($probe.Url)".TrimEnd('/')
        $u = [Uri]$url
        & $say "server: $url"
        & $say '--- host adapters and their IPv4 addresses'
        & $say ((@([Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces()) | ForEach-Object {
                    $v4 = @($_.GetIPProperties().UnicastAddresses | Where-Object { $_.Address.AddressFamily -eq 'InterNetwork' } | ForEach-Object { "$($_.Address)/$($_.PrefixLength)" })
                    "$($_.Name) ($($_.NetworkInterfaceType)): $($_.OperationalStatus), $([math]::Round($_.Speed / 1e6)) Mbps, IPv4 $(if ($v4.Count) { $v4 -join ' ' } else { 'none' })" }) -join "`r`n")
        $hget = { param($b) try { "HTTP $((Invoke-WebRequest -UseBasicParsing -TimeoutSec 10 "$b/healthz").StatusCode)" } catch { "no answer: $($_.Exception.Message)" } }
        $hostLine = & $hget $url
        & $say "--- host GET $url/healthz: $hostLine"
        $loopLine = & $hget "http://127.0.0.1:$($u.Port)"
        & $say "--- host GET http://127.0.0.1:$($u.Port)/healthz: $loopLine"
        $get = { param($h) Tool-Text $adbExe @('-s', $serial, 'shell', "printf 'GET /healthz HTTP/1.0\r\n\r\n' | nc -w 5 $h $($u.Port) 2>&1 | head -1") 30 -Cleanup }
        $ping = Tool-Text $adbExe @('-s', $serial, 'shell', "ping -c 1 -W 3 $($u.Host) 2>&1 | tail -2") 30 -Cleanup
        & $say "--- guest ping $($u.Host): $ping"
        $gLan = & $get $u.Host
        & $say "--- guest GET http://$($u.Host):$($u.Port)/healthz (nc): $gLan"
        $gAlias = & $get '10.0.2.2'
        & $say "--- guest GET http://10.0.2.2:$($u.Port)/healthz (nc): $gAlias"
        # The note names the port, not the address (notes reach summary.json and the log; the address stays in the lan log).
        $verdict = Get-LanVerdict ($hostLine -match '^HTTP 200') ($loopLine -match '^HTTP 200') ("$gLan" -match '^HTTP/1\.\d \d{3}') ("$gAlias" -match '^HTTP/1\.\d \d{3}') "the host's LAN address, port $($u.Port)"
    } catch { $verdict = "the LAN check failed: $($_.Exception.Message)" }
    finally { if ($probe -and $probe.Stop) { try { & $probe.Stop } catch { } } }
    & $say "verdict: $verdict"
    "LAN check after $($failed.step) ($([IO.Path]::GetFileName($log))): $verdict"
}
# end T498

# T91: the previous release's APK, pinned and checked: downloads the first asset matching $patterns plus the release's
# SHA256SUMS.txt into $dir, and stops unless the APK's SHA-256 is the one SHA256SUMS.txt lists for it. Writes
# previous.json (tag, file, sha256, expected, verified) next to it and returns the file.
function Get-PreviousApk([string]$tag, [string]$dir, [string[]]$patterns, [string]$logBase) {
    New-Item -ItemType Directory -Force $dir | Out-Null
    $argv = @('release', 'download', $tag) + @($patterns | ForEach-Object { @('-p', $_) }) + @('-p', 'SHA256SUMS.txt', '-D', $dir, '--clobber')
    $c = Run 'gh' $argv "$logBase.log" "$logBase.err.log"
    $apk = @(foreach ($p in $patterns) { Get-ChildItem $dir -Filter $p }) | Select-Object -First 1
    if ($c -ne 0 -or -not $apk) { throw "could not download $($patterns -join ' or ') of $tag" }
    $sums = Join-Path $dir 'SHA256SUMS.txt'
    if (-not (Test-Path $sums)) { throw "$tag has no SHA256SUMS.txt, so its APK cannot be checked" }
    $want = $null
    foreach ($line in Get-Content $sums) {
        if ($line -match '^([0-9a-fA-F]{64})\s+\*?(.+)$' -and $Matches[2].Trim() -eq $apk.Name) { $want = $Matches[1].ToLower(); break }
    }
    if (-not $want) { throw "SHA256SUMS.txt of $tag has no line for $($apk.Name)" }
    $hash = (Get-FileHash -Algorithm SHA256 $apk.FullName).Hash.ToLower()
    [ordered]@{ tag = $tag; file = $apk.Name; bytes = $apk.Length; sha256 = $hash; expected = $want; verified = ($hash -eq $want) } |
        ConvertTo-Json | Set-Content -Encoding ascii (Join-Path $dir 'previous.json')
    if ($hash -ne $want) { throw "the $tag APK $($apk.Name) has SHA-256 $hash, SHA256SUMS.txt says $want" }
    Write-Host "[sweep] previous release ${tag}: $($apk.Name) sha256 $hash (matches SHA256SUMS.txt)"
    $apk
}

# T292: whether a device part's failed first run is run again, and why: tools/sweep-summary.py --retry-check decides (the
# Part outcome codes emulator-gone and guard-stop, or a device-class line in the note or in what the part wrote since it
# started; its DEVICE_LINES; a golden, test, assertion, budget or timeout never), copies the run's text files to retry\<part># and appends retries.json. Returns the decision ({retry, reason, line, file}) or $null.
function Get-RetryReason([string]$name, $code, [string]$note, [datetime]$t0, [double]$seconds) {
    try {
        $dir = Join-Path $Out 'retry'
        New-Item -ItemType Directory -Force $dir | Out-Null
        $nf = Join-Path $dir "$name-note.txt"
        [IO.File]::WriteAllText($nf, $note, (New-Object Text.UTF8Encoding $false))
        $since = ([DateTimeOffset]$t0).ToUnixTimeMilliseconds() / 1000.0 - 1
        $o = Join-Path $dir "$name-check.json"
        $c = Run $py @('-I', (Join-Path $repo 'tools\sweep-summary.py'), $Out, '--retry-check', $name, '--code', "$code", '--since', "$since",
            '--seconds', "$([math]::Round($seconds, 1))", '--note-file', $nf) $o (Join-Path $dir "$name-check.err.log") -TimeoutS 120
        if ("$c" -ne '0') { Write-Host "[sweep] ${name}: the retry check failed (exit $c, retry\$name-check.err.log); not retried"; return $null }
        $r = Get-Content -Raw -LiteralPath $o | ConvertFrom-Json
        if ($r.retry) { Write-Host "[sweep] ${name}: retried once ($($r.reason): $($r.line))"; return $r }
    } catch { Write-Host "[sweep] ${name}: the retry check failed ($($_.Exception.Message)); not retried" }
    $null
}

# T454: -Before runs after the reboot check and before the body (and before a retry's body); -After runs once the
# part's last run has ended, whatever its exit (a timeout and a guard stop included), but not before a retry (whose
# -Before follows its reboot). Each returns @{ Ok; Note }; a failed -After turns a green part red. T498: -LanSync @{ Steps;
# Probe } names the report's steps that need the sweep's server over the LAN and a block giving @{ Url; Stop } (Test-LanSync).
# -InjectHang replaces
# only the body. A planned part ($script:planned, the startup budget's plan) is skipped or red here without running.
function Part([string]$name, [scriptblock]$body, [scriptblock]$Before = $null, [scriptblock]$After = $null, [hashtable]$LanSync = $null) {
    if ($script:planned.ContainsKey($name)) { $pl = $script:planned[$name]; if ($pl.action -eq 'skip') { Skipped $name $pl.reason } else { Step $name $pl.action 0 $pl.reason }; return $false } # T454
    if (-not (Want $name)) { Skipped $name $(if ($NoDevice -and $deviceParts -contains $name) { 'no device' } elseif ($name -eq 'matrix' -and -not $Matrix) { 'needs -Matrix' } elseif ($name -eq 'bothunits' -and $NoBothUnits) { '-NoBothUnits' } elseif ($phoneParts -contains $name -and -not $Phone) { 'needs -Phone' } else { 'not selected' }); return $false }
    # T233: a device part runs on an emulator under the sweep's threshold (rebooted first when past it or gone), and its
    # private bytes are read while it runs.
    $device = (-not $NoDevice) -and ($deviceParts -contains $name)
    # T292: a device part whose first run failed for the machine's sake (Get-RetryReason) is run once more, after a reboot
    # of the sweep's emulator, with a fresh ceiling; each run has its steps.tsv line, the first one saying why it was retried.
    $retry = $null
    $script:bootFault = ''; $tries = $bootTries # T610
    for ($attempt = 1; $attempt -le 2; $attempt++) {
        $rebootNote = ''
        $dialogNote = ''
        $screenNote = ''
        if ($device -and $name -ne 'device-boot') {
            $r = Ensure-Emulator $name $(if ($retry) { $retry.reason } else { '' }) -Tries $tries -Later:(-not $retry)
            if (-not $r.Ok) { Step $name 'error' 0 $r.Note; return $false }
            $rebootNote = $r.Note
            # T498: another app's error dialog closed first (a note, never a red; a check that fails is a note too).
            try { $dialogNote = Close-SystemDialogs $name } catch { $dialogNote = "the system dialog check before $name failed: $($_.Exception.Message)" }
            try { $screenNote = Set-ScreenNormal $name } catch { $screenNote = "the text size check before $name failed: $($_.Exception.Message)" } # T594
        }
        if ($device) {
            $script:guardSkip = Get-GuardLineCount
            $script:emuWatch = if ($name -eq 'device-boot') { 'boot' } else { $true }
            $script:emuSeen = $false; $script:emuPeak = 0.0; $script:emuRunPeak = 0.0; $script:emuGoneSince = $null; $script:emuLost = ''
            $emuStart = Read-EmuPrivate
        }
        $t0 = Get-Date
        $script:partName = $name # T492: Answer-RebootRequest's lines
        $sw = [System.Diagnostics.Stopwatch]::StartNew() # the seconds column: monotonic, so a clock change (DST) cannot make it negative
        $note = ''
        $script:partNote = '' # T105: a body may leave a note for its steps.tsv line (a retry and its reason)
        # T191: the part's ceiling; every Run inside it waits at most until this deadline.
        $ceilingInfo = Part-CeilingInfo $name # T528: the table, the record or the cap, or -PartTimeouts
        $script:partCeiling = $ceilingInfo.ceilingS
        $script:partCeilingSource = $ceilingInfo.source
        $script:partDeadline = $t0.AddSeconds($script:partCeiling)
        $script:partMovedS = 0.0 # T528: what the deadline was moved on by (reboots inside the part, the release build)
        $script:partReboots = 0 # T555
        $bodyS = $null
        $script:partTimedOut = ''
        $beforeNote = ''
        if ($Before) { try { $b = & $Before $attempt; $beforeNote = "$($b.Note)" } catch { $beforeNote = "before: $($_.Exception.Message)" } } # T454
        if ($InjectHang -eq $name) {
            # T191, a test of the ceiling: a child that starts a grandchild, prints its PID and both sleep past any ceiling.
            # T233: it also leaves an empty <part>.stdout.json, as a killed device tour does, for the retry count to read.
            [IO.File]::WriteAllText((Join-Path $Out "$name.stdout.json"), '')
            $body = { Run $py @('-I', '-c', "import subprocess, sys, time; g = subprocess.Popen([sys.executable, '-I', '-c', 'import time; time.sleep(100000)']); print('grandchild', g.pid, flush=True); time.sleep(100000)") (Join-Path $Out "$name.hang.log") (Join-Path $Out "$name.hang.err.log") }
        }
        elseif ($InjectSlow -eq $name) {
            # T528, a test of the record-based ceiling: a child that prints a line every 5 s for -InjectSlowS s and exits 0.
            $body = { Run $py @('-I', '-c', "import sys, time; n = int(sys.argv[1]); t0 = time.time(); [(print('slow', round(time.time() - t0), flush=True), time.sleep(min(5, n - 5 * i))) for i in range((n + 4) // 5)]; print('done', round(time.time() - t0, 1), flush=True)", "$InjectSlowS") (Join-Path $Out "$name.slow.log") (Join-Path $Out "$name.slow.err.log") }
        }
        try {
            # The body's last output is the exit code (anything it printed before that is ignored).
            $code = @(& $body) | Select-Object -Last 1
            if ($script:partTimedOut) { $code = 'timeout'; $note = $script:partTimedOut } # a body that caught it still timed out
        } catch {
            if ($script:partTimedOut) { $code = 'timeout'; $note = $script:partTimedOut }
            else { $code = 'error'; $note = "$($_.Exception.Message)" }
        } finally {
            $bodyS = $sw.Elapsed.TotalSeconds # T528: the part's time under its deadline (its -Before and body)
            $script:partDeadline = $null
        }
        # T528: the counted seconds (the deadline's moves left out), and the ceiling the part ran under, on its line.
        $countedS = [math]::Max(0.0, $bodyS - $script:partMovedS)
        $ceilingNote = "ceiling $($script:partCeiling) s ($($script:partCeilingSource)), counted $([math]::Round($countedS)) s"
        # T555: the restarts inside the part and the seconds left out with them, so the line shows what the ceiling counted.
        if ($script:partReboots -gt 0) { $ceilingNote += " ($($script:partReboots) restart$(if ($script:partReboots -ne 1) { 's' }) inside it, $([math]::Round($script:partMovedS)) s not counted)" }
        # T233: what the part did to its emulator, and whether it lost it (its guard, or a stop by hand).
        if ($device) {
            $emuEnd = Read-EmuPrivate
            $script:emuWatch = $false
            if (-not $script:emuLost -and $script:emuSeen -and $null -eq $emuEnd -and $name -ne 'device-boot') { $script:emuLost = Describe-EmuLost }
            # T610: a part that ran on a bad boot does not count, green or red: as with a lost emulator it is run once more (T292).
            Settle-Boot
            if ($script:bootFault -and -not $script:emuLost) { $script:emuLost = "a bad boot of $serial, seen while the part ran: $($script:bootFault)"; $tries = $script:bootLeft }
            $script:bootFault = ''
            if ($script:emuLost) {
                $how = if ($script:emuLost -match 'guard stopped') { 'guard-stop' } else { 'emulator-gone' }
                $rest = if ("$code" -eq 'error') { $note.Replace($script:emuLost, '').TrimStart(';', ' ') } else { (@("the part's own result: $code", $note) | Where-Object { $_ }) -join '; ' }
                $note = (@($script:emuLost, $rest) | Where-Object { $_ }) -join '; '
                $code = $how
            }
            $peak = if ($script:emuSeen) { $script:emuPeak } else { $null }
            $mem = "emulator private $(Format-Gb $emuStart) at the start, peak $(Format-Gb $peak), $(Format-Gb $emuEnd) at the end" +
                $(if ($null -ne $emuStart -and $null -ne $peak) { " (+$(Format-Gb ($peak - $emuStart)) to the peak)" } else { '' })
            $script:partNote = (@($rebootNote, $dialogNote, $screenNote, $script:partNote, $mem) | Where-Object { $_ }) -join '; '
            $tsv = Join-Path $dev 'emu-private.tsv'
            if (-not (Test-Path $tsv)) { Set-Content -Encoding ascii $tsv "part`tstartGB`tpeakGB`tendGB`trebooted`tlost" }
            $g = { param($v) if ($null -eq $v) { '' } else { '{0:f2}' -f ($v / 1GB) } }
            Add-Content -Encoding ascii $tsv ("$name`t$(& $g $emuStart)`t$(& $g $peak)`t$(& $g $emuEnd)`t$([bool]$rebootNote)`t$($script:emuLost -replace '[\t\r\n]', ' ')")
        }
        # T185: the retries the part's reports counted (screen captures, adb forwards restored, cut reads) on its steps.tsv line.
        # T233: an empty report (a program killed before it wrote one; Get-Content -Raw gives $null) counts nothing, and a
        # report that cannot be read leaves the counts out; neither may stop the sweep before its summary (2026-11-06).
        $n = @{}
        try {
            foreach ($f in @(Get-ChildItem $Out -Recurse -File -Include "$name.json", '*.stdout.json' -ErrorAction SilentlyContinue | Where-Object { $_.LastWriteTime -ge $t0 })) {
                $text = "$(Get-Content -Raw -LiteralPath $f.FullName -ErrorAction SilentlyContinue)"
                if (-not $text) { continue }
                foreach ($m in [regex]::Matches($text, '"(captureRetries|forwardRestores|incompleteReadRetries)":\s*(\d+)')) { $n[$m.Groups[1].Value] += [int]$m.Groups[2].Value } }
        } catch { Write-Host "[sweep] $name`: the retry counts were not read ($($_.Exception.Message))" }
        $counts = @($n.Keys | Sort-Object | Where-Object { $n[$_] } | ForEach-Object { '{0} {1}' -f $_, $n[$_] })
        $counts = $counts -join ', '
        if ($counts) { $script:partNote = (@($script:partNote, $counts) | Where-Object { $_ }) -join '; ' }
        if ($script:partNote) { $note = (@($script:partNote, $note) | Where-Object { $_ }) -join '; ' }
        if ($beforeNote) { $note = (@($beforeNote, $note) | Where-Object { $_ }) -join '; ' } # T454
        # T498: a step that needs the sweep's server over the LAN failed (a plain failure: not a lost emulator, a timeout or a
        # skip): the LAN check's line joins the note, where the retry check reads it.
        if ($LanSync -and $device -and "$code" -match '^-?\d+$' -and "$code" -ne '0') {
            $lanNote = try { Test-LanSync $name $LanSync $attempt } catch { "the LAN check failed: $($_.Exception.Message)" }
            if ($lanNote) { $note = (@($note, $lanNote) | Where-Object { $_ }) -join '; ' }
        }
        if ($attempt -eq 1 -and $device -and "$code" -ne '0') { $retry = Get-RetryReason $name $code $note $t0 $sw.Elapsed.TotalSeconds }
        if ($attempt -eq 1 -and $retry) {
            Step $name $code $sw.Elapsed.TotalSeconds "retried once ($($retry.reason): $($retry.line) [$($retry.file)]; the first run's logs in retry\$name\); $((@($note, $ceilingNote) | Where-Object { $_ }) -join '; ')"
            continue
        }
        if ($retry) { $note = "the retry after $($retry.reason), with a fresh ceiling of $($script:partCeiling) s; $note" }
        if ($After) { # T454
            $a = try { & $After "$code" } catch { @{ Ok = $false; Note = "after: $($_.Exception.Message)" } }
            if ($a.Note) { $note = (@($note, $a.Note) | Where-Object { $_ }) -join '; ' }
            if (-not $a.Ok -and "$code" -eq '0') { $code = 'after-failed' }
        }
        Step $name $code $sw.Elapsed.TotalSeconds ((@($note, $ceilingNote) | Where-Object { $_ }) -join '; ')
        if ("$code" -eq '0' -and $attempt -eq 1 -and -not $retry) { Add-TimesRecord $name $countedS $script:partReboots $script:partMovedS } # T528: eligible runs only
        return ("$code" -eq '0')
    }
}

# T105: the build-cache failure of the finding docs/findings/2026-10-14-debug-test-compile-loses-internal-after-cache-hit.md
# (a restored compile output whose module file lists only some of main's file facades, so a unit-test compile finds none of
# main's other top-level functions): "Unresolved reference" in a unit-test compile task. androidApp's main compiles no
# longer use the cache since T105; this is the check part's fallback for another module or a stale build directory.
function Test-StaleCompile([string[]]$logs) {
    $text = (@($logs | Where-Object { Test-Path $_ } | ForEach-Object { Get-Content -Raw $_ }) -join "`n")
    ($text -match "Task :[\w:-]*compile\w*UnitTestKotlin FAILED|Execution failed for task ':[\w:-]*compile\w*UnitTestKotlin'") -and
        ($text -match 'e: .*Unresolved reference')
}

# --- servers we start: PID only ----------------------------------------------------------------------------
$script:servers = @{}
function Start-Server([string]$name, [string]$exe, [string[]]$argv, [int]$port, [string]$readyPath, [int]$timeoutS = 120, [hashtable]$envVars = @{}) {
    $saved = @{}
    foreach ($k in $envVars.Keys) { $saved[$k] = [Environment]::GetEnvironmentVariable($k); [Environment]::SetEnvironmentVariable($k, $envVars[$k]) }
    try {
        $p = Start-Process -FilePath $exe -ArgumentList (($argv | ForEach-Object { Quote $_ }) -join ' ') -NoNewWindow -PassThru `
            -RedirectStandardOutput (Join-Path $Out "$name.log") -RedirectStandardError (Join-Path $Out "$name.err.log") -WorkingDirectory $repo
    } finally {
        foreach ($k in $saved.Keys) { [Environment]::SetEnvironmentVariable($k, $saved[$k]) }
    }
    $script:servers[$name] = $p.Id
    $deadline = (Get-Date).AddSeconds($timeoutS)
    if ($script:partDeadline -and $script:partDeadline -lt $deadline) { $deadline = $script:partDeadline } # T191
    while ((Get-Date) -lt $deadline) {
        if ($p.HasExited) { throw "$name exited before answering (see $name.err.log)" }
        try { if ((Invoke-WebRequest -UseBasicParsing -TimeoutSec 5 "http://127.0.0.1:$port$readyPath").StatusCode -eq 200) { return } } catch { }
        Start-Sleep -Milliseconds 500
    }
    if ($script:partDeadline -and (Get-Date) -ge $script:partDeadline) {
        $script:partTimedOut = "timed out at its ceiling of $($script:partCeiling) s waiting for $name to answer http://127.0.0.1:$port$readyPath"
        throw $script:partTimedOut
    }
    throw "$name did not answer http://127.0.0.1:$port$readyPath within $timeoutS s"
}

function Stop-Server([string]$name) {
    $id = $script:servers[$name]
    if (-not $id) { return }
    # The recorded PID and its children (devtool.bat -> java), nothing matched by name.
    & taskkill.exe /PID $id /T /F 2>&1 | Out-Null
    $script:servers.Remove($name)
}

# T81: the release APK, built once per sweep with a derived version (as release.yml does), so it installs over the
# published release; android-release.ps1 and android-firstrun.py then use it as it is.
$script:releaseBuilt = $false
$apkCopies = Join-Path $Out 'apk'
# T293: the release key is read only by Gradle in the checkout that holds tools\release.properties (the main checkout)
# and, for a build made elsewhere, by tools\sign-release.ps1, which re-signs an APK with the main checkout's key and
# prints only its certificate's SHA-256. No worktree holds a copy of the key.
$script:keyHere = Test-Path (Join-Path $repo 'tools\release.properties')
# Re-signs $apk in place; returns what signed it ('sign-release.ps1 <cert prefix>', or 'debug key' when the main
# checkout has no key either, the build's own fallback). <base>.json and <base>.err.log hold the script's output.
function Sign-Release([string]$apk, [string]$base) {
    $code = Run 'powershell.exe' @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $repo 'tools\sign-release.ps1'), '-Apk', $apk) "$base.json" "$base.err.log" -TimeoutS 300
    if ("$code" -eq '2') { Write-Host "[sweep] no release key in the main checkout: $([IO.Path]::GetFileName($apk)) keeps the debug key"; return 'debug key' }
    $r = try { Get-Content -Raw "$base.json" | ConvertFrom-Json } catch { $null }
    if ("$code" -ne '0' -or -not $r -or -not $r.ok) { throw "sign-release.ps1 failed on $([IO.Path]::GetFileName($apk)) (exit $code; see $base.json)" }
    "sign-release.ps1 $($r.certSha256.Substring(0, 11))"
}
function Build-Release {
    if ($script:releaseBuilt) { return }
    $count = "$(& git rev-list --count HEAD 2>$null)".Trim()
    $desc = "$(& git describe --tags --always 2>$null)".Trim() -replace '^v', ''
    # T191: the build is every release part's prerequisite, not the work of the part that happens to come first, so it
    # has its own ceiling ($releaseBuildS) and the part's deadline moves on by the time it took (526 s in a fresh worktree
    # on the loaded second PC, 2026-10-31, against the part's own 150 to 220 s).
    $savedDeadline = $script:partDeadline; $script:partDeadline = $null; $tb = Get-Date
    try {
        $code = Run $gradle @(':androidApp:assembleRelease', "-PdystopoVersion=$desc-sweep", "-PdystopoVersionCode=$count") (Join-Path $Out 'assemble-release.log') (Join-Path $Out 'assemble-release.err.log') -TimeoutS $releaseBuildS
    } finally { if ($savedDeadline) { $moved = (Get-Date) - $tb; $script:partDeadline = $savedDeadline + $moved; $script:partMovedS += $moved.TotalSeconds } } # T528: not counted
    if ("$code" -eq 'timeout') { throw "assembleRelease did not finish within $releaseBuildS s (killed by PID; see assemble-release.log)" }
    if ($code -ne 0) { throw "assembleRelease failed (see assemble-release.err.log)" }
    # T105: the sweep's own copies of the release APKs, which every release part installs: the update part's second build
    # (versionCode +1) overwrites androidApp\build\outputs\apk\release, and the parts after it, and a later check of the
    # APK the release part tried, must not pick that one up. apks.json lists them with their SHA-256.
    # T293: a checkout without the key (a task worktree) built them with the debug key; each copy is re-signed in place
    # by tools\sign-release.ps1 with the main checkout's key, and apks.json's bytes and SHA-256 are read after that.
    New-Item -ItemType Directory -Force $apkCopies | Out-Null
    $list = foreach ($f in Get-ChildItem (Join-Path $repo 'androidApp\build\outputs\apk\release') -Filter '*.apk') {
        Copy-Item -LiteralPath $f.FullName -Destination $apkCopies -Force
        $copy = Join-Path $apkCopies $f.Name
        $signedBy = if ($script:keyHere) { 'gradle' } else { Sign-Release $copy (Join-Path $apkCopies "$($f.BaseName).sign") }
        [ordered]@{ file = $f.Name; bytes = (Get-Item -LiteralPath $copy).Length; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $copy).Hash.ToLower(); signedBy = $signedBy }
    }
    [ordered]@{ version = "$desc-sweep"; versionCode = [int]$count; apks = @($list) } | ConvertTo-Json -Depth 4 | Set-Content -Encoding ascii (Join-Path $apkCopies 'apks.json')
    $script:releaseBuilt = $true
}

# T105: the sweep's copy of the release APK for a device's ABI (the universal one when there is no split for it).
function Release-Apk([string]$s) {
    Build-Release
    $abi = Tool-Text $adbExe @('-s', $s, 'shell', 'getprop', 'ro.product.cpu.abi') # T191: a bounded wait
    if ($draftMode) { # T400: the draft's own file names (dystopo-<tag>-universal.apk; per-ABI files as -<abi>.apk)
        $byAbi = @(Get-ChildItem -LiteralPath $apkCopies -Filter "*-$abi.apk" -ErrorAction SilentlyContinue) | Select-Object -First 1
        if ($abi -and $byAbi) { return $byAbi.FullName }
        return $script:universalApk
    }
    $apk = Join-Path $apkCopies "androidApp-$abi-release.apk"
    if ($abi -and (Test-Path $apk)) { return $apk }
    Join-Path $apkCopies 'androidApp-universal-release.apk'
}
$script:universalApk = Join-Path $apkCopies 'androidApp-universal-release.apk' # T400: the draft's own name in draft mode

# T400: the newest build-tools' program (apksigner.bat, aapt2.exe), as tools\sign-release.ps1 finds apksigner; '' when none.
function Find-BuildTool([string]$file) {
    $sdkDir = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:USERPROFILE 'Android\sdk' }
    $hit = Get-ChildItem -Directory (Join-Path $sdkDir 'build-tools') -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' } |
        Sort-Object { [version]$_.Name } | ForEach-Object { Join-Path $_.FullName $file } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -Last 1
    if ($hit) { $hit } else { '' }
}
# T400: what the APK says of itself, read and never changed: the first signer's certificate SHA-256 (apksigner verify
# --print-certs, which also checks the signature) and the version (aapt2 dump badging). A field that cannot be read is
# left out and its reason kept in certError / versionError; nothing here stops the run (the install would refuse a bad file).
function Read-ApkFacts([string]$file) {
    $f = [ordered]@{}
    $signer = Find-BuildTool 'apksigner.bat'
    if (-not $signer) { $f.certError = 'no apksigner under the SDK build-tools' } else {
        $t = Tool-Text $signer @('verify', '--print-certs', $file) 120
        if ($t -match 'Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]{64})') { $f.certSha256 = (($Matches[1].ToUpper() -split '(..)' | Where-Object { $_ }) -join ':') }
        else { $f.certError = 'apksigner verify --print-certs did not verify it (tool\ logs of this sweep)' }
    }
    $aapt = Find-BuildTool 'aapt2.exe'
    if (-not $aapt) { $f.versionError = 'no aapt2 under the SDK build-tools' } else {
        $t = Tool-Text $aapt @('dump', 'badging', $file) 120
        if ($t -match "versionCode='(\d+)'\s+versionName='([^']*)'") { $f.versionCode = [int]$Matches[1]; $f.versionName = $Matches[2] }
        else { $f.versionError = 'aapt2 dump badging read no version' }
    }
    $f
}
# T400: the draft's APKs (or -Apk's file) become the sweep's apk\ copies before any part runs, and Build-Release builds
# nothing after it. -FromDraft: gh release download <tag> -p *.apk -p SHA256SUMS.txt into apk\ (-DraftDir: copied from that
# folder), then each APK's SHA-256 against its SHA256SUMS.txt line: a missing line or a different hash refuses the run
# (apks.json is written first, with expected and verified per file). -Apk: the file copied as it is, no checksum to hold it
# to. A universal APK must be among them. Nothing is re-signed. Sets $script:universalApk and $script:draftTag.
$script:draftTag = ''
function Get-DraftApks {
    New-Item -ItemType Directory -Force $apkCopies | Out-Null
    $sums = $null
    if ($FromDraft) {
        $script:draftTag = $FromDraft
        if ($DraftDir) {
            foreach ($f in @(Get-ChildItem -LiteralPath $DraftDir -File | Where-Object { $_.Name -like '*.apk' -or $_.Name -eq 'SHA256SUMS.txt' })) { Copy-Item -LiteralPath $f.FullName -Destination $apkCopies -Force }
        } else {
            $c = Run 'gh' @('release', 'download', $FromDraft, '-p', '*.apk', '-p', 'SHA256SUMS.txt', '-D', $apkCopies, '--clobber') (Join-Path $Out 'draft-download.log') (Join-Path $Out 'draft-download.err.log')
            if ("$c" -ne '0') { throw "refused: gh release download $FromDraft failed (exit $c; draft-download.err.log)" }
        }
        $sums = Join-Path $apkCopies 'SHA256SUMS.txt'
        if (-not (Test-Path -LiteralPath $sums)) { throw "refused: the draft $FromDraft has no SHA256SUMS.txt, so its APKs cannot be checked" }
        $from = "draft $FromDraft"
    } else {
        Copy-Item -LiteralPath $Apk -Destination $apkCopies -Force
        $from = $Apk
    }
    $files = @(Get-ChildItem -LiteralPath $apkCopies -Filter '*.apk' | Sort-Object Name)
    if (-not $files.Count) { throw "refused: $from has no APK" }
    $want = @{}
    if ($sums) { foreach ($line in Get-Content -LiteralPath $sums) { if ($line -match '^([0-9a-fA-F]{64})\s+\*?(.+)$') { $want[$Matches[2].Trim()] = $Matches[1].ToLower() } } }
    $bad = @()
    $list = foreach ($f in $files) {
        $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $f.FullName).Hash.ToLower()
        $e = [ordered]@{ file = $f.Name; bytes = $f.Length; sha256 = $hash }
        if ($sums) {
            $e.expected = $want[$f.Name]
            $e.verified = ($hash -eq $e.expected)
            if (-not $e.expected) { $bad += "SHA256SUMS.txt of $FromDraft has no line for $($f.Name)" }
            elseif (-not $e.verified) { $bad += "$($f.Name) has SHA-256 $hash, SHA256SUMS.txt says $($e.expected)" }
        }
        $e.signedBy = 'as published (not re-signed)'
        foreach ($kv in (Read-ApkFacts $f.FullName).GetEnumerator()) { $e[$kv.Key] = $kv.Value }
        $e
    }
    $universal = @($files | Where-Object { $_.Name -match 'universal' }) | Select-Object -First 1
    if (-not $universal -and $Apk) { $universal = $files[0] } # -Apk: the file given is the universal APK
    $first = @($list) | Select-Object -First 1
    # -Apk of a published build (versionName 0.1.46-alpha, never a sweep's -sweep build): its tag, for Get-PrevRelease.
    if ($Apk -and "$($first.versionName)" -match '^\d+\.\d+\.\d+-alpha$') { $script:draftTag = "v$($first.versionName)" }
    $head = [ordered]@{ from = $from; version = $first.versionName; versionCode = $first.versionCode; apks = @($list) }
    if ($FromDraft) { $head.tag = $FromDraft }
    $head.checkoutCommit = "$(& git rev-parse --short HEAD 2>$null)".Trim() # the debug build's tree, beside the draft
    $head | ConvertTo-Json -Depth 4 | Set-Content -Encoding ascii (Join-Path $apkCopies 'apks.json')
    if ($bad.Count) { throw "refused: $($bad -join '; ') (apk\apks.json); nothing was installed" }
    if (-not $universal) { throw "refused: $from has no universal APK (files: $(($files | ForEach-Object { $_.Name }) -join ', '))" }
    $script:universalApk = $universal.FullName
    $script:releaseBuilt = $true # Build-Release builds nothing from here on
    Write-Host "[sweep] release APK from ${from}: $(@($list | ForEach-Object { "$($_.file) sha256 $($_.sha256)$(if ($sums) { ' (matches SHA256SUMS.txt)' }) cert $(if ($_.certSha256) { $_.certSha256.Substring(0, 11) } else { $_.certError })" }) -join '; ')"
    $head
}
# T400: the release the upgrade part starts from when -PrevRelease is not given: the newest published release, except that
# with a draft's tag (-FromDraft, or the tag -Apk's versionName names) it is the release published before that tag, so a
# draft checked after it was published never upgrades from itself.
function Get-PrevRelease {
    if ($PrevRelease) { return $PrevRelease }
    $tag = $script:draftTag
    if (-not $tag) { return (Tool-Text 'gh' @('release', 'list', '--exclude-drafts', '--limit', '1', '--json', 'tagName', '--jq', '.[0].tagName')) } # T191: bounded
    # PowerShell 5.1's ConvertFrom-Json gives a JSON array as one object down the pipe: ForEach-Object unrolls it.
    $parsed = try { ConvertFrom-Json (Tool-Text 'gh' @('release', 'list', '--exclude-drafts', '--limit', '50', '--json', 'tagName,publishedAt')) } catch { @() }
    $rows = @($parsed | ForEach-Object { $_ } | Where-Object { $_.tagName -and $_.publishedAt } | Sort-Object { [datetime]$_.publishedAt } -Descending)
    $at = [array]::IndexOf(@($rows | ForEach-Object { $_.tagName }), $tag)
    $pick = if ($at -ge 0) { $rows | Select-Object -Skip ($at + 1) -First 1 } else { $rows | Select-Object -First 1 }
    if ($pick) { $pick.tagName } else { '' }
}

# T81: a standalone server config on all interfaces (the emulator reaches it at the host's LAN address).
function Server-Config([string]$dir, [int]$port, [string[]]$withPacks = @()) {
    New-Item -ItemType Directory -Force $dir, (Join-Path $dir 'out') | Out-Null
    foreach ($f in $withPacks) { Copy-Item -LiteralPath $f -Destination (Join-Path $dir 'out') -Force }
    $tbHome = @((Join-Path $repo 'tilebuild\build\install\tilebuild'), (Join-Path $mainCheckout 'tilebuild\build\install\tilebuild')) | Where-Object { Test-Path $_ } | Select-Object -First 1
    $cfg = [ordered]@{ bind = '0.0.0.0'; port = $port; cacheDir = $(if ($env:DYSTOPO_CACHE) { $env:DYSTOPO_CACHE } else { Join-Path $repo 'cache' })
        outDir = (Join-Path $dir 'out'); logRequests = $false }
    if ($tbHome) { $cfg.tilebuildHome = $tbHome }
    $path = Join-Path $dir 'server.json'
    $cfg | ConvertTo-Json | Set-Content -Encoding ascii $path
    $path
}

$script:lan = ''
function Lan-Address {
    if ($script:lan) { return $script:lan }
    $script:lan = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue | Where-Object {
            $_.IPAddress -notmatch '^(127\.|169\.254\.)' -and $_.PrefixOrigin -in @('Dhcp', 'Manual') } |
        Sort-Object { if (Get-NetRoute -InterfaceIndex $_.InterfaceIndex -DestinationPrefix '0.0.0.0/0' -ErrorAction SilentlyContinue) { 0 } else { 1 } } |
        Select-Object -First 1).IPAddress
    if (-not $script:lan) { throw 'no LAN IPv4 address on this host' }
    $script:lan
}

$py = 'python'
$adbExe = Join-Path $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:USERPROFILE 'Android\sdk' }) 'platform-tools\adb.exe'
$gradle = Join-Path $repo 'gradlew.bat'
$devtool = Join-Path $repo 'devtool\build\install\devtool\bin\devtool.bat'
$meta = [ordered]@{ host = 'windows'; startedAt = (Get-Date).ToString('s'); noDevice = [bool]$NoDevice; noDaemon = [bool]$NoDaemon; emuMemoryMb = $EmuMemory
    commit = "$(& git rev-parse --short HEAD 2>$null)".Trim(); partTimeoutS = $PartTimeout
    # T528: each part's ceiling as it runs (table, record, cap or override), the record read and whether this sweep writes it
    partTimeoutsS = $($cm = [ordered]@{}; foreach ($p in $runOrder) { $cm[$p] = Part-Ceiling $p }; $cm)
    ceilingSources = $($cm = [ordered]@{}; foreach ($p in $runOrder) { $cm[$p] = (Part-CeilingInfo $p).source }; $cm)
    timesFile = $(if ($timesPath) { $timesPath } else { $null }); recordOff = $(if ($script:recordOff) { $script:recordOff } else { $null })
    emuLimitGB = $EmuLimitGB; emuRebootGB = $EmuRebootGB # T233
    machine = $machineLabel # T486: the PC's label, so a later sweep's -Prev compares times only on the same machine
    closing = $(if ($closingWhy) { $closingWhy } else { $null }) } # T498: why this is a closing sweep (-Closing, the folder's -w<n>), or null
if ($RerunOf) { $meta['rerunOf'] = $RerunOf } # T292
# T400: the draft's APKs fetched and checked before anything runs (a refusal ends the run here, exit 1, no part run).
if ($draftMode) { $drafted = Get-DraftApks; $meta['apkFrom'] = $drafted.from; $meta['apkVersion'] = $drafted.version; $meta['parts'] = @($Only) }
# T454: the startup part's budget on this PC (android-startup.py --which-budget, startup-budget.json): its own budget, or
# a skip with its reason while the skip counter (tools/startup-judged.json) allows, or red (no-budget). Decided before the
# device parts, so a skip boots nothing for it.
$startupBudget = 'tools/launch-budget.json'
if (Want 'startup') {
    $sbFile = Join-Path $Out 'startup-budget.json'
    $c = Run $py @('-I', 'tools/android-startup.py', '--which-budget') $sbFile (Join-Path $Out 'startup-budget.err.log') -TimeoutS 120
    $sb = try { Get-Content -Raw -LiteralPath $sbFile | ConvertFrom-Json } catch { $null }
    if ("$c" -ne '0' -or -not $sb) { $script:planned['startup'] = @{ action = 'no-budget'; reason = "android-startup.py --which-budget failed (exit $c; startup-budget.err.log)" } }
    elseif ($sb.action -eq 'run') { $startupBudget = "$($sb.budget)" }
    else { $script:planned['startup'] = @{ action = "$($sb.action)"; reason = "$($sb.reason)" } }
    $meta['startupBudget'] = $sb
}
# end T454
$meta | ConvertTo-Json | Set-Content -Encoding utf8 (Join-Path $Out 'meta.json')

$emulatorStarted = $false
try {
    # --- data ----------------------------------------------------------------------------------------------
    # The plan made before the folder (T498, above: which files, from where, the optional ones never warned about).
    foreach ($e in $dataPlan | Where-Object { $_.action -eq 'copy' }) {
        $dst = Join-Path $localOut $e.file
        if (-not (Test-Path -LiteralPath $dst)) {
            New-Item -ItemType Directory -Force $localOut | Out-Null
            Copy-Item -LiteralPath (Join-Path $e.from $e.file) -Destination $dst
            Write-Host "[sweep] copied $($e.file) from $($e.from)"
        }
    }
    $missing = @($packs | Where-Object { -not (Test-Path (Join-Path $localOut $_)) })
    if ($missing.Count) { Write-Host "[sweep] missing in out\: $($missing -join ', ') (demo and device parts will fail)" }
    $noDrive = @($drivePair | Where-Object { -not (Test-Path (Join-Path $localOut $_)) })
    if ($noDrive.Count) {
        Write-Host "[sweep] WARNING: missing in out\ and in -DataDir, $($extraDirs -join ', '): $($noDrive -join ', '); the features drive step drives on rainier (no fuel line)"
        $meta['driveFixtureMissing'] = $noDrive
        $meta | ConvertTo-Json | Set-Content -Encoding utf8 (Join-Path $Out 'meta.json')
    }

    # --- JVM parts ----------------------------------------------------------------------------------------
    $null = Part 'check' {
        $c = Run $gradle @('check', '--continue') (Join-Path $Out 'check.log') (Join-Path $Out 'check.err.log')
        if ("$c" -ne '0' -and (Test-StaleCompile @((Join-Path $Out 'check.log'), (Join-Path $Out 'check.err.log')))) {
            # Once: :androidApp:clean drops the stale outputs and --no-build-cache keeps a cached entry from coming back.
            $script:partNote = "retried once after :androidApp:clean with --no-build-cache: the first run's unit-test compile reported Unresolved reference (check-first.log)"
            Move-Item -Force (Join-Path $Out 'check.log') (Join-Path $Out 'check-first.log')
            Move-Item -Force (Join-Path $Out 'check.err.log') (Join-Path $Out 'check-first.err.log')
            $null = Run $gradle @(':androidApp:clean') (Join-Path $Out 'check-clean.log') (Join-Path $Out 'check-clean.err.log')
            $c = Run $gradle @('check', '--continue', '--no-build-cache') (Join-Path $Out 'check.log') (Join-Path $Out 'check.err.log')
        }
        $c
    }
    $null = Part 'server' { Run $gradle @(':server:installDist') (Join-Path $Out 'server.log') (Join-Path $Out 'server.err.log') }
    $null = Part 'notices' { Run $py @('-I', 'tools/notices.py', '--check') (Join-Path $Out 'notices.log') (Join-Path $Out 'notices.err.log') }

    $debugDeviceParts = @('device-boot', 'device-tour', 'routes', 'search', 'probe', 'bothunits')
    $debugDeviceParts += 'startup' # T268 (end T268)
    $debugDeviceParts += 'a11y' # T270 (end T270)
    $debugDeviceParts += 'two-maps' # T339 (end T339)
    $debugDeviceParts += 'areas' # T571 (end T571)
    $needDevtool = @('tour', 'demo-serve', 'live', 'sync-sim', 'route-sheet') + $(if ($DeviceServer -eq 'live' -and -not $NoDevice) { $debugDeviceParts } else { @() }) |
        Where-Object { Want $_ }
    # T436: roads-fitness runs devtool roads-survey
    if (Want 'roads-fitness') { $needDevtool = @($needDevtool) + 'roads-fitness' }
    # end T436
    $script:devtoolBuilt = '' # T610: the commit the install was built from, by this sweep
    if ($needDevtool) {
        $code = Run $gradle @(':devtool:installDist') (Join-Path $Out 'devtool-install.log') (Join-Path $Out 'devtool-install.err.log')
        if ($code -ne 0) { Write-Host "[sweep] :devtool:installDist failed (exit $code); devtool parts will fail" }
        else { $script:devtoolBuilt = $meta.commit }
    }

    # T436: layer B's fitness line (ADR 0073 task 5): one z7 region surveyed under the source's build stamp, judged against
    # tools/roads-b-baseline.json (tools/roads-fitness.py: its bands and verdicts); the verdict and the stamps are the
    # steps.tsv note. Placed before tour so that -SweepThrough roads-fitness runs only server, notices and this part.
    $null = Part 'roads-fitness' {
        $rfJson = Join-Path $Out 'roads-fitness.json'
        $c = Run $py @('-I', 'tools/roads-fitness.py', 'run', '--devtool', $devtool, '--out', (Join-Path $Out 'roads-fitness')) $rfJson (Join-Path $Out 'roads-fitness.err.log')
        try {
            $v = Get-Content -Raw $rfJson | ConvertFrom-Json
            $script:partNote = "$($v.verdict): build $($v.build)" + $(if ($v.newBuild) { ", baseline $($v.baselineBuild)" } else { '' }) +
                $(if (@($v.changes).Count) { "; outside the bands: $(@($v.changes | ForEach-Object { $_.figure }) -join ', ')" } else { '' })
        } catch { $script:partNote = "no verdict read from roads-fitness.json" }
        $c
    }
    # end T436

    $null = Part 'tour' {
        # Public areas only: the tour's default also reads devtool.local.json in the main checkout.
        $areas = ((Get-Content -Raw (Join-Path $repo 'areas.json') | ConvertFrom-Json).areas.PSObject.Properties |
            Where-Object { $_.Value.expectedElevation } | ForEach-Object { $_.Name }) -join ','
        Run $devtool @('tour', '--zooms', $Zooms, '--areas', $areas, '--out', (Join-Path $Out 'tour')) (Join-Path $Out 'tour.json') (Join-Path $Out 'tour.err.log')
    }

    $null = Part 'demo-static' {
        Start-Server 'demo-server' $py @('-I', 'tools/demo-server.py', "$BasePort") $BasePort '/tools/demo/'
        try {
            Run $py @('-I', 'tools/demo-check.py', '--channel', $Channel, '--url', "http://localhost:$BasePort/tools/demo/",
                '--views-file', 'tools/demo-tour.txt', '--timeout', '120', '--out', (Join-Path $Out 'demo-static\view.png')) (Join-Path $Out 'demo-static.json') (Join-Path $Out 'demo-static.err.log')
        } finally { Stop-Server 'demo-server' }
    }

    $null = Part 'demo-serve' {
        $sp = $BasePort + 1
        Start-Server 'serve' $devtool @('serve', '--port', "$sp") $sp '/stats' 180 @{ DYSTOPO_SYNC_DB = (Join-Path $Out 'serve-peer.db') }
        try {
            Run $py @('-I', 'tools/demo-check.py', '--channel', $Channel, '--url', "http://localhost:$sp/",
                '--views-file', 'tools/demo-tour.txt', '--timeout', '120', '--out', (Join-Path $Out 'demo-serve\view.png')) (Join-Path $Out 'demo-serve.json') (Join-Path $Out 'demo-serve.err.log')
        } finally { Stop-Server 'serve' }
    }

    $null = Part 'live' {
        $lp = $BasePort + 2
        $viewsFile = Join-Path $Out 'live-views.txt'
        Set-Content -Encoding ascii $viewsFile ($LiveViews -join "`n")
        Start-Server 'serve-live' $devtool @('serve', '--live', '--port', "$lp") $lp '/stats' 180 @{ DYSTOPO_SYNC_DB = (Join-Path $Out 'live-peer.db') }
        try {
            Run $py @('-I', 'tools/demo-check.py', '--channel', $Channel, '--timeout', '120', '--url', "http://localhost:$lp/?live=1",
                '--views-file', $viewsFile, '--out', (Join-Path $Out 'live\view.png')) (Join-Path $Out 'live.json') (Join-Path $Out 'live.err.log')
        } finally { Stop-Server 'serve-live' }
    }

    $null = Part 'sync-sim' {
        Run $devtool @('sync-sim', '--peers', '3', '--ops', '2000', '--seed', '42', '--partitions', '5', '--reorder', '--seeds', '20',
            '--skew-days', '2', '--crashes', '3', '--page', '50') (Join-Path $Out 'sync-sim.json') (Join-Path $Out 'sync-sim.err.log')
    }

    # T289: the route sheet (no device): every line of tools/route-sheet.txt planned by devtool route on this checkout's
    # out\ packs, <name>.png, .gpx and .json in route-sheet\; a missing pack is skipped by name, a route not found fails.
    # With -Prev, Write-Summary compares them (route-changes.png); a changed route only shows.
    $null = Part 'route-sheet' {
        Run $py @('-I', 'tools/route-diff.py', 'run', '--list', 'tools/route-sheet.txt', '--devtool', $devtool, '--packs', $localOut,
            '--out', (Join-Path $Out 'route-sheet')) (Join-Path $Out 'route-sheet.json') (Join-Path $Out 'route-sheet.err.log')
    }

    # --- device parts -------------------------------------------------------------------------------------
    $dev = Join-Path $Out 'device'
    New-Item -ItemType Directory -Force $dev | Out-Null
    # T492: the reboot at a step boundary, for the parts' programs (tools\android_emu_reboot.py; Answer-RebootRequest). Its
    # wait: Ensure-Emulator's tries, each a stop, 60 s, a boot that may wait for its slot and its check (T610), by their ceilings.
    $script:rebootRequestFile = Join-Path $dev 'emu-reboot-request.json'
    $script:rebootDoneFile = Join-Path $dev 'emu-reboot-done.json'
    Remove-Item -LiteralPath $script:rebootRequestFile, $script:rebootDoneFile -Force -ErrorAction SilentlyContinue
    $env:DYSTOPO_EMU_REBOOT = ([ordered]@{ serial = $serial; lineGB = $EmuRebootGB; lockFile = $emuLockFile; request = $script:rebootRequestFile
        done = $script:rebootDoneFile; timeoutS = 300 + $bootTries * (60 + 1500 + $slotWaitS + 600) } | ConvertTo-Json -Compress)
    $emuArgs = @('-ExecutionPolicy', 'Bypass', '-File', 'tools\android-emu.ps1', '-Avd', $Avd, '-EmuPort', "$EmuPort", '-Port', "$Port", '-Owner', "sweep-$Date")
    if ($AvdHome) { $emuArgs += @('-AvdHome', $AvdHome) }
    $emuArgs += $emuMemoryArgs
    $emuArgs += @('-WaitForSlot', "$WaitForSlot") # T375: device-boot and every reboot wait for a slot at the cap
    $dem = Join-Path $localOut 'rainier-dem.pmtiles'
    $osm = Join-Path $localOut 'rainier-outdoors.pmtiles'
    # T79: the device parts need a running emulator. When device-boot is not selected (-Only first-run, -Skip
    # device-boot) and nothing answers on the serial, device-boot runs anyway (and its AVD is stopped and deleted
    # at the end like any the sweep boots); an emulator already running on -EmuPort is used as it is.
    if (-not $NoDevice -and -not (Want 'device-boot') -and @($deviceParts | Where-Object { $_ -ne 'device-boot' -and (Want $_) }).Count) {
        $state = Tool-Text $adbExe @('-s', $serial, 'get-state') 30 # T191: a bounded wait
        if ($state -ne 'device') {
            $script:bootImplied = $true
            Write-Host "[sweep] $serial is not running: device-boot runs first (the device parts selected need it)"
        }
    }
    # T105: the debug build's server, set in the app by the sweep (never the build's default, the host's 8765): the sweep's
    # own serve --live on -BasePort+2 (free again once the live part has stopped its server), or none with -DeviceServer direct.
    $deviceServerArg = 'none'
    $deviceServerNote = 'server none (-DeviceServer direct)'
    if (-not $NoDevice -and $DeviceServer -eq 'live' -and ($script:bootImplied -or @($debugDeviceParts | Where-Object { Want $_ }).Count)) {
        $dsp = $BasePort + 2
        try {
            Start-Server 'device-server' $devtool @('serve', '--live', '--port', "$dsp") $dsp '/stats' 180 @{ DYSTOPO_SYNC_DB = (Join-Path $Out 'device-peer.db') }
            $deviceServerArg = "http://10.0.2.2:$dsp"
            $deviceServerNote = "server $deviceServerArg (the sweep's serve --live)"
        } catch {
            $deviceServerNote = "server none: the sweep's serve --live did not start ($($_.Exception.Message))"
        }
        Write-Host "[sweep] the debug build's $deviceServerNote"
    }
    $booted = Part 'device-boot' {
        $script:partNote = $deviceServerNote
        # T191: the previous emulator's console ports free first (up to a minute), else the part fails naming the holder;
        # until then nothing here is the sweep's to stop, so the cleanup at the end leaves that holder alone.
        $why = Wait-ConsolePorts $EmuPort $Avd
        if ($why) { throw $why }
        # An emulator of this very AVD already running on the serial is not the sweep's to stop at the end.
        $already = ((Tool-Text $adbExe @('devices') 30) -match "(?m)^$([regex]::Escape($serial))\s+device")
        if ($already) { $script:partNote = (@($script:partNote, "$serial already ran ${Avd}: left running at the end") | Where-Object { $_ }) -join '; ' }
        else { $script:emulatorStarted = $true }
        # android-emu.ps1 prints nothing when its output is piped (T65 follow-up); its exit code and the
        # logcat line the Python tools read are what count, so the logs are kept only for a post-mortem.
        $c = Run 'powershell.exe' ($emuArgs + @('-Build', '-Dem', $dem, '-Osm', $osm, '-Server', $deviceServerArg)) (Join-Path $dev 'emu.log') (Join-Path $dev 'emu.err.log')
        # A refusal at the emulator cap (T190) is its own word on the steps.tsv line, not "exit 1".
        if ($c -ne 0 -and $c -ne 'timeout' -and (Select-String -Path (Join-Path $dev 'emu.err.log'), (Join-Path $dev 'emu.log') -Pattern 'emulator cap reached' -Quiet -ErrorAction SilentlyContinue)) {
            $script:partNote = (@($script:partNote, 'emulator cap reached: see device\emu.err.log for the holders') | Where-Object { $_ }) -join '; '
            $script:emulatorStarted = $false
            return 'cap-refused'
        }
        # T610: a boot that is no phone to test on is done again by the reboot's own way, at most twice; its reasons are on this line.
        if ("$c" -eq '0') {
            $fault = if ($already) { '' } else { Test-Boot 'device-boot' }
            if ($fault) {
                Write-Host "[sweep] a bad boot of ${serial}: $fault"
                $r = Ensure-EmulatorBetween 'device-boot' -Retry $fault -Tries ($bootTries - 1) -Full
                if (-not $r.Ok) { return 'error' } # the note names each boot's fault
            }
        }
        $c
    }
    $deviceSkipNote = 'emulator did not boot'
    if ($booted -or -not (Want 'device-boot')) {
        $null = Part 'device-tour' {
            $worst = 0
            $script:partNote = $deviceServerNote
            $say = { param($t) if ($t) { $script:partNote = (@($script:partNote, $t) | Where-Object { $_ }) -join '; ' } }
            for ($i = 1; $i -le $DeviceTourRuns; $i++) {
                # T233: each run grows the emulator by about as much as a part does (3.1 and 3.7 GB measured), so the
                # threshold is checked between runs too.
                if ($i -gt 1 -and -not (Ensure-EmulatorBetween "device tour run $i")) { $worst = 'error'; break }
                $script:emuRunPeak = 0.0
                $s0 = Read-EmuPrivate
                # T105: --server sets the app's server again (an emulator the sweep did not boot keeps what it had), and the
                # first view waits for a quiet device by its load (android-check.py --quiet-cores).
                $c = Run $py @('-I', 'tools/android-check.py', '--port', "$Port", '--serial', $serial, '--views-file', 'tools/android-tour.txt',
                    '--server', $deviceServerArg, '--out', (Join-Path $dev "tour$i.png")) (Join-Path $dev "tour$i.stdout.json") (Join-Path $dev "tour$i.err.log")
                & $say "run $i private $(Format-Gb $s0) to a peak of $(Format-Gb $script:emuRunPeak)"
                if ($c -ne 0) { $worst = $c }
            }
            $worst
        }
        # T81: the routing and search tours, on the debug build the device tour left running.
        $null = Part 'routes' {
            Run $py @('-I', 'tools/android-ui.py', 'routes', '--port', "$Port", '--serial', $serial, '--out', (Join-Path $Out 'ui\routes')) (Join-Path $Out 'routes.json') (Join-Path $Out 'routes.err.log')
        }
        $null = Part 'search' {
            Run $py @('-I', 'tools/android-ui.py', 'search', '--port', "$Port", '--serial', $serial, '--out', (Join-Path $Out 'ui\search')) (Join-Path $Out 'search.json') (Join-Path $Out 'search.err.log')
        }
        $null = Part 'probe' {
            Run $py @('-I', 'tools/android-probe.py', '--port', "$Port", '--serial', $serial) (Join-Path $dev 'probe.json') (Join-Path $dev 'probe.err.log')
        }
        # T139 (T129's follow-up): the both-units check on the debug build the parts above left running, and a second
        # emulator booted for it on the matrix pattern; without that second emulator the part is a skip with its reason.
        $null = Part 'bothunits' {
            $bdir = Join-Path $Out 'ui\bothunits'
            New-Item -ItemType Directory -Force $bdir | Out-Null
            $bAvd = "$Avd-b"; $bEmu = $MatrixEmuPort; $bSerial = "emulator-$bEmu"; $bFwd = $Port + 2; $bp = $BasePort + 3
            $bArgs = @('-ExecutionPolicy', 'Bypass', '-File', 'tools\android-emu.ps1', '-Avd', $bAvd, '-EmuPort', "$bEmu", '-Port', "$bFwd", '-Owner', "sweep-$Date")
            if ($AvdHome) { $bArgs += @('-AvdHome', $AvdHome) }
            $bArgs += $emuMemoryArgs
            $bArgs += @('-WaitForSlot', "$WaitForSlot") # T375
            # The same debug build as the first emulator's (built by device-boot); built here only when it is missing.
            $debugApk = Join-Path $repo 'androidApp\build\outputs\apk\debug\androidApp-debug.apk'
            $boot = $bArgs + @('-Dem', $dem, '-Osm', $osm, '-Server', $deviceServerArg) + $(if (Test-Path $debugApk) { @() } else { @('-Build') })
            $why = Wait-ConsolePorts $bEmu $bAvd # T191: as before device-boot; a held pair is a skip like a failed boot
            if ($why) { $script:partNote = "skipped: $why"; 'skip'; return }
            try {
                $c = Run 'powershell.exe' $boot (Join-Path $bdir 'emu-b.log') (Join-Path $bdir 'emu-b.err.log')
                # T375: refused at the cap after the wait (another sweep holding the other slot and waiting for this one's): cap-refused, as device-boot reads it.
                if ($c -ne 0 -and (Select-String -Path (Join-Path $bdir 'emu-b.err.log'), (Join-Path $bdir 'emu-b.log') -Pattern 'emulator cap reached' -Quiet -ErrorAction SilentlyContinue)) {
                    $script:partNote = "the second emulator $bSerial ($bAvd) was refused at the emulator cap after -WaitForSlot $WaitForSlot min: see ui\bothunits\emu-b.err.log for the holders"
                    'cap-refused'
                    return
                }
                if ($c -ne 0) {
                    $why = @(Get-Content (Join-Path $bdir 'emu-b.err.log') -ErrorAction SilentlyContinue | Where-Object { $_ -match '\S' -and $_ -notmatch '^\s*(At |\+|CategoryInfo|FullyQualifiedErrorId)' }) | Select-Object -First 1
                    $script:partNote = "skipped: the second emulator $bSerial ($bAvd) did not start (android-emu.ps1 exit $c$(if ($why) { ": $($why.Trim())" }); ui\bothunits\emu-b.err.log)"
                    'skip'
                    return
                }
                if (-not (Test-Path (Join-Path $repo 'server\build\install\server\bin\server.bat'))) {
                    $c = Run $gradle @(':server:installDist') (Join-Path $bdir 'server-install.log') (Join-Path $bdir 'server-install.err.log')
                    if ($c -ne 0) { throw ':server:installDist failed' }
                }
                $cfg = Server-Config (Join-Path $bdir 'server') $bp
                Start-Server 'bothunits-server' (Join-Path $repo 'server\build\install\server\bin\server.bat') @('--config', $cfg) $bp '/healthz' 180
                try {
                    $script:partNote = "peer http://10.0.2.2:$bp, phones $serial and $bSerial"
                    Run $py (@('-I', 'tools/android-ui.py', 'bothunits', '--serial', $serial, '--port', "$Port", '--serial2', $bSerial, '--port2', "$bFwd",
                            '--server', "http://10.0.2.2:$bp", '--out', $bdir)) (Join-Path $Out 'bothunits.json') (Join-Path $Out 'bothunits.err.log')
                } finally { Stop-Server 'bothunits-server' }
            } finally {
                $null = Run 'powershell.exe' ($bArgs + @('-Stop', '-Delete')) (Join-Path $bdir 'emu-b-stop.log') (Join-Path $bdir 'emu-b-stop.err.log') -Cleanup -TimeoutS 300
            }
        }
        # T268: the launch budget, on the debug build before the release phase. Part's reboot check (Ensure-Emulator, at
        # -EmuRebootGB) runs before the body, so the store is seeded and the packs copied after it: the part never leans on
        # what an earlier part left. T306: one warm-up and nine measured cold launches. Five cold launches add about 2.5 GB to the emulator's private bytes (finding of
        # 2026-11-05), well inside the guard's backstop from any level under -EmuRebootGB. T280: the seed also empties the online
        # tile cache (pinned tiles stay): the cacheIndex stage walks every cached file, and the device tour leaves about 270;
        # and deletes the kept trail divergences, which a recording after the seed (a11y's, on a kept emulator) runs over the
        # seeded tracks and the map then parses on the main thread (mapview 58 to about 200 ms).
        $null = Part 'startup' {
            Run $py @('-I', 'tools/android-startup.py', '--serial', $serial, '--port', "$Port", '--warmup', '1', '--launches', '9', '--seed-tracks', '52',
                '--dem', $dem, '--osm', $osm, '--clear-online-cache', '--clear-divergences', '--quiet', '240', '--budget', $startupBudget) (Join-Path $Out 'startup.json') (Join-Path $Out 'startup.err.log')
        }
        # end T268
        # T270: the accessibility part, on the debug build after the reboot check like any part: the map files are copied when the
        # phone's differ and the one synthetic track it needs is imported by the script, so it leans on no earlier part. It
        # puts the font scale back, and the maps and areas it takes aside for the first-run card.
        $null = Part 'a11y' {
            Run $py @('-I', 'tools/android-a11y.py', '--serial', $serial, '--port', "$Port", '--font-scales', '1.0,2.0',
                '--baseline', 'tools/a11y-baseline.json', '--dem', $dem, '--osm', $osm, '--out', (Join-Path $Out 'a11y')) (Join-Path $Out 'a11y.json') (Join-Path $Out 'a11y.err.log')
        }
        # end T270
        # T339: the two-maps table (tools/two-maps-part.py): it takes the phone's maps and areas aside for the
        # fixture's two (copied from -DataDir's two-maps\ when built there from the same recipe, else built into out\two-maps\
        # once), empties the online cache, restarts the app at each network phase, and at the end puts the maps, the network
        # and the app back, so the release parts after it find the phone as a11y left it.
        # T454: the part restores the phone only at its own end, which a kill by PID (its ceiling, the emulator guard) never
        # reaches: two-maps-fixture.py restore runs before it (a stale aside; two-maps\restore-before.json) and after it
        # whatever its exit (two-maps\restore.json; a lost emulator is booted again first). Idempotent; a failed restore
        # after the part turns it red.
        function Restore-TwoMaps([string]$when, [string]$partExit = '') {
            $tm = Join-Path $Out 'two-maps'
            New-Item -ItemType Directory -Force $tm | Out-Null
            $file = Join-Path $tm $(if ($when -eq 'before') { 'restore-before.json' } else { 'restore.json' })
            $boot = ''
            if ($when -eq 'after' -and $null -eq (Read-EmuPrivate)) { $e = Ensure-Emulator 'the two-maps restore'; $boot = "$($e.Note)"; if (-not $e.Ok) { return @{ Ok = $false; Note = "two-maps restore after: no emulator ($boot)" } } }
            $c = Run $py @('-I', 'tools/two-maps-fixture.py', 'restore', '--serial', $serial, '--port', "$Port", '--when', $when, '--part-exit', $partExit, '--out', $file) (Join-Path $tm "restore-$when.log") (Join-Path $tm "restore-$when.err.log") -Cleanup -TimeoutS 300
            $r = try { Get-Content -Raw -LiteralPath $file | ConvertFrom-Json } catch { $null }
            $ok = ("$c" -eq '0') -and $r -and $r.ok
            @{ Ok = [bool]$ok; Note = "two-maps restore ${when}: $(if ($ok) { 'ok' } else { "failed (exit $c, two-maps\$([IO.Path]::GetFileName($file)))" })$(if ($boot) { " after $boot" })" }
        }
        $null = Part 'two-maps' {
            Run $py @('-I', 'tools/two-maps-part.py', '--serial', $serial, '--port', "$Port", '--from', (Join-Path $DataDir 'two-maps'),
                '--out', (Join-Path $Out 'two-maps\table.json')) (Join-Path $Out 'two-maps.json') (Join-Path $Out 'two-maps.err.log')
        } -Before { Restore-TwoMaps 'before' } -After { param($code) Restore-TwoMaps 'after' $code }
        # end T339
        # T571: the offline areas' device steps (tools/areas-part.py), each task of ADR 0089's wave its own; a step added there needs
        # no line here. The phone downloads from the sweep's live server; without one there is nothing it may load, so it is skipped.
        # Its held view runs in airplane mode, which outlives a kill (its ceiling, the guard) and a reboot: -After turns the
        # network on for the release parts, on an emulator booted again first when the part lost it.
        function Restore-AreasNetwork([string]$partExit, [string]$part = 'areas') { # T573b: name lookup too, which upgrade and update switch off
            if ($partExit -eq 'skip') { return @{ Ok = $true; Note = '' } }
            $boot = ''
            if ($null -eq (Read-EmuPrivate)) { $e = Ensure-Emulator "the $part network restore"; $boot = "$($e.Note)"; if (-not $e.Ok) { return @{ Ok = $false; Note = "$part network restore: no emulator ($boot)" } } }
            $c = Run $py @('-I', 'tools/two-maps-fixture.py', 'network', '--serial', $serial, 'on') (Join-Path $Out "$part-network.log") (Join-Path $Out "$part-network.err.log") -Cleanup -TimeoutS 120
            $ok = "$c" -eq '0'
            @{ Ok = $ok; Note = "$part network restore: $(if ($ok) { 'ok' } else { "failed (exit $c, $part-network.log)" })$(if ($boot) { " after $boot" })" }
        }
        # T610: a map's routing pieces as /route/status has them: complete, building (or not yet known), or none (a server without them).
        function Find-PiecesState([string]$json, [string]$vector) {
            $j = try { $json | ConvertFrom-Json } catch { $null }
            if (-not $j) { return 'building' }
            if (-not $j.pieces -or -not $j.pieces.enabled) { return 'none' }
            if (@($j.pieces.packs | Where-Object { $_.vector -eq $vector -and $_.complete -eq $true }).Count) { 'complete' } else { 'building' }
        }
        function Wait-MapPieces([int]$port, [string]$vector, [int]$timeoutS) {
            $t = Get-Date
            while ($true) {
                $text = try { (Invoke-WebRequest -UseBasicParsing -TimeoutSec 15 "http://127.0.0.1:$port/route/status").Content } catch { '' }
                $state = Find-PiecesState "$text" $vector
                $s = [math]::Round(((Get-Date) - $t).TotalSeconds)
                if ($state -eq 'complete') { return "the routing pieces of $vector complete after $s s" }
                if ($state -eq 'none') { return "the server has no routing pieces, so server-pieces cannot run" }
                if ($s -ge $timeoutS) { return "the routing pieces of $vector not complete after $s s, so server-pieces cannot run" }
                Start-Sleep -Seconds 2
            }
        }
        # Starts the server of Get-AreasServer from the install this sweep built, and leaves on the part's line what it holds.
        function Start-AreasServer {
            # An older install answers no /route/piece, and its figures would be another commit's.
            if (-not $script:devtoolBuilt) { throw "refused: devtool was not built from the swept commit $($meta.commit) (devtool-install.err.log), and an older install is not used" }
            Assert-AreasCache $py $areasCache # T621
            $as = Get-AreasServer $areasPort $localOut $Out $areasCache
            Start-Server 'areas-server' $devtool $as.argv $as.port '/stats' 180 $as.env
            # Asked once, it knows from its own copy which build of the vector map it holds; until then it reports every tile as lacking.
            $held = try { "$(((Invoke-WebRequest -UseBasicParsing -TimeoutSec 60 "http://127.0.0.1:$($as.port)/version").Content | ConvertFrom-Json).osm)" } catch { '' }
            $pieces = Wait-MapPieces $as.port 'rainier-outdoors.pmtiles' 300
            $heights = Complete-AreasElevation $py $areasCache $as.port # T621
            $script:partNote = "server $($as.phone) of its own (devtool of $($script:devtoolBuilt), cut off from the public map host; $(if ($held) { "map $held" } else { 'its /version names no map' }); $pieces; $heights)"
            $as
        }
        $null = Part 'areas' {
            if ($DeviceServer -ne 'live') { $script:partNote = "no server of the sweep's own (-DeviceServer $DeviceServer)"; return 'skip' }
            try {
                $as = Start-AreasServer # T610: its own, not the debug parts'
                Run $py @('-I', 'tools/areas-part.py', '--serial', $serial, '--port', "$Port", '--server', $as.phone,
                    '--out', (Join-Path $Out 'areas\areas.json')) (Join-Path $Out 'areas.json') (Join-Path $Out 'areas.err.log')
            } finally { Stop-Server 'areas-server' }
        } -After { param($code) Restore-AreasNetwork $code }
        # end T571
        Stop-Server 'device-server' # T105: the debug parts are done; the release build has no server unless a part types one
        $script:emuPhase = 'release' # T233: a reboot from here boots only; every release part installs its own APK
        $null = Part 'release' {
            # After the debug parts; T303: the release installs beside the debug build (its own id). T105: the sweep's own copy.
            Run 'powershell.exe' @('-ExecutionPolicy', 'Bypass', '-File', 'tools\android-release.ps1', '-Serial', $serial, '-Apk', (Release-Apk $serial),
                '-Port', "$($Port + 1)", '-Dem', $dem, '-Osm', $osm, '-Out', (Join-Path $Out 'release')) (Join-Path $Out 'release.log') (Join-Path $Out 'release.err.log')
        }
        $null = Part 'first-run' {
            # T79: a fresh release install gets a map through the UI alone. The server is the standalone one (devtool
            # serve listens on 127.0.0.1 only), on all interfaces, reached from the emulator at the host's LAN address:
            # that exercises the app's private-range cleartext rule, not the emulator's 10.0.2.2 alias.
            $fp = $BasePort + 3
            $fdir = Join-Path $Out 'first-run'
            New-Item -ItemType Directory -Force $fdir, (Join-Path $fdir 'server-out') | Out-Null
            if (-not (Test-Path (Join-Path $repo 'server\build\install\server\bin\server.bat'))) {
                $c = Run $gradle @(':server:installDist') (Join-Path $fdir 'server-install.log') (Join-Path $fdir 'server-install.err.log')
                if ($c -ne 0) { throw ':server:installDist failed' }
            }
            $relApk = Release-Apk $serial # T81: built once per sweep, with the derived version; T105: the sweep's copy
            $lan = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue | Where-Object {
                    $_.IPAddress -notmatch '^(127\.|169\.254\.)' -and $_.PrefixOrigin -in @('Dhcp', 'Manual') } |
                Sort-Object { if (Get-NetRoute -InterfaceIndex $_.InterfaceIndex -DestinationPrefix '0.0.0.0/0' -ErrorAction SilentlyContinue) { 0 } else { 1 } } |
                Select-Object -First 1).IPAddress
            if (-not $lan) { throw 'no LAN IPv4 address on this host' }
            $tbHome = @((Join-Path $repo 'tilebuild\build\install\tilebuild'), (Join-Path $mainCheckout 'tilebuild\build\install\tilebuild')) | Where-Object { Test-Path $_ } | Select-Object -First 1
            $cfg = [ordered]@{ bind = '0.0.0.0'; port = $fp; cacheDir = $(if ($env:DYSTOPO_CACHE) { $env:DYSTOPO_CACHE } else { Join-Path $repo 'cache' })
                outDir = (Join-Path $fdir 'server-out'); logRequests = $false }
            if ($tbHome) { $cfg.tilebuildHome = $tbHome }
            $cfgPath = Join-Path $fdir 'server.json'
            $cfg | ConvertTo-Json | Set-Content -Encoding ascii $cfgPath
            Start-Server 'firstrun-server' (Join-Path $repo 'server\build\install\server\bin\server.bat') @('--config', $cfgPath) $fp '/healthz' 180
            $say = { param($t) $script:partNote = (@($script:partNote, $t) | Where-Object { $_ }) -join '; ' }
            $script:emuRunPeak = 0.0; $s0 = Read-EmuPrivate
            try {
                $c1 = Run $py @('-I', 'tools/android-firstrun.py', '--serial', $serial, '--apk', $relApk, '--server', "http://${lan}:$fp", '--out', $fdir,
                    '--import', "$dem,$osm") (Join-Path $Out 'first-run.json') (Join-Path $Out 'first-run.err.log')
            } finally { Stop-Server 'firstrun-server' }
            & $say "server run private $(Format-Gb $s0) to a peak of $(Format-Gb $script:emuRunPeak)"
            # T233: the --direct run alone grew the emulator by over 4 GB in T233's measuring run, so the threshold is checked
            # before it as between two parts.
            if (-not (Ensure-EmulatorBetween 'first-run --direct')) { return 'error' }
            $script:emuRunPeak = 0.0; $s0 = Read-EmuPrivate
            # T91 (the T81 and T83 follow-up): the same fresh release install with no server, through the public sources.
            $c2 = Run $py @('-I', 'tools/android-firstrun.py', '--serial', $serial, '--apk', $relApk, '--direct', '--out', (Join-Path $fdir 'direct')) `
                (Join-Path $Out 'first-run-direct.json') (Join-Path $Out 'first-run-direct.err.log')
            & $say "direct run private $(Format-Gb $s0) to a peak of $(Format-Gb $script:emuRunPeak)"
            if ("$c1" -ne '0') { $c1 } else { $c2 }
        }

        # --- T81: release realism (tools/android-ui.py) ---------------------------------------------------------
        $ui = Join-Path $Out 'ui'
        $knownArgs = if ($Known) { @('--known', $Known) } else { @() }
        $uiNeedsServer = @('features', 'features-routes', 'permissions') | Where-Object { Want $_ }  # T473: features-routes
        if ($uiNeedsServer) {
            try {
                Build-Release
                if (-not (Test-Path (Join-Path $repo 'server\build\install\server\bin\server.bat'))) {
                    $c = Run $gradle @(':server:installDist') (Join-Path $Out 'ui-server-install.log') (Join-Path $Out 'ui-server-install.err.log')
                    if ($c -ne 0) { throw ':server:installDist failed' }
                }
                $cfg = Server-Config (Join-Path $ui 'server') ($BasePort + 4)
                Start-Server 'ui-server' (Join-Path $repo 'server\build\install\server\bin\server.bat') @('--config', $cfg) ($BasePort + 4) '/healthz' 180
                $uiServer = "http://$(Lan-Address):$($BasePort + 4)"
            } catch { Write-Host "[sweep] ui server: $($_.Exception.Message)"; $uiServer = '' }
        }
        try {
            $null = Part 'features' {
                if (-not $uiServer) { throw 'the sweep server for the UI parts did not start' }
                # T288: the drive step's montblanc pair, this checkout's out\ first (copied there from -DataDir since T299),
                # else read by path from -DataDir; with neither the step drives on rainier and reports no fuel line.
                $driveDir = if (Test-Path (Join-Path $localOut 'montblanc-outdoors.pmtiles')) { $localOut } else { $DataDir }
                $driveArgs = @('--drive-osm', (Join-Path $driveDir 'montblanc-outdoors.pmtiles'), '--drive-dem', (Join-Path $driveDir 'montblanc-dem.pmtiles'))
                Run $py (@('-I', 'tools/android-ui.py', 'features', '--features-half', 'map', '--serial', $serial, '--apk', (Release-Apk $serial), '--server', $uiServer,
                        '--dem', $dem, '--osm', $osm, '--out', (Join-Path $ui 'features')) + $driveArgs + $knownArgs) (Join-Path $Out 'features.json') (Join-Path $Out 'features.err.log')
            } -LanSync @{ Steps = @('sync'); Probe = { @{ Url = $uiServer } } } # T498: the UI parts' server still runs
            # T353: the features part's second half, the sky views (no server: none of its steps syncs).
            $null = Part 'features-sky' {
                Run $py (@('-I', 'tools/android-ui.py', 'features', '--features-half', 'sky', '--serial', $serial, '--apk', (Release-Apk $serial),
                        '--dem', $dem, '--osm', $osm, '--out', (Join-Path $ui 'features-sky')) + $knownArgs) (Join-Path $Out 'features-sky.json') (Join-Path $Out 'features-sky.err.log')
            }
            # T473: the route network built under the download's notification, on the debug build, the rainier area downloaded
            # from the UI parts' server; a part of its own (the emulator rebooted before it when it has grown, as before any part).
            $null = Part 'features-routes' {
                if (-not $uiServer) { throw 'the sweep server for the UI parts did not start' }
                Run $py (@('-I', 'tools/android-ui.py', 'features', '--features-half', 'routes', '--serial', $serial, '--apk', (Release-Apk $serial), '--server', $uiServer,
                        '--dem', $dem, '--osm', $osm, '--out', (Join-Path $ui 'features-routes')) + $knownArgs) (Join-Path $Out 'features-routes.json') (Join-Path $Out 'features-routes.err.log')
            }
            # T105 (T93's follow-up): the recentre button by taps on the release build.
            $null = Part 'recenter' {
                Run $py (@('-I', 'tools/android-ui.py', 'recenter', '--serial', $serial, '--apk', (Release-Apk $serial), '--dem', $dem, '--osm', $osm,
                        '--out', (Join-Path $ui 'recenter')) + $knownArgs) (Join-Path $Out 'recenter.json') (Join-Path $Out 'recenter.err.log')
            }
            $null = Part 'permissions' {
                if (-not $uiServer) { throw 'the sweep server for the UI parts did not start' }
                Run $py (@('-I', 'tools/android-ui.py', 'permissions', '--serial', $serial, '--apk', (Release-Apk $serial), '--server', $uiServer,
                        '--out', (Join-Path $ui 'permissions')) + $knownArgs) (Join-Path $Out 'permissions.json') (Join-Path $Out 'permissions.err.log')
            }
        } finally { Stop-Server 'ui-server' }
        # T154 (T143's follow-up): the Diagnostics row on the sweep's own release build, by taps.
        $null = Part 'diagnostics' {
            Run $py (@('-I', 'tools/android-ui.py', 'diagnostics', '--serial', $serial, '--apk', (Release-Apk $serial), '--dem', $dem, '--osm', $osm,
                    '--out', (Join-Path $ui 'diagnostics')) + $knownArgs) (Join-Path $Out 'diagnostics.json') (Join-Path $Out 'diagnostics.err.log')
        }
        $null = Part 'upgrade' {
            Build-Release
            $prevDir = Join-Path $ui 'previous'
            $tag = Get-PrevRelease # T400: the release before a draft's tag
            if (-not $tag) { throw 'no previous release (gh release list); pass -PrevRelease' }
            if ($script:draftTag) { $script:partNote = "from $tag to $($script:draftTag)$(if (-not $PrevRelease) { ' (the release before the draft)' })" }
            $abi = Tool-Text $adbExe @('-s', $serial, 'shell', 'getprop', 'ro.product.cpu.abi')
            # Alpha releases since v0.1.4 ship only the universal APK (owner's policy 2026-10-11); older ones have per-ABI files too.
            $prev = Get-PreviousApk $tag $prevDir @("*-$abi.apk", '*-universal.apk') (Join-Path $ui 'previous') # T91: pinned and checked
            # T572b: the area it downloads before the upgrade comes from a server of its own; without one the area steps are skipped.
            $upServer = ''
            try {
                if (-not (Test-Path (Join-Path $repo 'server\build\install\server\bin\server.bat'))) { # T587: as for ui-server; without it -Only upgrade had no server
                    $c = Run $gradle @(':server:installDist') (Join-Path $Out 'upgrade-server-install.log') (Join-Path $Out 'upgrade-server-install.err.log')
                    if ($c -ne 0) { throw ':server:installDist failed' }
                }
                Start-Server 'upgrade-server' (Join-Path $repo 'server\build\install\server\bin\server.bat') @('--config', (Server-Config (Join-Path $ui 'upgrade-server') ($BasePort + 4) @($dem, $osm))) ($BasePort + 4) '/healthz' 180
                $upServer = "http://$(Lan-Address):$($BasePort + 4)"
            } catch { $script:partNote = "$($script:partNote) no server for the area steps: $($_.Exception.Message)".Trim() }
            try {
                Run $py (@('-I', 'tools/android-ui.py', 'upgrade', '--serial', $serial, '--prev-apk', $prev.FullName, '--apk', (Release-Apk $serial), '--dem', $dem, '--osm', $osm,
                        '--label', $tag, '--out', (Join-Path $ui 'upgrade')) + @(if ($upServer) { '--server'; $upServer }) + @(if ($NoSkips) { '--no-skips' }) + $knownArgs) (Join-Path $Out 'upgrade.json') (Join-Path $Out 'upgrade.err.log')
            } finally { Stop-Server 'upgrade-server' }
        } -After { param($code) Restore-AreasNetwork $code 'upgrade' }
        $null = Part 'background' {
            Build-Release
            Run $py (@('-I', 'tools/android-ui.py', 'background', '--serial', $serial, '--apk', (Release-Apk $serial), '--dem', $dem, '--osm', $osm,
                    '--out', (Join-Path $ui 'background')) + $knownArgs) (Join-Path $Out 'background.json') (Join-Path $Out 'background.err.log')
        }
        $null = Part 'network' {
            Build-Release
            # The part starts, kills and restarts this server itself (by PID); the phone talks to the stall proxy.
            $cfg = Server-Config (Join-Path $ui 'network-server') ($BasePort + 5) @($dem, $osm)
            Run $py (@('-I', 'tools/android-ui.py', 'network', '--serial', $serial, '--apk', (Release-Apk $serial), '--server', "http://$(Lan-Address):$($BasePort + 6)",
                    '--proxy-port', "$($BasePort + 6)", '--server-config', $cfg, '--out', (Join-Path $ui 'network')) + $knownArgs) (Join-Path $Out 'network.json') (Join-Path $Out 'network.err.log')
        } -LanSync @{ Steps = @('setup', 'sync-retry'); Probe = { # T498: the part's own server is gone with it, so the check starts it again
                Start-Server 'lan-probe' (Join-Path $repo 'server\build\install\server\bin\server.bat') @('--config', (Join-Path $ui 'network-server\server.json')) ($BasePort + 5) '/healthz' 180
                @{ Url = "http://$(Lan-Address):$($BasePort + 5)"; Stop = { Stop-Server 'lan-probe' } } } }
        $null = Part 'update' {
            # T83: this build (A) and a second build of the same commit with versionCode +1 (B), both with this machine's
            # release key (from a worktree, B re-signed by tools\sign-release.ps1 as Build-Release's copies are), and the previous published release's universal APK (the start of the user's path).
            Build-Release
            $udir = Join-Path $ui 'update'
            New-Item -ItemType Directory -Force $udir | Out-Null
            $apkDir = Join-Path $repo 'androidApp\build\outputs\apk\release'
            Copy-Item (Join-Path $apkCopies 'androidApp-universal-release.apk') (Join-Path $udir 'current.apk') -Force # T105: the sweep's copy
            $count = [int]"$(& git rev-list --count HEAD 2>$null)".Trim()
            $desc = "$(& git describe --tags --always 2>$null)".Trim() -replace '^v', ''
            $c = Run $gradle @(':androidApp:assembleRelease', "-PdystopoVersion=$desc-sweep-next", "-PdystopoVersionCode=$($count + 1)") (Join-Path $udir 'assemble-next.log') (Join-Path $udir 'assemble-next.err.log')
            if ($c -ne 0) { throw 'assembleRelease of the next build failed (see update\assemble-next.err.log)' }
            Copy-Item (Join-Path $apkDir 'androidApp-universal-release.apk') (Join-Path $udir 'next.apk') -Force
            if (-not $script:keyHere) { $null = Sign-Release (Join-Path $udir 'next.apk') (Join-Path $udir 'next.sign') } # T293: as Build-Release's copies
            $tag = $PrevRelease
            if (-not $tag) { $tag = Tool-Text 'gh' @('release', 'list', '--exclude-drafts', '--limit', '1', '--json', 'tagName', '--jq', '.[0].tagName') } # T191: bounded
            if (-not $tag) { throw 'no previous release (gh release list); pass -PrevRelease' }
            $prev = Get-PreviousApk $tag (Join-Path $udir 'previous') @('*-universal.apk') (Join-Path $udir 'previous') # T91: pinned and checked
            Run $py (@('-I', 'tools/android-ui.py', 'update', '--serial', $serial, '--prev-apk', $prev.FullName, '--apk', (Join-Path $udir 'current.apk'),
                    '--new-apk', (Join-Path $udir 'next.apk'), '--mock-port', "$($BasePort + 7)", '--dem', $dem, '--osm', $osm,
                    '--label', $tag, '--out', $udir) + $knownArgs) (Join-Path $Out 'update.json') (Join-Path $Out 'update.err.log')
        } -After { param($code) Restore-AreasNetwork $code 'update' }
        $null = Part 'matrix' {
            Build-Release
            $worst = 0
            $mdir = Join-Path $ui 'matrix'
            New-Item -ItemType Directory -Force $mdir | Out-Null
            # On the sweep's own emulator (API 35 phone): system font scale 2.0, then dark mode.
            foreach ($v in @(@('--font-scale', '2.0', '--label', 'phone-font2'), @('--dark', '--label', 'phone-dark'))) {
                $c = Run $py (@('-I', 'tools/android-ui.py', 'matrix', '--serial', $serial, '--apk', (Release-Apk $serial), '--out', $mdir) + $v + $knownArgs) (Join-Path $mdir "$($v[-1]).json") (Join-Path $mdir "$($v[-1]).err.log")
                if ($c -ne 0) { $worst = $c }
            }
            # Fresh emulators: one per -MatrixDevices entry, deleted afterwards.
            $i = -1
            foreach ($entry in $MatrixDevices) {
                $i++
                $fields = @($entry -split ':')
                $api = $fields[0]; $devName = $fields[1]; $loc = if ($fields.Count -gt 2) { $fields[2] } else { '' }
                $label = "api$api-$devName" + $(if ($loc) { "-$loc" } else { '' })
                $mAvd = "$Avd-m$i"; $mPort = $MatrixEmuPort + 2 * $i; $mSerial = "emulator-$mPort"
                $mArgs = @('-ExecutionPolicy', 'Bypass', '-File', 'tools\android-emu.ps1', '-Avd', $mAvd, '-EmuPort', "$mPort", '-Port', "$($Port + 2 + $i)", '-Owner', "sweep-$Date",
                    '-Api', $api, '-Device', $devName, '-BootOnly')
                if ([int]$api -lt 30) { $mArgs += @('-Feature', 'GLESDynamicVersion') } # images before 30 offer only GLES 2 otherwise
                if ($loc) { $mArgs += @('-Locale', $loc) }
                $mArgs += @('-WaitForSlot', "$WaitForSlot") # T375 (after index 7: the stop below takes $mArgs[0..7])
                if ($AvdHome) { $mArgs += @('-AvdHome', $AvdHome) }
                $mArgs += $emuMemoryArgs
                try {
                    $c = Run 'powershell.exe' $mArgs (Join-Path $mdir "$label-emu.log") (Join-Path $mdir "$label-emu.err.log")
                    if ($c -ne 0) { $worst = $c; continue }
                    $c = Run $py (@('-I', 'tools/android-ui.py', 'matrix', '--serial', $mSerial, '--apk', (Release-Apk $mSerial), '--dem', $dem, '--osm', $osm, '--label', $label, '--out', $mdir) + $knownArgs) (Join-Path $mdir "$label.json") (Join-Path $mdir "$label.err.log")
                    if ($c -ne 0) { $worst = $c }
                } finally {
                    $null = Run 'powershell.exe' ($mArgs[0..7] + @('-Stop', '-Delete') + $(if ($AvdHome) { @('-AvdHome', $AvdHome) } else { @() })) (Join-Path $mdir "$label-stop.log") (Join-Path $mdir "$label-stop.err.log") -Cleanup -TimeoutS 300
                }
            }
            $worst
        }
    } else {
        foreach ($p in @($deviceParts | Where-Object { $_ -ne 'device-boot' })) { if (Want $p) { Step $p 'error' 0 $deviceSkipNote } else { Skipped $p 'not selected' } }
    }
    # T303: the owner's phone (-Phone <serial>), after the emulator parts, with the debug build only (the header says what
    # each part runs). Every program a phone part starts inherits DYSTOPO_PHONE_GUARD=<serial> (this process only), so
    # tools/android_debug.py refuses any adb call to the phone that installs, uninstalls, clears or names the release
    # package; the sweep's own calls go through Phone-Adb, which applies the same rule. Nothing goes outside $phoneDir.
    $phoneDir = Join-Path $Out 'phone'
    $script:phoneReady = $false
    $script:phoneInstalled = $false
    $script:phoneRelease = $null
    function Phone-Refusal([string[]]$argv) {
        $words = @(($argv -join ' ') -split '\s+' | ForEach-Object { $_.Trim("'", '"') } | Where-Object { $_ })
        for ($i = 0; $i -lt $words.Count; $i++) {
            $w = $words[$i]
            if ($w -in @('install', 'uninstall', 'install-multiple') -or ($w -eq 'clear' -and $i -gt 0 -and $words[$i - 1] -eq 'pm')) { return "'$w' on the phone" }
            if ($w -eq $DystopoReleasePackage -or $w.StartsWith("$DystopoReleasePackage/") -or $w.Contains("/$DystopoReleasePackage/") -or $w.EndsWith("/$DystopoReleasePackage")) {
                return "the release package ($w) on the phone"
            }
        }
        $null
    }
    # The sweep's adb calls to the phone. Reads of the release package's facts (`pm list packages`, `dumpsys package <id>`,
    # and where su works a listing) pass with -Read; the one install is Install-time code in phone-install, after its checks.
    function Phone-Adb([string[]]$argv, [int]$TimeoutS = 60, [switch]$Read) {
        if (-not $Read) {
            $why = Phone-Refusal $argv
            if ($why) { throw "refused by the phone guard (T303): $why`: adb -s $Phone $($argv -join ' ')" }
        }
        Tool-Text $adbExe (@('-s', $Phone) + $argv) $TimeoutS
    }
    # T304 (the first run on the owner's phone, over wireless debugging: a five-minute stall of the link made each phone
    # part spend its own 60 s adb timeout, and an empty `pm list packages` read as "the release install changed"): a
    # strict read that tells a failed or timed-out adb call from an empty answer. Returns @{ ok; text; why }.
    # The guard as Phone-Adb -Read: reads naming the release package pass; install, uninstall and pm clear never do.
    function Phone-Read([string[]]$argv, [int]$TimeoutS = 30) {
        $refused = Phone-Refusal $argv
        if ($refused -and $refused -notlike 'the release package*') { throw "refused by the phone guard (T303): $refused`: adb -s $Phone $($argv -join ' ')" }
        $dir = Join-Path $Out 'tool'
        New-Item -ItemType Directory -Force $dir | Out-Null
        $script:toolRuns++
        $o = Join-Path $dir "$($script:toolRuns).out.log"
        $e = Join-Path $dir "$($script:toolRuns).err.log"
        $code = Run $adbExe (@('-s', $Phone) + $argv) $o $e -TimeoutS $TimeoutS
        $text = if (Test-Path $o) { "$(Get-Content -Raw $o)".Trim() } else { '' }
        if ("$code" -eq '0') { return @{ ok = $true; text = $text } }
        $what = "adb $(($argv | Select-Object -First 4) -join ' ')"
        if ("$code" -eq 'timeout') { return @{ ok = $false; text = $text; why = "$what timed out after $TimeoutS s" } }
        $last = @("$(Get-Content -Raw $e -ErrorAction SilentlyContinue)" -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -Last 1
        @{ ok = $false; text = $text; why = "$what exited $code$(if ($last) { ": $($last.Trim())" })" }
    }
    # The reachability probe: a command that runs on the phone (`get-state` answers from the PC's adb server even while
    # the link is stalled). '' when it answered, else why not.
    $script:phoneProbeS = 15
    function Phone-Probe {
        $r = Phone-Read @('shell', 'echo', 'ok') $script:phoneProbeS
        if ($r.ok -and $r.text -eq 'ok') { return '' }
        if ($r.ok) { "shell echo ok answered '$($r.text)'" } else { $r.why }
    }
    # The probe, and on a failure `adb -s <serial> reconnect` once and the probe again. '' when the phone answers.
    function Phone-Reachable {
        $why = Phone-Probe
        if (-not $why) { return '' }
        Write-Host "[sweep] the phone $Phone did not answer ($why): adb reconnect, then the probe again"
        $null = Tool-Text $adbExe @('-s', $Phone, 'reconnect') $script:phoneProbeS
        Start-Sleep -Seconds 3
        $again = Phone-Probe
        if (-not $again) { $script:phoneReconnects++; return '' }
        "$why; after adb reconnect, $again"
    }
    # A read of the release install's facts: retried twice, each retry after a probe that passed; a failed probe ends it.
    function Phone-ReadRetry([string[]]$argv, [int]$TimeoutS = 30) {
        $r = Phone-Read $argv $TimeoutS
        for ($i = 0; $i -lt 2 -and -not $r.ok; $i++) {
            $why = Phone-Probe
            if ($why) { $r.why = "$($r.why); the probe then: $why"; return $r }
            Start-Sleep -Seconds 2
            $r = Phone-Read $argv $TimeoutS
        }
        $r
    }
    # The release install's facts: installed, versionCode, first install and last update times, and (where su works, as on
    # an emulator standing in for the phone) the count and SHA-256 of its data files' listing (path, size, mtime). Only the
    # digest is kept, never the listing: the owner's data stays on the phone. T304: only facts read are returned; a read
    # that failed gives @{ unreadable = <why> }, never an install that changed. -NoReconnect after adb stopped answering.
    function Get-ReleaseFacts([switch]$NoReconnect) {
        # A phone that went away (unplugged, an emulator that died, a stalled link) is said so.
        $why = if ($NoReconnect) { Phone-Probe } else { Phone-Reachable }
        if ($why) { return [ordered]@{ unreadable = "the phone does not answer ($why)" } }
        $r = Phone-ReadRetry @('shell', 'pm', 'list', 'packages', $DystopoReleasePackage) 30
        if (-not $r.ok) { return [ordered]@{ unreadable = $r.why } }
        $facts = [ordered]@{ installed = (@($r.text -split "`r?`n" | Where-Object { $_.Trim() -eq "package:$DystopoReleasePackage" }).Count -gt 0) }
        if (-not $facts.installed) { return $facts }
        $r = Phone-ReadRetry @('shell', 'dumpsys', 'package', $DystopoReleasePackage) 60
        if (-not $r.ok) { return [ordered]@{ unreadable = $r.why } }
        $d = $r.text
        foreach ($k in @('versionCode', 'versionName', 'firstInstallTime', 'lastUpdateTime')) {
            if ($d -match "(?m)\b$k=(\S+(?: \S+)?)") { $facts[$k] = ($Matches[1] -replace ' minSdk.*$', '').Trim() }
        }
        if (-not $facts.versionCode) { return [ordered]@{ unreadable = "adb shell dumpsys package gave no versionCode ($($d.Length) characters)" } }
        $r = Phone-Read @('shell', "su 0 sh -c 'cd /data/data/$DystopoReleasePackage && find . -type f -exec stat -c ""%n %s %Y"" {} +'") 120
        # No su exits non-zero on a phone; a failure is "no su" only when the phone still answers.
        if (-not $r.ok -and "$($r.why)" -match 'timed out') { $why = Phone-Probe; if ($why) { return [ordered]@{ unreadable = "$($r.why); the probe then: $why" } } }
        $list = $r.text
        if ($r.ok -and $list -and $list -notmatch 'not found|denied|inaccessible|No such') {
            $lines = @($list -split "`r?`n" | Where-Object { $_ } | Sort-Object)
            $sha = [Security.Cryptography.SHA256]::Create()
            $facts.files = $lines.Count
            $facts.listingSha256 = (($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($lines -join "`n")) | ForEach-Object { $_.ToString('x2') }) -join '')
        } else { $facts.files = $null; $facts.listingNote = 'no su: the data listing is not readable on this device' }
        $facts
    }
    # Part's own parameter is $body, so the phone part's block is $phoneBody (a scriptblock finds variables by scope).
    # T304: $logs (the part's error log, then its stdout) give a non-zero exit's note the last line written; after a part
    # that did not pass, the probe (with one reconnect) runs, and when the phone does not answer the later phone parts are
    # skipped with "adb stopped answering" instead of each spending its own timeout (phone-release still tries, one probe).
    $script:phoneAdbDead = ''
    $script:phoneReconnects = 0
    function Last-LogLine([string[]]$logs) {
        foreach ($f in $logs) {
            if (-not $f -or -not (Test-Path -LiteralPath $f)) { continue }
            $line = @("$(Get-Content -Raw -LiteralPath $f -ErrorAction SilentlyContinue)" -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -and $_ -notmatch '^[\]\[{}(),]+$' }) | Select-Object -Last 1
            if ($line) { return "$([IO.Path]::GetFileName($f)): $(if ($line.Length -gt 300) { $line.Substring(0, 300) + '...' } else { $line })" }
        }
        ''
    }
    function Phone-Step([string]$name, [string[]]$logs, [scriptblock]$phoneBody) {
        $script:phoneLastCode = 'skip'
        $null = Part $name {
            if ($name -ne 'phone-attach' -and -not $script:phoneReady) { $script:partNote = 'skipped: phone-attach did not pass'; 'skip'; return }
            if ($script:phoneAdbDead -and $name -ne 'phone-release') { $script:partNote = "skipped: adb stopped answering ($($script:phoneAdbDead))"; 'skip'; return }
            $script:phoneLastCode = 'error'
            $env:DYSTOPO_PHONE_GUARD = $Phone
            try { $c = @(& $phoneBody) | Select-Object -Last 1 } finally { Remove-Item Env:\DYSTOPO_PHONE_GUARD -ErrorAction SilentlyContinue }
            $script:phoneLastCode = "$c"
            if ("$c" -notin @('0', 'skip')) {
                $line = Last-LogLine $logs
                if ($line) { $script:partNote = (@($script:partNote, $line) | Where-Object { $_ }) -join '; ' }
            }
            $c
        }
        if ($Phone -and $script:phoneReady -and -not $script:phoneAdbDead -and $script:phoneLastCode -notin @('0', 'skip') -and $name -notin @('phone-attach', 'phone-release')) {
            $why = Phone-Reachable
            if ($why) {
                $script:phoneAdbDead = "after $name`: $why"
                Write-Host "[sweep] adb stopped answering $($script:phoneAdbDead): the phone parts after it are skipped"
            }
        }
    }
    if ($Phone) {
        New-Item -ItemType Directory -Force $phoneDir | Out-Null
        . (Join-Path $repo 'tools\android-ids.ps1')
    }
    $null = Phone-Step 'phone-attach' @() {
        $devices = Tool-Text $adbExe @('devices') 30
        $state = @($devices -split "`r?`n" | Where-Object { $_ -match "^$([regex]::Escape($Phone))\s+(\S+)" } | ForEach-Object { $_ -split '\s+' | Select-Object -Index 1 }) | Select-Object -First 1
        if (-not $state) { throw "refused: the phone $Phone is not attached (adb devices lists no such serial): connect it by USB or wireless debugging, accept this PC's key, and run again" }
        if ($state -ne 'device') { throw "refused: the phone $Phone is attached but '$state' (unauthorized: accept the debugging prompt on the phone; offline: reconnect it)" }
        if ($Phone -eq $serial -and @($deviceParts | Where-Object { Want $_ }).Count) { throw "refused: -Phone $Phone is the sweep's own emulator (-EmuPort $EmuPort); name another serial" }
        # T304: listed is not answering (a stalled wireless link stays `device`): a command must run, with one reconnect.
        $why = Phone-Reachable
        if ($why) { throw "refused: the phone $Phone is listed but does not answer a command ($why); for wireless debugging: screen on, Wi-Fi power saving off, one transport" }
        $facts = [ordered]@{ model = (Phone-Adb @('shell', 'getprop', 'ro.product.model')); android = (Phone-Adb @('shell', 'getprop', 'ro.build.version.release'))
            sdk = (Phone-Adb @('shell', 'getprop', 'ro.build.version.sdk')); emulator = ($Phone -match '^emulator-'); release = (Get-ReleaseFacts) }
        $facts | ConvertTo-Json -Depth 5 | Set-Content -Encoding utf8 (Join-Path $phoneDir 'attach.json')
        # T304: without the before facts nothing could be compared afterwards, so nothing is installed.
        if ($facts.release.unreadable) { throw "could not read the release install before the run ($($facts.release.unreadable)); nothing installed" }
        $script:phoneRelease = $facts.release
        # A rerun without phone-install (-Only phone-startup ...) uses the debug build already on the phone.
        $r = Phone-ReadRetry @('shell', 'pm', 'list', 'packages', $DystopoDebugPackage) 30
        if (-not $r.ok) { throw "could not read whether the debug build is installed ($($r.why))" }
        $script:phoneInstalled = [bool](@($r.text -split "`r?`n" | Where-Object { $_.Trim() -eq "package:$DystopoDebugPackage" }).Count)
        $script:partNote = "$($facts.model), Android $($facts.android); the release $(if ($facts.release.installed) { "installed (versionCode $($facts.release.versionCode))" } else { 'not installed' })$(if ($script:phoneReconnects) { '; answered after adb reconnect' })"
        $script:phoneReady = $true
        0
    }
    $null = Phone-Step 'phone-install' @((Join-Path $phoneDir 'push-pack.err.log'), (Join-Path $phoneDir 'push-pack.log')) {
        $apk = Join-Path $repo 'androidApp\build\outputs\apk\debug\androidApp-debug.apk'
        if (-not $booted -or -not (Test-Path $apk)) {
            # No device part built it in this sweep: build it here (a debug-only invocation never splits the APK).
            $c = Run $gradle @(':androidApp:assembleDebug') (Join-Path $phoneDir 'build.log') (Join-Path $phoneDir 'build.err.log')
            if ($c -ne 0) { throw ":androidApp:assembleDebug failed (exit $c; phone\build.err.log)" }
        }
        $sdkDir = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:USERPROFILE 'Android\sdk' }
        $aapt = Get-ChildItem (Join-Path $sdkDir 'build-tools') -Directory -ErrorAction SilentlyContinue | Sort-Object { [version]($_.Name -replace '[^\d.].*$', '') } |
            ForEach-Object { Join-Path $_.FullName 'aapt2.exe' } | Where-Object { Test-Path $_ } | Select-Object -Last 1
        if (-not $aapt) { throw 'refused: no aapt2 under the SDK build-tools, so the APK package cannot be checked; nothing installed' }
        $pkg = Tool-Text $aapt @('dump', 'packagename', $apk) 60
        if ($pkg -ne $DystopoDebugPackage) { throw "refused: the APK's package is '$pkg', not the debug build's $DystopoDebugPackage; nothing installed" }
        # The one install on the phone, past the guard by design: the APK was just read as the debug package.
        $inst = Tool-Text $adbExe @('-s', $Phone, 'install', '-r', '-g', $apk) 600
        if ($inst -notmatch 'Success') {
            $err = Get-Content -Raw (Join-Path (Join-Path $Out 'tool') "$($script:toolRuns).err.log") -ErrorAction SilentlyContinue
            if ("$inst $err" -match 'UPDATE_INCOMPATIBLE|signatures do not match') { throw "refused: the phone's Dystopo debug is signed by another key and the sweep never uninstalls; remove Dystopo debug on the phone by hand and run again" }
            throw "adb install of the debug build failed: $("$inst $err".Trim())"
        }
        $script:phoneInstalled = $true
        $c = Run 'powershell.exe' @('-ExecutionPolicy', 'Bypass', '-File', 'tools\android-push-pack.ps1', '-Dem', $dem, '-Osm', $osm, '-Package', $DystopoDebugPackage, '-Serial', $Phone) (Join-Path $phoneDir 'push-pack.log') (Join-Path $phoneDir 'push-pack.err.log')
        $script:partNote = "$DystopoDebugPackage installed; the Rainier packs pushed (exit $c)"
        $c
    }
    $null = Phone-Step 'phone-tour' @((Join-Path $phoneDir 'tour.err.log'), (Join-Path $phoneDir 'tour.stdout.json')) {
        if (-not $script:phoneInstalled) { $script:partNote = 'skipped: the debug build is not installed'; 'skip'; return }
        Run $py @('-I', 'tools/android-check.py', '--port', "$PhonePort", '--serial', $Phone, '--views-file', 'tools/android-tour.txt',
            '--server', 'none', '--fix', '46.7864,-121.7366,1629', '--no-offline', '--no-cards', '--out', (Join-Path $phoneDir 'tour.png')) (Join-Path $phoneDir 'tour.stdout.json') (Join-Path $phoneDir 'tour.err.log')
    }
    $null = Phone-Step 'phone-startup' @((Join-Path $phoneDir 'startup.err.log'), (Join-Path $phoneDir 'startup.json')) {
        if (-not $script:phoneInstalled) { $script:partNote = 'skipped: the debug build is not installed'; 'skip'; return }
        Run $py @('-I', 'tools/android-startup.py', '--serial', $Phone, '--port', "$PhonePort", '--launches', '5', '--seed-tracks', '52',
            '--dem', $dem, '--osm', $osm, '--clear-online-cache', '--clear-divergences', '--quiet', '240') (Join-Path $phoneDir 'startup.json') (Join-Path $phoneDir 'startup.err.log')
    }
    $null = Phone-Step 'phone-diagnostics' @((Join-Path $phoneDir 'diagnostics.err.log'), (Join-Path $phoneDir 'diagnostics.json')) {
        if (-not $script:phoneInstalled) { $script:partNote = 'skipped: the debug build is not installed'; 'skip'; return }
        Run $py @('-I', 'tools/android_debug.py', 'get', '--serial', $Phone, '--port', "$PhonePort", '--path', '/diagnostics') (Join-Path $phoneDir 'diagnostics.json') (Join-Path $phoneDir 'diagnostics.err.log')
    }
    $null = Phone-Step 'phone-release' @() {
        $before = $script:phoneRelease
        # T304: only facts read are compared; after adb stopped answering, one probe (no reconnect) decides whether to read.
        $after = Get-ReleaseFacts -NoReconnect:([bool]$script:phoneAdbDead)
        if ($after.unreadable) {
            [ordered]@{ before = $before; after = $null; unreadable = $after.unreadable; changed = @(); listingSame = $null } | ConvertTo-Json -Depth 5 | Set-Content -Encoding utf8 (Join-Path $phoneDir 'release.json')
            throw "could not re-read the release install: $($after.unreadable) (not a change: nothing was compared)"
        }
        $changed = @(foreach ($k in @('installed', 'versionCode', 'firstInstallTime', 'lastUpdateTime')) { if ("$($before[$k])" -ne "$($after[$k])") { $k } })
        $listing = if ($null -ne $before.listingSha256 -and $null -ne $after.listingSha256) { $before.listingSha256 -eq $after.listingSha256 } else { $null }
        [ordered]@{ before = $before; after = $after; changed = $changed; listingSame = $listing } | ConvertTo-Json -Depth 5 | Set-Content -Encoding utf8 (Join-Path $phoneDir 'release.json')
        $script:partNote = if (-not $before.installed) { 'no release install on the phone' } elseif ($changed.Count) { "the release install changed: $($changed -join ', ')" } else {
            "the release install unchanged (versionCode, install and update times$(if ($null -ne $listing) { "; its data listing $(if ($listing) { 'the same' } else { 'changed: the owner may have used the app' })" }))" }
        if ($changed.Count) { 1 } else { 0 }
    }
    if ($Phone -and $script:phoneReady) { $null = Tool-Text $adbExe @('-s', $Phone, 'forward', '--remove', "tcp:$PhonePort") 30 }
    # end T303
    # T81: the release APK's strings through PrivacyCheck (no device; builds the APK when no device part did).
    $null = Part 'apk-strings' {
        Build-Release
        Run $py @('-I', 'tools/android-ui.py', 'strings', '--apk', $script:universalApk, # T105: the sweep's copy; T400: the draft's under its own name
            '--out', (Join-Path $Out 'ui\strings')) (Join-Path $Out 'apk-strings.json') (Join-Path $Out 'apk-strings.err.log')
    }
} catch {
    # T233 (the sweep of 2026-11-06 died here with no summary): an error outside any part is a failed line of its own, and
    # the summary and the sheet are still written below.
    $script:emuWatch = $false
    Step 'sweep' 'error' 0 "the sweep stopped early: $($_.Exception.Message) ($($_.InvocationInfo.PositionMessage -replace '\s+', ' '))"
} finally {
    foreach ($name in @($script:servers.Keys)) { Stop-Server $name }
    if ($emulatorStarted -and -not $KeepEmulator) {
        # T79: a forward that was never set (a partial -Only run) makes adb exit 1 with stderr; that must not stop
        # the cleanup, or the AVD stays up and summary.json is never written. T191: bounded, like the stop below.
        if (Test-Path $adbExe) { try { $null = Tool-Text $adbExe @('-s', $serial, 'forward', '--remove', "tcp:$($Port + 1)") 30 -Cleanup } catch { } }
        $code = Run 'powershell.exe' ($emuArgs + @('-Stop', '-Delete')) (Join-Path $dev 'emu-stop.log') (Join-Path $dev 'emu-stop.err.log') -Cleanup -TimeoutS 300
        Write-Host "[sweep] emulator $serial ($Avd) stopped and deleted (exit $code)"
    }
}

# --- summary ---------------------------------------------------------------------------------------------
if ($script:stepsBehind -and -not (Write-Steps $script:stepLines.ToArray() -Rewrite)) {
    Write-Host "[sweep] steps.tsv is still held by another process; the summary will miss steps:"
    $script:stepLines | ForEach-Object { Write-Host "[sweep]   $_" }
}
exit (Write-Summary)
