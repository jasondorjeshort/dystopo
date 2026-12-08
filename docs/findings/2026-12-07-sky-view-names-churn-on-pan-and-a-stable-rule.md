---
date: 2026-12-07
status: open
area: horizon / panorama names
---

# The sky views' names churn on every pan, small move and zoom; one layout per position with a zoom range per name holds them still

## Question

The owner, 2026-12-07: in the Panorama, sliding side to side or a redraw after a slight move makes names
flip on and off; zooming in should add names, never remove them. Idea
`docs/ideas/2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md` (which also asks
for names with the "better view" and about the empty look-down centre). Why does it churn, and what rule
holds still?

## What was tried

One read-only survey agent (Opus 5.5), 2026-12-07, on main at 793f7994 in a scratch worktree (nothing
committed). Sources read: Been, Daiches and Yap 2006 "Dynamic Map Labeling" (IEEE TVCG 12(5)); Been,
Nöllenburg, Poon and Wolff 2010, "Optimizing active ranges for consistent dynamic map labeling"
(CGTA 43(3)); Gemsa, Nöllenburg and Rutter 2011, "Consistent labeling of rotating maps" (WADS); Gemsa,
Haunert and Nöllenburg 2015, multirow boundary labelling for panoramas (ACM TSAS,
doi:10.1145/2794299); Madsen et al. 2016, "Temporal coherence strategies for AR labeling" (IEEE TVCG
22(4)); the MapLibre/Mapbox symbol placement docs (fixed importance order, identity across tiles,
fade). No published selection rule was found for the peak-identification apps.

A scratch replay drove `HorizonLabels.place` through a `LensView` (1080x810 px at 2.625 px/dp) from
four public viewpoints: Paradise, Columbia Crest, Mont Blanc's summit (both with `SummitRule`), and an
altitude of 8,000 m over Rainier's summit. It ran a pan (1° steps through 360°, fields 60° and 30°), a
micro-pan (0.2° steps), a zoom (100° to 10°) and a jitter (ten positions 5 m and 100 m apart). It counted
names that appear, vanish or move by more than 2 dp while both frames show the mark, and names lost on a
zoom-in. The same was run with a prototype of the recommended rule. `devtool panorama` was run at each
viewpoint too. The PNGs were looked at, by the agent and by the coordinator.

## Result

Flips/moves in a 360° pan at 60°, today → recommended: Paradise 67/48 → 0/0, Columbia Crest 153/73 →
0/0, Mont Blanc 632/137 → 0/0, aloft 91/52 → 0/0. Micro-pan: 71 to 897 → 0. Names lost on zoom-in: 41
to 821 → 0. 5 m jitter in the Panorama: 0, 34 and 232 → 0, 0 and 16. 100 m jitter (about the next sweep on
foot) is roughly halved: what remains is visibility truly changing. No names overlap in the
recommended frames, given a 3 dp margin in the collision test.

The cost is fewer names where peaks are dense: Mont Blanc 4.8 → 3.1 per frame, the aloft round plot
19 → 13; Paradise and the Crest about equal. The recommended score names larger, farther peaks:
Grand Combin and Dunantspitze from Mont Blanc where today's names Aiguille de l'Évêque and Mont de la
Saxe; from Paradise it adds Gibraltar Rock and Little Tahoma. Desktop cost per frame: 0.003 to 0.03 ms
(today 0.04 to 14 ms). Layout per position: 3 to 14 ms for up to 176 candidates, 470 ms for Mont Blanc's
938 with a naive pairwise loop, so the build needs a bearing window or a cap of about 300.

Causes confirmed in today's code (as of 793f7994):
1. `HorizonLabels.place` skips a mark off the view before the greedy pass (T322). Its density gap is
   measured on screen through `LensView.separation`, stretched at the lens's edge, so the competing set
   changes with the aim.
2. `PanoramaScene` keeps names off the edges, the tape and the zoom corner in screen space. It places the
   names again after every gesture, so every small drag, or Follow settling, is a fresh layout.
3. `PeakRim` has a hard candidate threshold, and its prominence fallback counts only the candidates
   (up to 615 m change on a 5 m move).
4. `HorizonLabels.score`'s clearance term jumps at the out-of-sight edge. `rank` re-sorts near-ties (the top 15
   reordered in most 5 m steps). `Context.of` and the forced closest name shift on larger moves.
5. On the round plot the gap is by bearing alone, so a peak below competes with a rim peak on its bearing.

The look-down centre: at 8,000 m only 6 peaks lie inside the -60° ring (3 named by both rules), so the
empty centre is mostly a lack of peaks, not `LookDown.NAMES_M`.

The recommended rule follows Been et al.'s active ranges, with the layout made in bearing and angle
rather than screen pixels:
- **Once per position**, on the sweep thread, over the whole circle.
- **Candidates with hysteresis:** enter at hidden ≤ 60 m, stay to 90 m.
- **An absolute score, no normalising:** apparent relief at slant distance, prominence, a continuous
  clearance, slant distance. A sticky order with stable tie keys. The dominant name always shows; the
  closest is exempt from the gap.
- **A least zoom per name:** a greedy pass gives each name its fixed place and the least zoom at which
  it clears every earlier name.
- **A frame is a filter:** show a name when the zoom has reached its least zoom and its mark is on the
  view. No collision test per frame, no re-place after a gesture.

The prototype's constants (a starting point; the build tunes them):
- **Score:** `S = 3.0 Rn + 1.5 Pn + 1.5 Hn + 2.0 Dn`.
  - slant = d / cos(angle); relief = atan(prom / slant); `Rn = clamp01(ln(1 + relief / 0.25°) / ln 17)`.
  - `Pn` as today's. `Hn = clamp01((clearance + 0.5°) / 2°)`, with no out-of-sight factor. `Dn = 1 / (1 + slant / 3 km)`.
  - prom is true prominence where known, else elevation over the median of all peaks read within 5 km.
- **Sticky:** a name keeps its last score while the new one is within ±0.4. The dominant is kept unless
  beaten by 20 m. The closest is kept unless another is nearer by 10% and 50 m. Ties go by name plus
  node position, never by distance.
- **Layout space:** local angles `(Δbearing·cos(mean el), Δel)`; the screen is k times that, with k the
  lens's px per degree at the centre. A name's offset from its mark is fixed in dp.
- **Least zoom:** each name, in order, takes the place (of today's six) with the least s_i: the scale
  from which it overlaps no earlier box or mark (3 dp margin) and no earlier mark is within G = 12 dp.
  Per pair this is an O(1) interval in k. The last place is kept while within 25% of the best.
- **Per frame:** show iff `s_i ≤ k` and the mark is on the view. The round plot runs the same greedy in
  its own px at its one scale.

## Next

The owner chose, 2026-12-08: names at the view's edge stay fixed against the terrain and scroll off
(clipped, no slide). Fewer names in dense places is acceptable, with a setting to raise the density.
Next is one build pass on the idea's Plan, with that setting's Fewer/Normal/More as a score floor plus extra stacked name places (the
mark gap alone measured weak: 6, 12 and 24 dp moved the count by about 0.2 names per frame). Also
seen, separate: at the Panorama's 30° opening from Paradise, Mount Rainier is above the top of the
view, and `devtool panorama` lacks the summit rule.
