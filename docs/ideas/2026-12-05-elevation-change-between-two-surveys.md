---
date: 2026-12-05
kind: feature
related: [2026-11-22-a-downloaded-map-must-never-make-the-view-worse-than-online.md]
---

# Where a source has two surveys of one place, show what changed between them

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm (an experiment run outside this tree, three offers from one commit); offered and accepted by the owner; not sanity-checked. Moonshot.

Some registered sources hold more than one edition of the same ground: swissALTI3D's STAC lists several survey years
where a tile was re-flown (`SwissAltiSource` today keeps only the newest, PLANNING 2026-10-10, T56), and 3DEP lidar
projects overlap where an area was flown twice. A difference of the two bare-earth models, on one `MercatorWindow`
grid and with both in EGM2008, shows glacier thinning, rockfall scars, landslides and moved river beds: a map of what
the mountains did between the two dates. A devtool command first (`compare` already differences two sources), an
overlay later. Before building: reading two editions doubles the fetch for that area, so each source's terms and
courteous-use limits are read first (`.claude/rules/dependencies-and-sources.md`), and the edition dates come from the
registry, not from memory.

Plan: one Opus-class devtool pass on one public area (the owner, 2026-12-11, as recommended): a `compare` mode that differences two editions of the same source on one `MercatorWindow` grid in EGM2008, PNG and JSON out, a few tiles only, the area chosen where editions are known to exist after reading the registry and the terms (`SwissAltiSource` discards older editions today). No overlay, no app change.
