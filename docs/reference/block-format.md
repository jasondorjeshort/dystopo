---
verified: 2026-12-23
source: observed
---

# The block file and the trunk file

How saved maps lie on the phone (ADR 0089 item 4, T570). The code is `shared/.../areas/BlockFile.kt` (both files and their
names) and `androidApp/.../blocks/BlockStore.kt` (where they lie, how they are written and read). Phones keep these files for
years: an app must go on reading every version it once wrote, and what may be added without a new version is under
[What a later version may add](#what-a-later-version-may-add). `BlockFileTest` holds one file of each kind byte for byte.

Numbers are big-endian and unsigned. Checksums are CRC-32C (Castagnoli). Times are epoch milliseconds.

## The folder

`no_backup/blocks/` in the app's storage: not a cache, so neither Android nor a budget clears it, and never in a backup or a
move to another phone.

| Path | Holds |
|---|---|
| `osm/<set>/`, `dem/<set>/` | The blocks and trunk tiles of one delivery, and its trunk file |
| `staging/osm/<set>/`, `staging/dem/<set>/` | Blocks a stopped download left unfinished, or the move of loose tiles (T572b) short of a tile: the same format, not counted as held |
| `aside/` | Files whose head or index is not what was written, kept for a look, never read. Named by their old path, `/` as `_` |

`<set>` is the first 8 bytes, in hex, of the SHA-256 of the dataset record (below) that all its files carry.

- A block: `<z>-<x>-<y>_<depth>_<rank>_<fetched at>.dyb1`. The depth is the deepest zoom it is complete to, `n` for none.
- A trunk file: `trunk_<rank>_<fetched at>.dyt1`.
- The digits that end the name are the format version. A greater one is left alone and reported.
- `<name>.<n>.tmp` is a write that has not finished, `<name>.<n>.index.tmp` a trunk file's index until its tiles are written;
  one found at a start is deleted.

What is held is read from the names, and one file a folder is opened for what the folder shares. No other index exists. The
header is the truth: a file whose header disagrees with its name or folder is set aside.

A write: temporary name, sync, rename, sync of the folder, and only then the files it replaces are deleted, and that folder is
synced too. When the folder cannot be synced, the replaced files stay. A kill between the last two leaves both copies, each
whole; the pick takes the newer. No file is written over: a commit's fetched-at is at least one past the newest held of the
same block and set, whatever the clock says, and a name that is taken is stepped past the same way.

## The header, 64 bytes, both files

| At | Bytes | Field |
|---|---|---|
| 0 | 4 | `DYBK` |
| 4 | 4 | Format version, 1. These 8 bytes stay where they are in every version |
| 8 | 1 | Kind: 1 block, 2 trunk file |
| 9 | 1 | Layer: 1 map, 2 elevation |
| 10 | 1 | z of the block's root (0 in a trunk file) |
| 11 | 1 | Depth: the deepest zoom it is complete to, 255 for none (always 255 in a trunk file) |
| 12 | 4 | x of the root (0 in a trunk file) |
| 16 | 4 | y of the root (0 in a trunk file) |
| 20 | 2 | Rank, step 3 of the pick, higher is better |
| 22 | 2 | Bytes of an index entry: 40 in a block, 48 in a trunk file. A reader steps by it and takes more, to 256 |
| 24 | 8 | Fetched at |
| 32 | 8 | Length of the file |
| 40 | 4 | Index entries |
| 44 | 4 | Bytes of the dataset record |
| 48 | 8 | Where the index starts |
| 56 | 4 | 0 |
| 60 | 4 | Checksum of bytes 0 to 59 and then, in a block, the index and the dataset record; in a trunk file, the dataset record and the page table |

## The block file

Header, index, dataset record, tiles. One read of 8 kB has the whole head of a block of 85 tiles.

A block is a root tile with every tile under it: the map from z11 to z14 (85 tiles), or to z15 where an imported file has it
(341); the elevation from z13 to z15 (21). A trunk tile fetched on its own is a block of one. The index has an entry for every
tile of every level down to the deepest that holds one: the root, then each level row by row from the north-west (1, 5, 21, 85
or 341 entries). An entry's place says which tile it is.

| At | Bytes | Field of an entry |
|---|---|---|
| 0 | 8 | Where the tile's bytes start in the file |
| 8 | 4 | Their length (an empty tile has 0) |
| 12 | 4 | Their checksum |
| 16 | 1 | 0 not here, 1 here, 2 the source has none (offset, length and checksum are 0) |
| 17 | 1 | Bit 0: clipped at an archive's edge. Kept and drawn, never counted as held |
| 18 | 1 | Schema: 0 unknown, 1 public, 2 mixed, 3 outdoors |
| 19 | 1 | Type, PMTiles' codes: 0 unknown, 1 MVT, 2 PNG, 3 JPEG, 4 WebP, 5 AVIF |
| 20 | 1 | Compression, PMTiles' codes: 0 unknown, 1 none, 2 gzip, 3 brotli, 4 zstd |
| 21 | 1 | Who made the content hash: 0 there is none, 1 the server, 2 the phone |
| 22 | 2 | 0 |
| 24 | 16 | The content hash |

Tiles with the same bytes (open water) may share them. A tile counts as held when it is here and not clipped, or when the
source has none; the depth is the deepest zoom to which every tile counts. The checksum covers the bytes as stored; the content
hash is over decoded content, so it survives another compression, and one function makes it on the server and on the phone.

The byte ranges of any two tiles of one file, block or trunk file, are either equal (shared bytes) or disjoint. A file whose
ranges overlap otherwise is damaged and may be set aside, so a later writer must keep to this. Version 1 does not look for
every overlap: it sets a block aside when the whole block is read (less detail, a later stop, a comparison) and its different
ranges add up to more than the file. A read of one tile, and a trunk file, are not checked for it.

## The dataset record

A JSON object in UTF-8, the same bytes in every file of a set. Its keys are written in the order below and those of `record`
sorted, at every level, so the same facts are the same bytes and one set, in whatever order a caller lists them. A reader keeps the keys it does not know when it rewrites a file.

| Key | Value |
|---|---|
| `dataset` | The dataset's key: a server's identity or address, the public host, an imported file's content hash. Required |
| `origin` | `source`, `file` or `peer`. Required. Any other word reads as an origin this app does not know |
| `version` | The source's name for its version |
| `dataMs` | The date of the data |
| `owner` | The area an imported file or a peer's delivery was saved as |
| `record` | An object with the dataset's own facts: `credits`, `licence`, `profile`, `name`; `group` in a server's block (T583b, below) |

**`group`** is what the server's listing said the block's tiles come from when they were fetched: `{"version": "20261220_080001_pt", "dataMs": 1797753601000}`,
the `version` and `dataMs` of its group in `POST /blocks` (`docs/SERVER.md` › What changed), `dataMs` left out where no date is known. It is compared with a later listing
of the same server only, never with the record's own `version`, which is the route's. A block without it (from before T583b, from a server that has no listing or could not name the
version) is refreshed once and has it then. One made of tiles that lay on the phone already has the listed group only where its hash is the listed one, else the group of the block before it. An app that does not know it keeps it unread. So blocks of one route version may lie in several folders,
one a group.

What another phone sends (T586) is the file of one block with `origin` `peer` and `dataset` `phone`, a name for the way only: no key of the sender's
source and no `owner` goes. The receiving phone writes the block anew under its own names: `<its source>/<route>` when the block comes from the source
it has itself, at whatever version, so that the source renews it like its own; else `phone-<8 hex digits>/<route>`, one such name per sending phone.
`origin` stays `peer`. **No reader depends on the name:** after its own copies' names an area asks for `+any/<route>` (`BothStores.any`), every saved
copy of the block, whoever brought it. That name is only asked by; nothing is written under it.

## The trunk file

One a dataset: every tile an unpacked archive holds outside the blocks (z0 to z10 and past z15 of a map, z0 to z12 and past z15
of elevation), with the archive's header and metadata as they were. Header, dataset record, tiles, index, page table.

- An index entry is 48 bytes: the tile's PMTiles id (8 bytes), then the 40 bytes above. Entries are in the order of the ids.
- The last two ids stand for no tile: 2^63 - 2 is the archive's header, 2^63 - 1 its metadata, each stored as a tile is.
- The page table has 12 bytes for every 256 entries: the first id (8) and the checksum of those entries (4). It is read when
  the file is opened, a page of the index when a tile is looked up.
- The ids of a page rise, from the one the table names; a page where they do not is damaged.
- The header is written last, over zeros, so a file whose writing stopped has none.

## Caps

Each is checked before anything is allocated for it, and every offset and length against the length of the file.

| What | Cap |
|---|---|
| A tile, an archive's metadata | 16 MiB |
| The dataset record | 64 KiB |
| Entries of a block | 341, and exactly the count of some level |
| An index entry | 256 bytes |
| Entries of a trunk file | 268,435,456 |
| Files open at once | 32 |

## What goes wrong, and what happens

| Found | Then |
|---|---|
| The head or a block's index: a wrong checksum, a short file, a field out of range, a header that is not its name's | The file goes to `aside/` at the next read or write (not for a question what is held); the block is not held, so it is wanted again |
| One tile's checksum; one page of a trunk file's index, or an offset in it | Only what it covers is unreadable. The file stays and serves the rest |
| The same in a block whose origin is `source` | The block also counts as complete only to above that tile, so it is wanted again and the new one replaces it. Until the app is restarted; then the next read finds it again |
| A greater format version in the name | Left where it is, reported in `newer`, not held |
| A greater format version in the header under a name of this one | Damage of the head: a later version writes both, so this is a flipped byte |
| An error of the disk, or an interrupted read | That read answers nothing; the file stays and is opened again next time |
| Any other file in the folders | Left alone, counted in `foreign` |

## What a later version may add

Without a new version, because the reader of version 1 already copes:

| Added | What version 1 does with it |
|---|---|
| Bytes after the known ones of an index entry, to 256 in all | Steps over them |
| A state of a tile over 2 | Reads it as not here, and does not judge the header's depth by it |
| Bits 1 to 7 of the flags, the 2 bytes at 22, the 4 at 56 of the header | Ignores them |
| A schema, type, compression or hash maker with a new code | Reads it as unknown (a hash of an unknown maker as none) |
| Keys of the dataset record | Keeps them |
| A word for the origin | Protects the copy: no commit deletes it and it is never refreshed over. Remove and "Update from ..." still do |
| An id past every tile's in a trunk file (z30's last) | Passes over it |

