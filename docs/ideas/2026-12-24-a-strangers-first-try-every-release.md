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
