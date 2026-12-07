# 0031, sibling: the edits, the template check, the `workshop` skill and the never file

Companion to [ADR 0031](0031-template-and-workshop.md). Implementation spec; the ADR is the
decision. Paths are this repository's. Source text for what moves between skills is commit
`7f4624f`. Node built-ins only in every script (ADR 0013, group `F`).

## 1. The edits

| # | File | What changes | By |
|---|---|---|---|
| 1 | `.claude/skills/decant/SKILL.md` | The step that empties `docs/ideas/`, `docs/operator/` and `docs/findings/` and the step that resets `docs/reference/` go; the `docs/design/` step keeps only the provenance ADR and its index line; steps renumbered with every cross-reference to them; the commit body no longer lists what was removed | tester |
| 2 | `.claude/skills/adopt-hatchery/SKILL.md` | Its skeleton step no longer resets the two index tables or drops rows: the template's are at their header rows | tester |
| 3 | `README.md` | The first prompt's step two loses the reset, clear and delete clauses; "What this is" calls `docs/` the skeleton a project fills and names the `workshop` skill; a section "Developing the base". Wording the owner approves before it is committed | tester |
| 4 | `.claude/skills/triage/SKILL.md` | Step 2 goes whole (the block, its notes, the add block) to section 3's `queue.md`; later steps renumbered; the report step loses step 2's lines; "In Hatchery such a file is read like any other" goes. Step 1's directory test stays | tester |
| 5 | `.claude/skills/carry-back/SKILL.md` | The description and the opening lose the Land half; "Land (in Hatchery)", the PR 1 paragraph and the two rules that are Land's go to section 3's `land.md`; in their place a short section "What the base does": the landing and decline commit forms, the refusal texts, the `Base-idea:` notice of ADR 0031 item 7. Send step 5's sentence about `docs/reference/claude-swap.md` goes with edit 10 | tester |
| 6 | `.claude/skills/update-from-hatchery/SKILL.md` | Step 8, one sentence: "the base holds it as its own idea" becomes "the base has filed it". No command changes | tester |
| 7 | `.claude/skills/brainstorm/SKILL.md` | "After an update from the base", item 6 and the closing paragraph: "Hatchery's triage" becomes the base's queue and "beside Hatchery's" becomes "beside the base's workshop", in the prose and in the two printed sentences | tester |
| 8 | `.claude/rules/docs.md` | Queues: "Hatchery's triage lists it" becomes "the base's queue lists it". Content rules: the sentence of ADR 0031 item 8 on shipped records; "decant resets both" goes | tester |
| 9 | `.claude/skills/adr/SKILL.md` | A section "Redact" after "Amend without superseding", ADR 0031 item 4 word for word. Step 3: a Migration table's rows as item 8 says. Step 1 is not edited | tester |
| 10 | `docs/reference/claude-swap.md` | `git mv` to `docs/hatchery/reference/claude-swap.md`; its row leaves `docs/reference/README.md` and joins `docs/hatchery/reference/README.md` | tester |
| 11 | `docs/hatchery/reference/workshop.md` (new) | What a workshop is: a repository of one's own, the base's clone inside it as an ignored `hatchery/`, the practice adopted with the README's third prompt; what lives there (the base's ideas, findings, proposals, handoff, the records of how that base is run); that a project's carry-back branch and its ideas for the base are read from there; the `workshop` skill as the procedure. `verified:` and `source: observed` | architect |
| 12 | `docs/hatchery/reference/claude-code-on-windows.md` | The section "npm on this PC" goes (a reference entry is living text: an ordinary edit); `verified:` bumped | tester |
| 13 | `docs/hatchery/decisions/` | The redactions ADR 0031 item 5 authorises, each only on the report that its tree has executed the row, with the marker line of item 4 | tester |
| 14 | `docs/HANDOFF.md` | The fixed text: the four sections; Now says this is the template, that a project writes its own handoff at decant, and that work on the base is recorded outside this repository (`docs/hatchery/reference/workshop.md` once edit 11 exists); Next is the README's first prompt; the last two sections `none` | coordinator |
| 15 | `docs/findings/*.md`, `docs/ideas/*.md`, `docs/design/proposals/NNNN-*.md` and its index rows | `git rm`, after the workshop holds the same blobs. The ideas go in a commit the coordinator makes itself, quoting the owner's words with their date (`.claude/rules/docs.md`, Queues) | runner; coordinator |
| 16 | `.claude/hooks/test-hooks.js`, `.claude/hooks/fitness.json` | Section 2. The sample account label of case S30 becomes a neutral one | coder |
| 17 | `.claude/hooks/policy.json` | `usage.pool` to `null`, the value a decant starts from: the only session rooted here is a push session, which needs no pool advice | coder |
| 18 | `.claude/skills/workshop/` (new) | Section 3 | tester; coder |
| 19 | `.claude/hooks/privacy-scan.js`, `.claude/hooks/test-hooks.js`, `0018-privacy-scan.md` | Section 4: the never file per clone, its harness cases, one row in the contract's table of surfaces (an addition; ADR 0018 carries the `Amended by 0031` line) | coder |

