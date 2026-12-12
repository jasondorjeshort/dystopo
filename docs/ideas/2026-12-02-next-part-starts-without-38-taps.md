---
date: 2026-12-02
kind: feature
related: [2026-11-23-the-prefetch-ahead-as-a-setting.md]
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

2026-12-11: merged from 2026-11-24-a-large-area-as-several-downloads-each-by-a-tap.md (the coordinator's read of the public vector source's terms, 2026-11-24; ADR 0060's owner paragraph ruled out "a split that only evades a per-area limit"). The terms as fetched on 2026-11-24 (the source's terms of service page, Offline Downloads, by a read-only agent): "Larger areas or long routes can be saved as several separate downloads, each started by the user and each within these limits." The limits are "at most 3,000 tiles and at most 50 MB" a download, "at most 4 parallel requests" and "a unique User-Agent identifying your app". Wave 48's cap task refuses a direct-mode download over the cap with a sentence offering a smaller area, less detail or a server; a 1 degree box at 47 degrees N is about 4,600 vector tiles, so nearly every country row is over. The parts offer: over the cap, the Download card shows the area cut into parts that each fit and the user starts each by its own tap ("Part 2 of 4"); the parts work together for search and routing as separate downloads already must (ADR 0060); a long route's corridor the same way. Open there: whether a tap per part is within the terms' spirit when the app drew the parts (the owner's email to the source's operator could ask it outright); how many parts are still reasonable to tap, and what the card says beyond that (a server); whether the cap's sentence should name the parts as its first offer.
2026-11-24, the owner, on that file's Question (a: build the parts offer, each part by its own tap, up to about six parts, a server offered beyond): "Answer: (a), yes, after wave 48's cap has merged (the owner, 2026-11-24, by multiple choice)." The later 2026-12-02 words above (38 taps for a country-sized area) show the six-part bound is the case this file now eases.

Question: when is the "Download part 5 of 38" notification built? The owner chose it, 2026-12-02, but the worker's
notification has only a Cancel action today (`DownloadWorker.kt`, the `addAction` near `:294`), and the parts are cut
by wave 56's and later tasks' files: T444c (the store swap, `AreaDownload.kt` and `Areas.kt`), T443d (the opening's
refresh, `ResumeCheck.kt`, `DownloadWorker.kt`), and carried T444g (parts cut from the act's cells, by the difference),
T464 (the byte count across a resume), T461's cap rule. Priority across areas (missing data before updates, coarse zooms
first) is T443i's ranker, merged. (a) wait for T444g, then one pass for the notification action, the zoom-ordered
fill across parts and a line in the docs on the terms and fair use (recommended: it edits the files three tasks own, and
the zoom order depends on cutting parts from cells); (b) build only the notification action now after wave 56 merges,
parts unchanged; (c) not now, left at rest.

Answer: as recommended: after T444g, one pass (the notification action and the coarse-zooms-first fill) (the owner, 2026-12-11).
