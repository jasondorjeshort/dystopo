---
date: 2026-12-24
kind: chore
related: [2026-11-22-ideas-from-users-after-beta.md]
---

# A stranger's first try, every release

Source: coordinator (claude-opus-5-6), the owner asked for a brainstorm; offered and accepted by the owner; not sanity-checked.

At each release an agent that has never seen the app gets the release build and three everyday tasks: save the map
around Mount Rainier and open it with no signal, plan a hike and start navigating, record a track and find it again. It
sees screenshots only and answers with taps and typing: no debug route, no docs, no source, no element names. It writes
down each wrong tap, each word it misread and each place it gave up, with the screenshot. The release report gets a
short table, and a fault that shows in two releases gets an idea of its own.

Today's checks cannot find this. `tools/android-ui.py` also drives the release build by taps, but it knows the control
it wants and finds it by its text, so it proves that a control works, never that a person would find it. Its tap and
capture helpers (`Device` in `tools/android-firstrun.py`) are the base; the moment is the install from the draft, step 5
of the `release` skill.

Outranks `2026-11-22-ideas-from-users-after-beta.md`: that one needs people and a beta, this finds the worst trouble
before either.

## Open

- An agent has seen more apps than most hikers, so a clean run proves little; only its stumbles count.
- The same three tasks every time, so releases compare, or others each time, so the app is not tuned to three.
- Which model plays the stranger, and what a run costs (one emulator and one agent a release).

Plan: one Opus-class pass, tooling and skills only. (1) A new `android-stranger.py` in `tools/` over `Device`: `start` (fresh
install, a fix at Paradise), `look` (a PNG), `tap x y`, `swipe`, `type`, `back`, `signal on|off`, `walk` (fixes along a public
line), `note`. It never prints a control's text or bounds and logs each action with its frame, so the counts come from the log.
(2) A `stranger.md` template in the `brief` skill: the three tasks in a hiker's words, the same every release so releases
compare; this tool only; 60 actions a task, then it gave up; a Sonnet-class agent, started without `CLAUDE.md` and the docs in
its context (`claude -p` from an empty folder; unconfirmed, check first). (3) The `release` skill, step 5: one run after the
draft's sweep, with its checked APK on an own emulator; it never blocks the release. The table (task, outcome, actions, wrong
taps, misread words, frame) goes in step 8's log entry; a fault also in the last table gets an idea. (4) Verify: a
`tools/test_*.py` with a fake adb (no command leaks a name); one run on the latest release, its table, tokens and time
reported; `docs/reference/release-realism.md`. Out of scope: fixing what it finds, the sweep's own parts.
