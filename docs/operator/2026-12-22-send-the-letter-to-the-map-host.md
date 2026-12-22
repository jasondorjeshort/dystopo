**Send the letter below to OpenFreeMap, asking whether the app may read parts of its weekly planet file.** It waits on the owner because it goes out from their own mail account under their own name. Reasoning: `docs/design/proposals/0079-one-model-for-map-data-wants-a-cell-store-and-sources-as-data.md`, part 3; figures: `docs/findings/2026-12-03-bulk-map-data-measurements.md`.

Where: the address under "Contact Information" on https://openfreemap.org/tos/ (read 2026-12-22; the terms say to write for anything beyond their offline limits). About 3 minutes: read it, change what does not sound like you, sign it, send it.

```
Subject: May an offline map app read byte ranges of your weekly planet PMTiles?

Hello,

Thank you for OpenFreeMap. I develop a free, open-source, offline-first topographic map app for
Android, now in alpha: https://github.com/jasondorjeshort/dystopo

Today it follows your offline terms: at most 3,000 tiles or 50 MB per download, at most 4 parallel
requests, its own User-Agent, each download started by the user. A large area such as a US state
then takes about 36 separate downloads.

May the app instead read a region straight from the weekly planet file
(btrfs.openfreemap.com/areas/planet/<version>/tiles.pmtiles) with HTTP range requests? For
Washington State at zoom 0 to 14 I calculate about 76 requests and 380 MB, at most 4 at a time.

1. Is that acceptable? If so, what limits would you like: size, requests, how often?
2. May the app refresh a region a user keeps, and how often at most?
3. If you would rather not have phones read that bucket, may I copy a planet file, or regions cut
   from it, to a mirror I pay for, with your attribution kept?

One thing you should know: while measuring this in early December, my tools read the file's
directories and also 87 ranges of tile data (about 8 MB), before I limited them to the
directories. I have stopped, and the app itself does not read the planet file. It will not
unless you say yes.

If the answer is no, that is fine, and the app keeps to the current terms.

Thank you,
<your name>
```

To check it took: their reply. When it comes, tell the coordinator what it says; the answer goes into proposal 0079's part 3 (or the proposal that replaces it) and the finding above, and this file is deleted.
