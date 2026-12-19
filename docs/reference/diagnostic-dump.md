---
verified: 2026-12-19
source: observed (T258, on an API 35 emulator); the code in `shared/.../reports/DumpFormat.kt` and `androidApp/.../app/reports/`
---

# The diagnostic dump

Settings › About and advanced › Report a problem › **Send diagnostics** (T258) saves one text file that a tester sends
with a report: the app's memory over the last day, the last starts' times, the Technical details figures and the app's
own log, with no place in it. A tap only, never automatic; the app sends nothing. The file goes through the system's
save dialog (`SaveFile.bytes`, the dialog Export GPX uses); after the save, Share and Open GitHub issue take it on (T301, `android-app.md` › Problem reports).
On this side `devtool dump-scan` reads one dump or a folder of them.

## On the phone

- **The sampler** (`reports/MemorySampler.kt`): scheduled from `DystopoApp.onCreate` (one line and a start mark;
  nothing of it runs on the main thread, T229's rule), a thread of its own (`dystopo-sampler`, lowest priority) takes a
  sample 15 s after the process starts and then every 60 s while the process lives, the background included (a
  recording with the screen off is covered; a frozen or sleeping process takes none). Each sample is one line appended
  to `files/diagnostics/samples.txt`; the newest 1,440 lines are kept (about a day of running), the file cut back to
  them once it reaches 1,500, so it is rewritten about once an hour. No setting: the file stays on the phone and the
  cost is small (below).
- **The dump** (`reports/DiagnosticDump.kt`), made on a worker when the button is tapped: the header, the ring
  (`samples`), `files/reports/.startup-history` (`starts`: the last twenty starts), the Technical details snapshot as
  Copy report writes it (`diagnostics`), T307's GPS section (`gnss`: the GPS view's state, the GNSS status now and the
  last "Check my GPS", whole numbers and words, no position: `state`, `status`, `check`, `reset` lines), T409's fix ages
  (`fixes`, before `gnss`: per provider a `provider=` summary line, `ageMedianMs`, `ageP90Ms`, `ageMaxMs` of the fixes' age
  on arrival and `wallAgeMedianMs`, `wallAgeP90Ms` against the wall clock, then a `fix` line for each of its newest 60
  fixes, `atS`, `ageMs`, `wallAgeMs`, `speedMps`, `accM`; no position; `none` before any fix), T477's input clocks
  (`clocks`, after `gnss`: one line per input source whose stamps are checked at arrival, `shared/.../readout/SourceClock.kt`,
  today the barometer: `source=pressure:sensor`, `behindMs` the learned offset of the sensor's clock behind the samples'
  arrival, `-` while learning, 0 on the right clock; `samples`, `atArrival` the samples stamped at arrival, `relearns`,
  `lastLagMs`; whole numbers only), T478's background work (`work`, after `clocks`: the Settings › Data and storage "Background work" list's lines as `line Routes: ...`, `line Search index: ...`, `line Downloads: ...`, `line Tile cache upkeep: ...`, area names scrubbed to `<area>`; then a `routes area=<n> state=<ready|building|paused|not-built|cancelled> percent done of` line per held area by its place in the list, no name; `search maps ready building percent`; `downloads area percent areasWaiting maps mapsWaiting` (the map downloads); `cache loaded indexing budgetMb runs lastAgoS steps usedMb fits`; whole numbers and words, `-` for none; `settings/BackgroundWork.kt`), T527's direct sources (`direct`, after `work`: `GET /online` `direct.pools` as lines of whole numbers, `threads now= peak=`, `requests` and `contourWindows` at once, one `pool name=request|render|sharpen` line with its `threads`, `peakThreads`, `bound` and queue, `notReady dem= contours=`, `heapPeakBytes=`; `direct none: not started` while the phone has not read the sources; `online/DirectSources.kt` `dumpLines`) and this process's own log, `logcat -d -v threadtime --pid=<pid> -t 4000`, the
  newest lines within 768 kB (`logcat`). The file name is `dystopo-diagnostics-<yyyyMMdd-HHmm>.txt` (local time).
- **The scrub**: every header value and every line of every section goes through the report scrubber
  (`shared/.../reports/Scrub.kt`, prepared once per dump with `Scrub.prepare`) with the phone's pack, area and search
  names and its storage roots: paths under the app's and the shared storage, coordinates (pairs, keyed `lat=`/`lon=`
  values, degrees, lone decimals of a metre's precision), boxes, tile paths, query strings and the names become
  `<file>`, `<coords>`, `<coord>`, `<bbox>`, `<tile>`, `?<query>`, `<pack>`, `<area>`, `<search>`. The debug build's
  per-launch token in the log becomes `<token>`. A known name is replaced wherever it appears, so a pack called
  "default" also turns the word in a system log line into `<pack>`: the scrub errs on the side of removing.
- **Strings**: the button "Send diagnostics"; above it "Saves a file you can send with a report: the app's memory use
  once a minute over the last day, the times of the last twenty starts, the figures under Technical details and the
  app's own log. Locations, place names, map names and file paths are removed. The app sends nothing; you choose where
  the file goes."; under it "Preparing the file…", then "Saved <file name>", "Could not save <file name>: <why>" or
  "Could not make the diagnostics file."; nothing when the dialog is cancelled.
- **Routes** (debug builds): `GET /debug/dump` (`?last=1`), `GET /debug/dump/sampler`, `POST /debug/dump/sample`,
  `POST /debug/dump/save`; `android-debug-routes.md`.

## The format, `dystopo-dump 1`

UTF-8 text (`shared/.../reports/DumpFormat.kt`, round trip in `DumpFormatTest`):

