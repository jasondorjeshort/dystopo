---
date: 2026-12-11
kind: feature
related: [2026-12-07-rockfall-runout-below-cliffs.md, 2026-12-07-tap-a-point-to-read-its-slope.md, 2026-12-11-avalanche-danger-as-an-overlay.md]
---

# Avalanche terrain along a route, on the route card

Source: coordinator (claude-opus-5-5), a triage; offered and accepted by the owner; not sanity-checked.

Priority: eventually, after route building improves (the owner, 2026-12-11, below); a winter-wave candidate only once it does.

The route card shows one number for slope today ("steepest slope N degrees" on Trip details). This adds a line naming how much of the route lies on avalanche-angle ground: metres on 30 to 45 degree slopes, and how many such faces lie above the route (ground below a start zone). The slope comes from `shared/.../render/Slope.kt` (the avalanche shading, T104); the along-route sampling from `shared/.../nav/WayDown.kt`. It carries the same "not an avalanche forecast" line the slope shading shows. The owner called avalanche risk "100% a priority and something we cannot fuck up" (2026-12-11, on the rockfall file), so wording and thresholds go through that file's proposal.

## Open

- Whether "above the route" needs the runout rule of the rockfall and avalanche proposal, or the first pass names only the slope under the route.

2026-12-11, the owner: "Specifically...if we pass through any avalanche danger terrain - which may be more advanced than just the slope shading, but also areas below avy areas in runout positions - we should EVENTUALLY get an automatic avalanche update alongside the route we build. For now...I rarely build routes and the route building methodology needs a lot of work to be good IMO." So: the goal is a route that crosses avalanche terrain or runout zones automatically shows the current avalanche forecast for those zones beside it (terrain from the rockfall and avalanche proposal, the forecast from the weather pass, `2026-12-11-avalanche-danger-as-an-overlay.md`); priority eventually, after route building itself improves.

Question: rest this until route building improves and the rockfall and avalanche proposal (`2026-12-07-rockfall-runout-below-cliffs.md`) has settled start zones and runout? Recommendation: yes, rest it on those two triggers, quoting the owner's "EVENTUALLY ... the route building methodology needs a lot of work" (2026-12-11): a first pass that names only the slope under the route would ship the wording and thresholds the owner wants through that proposal ("something we cannot fuck up"), and the forecast beside the route waits on the weather pass (`2026-12-11-avalanche-danger-as-an-overlay.md`).
Answer:
