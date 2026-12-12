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

Waits: at rest. The owner, 2026-12-11: "as recommended: leave at rest".
