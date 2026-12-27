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
