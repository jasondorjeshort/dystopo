---
date: 2026-11-27
status: resolved
area: android / terrain read, downloaded areas, the lookup (ADR 0066)
promoted_to: docs/reference/android-online.md
---

# An area's elevation source is sometimes missing from a terrain read

## Question

T378's sweep step `peaks-tiles` reads the Horizon view at Paradise with the Rainier pack off and a
fixture area that holds its own elevation tiles. The same step code passed for the implementer and
failed twice for the verifier on one head. Why does the same read give two answers?

## What was tried

`tools\sweep.ps1 -Only features-sky` whole against the release build, in the sweep's default mode
and with `-DeviceServer direct`, on the heads dde7d58f and 9eb9700e of `task/T378`, by the
implementer and by the verifier on separate emulators (API 35), ten runs in all. The step seeds the
area through `POST /areas/fixture/tiles?dem=1`, switches airplane mode on, and reads `GET /horizon`
and `GET /holdings`. Reports: the merge commit of T378 (398de1a4) carries both agents' accounts.

## Result

The terrain read takes one of two paths, and which one varies from run to run on the same code.

- **The area's source is in the read's list.** The area gives the cells inside its box at z13 and
  the terrain's `maps` name the area. The Horizon has 22 candidates.
- **The area's source is missing.** No box holds the point, the read goes one zoom deeper, and the
  "online source" member serves every cell: the area's own tiles, from the cache under the fetcher's
  keys. `maps` is empty. The Horizon had 21 candidates in the verifier's runs.

No request goes to the network on either path (the counters of `GET /online` do not move, and the
phone is in airplane mode). So a user sees a horizon either way, but not always the same one: one
candidate differed.

What lines up with the difference, from the verifier's last two runs: the fetcher's state at the
moment of the seed and the first read. With the fetcher `online`, `GET /holdings` at z12 answered
that the area serves the elevation (stored maximum zoom 12) and the fixture copied z8 to z13. With
the fetcher `offline`, it answered that the cache serves it ahead of the area (stored maximum zoom
15) and the fixture copied z6 to z13. Both of those runs still named the area in `maps`, so the
fetcher's state is not the whole of it. The implementer points at the list's source,
`TileService.heldAreas()`, as where the area can be absent. Neither agent pinned the cause.

Not ruled out: that the difference is the fixture's alone (it copies a pack's tiles under an area's
keys, which no download does in that order), and a real downloaded area never shows it.

## T391's reading (2026-11-27, before its emulator runs)

Where the fetcher's state came from: the fixture's steps drive the debug build, whose server is
whatever the last run left set. In a whole sweep that is the sweep's device server
(`http://10.0.2.2:<BasePort+2>`), which `tools/sweep.ps1` stops after the debug parts, so in
`features` and `features-sky` the fetcher reads `offline` and the probe fails every 5 s; in the
agents' own runs it was a live server or the direct sources. That is the variation the verifier
lined up with the two answers. T391 pins the debug build's server for the fixture's run to one that
never answers and puts back what it found (`tile_area_fixture`, `FIXTURE_SERVER`), and counts the
probe's failures apart (`GET /online` `fetcher.probeFailures`). The read's area list
(`TileService.heldAreas()`) is a 2 s memo of `Areas.lookupHoldings()`, itself rebuilt whenever the
areas' list changes, so a read right after a seed can miss the area for up to 2 s; not shown yet.

T391's runs (2026-11-27, `task/T391`, API 35 emulators): `features-sky` twice with the fixture's
server pinned unreachable, and `peaks-tiles` once by hand with it pinned to a reachable server of
the run's own (`DYSTOPO_FIXTURE_SERVER`). All three read the same way: the terrain's `maps` empty,
every cell from the online source (the area's cached tiles under the fetcher's keys), the read
complete, no request from the read (`readErrors` 0; in one run the probe's own failure was the one
`errors` count, `probeFailures` 1), 21 peaks named from the area. `GET /holdings` before airplane
mode named the online member `allowed` in each, so the online source ranked ahead of the area by
its depth (T368's `onlineByDepth`, z15 against the area's z13). The path that names the area showed
in none of the three; in the closing sweep of wave 49, with the dead device server set, the online
member read not allowed (`offline`) and the area was named. So which path a read takes follows the
online member's `allowed` when the read opens, a state the fixture now pins but which still moves
with the fetcher's first probe after the pin.

## T565b's ruling (2026-12-23)

Resolved: both paths shown on one build, each the same on every read, and the state that flips them named. Debug build of
`task/T565b`, API 35 emulator, the sweep step's area at Paradise (elevation to z13), the pack taken off, `GET /horizon` read
opened again each time:

| Online source at the read | Reads | Terrain's `maps` | Cells from |
|---|---|---|---|
| the area's own server, reachable (`allowed`) | 5 of 5 | empty | the online source, z14 and z11 |
| another address, not answering | 3 of 3 | `area:Paradise` | the area |
| the same, airplane mode | 2 of 2 | `area:Paradise` | the area |

- The area is never missing from the read's list. With More detail from online on and a fetch allowed, the online source is
  ranked by its stored depth (z15) over the area's (z13): ADR 0066's order, and the area's own tiles then come through the
  fetcher and are counted as the online source's. Not allowed, or its tiles under another source's key, the area answers.
  The horizon differs by a candidate because one is read at z14 and the other at z13.
- One real gap was found by reading the code and is closed: `TileService.heldAreas()` was a 2 s memo, so a read right after a
  change could miss the area. T565b keeps no memo: the first read after the seed and a restart names the pick's copy.
- `GET /holdings` names the area at the pick in both states, so which copy the phone holds no longer moves with the fetcher.

Left to T569, which moves the sky views' reads to the pick: whether the terrain's words should name the area where its own
tiles answered through the fetcher, and that the Horizon has no peak names from an area fetched from another server than the
one set (0 candidates against 24 above; "the online map did not answer").
