---
date: 2026-12-02
kind: feature
related: [2026-11-24-a-large-area-as-several-downloads-each-by-a-tap.md, 2026-11-23-the-prefetch-ahead-as-a-setting.md]
---

# A large area's next part: not 38 taps; a notification; lowest zoom first

The owner, 2026-12-02: "Pressing download next batch 38 times can't be the answer! If nothing else we could reasonably interpret reopening the app as a request to automatically do the next batch. I do emphasize (for the docs and future authoring agents) we want to both abide by the literal tos, and use best practice for fair use of free common resources." And: "a phone notification to start the next part might fit the bill. Also downloading from lowest to highest zoom in order, if the data format supports that."

ADR 0074 is the parts design: each part started by a tap, since the source's terms say each is "started by the user". Ways to ease it inside that: opening the app counts as the request for the next part; a notification whose tap starts the next part; lowest zoom to highest, so a stopped download is still a usable coarse map.

Standing instruction for docs and authors: follow the literal terms of service and the best practice for fair use of free shared resources, both.

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/DownloadWorker.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDownload.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/ResumeCheck.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/OfflineMapList.kt`.

The owner chose, 2026-12-02, by multiple choice: "Notification tap": when a part finishes, a notification "Download part 5 of 38" with a Download button, one tap per part from anywhere; parts go coarse zooms first across the whole area, then finer. Not chosen: reopening the app starts the next part (a looser reading of "started by the user"); asking the source first.

## Open
- Whether the pack format allows zoom-ordered fill across parts (ADR 0074's parts are cut by area today).

Came up again, 2026-12-02 (after the flight): the owner, with thousands of tile sets queued, wants priority: "anything without data before updates, longer interval updates before shorter, lower zoom before higher (this could trump update age)". The independent check: within an area rows already go low zoom first (`AreaManifest.ORDER`); across areas the oldest ready record starts (`ResumeCheck.kt`); missing data before updates and coarse zooms first across all work are sound, "longer interval first" weak (staleness is per source version).

Question: when is the "Download part 5 of 38" notification built? The owner chose it, 2026-12-02, but the worker's
notification has only a Cancel action today (`DownloadWorker.kt`, the `addAction` near `:294`), and the parts are cut
by wave 56's and later tasks' files: T444c (the store swap, `AreaDownload.kt` and `Areas.kt`), T443d (the opening's
refresh, `ResumeCheck.kt`, `DownloadWorker.kt`), and carried T444g (parts cut from the act's cells, by the difference),
T464 (the byte count across a resume), T461's cap rule. Priority across areas (missing data before updates, coarse zooms
first) is T443i's ranker, merged. (a) wait for T444g, then one pass for the notification action, the zoom-ordered
fill across parts and a line in the docs on the terms and fair use (recommended: it edits the files three tasks own, and
the zoom order depends on cutting parts from cells); (b) build only the notification action now after wave 56 merges,
parts unchanged; (c) not now, left at rest.

Answer:
