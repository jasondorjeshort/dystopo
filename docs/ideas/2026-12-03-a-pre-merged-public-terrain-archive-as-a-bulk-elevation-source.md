---
date: 2026-12-03
kind: feature
---

# A pre-merged public terrain archive as a bulk elevation source

From proposal 0079 (`docs/design/proposals/0079-one-model-for-map-data-wants-a-cell-store-and-sources-as-data.md`,
part 3) and its critic: Mapterhorn publishes merged terrain as clustered archives (a planet file to z12, regional
files to z17, a mirror list), so a region's elevation could be cut by byte ranges instead of being rendered on the
phone from each provider's files.

What stands in the way, as read on 2026-12-03 and not sanity-checked against the code:
- Its tiles are WebP at 512 px: `commonMain` is pure Kotlin, so a lossless WebP decoder is real work, or a platform
  decoder behind an interface per platform.
- No vertical datum is stated; ours is EGM2008 throughout.
- 151 sources must be credited per tile shown (its coverage archive carries the source per polygon); some of their
  terms have not been read.
- Its seams are blurred in output pixels, ours feathered in metres of the coarser source; which looks better at a
  forested edge is unmeasured.

Question: take the terrain archive as a source, and how far? Nothing on the board covers it (the rework list is about
wants and the cell store, not a new elevation source), and a new source needs its `sources.json` entry
(`shared/src/commonMain/resources/sources.json`) with licence and attribution first, so it is yours. (a) leave at rest
(recommended: four open problems, a WebP decoder in pure Kotlin, no stated datum, 151 sources to credit with terms unread
and unmeasured seam quality, against elevation that is already served from the registered sources; revisit when a region
the registry cannot serve is wanted); (b) one read-only survey agent first (the terms of the archive and of its listed
sources, the datum, one tile decoded and differenced against our result at `rainier` with `compare`), a finding, then
decide; (c) a proposal now as proposal 0079's part 3 follow-up.

Answer: as recommended: leave at rest (the owner, 2026-12-11).
