---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md, 2026-12-07-draw-a-line-freehand-with-the-pen.md]
---

# Erase a stretch of a drawn line with the pen

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked. Moonshot.

A drag with the pen's button held (or the eraser end where a pen has one) erases the part of a freehand line it crosses and rejoins the two ends with a straight leg, so one bad stretch is redrawn without undoing the whole stroke; follows the freehand-line idea and edits the same numbered points in `RouteSession` (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/routing/RouteSession.kt`).

Question: is erasing a stretch of a freehand line wanted at all, and when? It edits the numbered points of the freehand line, which is not built (`2026-12-07-draw-a-line-freehand-with-the-pen.md` has a Plan, `RouteSession.kt` has no stylus code), so it cannot start first. Recommendation: rest it until the freehand line ships and you have drawn with it, because the first pass already gives one undo of the whole stroke and the survey found weak editing the common complaint; then a Plan with real strokes in hand.
Options: (a) rest until freehand ships; (b) `Waits: at rest`; (c) not wanted, delete it.
Answer:
