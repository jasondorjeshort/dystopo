# 0031. The template and its workshop: Hatchery carries only what a project receives

Date: 2026-12-05
Status: accepted, superseded in part by 0034 and 0037
Superseded in part by [0034](0034-push-from-the-workshop.md), 2026-12-06: the two deferred changes
are built and the base is pushed from its workshop's sessions (item 10's clause on where it is
pushed from; the first Deferred entry, both changes with its "until then" clause). Everything
else stands: the worktree and publishing deferrals, and the reviewer's reading for names.
Superseded in part by [0037](0037-downstream-skills-by-direction.md), 2026-12-08: item
6's one gated skill is three (workshop, pull-from-downstream, push-to-downstream). The gate, the
set-up, the two copies and item 7 stand.

Record: a proposal and its critic review (three blocking, nine serious and four minor objections,
all answered; two accepted with a change), kept in the base's workshop, outside this repository,
as item 2 says such records now are. The edits file by file and the three contracts:
[the sibling](0031-template-edits.md). Supersedes in part ADRs 0002, 0016 and 0017 (what `decant`
empties and deletes), 0019 (items 1, 4 and 5: where the base's side runs and where a sibling's idea
is filed), 0026 (the rows of a Migration table), 0028 (item 5 and default 7.4: who lists and
files; what carries the `Base-idea:` line) and 0029 (items 1, 4 and 5: who reads the list, and
"beside Hatchery"). Amends ADR 0018 by additions (item 10). Authorises redactions (item 5).
Everything else in those records stands; where one names Hatchery's triage it now reads the
base's queue. The owner decided the direction and chose among the options on 2026-12-05.

## Context

