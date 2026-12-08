---
verified: 2026-12-08
source: observed
---

# A base's workshop

What a workshop is, so that a fork of Hatchery, or anyone developing it, can build one. The
decision is ADR 0031, as ADR 0037 split its skill; the procedure is the `workshop` skill, with
`pull-from-downstream` and `push-to-downstream`.

## What it is

- A repository of one's own, private or not, that holds the base's clone inside it as `hatchery/`,
  a separate repository listed in the workshop's `.gitignore` (`/hatchery/`) and never tracked by
  it.
- The practice adopted in it with the third prompt of the base's `README.md` (`adopt-hatchery`
  skill), so it has a provenance ADR with a base line, a departure table and its own handoff.
- The `workshop` skill's set-up done once: its post-edit entry, its test command and the
  replacement section for `this-agreement.md`. The skill's first step checks that the clone is
  there and is Hatchery by the `adr` skill's test.

## What lives there

- The development state of the base: its ideas, findings, proposals and critic reviews, its
  handoff, and the records of how that base is run (a decision a shipped file cites, or that
  changes what a project receives, is still recorded in the base, under `docs/hatchery/decisions/`).
- The base itself keeps only what a project receives (ADR 0031, item 1): its own `docs/ideas/`,
  `docs/operator/`, `docs/findings/`, `docs/reference/`, `docs/design/proposals/` and
  `docs/design/decisions/` track their `README.md` alone, and its `docs/HANDOFF.md` is a fixed text.
  The template's fitness check `TP1 template` keeps it so.

## What is read from there

- A downstream project is one that takes the base. Its carry-back branches and the ideas it titles
  `For the base: ` are read from the workshop (`pull-from-downstream` skill): the downstream
  checkouts beside the workshop, and those on the machine's downstream list
  (`~/.claude/hatchery-downstream.txt`, ADR 0029 as ADR 0037 renamed it; the old file
  `~/.claude/hatchery-siblings.txt` is read until its entries are moved). How they are found is
  `.claude/skills/workshop/downstream.md`. A project changes nothing to be read: what it writes and
  what it reads back (the landing, decline and `Base-idea:` lines on the base's `main`) are as
  before.
- A change to the base is built under `hatchery/`, committed there, reviewed with the workshop's own
  commit and pushed by a fresh pusher from the workshop's session (ADR 0034); the workshop then
  updates from the base like any project (`workshop` skill, `change.md`), and the status pass of
  the `push-to-downstream` skill reports how far each downstream project is behind. On the owner's
  word for that wave, the workshop's agents prepare the update on a branch `hatchery-update` in a
  worktree of each project, which that project's own session merges (ADR 0037).

## Gotchas

- Reading a file under `hatchery/` with the Read tool loads the base's own `CLAUDE.md` and its
  matching rule; a session rooted in the workshop carries both agreements.
- The workshop's hooks take their root from the session, so they check nothing under `hatchery/` on
  their own; the skill's `post-edit-nested.js` hands such an edit to the base's own post-edit hook.
- A search of the workshop's root skips `hatchery/` (the ignore line); name `hatchery` as the path.
- A base developed in place, without a workshop, fails `TP1` as soon as it tracks development state;
  its lift is to remove the `template` key from `.claude/hooks/fitness.json`.
