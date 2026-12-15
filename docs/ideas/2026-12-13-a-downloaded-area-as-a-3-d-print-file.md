---
date: 2026-12-13
kind: feature
related: [2026-10-31-offline-three-d-terrain-view.md]
---

# A downloaded area as a file for a 3-D printer

Source: coordinator (claude-fable-5-2), the owner asked; offered and accepted by the owner; not sanity-checked. Moonshot.

The elevation model of an area can be written as a solid (a base, the terrain on top, a chosen vertical
exaggeration and size) in a format a 3-D printer's software reads. The idea: a devtool command first, beside
`devtool/src/main/kotlin/io/github/jasondorjeshort/dystopo/devtool/PrintCommand.kt` (which prints a paper sheet),
then a Share action on a downloaded area. Later: the route or a track raised as a ridge on the surface, and the
map drawn as a texture for a colour printer.

Why carry it: small next to the offline three-dimensional view (which waits), it needs no new data, and a model
of a range on a desk is a thing people would show.

## Open
- The format (binary STL is the simplest; 3MF carries colour), the mesh size limit, and the decimation.
- The size of the base and the model for common printers; tiles of a large area that fit together.
- Where the file is written on the phone and how its size is told beforehand.

Plan: one pass (Opus-class), the devtool half only; binary STL (the simplest format every slicer reads; colour and
3MF later). (1) A pure `shared/.../print3d/TerrainSolid.kt`: the area's elevation through `MercatorWindow` (EGM2008,
`NaN` filled from neighbours) decimated to a grid that keeps the mesh under a triangle cap (default 1M), a flat base
of a given thickness, walls and floor so the solid is closed, x and y in millimetres for a given longest side, z with a
vertical exaggeration; and a binary STL writer. (2) A `print3d` command beside `PrintCommand.kt`
(`--area`, `--size-mm 150`, `--exaggeration 1.5`, `--base-mm 3`, `--max-triangles`) writing `out/<area>-print3d.stl`,
a JSON line (triangles, bytes, grid, the height range in mm) and a shaded PNG of the decimated grid. Verify: a unit test
that the mesh is watertight (each edge shared by exactly two triangles, normals outward) on a synthetic cone; the
command on `rainier` and `bonneville`, the PNGs viewed, sizes in the report; command line in
`docs/reference/devtool-commands.md`. Out of scope: the phone's Share action, tiles of a large area, a route raised on
the surface, colour; the pass cuts the file down to those and leaves it without a block.
