---
date: 2026-12-29
kind: feature
related: [2026-12-29-an-edit-of-the-shape-renews-map-tiles-old-by-age.md]
---

# An area can show how old its map data is, by its oldest tile

The public map source names its build by date in its TileJSON (`20261227_080001_pt`), and `DirectSources.openFreeMap` reads that name, but
`DirectSources.osm` drops it, so a stored tile of the public map says only when it was fetched. The app cannot tell a tile of the current
build from an older one, nor say how old an area's map is. ADR 0089 (item 5, "Newer") already means the build name to be carried.

A newer build does not mean that the ground changed. The same tiles in this PC's cache, compared byte for byte between builds (up to 400
picked at random for each pair of builds, only places used here, so a small and biased sample):

| Zoom | differ, builds of 14 and 20 Dec | differ, builds of 22 Nov and 20 Dec |
|---|---|---|
| 14 | 7 of 126 | 35 of 131 |
| 12 | 2 of 62 | 20 of 62 |
| 10 | 5 of 35 | 23 of 30 |

Bytes can differ with nothing visible changed. Elevation comes from other sources, changes rarely and is not in that build. A sample cannot
say which tiles changed, and asking for each tile costs the free host one request per tile, so neither replaces an update.

The owner, 2026-12-29, on showing "Map from Dec 27": "sounds good, but the problem is there can be multiple dates. "Map from >=Dec 27" fits
with a oldest-dating from the pack. But we don't have that much  screen space so this would need to be an options toggle."

The owner, the same day: "I feel like a month-year here is more useful than a month-day.  But maybe that should be an option. Lets have
this default on for now (we can probably turn it off for the beta, but it's more useful to me while we figure out the update system)."
Then: "The year should only (automatically) be shown when it's more than 12 months ago (or maybe just when it's not the current year, so
would show more often). Just minimizing screen space. So "Map data of Dec+" would be a default some would use."

The related idea is what a Save in Edit shape fetches; this one is what the app knows and shows.

Plan:
- Keep the build name with each block of the public map (the version of its copy, as a server's), and read the date out of it.
- One setting with three choices, Off, Month (the default) and Full date, shows one short line on an area's row in Offline maps: the oldest
  build date among its map tiles, "Map data of Dec+" or "Map data of 27 Dec+" (a file's area has its own words today, `OfflineMapList.kt`).
  The "+" says "or later"; the setting's help text explains it, and a screen reader hears "December or later".
- The year is added by itself only where the month alone could mean two years: from the same month a year ago and older ("Dec 2025+" in
  December 2026). Not at each new year: in January 2027 "Dec+" still means last month, and the shorter line is what the owner asked for.
- The setting is on during the alpha; whether it starts Off is looked at again before the beta (the owner).
- Elevation is not counted. An area with any map tile of unknown build (stored before this change) shows no date rather than a wrong one.
- A tile of the current build is never fetched again. A newer build alone never makes a tile stale and never shows "Update available": the
  30 days of `BlockPlan.newer` stay the rule for the public map. This needs care, since a named, later version counts as newer there today.
- Blocks already stored stay valid under the new name: nothing is fetched again and no area becomes unreadable because of it.
- Verify: unit tests for the oldest date, the unknown one, the year at 11, 12 and 13 months and over a new year, and a newer build under
  and over 30 days; an areas step with each of the three choices, the row in a frame; an update from the last alpha with 0 tiles lost.
