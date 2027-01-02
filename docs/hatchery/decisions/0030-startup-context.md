# 0030. Startup context: a generated pointer map for the split handoff; size limits guide, they do not block

Date: 2026-12-04
Status: accepted (the owner confirmed the wording of item 2's state words, the suffix and the marker line, and kept the 5 MB check hard, 2026-12-04)

Record: proposal `../../design/proposals/0030-startup-context.md`, `../../design/proposals/0030-critic-review.md`
(nine objections, answered in the proposal), build plan `../../design/proposals/0030-build-plan.md`.
The contract (shapes, script, messages, the size checks changed, skill text, migration) is the
sibling [0030-handoff-map.md](0030-handoff-map.md). Supersedes in part seven ADRs (item 14).

## Context

Measured 2026-12-04 with `claude -p "/context"` (the finding of that date,
`../../findings/2026-12-04-claude-code-startup-context.md`): an `@path` line loads its target in full at launch at every hop, a backticked
path loads nothing, and a file under `.claude/rules/` without `paths:` loads every session. The
split handoff of ADRs 0014 and 0015 imports every stream, so one adopter with 30 streams starts
58k tokens heavier (141,408 bytes; about 2.4 bytes per token), three others 3 to 4k, and every
subagent launch pays it again. The line caps held and the tokens did not: that adopter's largest
stream is 40 lines and 43,397 bytes. Three smaller always-loaded costs: `.claude/rules/README.md`
(369 tokens), `usage-gating.md` (2,302 bytes) and `model-routing.md` (1,806 bytes).

The owner decided the same day: the shape is fixed in Hatchery first; the HOLD and STOP step
tables may leave the always-loaded rule; on the critic's blocking objection, "We never want a hard
bind to refuse a push. What we want is guidelines that tell us when to split up files."; and, asked
about the caps that already existed, "Yes, make the existing caps guidelines too. The goal is never
to block pushes. It's always to guide future work to improve the workflow in the repo." The
critic's nine objections and what each changed are in the proposal. Not verified here: whether
tool-read content survives a compaction (assumed not).

## Decision

What loads at start is what every session acts on; the rest is one named file away. Size limits
guide, they do not block.

1. The map points, it does not import. In the split shape `docs/HANDOFF.md` ends in a marker line
   and a generated block: one line per stream, the backticked path `docs/handoff/<stream>.md`, a
   colon, the stream's summary. The header says to read a stream's file before working on it and
   again after a compaction. The map has no `Updated:` line. Shape and example: sibling, section 1.
2. Each stream carries `Summary: <state>; <clause>` in its first six lines. The state is one of
   `active`, `waiting on owner`, `blocked`, `idle`; the clause says what the stream is for or what
   it waits on, not what is in flight. It is the single source: nobody writes a map line by hand.
3. `.claude/hooks/handoff-map.js` generates the block from the stream files: sorted by name, a
   blank line between lines (neighbouring changes then merge clean), `?` for a stream without a
   valid summary, and the suffix ` [owner question]` for a stream with a non-empty `Waiting:`
   line, so an owner question in an active stream shows at start with nobody having to say so.
   Run by the post-edit hook after an edit of a handoff file, by the `commit` skill before a
   commit touching `docs/handoff/`, and by hand: the marker line names the command. Sibling, section 2.
4. The map is checked and nothing about it refuses. `policy.js --claude-check` (and the script's
   own `--check`) prints a `WARN` for a stream whose generated line is not in the map, for a
   missing or malformed summary, and for stray text below the marker. A stale line means an edit
   made past the hook and the `commit` skill; it misleads no session beyond the next hooked edit,
   and refusing it would cost a commit and a second pusher launch for one line.
5. The principle, for Hatchery and every tree that takes the base. A limit on the size or length
   of a file, or on what loads, is a guideline. Crossing it prints one `WARN` line naming the
   file, its size against the guideline and what to do next (trim, split, move to a skill, a
   finding or a reference file, or state a reason); it changes no exit code, stops no push and
   blocks no edit. The pusher quotes every `WARN` in its report and pushes; whoever reads the
   report fixes it in a following commit or records it once as an idea. `FAIL` and a stopped push
   are kept for what is not a size (sibling, section 8). The rule is stated here and in the size
   section of `.claude/rules/docs.md`; no always-loaded text is added for it.
6. New guidelines. A stream: trim at 6,000 bytes, split at 12,000 or when still over 6,000 after
   the trim. What `docs/HANDOFF.md` loads, itself plus every file its `@` lines reach: 6,000
   bytes, the hook saying so from 4,800; this also bounds the stream count, about 30 at
   full-length lines and 50 at usual length, and that is intended. A summary: 120 characters. The
   guideline text (when to trim, what moves where, when and how to split) is the new
   `.claude/skills/handoff/size.md`, in the sibling's section 5. ADR 0023's argument, that a file
   which does not load costs only its reader, is accepted; a state file nobody trims becomes a log.
7. Existing size checks become guidelines; the sibling's section 4 names each with file, line, old
   and new text: a handoff file's 40 lines; the handoff's 120 together; a doc over 300 lines
   without `[length: <reason>]`; `CLAUDE.md`'s 40 and the 190 it loads; the agreement's 150
   (harness case `A1`). `--cap-check` exits 1 only when it cannot run or read. `--claude-check` is
   split: its size lines warn, its structure lines (a section neither imported nor replaced, an
   unresolved import) still fail. The marker and `edit.capExempt` keep their meaning and now
   silence a warning; no key in `policy.json` makes a size refuse. Two scopes follow what loads:
   the map's 40 counts its hand-written lines, and the 120 is not counted for a map with the marker.
8. The older form keeps its meaning (ADR 0013). A map without the marker is read by its
   `@handoff/` lines as today, and gets the loaded warning, which names the migration. A marker
   map may keep an `@` line for one small fixed file. The base's skills write the marker form only.
9. `@docs/HANDOFF.md` stays in `CLAUDE.md` in both shapes. Subagents receive the map, not the
   streams, which they were told not to follow; the `brief` skill says a brief names the stream
   file when the task needs its state.
10. `.claude/rules/README.md` moves to `docs/hatchery/reference/claude-rules.md` (`verified:`
    frontmatter, an index row); `decant` and `adopt-hatchery` name the new path. Nothing outside
    `.claude/rules/` loads by itself, so the move does not rest on `paths:`. Harness case `A3`
    (Hatchery only, as `A1`): every `.claude/rules/*.md` opens with frontmatter holding `paths:`.
11. `.claude/agreement/usage-gating.md` keeps the rule: the two meters and `/usage`; thresholds in
    `policy.json`; the gate refuses launches, and a `SendMessage` that would resume or message an
    agent, from HOLD and never blocks Bash; from HOLD no new subagents or tasks, in-flight agents
    finish, the `handoff` skill, a commit from the main session; what follows per meter is in
    `.claude/skills/handoff/hold.md`, read at the first deny; lifting is the owner's grant; the
    `n/a` line and the one on an account with no 5-hour meter. About 1,300 bytes. The three rows
    move word for word to `hold.md`, under a precedence line for projects that replace the section.
    Two more pointers, so that ADR 0022's wait does not depend on one: the default
    `usage.holdAdvice` ends "what follows per meter: .claude/skills/handoff/hold.md.", and the
    skill's step 1 names it.
12. `.claude/agreement/model-routing.md` keeps the intro rule, the cost ratio and a table of task,
    agent and model, with the critic's override note in its task cell; about 1,100 bytes. The
    "Why" column and the effort pin go to `docs/hatchery/reference/model-routing.md`.
    Amended 2027-01-01: the agreement file also carries the effort column and the rule for a
    `coder` launch at high, because the coordinator needs both at launch. The reasons stay in the
    reference entry. The cost ratio moved to the reference entry the same day, and the critic's
    override note became the Fable launch rule.
13. Promised surfaces (ADR 0013): the handoff row is rewritten as the sibling's section 7 gives it.
    The state words, the suffix, the marker line, the generated line and the script's flags are
    promised from the first adopter's migration; no size figure and no warning's wording is. In
    the two check commands `FAIL` means stop and `WARN` never does. `holdAdvice` keeps its key.
14. Supersessions. 0014: the `@handoff/` lines as the only index, the 40 and the 120 as hard caps,
    items 4 to 7 where they describe them, and its Deferred items on compaction and on a reader
    that does not inline imports; the single file and the hashless `Updated:` line stand. 0015:
    item 4 (the index stays `@` lines) and item 7 (the caps do not move). 0016: the 40, the 190
    and `A1`'s 150 as refusals; names, imports and ownership stand. 0023: item 3's pusher `FAIL`
    and "the handoff caps and the `CLAUDE.md` caps stay hard"; the threshold, the question and the
    marker stand. 0013: the handoff paths row. 0022: where the rows live. 0002: the line placing
    `rules/README.md` in `.claude/rules/`. The build closes the idea of 2026-10-16 on import residue.
15. Migration per sibling, and what in an adopter can still make a size refuse: sibling, section 6.

The owner's answers, 2026-12-04, to the two questions this record put:
- The wording a person reads in every split handoff is confirmed: the four state words `active`,
  `waiting on owner`, `blocked`, `idle`, the suffix ` [owner question]`, the marker line as the
  sibling gives it. An example line: `` - `docs/handoff/migration.md`: active; splitting the engine
  into module repositories [owner question] ``.
- One size stays a refusal, confirmed: a commit adding a file over 5 MB (pusher check 6). A pushed
  blob stays in history for good and a dump is where personal data hides from the privacy scan, so
  a warning read after the push guides nothing.

Deferred, each with its trigger:
- A `pre-commit` git hook running the script for editors without Claude hooks: the first week in
  which a pusher report carries a stale-line `WARN` twice for the same stream.
- Whether `paths:` on `.claude/rules/docs.md` holds from a git worktree: the first `/context` run
  from one; the answer goes in `docs/hatchery/reference/claude-rules.md`.
- The deny printing the whole row for the tripped meter: the first HOLD at which a session stops
  instead of waiting although three pointers name `hold.md`.
- A byte measure for what `CLAUDE.md` loads: the first tree over 4k tokens there with no `WARN`.

## Consequences

- A split project's session starts with one line per stream, and a subagent launch costs the
  same amount less: about 1.1k tokens saved in a single-file tree, 4.5k with three streams, 56k with 30.
- A session no longer sees at start: stream text (it sees the line, and the rule to read the file
  is on the map); the per-meter HOLD and STOP steps (acted on only after a deny, which now names
  the file); why each agent has its model; how to write a rule file.
- No push stops for a size. Guidelines do not bind: if files grow anyway the warnings in the
  pusher's report are the only pressure, by the owner's choice; the third prediction reads it. A
  project departure that only reported a size instead of refusing it has nothing left to differ on.
- Costs: one script; a post-edit step that rewrites a file the agent did not edit; one more line
  per stream; changed text and one changed exit code in `--cap-check`; a promised grammar.
- Supersede when Claude Code gains a lazy or summarising import (the map imports again), or when
  warnings are shown to be ignored.

Predictions (the trigger scan reads these; an outcome is recorded on the line):
- Prediction, check when the first split adopter has migrated: its handoff loads under 2,500 tokens.
- Prediction, check by 2027-03-04: no stream in a migrated adopter is over 12,000 bytes.
- Prediction, check by 2027-03-04: no size `WARN` names the same file in pusher reports more than
  four weeks apart; if one does, warnings alone do not guide and this ADR is reopened.
- Prediction, check by 2027-03-04: no finding records a session that worked a stream without
  reading its file, or a HOLD at which a session stopped instead of waiting.
