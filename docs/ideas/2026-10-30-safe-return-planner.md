---
date: 2026-10-30
kind: feature
---

# A safe-return planner: the turn-around clock generalised to the graph

T163's `nav/TurnAround.kt` answers one question for one route: when to turn back. Generalise it: at
every junction of the routing graph within reach, the latest safe time to be there given the
deadline (sunset, twilight or typed), the fitted pace (T164), the battery mode and the barometer's
trend, with the shortest bail-out from there to any trailhead or road. On the nav card, "latest
safe time here" updates as you walk; one tap shows the bail-outs ranked by time to a road. Needs
the routing graph shipped with the pack (ADR 0049) so the whole graph is on the phone, and the sun
and shade idea for a horizon that is not flat. Open: how to show many times on a small screen (a
coloured graph overlay, or the next junction only); what counts as a trailhead in OSM data.

Plan: the first step (the owner, 2026-11-11: as recommended; ADR 0049's B, the graph with the pack, has shipped): one Opus-class pass in which the navigation card shows the latest safe time at the next junction and the single best bail-out from it, by one reverse search from the exits (an `outdoor_poi` trailhead or parking, or any node on a drivable way) over the pack's graph, costed by `CostModel`'s time with the fitted pace, the deadline resolved as `TurnAround`'s. The graph overlay of times, the battery and barometer inputs and a real horizon wait for a design doc after it.