Anything else is a new version, in the header and in the file's name together: the first 8 bytes stay where they are.

**What it does not know it does not rewrite.** A file with any of the first four is served, but less detail leaves it whole and
a later stop's tiles are staged beside it. Copying the unknown bytes was the other choice, and a wrong one: a field without a
meaning here may hold an offset or speak of another tile, and would be false in the new file. The dataset record is copied,
since it is about no place in the file.

So a later version must keep the known fields true for a reader that sees nothing else, and give a tile a new state only where
"not here" is an acceptable answer.

## How far the trunk file reaches

Reading: 268 million entries take a page table of 12 MB in memory, and a lookup one page of 12 kB. The planet's elevation from
z0 to z12 is 22 million tiles, a continent's at z16 about 130 million. The cap was 4 million at first, which North America's box
to z12 (4.5 million) passes; it cannot be raised later, since an older app would refuse such files.

Writing: the tiles are a stream, and the index (48 bytes a tile) waits in a second temporary file until they are written
(T584), so the phone holds one page of it and 12 bytes for every 256 tiles. The disk needs room for the index twice for that
while. No byte of the format depends on it.

## An archive unpacked

`shared/.../areas/Unpack.kt` cuts a PMTiles archive, `androidApp/.../blocks/Unpacker.kt` writes it (T584, ADR 0089 items 4
and 8). The archive is only read, and nothing is deleted.

