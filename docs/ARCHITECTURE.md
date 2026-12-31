# Dystopo architecture

A map of the system as built, with pointers to where each piece is documented in more depth. Design history and
measurements are in [PLANNING.md](PLANNING.md) (the dated development log at the end records every merged task);
the task board with ownership and follow-ups is [TASKS.md](TASKS.md); the server is in [SERVER.md](SERVER.md);
the agent workflow's rules are in [CLAUDE.md](../CLAUDE.md) (the coordinator's in the `wave` skill), commands and endpoints in [reference/](reference/README.md),
decisions in [design/decisions/](design/decisions/README.md); one line per merged task is in
[CHANGELOG.md](../CHANGELOG.md). Releases: tag-driven drafts from `.github/workflows/release.yml`, verified from the draft and published by hand per the `release` skill (`.claude/skills/release/`, policy in ADR 0024); the first public build was v0.1.2-alpha (2026-10-10).

## Modules

| Module | What it is | Runs on |
|---|---|---|
| `shared/` | Kotlin Multiplatform core. `commonMain` is pure Kotlin (no `java.*`): geo math, elevation compositing, contours, hillshade and slope, PMTiles and MVT read/write, the declarative map style and its MapLibre translation, GPX and the track model, the SQLDelight track store, the sync log and merge, search and routing indexes, PNG decode, units, and (T80) the elevation readers (`sources/elevation/`: USGS 3DEP 10 m and 1 m, Copernicus GLO-30, swissALTI3D, Kartverket, BEV, NRCan HRDEM, LINZ with its LERC decoder, the geoid grids, `best`), so the server and the phone read the same COGs. Platform pieces (zlib, image codecs, text measuring) are injected through small interfaces; the readers' HTTP range reader, file cache and thread pools are `expect`/`actual` (`jvmCommonMain` for the JVM and Android, the HTTP client per platform and replaceable). | JVM, Android (iOS later) |
| `serverlib/` | The server side shared by the devtool and the standalone server: the elevation sources under their old names (type aliases of the shared readers since T80), live tiles, pack builds (DEM, OpenFreeMap, Overpass + tilebuild outdoors, Geofabrik extracts), static files, the pack catalog, the sync peer. Package `io.github.jasondorjeshort.dystopo.server`. | JVM |
| `devtool/` | Command-line tool and JSON reports for every feature (`render`, `compare`, `tiles`, `pmtiles`, `mvt`, `tour`, `gpx`, `route`, `search`, `sprite`, `contours bench`, `sync`, `sync-sim`, `serve`). Also hosts the browser demo in `serve`. | JVM |
| `server/` | The deployable always-on peer: config file, JSON logs, `/healthz`, catalog, bearer token, CORS, Dockerfile. See SERVER.md. | JVM, Docker |
| `tilebuild/` | Planetiler with the outdoors profile (OpenMapTiles 3.16 plus trails, cliffs, wilderness, climbing routes); XML-to-PBF for Overpass answers; water polygon indexing. The only module where LGPL dependencies are tolerated. | JVM |
| `androidApp/` | Compose + MapLibre Native. A loopback HTTP server feeds MapLibre from packs and generates contour, shade and cliff tiles on the device; tiles no pack covers come from a configured server or, with none (T80), from the shared readers and OpenFreeMap on the phone itself (`online/DirectSources.kt`), and "Download the map around me" then builds the pack on the phone. Glyphs and sprites are bundled in the APK. The same server exposes the debug routes in debug builds. Area downloads run under one WorkManager chain with a `dataSync` foreground notification, so they outlive the activity and the process and resume on connectivity and after a reboot (ADR 0046). Every read of a map or elevation tile the phone holds goes through one door, `online/HeldReader.kt` (T565a: today over the tile cache, `LooseTiles`; the block store joins it in T572a). Which copy is read where several are on the phone is one pick per block and layer, `HeldPicks` over `shared/.../packs/HeldBlock.kt` (T565b, ADR 0089). | Android 8+ |
| `tools/` | Repo tooling: privacy hooks, demo page and checkers, emulator and release scripts, CI helpers, notices generator, the user-text product-name check (`user-text-check.py`, in `check`). | host |

