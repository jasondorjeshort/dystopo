---
date: 2026-12-11
status: open
area: routing
---

# Bike weights: how established routers weigh class, climb, trunk access and detours

## Question

The owner, 2026-12-10, on v0.1.56-alpha: a long bike route in a large held mountain area chose a pass with about 10,000 ft of climb over a valley highway about half its length ("I'd definitely take the road ... unless there's something a little better"). Idea `docs/ideas/2026-12-10-bike-routes-shut-out-of-trunk-roads.md`; its Answer: pin the case as a test now (wave 57's T484), the weights wait for a survey. What do established bike routers do?

## What was tried

One read-only survey agent (Sonnet-class, 2026-12-11) read the published profiles and docs: BRouter's trekking and fastbike profiles (`misc/profiles2/*.brf` in its repository), GraphHopper's `bike.json` and `bike_elevation.json` custom models, OSRM's `profiles/bicycle.lua`, Valhalla's `src/sif/bicyclecost.cc`, the openrouteservice docs, and the OSM wiki page "OSM tags for routing/Access restrictions". Not read: GraphHopper's per-class priorities, Valhalla's access table, the coefficients of the Broach, Dill and Gliebe 2012 route-choice study. Two readings need checking against the source: BRouter's uphill and downhill cost values (they looked swapped) and the US row of the wiki's access table (garbled, "varies by state").

## Result

- **No router bounds a detour.** Each minimises one summed cost, so a large enough class factor or climb cost buys any detour.
- **Access:** motorway closed to bikes by default everywhere. Trunk open in the US and most of the world, closed in about seven continental European countries (Austria, Belgium, Croatia, Denmark, France, Hungary, Switzerland), split on `motorroad=yes` in several more.
- **Class factors are mild where a shoulder or bike hint is known:** BRouter trunk 1.5, primary 1.2, secondary 1.1. Valhalla's default `use_roads` 0.25 comes to about 1.1 to 1.2. They are harsh only without evidence (BRouter primary 3, trunk 10). OSRM and openrouteservice ignore class.
- **Ours today** (`shared/.../routing/Router.kt` `classWeight`): trunk and motorway closed, primary 2.5x, secondary 1.6x, climb 12 m per metre. The graph stores no bicycle access, and the tiles carry none: `access` is foot-derived on tracks and trails, `motor_access` is car-only (`tilebuild/PROFILE.md`).
- **The owner's case, as arithmetic:** a 40 km highway with 610 m of climb against 80 km with 3,048 m on minor roads at 1.1x.
  - A trunk highway: closed today, so the pass always wins.
  - A primary highway: 107 against 125 km today, so the highway wins only narrowly, and loses from about 98 km.
- **The survey's recommendation, the inputs for a later Plan (not decided):**
  - Trunk open at 1.4, primary 1.25, secondary 1.15, tertiary 1.05; motorway closed (open at 2.0 only where tagged `bicycle=yes`); climb kept at 12 m per metre.
  - A detour bound: a second search with class factors capped at 1.3 gives a reference, and the preferred route stands only if its cost on that reference measure is at most 1.3 times the reference's.
  - A user setting "Avoid busy roads" (off, normal, strong; default normal), since practice splits.
  - Bicycle access and `motorroad` carried in the tile profile (a format change, ADR 0033) before trunk-open is treated as worldwide.
  - With those numbers the owner's highway wins at 57 to 63 against 125 km, and the bound rejects the pass at a ratio of 2.6.

## Next

- The coordinator writes the idea's Plan from this finding when the owner wakes the bike weights. The owner's choices: the setting and its levels, and whether the profile change comes first.
- T484's test pins the trunk case, which fails on today's weights at any length.
- Check BRouter's climb values and the wiki's US row before the Plan quotes them.
