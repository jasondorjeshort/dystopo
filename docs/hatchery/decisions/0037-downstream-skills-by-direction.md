# 0037. The base's skills are named by direction, and a project that takes the base is downstream

Date: 2026-12-08
Status: accepted, superseded in part by 0038 and 0040
Superseded in part by [0038](0038-one-reader-for-the-update-branch.md), 2026-12-08: item 9 and its companion's sections 6 and 7 (one reader of the branch, run first by the update, a prepared tip reviewed before the merge). Everything else stands.
Superseded in part by [0040](0040-rowed-conflict-is-folded.md), 2026-12-17: its companion's section 5, item 5 (a rowed entry at a stop is folded, then probed, a script that fails a probe going back to HEAD's, never HEAD's whole file); a wave launches projects with a row on a script the range changes one after another. Everything else stands.

Record: proposal `0037-sibling-skills-by-direction.md` and its critic review
`0037-critic-review.md` (seven serious and five minor objections, all answered, six accepted with
a change), kept in the base's workshop and written in the old term. The split, the resolver, the
list's move, the fan-out's contract, the sweep and the build: [the sibling](0037-downstream-contract.md)
(a record's companion file, the one sense that word keeps). Supersedes in part
[ADR 0031](0031-template-and-workshop.md), item 6's "one gated skill" and what it holds, with the
file list in section 3 of its companion; and [ADR 0029](0029-machine-sibling-list.md), the file's
name (items 1 and 7.1) and the prefix of the lines item 4 prints. Everything else in both stands.
Where ADRs 0019 and 0028, as 0031 left them, name the `workshop` skill's queue, landing or filing,
read `pull-from-downstream`. Adds a paragraph to ADR 0016's update procedure and a step to the
`handoff` skill. No promised surface changes (item 11), so no Migration table. The owner decided
items 1, 2, 4, 5, 7 and 10 on 2026-12-08; quoted words are the owner's, the rest the coordinator's account.

## Context

A base does two things with the projects that take it, and its skills told them apart by nothing.
"The queue" (`.claude/skills/workshop/queue.md` with `land.md`) reads what projects send the base.
"The fan-out" brings each project up to the base and had no skill: every run was worked out again.
The word for those projects, "sibling", described directories beside the base's checkout; a
project decanted or adopted from the base takes its updates, so it is downstream of it. The same
word names a record's companion file, so living text used it for two things.

Constraints, each read in the code or observed by the critic in a scratch repository:

- A session rooted in a workshop runs the workshop's hooks. The guard judges `git -C <another
  repository> commit` by the session's own policy; only a push is judged by the pushed
  repository's privacy section (ADR 0034).
- A file opened outside the session's root loads nothing with it: no `CLAUDE.md` imports, no
  rules. Writing there unprompted depends on the session's permission mode, a user setting.
- The four privacy lists are the owner's. What a project reads from the base is the three commit
  lines (ADR 0031, item 7). The guard wants each sha written out in `git worktree` and `git
  commit` (rule 19) and refuses a forced branch deletion (9) and worktree removal (17).

Verified by reading: the update's step 8 deletes an idea the base has filed, and reaches that step
when the only incoming commit is an empty `Base ideas filed`; the update follows the skill at the
incoming sha; ADR 0013 has no row for a skill's name or path. Observed around one workshop: two
worktree places in use; repositories cloned twice, their `origin` spelled two ways; a checkout
whose HEAD is not its `Branch:` line; a base line naming a commit the base no longer has; commit
hooks the workshop cannot run; commits that need a confirmed identity. Three fan-outs by hand ran
one `coder` per project, 3 to 19 minutes each. One week of base pushes: 4, 3 and 2 a day.

Weighed for who runs the update in a worktree: A, the workshop's own agents; B, the owner opens a
session in each worktree; C, a headless session per project. B asks the owner for the same act as
A and has that session patch the hooks it runs under; C needs permissions set for a repository
the workshop does not govern, and passes HOLD unseen. Not run: a project whose only incoming
commit is the filing commit; the helper's `git apply --3way` in a linked worktree; the permission
mode's verdict on a real project's hooks.

## Decision

1. **Three gated skills in place of one.** `workshop` keeps the gate, the set-up, the two copies,
   what a workshop replaces, `change.md` and the two scripts. `pull-from-downstream` is the queue
   with the landing, declining and filing. `push-to-downstream` is new: the fan-out. The verbs:
   "Push/pull is good" (the owner, 2026-12-08). Neither skill runs the git verb in its name or
   launches a `pusher`; a sentence saying so stands in three places read before a push is decided
   (sibling 1). Each description starts `Base's workshop only:`.
2. **The term.** A project that takes the base is "a downstream project", `<project>` in a line:
   "Rename now. Downstream does make the most sense." (the owner, 2026-12-08). Living text is
   swept line by line, never by pattern, and afterwards "sibling" means only a record's companion
   file. Closed records keep their text and file names. Unchanged: the three commit lines, the
   `carry-back:`, `base-idea:` and `migration:` prefixes, `For the base: `, case ids, policy keys.
3. **One resolver.** `.claude/skills/workshop/downstream.md` holds the block that finds the
   downstream projects (the checkouts beside the workshop, then the machine's list), the list's
   grammar and the add block; both new skills read its rows from a scratchpad file. Text only, no
   script, so ADR 0029 item 8 still leaves the list unpromised.
4. **The machine's list is `~/.claude/hatchery-downstream.txt`**, its lines prefixed
   `downstream-list:`. The reader reads both files; only the new one is written; a move copies the
   old file's entries the new one lacks and then removes the old file: "Yes, delete the old list
   file after copying" (the owner, 2026-12-08). A project on an older base that shares the machine
   loses no entry in either order.
5. **The fan-out is a step of a base change, in two parts.** The status pass, step 11 of
   `change.md`, prints one line per downstream project (level, behind, a branch already there, or
   not prepared with the reason and who acts); it launches nothing and runs alone as often as
   wanted, so it is the debug interface. A wave runs only on the owner's word for that wave, below
   HOLD. Not taken: a wave after every base push, which prepares faster than projects merge.
6. **A wave is run by the workshop's own agents** (A): a `coder` per project in the worktree, the
   workshop's `runner` committing. The procedure is the update skill at the incoming sha; the
   helper, map, departure table, policy, harness and scan are the project's own, run as scripts;
   the live hooks are the workshop's. The project's rules do not load, so the agent works from a
   fact sheet the status pass wrote. One project goes first, alone; a base fault stops the wave.
7. **One worktree and one branch per project, `hatchery-update`**, cut from the tip of its
   `Branch:` branch. The update's steps 1 to 9 run there and step 10's commit lands on the branch;
   a later wave adds a commit in the same worktree, and the project merges once. Outside the
   worktree a wave writes the branch ref, the worktree's entry and the remote refs of two fetches;
   never the checkout's files, index, HEAD, stash or `Branch:` branch. It pushes nothing.
8. **A wave makes no choice that is the project's or the owner's.** Where the update lets the
   project pick, it stops or records `Left for this project:`; an edit to an owner's list is
   printed, never made. A stop is a `WIP:` commit with no conflict marker under `.claude/hooks/`
   or in `.claude/settings.json`, so no removal needs force. Where the project's commit rule asks
   more than a workshop `runner` can give, the update is left staged and the commit is its own.
9. **Two readers in the project.** The `handoff` skill writes a Next line while an unmerged
   `hatchery-update` exists. The update's step 2 gains a paragraph: merge a prepared branch whose
   base line is ahead, abort a conflicted merge and update afresh; never merge a stale one; finish
   a stopped one; commit a staged one.
10. **An idea the base has filed leaves the project by its update** (ADR 0028's `Base-idea:`
    line, unchanged): a wave runs that update, once the filing commit is on the base's pushed
    `main`. The copy leaves the project's branch when its own session merges.
11. **Surfaces.** Skill names, skill prose and the list are outside ADR 0013's promise: each tree
    takes this by an ordinary update. The branch name, the `Left for` lines and the message file
    are read only by skill text and are not promised.
12. **Build.** Two commits, one review of both, one push, so that no project updates between
    them: the split with every new name, the list's move and the two readers; then the rest of
    the sweep, term only. Then the workshop's update, the status pass, and the first wave on the
    owner's word. Files, order, who and the checks: sibling 9.

Out of scope: the carry-back procedure, every hook's behaviour, the policy schema. Deferred:

- Pushing a prepared branch from the workshop: a project with no checkout on the workshop's
  machine must be brought up. Until then a project reached by URL is not prepared.
- A wave after each base change without the owner's word: the owner's, once a month of status
  lines shows prepared branches merged soon after they are made.
- A status-line mark for a waiting branch: one sits through three rewrites of a project's handoff.
- Promising the branch name, the `Left for` lines or the message file: a hook or script reads one.
- Dropping the old list name from the reader: no project is on an older base, the old file is gone.
- Option C: headless sessions gain a permission scope the launching project cannot widen.

## Consequences

- Each name says one direction. A base change reaches a checkout as a branch its own session
  merges, the patch and the conflicts already done, and the session that patches a tree's hooks
  is not governed by them. Not saved: the owner still opens a session in each project.
- Costs. Every project lists three skills it never runs where ADR 0031 counted one, and keeps the
  update's paragraph and the handoff's step. A wave is a `coder` and a `runner` per project plus
  that project's test command: the owner's spend, hence the owner's word. The project's own guard
  rules, live hooks and loaded rules do not run on the wave's work. Writing in a project's
  directory rests on a user setting no repository holds. Unmerged branches are its owner's.
- To maintain: three copies of the gate line (a `WK` case compares them), the resolver and the
  move, the status pass's line forms, a fact sheet per project that is never tracked.
- Supersede when the owner grants no directory and the mode is not auto, or a real project's calls
  are refused or asked (then B); or more than half the projects end staged or stopped in two waves.
- Exit: delete `push-to-downstream`, step 11, the update's paragraph and the handoff's step; a
  prepared branch stays valid. ADR 0029's first prediction reads whichever list file exists.

Predictions (the trigger scan reads these; superseding this ADR records each outcome first).
- Prediction, check when the build's second commit is reviewed: every line `git grep -ni sibling
  -- . ':!docs/hatchery/decisions'` prints means a companion file, and no hook's output changed.
- Prediction, check when the first wave is reported: no call of a wave's agent in a project's
  directory was refused or asked.
- Prediction, check when the second wave is reported: at most half the projects of the two waves
  ended `staged` or `stopped`.
- Prediction, check when the first wave after a filing is reported: the empty `Base ideas filed`
  commit alone delivered the deletion of the filed file on the prepared branch.
- Prediction, check by 2027-01-31: no status line reads `prepared since` a date more than 14 days
  before the pass that printed it.