## Data flow

1. **Elevation.** Sources are read by HTTP range requests straight from their public cloud files (COGs, or fixed
   blocks where only a coverage service exists), cached under `DYSTOPO_CACHE` (T269: each file's blocks are checked
   against the file's ETag and dropped whole when it is republished). Every source converts to **EGM2008**
   through geoid grids from the PROJ CDN, then `best` composites them (Copernicus under the national sources under
   the US sources) with 300 m feathering. Output is Terrarium PNG tiles, in map files (PMTiles) or live.
2. **Map data.** OpenStreetMap through three paths: a Planetiler build with the outdoors profile (from a Geofabrik
   extract or an Overpass box), OpenFreeMap tiles as the world-wide base, or an existing pack. Vector packs are
   PMTiles with the OpenMapTiles schema plus the outdoors layers; `dystopo:profile` in the metadata says which.
3. **Areas and packs.** On the phone a map is an area (ADR 0089): its tiles lie in blocks shared by every area over the
   same ground (`no_backup/blocks/`, `docs/reference/block-format.md`), with routing pieces and search shards made from
   them. An area comes tile by tile from the sources or a server, from another phone, or out of a file. A pack is such a
   file pair, `<name>-dem.pmtiles` plus `<name>-outdoors.pmtiles`: what the build tools write, what the server's
   `/catalog` lists ready-made with content hashes (and a trail graph as a `derived` entry, T189), and what a user
   opens. The phone checks every download, unpacks the file into blocks and deletes its copy (T585, T587).
4. **Rendering.** The one declarative style (`shared/.../style/DefaultOsmStyle`) drives the desktop PNG renderer,
   the MapLibre style for the phone and browser, the sprite sheet and the marker table test. Contours, hillshade,
   slope bands and cliff ticks are generated from the DEM on whichever side renders.
5. **User data.** Tracks, waypoints, routes and settings are an append-only operation log with hybrid logical
   clocks; the SQLite tables are a materialised view. Sync is a merge of logs: through a `.dsync` file, the server
   peer over HTTP (paged), or another phone, on the same network or through the server's relay, end to end
   encrypted under a 16-character share code (T72). The merge is deterministic
   and the simulator proves convergence under partitions, reordering, crashes and clock skew.

## Formats we own

| Format | Where | Notes |
|---|---|---|
| Terrarium DEM tiles | `shared/.../dem/Terrarium.kt` | RGB PNG, 1/256 m, NaN as no-data |
| PMTiles v3 reader/writer | `shared/.../pmtiles/` | pure Kotlin, leaf directories, extract and dedup |
| MVT encoder/decoder | `shared/.../mvt/` | hand-written protobuf |
| GPX 1.1 with `dystopo:id` | `shared/.../gpx/` | hand-written XML, extensions preserved |
| The kept folder: one GPX file per track and route in a folder the user picks | `androidApp/.../tracks/KeptFolder.kt` | one way, a private ledger, a file removed only by a recorded delete (ADR 0072; layout in `docs/reference/android-tracks-and-sync.md`) |
| Search index `*-search.idx` | `shared/.../search/` | `DYSI` v2 (an entry's box for a line or a polygon with the zoom it is from, so a search across shards lists a cut line once; reads v1), checksummed, pack fingerprint; the shards over the picked tiles of maps and areas (`SearchShards`, T460, T580: z8 shards split down to z10 by tile bytes, one overview shard for z6 and z7), each with a summary `-search.sum` (`DYSS` v1, `ShardSummary`), and `blocks.sizes` (`DYSZ`, `LookSizes`: the stored bytes of each map block's tiles, derived) |
| Routing graph `*-graph.idx` | `shared/.../routing/` | `DYSG` v9 (T524: built with the border join; T525: trunk roads open to bikes and walkers outside the closed countries; T596: no road ends at a z11 border): tile directory, then one body per z11 graph tile (nodes, edges, trail names), both pack fingerprints; tiles load on demand. Built on the phone, or shipped by a server-built pack as derived data: a `derived` entry on the catalog outside `files` (ADR 0049, T189), fetched with the archives and verified by fingerprint, never part of the pack's hash. T578a: on the phone these are taken over into the pieces below and deleted |
| Routing pieces `files/routing/pieces/<x>-<y>-<key>.idx` | `androidApp/.../routing/RoutePieces.kt`, `shared/.../routing/PieceKey.kt` | One `DYSG` file of one z11 tile a map block, its fingerprint the hash of the tiles it was built from (ADR 0089 item 11); shared by every area over the block, the same key as the server's (`docs/SERVER.md`, Ready routing pieces). `stamps.txt` beside them (`<x> <y> <stamp> <key>` a line) saves hashing; derived data, both regenerable |
| Sync bundle `DSYNC` | `shared/.../sync/` | v1 whole, v2 paged; gzip; one exception type on bad input |
| Encrypted frame `DSEAL`, relay reply `DRLY` | `shared/.../sync/EncryptedBundle.kt`, `sync/crypto/` | ChaCha20-Poly1305 under HKDF(share code, per-frame salt); LAN link and server relay (T72) |
| Track database | `shared/src/commonMain/sqldelight/` | schema versions frozen under `databases/`, migrations verified by a JVM test |
| Pack catalog JSON | `serverlib/.../PackCatalog.kt` | stable id, per-file SHA-256, pack hash |
| Bundled country set `countries.txt` | `shared/src/commonMain/resources/boundaries/`, read by `shared/.../boundaries/Countries.kt` | T141: Natural Earth 1:50m admin-0 (public domain, registry `natural-earth`), one country a line, tab-separated, rings in polyline-style text (1e-5 degrees, deltas, 5-bit groups); written by `devtool countries --build`, embedded in `commonMain` as a string constant by `:shared:generateSourcesJson` like `sources.json` and the Norway border mask |
| Named regions `regions.txt` | `shared/src/commonMain/resources/boundaries/`, read by `shared/.../boundaries/Regions.kt`, written by `devtool footprints --regions` | T447, ADR 0079 item 11: Natural Earth 1:10m admin 1 states and provinces of the countries past a threshold (public domain, registry `natural-earth`); a `# key: value` header (`format` 1, `z`, `bufferTiles`, `toleranceM`, `ringScale`, `thresholdKm2`, ...), then one region a line, tab-separated: id, country, name, type, the outline's rings (the countries' ring text on a 1e-3 degree grid), the mask (footprint bands joined by commas); budgets 400 kB for the masks and 400 kB for the outlines, counted apart |
| Elevation footprints `footprints/<id>.txt` | `shared/src/commonMain/resources/footprints/`, read by `shared/.../sources/Footprint.kt`, written by `devtool footprints` | T446, ADR 0079 item 8: one z10 mask of where an elevation product has data, named by the registry product's `footprint`; ASCII text, a `# key: value` header (`format` 1, `source`, `built` date, `catalogue` URL, `z`, `tiles`, `rows`), then bands of equal `TileSet` rows as `y n x0 len [gap len]...`; over-states, never under-states; budget 60 kB a mask, 400 kB together |
| Attestation lists `roots.json`, `signers.json` and the identity records | `shared/src/commonMain/resources/attestation/`, read by `shared/.../identity/` | T211, ADR 0051: the trusted roots (by public key) and the release signers with origin lines; the identity, certification and rotation records are DER with a platform tag; `devtool attest` judges a chain |
| Cell ledger `tiles.cells`, `tiles.cells.head` and `tiles.cells.build` | the phone's `no_backup/`, beside the tile index; format `shared/.../areas/CellLedgerFormat.kt`, written by `androidApp/.../online/CellLedger.kt` | T443, T443b, ADR 0060: `DYCL` v1, CRC-framed records of one cell (source, route, zoom, 8x8 or 4x4 tiles, one tile below z10) and version: made whole when, failures, removed; append-only, cut to the last whole record, compacted by a rename; the head names the index generations it follows (`docs/reference/android-online.md` › The cell ledger); T443j: `tiles.cells.build`, two text lines (`DYCB 1`, cells written, active ms, start, resumes; the last cell written), only while the ledger is built from the index |
| Block file `*.dyb1` and trunk file `*.dyt1` | the phone's `no_backup/blocks/`; format `shared/.../areas/BlockFile.kt`, written by `androidApp/.../blocks/BlockStore.kt` | T570, ADR 0089 item 4: `DYBK` v1, one z11 map tile or z13 elevation tile with every tile under it (index of offset, length, CRC-32C, content hash, schema, clipped, none at the source), or everything else an unpacked archive holds; immutable, written by a synced rename, presence read from the names; byte for byte in `docs/reference/block-format.md`. Downloads write it (T572a, `docs/reference/android-online.md` › One loop fetches, renews and deletes); `blocks/Unpacker.kt` turns a PMTiles archive into these files (T584) |
| Note of an opened file's area `area.json` | the phone's `no_backup/imports/<area>/`, beside the copies of the files; written and read by `androidApp/.../packs/FileAreas.kt` | T585, ADR 0089 items 6 to 8: JSON, `version` 1: the files' hashes, how far each is on its way into the block store, and why a copy stays; `docs/reference/block-format.md` › The area of a file. The area's want is an ordinary one. T587: the older map packs have one too, their files staying where they lie until they go |
| Want store `wants.json`, with stubs under `areas.json` and `areas2.json` | the phone's `files/areas/`, written by `androidApp/.../areas/Wants.kt` from `shared/.../areas/Want.kt` and `WantMigration.kt` | T444c, ADR 0079 items 1 to 4 and its specification (`docs/design/proposals/0079-the-want-record-specification.md` §3): JSON `{"version": 1, "saveCount": N, "wants": [...], "unreadable": [...]}`, one want per content id with its asks, one per pack name; imported at every start over the old record files and the pack files, then written in order (the originals copied aside once as `*.pre-wants` and deleted 30 days on, the store by a synced rename, then the stubs: an empty `areas.json` and `areas2.json` holding one record per want that a release before the store keeps opaque, with the save count); the records `Areas` shows are its two-way view (`docs/reference/android-app.md` › Offline maps) |
| Trail disagreements `divergence.json` | the phone's `files/divergence.json`, written by `androidApp/.../divergence/DivergenceStore.kt` from `shared/.../routing/TrailDivergence.kt` | T213: phone-local, never synced: the confirmed and unconfirmed stretches where the user's tracks leave the mapped trail (line, counts, nearest edge) and the dismissed ids; recomputed from the tracks, so losing it loses nothing |
| Summit index `beenthere.json` | the phone's `files/beenthere.json`, written by `androidApp/.../beenthere/BeenThereStore.kt` from `shared/.../routing/BeenThere.kt` | T506: derived, phone-local, versioned (`BeenThere.VERSION`), rebuilt from the tracks when the version or the held maps change, never synced (not in `tracks.db`); one reach per summit per track; the layer, thresholds and when it runs are in `docs/reference/android-tracks-and-sync.md` |
| Controls document `controls.json` | `tools/demo/controls.json`, written from `shared/.../controls/` by `devtool controls` | T208, ADR 0053: the controls the clients share (id = the phone settings key, kind, type, choices, default, range, sync key) and their placement per client (category, order, zone, the web's element ids, the phone's settings row or a map element's inventory rows), T238: with every item one client places alone; `version` and per-platform zone versions; inlined into the live page as `window.DYSTOPO_CONTROLS`; documented in `docs/reference/live-server.md` › The controls document |
| Flight route table `routes.gzip` | `androidApp/src/main/assets/aircraft/`, written by `devtool aircraft-routes`, read by `shared/.../aircraft/RouteTable.kt` | T311: internal to the app (a change of who refreshes it takes an ADR first). UTF-8 text, gzip: `dystopo-aircraft-routes 1`, comment lines, then `A` airports (ICAO, IATA, position, name, city; OurAirports, public domain), `S` airport sequences flown, `C` one line per airline code of `number=sequence` (VRS standing data, CC0); named `.gzip` because the Android build unpacks a `.gz` asset |

## How things are tested

Every feature has three surfaces: unit tests in `shared` (offline, fast; goldens for rendering), a devtool command
that prints JSON or PNG, and a debug route on the phone's loopback server (debug builds only, behind a per-launch
token). On top of that run the sweeps: the world tour (every area in `areas.json` with plausibility checks), the
browser tour (Playwright against the static page and against `serve`), the device tour (`tools/android-check.py`
against a headless emulator, including a text-drawn check and a settled-screenshot check), the loopback probe,
the release smoke tour through a deep link, and the sync simulator. CI runs the JVM side on every push.