Not edited: `ownership.json` (no class changes; every new file sits under an existing base-owned
entry); the agreement files; the `handoff` skill; the `Record:` and `Evidence:` lines of accepted
records, and ADR 0011's path to `claude-swap.md` (ADR 0031 item 8 covers them).

Order: 14 first and alone (it needs no other edit). Then 19, after which the owner fills the
clone's file, so every later commit of this list is scanned against it. Then 15, only after the
workshop's copies are committed. Then the text edits and 16 to 18 in any order, one writer at a time. Checks at the end:
`node .claude/hooks/test-hooks.js` passes, `TP1` included; `node .claude/hooks/ownership.js
--check` prints nothing; the two lines of pusher check 7 print no `FAIL`; `node
.claude/hooks/queue-list.js <dir> --check` exits 0 for the three queues; a decant by the edited
skill in a scratch clone deletes nothing and leaves both index tables at their header rows.

## 2. The check `TP1 template`

In `.claude/hooks/test-hooks.js`, a group `TP` of its own (the coder confirms the letters are
free), read through `.claude/hooks/fitness.json` like group `F`:

```
"template": { "empty": ["docs/ideas", "docs/operator", "docs/findings", "docs/reference",
                        "docs/design/proposals", "docs/design/decisions"] }
```

- Runs only in a tree that is Hatchery by the `adr` skill's test and whose config has the key:
  `SKIP TP1 template: hatchery remote or base line` in any other tree, `SKIP TP1 template: no
  template key` without the key. A project keeps the key it received and never runs the check.
- Pass: for each listed directory, `git ls-files -- <dir>` prints `<dir>/README.md` and nothing
  else, and `git ls-files -- docs/handoff` prints nothing. Exempt: an idea file that a `skip`
  entry of the same config names in its `idea` field, so the fitness contract's own lift (ADR
  0013) still works here.
- Not checked: the text of `docs/HANDOFF.md`. A session rooted here at HOLD rewrites it with the
  `handoff` skill; that it is back to the fixed text before a push is the reviewer's item.
