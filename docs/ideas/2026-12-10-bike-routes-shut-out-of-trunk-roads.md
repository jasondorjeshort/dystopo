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

Question: does the fix wait for the survey the owner deferred ("survey later", 2026-12-10), and should the owner's case be pinned as a failing test meanwhile? Recommendation: keep the weights as they are, run one read-only survey agent (how established bike routers weigh shoulder, traffic and class against distance and climb, their per-country access defaults, and whether they bound a detour) when you wake it, and then write the Plan from the sketch; no pass takes it before. Reason: the sketch's numbers (1.3x, 1.2x) and the closing of motorways are choices the survey should inform, and a profile change to carry bicycle access is a data format change (ADR 0033) best made once. The test case (a valley highway about half the length against a 10,000 ft pass on tracks must pick the highway) is worth writing first as the survey's acceptance check, a public-area or synthetic graph only.
Answer: as recommended: write the test now, the weights wait for the survey when the owner wakes it (the owner, 2026-12-10).
