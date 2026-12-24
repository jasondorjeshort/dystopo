# Ideas

One file per idea: something that would be better than what is here now, with a concrete anchor.
Not a task — nothing here is scheduled or decided. Not a finding — an investigation with a result
goes to `../findings/`. A bug that nobody has looked into yet is an idea of `kind: bug`; once it
has a root cause it becomes a finding and this file is deleted in the same edit. An idea with no
anchor (a file, a route, a command, a screen) does not earn a file: "the UI could be faster" is a
mood, and a directory of moods is worth nothing in six months.

## Shape

Files are named `YYYY-MM-DD-<slug>.md`, the date being when the idea was recorded, so a plain
listing shows how long each has sat. The slug states the claim in a few words, as a findings slug
does. Frontmatter:

```
---
date: 2026-10-13
kind: bug | feature | question | chore
related: [<file>, ...]        # optional: overlapping ideas that stay separate
---
```

Body: a title, then what you saw or want and why, in a few lines, with the anchor named in path
form; steps to reproduce for a bug; gaps under `## Open`. Short — brainstorming that settles into
a real choice becomes a proposal, not a longer idea.

Public places only (names from `areas.json`); never a personal area, its coordinates or nearby
names (`CLAUDE.md`, Rules).

The file ends in at most one block, which is how a reader tells one that is ready from one that is
waiting or has not been read yet:

- `Plan:` — the work is settled and fits one pass; the block is the brief it will be built from.
- `Question:` with a blank `Answer:` — a choice only the owner can make (whether they want it, which
  of two shapes, whether it is big enough to become a design doc). The owner fills in `Answer:`
  whenever they get to it; nothing waits on them. At the next triage the coordinator replaces an
  answered Question with the block the answer settles: a `Plan:`, a `Waits:` quoting the owner, or
  the file's deletion on a no, quoted in the commit message (`triage` skill, step 10).
- `Waits:` — the owner's deferral: to a trigger it names, or, as `Waits: at rest`, until the owner
  wakes it. Only the owner decides one; the session the owner answered writes it from their quoted
  words. No pass takes it before then, and triage never rewrites one.

A file with no block is untriaged and nothing builds from it. The `triage` skill reads each
untriaged file against its anchor and writes one block. The owner may write a block at filing time.

## Before adding: look for overlap

Duplicates are expected, so a new idea starts with a search, not a file: `grep -ril` the keywords
across this directory, `../findings/` and `../handoff/`. Same idea as an existing file: add a
`Came up again:` or `New:` entry to that file (below). One primitive offered as several features: a `Use:`
line per use on the primitive's file, not a file each. Overlapping but distinct: create the file and link both
ways with `related:`, saying in one line how they differ. A duplicate that slipped in is folded into
the older file and deleted; git has it.

**Record an idea:** is how the owner files one from conversation. Write the entry from their words
rather than transcribing them — find the anchor, say what it would take — and ask only when the
anchor is genuinely unclear.

## The Source line and the entries

Offered ideas, the Source line and the entries (`Came up again:`, `New:`, `Use:`): the `brainstorm`
skill, which holds the exact formats and the bar's table (ADR 0069); the reader depends on them, so
they are kept exact. In short:

- **Source line**, the first body line after the title, one physical line: who offered it, the
  model, the public trigger, and whether the owner accepted it or has not yet answered; `Moonshot.`
  closes it when the idea is one. The owner's own read `Source: the owner, <context>`.
- **Entries**, each one physical line above the block, a blank line before the block: `Came up
  again:` (only from an independent source: the owner, a report, a finding, a model the file does
  not yet name), `New:` (an angle, scope, anchor or constraint no block has taken in) and `Use:` (one
  more use of the file's primitive). `queue-list.js` warns of an entry below a block or a wrapped one.
- **An offer Question** (`Question: offered <date> and not answered: ...`) ends a file written for a
  line of an offer the owner did not answer; the coordinator acts on its `Answer:`.
- **The bar** for offering rises one step per doubling of the open count; guidance, never a refusal.

## What drains it, and on what terms

A wave takes its passes by the `wave` skill's selection step (Plan and launch, step 1), not by age.
A pass builds a `Plan:` or an answered `Question:` not yet converted, only when no `New:` line stands
above it and the Question is not an offer (`Question: offered`, which the coordinator acts on), and
deletes the file only when no `Use:` line remains; otherwise it removes the block and the file is
untriaged again. A file is deleted for one other reason only: the code already has what it asks
for, which is a fact about the tree rather than a verdict on the idea.

An idea titled `For the base: ` is left to the base while it has no block: no pass here builds it and
triage does not count it as this project's work, the base's queue lists it, and the update that finds
the base's `Base-idea:` commit deletes it. Removing the prefix makes it this project's own again
(`.claude/rules/docs.md`, Queues; the `brainstorm` skill, "After an update from the base").

No pass deletes an idea because it judged the idea not worth building. This directory is where the
owner decides what the project does not do, and a loop that pruned by its own taste would make that
decision by attrition. "Not worth building" is a `Question:` with a recommendation attached, and the
owner's no is the deletion. An idea that sits here for months is at rest, not stalled. The
coordinator offers the rest review when the owner asks, at a release, and by one closing line after
a triage, at most once in seven days: the resting ideas only, sorted by recurrences, one line each;
the owner decides each line (keep, wake or delete).

## Listing

No file here is listed by hand: kind and block are read from the file itself. `--untriaged` shows
the files with no block; a file that lists as `?` names the field to fix on stderr.

Listed on demand: node .claude/hooks/queue-list.js ideas
