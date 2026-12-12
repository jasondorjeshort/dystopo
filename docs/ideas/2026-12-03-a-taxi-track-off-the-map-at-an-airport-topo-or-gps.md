---
date: 2026-12-03
kind: bug
related: [2026-12-02-the-sky-plot-says-when-no-satellite-is-heard.md]
---

# A recorded ground track at an airport sits off the map's taxiways: the map or the GPS?

Source: the owner, notes after the first flight of 2026-12-02 (item 2), recovered at the 2026-12-03 audit of the flight notes.

The owner's question with a screenshot: a recorded track on the ground at an airport did not follow the taxiways drawn on the map. Unanswered so far. To settle: compare a recorded airport ground track (from the owner's diagnostic report, described generically) with the map's taxiway geometry and with the fix accuracies the recording holds; a consistent offset points at the map or the tiles' level, a wandering one at the fix (the phone reported weak reception in the cabin that day). No place from the owner's flight is to be written into the repo; reproduce at a public area if a test is needed.

Question: the evidence is the owner's track and diagnostic report, which cannot enter the repo, so how is this settled?
(a) an agent reads the owner's track and report from outside the repo, compares it with the taxiway geometry in the
tiles, and writes a generic finding (offset constant or wandering, size against the fix accuracies) with no place named
(recommended: the only way to answer it, and it costs one read-only pass); (b) record a ground track at a public airport
on a later trip and compare that, with a public area in any committed test; (c) not now, left at rest.

Answer: "rest pending a second report." (the owner, 2026-12-11, against the recommendation): at rest until a second case of a track off the map at an airport is reported.