```
dystopo-dump 1                  the format and its version; a reader refuses another major version, reads 1.x
kind: diagnostics               header lines `key: value` up to the first empty line
atMs: 1794293551292             epoch ms the dump was made; `at` the same in ISO 8601 UTC
version: 0.1.25-alpha           then versionCode, build (debug|release), sdk, android, device, as every report
pid: 3979                       this process; upS its age in seconds
samplePeriodS: 60               the sampler's period and span (lines kept)
sampleKeep: 1440
logLines: 369                   log lines read; logError the reason when logcat could not be read, else -

== samples                      a section: `== <name>`, its lines, an empty line
s t=1794293551166 up=17 pid=3979 heapKb=70784 nativeKb=31567 pssKb=166374 threads=362 fds=242 demServed=5 ...

== starts                       `0.1.25-alpha cold, first frame 1.20 s, longest stall 0.40 s, finished`
                                (T302: a cold start adds ` | firstFrameMs=1200 prepare=196 ...`, `dump-scan --recent-stats`)
== diagnostics                  the Technical details lines
== fixes, == gnss, == clocks    T409's fix ages, T307's GPS lines, T477's input clocks (above)
== work                         T478's background work (above)
== direct                       T527's direct sources' pools (above)
== logcat                       logcat -v threadtime lines
```

A section line is never empty: an empty line, and one that begins with a blank or with `== `, is written with a leading
blank that the reader removes. A reader skips header keys, sections and sample keys it does not know; a new key is a
minor change, a changed meaning a new major version.

**A sample line** is `s` and then `key=value` pairs; values are integers or a word, never a decimal, so the scrubber
leaves samples as they are. Keys, in order: `t` epoch ms; `up` seconds since the process started; `pid`; `heapKb` the
Java heap in use (`Runtime` total minus free); `nativeKb` native allocated (`Debug.getNativeHeapAllocatedSize`); `pssKb`
this process's PSS (`Debug.getPss`, from `smaps_rollup` where the kernel has it); `threads` and `fds` the entries of `/proc/self/task` and `/proc/self/fd`;
`demServed`, `osmServed`, `contourServed`, `tileKb`, `tileErrors` the tile counters since the process started;
`cacheRuns` the cache budget's runs; `trims` the heap guard's; `fg` 1 while the map is on screen; `rec` the recorder's
state (`idle`, `recording`, `waiting-for-gps`, `paused`, `auto-paused`, `stopped-by-system`; `-` before the tracker is ready); `cpuUs` the sampler thread's CPU
time for the reading (the file write left out).

## Reading dumps: `devtool dump-scan`

`./gradlew :devtool:run --args="dump-scan <file or folder> [...]"` (`devtool-commands.md`) reads every argument's
dumps together (a folder's `*.txt` files whose first line is a dump's) and prints JSON: `dumps` (each file: version,
build, device, Android, samples, runs, hours, starts, log lines, bytes); `growth` per figure: `slopePerHour`, the
least-squares slope pooled within each process run (a run ends where `pid` changes or `up` goes back, so a restart is
never read as a fall), `peak`, `last` (the newest sample's), `hours` (the runs' spans), `runs`, `samples`; `table`, the
same as fixed-width text; `starts`, the first-frame medians by version and start kind; `refused`. **A dump is refused**
when any line still holds a place by the scrubber's rules (a coordinate pair, a keyed latitude or longitude, a value
in degrees, a lone decimal of a metre's precision, a box: `DumpScan.places`), named by its line numbers and never their
text, and so is a file that is not a dump; neither is read further, and any refusal makes the exit status 2 after the
JSON. The phone scrubs before it writes, so a refusal is a defect to report.

Check a dump with the privacy scanner too: `java tools/PrivacyCheck.java scan --dump < dump.txt` must show no term,
value or pair hits (exit 0; 1 on a hit; 2 when the first line is not a dump's). `--dump` (T271) reads the `== `
sections: the header, `samples`, `starts`, `diagnostics` and any unknown section get the full rules, and the `logcat`
section the private terms, the pair rule and the scrubber's lone-value rule (`Scrub.LONE`: five or more fraction
digits) in place of the lenient one, which read log timestamps (`13:36:46.812`), timings and GC pauses as coordinates
(49 such hits on T258's long dump, 0 places). The JSON adds `dump`, `logcatLines` and `logcatValueRule`. Its
`pairsOutsidePublicAreas` still counts timing pairs in log lines such as `avg=78.48ms min=1.04ms`, which are not
places and fail nothing. `python -I tools/test_privacy_check.py` runs the mode on a synthetic dump.

## Cost (T258, API 35 emulator)

- A sample: 15.5 ms of the sampler thread's CPU on average (8 to 20 ms over 13 samples), 17 ms wall, once a minute:
  about 0.03 % of one core. `Debug.getMemoryInfo`, which the Technical details row uses, cost 67 ms of CPU on average
  (up to 140 ms) and up to 1.8 s of wall time in the same place, so the sampler reads `Debug.getPss` (it agreed with
  `getMemoryInfo`'s total within 0.2 %).
- The ring: about 210 bytes a line, so about 300 kB at 1,440 lines (315 kB at most before the hourly cut).
- A dump: 77 kB and 542 lines after a device tour (28 samples, 8 starts, 23 Technical details lines, 459 log lines),
  made in 0.5 s, of which logcat 0.12 s; a full day's ring and 4,000 log lines would make about 0.8 MB.

Under `./gradlew :devtool:run` a refusal's exit status 2 shows as a failed run (exit 1); the JSON is printed first.
