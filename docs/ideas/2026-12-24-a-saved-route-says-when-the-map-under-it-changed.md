---
date: 2026-12-24
kind: feature
related: [2026-10-29-trail-conditions-phone-to-phone.md]
---

# A saved route says when the map under it changed

Source: coordinator (claude-opus-5-6), the owner asked for a brainstorm; offered and accepted by the owner; not sanity-checked.

A saved route is a frozen line (ADR 0040). When a refreshed map moves a trail or closes it, the route keeps the old line
and nothing says so. ADR 0089 item 11 gives a cheap way to notice: every z11 block's routing piece has a key made from
the tiles it was built from (`shared/.../routing/PieceKey.kt`), and equal keys promise the same ways. Keep with a saved
route the keys of the blocks it crosses. After a refresh, a route with a changed key is planned again on the phone, in
its own mode through its own via points, and compared with the saved line. When they differ the route says so, "The map
changed under this route: 300 m near <place>", and offers to show both, use the new line or keep the old one.

The saved line never changes by itself. A changed key only says which routes to plan again, since any edit to the
block's tiles or heights changes it; the comparison decides whether there is anything to show. A route with no mode (a
followed track, another app's GPX file) or a straight line has nothing to plan again and is left out.

Outranks `2026-10-29-trail-conditions-phone-to-phone.md`: both warn that a trail is not as the route has it, and this
one needs no other person.

## Open

- After T578a, which puts the phone's routes on these pieces.
- How far apart two lines must be to count; `TrailDivergence.kt` uses 25 m over 100 m.
- When the planning runs: in the background only as ADR 0071 allows.

Use: 2026-12-24, coordinator (claude-opus-5-6): the same changed key could also offer a shorter way when a refreshed map adds a trail beside the saved route (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/trips/Trips.kt`); that needs a new plan to compare, which the Plan below avoids, so it is a later pass with its own threshold.

Plan: one Opus-class pass after T578a and T578b. (1) `shared`, a pure check beside `TrailDivergence.kt`: a saved route's `TRAIL` legs
against the network now, giving the stretches over 25 m from any way for 100 m or more, or on a way now closed to the leg's mode. This
decides whether to speak, not a difference from a new plan, which also moves with the pace fit, Busy roads and the router's weights.
(2) App: the crossed blocks' keys are kept in a file on this phone, never synced. A changed key only queues the check (an app update that
raises `GraphTileFile.VERSION` changes every key); a block with no piece leaves the route unchecked. It runs on screen, after a refresh or
when the route is opened (ADR 0071). (3) The trip card says "The map changed under this route: 300 m near <place>", with "Show both" (a new
plan on an unsaved copy), "Use the new line" (`Trips.replan`) and "Keep the old one" (remembered for that stretch). (4) A debug route that
lists and runs it; a devtool command for a GPX route against a graph. Verify: unit tests (moved, removed, closed, a new shortcut only,
another pace fit); on the emulator a synthetic changed block near `rainier`, the stored route unchanged until "Use the new line".
Out of scope: routes on the server, a notification, warnings while navigating.
