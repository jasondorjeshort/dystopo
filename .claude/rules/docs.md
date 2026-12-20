---
paths:
  - "docs/**"
  - "CLAUDE.md"
  - ".claude/agreement/**"
  - ".claude/project/**"
---

# Conventions for docs/ and CLAUDE.md

These load when a file under `docs/`, `.claude/agreement/` or `.claude/project/`, or `CLAUDE.md`, is
read or edited. The map of where each topic is documented is the last section of
`docs/ARCHITECTURE.md`; the reasoning is ADR 0020, and ADR 0038 for the base's agreement files and
their one-line replacements. From the Hatchery base, with this project's exemptions.

## Where a piece of text goes

1. A rule every turn: `CLAUDE.md` (under 130 lines; rules and pointers, no long facts; this
   project's own text, ADR 0038: the base's agreement sections are replaced by one-line pointers in
   `.claude/project/`). Only when touching certain paths: `.claude/rules/<name>.md` with `paths:`
   frontmatter.
2. A procedure (steps to do X): a skill under `.claude/skills/`.
3. A decision about what we build or why: an ADR in `docs/design/decisions/` (`adr` skill); a major
   choice goes through a proposal and a critic first (`proposal` skill). Design detail and
   measurements: the matching section of `docs/PLANNING.md`, which points at the ADR.
4. A fact about a tool, command, route, platform or this machine that stays true: `docs/reference/`.
5. The result of an investigation (a root cause, a measurement, a failed approach): `docs/findings/`
   (`finding` skill). When resolved, promote the durable part to `docs/reference/` or an ADR and set
   `promoted_to`.
   An idea, a bug nobody has looked into, or a missing feature: `docs/ideas/` (one file each, see
   its README); the `triage` skill writes its block.
6. What is happening now or next: the streams in `docs/handoff/`, listed by the map `docs/HANDOFF.md`
   (`handoff` skill, split shape, ADR 0082). Tasks: `docs/TASKS.md`;
   closed waves: `docs/tasks/`, one record each (the recipe in its README).
   What a merged task did: the dated log in `docs/PLANNING.md` (the coordinator, `tools/merge-log.py`).

## Size guidelines (reported, never refused)

Size limits guide, they do not block (Hatchery ADR 0030): crossing a limit on a file's size or
length, or on what loads, prints one `WARN` naming the file, its size against the guideline and
what to do next; it changes no exit code, stops no push and blocks no edit, and the report that
runs the check quotes it.
One project check still refuses: the board's 300-line check in the move recipe of
`docs/tasks/README.md` stops the wave-close chore (ADR 0050, Amendment 2026-12-05: the owner kept it).

- Any `docs/**/*.md`: 300 lines is the threshold where the writer asks what the doc is made of
  (Hatchery ADR 0023). Cut an inventory the rule could generate, and the record of a settled
  deliberation. Move rationale, history and dated rulings to `docs/reference/` or the ADR that chose
  the practice, leaving the procedure in place with one pointer; move a phase only some runs use to
  a file the doc names, one level deep. Never split one procedure's steps across files, and split a
  reference doc only when it covers two subsystems. Staying long is right when the doc is one
  procedure read start to finish, or when its length is the exact commands and checks a pass needs.
  A file over 300 then carries `[length: <reason>]` in its first 10 lines, naming which case
  applies; the post-edit hook and `node .claude/hooks/policy.js --cap-check` (run by the
  `update-from-hatchery` skill, step 9) warn about a file over 300 without it, and the verifier
  checks that the reason holds. Split by topic, never by date, never by "part 2".
  Exempt, needing no marker: `docs/PLANNING.md`, `docs/SERVER.md` (dated records and the server
  manual, ADR 0020 as amended by ADR 0050, which takes the board off the list: closed waves move to
  `docs/tasks/`) and `docs/design/proposals/`; the list is `edit.capExempt` in
  `.claude/hooks/policy.json`, which the post-edit hook and `--cap-check` both read.
- `docs/HANDOFF.md`, and each `docs/handoff/*.md`: at most 40 lines (the generated map counts its
  hand-written lines), a stream at most 6,000 bytes. When to trim and when to split:
  `.claude/skills/handoff/size.md`. Detail goes to a finding or the board; the handoff links.
