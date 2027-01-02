# 0037, sibling: the three skills, the resolver, the list's move, the fan-out, the sweep, the build

[length: its length is the exact names, line forms, states and checks a build and a wave need]

Companion to [ADR 0037](0037-downstream-skills-by-direction.md). Implementation spec; the ADR is the
decision. Paths are this repository's. A name in backticks is copied as written. "The update" is
the `update-from-hatchery` skill, and its step numbers are that skill's. `<sha>` is the tip of the
base's pushed `main`; `<dir>` a downstream project's checkout; `<project>` its name as the
resolver found it; `<Branch>` the branch its `CLAUDE.md` names on the `Branch:` line; `<T>` the
commit a worktree is cut from (section 4). Every sha is written out in `git worktree` and `git
commit` (guard rule 19), and every patch command runs in Bash, never PowerShell.

Superseded in part by 0040 (`0040-rowed-conflict-is-folded.md`), 2026-12-17: in section 5, item 5,
a rowed entry at a stop is no longer settled by HEAD's whole file but by the fold, then the
probes, a script that fails one going back to HEAD's; and in its Order, projects with a row on a
script the range changes are launched one after another. The rest stands.

Amended 2026-12-18, with ADR 0038's amendment line: section 4 gains the row for an unpushed `WIP:`
tip, after `level`; section 6's `stale` gains its second cause, the cut point, as 0038 records it.
Section 4's row also refuses an unpushed tip whose subject starts `Update from Hatchery` (the
project's own update, which the cut-point test cannot see amended away, or a merged wave's).

Amended 2027-01-01, in sections 2 and 4 only. Section 2: a linked worktree beside the workshop gives
no `ok` row, since it was read before the list and stood for its repository in place of the real
checkout; where its main checkout is not read either, a `bad` row names that checkout. A `.git` file
git cannot follow, in a listed directory too, is a `bad` row. Both reasons are new; the kinds and
columns are not. Section 4: of several checkouts of one repository the first with a local
`hatchery-update` branch stands for it, so a checkout without the branch no longer hides one that
holds it. Where an earlier checkout holds the branch too, a merged leftover included, an update
prepared in a later one still shows only as `it pulls`. With no such branch, the first that has a
`<T>`, as before.

## 1. The split

Every path is under `.claude/skills/`.

| Today | Becomes |
|---|---|
| `workshop/SKILL.md` | stays: the gate, the set-up, "The two copies", what a workshop replaces, Files (which lists `downstream.md` and names the two other skills). Its description loses the queue and landing words |
| `workshop/change.md` | stays. Step 1 points at `pull-from-downstream` for a project's request; step 4 says "no downstream project"; step 7 points at that skill's `land.md`; a step 11 is added (section 4) |
| `workshop/check.js`, `workshop/post-edit-nested.js` | stay where they are: no harness or fitness path moves |
| `workshop/queue.md`, from its start down to the line that sets `S`; the list's grammar; the add block; how a project is named | `workshop/downstream.md` (section 2) |
| `workshop/queue.md`, the two listings and what each line means | `pull-from-downstream/SKILL.md` |
| `workshop/queue.md`, the migration-row paragraph | `push-to-downstream/SKILL.md`, in the status pass (section 4) |
| `workshop/land.md` | `pull-from-downstream/land.md`: pointers and the term changed, nothing else |
| none | `push-to-downstream/SKILL.md` (sections 4 to 6) |
| `update-from-hatchery/SKILL.md`, `handoff/SKILL.md` | one paragraph and one step (section 7) |
| `commit/SKILL.md`, Pushing | one sentence (below) |

`workshop/queue.md` and `workshop/land.md` are deleted in the same commit.

The gate. Each of the three `SKILL.md` files opens with a section `## The gate` whose fenced
command is the one `workshop/SKILL.md` holds today, the same bytes in all three. The line printed
on failure starts with the skill's own name: `<skill>: no base checkout at hatchery/; this skill
runs only in a base's workshop`. A new case in harness group `WK`, under the group's next free id,
reads the first fenced block under that heading in each file and fails unless the three are equal.

Descriptions (frontmatter, one line each):

