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

Question: should the app ever take a region's elevation from this archive, a new outside source and a new data flow, instead of rendering it from each provider's files as now?
1. Not before the map tiles' host says yes to bulk reads of its planet file (recommended). A region needs both halves, and
   the map half is the one capped by taps: about 36 for a US state by the letter's count, and that letter has not been sent
   (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`). Until then this saves no taps and still costs a decoder,
   an unknown datum and 151 credits. ADR 0079 left the archive out, and ADR 0089 defers bulk map reads to that same yes.
2. Measure it now, no app code: a devtool cut of `rainier` and one forested public area, compared with our own render for
   height offset, seams, bytes and requests, plus the unread licences; then a proposal and a critic, or a no.
3. No: elevation stays with the providers' own files and the user's server, and this idea is deleted.
Answer:
