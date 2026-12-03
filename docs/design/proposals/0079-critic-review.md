# Critic's review of proposal 0079 (one model for map data)

Date: 2026-12-03
Verdict: **REVISE and split.** 3 blocking, 10 serious, 5 minor.

Read: `CLAUDE.md`, the proposal, ADRs 0025, 0027, 0041, 0046, 0049, 0056, 0060, 0066, 0073, 0074, 0075, the idea
`docs/ideas/2026-11-02-pack-updates-as-deltas.md`, `packs/Holdings.kt`, `areas/`, `LidarSource.kt`, `sources.json`,
`app/online/` (`LocalPackBuild.kt`, `DirectSources.kt`, `TileCache.kt`, `TileIndex.kt`), `app/areas/DownloadWorker.kt`,
`pmtiles/PmtilesWriter.kt`, `packs/PackCatalog.kt`, at 0910f1c4. No Gradle, server or emulator was run. Web sources
were fetched on 2026-12-03; one measurement was run against the public planet archive (eleven small requests in all,
with an identifying User-Agent).

In short: the want model (a shape with a depth, a union, fetch the difference) is right, is the owner's model, and
is ADR 0060 carried forward; it should be accepted. The proposal then attaches four more decisions to it (a source
rank computed from data, a signed catalogue with a trust model, a range transport, a desktop product) for which no
options were weighed, and its central technical claim, that a cell's id does not depend on how it arrived, is false
as specified. I measured that for vector tiles and read it in the code for elevation.

## Claims verified