- `workshop`: `Base's workshop only: make a change to the Hatchery base from its workshop, from
  intake to the push and the update that follows. Use only in a repository that holds the base's
  clone at hatchery/; anywhere else its first step stops.`
- `pull-from-downstream`: `Base's workshop only: read what downstream projects send the base
  (carry-back branches, ideas titled For the base), land or decline a carry-back, file an idea.
  Runs no git pull. Use only in a repository that holds the base's clone at hatchery/; anywhere
  else its first step stops.`
- `push-to-downstream`: `Base's workshop only: report how far each downstream project is behind
  the base and, on the owner's word for that wave, prepare the base's update in a worktree of each
  on the branch hatchery-update. Runs no git push and is not a request to push. Use only in a
  repository that holds the base's clone at hatchery/; anywhere else its first step stops.`

The sentence about pushing, in three places. In `commit/SKILL.md`, Pushing, after the first
paragraph: "A skill's name is not a request to push: 'push to downstream' names the
`push-to-downstream` skill, which runs no `git push`." In that skill's description, as above. In
its first paragraph, with two more: the owner's request to push the base is never the word for a
wave, and a wave's word is never a request to push; the skill launches no `pusher`.

## 2. The resolver, `workshop/downstream.md`

The one place the set of downstream projects is found; both skills read it and neither repeats it.
It holds, moved from `queue.md` with the term changed: the opening paragraph on what is read (the
checkouts beside the workshop that hold a base line, the workshop's own directory skipped by its
physical path; then the machine's list) and the list's grammar; the block; the meaning of each
`downstream-list:` line; how a project is named in a printed line and in a tracked file; who adds
an entry, and the add block; the move (section 3).

The block is today's, down to the pipeline that sets `S`, with three changes.

1. Its first line is two settings the caller writes out: `ROWS='<scratchpad>/downstream-rows.tsv'`
   and `CLONE=1` (`pull-from-downstream`) or `CLONE=0` (the status pass). It writes its rows to
   `$ROWS`, replacing the file, prints each `bad` row's text and, while the old list file exists,
   section 3's reminder as its last line; it prints nothing else.
2. Rows, tab-separated, one per line:
   - `ok`, entry, directory, physical path: a project to read. Deduplicated by physical path, the
     first naming kept, as today.
   - `bad`, the line to print: an entry not read. Its reasons are today's.
   - `url`, list line number, entry: only with `CLONE=0`, for a URL entry, which is then not
     cloned.
   - `tmp`, directory: only with `CLONE=1`, once, the directory made by `mktemp -d` that holds the
     clones. The listings block of `pull-from-downstream` removes it at its end unless a project
     reached by URL has a pending idea, exactly as today's block does, and removes nothing else.
3. It reads the list from two files (section 3) and prints with the prefix `downstream-list:`.

`pull-from-downstream/SKILL.md` runs the resolver, then its own block: today's two listings,
reading `$ROWS` in place of `S`, the count `m` being the number of `bad` rows. Its `carry-back:`
and `base-idea:` lines, the two count lines and their meanings are unchanged, word for word but
for the term.

## 3. The machine's list

New file `~/.claude/hatchery-downstream.txt`; old file `~/.claude/hatchery-siblings.txt`. Format,
who writes an entry and from whose sentence, and that no pass prunes it: ADR 0029, unchanged.
First line of a file the add block creates: `# Downstream checkouts the base's workshop reads
besides those beside it. One directory or clone URL per line.`

1. Read. Both files where they exist, the new one first; an entry in both is read once, as a
   directory listed twice already is. A line of the new file is reported as `downstream-list: line
   <n>: <entry>: not read: <reason>`; a line of the old file as `downstream-list:
   hatchery-siblings.txt line <n>: <entry>: not read: <reason>`. A URL with credentials is
   reported without the entry, as today.
2. Write. Only the new file is ever appended to.
3. The move, a block of its own in `downstream.md`, repeated as the first lines of each add block
   (the resolver's and the `brainstorm` skill's). When the old file exists: every line of it that
   is not blank and does not start with `#`, trimmed as the reader trims it, and that the new file
   does not already hold as a whole line, is appended to the new file (created with its first line
   when missing; the owner's last line ended with a newline first when it lacks one). Lines are
   copied as data and never printed. Only when the old file was read and every append succeeded is
   the old file removed, and the block prints `downstream-list: moved <n> entries from
   hatchery-siblings.txt`; zero is a count like any other. A failed append prints `downstream-list: NOT moved: the list could not be
   written (the error is above)`, and a failed read of the old file `downstream-list: NOT moved:
   hatchery-siblings.txt could not be read (the error is above)`; either leaves the old file and
   ends with a failing status, and an add after it refuses rather than append beside a list not
   moved. A read is checked because a read that fails yields no lines, which would otherwise count
   as a move of none and remove the owner's file. No old file: nothing is printed.
4. Who runs the move. A coordinator, never a subagent: inside an add, or alone when the resolver
   printed its reminder, the last line it prints while the old file exists: `downstream-list:
   hatchery-siblings.txt is still there; the coordinator runs the move`. The move adds no project
   the owner did not name, so it needs no new sentence from the owner.
5. A project on an older base that shares the machine. Its closing line says `not listed` until it
   updates, though the new file lists it; its "list this checkout" makes the old file again with
   one line, which rule 1 reads and the next move folds in. No entry is lost in either order.
6. The `brainstorm` skill, "After an update from the base", item 6. The check block reads both
   files and prints `downstream-list: <e>: listed` when either holds the line. The add block is
   the move, then an append to the new file. Its two sentences, which the owner reads, change only
   the term: `For the base: <n> kept here; this checkout is on the machine's downstream list.` and
   the not-listed sentence as it stands.

The fixture, run by the tester with `HOME` set to a scratch directory, results in the build's
report: no file; old only (read, with its name in a `not read` line); new only; both with one
shared entry (read once); a move of two entries, one already in the new file (one appended,
`moved 1`); a move when the new file's last line has no newline; a move that cannot write (old
file kept, failing status); an old file recreated after a move, then an add; a line starting with
`-` and a URL with credentials in the old file (copied, never printed, reported by the reader as
today).

## 4. The status pass

`push-to-downstream/SKILL.md`, first part; `change.md` step 11 says: after step 10, run the status
pass of `push-to-downstream` and report its lines; a wave waits for the owner's word. The pass
launches nothing and can be run alone at any time.

Preconditions, stop at the first failure with `push-to-downstream: stopped: <which>`: the gate;
`git -C hatchery status --porcelain` is empty; after `git -C hatchery fetch origin`, the base's
`main` equals `origin/main` (that tip is `<sha>`, so every commit a project will be given is
public, a filing commit included); the workshop's own base line is `<sha>`, so its installed
update skill is the text at `<sha>`.

What the pass writes in a downstream repository, the whole list: the remote refs of `origin` (one
fetch per checkout), and the removals section 6 allows without force. It adds no worktree, no
branch and no file.

Then the resolver with `CLONE=0`, and per row the first of these that applies:

| Condition | Line after `push-to-downstream: <project>: ` | Who acts |
|---|---|---|
| a `url` row | `not prepared: reached by URL only; its own session updates` | that project's session |
| no `Branch:` line in its `CLAUDE.md`, or no such branch | `not prepared: no branch named by a Branch: line; its own session` | that project's session |
| `git -C <dir> fetch origin` fails | goes on with the local tip; the final line ends ` (origin not fetched)` | nobody |
| neither `refs/heads/<Branch>` nor `origin/<Branch>` contains the other | `not prepared: <Branch> has diverged from its origin; its own session` | that project's session |
| its base line, read at `<T>`, is not a commit in the history of `<sha>` | `not prepared: its base line is not a commit of the base; its own session` | that project's session |
| `<T>` holds no `.claude/hooks/ownership.js` | `not prepared: a first update under ADR 0016; its own session` | that project's session |
| another row is the same repository and stands for it | `not prepared: the same repository as <dir>; it pulls` | nobody |
| a branch `hatchery-update` exists | section 6's line | section 6 |
| its base line at `<T>` is `<sha>` | `level` | nobody |
| `<T>` is the local tip, ahead of a set `origin/<Branch>`, its subject starting `WIP:` | `not prepared: <Branch>'s tip is an unpushed WIP: commit; its own session` | that project's session |
| the same, its subject starting `Update from Hatchery`: an unpushed update commit, the project's own or a merged wave's | `not prepared: <Branch>'s tip is an unpushed Update from Hatchery commit; its own session` | that project's session |
| otherwise, a place for a worktree exists (section 5) | `behind <FROM7>..<sha7> (<n> commits)` | a wave |
| otherwise | `not prepared: no place its checkout or its parent would not list as untracked; the owner` | the owner |

`<T>` is found per checkout, from the `Branch:` line and never from HEAD: after the fetch,
whichever of `refs/heads/<Branch>` and `origin/<Branch>` contains the other. Two checkouts are one
repository when their `origin` URLs are equal after normalising: scheme and user part dropped, the
`host:path` form read as a URL, the host in lower case, no `.git` suffix, no trailing slash. The
one prepared is the first, in the resolver's order, that has a local branch `hatchery-update`; where
none has, the first that has a `<T>`.

A repository nested in a downstream project is one only when the list names it. For each `ok` row
the pass counts the directories one level below its root that hold a base line
(`<dir>/*/docs/design/decisions/`), leaving out every path `git -C <dir> worktree list` names and
every one the rows already hold, and for a count above zero prints `push-to-downstream: <project>:
holds <n> repositories with a base line that are not on the downstream list`. It adds none.

The migration rows, moved from `queue.md`: for each row of a Migration table under
`docs/hatchery/decisions/` that names a tree and is not redacted, the three `migration:` lines as
today, read in the checkout. Where the project has a `hatchery-update` worktree the Check is read
there too and a second line ends ` on hatchery-update`: holding there, it will hold at the merge;
not holding, it names an edit for the owner or the project (section 5, the owner's edits).

Last, the count line: `push-to-downstream: <a> level, <b> behind, <c> prepared, <d> waiting, <e>
not prepared, <m> not read`, where waiting counts `staged`, `stopped` and `in progress` and `m`
the `bad` rows.

The fact sheet. For each project printed `behind` or `prepared` the pass writes
`<scratchpad>/push-to-downstream/<project>.md`, never tracked, read only from `<T>` and from git:

- `<dir>`, `<Branch>`, `<T>`, the worktree path, `<sha>`; the base line and the file that holds it.
- The test and lint commands of its `CLAUDE.md`.
- The commit facts: `core.hooksPath` and the hooks there; the `git.commit` keys as its own `node
  .claude/hooks/policy.js` prints them; any commit rule its text states (an identity given on the
  command line, a confirmation).
- The departure rows on paths the incoming range touches; its open worktrees.
- The rules of its `CLAUDE.md` that bind whoever runs its commands.
- The files to open by name, since outside the session's root nothing loads by itself:
  `CLAUDE.md`, the target of each `@` line, each `.claude/project/*.md`, each `.claude/rules/*.md`
  whose `paths:` match a path the update touches.

## 5. A wave

Further preconditions: the owner's word for this wave, naming projects or meaning every `behind`
and `prepared` one; below HOLD; a fresh status pass; and the session can write in each project's
directory without a prompt nobody answers (its permission mode is auto, or the owner has granted
the directories; that grant is the owner's and no agent edits a settings file for it). A call that
is refused or asks stops that project with `push-to-downstream: <project>: refused: <tool> on
<path>; the owner answers the prompt or grants the directory`.

Order. One project first, alone: the first `behind` or `prepared` line, or the one the coordinator
names. Its report is read before anything else launches. A fault that is the base's (a failing
base case, markers in a script every tree holds) stops the wave and becomes an idea in the
workshop; that project's branch takes the fix at the next wave. Then the rest, one agent each,
together. After the first, one project's stop never stops another. Nothing is rolled back; an
interrupted wave resumes from a new status pass. The first wave's report also says, per project,
whether any call was refused or asked.

Where the worktree goes, asked of git and not assumed: `<dir>/.claude/worktrees/hatchery-update`
when `git -C <dir> check-ignore -q .claude/worktrees/x` passes; else `<dir>-wt/hatchery-update`
beside it, when that place is not inside another repository's work tree or is ignored there; else
the project is not prepared (section 4's last row).

Per project:

1. The coordinator's brief to a `coder` writes out `<dir>`, `<T>`, the worktree path and `<sha>`
   and carries the fact sheet; the agent opens the files the sheet names before anything else.
2. `git -C <dir> worktree add <path> -b hatchery-update <T>`, the sha written out. For a
   `prepared` branch no worktree is added: the update runs again in the one that is there.
3. The update's steps 1 to 9 in the worktree, every command after `cd <path> &&` in one Bash call.
   `S` of its step 2 must be `<sha>`, else stop: the base moved. Its `FROM` is the base line the
   worktree holds, so a second wave takes only what the base added since the first. The branch
   holds only what is committed on `<T>`: an idea or an edit not yet committed in the main
   checkout is neither seen nor touched. A test command runs with its output redirected into the
   scratchpad; every `git add` names its paths; a file a test left untracked is named in the
   report and never added.
4. No choice the update gives the project is made. Where a step says the project picks (an exclude
   or the base's file, an `AA` collision, a replacement section to update or drop, a conflict that
   fits no rule), the agent stops there or, where the update can go on, records `Left for this
   project: <what>`. It never edits the owner's four lists.
5. A stop never leaves an unmerged entry or a marker under `.claude/hooks/` or in
   `.claude/settings.json`: each is settled first by the update's own conflict rule (a departure
   row: HEAD's; no row: the base's; a mixed file that does not merge by hand: HEAD's, with a `Left
   for this project:` line naming the base's hunks). Then the `runner` commits the stop as `WIP:
   update from Hatchery <FROM7>..<sha7>, stopped at step <n>`, the base line unset, the `Left for`
   lines in its body.
6. Step 10's commit, subject as the update says; body: the incoming list, then one line per item,
   `Left for the owner: <what>` and `Left for this project: <what>`, hand-merged paths named as
   the ones to review. The workshop's `runner` makes it with `git -C <path> commit -F <file>`
   only when all three hold: the project's policy, as `node .claude/hooks/policy.js` prints it in
   the worktree, lets a `runner` commit and does not protect `hatchery-update`; the fact sheet
   records no further commit rule; the project's commit hooks pass. Otherwise the update is left
   staged, the base line set, the message in `hatchery-update-message.txt` in the worktree's git
   directory (`git -C <path> rev-parse --git-dir`), and the report line reads `staged: <the rule
   or the hook's words>`.
7. After a commit: the project's own scan over that one commit, run in the worktree with the
   scan's `--no-remote` form and the commit's sha written out (the builder confirms the exact
   line against the scan's header and writes it into the skill); a hit is a report line, not a
   lift. The project's test command where a bare worktree can run it, else `not run here:
   <reason>`. Step 11's offer is the merging session's: candidates marked `base` and defects go in
   the agent's report to the workshop's coordinator, who files them as ordinary ideas there.

The owner's edits are found, never made. Sources: an incoming record's migration row whose Check
does not hold in the worktree; a scan hit on the wave's commit; a report or check line that names
the policy. Each prints `push-to-downstream: <project>: owner: <what>`, which the coordinator puts
under its handoff's Waiting on user and asks about in the turn it reports; each one known before
the commit is also a `Left for the owner:` line of its body or of the message file, which the
project's main session meets at the merge and where, after asking, the edit is made.

The wave's report, one line per project after the prefix: `prepared`; `staged: <words>`; `stopped
at step <n>: <the update's words>`; `not prepared: <reason>`; then its `owner:` and `refused:`
lines, step 8's idea lines and every failed check verbatim.

## 6. A branch already there

One branch per project is the fan-out's, with no sha in its name. At the status pass, the first
row that applies:

| State | Line | What happens |
|---|---|---|
| the message file exists | `staged since <date>` | skipped by every wave until the project's session commits; the worktree stays |
| its worktree holds uncommitted changes (tracked or untracked, staged or not), whatever its commits, merged included; or `git status` fails there | `in progress (<the untracked and modified files>)`, or `in progress (status failed)` | skipped; nothing is removed and no deletion is offered |
| merged into `<Branch>` | `removed` | `git worktree remove` without force, then `git branch -d`. A removal git refuses is reported, never forced. The next wave makes the branch anew |
| unmerged, tip an `Update from Hatchery` commit, its base line ahead of the checkout's | `prepared since <date>, at <line7>` | a later wave adds one more commit in the same worktree |
| tip a `WIP:` commit of section 5 | `stopped at step <n> since <date>` | skipped by every wave until the project's session finishes it; the worktree stays |
| tip an `Update from Hatchery` commit, and the checkout's base line is at or past the branch's; or (ADR 0038 as amended 2026-12-18, read before `prepared`) a commit under that tip whose subject is neither an update's nor the wave's `WIP:` form, held by neither `<Branch>`, origin's remote-tracking refs nor another local branch: its cut point amended or reworded since | `stale` | the worktree is removed without force; a second line `push-to-downstream: <project>: for the owner: git -C <dir> branch -D hatchery-update (<why>)`, the why `its cut point is no longer in <Branch>` for the second cause |
| anything else: commits by another hand on top, whatever the base lines | `in progress (no uncommitted file; commits on top of the update)` | skipped; no deletion is offered |

The uncommitted-changes row comes before `removed` and `stale` because a removal must never discard
work that is not committed, and a worktree whose status git cannot read is not known to be clean.
The staged row comes before it: a staged update is the one dirty worktree whose state the pass
names. `stale` needs the update's own commit at the tip (a `WIP:` tip reads `stopped` first),
because a deletion offered for a branch that holds another hand's commits would discard them under
a reason that does not name them.

A date is the tip commit's, or the message file's. A `staged`, `stopped` or `in progress` line
older than seven days goes under the workshop handoff's Waiting on user. Every line that asks the
owner for a deletion has the `for the owner: <command> (<why>)` form; no agent runs it.

## 7. What a downstream project's own session does

`handoff/SKILL.md` gains a step before the rewrite: when `git branch --list hatchery-update
--no-merged HEAD` prints the branch, or the branch's worktree holds the message file in its git
directory, Next carries one line, "an update from the base is prepared on `hatchery-update`: run
the update". The message file is looked for too because a staged first wave commits nothing, so
its branch tip is `<T>` and is not unmerged.

`update-from-hatchery/SKILL.md`, step 2, gains a paragraph, by the state of a `hatchery-update`
branch (none: nothing changes). It applies in the project's own checkout and is skipped when the
current branch is `hatchery-update`: a wave runs the update's steps inside that worktree, where the
branch is the one being built and is no prepared update to read. The first that applies, in the
status pass's order, since a staged or stopped update also has a base line that is not ahead and
would otherwise read as stale:

- Staged: the worktree's git directory holds the message file. Commit there with that message, by
  the project's own rule; then read the branch again.
- Stopped: its tip is a `WIP:` commit. Finish that update in its worktree from the conflicts step,
  the finishing commit the ordinary one on top; then read the branch again.
- Prepared: its tip is an `Update from Hatchery` commit, its base line is ahead of the checkout's
  in the base's history, and step 1 holds here: merge it, by the agent the project's policy
  allows, `--ff-only` where `<Branch>` has not moved since. A merge that conflicts is aborted (`git
  merge --abort`) and the update runs fresh in the checkout. After a merge: print its `Left for`
  lines, run step 9's checks live, make step 11's offer, and go on from the new base line. The
  merge brings what `origin` held when the worktree was cut, as a pull would.
- Stale: its base line is not ahead of the checkout's. Print it, never merge it, go on.
- Anything else (commits by another hand on top): print it, never merge it, go on.

Never start a second prepared update beside a staged or stopped one.

## 8. The sweep

Counted on 2026-12-08 with `git grep -li sibling`: 52 tracked files. The 38 under
`docs/hatchery/decisions/` keep their text and their names, the index's existing lines included.
Three living files use the word only for a companion file and are not touched: `git-guard.js`,
`shell-parse.js` and `handoff-map.js` under `.claude/hooks/`. Eleven are swept, most of them
holding both senses, so each line is read: `workshop/SKILL.md`, `change.md`, `queue.md` and
`land.md` (as section 1 moves them), `carry-back/SKILL.md`, `brainstorm/SKILL.md` and
`adr/SKILL.md` (one line of two) under `.claude/skills/`; `.claude/rules/docs.md`;
`docs/hatchery/reference/workshop.md` (bump `verified:`); `.claude/hooks/privacy-scan.js`
(comments and two internal names, `SIBLING_LINES` and `siblingToken`, which become
`DOWNSTREAM_LINES` and `downstreamToken`; no output changes); `.claude/hooks/test-hooks.js` (one
case label and one scratch directory name; the lines that cite companion files stay).

The noun is "a downstream project", then "the project" where the sentence has said which; a
checkout is "a downstream checkout"; in a printed line the placeholder is `<project>`. A sentence
that only worked because projects sat side by side is rewritten for what it means, not word for
word: in `.claude/rules/docs.md`, projects "have no reason to read about each other".

## 9. Build and checks

One writer at a time under the base's clone; each brief's files are committed before the next
brief goes out (`change.md`, step 5).

| Order | What | Files | Who |
|---|---|---|---|
| 0 | The record | this file, the ADR, the index line, and two Status lines: ADR 0029 and ADR 0031 each gain `superseded in part by 0037` on the Status line and one line under it saying which part (the ADR's Record paragraph has the words). Committed before or with commit 1 | architect; runner |
| 1 | The split, every new name, the list's move, the two readers | section 1's table; `brainstorm/SKILL.md` item 6; `carry-back/SKILL.md`, "What the base does" (the pointer to the skill); `.claude/agents/pusher.md`, "Another repository", where "Read loads its imports and rules" gains "inside the session's root"; `README.md` (the skill list and the "Developing the base" paragraph name the three skills; a person reads it, so the diff goes to the owner); `docs/hatchery/reference/workshop.md` and its row in the reference index; the `WK` case in `.claude/hooks/test-hooks.js` | tester for the text; coder for the resolver's block and the `WK` case |
| 2 | The rest of the sweep, term only | `.claude/hooks/privacy-scan.js`, `.claude/hooks/test-hooks.js`, `.claude/skills/adr/SKILL.md`, `.claude/rules/docs.md` | tester |
| 3 | Checks | the harness; `node .claude/hooks/ownership.js --check`; the two lines of pusher check 7; section 3's fixture; the two blocks of `pull-from-downstream` and the status pass run once in the workshop, their lines compared with the queue's last output | runner; tester |
| 4 | One review of both commits | the range; the sweep read against `git grep -ni sibling -- . ':!docs/hatchery/decisions'`; that no hook prints the word; section 3's fixture results | reviewer |
| 5 | One push, then the workshop's own update | `change.md`, steps 9 and 10 | pusher; the update's agent |
| 6 | The status pass; the first wave on the owner's word | section 4; section 5 | coordinator |

Row 0's two Status lines, as written. In `0029-machine-sibling-list.md`: `Status: accepted,
superseded in part by 0031 and 0037`, and under it `Superseded in part by
[0037](0037-downstream-skills-by-direction.md), 2026-12-08: the file is
~/.claude/hatchery-downstream.txt (items 1 and 7.1) and its lines print with the prefix
downstream-list: (item 4); the old file is read until its entries are moved. The format, who
writes an entry, the closing line's logic and the four defaults stand.` In
`0031-template-and-workshop.md`: `Status: accepted, superseded in part by 0034 and 0037`, and
under it `Superseded in part by [0037](0037-downstream-skills-by-direction.md), 2026-12-08: item
6's one gated skill is three (workshop, pull-from-downstream, push-to-downstream). The gate, the
set-up, the two copies and item 7 stand.` No prediction of either record is decided by this one.

Commit 1 holds every file in which a new name appears, because the list has two readers that must
change together (the resolver and `brainstorm`) and a skill built under the old name and renamed
would reach every project as two renames. Commit 2 moves no behaviour: the harness passes
unchanged but for one label. Both go in one push so that no project updates between them.
