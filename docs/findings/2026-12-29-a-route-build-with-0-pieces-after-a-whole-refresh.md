---
date: 2026-12-29
status: open
area: android / routing
---

# A route build ended with 0 pieces just after a whole refresh

## Question
In a device run of T583b's step `refresh-difference` the log has a route build that passed 4 of 4 blocks with "0 pieces, 0 nodes". Can a refresh leave an area without routes?

## What was tried
The logs of that run and of the green one after it were read. Nothing was run again for it.

## Result
- The build came after a whole refresh from a server without the list of changes, the same path as before T583b.
- In the same second the step's end changed the app's server, and a debug request was releasing blocks. That is the likely cause; it is not proven.
- The green run's area said "Routes: ready" after two refresh rounds. That run saved no log, and nothing was looked at after its last round.
- If it can happen to a user it lasts: a block marked as having no routes (`RoutePieces.kt`, `bringOnce`) is asked again only when its data changes.

- 2026-12-31, on a phone at rest (emulator, 4c950d9df): two whole refreshes from a server without the list of changes, 344 tiles each, kept all 4 pieces (2,197 nodes), and the same route was planned with the network off. Not reproduced. The refreshed tiles had the same bytes, so no piece had to be built; a refresh with changed data, and a change of server in the same second, were not tried.

## Next
- On a phone at rest: a whole refresh, wait for the build, count the pieces before and after, and plan one route. A step of the areas part can do it.
- If pieces are missing, a block that had pieces before must not be marked empty by a build whose blocks could not be read.
