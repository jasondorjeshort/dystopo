---
date: 2026-12-31
status: open
area: android / cold start
---

# The cold start is slower in three stages

## Question
Wave 62's closing sweep read `startup` red in three stages. Is it the PC, and does it hold the release?

## What was tried
The sweep's part `startup` (nine cold launches, debug build, emulator, the budget of `dorje-pc` set on 2026-12-13), four times: in the closing sweep (022a5e9a9), in the counted rerun (4c950d9df) and twice alone after it. Medians in ms:

| Stage | Ceiling | Closing sweep | Rerun, PC busy | Alone 1 | Alone 2 |
|---|---|---|---|---|---|
| `packs` | 130 | 180 | 243 | 172 | 180 |
| `tiles` | 78 | 102 | 154 | 92 | 95 |
| `pending` | 43 | 52 | 94 | 46 | 68 |
| `online` | 234 | 232 | 352 | 242 | 237 |
| first frame | 6277 | within | 7954 | 5289 | 5624 |

The PC was 26 and 30 % busy in the two runs alone, 41 to 96 % in the rerun, which had 17 stages over.

## Result
- `packs`, `tiles` and `pending` are really slower; earlier sweeps had `packs` at 97 to 114 ms. `online` sits on its line.
- The whole costs about 0.1 s of a debug start, and the first frame is within its ceiling. Ruled by hand: no reason to hold v0.1.62-alpha.
- The cause is not known. No older build was run, so a change of this PC is not ruled out. Waves 61 and 62 made every map an area, and `packs` and `tiles` open those.

## Next
- Run the part with v0.1.60's debug build on the same PC, quiet. If it is within, halve the merges of waves 61 and 62.
