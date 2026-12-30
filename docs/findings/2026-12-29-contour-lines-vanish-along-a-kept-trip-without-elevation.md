---
date: 2026-12-29
status: open
area: android / contours, kept trips
---

# Contour lines vanish along a kept trip when its server has no elevation there

## Question
In the update test of T587 the contour lines around a kept trip were nearly gone, before the update and after it. Why, and since when?

## What was tried
- The share of line pixels in the same view was measured before the trip was kept, after it, and after the update; also in a view 13 km away.
- The same was measured on the released v0.1.61.

## Result
| View | Share of contour lines |
|---|---|
| at the trip, before it is kept | 9.3 % of the pixels |
| at the trip, after it is kept (v0.1.61) | 2.7 % of the pixels |
| at the trip, after the update | 2.7 % of the pixels |
| 13 km away, before and after the update | 9.4 % of the pixels |

- By reading: the trip's area notes "the source has none" for elevation, and that note is picked before the elevation of an offline map which covers the place.
- It is older than T587: v0.1.61 does the same.
- The test's server answers 404 to every tile. On a phone it takes a server without elevation there, and an offline map that has it.

## Next
- A tile noted as missing at one source must not hide a real tile of another map on the phone. A test first: an offline map with elevation, a kept trip over it, a server that answers 404.
- Whether the shading and the routes' climb figures suffer in the same way was not looked at.