| Claim | Result | Evidence |
|---|---|---|
| No cell ledger in the code | **True.** | `grep -r "cells.bin" --include=*.kt .` is empty; no cell key, listing id or ledger class in `shared`, `androidApp` or `serverlib`. |
| Which of ADR 0060's steps are merged | Step 2 only (the move, T267: `OnlineService.storeDir`, `TileCache.move`, `GET /debug/cache` `moveState`). Step 3 (cells, S1) and later are not built. The changed-tile measurement that ADR 0060 requires before listings has no record in `docs/PLANNING.md`, `docs/findings/` or `docs/tasks/`. | The greps above; `docs/tasks/later-to-t299.md` line for T244. |
| `PmtilesWriter` cannot rewrite in place | **True.** | Its KDoc (deduplicates, run-length-merges, clusters in tile-id order); the triage note of 2026-11-02 in the idea file. |
| A range cut needs few requests; the archive is clustered | **True for the format; the archive exists and is clustered.** The PMTiles v3 spec defines clustered and Hilbert tile ids; the CLI docs say "The source archive may be local or remote", "must be clustered", and a full sub-pyramid "makes minimal I/O or network requests". Measured: `tiles.pmtiles` of run `20261122_124456_pt` is 87,618,190,068 bytes, header `clustered: 1`, tile compression gzip, z0 to z14, 276,262,595 addressed tiles, 45,796,292 contents, root directory 14,038 bytes, leaf directories 97,277,505 bytes in all (two leaves read: 35,710 and 39,095 bytes, 18,755 entries each); any tile is three requests cold (header and root, one leaf, the tile). Three cold 64 KiB ranges took 0.46 s, 0.57 s and 1.50 s to first byte from a desktop. | github.com/protomaps/PMTiles `spec/v3/spec.md`; docs.protomaps.com/pmtiles/cli; the measurement. |
| Tiles served and tiles in the planet file are byte-identical | **False as stored, true after decompression.** Tiles 14/2650/5772 and 10/165/360 (over `rainier`): the archive holds gzip members (2,900 and 34,231 bytes), the instance served 4,069 and 45,834 bytes; the SHA-256s differ; after gunzip the bytes are equal. The served run and the archive run had the same id that day. | The measurement. See objection 1. |
| The public instance's terms as quoted; silence on planet files | **True.** "at most 3,000 tiles and at most 50 MB", "made with at most 4 parallel requests", "sent with a unique User-Agent identifying your app", "Larger areas or long routes can be saved as several separate downloads, each started by the user and each within these limits", "For anything else, please contact us". The page does not mention planet files, mirroring or redistribution. Its conduct clause forbids collecting "data from the service in automated ways, except for offline downloads". | openfreemap.org/tos |
| The planet file's format and licence | The proposal's survey was right that a PMTiles planet exists (README: "You can download them in Btrfs, MBTiles and PMTiles formats", four recent runs kept plus monthly ones), on a Cloudflare R2 bucket. The README's licence line: code MIT, "Map data is from OpenStreetMap", attribution required (OpenFreeMap, OpenMapTiles, OpenStreetMap). No statement of produced work against derivative database; either reading of ODbL lets a mirror copy the file with attribution (and share-alike on the database reading), and the OpenMapTiles schema credit (CC-BY) travels with it. **Not in the proposal:** the same README says "on Cloudflare, range requests in 90 GB files have terrible latency", the host's own reason for not serving from PMTiles. | github.com/hyperknot/openfreemap README; `btrfs.openfreemap.com/files.txt` |
| Protomaps' wording | **True**: "URLs may change and hotlinking to these downloads are discouraged"; daily builds, z0 to 15, "roughly 120 gigabytes", "an Open Database License Produced Work". | docs.protomaps.com/basemaps/downloads |
| Mapterhorn's terms, datum, licences | Planet z0 to 12, regional files z13 to 17, "Terrarium-encoded terrain rgb tiles as webp images with 512 pixel width", one mirror listed in `mirrorstatus.json`. `attribution.json` (on the download host, not the site) lists 151 sources, each with a licence string: mostly CC BY 4.0, US public domain, Licence Ouverte 2.0, Datenlizenz Deutschland, several Open Government licences, CC0, one "COPERNICUS full, free and open license", and six under Japan's survey-content terms with an approval number in the string. No non-commercial or no-redistribution name appears, but six entries need their terms read, and every entry needs credit. **No vertical datum is stated** on the pages or the README read. Code BSD-3. | mapterhorn.com/data-access, download.mapterhorn.com/attribution.json and mirrorstatus.json |
| No public schema carries `sac_scale` | **True for OpenMapTiles** (transportation's fields: class, subclass, network, oneway, ramp, brunnel, service, access, toll, expressway, layer, level, indoor, bicycle, foot, horse, mtb_scale, official, surface). Protomaps' and Shortbread's schemas were not re-read; they are not candidates anyway since the app draws neither. | openmaptiles.org/schema |
| Android: user-initiated data transfer | **True**: "must be scheduled while the application is visible to the user (or in one of the allowed conditions)"; "unaffected by App Standby Buckets quotas"; Android 14+. **Missing from the proposal:** the system still stops the job on a thermal state, on low memory, or when it "determines that the job has run for longer than necessary"; a Stop in the Task Manager "terminates your app's process immediately", calls no `onStopJob()` and "prevents user-visible jobs from being rescheduled"; a job scheduled when not visible fails with `RESULT_FAILURE`. | developer.android.com, background-tasks/uidt |
| Android 15: six hours of `dataSync` | **True**, "for apps targeting Android 15 (API level 35) or higher"; the limit is shared by all the app's `dataSync` services and "if the user brings the app to the foreground, the timer resets". This app targets 35 (`androidApp/build.gradle.kts`: `targetSdk` is the compile SDK, 35) and `DownloadWorker` uses `FOREGROUND_SERVICE_TYPE_DATA_SYNC`, so the limit applies to today's downloads. | developer.android.com, versions/15/behavior-changes-15 |
| iOS: `Range` on background download tasks | **Not verifiable from the documentation.** Apple's article lists the limits of a background session (a delegate is required, only HTTP and HTTPS, redirects always followed, uploads only from a file) and says nothing of request headers either way. The statement that many small tasks are penalised is not in that article either. It stays a device measurement. | developer.apple.com, "Downloading files in the background" |
| iOS: continued processing task | Partly verified: it "starts in the foreground", "only in response to someone's action", progress in a Live Activity the person can cancel, "can also use the network", and "The system can terminate a continuous background task abruptly depending on run-time conditions", tasks with little progress first. No time limit is stated. Closing the app in the switcher cancels it with no callback. | developer.apple.com, BGContinuedProcessingTask and "Performing long-running tasks on iOS and iPadOS" |
| Planetiler's heap | **True as guidance**: "Give the JVM about 0.5x the size of the input .osm.pbf file", disk "5-10x". No timing for a state: "inputs over about 1GB ... may take minutes to hours". Unmeasured here (no Gradle). | github.com/onthegomap/planetiler README |
| WESM and footprint sizes | `WESM.gpkg` is 3,830,403,072 bytes; `WESM.csv` (no geometry) 2,268,964 bytes. The footprint builder therefore downloads 3.8 GB on a desktop. The z10 mask sizes stay unmeasured. | HEAD requests to the USGS bucket |
| Natural Earth at a size the app can ship | 1:10m admin 1: 14,909,524 bytes zipped; 1:50m admin 1: 911,408 bytes zipped (a subset of countries only, from memory, not re-read); 1:10m admin 0: 4,930,492 bytes zipped. The app already ships `boundaries/countries.txt` (485,414 bytes, from 1:50m admin 0). Admin 1 at 1:10m needs simplifying to ship; feasible, unmeasured. | HEAD requests to the Natural Earth CDN; the repository |
| Bucket price; 2 GiB per release asset | **True**: R2 standard storage $0.015 per GB-month (the 87.6 GB planet: about $1.31 a month), egress free, Class B (reads) $0.36 per million after 10 million free a month. GitHub: "Each file included in a release must be under 2 GiB", up to 1000 assets, no bandwidth limit. Egress is free; requests are not: every range cut is a paid read on whoever owns the bucket. | developers.cloudflare.com/r2/pricing; docs.github.com, about releases |
| ed25519 in pure Kotlin, permissive | One candidate found: `andreypfau/curve25519-kotlin`, MIT per GitHub's licence field (a package index says Apache-2.0; either is permissive), multiplatform, 26 stars, last push 2025-01. That is thin for a trust anchor; `dependency.md` would have to say so. The repository already has the pattern of a platform verifier behind an interface (`identity/AttestationPolicy.kt`), but Android's own Ed25519 is not on API 26 to 32, so an own implementation with RFC 8032 vectors, or this library, is needed. | GitHub API; the repository |
| Delta Surface Fill | Verified from an excerpt of the 2006 paper and a patent that cites it: the method fills **voids** in a primary surface; the delta is interpolated across the void and a **mean delta is placed in the centre of large voids**, so far from the edge the fill keeps a bias correction. The proposal's version (decayed to nothing over the band) is closer to what the same literature calls fill and feather with a perimeter bias. The name is borrowed; the mechanism proposed is still sound. | PE&RS 72(3), 213-216, read in excerpt |

## Objections

**1. Blocking. The cell id is not transport-independent as specified, so the option's main claim fails.**
Evidence. (a) Measured: the same tile of the same run is a gzip member in the planet archive and plain bytes from
the instance; SHA-256 over what arrives differs. `LocalPackBuild` gzips again with the JVM's `GZIPOutputStream`,
a third byte string. ADR 0060 says only "per-tile SHA-256 cut to 16 bytes" and "the phone hashes tiles on `put`".
(b) Elevation tiles in direct mode are not fetched, they are rendered on the phone (`DirectSources`: `FastPng.encode`
of a Terrarium grid from `best`, version in the key as `dem@z12d14`, synthesized tiles marked inside the PNG). A
desktop build, a peer and a pre-merged archive (WebP, 512 px) give three different byte strings for the same
ground; no hash of bytes can make them one holding. (c) Two weekly builds, or the public schema and the outdoors
profile, differ by design. (d) An id that is "the hash of its tile hashes" exists only for a whole cell; ADR 0060
gives a cell a mask because areas cut cells, and a partly wanted cell has no id to compare. (e) The proposal writes
the cell as `(layer, z, x >> k, y >> k)`; ADR 0060's key is `(source, route, z, x >> k, y >> k)` with "the content
version ... a field, never the key". Dropping the source from the key while making the content id the identity
is an unannounced change to an accepted ADR.
Resolve. State that the ledger's key stays coordinates plus layer and source, and the id is an attribute used to
verify and to compare against one listing. Define the hash over the decoded tile payload (after any content or
container compression). Say plainly that id equality holds only among copies of one build of one vector schema;
that elevation rendered on a device is identified by its inputs (source ids and versions, render version), never
by bytes; and that a cut cell is verified per tile. Add a test vector: the two tiles measured above.

**2. Blocking. Five decisions in one; four have no options.**
Evidence. The Options section says the source catalogue, the merge rule and the platform drivers "are the same
under all three"; so they were never compared with anything. Inside B sit a signed-catalogue format with a trust
model (a format other phones and tools read, a protocol: each a major choice under `CLAUDE.md`, Decisions), a range
transport, and "Windows and Linux: the same store in a desktop app with a tray entry", which is a new product and a
toolkit choice. ADR 0060 took one proposal for less. The supersede list touches four ADRs.
Resolve. Split into: (i) the want record over ADR 0060's ledger, with the editor as the one entrance (build steps
3 and 4), promotable now after objection 1; (ii) sources as data (step 2), its own short proposal with options
(computed rank, explicit priority, both); (iii) bulk without a server: catalogue, trust, transport, mounted
archives, after step 1's measurements and the host's answer; (iv) the desktop app; (v) iOS, when the port starts.

