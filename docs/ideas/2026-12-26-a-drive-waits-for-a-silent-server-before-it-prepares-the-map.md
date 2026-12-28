---
date: 2026-12-26
kind: bug
related: []
---

# A drive waits for a server that does not answer before it prepares the map on the phone

Source: coordinator (claude-opus-5-6), from T578d's reading of T578c's device run.

A drive that finds no route on the phone asks the server that is set. When that server does not answer, the app waits for
it, some 45 s in the run (the test server had run out of memory), and only then asks for the pieces of the road network the
phone lacks and could build itself. The time was measured on the emulator; that it was spent on the server is by reading,
since the log does not say so.

Mend: while pieces the search met are missing, they are asked for at once, beside the server's answer or before it; the
server is given up sooner when the phone can still help itself.
Test: a server that accepts the connection and never answers; the first missing piece is asked for within a second or two of
the local failure.

Plan: one Opus-class pass. By reading, `FallbackRouter.route` (`RemoteRouter.kt`) asks the server on the planning thread after
the phone's own search failed; `RoutePlanner.httpGet` allows 5 s to connect and 90 s to read; the missing pieces are asked for
by `RouteSteps` (`RoutesOnUse.kt`) only once that returns, and each round's plan asks the server again. (1) Diagnosis: a stub
server that accepts and never answers, with the times of the local failure, the server's end and the first ask in
`GET /route/status`; this shows whether the 45 s is the server's. (2) When the search met missing pieces, the server is asked
once per plan on a thread of its own and waited for about 2 s; then the rounds begin beside it. Beside it and not after it,
so that a server that works still answers at once. Its answer is looked at between rounds: while the phone has no route it is taken
and the rounds end; a route the phone found stands. When the rounds end without a route, what is left of the server's time is waited for.
(3) With no piece missing, all is as now. A cancel ends both.
Verify: `RemoteRouterTest` and `RouteStepsTest` with a server that is silent, slow, quick, or fails; on the emulator with the stub
the first piece is asked for within 1 to 2 s of the local failure, and with a working server the route is the same as before.
Out of scope: walks and reroutes beyond what shares this code, and the server's own memory.
Touches T578e (`RoutesOnUse.kt`, `LongRoutes.kt`) and T590 (`RoutePlanner.kt`), both open in wave 61: build after them.
