---
date: 2026-10-30
kind: feature
related: [2026-10-29-printable-map-sheet.md]
---

# A paper backup: the route sheet with turn-back times and a QR code of the plan

T167's `devtool print` draws a map sheet; T163's `nav/TurnAround.kt` computes the turn-back time
for a route and a deadline. Put them on one page: the route drawn on the sheet, a table of the
turn-back time at each junction or waypoint for the chosen deadline and pace, and a QR code
carrying the route's GPX (or the `dystopo:id` of the saved trip and its sync bundle) so a
companion's phone loads the same plan with no signal. The phone's own sheet is the printable-sheet
idea's Plan; this is the content that makes the sheet worth printing before a hike. Open: how much
GPX fits a scannable code (a simplified line, or the trip id with the plan fetched over the LAN
share).

2026-12-11: merged from 2026-11-01-print-from-the-site-as-the-paper-backup-flow.md (the coordinator's moonshot at the close of wave 25, recorded at the owner's invitation, "moonshots welcome"): the site delivery of this sheet. The printed map sheet exists on the phone, in devtool and in the page's Print box (`tools/demo/index.html`, `docs/reference/live-server.md`; T167); a browser on a desk is where printing is natural and the phone is where it is awkward, so the sheet becomes the site's headline second flow after the map: a route (planned on the site or opened from a link), the turn-back times above, a UTM grid, A4 or Letter by region, one click to a PDF at a true scale. At triage 2026-11-02: `/print` lives in devtool (`PrintRoutes.kt`, PDFBox and the devtool renderer), so the Print box shows on `devtool serve --live` only and the home site answers 404; it takes a point, `area=` or `bbox=`, paper by region, `scale=` and `grid=utm`, but no route and no start time; the phone's sheet and devtool's share `PageLayout` and `SheetGrid`, not pixels. Open there: the turn-back times need the route and a start time, and the site has no clock of the hiker's pace unless the trip carries it; whether the site's and the phone's sheets come from one renderer and stay pixel-identical. Its recommendation (a proposal with a critic, since PDFBox, Apache-2.0, becomes a dependency the public server leans on and the renderer move is the first time the standalone server draws anything): pass 1 moves `/print` to serverlib and the Print box appears on the site; the route on the sheet and the turn-back times come with this file.
2026-11-11, the owner, on that file's Question (is print the site's headline second flow, worth moving the sheet renderer and PDFBox into the server): "Answer: as recommended (owner, 2026-11-11: \"use recommendations\" for every older open Question)."

Question: the QR code's payload is a format other phones read, which under CLAUDE.md › Decisions goes through a proposal and
a critic. Should the turn-back table go ahead now, with the code after that proposal? Recommendation: yes, split. Ready now as
one devtool and server pass: `devtool print --gpx <route> --turn-back --deadline sunset|civil|<ISO> --margin-min 30` runs T163's
`TurnAround` along the route (as `devtool nav --turn-around` does) and puts a table in the sheet's margin: each junction
or waypoint, its distance, and the turn-back clock time for the deadline and pace. The margin layout is
`SheetComposer` in `devtool/.../PrintCommand.kt`, page maths in `render/PageLayout.kt`, golden in `goldens/print/`;
`GET /print` (`PrintRoutes.kt`) takes the same options.
The proposal then chooses the payload: a `dystopo:` deep link with an encoded, simplified line (`DeepLink.kt` exists; a QR code
holds about 2.9 kB in binary), GPX text that any app reads, or a trip id fetched over the share. It also chooses a QR encoder:
written in-house, or a permissive library in devtool. The phone's sheet stays the printable-sheet idea's Plan.
Answer: as recommended (owner, 2026-11-11: "use recommendations" for every older open Question).