- Lines, in the contract's form: `PASS TP1 template`; `FAIL TP1 template: <path> is development
  state; from .claude/hooks/fitness.json template; lift: move it to the base's workshop, a skip
  entry (coordinator, one push, named in the commit message), or, for a base developed in place,
  remove the template key`. A config error (the key not an object, `empty` not a list of
  strings, a listed directory that does not exist) fails in the same line and never exits 2.
- Cases, each in the scratch tree like the post-edit cases: the real tree passes; a scratch tree
  with one finding fails and the line carries `lift:`; the same with a `hatchery` remote skips;
  the same without the key skips; an idea named by a `skip` entry passes; a file under
  `docs/handoff/` fails. `--only TP` selects them.

## 3. The skill `.claude/skills/workshop/`

Base-owned, name-free: it names no workshop, no sibling and no machine. Description: making a
change to the Hatchery base from its workshop, reading the sibling queue, landing or declining a
carry-back, filing a sibling's idea; use only in a repository that holds the base's clone at
`hatchery/`.

`SKILL.md`:

- The gate, first step, in Bash from the session root:
  `[ -e hatchery/.git ] && ! git -C hatchery remote | grep -qx hatchery && ! grep -rqE "^Hatchery base: [0-9a-f]{7,40}" hatchery/docs/design/decisions/`.
  On failure print `workshop: no base checkout at hatchery/; this skill runs only in a base's
  workshop` and stop.
- Set-up, once per workshop: one PostToolUse entry in the workshop's own `.claude/settings.json`
  (the mixed file; the entry is the project's) running `post-edit-nested.js`; `Test command:` in
  the workshop's `CLAUDE.md` set to `node .claude/skills/workshop/check.js`; a replacement section
  for `this-agreement.md` saying that here a fix to a base-owned file is made in `hatchery/<path>`,
  never in the installed copy, with its departure row.
- The two copies. The workshop's `.claude/` and `docs/hatchery/` are its installed copy, at its
  base line, and govern the session; the base's own files are under `hatchery/`. A search for the
  base's text names `hatchery` as its path, since the workshop's ignore line hides it from a
  search of the root. A record that arrived from the base keeps its paths as written and is read
  against `hatchery/<path>`; a new record writes `hatchery/<path>` for a base file.
- What a workshop replaces in other skills, one line each: `update-from-hatchery`, Report, and
  `brainstorm`, "After an update from the base": a defect or a candidate for the base is an
  ordinary idea in the workshop, never titled `For the base: `. `adr`, step 1: the base's records
  are written in `hatchery/docs/hatchery/decisions/`, never in the installed `docs/hatchery/`; a
  record promoted from a proposal takes the proposal's number, and one with no proposal takes the
  highest across that directory and the workshop's proposals and decisions, plus one. `triage`,
  step 1: the scan also reads the Deferred items and `- Prediction, check` lines under
  `hatchery/docs/hatchery/decisions/` and the `FAIL` and `SKIP` lines of the base's harness. The
  pusher: `change.md`, the push step.
- Pointers to the three files below.

`change.md`, the steps of a base change: intake as an idea in the workshop; triage; a proposal and
its review in the workshop for a major choice; the record on the side ADR 0031 item 8 names; the
build under `hatchery/` from a brief that names files by that path and has the agent open the
first with the Read tool, one writer at a time (one brief that edits `hatchery/` is out at any
moment, its files committed before the next); the test command `cd hatchery && node
.claude/hooks/test-hooks.js`; the commit by the committing agent with `git -C hatchery`, naming no
workshop and no sibling outside a landing or filing line; one review of the base's unpushed commit
and the workshop's; the push; then `update-from-hatchery` in the workshop and its base line
bumped. The push step, while the two Deferred changes of ADR 0031 are unbuilt: the base is pushed
only from a session started in `hatchery/`, by that session's own pusher; for a change to a hook,
the status line or `settings.json` that session first exercises the changed file once through its
seam (`node .claude/hooks/test-hooks.js --input <file> <hook>`) and once live, and reports both;
no main session pushes the base. Once they are built, the push is a fresh pusher's single call
`git -C hatchery push origin <checked-sha>:refs/heads/main` from the workshop session.

`queue.md`: the block, notes and add block of `triage` step 2 at `7f4624f`, run from the
workshop's root, with these changes and no other: the checkouts read first are those beside the
workshop (`../*/`), the workshop's own directory skipped by its physical path; `git log main`
becomes `git -C hatchery log main` in both places; the reader is
`"$R/hatchery/.claude/hooks/queue-list.js"`; the skip line for a `hatchery` remote goes (the gate
replaces it); the prose says "beside the workshop". The pass also reports, for each tree a pending
migration row names, whether the row's check holds in that tree's checkout.

`land.md`: the Land steps and rules of `carry-back` at `7f4624f` with `hatchery/` as the
repository: every `git` command takes `-C hatchery` or runs after `cd hatchery &&` in the same
call; the URL of step 1 is read from the sibling's checkout beside the workshop or from the list;
the idea files the change completes are deleted in the workshop's `docs/ideas/`; the push is
`change.md`'s push step. Then "Filing a sibling's idea": the idea is written in the workshop's
`docs/ideas/` against the base files it names, under a title without the prefix and naming no
sibling, or added as an entry to the idea that already says it; after the pass, one empty commit
in `hatchery/` (`git -C hatchery commit --allow-empty`), subject `Base ideas filed`, body one line
`Base-idea: <repo> docs/ideas/<file>` per sibling file, exactly as the queue printed it.

`post-edit-nested.js`, a PostToolUse command that reads the payload on stdin and exits 0 always:

- `tool_input.file_path` under `<cwd>/hatchery/`: the same payload with `cwd` set to
  `<cwd>/hatchery`, piped to `node <cwd>/hatchery/.claude/hooks/post-edit.js`; that script's
  stdout is relayed as it is. The base's own hook then checks the file under the base's own policy.
- `tool_input.file_path` under `<cwd>` that the map `.claude/hooks/ownership.json` classes
  base-owned or mixed, that exists at the base line (`git cat-file -e <base line>:<path>`), and
  whose path is in no row of the departure table: prints as `additionalContext` the line
  `workshop: installed copy; the base's file is hatchery/<path>`.
- Anything else, a payload it cannot parse, or no clone at `hatchery/`: prints nothing.

`check.js`, the workshop's test command, run from its root; lines in the fitness contract's form,
exit 1 on any `FAIL`, last line `workshop-check: <n> lines, <m> FAIL`:

- `drift`: every tracked path that the map classes base-owned or mixed, that exists at the base
  line and is not excluded by `baseExcluded` or `update.exclude`, has the blob of `git rev-parse
  <base line>:<path>`, unless a departure row names it or the map classes it mixed. `FAIL drift:
  <path> differs from the base line; lift: git checkout <base line> -- <path>, or a departure row`.
- `prefix`: no row of `node .claude/hooks/queue-list.js ideas --json` has a title starting `For
  the base: `. `FAIL prefix: <file>; lift: retitle it, an idea for the base is an ordinary idea here`.
- `gate`: the gate of `SKILL.md` holds; `FAIL gate: no base checkout at hatchery/`.

Neither script is in `fitness.json` `deps.paths` today; the coder adds
`.claude/skills/workshop/*.js` to it so the dependency budget covers them.

## 4. The never file per clone

An addition to the scan of ADR 0018 (`.claude/hooks/privacy-scan.js`, `scanSetup`); nothing
written before changes meaning, and a clone without the file scans as it did.

- File: `privacy-never.txt` in the directory `git rev-parse --git-common-dir` prints for the
  repository being scanned, so a linked worktree reads its main checkout's file and the file is
  never tracked, cloned or pushed. Format as the machine's list: one literal per line, `#`
  comments, a leading byte-order mark dropped, absent is empty, unreadable is exit 2 with
  `privacy-scan: cannot read <git-common-dir>/privacy-never.txt (<code>)`.
- Which repository: the one whose commits or working text the scan reads, whichever session
  starts it; for `--text`, the repository at the working directory. A push of a nested clone
  started from an outer session (guard rule 20) reads the nested clone's file, never the outer one's. With `--text` outside any repository there is no file.
- Effect: each line joins the literals of class `word` after the machine's list, with the same
  matching (whole word, any case), the same skip and notice under three characters (the notice
  names `a privacy-never.txt line of this clone`), the same lifts.
- The one difference from the machine's list: the exemption lifts a literal from this clone's file
  only for the repository-name token, and only on a line of the commit message, any line, subject
  included, that matches one of the three promised grammars in full, anchored: `^Carry-back: (\S+)
  carry-back/\S+ at [0-9a-f]{40}$`, `^Carry-back declined: (\S+) carry-back/\S+ at [0-9a-f]{40}: `
  (the name token only; the rest of the line, the reason, stays scanned), `^Base-idea: (\S+) docs/ideas/\S+$`. These are the lines
  ADRs 0019 and 0028 promise to siblings, and each carries a sibling's repository name. The shipped
  skills write them in the body (a landing, `Base-idea:`) and as the subject (a decline), and
  siblings read them anywhere in the message, so no trailer-block placement is required.
- The slug, the decline reason, every other line of the message (a send commit's subject
  `Carry-back: <what changed>` included, which is not the landing grammar) and every file's text
  stay scanned; a literal of the machine's list is never lifted.
- The owner accepted sibling repository names appearing on those lines in the public template's
  history (owner, 2026-12-05), since the names are already public there. An opaque-ID format was
  considered and declined: it is an incompatible change to the line format ADRs 0019 and 0028
  promise.
- Who writes it: the owner, or the main session after asking the owner, as `git.md` of the
  agreement says of the never list; no brief, agent or hook grant.
- Harness, group `PV` (the coder takes the next free ids), each in a scratch repository: a commit
  whose added text carries a listed literal is refused with class `word`; the same commit with no
  file passes; a linked worktree of that repository is refused by the same file; a commit message
  line `Base-idea: <literal> docs/ideas/x.md` (and each of the other two full grammars) passes,
  the name token being exempt on a full-grammar line anywhere in the message, the body and the
  subject included; a real-shape landing (the `Carry-back:` line in the body paragraph, a blank
  line, then trailers) passes; a real-shape decline subject passes for the name token, while the
  literal in its reason still hits; the same literal in the slug, or in a send commit's subject
  `Carry-back: <what changed>`, still hits; a line with the prefix but not the full grammar, in the
  body or elsewhere, still hits; an unreadable file exits 2; a nested clone pushed from an outer
  scratch session is judged by its own file.
- Surfaces (ADR 0013): one row in the table of `0018-privacy-scan.md` beside the machine list's
  row, "the never file of a clone", carried by the owner's file, read by the scan. Additive.
