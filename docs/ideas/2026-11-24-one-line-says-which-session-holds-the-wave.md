---
date: 2026-11-24
kind: chore
related: [2026-11-22-a-durable-outbox-for-texts-meant-for-another-repo.md]
---

# One line says which session holds the wave

Source: coordinator (claude-opus-5-5), after the ideas triage of 2026-11-24; offered and accepted by the owner; not sanity-checked.

On 2026-11-24 wave 48 was planned and launched from a side session in a second clone while the main session began an
ideas triage; the main session found four of its ten untriaged files already blocked only after a fetch, and learned
who held the wave from a cross-session message. Nothing tracked said it.

The idea: `docs/HANDOFF.md` (or `.claude/hooks/policy.json`) carries one line naming the session or clone that
coordinates the current wave, set when a wave launches and cleared at its close. The `wave` and `triage` skills read
it first: another holder means no planning, no launches, and a fetch before any write to `docs/ideas/`, the board or
the handoff; the `usage-gate` or `git-guard` hook could warn on a board or handoff commit from a non-holder. Lever:
it prevents the clash, where the durable outbox idea only carries the message after it.

## Open

- Where the line lives (the handoff, which both sessions already fetch, or policy, which a hook can read).
- Whether a hook warns or refuses.

Came up again: 2026-12-05, the owner (claude-opus-5-5 recording), wave 54's close: the coordinator session on the first PC died after setting the hold on `main` for the closing sweep; the owner moved the close to a new clone on the second PC, which found the hold by `git ls-remote` and took it over on the owner's word.
Came up again: 2026-12-05, coordinator (claude-opus-5-5), wave 55: the wave's coordinator in one clone and a chores session the owner ran in the main checkout both edited `docs/TASKS.md` and `docs/HANDOFF.md` within the hour; each push was refused once until the other's commits were read, and a merge on `main` had to be undone by hand before it was pushed.

Plan: one pass by one implementer (Opus-class), docs, the project's own skills and `tools/main-news.sh`; no hook. The
handoff is now the split shape (ADR 0082), so the line lives in the wave's own stream, `docs/handoff/wave-NN.md` (one per wave since 2026-12-20), under its
`Updated:` line, which every resume and both clones already fetch: `Holder: <the session's address as the agent list
shows it> (<clone>, <the coordinator's model>), wave <n>, since <date>`, or `Holder: none` between waves. Taken in from
2026-12-13 (wave 57's close): the holder is named by the address the session list shows, never a label such as
"D58", since a message to a label reached the wrong session. The `wave` skill (`.claude/skills/wave/SKILL.md`) sets it
in the launch commit, clears it in the close's last commit, and its Resume step reads it after `git fetch`: another
holder means no planning, no launch, and a fetch before any write to `docs/ideas/`, the board or the handoff. The
`handoff` skill keeps the line when it rewrites the stream (one more sentence on that skill's existing departure row
in ADR 0038). `tools/main-news.sh` also prints, when `origin/hold/main` exists, one line from the hold commit (its date,
its setter session id from the message, hours old) and how many commits on `origin/main` since carry that session's
`Claude-Session` id, so the next session and the owner can decide a takeover (cases in `tools/test_main_news.py`).
Verify: `python -I -m unittest discover -s tools -p test_main_news.py`; the stream within its 40 lines and 6,000 bytes
(`node .claude/hooks/policy.js --cap-check`); a dry read of the wave skill's Resume by a fresh agent. Out of scope: a
hook that warns or refuses (base-owned, a departure of its own), the `triage` skill (base-owned; a coordinator's
triage brief names the holder instead), the push dance (idea 2026-12-01-the-holds-setter-pushes-through-its-own-hold.md).