Hatchery's tree held two things: the practice a project receives, and the working state of
developing it (findings, ideas, proposals, a handoff full of the maintainer's other repositories).
The `decant` skill deleted the second kind in every new project, and no update ever carried it.
An audit on 2026-12-05 (a finding kept in the workshop) found more: shipped records whose
migration tables name the maintainer's sibling projects with their internals, and a shipped
reference entry carrying one machine's settings. The docs rule sent provenance to "closed
records", though the records under `docs/hatchery/` reach every project at every update. The
owner's direction: what belongs to developing the base moves out to a workshop, a repository
around the base's clone ("this means the decant need no longer mention it. The same may apply
elsewhere to moved things"), and whoever edits Hatchery does so through it.

Verified for the proposal and by its critic. Every record here is cited by a shipped file or by
a record that is, so none can leave without a pointer file at a promised path (ADR 0016, item
7). `post-edit.js` takes its root from the payload's `cwd` and `policy.js` reads the policy
beside the script, so a hook started from an outer root checks nothing under a nested clone but
can be handed it. Reading a nested clone's file with the Read tool loads that clone's
`CLAUDE.md`, its imports and its matching rule. Guard rule 20 scans a nested repository under
the union of the session repository's privacy section and its own. No commit on `main` has yet
carried a `Base-idea:` line. Two migration tables hold rows some trees have not executed. A
reviewer read the scan for item 10: a never-list hit refuses the push, the list is one per
machine, and sibling names are already in this repository's history.

Not taken. Moving the records about running the base, with pointer files: churn for no reader.
Leaving the records as they read: the names go on arriving in every project. A skill only the
workshop holds: the working text of a public base becomes private ("for anyone else to do it, the
repo must be public", the owner). Publishing the workshop's records: not reversible. Sibling names
in the machine's never list: siblings name each other, so each would need allow entries, which
the union then carries into a push of this repository from a workshop session.

## Decision

1. **The rule.** Hatchery carries a file only when a project that decants or adopts receives it
   and reads or runs it; whatever records, plans or performs the development of the base lives in
   the base's workshop. Three tests, in order. Path: the file is in the base-owned or mixed set of
   `.claude/hooks/ownership.json`, or is part of the skeleton a decant keeps (the root files,
   `docs/README.md`, the directory READMEs, the handoff, this tree's own `policy.json`). Reader:
   every procedure in it has a reader in a project; item 6 is the one exception. Subject: it
   states no fact about the maintainer's machine, accounts, sibling projects or experiments.
2. **The template's own directories rest empty.** `docs/ideas/`, `docs/operator/`,
   `docs/findings/`, `docs/reference/`, `docs/design/proposals/` and `docs/design/decisions/` each
   track `README.md` alone, the two index tables at their header rows; `docs/HANDOFF.md` is a
   fixed text that says this is the template and that work on the base is recorded outside this
   repository. What they held moves to the workshop unchanged. A fitness check, `TP1 template`,
   keeps it so (the sibling, section 2), so `decant` and `adopt-hatchery` lose their resets.
3. **No record moves.** No path under `docs/hatchery/` is renamed or removed, so nothing here is
   an incompatible change to a promised surface (ADR 0013) and no tree migrates: each takes this
   by an ordinary update. Added: `docs/hatchery/reference/claude-swap.md` (moved in from
   `docs/reference/`; ADR 0011 and the usage gate rest on it) and
   `docs/hatchery/reference/workshop.md` (what a workshop is and how to build one).
4. **Redact, a third kind of edit to a record**, beside Supersede and Amend in the `adr` skill: a
   tree's name, an account or a fact about a machine leaves the body of a shipped record; the line
   `[redacted: <what kind of text>; ADR NNNN]` replaces it; an ADR authorises each redaction by
   naming the file and the lines; nothing else in the body changes. A migration row is redacted
   only after the tree it names has executed it, shown by the row's own check or stated end state
   run in that tree's checkout; a pending row stays as it reads.
5. **Redactions authorised here**, lines as at commit `7f4624f`: `0016-migration.md`, the four
   rows under the header at line 175; `0017-queue-directories-list-on-demand.md`, the per-tree
   text of item 9 (lines 110 to 119); `0025-wave-lead.md`, the row at line 128 (moot: ADR 0027
   withdrew the mechanism); `0026-brainstorm-contract.md`, the rows at lines 235 to 237; each when
   its trees have executed it and not before. Not authorised: any rewording of ADR 0018 (the
   owner, 2026-12-05: it is left as it reads). A redacted row is kept as it read in the workshop.
6. **The base's side ships as one gated skill, `workshop`**: how a change to the base is made
   from a workshop, the sibling queue (`triage` step 2, which `triage` loses), the landing and
   declining of a carry-back (Land, which `carry-back` loses), the filing of a sibling's idea, the
   sentences of other skills a workshop replaces, and two scripts. Its first step requires a
   clone at `hatchery/` under the session root that is Hatchery by the `adr` skill's test; anywhere
   else it prints `workshop: no base checkout at hatchery/; this skill runs only in a base's
   workshop` and stops. A workshop receives the skill by its own update. Contents: the sibling,
   section 3.
7. **What a sibling reads does not change.** The landing and decline commits keep their form.
   The line `Base-idea: <repo> docs/ideas/<file>` stays a line in a commit on `main`; since the
   idea file is now written in the workshop, the line rides on one empty commit per filing pass,
   subject `Base ideas filed`, one line per sibling file, as a decline already rides on one.
8. **Records from now on.** A decision a shipped file cites, or that changes what a project
   receives or must do, is recorded here; a decision about how one base is developed is its
   workshop's own. The `adr` skill's step 1 is unchanged; a workshop allocates this directory's
   numbers as the skill's list says, so this directory may lack a number, as it lacks 0003, 0005
   and 0024. A new record's Migration table has one row per kind of tree (decanted, adopted, on a
   base older than a named commit); where no such row can carry an instruction one tree needs,
   a row may name that tree by its role, without its internals, and is redacted once executed.
   `.claude/rules/docs.md` gains: a record under `docs/hatchery/` ships to every project, so it
   names no sibling, account or machine; provenance belongs in the workshop's records and in
   commit messages. A `Record:` or `Evidence:` line here that names a proposal or a finding names
   a file kept in the base's workshop.
9. **What a person reads.** `README.md` gains a section "Developing the base" and loses its first
   prompt's clauses that reset, clear and delete; these and the handoff's text in the owner's words.
10. **A never file per clone**, so that names can be refused in one repository without being
    refused in every repository on the machine: `privacy-never.txt` in the common git directory
    of the repository whose commits are scanned, the machine's list's format, its lines added to
    the `word` class; never tracked, shared by the clone's worktrees, the owner's file like the
    machine's list. Its literals do not hit on the three commit-message lines a sibling reads
    (item 7), which carry a sibling's name by design. Contract: the sibling, section 4. It is the
    first edit built after the handoff's. What is listed is the owner's action: a workshop's own
    name in the machine's list (its text writes `<repo>`, so no allow entry follows), the
    siblings' names in this clone's file. Until it is built and filled, this repository is pushed
    only from a session started in its clone, and the reviewer reads every commit for names.
11. **Build.** By the sibling's table; one review of the unpushed range; the harness passes; a
    scratch decant from the result deletes nothing.

Deferred, each with its trigger: rule 20 scanning a nested repository by its own privacy section
alone when the session repository is not its origin, and the pusher following a nested
repository's own rules (both: the first base changes after this one; until then the template is
pushed only from a session started in its own clone, the owner's "for now"); a worktree of the
template for a second writer (two base changes that must be built at once); publishing a
workshop's records (someone outside asks to contribute and the shipped skill does not serve them).

## Consequences

- A stranger who decants meets no line of the maintainer's working state; `decant` deletes
  nothing; `triage` is shorter in every project by the block only the base ran. A fork gets the
  working text of the base's side, versioned with the reader its queue calls, with no workshop's
  records public. Any project gains a never list of its own.
- Costs. The evidence behind a base decision is no longer public: a record's Context must carry
  what was verified. Every project carries one skill it never runs; the rule has that one
  exception. A change to how the base is run is a base change, with its review, push and update.
  Some names stay in shipped records until their trees have executed their rows, and all stay in
  this repository's history. A name on one of item 7's lines is checked by the reviewer alone. A
  base developed in place, without a workshop, must lift `TP1`.
- To maintain: `TP1` and its key, the `workshop` skill and its scripts, the Redact rule, the file.
- Supersede when a workshop's records are published, or the push moves into workshop sessions.

Predictions (the trigger scan reads these; superseding this ADR records each outcome first):
- Prediction, check by 2027-06-05: no commit on `main` after the one that lands this record
  carries a workshop's repository name, or a sibling's name outside the name token of a line of
  the commit message matching in full one of the three grammars of `Carry-back: `, `Carry-back declined: ` or
  `Base-idea: ` (edits record, section 4).
- Prediction, check by 2027-03-05: the two deferred changes to the pusher and to rule 20 are
  built, and the template is pushed from workshop sessions.
- Prediction, check by 2027-06-05: no migration row is pending in a record here, or each pending
  one has its reason recorded in the workshop.
- Prediction, check when the first decant after this record's build runs: it deleted nothing and
  left each project-owned directory with its README alone.