**3. Blocking (for the catalogue part). "A user adds a catalogue" has no trust model, and derived data rides on it.**
Evidence. The proposal says a user-added catalogue is "trust the user gives in words". Unstated: whether it must
be signed and by whose key (in the QR, first use); what it may override (can a club's catalogue for `rainier`
supply cells for `mont-blanc`, or replace the project's cells of the same layer with a higher version number);
whether a catalogue carries a sequence or expiry (without one a mirror can serve an old signed catalogue for ever);
how the project's own key is rotated or revoked when the key shipped inside old APKs is lost or leaked ("kept as
the release key is" covers keeping, not losing). Then: "Routing graph partitions and search indexes ... fetched
when a source offers them with matching ids". Matching ids prove what the graph claims to be built from, not that
it is honest. A third party's graph decides where a person is sent in the backcountry, and its vector tiles are
parsed by native code. Lastly a data flow: every mirror and friend's desktop sees which cells a phone asks for;
ADR 0060 required consent before a server kept the shapes of a user's maps, and ADR 0031 has new data flows
flagged, not guessed.
Resolve. In the split proposal: every catalogue signed, the key pinned on adding and shown; a catalogue's reach
limited to archives it lists and never ahead of the project's for the same layer without the user choosing it per
want; a sequence number and a signed-on date, older refused; a rotation rule (a second pinned key, or a
cross-signed successor) and the sentence a phone shows when its key is retired; derived holdings accepted only
from the project's key or the user's own paired desktop, otherwise built on the device; the consent sentence for
"this server sees which areas you download"; a debug route that lists catalogues, keys and the last refusal.

**4. Serious. A mounted archive and the loose tree in one ledger make three records of what is present.**
Evidence. ADR 0060: "`TileIndex` stays the record of what is present; a ledger ... holds only cell facts ...
rebuilt on mismatch". A mounted archive's presence is its own PMTiles directory. The proposal has the ledger record
"its cells as held with their ids". Computing ids for a 30 GB archive means reading 30 GB on a phone unless a
listing came with it; a rebuild on mismatch repeats that. A file replaced or removed outside the app leaves the
ledger saying held. A cell present in both places makes "removing frees 80 MB" wrong. Bytes in an archive outside
every want are still read by `Holdings` (ADR 0066 reads all that is held) yet appear in no row, against ADR 0075's
rule and its prediction that the budget equals the sum of the rows within 1 MB.
Resolve. One rule in the text: presence is always read from the store that has the bytes (`TileIndex` or the
archive's directory); the ledger caches per archive (file hash, size) a coverage mask and, only when a signed
listing is at hand, ids; never authoritative, dropped when the file's hash changes. Say which copy is read when
both hold a cell, how adds and frees count shared cells, and that an archive's surplus is in its row's size. Or
take the smaller path: an archive stays a pack that a want can be satisfied by (coverage computed at read time, as
`Holdings` does today) and is not in the ledger at all.

**5. Serious. Derived holdings keyed by cell ids, under automatic weekly refresh, with the churn unmeasured.**
Evidence. The owner chose refresh "automatically in the background" (ADR 0060). The public planet is rebuilt
weekly. A graph partition or search index "keyed by the ids of the cells they were built from" is invalid when any
one of its cells changes. ADR 0060 made listings wait on "the changed-tile share between two planet runs"; no such
measurement is recorded. If a rebuild reorders features, most ids change every week and every graph and index on
the phone is rebuilt weekly, on battery, for whole states; ADR 0073's A graph per area builds only "where the heap
estimate fits". Also ADR 0073 names the A graph `<area>-graph.idx`, "rebuilt on the area's fingerprint"; with "no
cell belongs to a want" there is no area to fingerprint.
Resolve. Add to step 1: the share of z14 cells whose decoded content differs between two consecutive public runs
over the state around `rainier` (two cuts, one diff). State the rule for derived data: usable while stale, rebuilt
at most once per refresh of a want and only for partitions whose cells changed, and what a route says meanwhile.
Say what replaces the area fingerprint (the partition's cell set).

**6. Serious. The supersede list removes ADR 0060's Transfer paragraph, which the peer route needs, and loosens
two accepted rules by silence.**
Evidence. A peer phone holds loose tiles; it cannot answer range requests into an archive, so the peer path is ADR
0060's T2 (`GET /cells/...?have=<id>`), which the proposal supersedes while listing "a peer on the LAN" first.
ADR 0060 also has "no background refresh from the public instance", and ADR 0074 "finishing a part never starts
the next"; the proposal's "WorkManager ... for the automatic refresh" and "the public tile instance (per tile
within its terms, packed into cells locally; ADR 0074's parts)" restate neither. And "tried in the order the
catalogue gives", peer first, can fetch a peer's older build where a mirror has a newer one; with several
catalogues each defining current, a cell can flip between two ids.
Resolve. Keep T1 and T2 as the peer and instance transports and add the range transport beside them. Restate the
two rules in the fetcher's contract (a source entry carries `background: false`, `userStartedOnly: true`,
`maxTilesPerDownload`). One total order of builds per layer (schema, then build date); a cell is never replaced by
an older build; the order of sources is a cost order among those offering the newest build wanted.

**7. Serious. "The rally point is a file" hides a job that must run every week with the signing key.**
Evidence. To verify a range-cut cell from a mirror the phone needs the signed listing. For the measured planet
(276 million addressed tiles) that is on the order of 4 million cells and about 70 MB of 16-byte ids per weekly
run (an estimate from the header's counts), produced by reading all 87.6 GB, then signed. The listing's format, how
a phone reads only its region's part and how that part is verified are not specified. `CLAUDE.md` keeps the
release key out of the repository and in the owner's hands; a weekly signature needs it in a scheduled job or
needs the owner weekly. Without a current listing the phone either trusts the mirror or refuses.
Resolve. Specify the listing (sorted by cell key, range-readable, a hash tree or per-block hashes in the signed
catalogue). Name who runs the weekly job, on what machine, with which key (a catalogue key separate from the
release key, delegated by it), and what the phone does when the listing is older than the archive. Count it under
Moving parts. If the answer is "the owner's desktop, weekly", say so; that is the single point the design says it
has none of.

**8. Serious. The footprint becomes a gate, and for an ongoing source it fails closed with no lift.**
Evidence. "A window asks only the sources whose footprint touches it." Today `LidarSource` asks the provider's
index live, per one-degree cell, so a survey published last month is used with no release. With footprints
"shipped as resources", a survey newer than the shipped mask is never asked; nothing tells the user and only a new
footprint file lifts it. The proposal's own `lifecycle: ongoing` field names the sources this hurts.
Resolve. A footprint gates only `fixed` sources. For `ongoing` ones it is the planner's estimate and the offline
fallback, while the live index stays the truth when there is a network; the footprint's date is in the registry
entry and in `GET /holdings`; a devtool flag and a debug route bypass the gate.

**9. Serious. iOS: the cell is the wrong transfer unit, and two of the three iOS claims are unverified.**
Evidence. A state at z14 is tens of thousands of tiles, about a thousand z14 cells and more with the shallower
zooms (an estimate), so "one task per cell" is thousands of background tasks per state, the pattern the proposal's
own prior art says is penalised. The saving fact is not in the proposal: an aligned 8 by 8 block is one contiguous
run of Hilbert ids, so a cell is one byte range in a clustered archive, and so is any aligned block of cells; the
transfer unit can be a large aligned block (a z8 or z9 footprint) while the ledger unit stays the cell. `Range` on
a background download task is not documented either way. A continued processing task can be ended abruptly and is
cancelled by a swipe in the app switcher. No iOS code exists.
Resolve. Separate the ledger unit from the transfer unit in the text (aligned blocks, with a size target such as
16 to 64 MB a request). Move the iOS driver to its own decision when the port starts; keep in this one only the
constraint that `shared` plans requests as whole byte ranges with resumable results. Keep the per-cell-files
fallback line.

**10. Serious. Android: building has no named background vehicle, and the transfer job's stops are not designed.**
Evidence. The owner's list has "background work with notifications". The proposal names a vehicle for iOS building
and none for Android: a user-initiated data transfer job is for transfers; contours, graph partitions and packing
tiles into cells are not one. The six-hour `dataSync` limit already applies (target 35). The verified stops above
(thermal, "longer than necessary", Task Manager Stop that prevents rescheduling) have no sentence on the want's
row. Automatic refresh starts from the background, where ADR 0046 found the foreground refused.
Resolve. Name the vehicle for building on Android (inside the transfer job only while it is fetching, otherwise
expedited work with a time budget per partition, resumable). Add to step 7 the row's sentences for each stop
reason and a debug route that reports the last stop reason; keep ADR 0046's resume chain as the floor below 14 and
for refresh.

**11. Serious. The desktop app is a new product and changes the reach of the licence rule.**
Evidence. `CLAUDE.md`: LGPL "only in build-side tooling modules (`tilebuild`), never in `shared`, `devtool`, or
app modules". A desktop app that "is also the builder (Planetiler with our profile ...)" distributes `tilebuild`'s
dependencies to end users inside an app. The toolkit, the packaging, the update channel, and whether it is
`devtool serve` with a tray or a new module are all open. "Serves ... to anyone the user gives the address" makes
a home machine a public file server; ADR 0025 principle 6 has tokens and encryption for peers.
Resolve. Its own proposal. Until then the desktop holder is `devtool serve` plus a `catalogue` command, which
exists as a JVM tool and is agent-drivable today. The licence question goes to the owner as a multiple-choice
question (the builder as a separate download; the rule widened to a desktop builder; no builder in the app).

**12. Serious. No predictions; B's exit cost and moving parts are not what they would be.**
Evidence. The accepted ADRs each end in dated predictions the trigger scan reads; the proposal has none to carry
into its ADR. "Exit cost: the want records map back to areas one to one ... no data conversion" is not true after
step 3 migrates packs and areas into wants (flags, per-layer depth and archive-satisfied wants have no area form),
and a catalogue format with a key shipped in released APKs cannot be left: old phones read it for as long as they
run. "Moving parts: the ledger, the catalogue file and key, a mirror list, optionally one bucket" omits the weekly
listing and signing job, three transfer drivers, the footprint builder and its 3.8 GB input, the desktop app and
key rotation.
Resolve. Rewrite both lines. Add predictions that can fail, for example: by the merge of step 3, removing one of
two overlapping wants on the sweep's emulator fetches zero bytes and frees exactly the bytes outside the other;
by the merge of the range transport, the state around `rainier` at z14 is cut in under N requests and M minutes on
a phone (N and M from step 1); by 2027-06-01 a phone that never saw a desktop holds that state with no more than
one tap; within two releases of step 2, no golden changed outside the places the task report listed.

**13. Serious. The phone-only bulk route rests on three unmet conditions, and the measurement comes after the
decision.**
Evidence. It needs the host's yes (unanswered), acceptable range latency on a zero-egress bucket (the host's own
README calls it "terrible"; I saw 0.5 to 1.5 s a cold range from a desktop, which is workable in bulk but is one
sample), and the weekly listing (objection 7). "What would change this recommendation" sends each failure back to
option A's bulk story, which is the owner's actual complaint (dozens of taps for a state). So for the user the
proposal exists for, B may change nothing, and the ADR would be accepted before that is known.
Resolve. Run step 1 before promoting the bulk part, and add to it: latency and requests for the cut from a phone
on mobile data; the Class B requests one state costs the bucket's owner. Until then promote only the want model.

**14. Minor. Named regions as polygons inherit a vertex budget that does not fit them.** ADR 0041 simplifies to
about 2,000 vertices "over all rings" and widens the buffer by the tolerance; a country of many islands or a long
fjord coast then gets a tolerance of many kilometres and pulls in a strip of its neighbours. The proposal already
has the better form for footprints: a z10 row mask. Resolve: a named region is a shipped cell mask (built by the
same devtool command from the boundary data), the polygon is only its outline for drawing. This also answers the
owner's "regions that are not polygons" directly.

**15. Minor. Two map schemas "of the same want" make a patchwork the normal state.** "Public schema, richer from
peers", per cell, never mixed inside a tile, means trails and difficulty marks start and stop on cell edges
wherever a peer happened to offer outdoors cells. Resolve: a want's map layer is upgraded for the whole want (or
a whole connected part), shown as one change with its size; `Holdings` keeps the per-tile rule for what is drawn.

**16. Minor. The pre-merged terrain archive is further away than "a candidate entry".** WebP at 512 px needs a
decoder (`commonMain` is pure Kotlin; a lossless WebP decoder is real work, or a platform decoder behind an
interface, per platform); no datum is stated; 151 sources must be credited per tile shown, six of them under terms
not yet read. Resolve: move item 5 of "Sources as data" out of the decision into an idea file with these four
facts.

**17. Minor. The computed rank needs zoom and effective resolution, and the correction is misnamed.**
`LidarSource.useful` already drops lidar above a 20 m output cell; a nominal `resolutionM` does not say when a
product is a resampling of a coarser one. The escape (`priority`) is the right one; say that the rank is per output
cell size. Call the seam correction what it is (a perimeter bias feathered out), cite Delta Surface Fill as its
relative, and keep the condition that it is built only if step 1's measurement shows a step.

**18. Minor. Three statements to correct.** "ADR 0060's listing id" is defined there per instance, for staleness
against that instance; the proposal turns it into a global identity (objection 1). "Wants are the only thing the
Offline maps list shows" against ADR 0075's built-in overview row, which has no want unless the app holds one;
say so. The Constraints quote of the terms omits the sentence that matters most to this design, "each started by
the user".

## Hidden coupling: what this decision would quietly decide

- The hash's domain (objection 1) fixes, for ever, what a peer, a mirror and a listing must compute; it is the
  one line here that cannot be migrated once other people's mirrors exist.
- A signed catalogue makes the project a certificate authority with a rotation problem (objection 3) and a weekly
  duty (objection 7).
- Keying graphs and indexes by cell ids couples the routing roadmap (ADR 0049's partitions, ADR 0073's layers) to
  a third party's weekly build cadence (objection 5).
- Making archives ledger members commits to P3-like accounting that ADR 0060 deferred behind two triggers ("a bug
  fixed twice, once per store, in two consecutive waves, or pack updates the larger share of traffic"); the
  proposal does not say either fired.
- A desktop builder in an app decides the LGPL question (objection 11).

## Refusals and their lifts

| Mechanism that refuses or fails closed | Who lifts it, from where, during a session | Does the message say so |
|---|---|---|
| A catalogue whose signature fails | Not stated. For the project's key only a new app release could; for a user-added one, undefined. | No message specified. **Objection 3.** |
| A cell whose hash differs from the listing | "A dead mirror is skipped"; a lying or stale mirror is not covered; no retry, report or route named. | No. **Objections 3 and 7.** |
| The public archive "usable only on a yes" | The host's answer, then a catalogue entry (data, no release needed: good, but not written down). | Not applicable to users; say in the ADR who edits the entry. |
| A source's footprint does not touch the window | Only a newer footprint file; nobody in a session. | No. **Objection 8.** |
| The public instance's cap and its parts | The user's tap per part (ADR 0074); the host's written leave for more. | Yes (ADR 0074's sentences). Stands. |
| The daily amount for automatic refresh | The user: Update now, or the setting (ADR 0060). | Yes. Stands. |
| The transfer job stopped by the system, or by Stop in the Task Manager | The system retries some stops; after a Task Manager Stop only the user reopening the app. | Not designed. **Objection 10.** |
| iOS: the public tile route "runs only while the app is open" | The user keeping the app open. | No sentence specified; needs one on the row. |
| An archive larger than its want: "kept whole" or copied out | The user "at that moment"; what happens with no space for the copy is not said. | Partly ("kept whole, 30 GB"). |
| A graph that does not fit the heap (derived holdings built on the device) | ADR 0073's retry, "Try again", and the debug force route. | Yes (ADR 0073). Stands. |
| "Goldens may change only where the computed order differs" | The task's verifier; process, not a runtime gate. | Not applicable. |

## The strongest case against B, and the best alternative

B is sold as "ADR 0060 and ADR 0066 carried to their end". Its first half is that. Its second half is a new
direction: ADR 0060 kept archives and loose tiles as "two stores ... with one protocol" and deferred their union;
B unites them in the ledger, adds a certificate scheme and a third transport, and removes the transport peers
use. The benefit claimed for that half, "a mirror, a peer, a desktop and a public archive are the same thing to
the code", does not hold: they differ in bytes (measured), in schema, in build, and in what they can serve (ranges
against framed cells). The phone-only user's gain depends on a third party's answer and a weekly job nobody has
agreed to run. Meanwhile ADR 0060's step 3 has waited three weeks and is the precondition for all of it.

The best alternative is B's model with A's bulk until measured, in this order: (1) cells with S1 as ADR 0060
already orders; (2) the want record over that ledger, with the union, the difference, adds and frees, and the
editor as the one entrance, which delivers the owner's sentence ("overlapping polygons don't need to duplicate")
for everything held as tiles; (3) an archive remains a pack that satisfies a want where its directory covers it,
joined at read time by `Holdings` as today, listed as the want's row; (4) step 1's measurements and the host's
answer; (5) only then a proposal for the catalogue, its trust and the range transport, with options (TLS plus a
hash and no signature; a pinned key per catalogue; a project root). Sources as data proceeds in parallel as its
own small decision. Nothing in (1) to (3) is thrown away if (5) lands as B describes, and if (5) fails the project
has still got the one list and the difference-only edit.

## Pre-mortem

It is 2036 and the regret is the catalogue. The want model worked and nobody remembers it was ever three objects.
But the id was defined in a hurry as a hash of stored bytes; the first volunteer mirrors repacked the planet with
a different compressor, their cells never matched the listing, and phones fetched every state twice until a second
id scheme was added beside the first; both are still computed. The weekly listing was signed with a key that sat
in a scheduled job, the job's host changed hands, and the key shipped in three years of APKs could be neither
rotated nor revoked, so old phones accepted a catalogue the project no longer controlled while new phones refused
the mirrors old phones used. A club's catalogue, added by QR at a trailhead, offered routing graphs "with matching
ids" that were simply out of date, and a route went over a bridge that had been removed. The line that should
have caught all three is in B: "identified by the hash of its tile hashes (ADR 0060's listing id), so its identity
does not depend on how it arrived", with the catalogue bullet's "which is trust the user gives in words" beside
it. Each states as settled the thing that most needed a specification, a test vector and a critic of its own.

## Recommendation

Revise and split. Accept now, as its own ADR, the want record over ADR 0060's ledger with the single entrance
(the first two bullets of B and build steps 3 and 4), after objection 1's corrections to what the id is and
objection 12's predictions; I am confident in that part (about 85%), because it is the owner's model, it is what
ADR 0060 and ADR 0066 were built towards, and its exit really is cheap while archives stay packs. Take sources as
data as a second, small proposal with objection 8's change (about 75% that the computed rank survives contact with
the goldens with a `priority` escape). Do not accept the catalogue, the range transport, mounted archives in the
ledger, the desktop app or the iOS driver yet: run step 1 first with the three additions (changed cells between
two runs, range latency and request cost from a phone, the listing's size), wait for the host's answer, and bring
them back as one proposal for bulk without a server with real options for trust. On the evidence gathered here the
range cut itself is feasible (the archive exists, is clustered, and a cell is one byte range), so I expect that
proposal to succeed in some form (about 60%); what I do not expect to survive is the claim that every source is
the same thing to the code. Residual risks even after the split: the changed-cell share may make per-cell refresh
no better than whole-archive updates; the union over many wants on the owner's real holdings is unmeasured; and
the public host may say no, leaving the phone-only user where ADR 0074 left them.
