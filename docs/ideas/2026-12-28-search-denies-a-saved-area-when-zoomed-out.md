---
date: 2026-12-28
kind: bug
related: [2026-11-07-search-and-routes-find-nothing-outside-a-pack.md]
---

# Zoomed out over a large saved area, search says there are map tiles only

On the owner's phone, v0.1.61-alpha, seen in a screen recording: the map shows a view several hundred miles wide, a large area saved at
full detail "with routing and place search" lies in its middle, and Edit shape is open. A tap on the search box says "Search needs an
offline map or a downloaded area here; this view has map tiles only" (`SEARCH_TILES_ONLY`), and the chip reads "Online · viewed earlier".
The area's names should be found from there.

Not known: whether the view's width or the open editor causes it, or the area's count, which was still under way ("Counting the map
tiles"). Nothing was typed in the recording, so it does not show whether a search would have found a place all the same.

## What the code says (T620, by reading alone; no device has shown it)

- The width of the view and the open editor play no part: the box asks for the area at the view's centre (`PlaceSearch.areaAt`).
- A finished area is never denied there. An area that is **not finished** was: until every block of it had been looked at after a start,
  the UI's thread was told that it has no whole block, so the box fell back to `SEARCH_TILES_ONLY`. T618 measured such a look at 74 s for
  28,000 blocks on an emulator. That fits the recording, if the area's download was not finished.
- Since T620 the box says "Checking the downloaded area here..." until the one block under the centre has been looked at.

Two other cases would still say it, and rightly by today's rule: the centre lies outside the area, or in a block that is not whole yet.
Open: whether the area in the recording was finished. If it was, the cause is another. The step `whole-blocks` of `tools/areas-part.py`
reads what the box says after a start; delete this file once it has passed on a device and the owner no longer sees the line.
