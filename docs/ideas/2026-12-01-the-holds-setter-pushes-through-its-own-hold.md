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

Plan: one pass by one implementer (Opus-class), `tools/push-verified.sh` (project-owned), the `wave` skill's "A hold on
main" paragraph and a new `tools/test_push_verified.py` (modelled on `tools/test_main_news.py`, a temporary bare remote).
Shape: a flag `--hold-setter` that lifts the exit-4 refusal only when `origin/hold/main` exists and its commit's parent
is the current `origin/main` (nobody else has pushed since the hold was set, so every other session, or a push after
anything moved, is still refused as today). With the flag the script pushes `main` through the normal checks, then
re-anchors the hold in the same call: `git commit-tree <new head>^{tree} -p <new head>` with the old hold's message,
pushed to `refs/heads/hold/main` with `--force-with-lease` on the old hold sha; a failed push leaves the old hold
untouched. Without the flag nothing changes. The skill's sentence "clear it, push, set it again" becomes "push with
`--hold-setter`". Verify: the new test covers push refused without the flag, passed with it, refused with it when main
moved, and the hold moved to the new head with its message kept; `./gradlew check` is not touched. Out of scope: proving
which session the caller is (the parent test is the guard), the holder line (2026-11-24 idea, which this one outranks
only for the push dance).
