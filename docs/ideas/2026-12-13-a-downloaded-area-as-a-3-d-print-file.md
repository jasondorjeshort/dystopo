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
