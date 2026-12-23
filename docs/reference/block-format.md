---
verified: 2026-12-23
source: observed
---

# The block file and the trunk file

How saved maps lie on the phone (ADR 0089 item 4, T570). The code is `shared/.../areas/BlockFile.kt` (both files and their
names) and `androidApp/.../blocks/BlockStore.kt` (where they lie, how they are written and read). Phones keep these files for
years: **any change of the bytes below raises the version**, and an app must go on reading every version it once wrote.
`BlockFileTest.theBytesAreTheDocumentedOnes` holds one file byte for byte.

Numbers are big-endian and unsigned. Checksums are CRC-32C (Castagnoli). Times are epoch milliseconds.

## The folder

`no_backup/blocks/` in the app's storage: not a cache, so neither Android nor a budget clears it, and never in a backup or a
move to another phone.

| Path | Holds |
|---|---|
| `osm/<set>/`, `dem/<set>/` | The blocks and trunk tiles of one delivery, and its trunk file |
| `staging/osm/<set>/`, `staging/dem/<set>/` | Blocks a stopped download left unfinished: the same format, not counted as held |
| `aside/` | Files whose bytes are not what was written, kept for a look, never read. Named by their old path, `/` as `_` |

`<set>` is the first 8 bytes, in hex, of the SHA-256 of the dataset record (below) that all its files carry.

- A block: `<z>-<x>-<y>_<depth>_<rank>_<fetched at>.dyb1`. The depth is the deepest zoom it is complete to, `n` for none.
- A trunk file: `trunk_<rank>_<fetched at>.dyt1`.
- The digits that end the name are the format version. A greater one is left alone and reported.
- `<name>.<n>.tmp` is a write that has not finished; one found at a start is deleted.

What is held is read from the names, and one file a folder is opened for what the folder shares. No other index exists. The
header is the truth: a file whose header disagrees with its name or folder is set aside.

A write: temporary name, sync, rename, sync of the folder, and only then the files it replaces are deleted. A kill between the
last two leaves both copies, each whole; the pick takes the newer. A new version of a block has another name, so a file is
only ever replaced by one with the same facts.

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
| 22 | 2 | Bytes of an index entry: 40 in a block, 48 in a trunk file |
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

## The dataset record

A JSON object in UTF-8, the same bytes in every file of a set. A reader keeps the keys it does not know when it rewrites a file.

| Key | Value |
|---|---|
| `dataset` | The dataset's key: a server's identity or address, the public host, an imported file's content hash. Required |
| `origin` | `source`, `file` or `peer`. Required |
| `version` | The source's name for its version |
| `dataMs` | The date of the data |
| `owner` | The area an imported file or a peer's delivery was saved as |
| `record` | An object with the dataset's own facts: `credits`, `licence`, `profile`, `name` |

## The trunk file

One a dataset: every tile an unpacked archive holds outside the blocks (z0 to z10 of a map, z0 to z12 and past z15 of
elevation), with the archive's header and metadata as they were. Header, dataset record, tiles, index, page table.

- An index entry is 48 bytes: the tile's PMTiles id (8 bytes), then the 40 bytes above. Entries are in the order of the ids.
- The last two ids stand for no tile: 2^63 - 2 is the archive's header, 2^63 - 1 its metadata, each stored as a tile is.
- The page table has 12 bytes for every 256 entries: the first id (8) and the checksum of those entries (4). It is read when
  the file is opened, a page of the index when a tile is looked up.
- The header is written last, over zeros, so a file whose writing stopped has none.

## Caps

Each is checked before anything is allocated for it, and every offset and length against the length of the file.

| What | Cap |
|---|---|
| A tile, an archive's metadata | 16 MiB |
| The dataset record | 64 KiB |
| Entries of a block | 341, and exactly the count of some level |
| Entries of a trunk file | 4,194,304 |
| Files open at once | 32 |

## What goes wrong, and what happens

| Found | Then |
|---|---|
| A wrong checksum, a short file, a field out of range, a header that is not its name's | The file goes to `aside/`; the block is not held, so it is wanted again. One bad tile costs its whole block |
| A greater format version, in the name or the header | Left where it is, reported in `newer`, not held |
| An error of the disk, or an interrupted read | That read answers nothing; the file stays and is opened again next time |
| Any other file in the folders | Left alone, counted in `foreign` |

## Why it is laid out so

- **Big-endian**, as the cell ledger is.
- **The pick's facts are in the name** (depth, rank, age) and the rest in the folder: 60,000 blocks can be compared from a
  listing. The cost is that a changed fact is a new name, so a replacement is two steps (rename, delete) and not one.
- **An index of fixed entries at their tile's place**, not a packed one: 3.4 kB for a map block of about 850 kB.
- **The index in front in a block, behind in a trunk file**: a block is made in memory and read with one read of its head; a
  trunk file can hold hundreds of thousands of tiles and is written as a stream.
- **A 16-byte hash**, the width the cell ledger reserved for the same purpose.

`GET /blocks` reports what is held; `POST /blocks/fixture` writes made-up blocks to measure with (KDoc of `BlockRoutes.kt`).