- `CLAUDE.md`: under 130 lines (ADR 0020). The base's 40-line and 190-loaded guidelines are silenced
  here by `edit.capExempt` naming `CLAUDE.md`; `node .claude/hooks/policy.js --claude-check` still fails when
  an agreement section is neither imported nor replaced (ADR 0038). A new paragraph of facts goes to
  `docs/reference/` with a pointer.
- ADRs and findings: under 150 lines; a longer specification goes in a sibling file.
- `.claude/skills/*/SKILL.md`: 500 lines is a threshold (Anthropic's guidance for skills); the
  post-edit hook warns, nothing fails. Split content into files the skill names, one level deep.

## Indexes

- A directory under `docs/` (except `images/`) is either indexed (its `README.md` has one line per
  file; adding, renaming, resolving or deleting a file updates that index in the same edit; the
  post-edit hook warns about an unlisted file) or listed on demand (its README carries the marker
  line `Listed on demand: node .claude/hooks/queue-list.js <dir>`, the format and never a file
  name). The marker is the hook's switch: with it, the hook checks that an edited file lists without
  `?` instead of checking an index. Only `docs/ideas/`, `docs/operator/` and `docs/findings/` may carry it (Hatchery's
  ADR 0017; ADR 0036 takes it for the ideas folder). Exception: `docs/handoff/` has no README; its
  index is the generated block of `docs/HANDOFF.md` (`handoff` skill, `split.md`).
- `docs/design/decisions/README.md` lists every ADR of this tree's own records;
  `docs/findings/README.md` shows status per file. `docs/hatchery/` has its own three READMEs
  (`README.md`, `decisions/README.md`, `reference/README.md`), base-owned; never edited here.
- A new directory under `docs/` or a new kind of document gets a line in the last section of
  `docs/ARCHITECTURE.md`.
- An index is the one list a doc may carry. Prose never inventories files, fields, routes or counts
  ("the twelve commands", "a 400-line file"): every ordinary commit moves the figure, and a later
  session then "corrects" it. Write the rule that generates the list instead.

## Queues: one file per item, deleted when done

- `docs/ideas/` is a queue: one dated file per item, deleted on the task branch that lands its work,
  never ticked (ADR 0036). Git has the history; a directory holding only its README is the resting
  state. An idea ends in at most one block: `Plan:` (settled, pass-sized, ready to build),
  `Question:` with a blank `Answer:` (the owner's choice; they fill the answer in), or `Waits:` (the
  owner's deferral: to a trigger it names, or, as `Waits: at rest`, until the owner wakes it). No
  block means untriaged. The `triage` skill writes blocks. Only the owner decides a `Waits:` or that
  an idea is not wanted; the session the owner answered (or the coordinator, from words the owner
  wrote under `Answer:`) writes the line, or deletes the file, from those words, quoted with `(the
  owner, <date>)`, in the commit message for a deletion; never a subagent, never by default.
- Entries on an idea (`Came up again:`, `New:`, `Use:`; formats in the `brainstorm` skill) are one
  physical line each, above the block, a blank line before the block; no line of a block starts with
  an entry prefix. `queue-list.js` warns of an entry below a block and of a wrapped one.
- A file with a `New:` line, or ending in an offer Question (`Question: offered`), is not ready to
  build: the block that takes a `New:` in removes the line; the coordinator acts on an offer answer.
  A pass that lands a `Plan:` deletes the file when no `Use:` line remains and otherwise removes the
  block, leaving the file untriaged.
- In a tree with a base line, an idea whose title starts `For the base: ` is left to the base: while
  it has no block it is not triage's and no pass builds it; the base's queue lists it, and the
  update that finds the base's `Base-idea:` commit deletes it. Removing the prefix makes it the
  project's own again (`brainstorm` skill, "After an update from the base").
- Where `docs/ideas/README.md` says otherwise, this section is the record (Hatchery ADRs 0026 and
  0028).

## Frontmatter

- `docs/findings/YYYY-MM-DD-<slug>.md`: required `date`, `status: open | resolved | superseded`,
  `area`; optional `supersedes: <file>`, `promoted_to: <path>`. The status is read by its first word
  (`resolved (ADR 0030)` reads `resolved`). Sections in order: Question, What was tried, Result,
  Next (Next may be omitted when resolved). Use the `finding` skill.
- `docs/ideas/YYYY-MM-DD-<slug>.md`: required `date`, `kind: bug | feature | question | chore`;
  optional `related: [<file>, ...]`; no other key (`status` or `pipeline` lists the file as `?`,
  ADR 0036). Search for an existing idea before adding one (its README, "Before adding").
- `docs/reference/<topic>.md` and `docs/hatchery/reference/<topic>.md`: required
  `verified: YYYY-MM-DD`, `source: <url or "observed">`. When a fact changes, fix it in place and
  bump `verified:`; do not append history.
- `docs/hatchery/decisions/NNNN-*.md`, `docs/design/decisions/NNNN-*.md` and
  `docs/design/proposals/NNNN-*.md`: no frontmatter; the `Date:` and `Status:` lines under the title
  are the record. Templates are in the `adr` and `proposal` skills; status values are in the
  directory READMEs.

## Personal data (ADR 0018)

- Tracked text (docs, commit messages, tests, fixtures, hook examples) never carries: a home path
  with a user segment in any spelling (drive, root, cygdrive, mnt, or a project-folder slug), an
  email or a person's name other than a listed identity (`privacy.identities`; write the role
  instead: the owner, the coordinator, a downstream project's owner), a host name, a session link
  (allowed only as a commit message's `Claude-Session:` trailer, owner 2026-10-21, ADR 0038; never
  in a tracked file), a recorded conversation, or a grant file's content.
- Write paths as `~`, `<repo>`, `../<dir>` or `<scratchpad>`. Briefs are not committed and keep
  absolute paths; a tracked file an agent writes from one follows this section.
- A refused push is fixed in the text and folded into the unpushed commit; what is not plainly
  personal is judged (`commit` skill, `judge.md`) or the owner's (`git.md` of the agreement), and
  no agent lifts a hit by hand.

## Content rules

- `HANDOFF.md` is the map `split.md` describes (ADR 0082; in the single-file shape it would have
  exactly the sections Now, Next, Waiting on user, Open findings). In both, the first line after
  the title says it is coordinator state, and it never contains procedure or rationale; it links.
- An `@` import line in `CLAUDE.md`, `docs/HANDOFF.md` or `docs/handoff/*.md` resolves from the
  importing file's directory (the generated map lists streams by path and imports none); a target
  that does not exist loads nothing and says nothing. The post-edit hook and
  `policy.js --claude-check` resolve every such line.
- Reference files state facts and working commands. Findings state evidence and status. ADRs state
  decisions. Do not mix: a provisional result in a design doc reads as truth later.
- Living docs (skills, hooks, rules, READMEs, reference, the handoff) state the practice, not which
  downstream project it came from; provenance belongs in closed records and commit messages. Hatchery
  itself may be named as the base. A record under `docs/hatchery/` ships to every project, so it
  names no downstream project, account or machine (Hatchery ADR 0031); it is taken whole here and never edited.
- Public places only: names from `areas.json` and well-known public places; never a personal area,
  its coordinates, nearby place names, lidar project or DEM cell names (`CLAUDE.md`, Rules).
- The code wins. A doc explains intent; it does not define behaviour. Where a doc contradicts the
  code, the doc is stale: fix it in the same change that found the conflict, and bump `verified:`.
- A change that alters behaviour, an invariant or an entry point a doc describes updates that doc in
  the same commit (`CLAUDE.md`, Documentation is part of done).
- Write files that contain apostrophes or backticks with the Write or Edit tool, not a Bash heredoc
  (`docs/reference/windows-and-shells.md`, Shells). The `git-guard` hook reads quoted text and heredoc
  bodies as data, so text that only mentions a git command is not denied unless the command line
  hands it to a shell.
- A path written in a doc names a file that exists; the post-edit hook warns about one that does
  not. A paragraph or list item that must name a path that is gone or not yet there carries
  `[no-check: <reason>]`; closed records (proposals, decisions, findings) are exempt by policy.
  The check does not read a placeholder (`NNNN`, `YYYY`, `*`, or a `<slug>`, `{a,b}` or `$VAR`
  token) or an elided path (a `...` segment, as in `src/.../X.kt`) as a path, so those need no
  marker. A moved paragraph leaves a pointer behind.
