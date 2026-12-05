---
date: 2026-12-05
status: open
area: shared / elevation sources, the range-block cache
---

# A range-cache cell kept its pre-republish blocks after T269, and a new block decoded as garbage

## Question

Wave 54's closing sweep on the second PC (`out/sweep-20261204-w54`, main 329672e2) failed `tour` on one render,
`grand-canyon-z12`, with `IllegalArgumentException: LZW stream doesn't start with a clear code`. Why, given that
T269 (finding `2026-11-10-range-cache-keeps-blocks-across-a-republish.md`) was meant to drop a cell whose source
changed?

## What was tried

A read-only look at the cell's files in the second PC's main checkout cache (`cache/3dep13/n37w113/`, the public
Grand Canyon area), then a counted rerun `-Only tour` after deleting that one cell folder (the owner's word).

## Result

- The cell held `0-65536.bin` (the header, written 2026-10-25), two blocks from 2026-10-26, and one block written
  during the sweep (`100418973-479214.bin`, full length, first bytes not an LZW clear code), plus a
  `validator.json` also written during the sweep: Last-Modified 2026-10-28, a new length.
- So the header and offsets were from before USGS republished the file on 2026-10-28, and the new block was read
  at an old offset from the new file: the same failure as the 2026-11-10 finding.
- `CachedRangeSource.download` → `RangeCell.store` → `SourceFiles.write` (`shared/.../sources/elevation/RemoteTiff.kt`,
  about lines 81-100 and 283-286) stores the body with no decode or length check. T269's guards are the
  validator and If-Match (`RangeCell.observe`, `check`).
- Not explained: T269's legacy rule (about lines 347 and 372; a Last-Modified newer than the oldest block drops the
  cell) should have dropped this cell when the validator was first written, yet the October blocks were still there.
  A Windows delete that failed quietly, or a race, are both possible; neither was seen.
- After deleting the folder the rerun `-Only tour` (`out/sweep-20261204-w54-rerunA`) rendered 66 of 66.

## Next

A task: reproduce with a cell whose blocks predate a fresh validator (a unit test over `RangeCell` with a fake
clock and a failing delete), make the legacy drop observable (log the drop and its failure), and decide whether
`store` should check a block's length against the request. Other cells on either PC may predate their
Last-Modified as well; a sweep of the cache by the same rule would list them.
