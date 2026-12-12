---
date: 2026-12-11
kind: feature
related: [2026-12-07-rockfall-runout-below-cliffs.md, 2026-12-07-tap-a-point-to-read-its-slope.md, 2026-12-11-avalanche-danger-as-an-overlay.md]
---

# Avalanche terrain along a route, on the route card

Source: coordinator (claude-opus-5-5), a triage; offered and accepted by the owner; not sanity-checked.

Priority: winter wave (the owner, 2026-12-11: "Winter is coming and I will likely go on some hikes so I would like a winter-themed wave at some point").

The route card shows one number for slope today ("steepest slope N degrees" on Trip details). This adds a line naming how much of the route lies on avalanche-angle ground: metres on 30 to 45 degree slopes, and how many such faces lie above the route (ground below a start zone). The slope comes from `shared/.../render/Slope.kt` (the avalanche shading, T104); the along-route sampling from `shared/.../nav/WayDown.kt`. It carries the same "not an avalanche forecast" line the slope shading shows. The owner called avalanche risk "100% a priority and something we cannot fuck up" (2026-12-11, on the rockfall file), so wording and thresholds go through that file's proposal.

## Open

- Whether "above the route" needs the runout rule of the rockfall and avalanche proposal, or the first pass names only the slope under the route.