- The dataset is the SHA-256 of the archive, the origin `file`, the owner the area it was saved as (required: a
  file's copy without one is never let go). `record` has `credits`,
  `licence`, `name`, `profile` and `provenance` from the archive's metadata; `dataMs` is the date of its OpenStreetMap data
  where the metadata names one.
- The fetched-at of every file is the archive's own modification time: an old file is not new data, and a resumed unpacking
  ends in the same files.
- The trunk file is written first, always, since it has the archive's header and metadata; then the blocks, along the curve of
  the PMTiles ids.
- The phone keeps 64 MB free, as with a download: what is to come and those 64 MB are asked for before the first byte, and the
  space is looked at again while the trunk file is written and before each block (T587). It is what the app may use
  (`File.usableSpace`), not what `df` tells root. Where it runs short, what is whole stays and a later start goes on. A phone
  without any space cannot even start the app: WorkManager's database fails to open and ends it.
- A tile is clipped when the header's box does not contain it, one wholly outside the box too. A map whose provenance names
  `openfreemap` keeps whole tiles, and so does an elevation file that says so (`wholeTiles`, or our older files' marks; `android-app.md`),
  so there only those outside the box are (T587: else a route would lose its heights along the map's edge).
  A file's name gives only the depth down to which its block has every tile; at a map's edge deeper ones are there in part, and an
  unpacked map answers for them from the block's index, as it did from the archive's directory (`BlockStore.wholeIn`, T587).
- A tile the archive cannot give (cut off, not to be decompressed, over 16 MiB) is not written. Its block is complete only to above it.
- The content hash of every tile is the phone's. So it is in a server's block once a refresh has compared it (T583b); a first download leaves them out, and the first refresh makes them.

**The space** is told from the directory before anything is written: the files' lengths, exact when every tile can be read
(a trunk file that is there is read first and counts only when it is whole; a block counts as there by its name);
with whole clusters of 4 kB and an inode each; and what must be free, which is that or, when more, the trunk file with its index beside it.

**The account** says whether the archive may go. A second store lists the folder anew and opens every file again; the archive's
directory is walked again, and each tile it addresses is asked of that store by its place on the map. Only the newest file of a
block, and the newest trunk file, is asked: tiles found in two files together would be lost when the older one is cleared.

| Case | What the account says |
|---|---|
| A run (one entry, many tiles) | As many tiles as it spans, each looked up and compared; one that is lost is named alone |
| A tile outside the header's box | Counted and compared as any other; the store has it, marked clipped |
| A tile that does not decode, or is cut off | Missing, "does not decode in the archive" or "unreadable in the archive": never complete, so the archive stays. Decoding is undoing the tile's compression; a picture inside is compared by its bytes |
| A dataset half there from before | What is there and equal is stored, the rest is "not in the store". The next run writes the rest and leaves the equal blocks alone |
| A block written twice, neither file whole | What the newest lacks is missing, though the older one has it. The next run writes a whole one |
| A file of the store damaged since | "Unreadable in the store" or "different in the store"; the next run writes that block again beside it |
| Another number of tiles than the header claims | Never complete. A header of 0 does not say |
| A directory that cannot be read | "Directory unreadable", with the first tile it would name: never complete |

**What the area of a file wants** is exactly the units its dataset holds, each to its deepest level (`FileArea`). It is given to
a plan by its owner alone and is not among what is wanted, so nothing is fetched for it. A copy from a file stays for as long as
its area exists, whatever that set says (it may have been made before the block was written), and one that names no area always:
no commit and no release of another area deletes or cuts it. Only "Update from ...", which names the copies, takes it before.

## The area of a file (`area.json`)

A map file the user opens is an area of its own (T585, ADR 0089 items 6 to 8; `androidApp/.../packs/FileAreas.kt`, wired by
`MapFiles.kt`). The user's file is only read. The app's copies lie in `no_backup/imports/<area id>/` with the routing graph that
came along and `area.json`, the one place that knows how far each copy is: JSON, `version` 1, `id`, `name`, `mount`, `box`, zooms,
`dataMs`, `updating`, `removed`, and per file under `archives` its `layer`, `copy`, `display`, `dataset` (SHA-256), `bytes` and
`modified` as they were when it was hashed, the archive's `header`, `attribution`, `first` and `second` account (each with the
hash and the app start it was made in), `gone`, `stays`, `unread`, `need`, `tries`, and, each of them optional, `metadata` (the archive's
JSON where it is under 256 KB, so that a launch opens the map without listing the store), `pieces` (files its blocks take) and `lost`
(how many of those are gone for good). The area's id is made of the hashes, so the
same files are the same area. The note is written twice, `area.json` and then `area.json.spare`: once the copy is gone it alone says
which blocks are the map. One that cannot be read is taken from the other, and both are written again at the start's work. Where
neither can be read (`unreadable`), the row says "This map cannot be read now", its blocks stay until the user removes it, and a
pack's file that is still there is a pack again and becomes another area.

| Step | What is on the phone | Drawn from |
|---|---|---|
| Copied to a temporary name and checked | nothing of it yet; a kill leaves a part or a `new-` folder, deleted at the next start | |
| The folder renamed into place, then the area's record saved | copies, note, record | the copy |
| Unpacked, the area as its owner | copies and blocks | the copy |
| First account complete, its hash noted | the same | the store |
| At a **later start**: the copy hashed again, the same hash; a second account, complete; noted | the same | the store |
| Every folder that names a block, the trunk file or the note synced, up to the store's (`Unpacker.secured`) | the same | the store |
| Copy deleted | blocks and note | the store |

The copy stays, and `stays` says why, when a tile cannot be read (`damaged`), the archive cannot be cut (`refused`), the copy is
not the file that was hashed (`changed`), space is short (`space`: tried again), or a write failed (`failed`: five tries). An area
list that cannot be read whole, or is without the area, deletes and unpacks nothing. A second account that is not complete takes the
first back. The accounts read what the system knows of the folders, which after a failed sync may be more than the disk has: while a
folder cannot be synced the copy stays, and each later start makes the account and syncs again. Length and date are looked at first and the bytes hashed when either differs; before the delete they are always hashed.
One unpacking runs at a time, and no other area waits for it. A removal renames the folder to `new-<id>` before it deletes anything.

**A map pack becomes such an area** (T587, ADR 0089 item 12; `app/blocks/PackMigration.kt`, `FileAreas.adopt`). `copy` is then the
whole path of the pack's file, which is neither moved nor copied, and the area's `name`, `createdAt` and place on the list are the
pack's. At the first screen of a start, after the areas that are there, each pack in turn:

| Step | What is on the phone | Drawn from | A kill there: the next start |
|---|---|---|---|
| Its files hashed, then looked at again with nobody changing packs | the pack | the pack | looks at it again |
| The note in place: the file is no pack any more (`FileAreas.claims`, by path, length and date) | file, note | the file | puts the area on the list |
| The list saved, the area in the place of every record and want of the pack, on if the pack was switched off | file, note, record | the file | unpacks, or goes on with that |
| From here as above: first account, later start, hash and second account, delete | | the store | |

Two areas can be made of one file: neither note of the first could be read at one start, and both could at the next. The file then stays until
each has its second account and its synced folders in the same start, and Remove of one leaves it to the other.
It stays a pack, asked again at each start, while its head cannot be read, a download of it is not over, or it changes meanwhile.
A file that ends before its header says is an area at once and is left as it is (`damaged`). At a start that could not read the
want store whole, or made it again from what else there was, no pack is taken, no file unpacked and none deleted. The routing graph and the
search index beside a pack stay when its file goes, for the pieces and shards made of them, and go with the area. Another file that
came to a pack's place since is a pack of its own: it is never deleted as the area's. The area of the first map the phone got
stays the first map (what that decides: `android-app.md`, Which map serves).

The area's record in the want store is an ordinary one whose `pack` is `<name> (file)`. An app before this one finds no pack of
that name, asks no source for it and shows it as not on the phone. A list that lost the area gets it back from the note at the next start.

"Update from ..." starts the new area first, takes the file's record off the list and notes the new area under `updating`. The
file's blocks are then given up, by owner: those of another area of the same file stay. Each goes as its new one is committed, and the
rest when the new area is listed and whole. When the new area leaves the list before that, or the list is lost, `updating` is cleared and
the file's area recorded again: a copy that is still there is unpacked again, and without one `lost` counts what is gone until the
file is opened again. The same file opened during the update brings its area back beside the new one. A trunk file goes once every tile of it that an area still wants lies in another saved file too.

## Why it is laid out so

- **Big-endian**, as the cell ledger is.
- **The pick's facts are in the name** (depth, rank, age) and the rest in the folder: 60,000 blocks can be compared from a
  listing. The cost is that a changed fact is a new name, so a replacement is two steps (rename, delete) and not one.
- **An index of fixed entries at their tile's place**, not a packed one: 3.4 kB for a map block of about 850 kB.
- **The index in front in a block, behind in a trunk file**: a block is made in memory and read with one read of its head; a
  trunk file can hold hundreds of thousands of tiles and is written as a stream.
- **A 16-byte hash**, the width the cell ledger reserved for the same purpose.

`GET /blocks` reports what is held; `POST /blocks/fixture` writes made-up blocks to measure with; `POST /blocks/unpack` unpacks a
pack's archive into a store of its own and prints the account (KDoc of `BlockRoutes.kt`).
