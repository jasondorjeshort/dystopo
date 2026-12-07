---
date: 2026-12-02
kind: feature
related: [2026-11-22-edit-and-resize-a-downloaded-area-and-download-this-area-opens-the-polygon-editor.md, 2026-11-01-pack-builder-draws-a-polygon-on-the-site.md]
---

# One download path: every area is a preselected polygon refined in the editor, including areas the map itself names

The owner, 2026-12-02: "'download this area' and 'select an area for download' should work the same. All downloads are just preselected polygons that send you to the polygon map editor for refinement, and all downloads use the same final format ... This would let us select areas by the map itself, like searching for a national park or an airport which are areas on the map and downloading those from the starting polygons the map has."

Wanted: "Download this area", "Draw an area" and a search result (a park or an airport, as the map's own area polygon) all open the same polygon editor with a starting polygon, and all produce one final format. The related idea covers the editor entry for "Download this area"; this adds the map's own areas as starting polygons and the single format.

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaPicker.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDraw.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDownload.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/search/` (a result carrying a polygon).

Question: what is left of this once the board's editor tasks land? Already covered: T445 makes "Download this area" open
the editor and removes `Mode.Region`; T445c makes "Keep offline around here" open it with a circle; T447b opens named
regions (countries, states) in it as starting polygons; T444c, T444d and ADR 0079 give every download one final form, the
want. Not covered: a search result (a park, an airport) as a starting polygon: the map's tiles carry park polygons without
names and a label point per park (`tilebuild/PROFILE.md`), and airports as points, so a named area polygon needs a source
(OSM boundaries or a built list), which is a data flow. (a) fold the covered part into T445, T445c and T447b and keep this
file for the search-polygon part only, to be decided after T447b lands (recommended: no work is lost and the open part
waits for the editor to exist); (b) a proposal now for named-area polygons from search (source, size, licence); (c) not
now, left at rest.

Answer:
