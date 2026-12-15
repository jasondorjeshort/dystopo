---
paths:
  - "docs/**"
  - "CLAUDE.md"
  - ".claude/agreement/**"
  - ".claude/project/**"
---

# Conventions for docs/

These load automatically when a file matching one of the `paths:` above (`docs/**`, `CLAUDE.md`,
`.claude/agreement/**`, `.claude/project/**`) is read or edited. The map of what goes where is
`docs/README.md`; the reasoning is ADR 0002.

## Size guidelines (reported, never refused)

Size limits guide, they do not block (ADR 0030): crossing a limit on a file's size or length, or on
what loads, prints one `WARN` naming the file, its size against the guideline and what to do next;
it changes no exit code, stops no push and blocks no edit, and the pusher quotes it in its report.

- Any `docs/**/*.md`: 300 lines is the threshold where the writer asks what the doc is made of (ADR
  0023). Cut an inventory the rule could generate, and the record of a settled deliberation. Move
  rationale, history and dated rulings to `docs/reference/` or the ADR that chose the practice,
  leaving the procedure in place with one pointer; move a phase only some runs use to a file the doc
  names, one level deep. Never split one procedure's steps across files, and split a reference doc
  only when it covers two subsystems. Staying long is right when the doc is one procedure read start
  to finish, or when its length is the exact commands and checks a pass needs. A file over 300 then
  carries `[length: <reason>]` in its first 10 lines, naming which case applies; the post-edit hook
  warns about a file over 300 without it, the pusher reports it, and the reviewer checks that
  the reason holds. Exempt, needing no marker: `docs/design/proposals/` (a proposal carries its
  options, the critic's objections and the responses in one closed record), and a project's legacy
  docs named in `.claude/hooks/policy.json` `edit.capExempt`, which the post-edit hook and the pusher
  both read; the patterns' `*` crosses `/`, so name files when a folder's subfolders must stay
  checked. Split by topic, never by date, and never by "part 2".
- `docs/HANDOFF.md`, and each `docs/handoff/*.md` where that directory exists: at most 40 lines (the
  generated map counts its hand-written lines), a stream at most 6,000 bytes, what the map loads at
  most 6,000; 120 lines together where the map imports its streams. When to trim and when to split:
  `.claude/skills/handoff/size.md`. Detail goes to an idea or a finding; the handoff links.
- `CLAUDE.md`: at most 40 lines, loading at most 190 (`node .claude/hooks/policy.js --claude-check`);
  `edit.capExempt` naming `CLAUDE.md` silences both. A new paragraph of facts goes to
  `docs/reference/` with a pointer.
- `.claude/skills/*/SKILL.md`: 500 lines is a threshold (Anthropic's guidance for skills); the
  post-edit hook warns, nothing fails. Split content into files the skill names, one level deep.

## Indexes

- A directory under `docs/` is either indexed (its `README.md` has one line per file; adding,
  renaming, resolving or deleting a file updates that index in the same edit; the post-edit hook
  warns about an unlisted file) or listed on demand (its README carries the marker line
  `Listed on demand: node .claude/hooks/queue-list.js <dir>`, the format and never a file name).
  The marker is the hook's switch: with it, the hook checks that an edited file lists without `?`
  instead of checking an index. Only `docs/ideas/`, `docs/operator/` and `docs/findings/` may carry it
  (ADR 0017). Exception: `docs/handoff/` has no README; its index is the generated block of
  `docs/HANDOFF.md`, or in a map without its marker line the `@handoff/<file>.md` lines (`handoff`
  skill, `split.md`).
- `docs/design/README.md` lists every ADR of the tree's own `decisions/`. `docs/hatchery/` has its own
  three READMEs (`README.md`, `decisions/README.md`, `reference/README.md`), base-owned; a project
  never edits them.
- An index is the one list a doc may carry. Prose never inventories files, fields, routes or
  counts ("the twelve commands", "a 400-line file"): every ordinary commit moves the figure, and a
  later session then "corrects" it. Write the rule that generates the list instead.

## Queues: one file per item, deleted when done

- `docs/ideas/` and `docs/operator/` are queues: one dated file per item, named
  `YYYY-MM-DD-<slug>.md`, deleted in the commit that completes it, never ticked. Git has the
  history; a directory holding only its README is the resting state. Each README owns its format.
- An idea ends in at most one block: `Plan:` (settled, pass-sized, ready to build), `Question:`
  with a blank `Answer:` (the owner's choice; they fill the answer in), or `Waits:` (the owner's
  deferral: to a trigger it names, or, as `Waits: at rest`, until the owner wakes it). No block
  means untriaged. The `triage` skill writes blocks. Only the owner decides a `Waits:` or that an
  idea is not wanted; the session the owner answered (or the coordinator, from words the owner wrote
  under `Answer:`) writes the line, or deletes the file, from those words, quoted with `(the owner,
  <date>)`, in the commit message for a deletion; never a subagent, never by default.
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
- Where a project's `docs/ideas/README.md` says otherwise, this section is the record (ADRs 0026
  and 0028).

## Frontmatter

- `docs/findings/YYYY-MM-DD-<slug>.md`: required `date`, `status: open | resolved | superseded`,
  `area`; optional `supersedes: <file>`, `promoted_to: <path>`. The status is read by its first word
  (`resolved (ADR 0011)` reads `resolved`). Sections in order: Question, What was
  tried, Result, Next (Next may be omitted when resolved). Use the `finding` skill.
- `docs/ideas/YYYY-MM-DD-<slug>.md`: required `date`, `kind: bug | feature | question | chore`;
  optional `related: [<file>, ...]`. Search for an existing idea before adding one (its README,
  "Before adding").
- `docs/operator/YYYY-MM-DD-<slug>.md`: no frontmatter; its README says what the body carries.
- `docs/reference/<topic>.md` and `docs/hatchery/reference/<topic>.md`: required `verified: YYYY-MM-DD`, `source: <url or "observed">`. When a
  fact changes, fix it in place and bump `verified:`; do not append history.
- `docs/hatchery/decisions/NNNN-*.md`, `docs/design/decisions/NNNN-*.md` and `docs/design/proposals/NNNN-*.md`: no frontmatter; the
  `Date:` and `Status:` lines under the title are the record. Templates are in the `adr` and
  `proposal` skills; status values are in the directory READMEs.

## Personal data (ADR 0018)

- Tracked text (docs, commit messages, tests, fixtures, hook examples) never carries: a home path
  with a user segment in any spelling (drive, root, cygdrive, mnt, or a project-folder slug), an
  email or a person's name other than a listed identity (`privacy.identities`; write the role
  instead: the owner, the coordinator, a downstream project's owner), a host name, a session link
  (allowed only as a commit message's `Claude-Session:` trailer, ADR 0020; never in a tracked
  file), a recorded conversation, or a grant file's content.
- Write paths as `~`, `<repo>`, `../<dir>` or `<scratchpad>`. Briefs are not committed and keep
  absolute paths; a tracked file an agent writes from one follows this section.
- A refused push is fixed in the text and folded into the unpushed commit; what is not plainly
  personal is judged (`commit` skill, `judge.md`) or the owner's (`git.md` of the agreement), and
  no agent lifts a hit by hand.

## Content rules

- `HANDOFF.md` in the single-file shape has exactly the sections Now, Next, Waiting on user, Open
  findings; in the split shape it is the map `split.md` describes. In both, the first line after
  the title says it is coordinator state, and it never contains procedure or rationale; it links.
- An `@` import line in `CLAUDE.md`, `docs/HANDOFF.md` or `docs/handoff/*.md` resolves from the
  importing file's directory, so a map without the marker line writes `@handoff/<file>.md` (the
  generated map lists streams by path and imports none); a target that does not exist
  loads nothing and says nothing. The post-edit hook and pusher check 7 resolve every such line.
