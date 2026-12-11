---
date: 2026-12-07
kind: feature
related: [2026-12-07-draw-a-line-freehand-with-the-pen.md, 2026-10-13-routing-modes-crow-bushwhack.md]
---

# Trail routing in the live world, without building an offline map first

Status: **untriaged** (the owner, 2026-12-07, after Hike and Bike routes on the live web page came back as straight lines: "this is going to need a major redesign to be useful. But okay, fine for now.").

The live web page draws trails and roads anywhere from live tiles, but the server routes only over the trail graphs of the offline maps in its `outDir` (`docs/SERVER.md`, the routing section: a route uses every offline map within 5 km of its points; outside them every leg is straight, `notes: ["no_graph"]`). Outside them the card says "Outside every map" and "No trail data here: straight lines" (`tools/demo/trips.js`), and the only way in is "Build a map here", shown only with the operator's token. So for the owner the planner looks broken almost everywhere.

## Open

- What the redesign is: a graph built on demand for a corridor around the points (from the same OSM source a build uses, cached), a world or region graph on the server, or routing over the live vector tiles the page already draws. A routing data source and engine change is a major choice: proposal, critic and ADR first (`CLAUDE.md`, Decisions), with an ADR 0044 survey of the options.
- Fair use: a corridor fetch per route must keep to the OSM source's terms (`.claude/rules/dependencies-and-sources.md`).
- The phone's route requests beyond its own offline maps go to the server (`docs/SERVER.md`), so the same change would help the phone.
- Until then, the card could say what to do ("build a map here to route on trails") instead of "Outside every map".

Question: is a routing data-source change for the live world (a graph built on demand for a corridor, or a region graph on the server) wanted, as a major choice through a proposal, a critic and an ADR? Recommendation: yes, start with a proposal and its ADR 0044 survey, and let a small pass change the "Outside every map" card now to say what to do (build a map here, or the operator's token). Reason: the owner's own words call it a major redesign, it changes the routing data source and OSM fair-use terms (a corridor fetch per route), and the phone's routes beyond its own maps would gain too.
Answer: as recommended: a proposal with its survey, critic and ADR, and the small card fix now (the owner, 2026-12-10).
