---
date: 2026-12-28
kind: bug
---

# Zoomed out, an opened map file loses its wilderness lines and glacier once the online tile arrives

Seen in T585's `first-run` frames and again on `main` (the debug APK of 2026-12-28): a file of the Rainier map is opened and drawn at z8.9
with its wilderness boundaries, the glacier's ground and the park's name. 14 to 31 seconds later the public tile fetched behind it lands; the
boundaries and the park's name go, summits come, and the chip changes from "on this phone" to "viewed earlier". On 2026-12-23
(`out/sweep-20261223-w60-size1`) the file stayed drawn.

Cause, read in the code: at z8 and z9 the file's box cuts its tiles, and there T600's rule (ADR 0089 item 5 as amended) draws the next
copy's whole tile plus what it lacks. `EdgeTile.make` (`shared/.../mvt/EdgeTile.kt`) adds missing classes only in the layers `LINES` names,
`transportation` and `waterway`; `park` and `landcover` stay the public tile's.

To settle: the public tile names the same grounds by other classes (`national_park`, `wilderness_preserve`), so adding by class would draw
some twice; it needs a mapping of classes and a look at polygons, or the file's tile kept wherever its box covers the view.
A test cannot read this from `viewCopies` (`GET /online`): `ViewCopies.answering` reads `held.at`, not `held.drawn`, so a joined tile never
names the file; it has to read the served tile's classes.
