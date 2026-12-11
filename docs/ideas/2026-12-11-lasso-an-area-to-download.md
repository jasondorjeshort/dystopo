---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md, 2026-12-07-draw-a-line-freehand-with-the-pen.md]
---

# Lasso an offline area with the pen

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

Drawing a closed loop with the pen (or a finger in draw mode) chooses an offline area by its shape instead of a box: a valley, a ridge line's corridor, a park's outline. The loop is simplified and covered by the cells the area picker already plans (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaPicker.kt`), so the download and its size estimate are unchanged underneath; shares the stroke simplifier of the freehand-line idea.

Question: should the pen's lasso choose a download area, given that a polygon area and its editor already exist (ADR 0041, `AreaPicker.kt`)? What is new is only the freehand loop as the way to draw the polygon, and it reuses the freehand-line idea's stroke simplifier, which is not built. Recommendation: build it as the polygon editor's third way in, a pass after the freehand line, because the picker, the cell plan and the size estimate do not change; until then the polygon editor serves.
Options: (a) a pass after the freehand line ships; (b) `Waits: at rest`; (c) not wanted, the polygon editor is enough.
Answer:
