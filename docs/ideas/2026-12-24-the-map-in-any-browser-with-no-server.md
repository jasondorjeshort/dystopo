---
date: 2026-12-24
kind: feature
related: [2026-12-18-an-iphone-app-that-mirrors-the-android-one.md]
---

# The map in any browser, with no server and no install

Source: coordinator (claude-opus-5-6), the owner asked for a brainstorm; offered and accepted by the owner; not sanity-checked. Moonshot.

Open a link and see the map: hillshade, contours and trails made in the page from the public sources, as the phone makes
them with no server set. Today's web page (`tools/demo/index.html`) needs `devtool serve` or `tools/demo-server.py`
behind it. The core was kept ready for another platform (`commonMain` in `shared` has no `java.*` imports), but
`shared/build.gradle.kts` builds it for the JVM and Android only. The work is a browser target, the parts of
`jvmCommonMain` written again for it (the elevation readers' file cache, threads and unpacking), and a page.

The US only at first. A page may read another site's files only when that site allows it. Checked on 2026-12-24: the
USGS elevation files and OpenFreeMap allow it; the Copernicus bucket, the elevation for the rest of the world, does not.

Outranks `2026-12-18-an-iphone-app-that-mirrors-the-android-one.md`: it takes the same core to a new platform, reaches
an iPhone's browser too, and needs no Mac.

## Open

- How much a first view downloads, and what the page may keep between visits.

Waits: at rest — "Yeah, do that please. Interesting ideas." (the owner, 2026-12-24)
