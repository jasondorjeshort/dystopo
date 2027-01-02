# 0089. One kind of map download: areas over one store of blocks, archives as a way to deliver them

Date: 2026-12-22
Status: accepted (the technical decision after the critic's three looks; the owner chose "One kind only" and approved the
flows that go, 2026-12-22; what users see is built as written in alpha and adjusted afterwards, ADR 0031)

Record: proposal `../proposals/0089-one-kind-of-map-download.md` (options, prior art, measurements, the fate of each
file, the wave steps) and `../proposals/0089-critic-review.md` (31 objections: 3 blocking, 16 serious, 12
minor; all accepted, some with a change). Supersedes in part: ADR 0079 items 4 and 5, its "Pack behind the want" rule, and
the shape of item 2's cell; ADR 0060's cell (C2), its P1 to P3, S2's listing per cell and T2's route; ADR 0074's fixed cut into
parts (its one tap a download stands); ADR 0066's order (its one lookup stands). What stands: wants as the stored
record, whole squares, "Deepest needs to win", the refresh settings, held-back failures, the store outside the cache.

## Context

The owner: "I would like to lock in and get to the final map-tiles design"; "Maps are basically streamed overlays on top
of each other, informing how overlapping works"; "Lets look at this with a fresh eye as though we were designing it from
scratch." In the code at 73c5b994: the store cannot say which schema a tile has; map, elevation, routing and search each
have their own precedence, so one route read two copies of a road network (11,344 m against 7,465 m); five features read
packs only; an area downloaded over a pack has holes; one file per tile runs a small data partition out of inodes at
400,000 tiles. A clean-sheet design made without the proposal, and two studies of documented methods, agreed on the
model. A file per block wrote 500 squares in 6.4 s against 198 s for a file per tile and 12.2 s for SQLite (emulator).

## Decision

**1. Area.** The only thing the user has and the only stored intent: a shape, a depth per layer, a name, a reason (T444c's
want record). An imported file becomes an area of its bounds.

**2. Dataset and source.** A dataset is `(source, layer, schema)`; the version is a field of a block. A server's map is
one dataset whatever each tile's schema (the server mixes them at the edge of its packs, so two datasets would leave an
edge block complete in neither); the block marks the schema per tile. A file of unknown origin is a dataset named by its content hash. The source is one setting of the
phone; a server is known by an identity it announces, an older one by its address. A stored tile without a
mark is public from the public host and unknown from anywhere else.

**3. Block.** Map: a z11 tile with its z12 to z14. Elevation: a z13 tile with its z14 and z15. Shallower tiles are the
trunk: single files, wanted and picked per tile. From an area's cover with a one-tile margin, wanted is: every z11 square
reached, to the map depth; every z13 square reached, to the elevation depth, and all sixteen z13 tiles of each z11 square
that has the map (all four z12 tiles where elevation stops at z12); every ancestor up to z8. An area shallower than a
root is trunk only. Several areas: the deepest wins per square.
Amended 2026-12-25 (T573a, the coordinator after the critic): every map ancestor up to z8 is wanted, and every elevation ancestor
up to the source's lowest elevation zoom (z6 from a server, z8 from the public one); elevation held at z6 and z7 stays wanted
whatever the source is now. Without them shade and relief are gone offline at map zooms 5 and 6 and contours at 7 and 8;
they cost 2 to 8 tiles for a 5 km circle.
Amended 2026-12-26 (T573a, the coordinator): the margin is one z15 tile for every detail and both layers, and each zoom's squares are those
over the cover with that margin, so Less is always a part of Medium and Medium of Full; a tile at each detail's own depth
made Less the larger download, and contours, shade and cliff ticks look no further past the ground they draw. The roads form keeps none.

**4. Block file.** One immutable, versioned file: a header (dataset, root, levels, depth, version, fetched-at), an index with,
per tile, offset, length, CRC32C, the server's content hash and a mark "the source has none", then the tiles. The header also
names the origin (source, file, peer), the data date and the dataset's record (credits, licence, profile). A clipped tile
of a file is kept and marked. A map's z15, where a file has it, is a level of its block. What else a file
holds outside the blocks (z0 to z10, heights above z15) lies in one trunk file of its dataset, with the file's header and
metadata as they were. Temporary name, sync, rename, sync of the folder. Files are the truth of what is held and presence is read from their names; the ledger
(failures, last checked) is rebuilt from them. Browsed tiles stay loose under the cache budget. A block arriving is held in
memory; on a stop its tiles go to a staging folder no budget evicts.

**5. The pick.** One dataset per block and layer, read by the map, water, names, routing and search alike: (1) complete to
the wanted depth, by tiles held, never by an outline; (2) the deeper; (3) the outdoors schema (every tile of the deepest level
held marked so), then public or mixed, then unknown (for elevation, ADR 0079 item 9's rank); (4) the newer data; (5) the dataset's key. What the pick lacks at a
zoom is drawn from another held copy's tile of that zoom (staging included), a browsed one, online, the pick's ancestor, the overview, so "More detail from online"
keeps working. Search reads browsed tiles last (the owner, 2026-12-02, T439); routing never does.
Amended 2026-12-24 (T600), for the map view alone: in a block the box of a clipped copy cuts, the tiles it holds whole are drawn by steps 2 to 4
as if the block were complete; its edge tile is the next copy's whole tile plus what that one lacks (layers, classes of path and stream; at z12 and z13 also stretches of path and track).
Routing, search, Met and deletes keep the block's pick. A cut and join at the box line was weighed and left: only old maps and imported files are clipped.

**6. The reconciler** compares wanted with held and repeats; no job keeps a list of tiles.
- *Met:* the picked block is complete to the wanted depth and, by steps 2 and 3, at least as good as the source would give.
  What came from the current source, marked or not, is as good as it gives until it is known to give better (a listing, or
  a newer version fetched); so an upgrade fetches nothing again. A refresh that brings a lower rank is not committed, and
  "worse at version V" is noted so that it is not asked again before V changes.
- *Refreshed:* the source's data is newer, the block is not protected, and the source's block would be at least as good by steps 2
  and 3. Where it would be worse the ground keeps its age, and the row shows it with "Update from <the source>".
- *Newer* means a later data date, announced by a server or carried by the public host's build name; versions of two
  sources are never compared; without a date, fetched-at under ADR 0060's ages (30 days map, 365 elevation).
  Amended 2026-12-31 (T626a, the coordinator; the owner's idea of 2026-12-29): the public host's build name is kept with each saved block and
  shown as the map data's age, but a later build alone is never "newer": most of its tiles are the same bytes, and asking costs the free host a
  request each. For the public map fetched-at and the 30 days decide; a server's announced data date still counts as before.
- *Protected:* blocks and trunk files from any archive unpacked on the phone (an imported file, a pack), from a peer where the source has no such dataset, or of a pack still mounted, for as long
  as their own area holds them; when that area goes and another still wants the ground, they become ordinary and the
  confirmation says so.
- "Update from ..." names what is lost, fetches first, and releases the old blocks as each new one is committed.
Amended 2026-12-26 (T573a), as built:
- Complete and deeper come before the schema: a deeper public block does replace a shallower outdoors one; at equal depth it never does. A source's own
  block held deeper than wanted is asked for to that depth. An older copy counts by the levels wanted alone.
- A copy at another version name without a date is older at once. A block's staged tiles of an older version go when a newer saved one has every tile.
- Only the source's own refusal counts toward "held back", not a lost network. The stop of a whole area at three runs counts both layers' tiles together.
- A raise lets nothing go; a change that raises one layer and lowers the other lets go of what it drops. The names a lowering lets go of may include
  edge blocks that were never held. A save that failed half-written may still end as the act at the next start.
- The overview above the trunk that an older app stored is kept and renewed, never asked for and never missed.
- An area over the public source's cap is fetched tap by tap; a trip's corridor, a roads row and a raise of detail over it are refused.
- A cancel holds until a tap, for an Update too; a new area over the budget stays on the list and starts once the budget is raised.
- Amended 2026-12-29 (T619): what a pass adds is reckoned from the size of the area's own tiles once it holds enough of them, and the ground beyond may
  be steeper. So the budget is looked at while a download runs too, by the bytes that came: used up, the pass ends and keeps what came.
  It goes past the budget by what comes in a second and by the blocks under way, which are still saved; an area that this leaves whole is finished.
- Amended 2027-01-01 (T625; the owner, 2026-12-29: "A."): what is stale by fetched-at alone, with no version or date that says the source has newer data, is
  renewed by an Update's tap, or by a tap on an area that lacked nothing, and by the refresh as before. A Save in Edit shape, a new area and their Continue bring
  what is lacking alone: an area may hold old and new map data side by side until its Update. What the source names a newer version of still comes with any tap.
- What is drawn from elevation (contours, shade, cliff sides) is stored under the names of the tiles it was made from: a tile's checksum in a block, its
  size as a loose tile. A loose tile that moves into a block with the same bytes so changes its name once, and what lies over it is made once more at its
  first ask after the move. The other way, a checksum for each loose tile, would read all of them at every look.

**7. Deleting.** Only what a recorded release names, or a copy that lost the pick to a committed block and is not
protected. Acts that release: Remove, a smaller shape, less detail, "Update from ...", Remove on Storage (exactly the blocks
the confirmation counted); a trip's end, an expired read ahead, a dropped view's names. A release is written down with the
area list's generation before any delete, and each block is checked against the current list just before it goes. A
commit is checked the same way: what no area wants at that moment is dropped (not what a file brings, item 8). Less detail rewrites the block without its
lower levels. What is held, unwanted and unreleased stays, is read, and is listed on Storage: "Maps no saved area uses: N GB.
Remove". An unreadable area list stops downloads and deletes; T444c's screen offers to restore.
Amended 2026-12-26 (T573c, the coordinator): what the app reads ahead of a navigation and a sky view's peak names are viewed tiles, not areas of
the reconciler, so neither is a release here. The next 3 km of a line need some tens of tiles; as whole blocks they would be hundreds, mostly on
mobile data. They ask only for what no block or loose tile holds, and stay under the cache budget. A trip's corridor stays an area.

**8. Deliveries.** Tile requests, an archive built by the user's server (read by ranges), a server's ready-made archive, an
imported file, a peer: each ends in the one call that commits a block. The planner chooses; the user never sees which.
An archive's clipped edge tiles never count as complete. An archive is
deleted only when every tile it addresses is accounted for in the store, counted again at a later start of the app than the one
that unpacked it. A file's area is recorded first and wants exactly what its dataset holds, so it never fetches. What a file brought is dropped by no commit
and no refresh, only by the user's Remove or "Update from ...".

**9. Order and the cap.** The trunk of new areas, then blocks from the open view outward, then refreshes (T443i's tiers,
oldest checked first). A tap on the public host grants at most 3,000 tiles and 50 MB, stored and spent; the row reads
"60% saved. Continue (about 3 more taps)". A tile the source has not is recorded; three failed runs hold a block back (Retry).

**10. What changed.** For tiles it already holds (never fetching or rendering to answer) a server lists one hash per wanted block, and per tile where a block differs, over decoded content in a
stable order without the builder's ids; the phone fetches the differing tiles and rewrites the block. For
the rest it answers "unknown, version V", and the block refreshes whole.
*Amended 2026-12-29 (T583b):* a block unknown under another version is not fetched whole but by its tiles: those the server knows and that are equal stay, for
an offline map's edge blocks are mostly this (10 of 12 for a park). Unknown under the version it was stored with, it is kept.

**11. Routing and search.** One routing piece per map block, keyed by the content of the picked tiles (the hashes of its map
tiles and z13 heights, not the dataset's name, so a phone and a server with equal tiles have one key) and the builder's version,
no neighbour: a piece is built from its own tiles alone (`partition()`), and pieces join at load (T577): within 2 m where the two
ends lie within 1 m, share a way of one class and name, or are both cut at the border itself; within 3 m where one road's two cut
ends agree in level, class and name; and between pieces read at different zooms (T578d), whose tiles draw a road apart and leave out
names, within 15 m where two cut ends on the shared border are plainly one road: level, class and the way cars go agree, and the name
where both have one (a trail's two names count as one up to 5 m apart: z12 names it by its hiking route), each is the other's nearest,
and neither has another within twice the distance. Known limits, both at z11, whose tiles have few names and no bridges: a road of two
carriageways may join the wrong one where only one of them has an end on the other side, and a bridge cut on the border the road of its
class under it. Nothing of the join is in a piece's file. Built during the
download, nearest first, and on use; rebuilt on use at most once a day or after a tapped Update; the old piece answers
meanwhile, and discs where there is none. A route asks for the pieces its search met and lacked, a drive over the major roads
on the maps of both its ends, first what gives it a way, then what it runs over, then the likeliest others while they make it cheaper (T578d; since T578e, before these, those that the best way over blocks still to be built would run over). A server's piece carries the same key. A route reaches its end or says where
it stops. Search keeps T460's shards over the pick.

**12. What the user sees.** One entrance: the polygon editor, opened on the view, a search result, a country or "around
here", holding shape and detail with one live line of what it downloads and frees. One list with one kind of row. Gone, with
the owner's "Those are all fine": the separate Detail sheet, "Use on this phone", "With routing and place search" against
"Map only", pack rows and their Update, the primary pack. No new setting.

**13. Build order, one wave** (the owner, 2026-12-22: "If it's more work to split it up I don't like that"; it is: a stand-in for
the routing pieces, rules for packs beside blocks, a second plan and close), with an alpha inside it. Before that alpha: the pure core, the schema in the key, the pick and all
readers over today's stores, the block store, today's area tiles into blocks together with the reconciler (one merge),
routing pieces and search shards over the pick, the server's pieces, the editor and list. The rest: the server's hashes, the unpacker's callers, the packs' migration, pack
code removed. Packs are unpacked no earlier than the release after the one that
brings the block store; every block is compared with the
archive before it is deleted; the shim that reads an archive has no end date.

**Deferred, with triggers.** Bulk reads of the public planet file: the host's yes (ADR 0079, part 3). Overlay shortcuts per
piece: a long route over its budget on the phone. A second level of block: a source deeper than z14 or z15.

## Consequences

- Easier: one answer to "which copy"; overlap paid once; a reshape costs its difference; a new delivery changes no
  reader; no fault in "wanted" can delete a map.
- Harder: our own file format to keep; ground under a protected file is paid twice; after step 14 going back to
  mounted archives means writing their readers again.
- Costs: about 4.9 s a routing piece on the emulator, so a state is over an hour and a half without a server's pieces; an older app
  version shows the areas as not downloaded; without a server nothing refreshes except by taps.
- Rejected: finishing ADR 0079 with mounted packs (two stores, a rule per reader); archives as hidden segments (space
  does not come back); a square per zoom (more than doubles a small download); exact tiles (partial routing pieces);
  SQLite (slower writes and deletes; the fallback if a phone's reads fail); reference counts; a pick per tile.
- Would supersede this: the phone prediction below failing (SQLite), or a source that is not a tile pyramid.

Predictions (the trigger scan reads these).
- Prediction, check at the block alpha's sweep: removing one of two overlapping areas fetches nothing and frees exactly the
  blocks outside the other, in bytes; a kill refetches at most the blocks in flight, a stop nothing.
- Prediction, check at the block alpha's sweep: a 5 km circle at Full takes under 75% of the bytes the release before took.
- Prediction, check at the block alpha's sweep: the bike route of the 2026-12-21 finding is 7,465 m within 1% with the wide pack
  on and with it off.
- Prediction, check by 2027-02-28 on the owner's phone: a held z14 view shows its last tile within 0.2 s of the time the
  release before took. If not, SQLite is measured on that phone.
  **Held, 2026-12-28:** from the app's first frame to the last scattered change of the map 0.60 s in the release before (0.55, 0.60, 0.62)
  and 0.49 s in v0.1.61-alpha (0.43, 0.49, 0.49), with several thousand blocks on the phone; read off the owner's screen recordings by
  frame differences. The views after were other places than before; the same place was opened only while the tiles still moved into
  blocks: 0.49, 0.93 and 1.67 s. SQLite is not measured.
- Prediction, check two releases after packs are unpacked: no report of a map that vanished without a tap.
