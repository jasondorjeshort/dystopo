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
