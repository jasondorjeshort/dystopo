---
date: 2026-12-10
kind: bug
related: []
---

# Bike routes are shut out of trunk roads and pushed off primaries, so they climb passes instead

The owner, 2026-12-10 and 2026-12-14, on v0.1.56-alpha and v0.1.57-alpha (private areas): bike and foot routes climbed
passes, about 10,000 ft of extra climb, instead of taking the valley highway. The survey (2026-12-14, finding
`docs/findings/2026-12-11-bike-weights-survey.md`) and the Plan the owner approved ("Yes, as planned") followed.

Built by T525 (Plan items 1, 2, 4 and 5): the bike and foot weights in `Router.kt` `CostModel` (the single table per
mode; `docs/PLANNING.md` › Routing, "Bike and foot weights (T525)"), trunk open to bikes and walkers except in the
countries `routing/TrunkAccess.kt` closes (FR, AT, BE, HR, DK, HU), motorway closed, T484's cases on with a foot case
and a two-networks case, and the `avoided` check (T480) re-read: a US trunk is no longer reported, a motorway or a trunk
in a closed country still is. Later, a separate pass: `bicycle` and `foot` access in `tilebuild/PROFILE.md` and the
graph (ADR 0033).

Plan: (what is left, T526) (3) A "Busy roads" setting for bike and foot: Avoid, Balanced, Prefer, default Balanced (the
T525 weights); Avoid doubles each class's excess over 1.0 and closes nothing, Prefer halves it; a synced key, a
Settings row with help, a debug route field (ADR 0044: practice splits). `CostModel.classWeight` holds each mode's
table in one `when`, so the scaling is one function of its result.
