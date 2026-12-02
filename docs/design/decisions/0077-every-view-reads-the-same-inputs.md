# 0077. Every view reads the same inputs: one position, one source resolver

Date: 2026-12-02
Status: accepted

Record: the owner's rule of 2026-12-02 (below); the audit in finding `../../findings/2026-12-02-the-views-read-different-positions-and-names.md`.

## Context

After a flight, on the ground with no GPS fix, the map showed an approximate position from the cell network while the Horizon view and Panorama kept the last GPS fix, an hour old and about 1,000 km away. The owner: "This seems like the dozenth time these have differed in their behavior." Then: "Not just location but map/topo data as well. Though maybe that one is solved, but we should audit. Unless there's documented reason to diverge, the input to all views should be the same."

The audit (the finding) found five ways into "where am I" (the map's `lastLocation`, `Gnss.lastFix`, `LiveReadout`'s GPS precedence, the recorder's sources, navigation's own GPS-only listener), each with its own provider, age and fallback rule. The cause on the ground: `Gnss.position()` returns the GNSS listener's GPS-only `lastFix` while the Satellites layer holds the receiver, and that fix is never cleared or aged. Elevation is already one rule (ADR 0066); names are not: the Panorama has no online names read, the "viewed earlier" cache is asked only when offline (while the map draws from it always), and the Panorama and Horizon view read names at different zooms. Earlier records of the same class: finding `2026-10-28-open-view-ignores-the-location-fix.md`, ideas `2026-11-24-the-app-notices-when-its-views-disagree.md` and `2026-11-24-the-views-cross-check-what-they-read-at-one-point.md`.

## Decision

1. **The rule.** Every view and feature reads the same position and the same data sources. A divergence is allowed only where a document gives its reason (an ADR, or a reference page citing one); an undocumented divergence is a bug.
2. **One position holder.** `app/Position.kt` receives every listener's fixes (map, GNSS, navigation, recorder, injection); its selection rule lives in `shared` (`PositionRule`, unit-tested): the newest fix wins; a GPS fix beats a network fix only while it is younger than a short window (the readout's 10 s, or the activity's gap rule). Each fix carries provider kind, accuracy, arrival time and age. The Horizon view, Panorama, sky list, GNSS screen's position, readout, Glance, viewshed, flights poller and navigation's seed read it; the GNSS screen still shows the receiver's own status; the recorder and navigation keep their own capture. A sky view on a coarse fix uses it and says so ("Approximate position, ±3 km"); on an old fix it says its age. A network fix is never moved ahead (T409).
3. **One source resolver.** `Holdings` (ADR 0066 decision 5 already names it the lookup) answers, per point or window and per purpose, the ordered members for elevation and for names (maps, areas, the cache, online) and the network policy (offline, Mobile data, session limit, More detail from online). The cache is always a member, after the offline sources and below a finer online read. Kept divergences become named purposes citing their record: names aloft without an online read (ADR 0060's limits), routing from packs (ADR 0066 out of scope, ADR 0073).
4. **A cross-check.** A debug route `GET /agree?lat=&lon=` asks each view's own reader at one point (position, elevation, names, the resolver's members) and lists every disagreement with its documented reason or "no reason"; the sweep runs it at `rainier` and `montblanc` online, offline with the cache warm, while Flying, and after a GPS fix followed by a network fix.
5. **ADR 0066 amendment:** decision 3's "offline maps only" for the viewshed is out of date since the owner's T396 ruling ("Read online", 2026-11-29); the stale KDoc at `TerrainRead.kt` is fixed with it.

Out of scope here: whether search reads online names or the cache (the owner's choice, asked as a Question).

## Consequences

The class of bug the owner met a dozen times gets one place to be fixed and one check that catches it. Costs: two waves (both touch `MapController.kt` and `Gnss.kt`); the sky views may switch between GPS and network in short gaps (the window guards it); a 3 km jump costs a new terrain read; an online names read in the Panorama spends data under ADR 0060's limits. A new view or reader must join the holder and the resolver, and `/agree`.

- Prediction, check by 2027-01-15: after both tasks merge, no owner report of two views showing different positions or different names at one place without a stated reason.
- Prediction, check when `/agree` first runs in a sweep: it finds at least one disagreement the audit missed.