## Where each topic is documented

- Rules for agents (workflow, privacy, licences, debugging before the handover), with pointers: `CLAUDE.md`; the coordinator's standing rules: the `wave` skill; licences and sources: `.claude/rules/dependencies-and-sources.md`.
- Where work stands now and next: the streams in `docs/handoff/`, listed by the map `docs/HANDOFF.md` (read by a coordinator on start, resume and after a compaction, with the stream it works on; neither imported; ADR 0082).
- Commands, debug routes, emulators, this machine's paths and ports, Windows quirks: `docs/reference/` (index `docs/reference/README.md`, one topic per file with a `verified:` date).
- Decisions (ADRs, from 0020): `docs/design/decisions/` (index in its README); proposals for major choices before they become ADRs: `docs/design/proposals/` (created with the first one).
- Hatchery's own decisions and the reference entries its hooks and skills cite: `docs/hatchery/` (base-owned, arrives with each update from Hatchery, never edited here; ADR 0037).
- Investigation results and incidents behind rules, dated and status-tagged: `docs/findings/` (index in its README).
- Steps only the owner can take, a test on a real phone among them, one dated file each, deleted when done: `docs/operator/` (format in its README; listed on demand, `node .claude/hooks/queue-list.js operator`; the release notes' `to-test` block reads it).
- Ideas, bugs nobody has looked into and missing features, one file each ending in at most one block (`Plan:`, `Question:`, `Waits:`; the `triage` skill writes it), deleted when built: `docs/ideas/` (format in its README; listed on demand, `node .claude/hooks/queue-list.js ideas`).
- Procedures (task briefs, the wave and merge sequence, sweeps, releases, the handoff, proposals, ADRs, findings): skills in `.claude/skills/` (index in its README).
- Conventions that load only when matching files are edited (docs size guidelines and indexes, Kotlin, the track database, Android, dependencies and sources): `.claude/rules/` (format: `reference/rules-format.md`).
- Hooks (usage gate, `git-guard` with the base's push scan, `post-edit` doc checks; `node .claude/hooks/test-hooks.js`): `.claude/hooks/`, the base's scripts under this project's `policy.json` (ADR 0035). The base's working agreement, `.claude/agreement/`, is replaced section by section by the one-line pointers in `.claude/project/` that `CLAUDE.md` imports (ADR 0037). The privacy and commit-message git hooks, and the pre-push hook that chains the base's personal-data scan: `tools/git-hooks/`.
- Design detail and the dated log of every task with measurements: `docs/PLANNING.md`.
- Task board, ownership, done criteria, follow-ups: `docs/TASKS.md`; closed waves, one record each with their Status lines: `docs/tasks/` (index in its README).
- Server deployment, config keys, catalog, token, Docker: `docs/SERVER.md`.
- Outdoors profile layers and fields: `tilebuild/PROFILE.md`.
- Data sources, licences and attribution: `shared/src/commonMain/resources/sources.json` (the registry).
- Third-party notices: `NOTICES.md` (generated by `tools/notices.py`).
- Contributing and the human-readable workflow: `CONTRIBUTING.md`.
- Route-level detail: the KDoc at the top of each `*Routes.kt` file documents every debug route it serves.
- The phone's sky views beside the map (the switch "Map | Horizon | Panorama"): `docs/reference/android-horizon-view.md` (the round plot, the switch) and `docs/reference/android-panorama-view.md` (the lens; ADR 0064).
- The controls both clients share and where each places them (ADR 0053): the registry `shared/.../controls/`, its document `tools/demo/controls.json`, the page's `data-control` attributes: `docs/reference/live-server.md` › The controls document.
