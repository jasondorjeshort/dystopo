---
date: 2026-11-28
kind: feature
related: [2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md, 2026-11-22-every-value-that-can-dash-or-dim-gets-a-question-mark-and-a-reason.md]
---

# A key for the map

Source: coordinator (claude-fable-5-2), a wave close; offered and accepted by the owner; not sanity-checked.

The owner, 2026-11-28, accepting it: "Key needs to be fit into the UI somehow, possibly another popup."

Since wave 49 a long press on any dot, marker or dashed line says what it is ("Track start", "Water", "Gap in the
track", "Rejoin point"); the names come from one table, `androidApp/.../app/tracking/MapMarks.kt`, which a test
holds against the layers the map draws. To learn what a mark is, a user must still press each one.

The idea: a key that lists every kind of mark and line in the current view with its drawing and its name, read
from the same table and from what is on screen now (`GET /map/marks` already lists the layers present), so it
never names something the map does not show and cannot drift from the long-press names. Tapping a row could
flash the marks of that kind.

Lever: answers "what is this dashed line" for the whole view at once; reuses a table that is already tested.

## Open

- Where it opens from, the owner's point: a pop-up from the status chip's card, from the map options, or from the
  long-press card ("What else is on this map?").
- Whether the base map's own symbols (trails by kind, contour intervals, land cover) belong in it, or only the
  marks the app draws.

Plan: one implementer (Opus-class), built and shown (ADR 0031), after the coordinator's read-only survey (ADR 0039,
the `brief` skill's `benchmark.md`): where established topo apps open a map key from, and whether it lists what is
in view or everything. This pass is the app's own marks; the base map's symbols are the follow-up the report names
(they come from the style, not from the table). (1) A pop-up sheet, "Map key" (the owner: "possibly another popup"),
that lists each mark of `androidApp/.../app/tracking/MapMarks.kt` whose layer is in the live style and has a feature
in the view, in the table's order: a swatch drawn from the mark's own colour and shape (a dot, a marker, a dashed
line), its name as the long-press card writes it, and the mark's help "?" where it has one. It is read from the same
table, so it cannot name what the map does not show. An empty view says so in one line. (2) Where it opens: the
long-press card gains a line "What else is on this map?", and one more entry where the survey puts it (the status
chip's card if the survey splits). (3) Agent-testable: `GET /map/marks` gains `key` (the rows as the sheet shows
them, each with `inView`), `POST /map/key?open=1|0` opens and closes it; a `MapMarksTest` case that every mark not
ruled elsewhere has a swatch; an a11y screen `map-key` with a track, a waypoint and a route drawn at Rainier; the
sweep's frame named for `-First`. The report carries the strings and the frames. Out of scope: flashing a kind's
marks on a row's tap, the base map's symbols, the web viewer.
