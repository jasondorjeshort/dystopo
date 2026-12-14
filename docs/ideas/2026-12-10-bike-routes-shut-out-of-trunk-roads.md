---
date: 2026-12-10
kind: bug
related: []
---

# Bike routes are shut out of trunk roads and pushed off primaries, so they climb passes instead

The owner, 2026-12-10, on v0.1.56-alpha in a large held mountain area (private; public areas only in anything
written): a long bike route "wants me to do 10k feet of elevation gain instead of just taking the (2k+ still) road".
Read by the coordinator the same day: the bike weights in `Router.kt` (`classWeight`, KDoc at `:60-65`) close trunk and
motorway to bikes by class (infinite cost), charge primary 2.5x and secondary 1.6x, and a metre of climb 12 m
(`slopePenalty`). The graph stores no bicycle access at all (`WayAttrs` in `WayClass.kt` has `PRIVATE` and the motor
bits only), so a road tagged as open to bikes and a road tagged closed to them are treated alike. In the US, OSM's
access defaults allow bicycles on trunk roads, and many mountain highways are tagged trunk; where a primary is the
only road through, 2.5x of its length can outweigh thousands of metres of climb on minor roads and tracks.

The owner, the same day: "I'm not sure the fix on this one. Bike routing isn't easy. But if I were to bike to [the
town] ... I'd definitely take the road ... unless there's something a little better. But this route is at least twice
as long." So: research before a Plan (one read-only survey agent, `brief` skill, `benchmark.md`): how established
bike routers weigh a highway's shoulder and traffic against distance and climb, which access defaults they assume per
country, and whether they bound a detour against the shortest rideable route (a quieter road wins only when "a little
better", not at twice the length or several times the climb). The owner's case is the test: a route twice the
highway's length with about 10,000 ft of climb must lose to the highway.

A first sketch, to be checked against the survey (one implementer): (1) carry bicycle access into the graph where the tiles have it (check what the
transportation layer of the packs and of `tilebuild/PROFILE.md` carries; a profile change is a data format change,
ADR 0033), a `BIKE_NO` bit and, for motorways, a `BIKE_YES` bit; (2) trunk open to bikes unless tagged no, motorways
closed unless tagged yes; (3) primary near 1.3x, secondary near 1.2x, so a quiet parallel road of similar length still
wins but a pass does not; (4) a test with a valley highway against a pass on tracks, expecting the highway.
A bike setting "Avoid busy roads" is a separate choice: practice is split, so a survey first (CLAUDE.md, Survey before
deciding).

Second report, the owner, 2026-12-14, on v0.1.57-alpha (a different private area): the bike route ignores "the easily bikable highway" and crosses the mountains several times, about 10,000 ft of extra climb. The owner woke the survey the same day (Sonnet-class, read-only); its report decides the weights' Plan. The owner, the same day: walking has the same fault, about 10,000 ft of climb where 2,000 ft is needed, "like 5 TIMES farther of a walk" than the highway; "weighting side roads or dirt roads has value" but not at that cost. The hike weights close trunk and motorway the same way, so the survey covers foot weights too.

The survey (2026-12-14, Sonnet-class, read-only; sources: the OSM access table, BRouter, GraphHopper, Valhalla and OSRM profiles, three detour studies): trunk is open to bikes and walkers by the OSM default in the US and most countries, closed in a group (FR, AT, BE, HR, DK, HU); motorway closed unless tagged; class charges in most bike routers sit near 1.1 to 1.5; no router keeps an explicit detour bound, the cap on the worst open class is the bound; where a router has a busy-roads knob it is a user setting. The OpenMapTiles transportation layer carries no `bicycle`, `foot` or `shoulder` field, so per-road access is a later data pass.

The owner, 2026-12-14, earmarking the Plan for wave 59: "We may keep needing to tweak this, but it may also be an OSM limitation (many trunk roads are easily walkable and bikable, like the ones here, but interstates and some smaller city roads are not)." Interstates are `motorway` (closed under the Plan); a trunk road closed to bikes or walkers is mostly tagged `bicycle=no` or `foot=no`, which the later data pass carries; an untagged unpleasant one is what Avoid is for.

A reference for the owner's 2026-12-14 case (the owner's screenshots of a mainstream router, same ends): on foot about 95 km on the valley highways (US trunk) with about 460 m up; by bike about 98 km, the highway plus unpaved county roads, about 520 m up; by car 68 minutes (ours 98). The implementer replays the case on the PC (the private ends from the coordinator's brief, never committed) and reports its distance and climb against these.

The test (T484): `shared/src/commonTest/kotlin/io/github/jasondorjeshort/dystopo/routing/BikeValleyRoadTest.kt` pins the valley-against-pass case on synthetic graphs; its two `@Ignore` cases (a trunk valley, a primary valley at 60 km against an 80 km pass) fail on today's weights and are meant to pass once the weights change.

Plan: (the owner, 2026-12-14: "Yes, as planned") one implementer pass, no tile format change. (1) Bike weights in `Router.kt` `CostModel`: trunk 1.15, open by default and closed in the countries whose default is no (a box table like `DrivingSides`); motorway closed; primary 1.3, secondary 1.15, tertiary 1.05, minor 1.0, cycleway 0.9; climb 12 m per metre kept. (2) Foot weights (Walk and Hike): trunk 1.8 (open by the same table), primary 1.6, secondary 1.45, tertiary 1.3, minor 1.2, service 1.3, track 1.1, path 1.0; climb 8 m per metre kept. (3) A "Busy roads" setting for bike and foot: Avoid, Balanced, Prefer, default Balanced (the weights above); Avoid doubles each class's excess over 1.0 and closes nothing, Prefer halves it; a synced key, a Settings row with help, a debug route field (ADR 0044: practice splits). (4) T484's two `@Ignore` cases on, plus a foot case: a valley highway against a route five times its length with about 2,500 m more climb, the highway wins; a side road of similar length still beats the highway. (5) The `avoided` check (T480) re-read against the new weights. Needs the tile-border join fix first where a highway is cut at a border (finding `docs/findings/2026-12-14-roads-cut-at-a-tile-border-stay-apart.md`). Later, a separate pass: `bicycle` and `foot` access in `tilebuild/PROFILE.md` and the graph (ADR 0033).
