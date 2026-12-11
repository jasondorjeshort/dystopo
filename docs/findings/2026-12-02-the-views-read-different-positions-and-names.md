---
date: 2026-12-02
status: resolved
promoted_to: docs/design/decisions/0077-every-view-reads-the-same-inputs.md
area: android / position, Horizon view, Panorama, names and elevation sources
---

# The views read different positions and different names

## Question

The owner, after a flight, on the ground with no GPS fix: the map showed an approximate network position while the Horizon view and Panorama kept the last GPS fix, an hour old and about 1,000 km away. "This seems like the dozenth time these have differed." Asked: audit position and map/topo inputs across every view. Decision: ADR 0077.

## Position (read-only audit at 79eda248; paths under `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/`)

- Map dot: `MapController.startDeviceLocation` (877-898), raw `LocationManager` GPS and network at 1 s, no fused provider; `onFix` (550-611) sets `lastLocation` from either with no GPS priority.
- Readout and Glance: `LiveReadout.onMapFix` (160-175), GPS wins for 10 s (`GPS_PRECEDENCE_MS`).
- Horizon view, Panorama, sky list, GNSS screen: `Gnss.position()` (`gnss/Gnss.kt:341`): `if (injectedLocation || !fixHeld) mapFix() else lastFix ?: mapFix()`. With Satellites on the views hold the receiver (`horizon/SkyViewEffects.kt:76`); while held `Gnss` runs a GPS-only listener (246-260) writing `lastFix`, which `stop()` never clears and nothing ages. **The cause:** after landing, no GPS fix arrived, so `lastFix` stayed the old one while network fixes moved the map.
- Flights: the layer reads `Gnss.position()` (`HorizonRoutes.kt:141`), the poller `map.lastLocation` (`AircraftPoller.kt:343`).
- Viewshed: `map.lastLocation`, falling back to `LastFix`. Recorder: GPS plus a network source while GPS is silent. Navigation: GPS only (`NavSession.kt:459-477`), seeded once from the map.
- The debug `POST /location` always injects provider `dystopo-debug` and short-circuits `Gnss.position()`, so today's routes cannot reproduce the bug.

## Data sources

Elevation is one rule (ADR 0066: `TileService`, `TerrainRead`, `PointRead`). Names diverge:
1. The Panorama reads names with `online = false` (`PanoramaData.kt:238`); the Horizon view and viewshed read online (T403, T396). Only a "(yet)" in a KDoc; no reason.
2. The "viewed earlier" cache is asked only when offline (`HorizonData.kt:333,426`, T425), while the map's vector tiles use the cache always; on in-flight Wi-Fi the views can miss names the map draws. Documented as behaviour (`android-horizon-view.md`), no reason given.
3. The Panorama reads names at `Viewshed.peakZoom`, the Horizon view at `null`. No reason.
4. Names aloft without an online read: documented (ADR 0060's limits).
5. ADR 0066 decision 3 still says the viewshed reads offline maps only; T396 changed it (owner's ruling, `android-app.md`). Stale KDoc at `TerrainRead.kt:136`.
6. Search reads packs and areas only, no online names, no cache (T39, T377): never stated as a decision.
7. Routing reads packs only: documented (ADR 0066 out of scope; ADR 0073).
8. **Range.** The owner, 2026-12-02, beside a large airport on the plains: the Horizon view showed no mountains while the Panorama named peaks 63 miles away. The Horizon view's terrain stops at `Horizon.DEFAULT_RANGE_M`, 30 km (`HorizonData.kt:103`, `shared/.../dem/Horizon.kt:501`), while the Panorama reads to the `viewRange` setting (to 100 km, `PanoramaData.kt` KDoc); only that KDoc says so, with no reason. Under ADR 0077 the Horizon view takes the same range.
9. **Updating.** The owner, 2026-12-02, after a flight: "Pano view updating seems very different from horizon view. Slower and the poi's still disappear." Likely the range and zoom plan of item 8 (the Panorama reads farther, at a coarser plan); measure both views' read time and names kept across a move once item 8 is fixed.
10. **Compass.** The owner, 2026-12-02: "Odd but even the compass seems different in pano vs horizon view. Horizon view actually points the right direction but pano can be way off. This may be an issue with accuracy at different phone orientations." The two views may read the heading from different sensors or with different handling of the phone held upright versus flat; unaudited.

## Next (done)

ADR 0077: one position holder, one source resolver (`Holdings`), the `/agree` cross-check; two tasks, one wave each. Search's part is a Question for the owner.