- Reference files state facts and working commands. Findings state evidence and status. Design docs
  state decisions. Do not mix: a provisional result in a design doc reads as truth later.
- Living docs (`CLAUDE.md`, skills, agents, hooks and their examples, rules, READMEs, ideas,
  reference, the handoff) state the practice, not which project it came from: "a downstream
  build-phase project", never its name. The base is copied into projects that have no reason to
  read about each other. Provenance belongs in closed records (proposals, decisions, findings)
  and commit messages. A record under `docs/hatchery/` ships to every project, so it names no
  downstream project, account or machine; the base's provenance belongs in its workshop's records and in commit
  messages (ADR 0031). One exception: the handoff and an idea may give a downstream checkout's path
  (`../<dir>`) when the next session has to find it.
- The code wins. A doc explains intent; it does not define behaviour. Where a doc contradicts the
  code, the doc is stale: fix it in the same change that found the conflict, and bump `verified:`.
- A change that alters behaviour, an invariant or an entry point a doc describes updates that doc
  in the same commit. Docs are the layer that historically slipped: code moved, docs went wrong.
- A path written in a doc names a file that exists; the post-edit hook warns about one that does
  not. A paragraph or list item that must name a path that is gone or not yet there carries
  `[no-check: <reason>]`; closed records (proposals, decisions, findings) are exempt by policy.
  The check does not read a placeholder (`NNNN`, `YYYY`, `*`, or a `<slug>`, `{a,b}` or `$VAR`
  token) or an elided path (a `...` segment, as in `src/.../X.kt`) as a path, so those need no marker.
  A moved paragraph leaves a pointer behind.
- Write files that contain apostrophes or backticks with the Write or Edit tool, not a Bash heredoc
  (`docs/hatchery/reference/claude-code-on-windows.md`, Shells). The `git-guard` hook reads
  quoted text and heredoc bodies as data, so text that only mentions a git command is not denied
  unless the command line hands it to a shell.
