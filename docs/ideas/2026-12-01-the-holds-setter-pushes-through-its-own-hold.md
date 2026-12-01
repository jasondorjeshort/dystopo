---
date: 2026-12-01
kind: chore
related: [2026-11-24-one-line-says-which-session-holds-the-wave.md]
---

# The hold's setter pushes through its own hold

Source: coordinator (claude-opus-5-5), the owner's brainstorm request after a release (v0.1.49-alpha, wave 52); offered and accepted by the owner; not sanity-checked.

`tools/push-verified.sh` refuses a push of `main` while `hold/main` stands, its setter's own pushes included (the
`wave` skill, A hold on main: clear it, push, set it again on the new commit). Releasing v0.1.49-alpha took that
three-call dance four times (the T411 board entry, its merge and log, the CHANGELOG cut, and the release record). A
flag, or a check that the hold's message names this session, would let the setter push and move the hold to the new
head in one call, while every other session is still refused. Outranks "One line says which session holds the wave",
which says who holds it but leaves the dance.
