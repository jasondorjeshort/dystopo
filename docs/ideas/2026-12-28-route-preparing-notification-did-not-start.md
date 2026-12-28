---
date: 2026-12-28
kind: bug
related: [2026-12-26-a-drive-waits-for-a-silent-server-before-it-prepares-the-map.md]
---

# A route prepared in several steps can lack its notification

The sweep's step `pieces-plan` (`tools/areas-part.py`) wants the "Preparing routes" notification started once for a
plan of several steps. It was started 0 times in the whole `areas` part on 2026-12-27 and again on 2026-12-28
(v0.1.61-alpha, debug build), and once in the two runs of fewer steps or of the step alone. The card counted the
pieces and the route came each time.

Not known: whether the notification was missing, or stood already from the step before and so was not started again.
The two whole runs have other route steps before it, the green ones did not, which fits the second. If it is missing, an
app that leaves the screen meanwhile builds on without a notification, which the project's rule forbids.
