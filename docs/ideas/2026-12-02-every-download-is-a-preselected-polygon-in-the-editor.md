---
date: 2026-12-02
kind: feature
related: [2026-11-22-edit-and-resize-a-downloaded-area-and-download-this-area-opens-the-polygon-editor.md, 2026-11-01-pack-builder-draws-a-polygon-on-the-site.md]
---

# One download path: every area is a preselected polygon refined in the editor, including areas the map itself names

The owner, 2026-12-02: "'download this area' and 'select an area for download' should work the same. All downloads are just preselected polygons that send you to the polygon map editor for refinement, and all downloads use the same final format ... This would let us select areas by the map itself, like searching for a national park or an airport which are areas on the map and downloading those from the starting polygons the map has."

Wanted: "Download this area", "Draw an area" and a search result (a park or an airport, as the map's own area polygon) all open the same polygon editor with a starting polygon, and all produce one final format. The related idea covers the editor entry for "Download this area"; this adds the map's own areas as starting polygons and the single format.

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaPicker.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDraw.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDownload.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/search/` (a result carrying a polygon).
