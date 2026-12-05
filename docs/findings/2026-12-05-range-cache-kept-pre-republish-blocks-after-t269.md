---
date: 2026-12-05
status: resolved
area: shared / elevation sources, the range-block cache
promoted_to: docs/reference/code-layout.md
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
- **T455, the answer (2026-12-05):** the legacy rule did fire; its deletes failed. A unit test of the pre-T455 code
  with only the delete made swappable (`RangeCacheValidationTest`'s fixture: a legacy cell holding the header block
  and tile 0, backdated, the file republished, every `.bin` delete failing) gives exactly the finding's state: the
  new validator (`"b"`) beside the old `0-65536.bin` and tile block, tile 1 failing with `DataFormatException:
  incorrect header check` (the deflate twin of the LZW error), and the next process reading the old tile 0 value
  (1.0, not 101). The path: `drop` set only an in-memory `purgeBefore`; the reopened file's header read skipped the
  leftover, fetched the new header, and `RangeCell.store`'s race path (the write refused because the name was taken)
  returned the leftover as "the winner's bytes", so the old offsets came back and tile 1 was fetched at an old offset
  from the new file and stored full length; at exit the mark was gone and the leftovers matched a current validator.
  What held the files open on the second PC was not seen; one way needs no other process: T455's own `check` run (a
  loaded PC) saw the background check's legacy drop meet a block a foreground read in the same process held open, and
  one delete fail (`cellsRefused` 1 in the stale-cell test). Another process on the shared cache, an indexer or a
  scanner are the others.
- The fix (`RemoteTiff.kt`): a drop whose deletes fail writes `refused.json`; blocks older than it are never read, a
  leftover is never "the winner", the refusal survives the process and lifts when the last leftover is deleted; a
  block not of the length asked for (bar the file's end by a known length) is not kept, and one on disk is deleted on
  sight. `RangeValidation.json()` adds `legacyDrops`, `deleteFailures`, `cellsRefused`, `blocksRefused`. The length
  check alone would not have caught this block (full length); the refusal does.

## Next

Other cells on either PC may still hold leftovers from a drop before T455 (no `refused.json` marks them): a sweep of
the caches by the legacy rule would list them, or delete a cell by hand when a decode error names it.
