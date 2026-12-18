---
name: carry-back
description: Send a project's built change to a base-owned path back to Hatchery as a carry-back/<slug> branch in the project's own repository, which the base lands as one fresh reviewed commit or declines. Use when a departure row or a base bug fix is ready to go back, or when asked to carry back a change.
---

# Carry-back

How a downstream project's change reaches the base (ADR 0019). The project pushes a
`carry-back/<slug>` branch cut from a named `hatchery/main` sha to its own `origin`; the base
fetches it by URL, applies the diff, reviews it and commits it fresh under its own identity, or
declines it ("What the base does", below). No downstream project pushes into Hatchery's
repository. A request without a diff, a question, or a change to a rule, an agreement file, a
decision or a promised surface (ADR 0013) is not a carry-back: in the project it is an idea
titled `For the base: ` (`brainstorm` skill), which the base reads and files as its own idea.

One change per branch: one departure row or one bug, with the spec edits the docs rule requires.
Living text never names the project; the landing message does. Run every command in the Bash tool,
never PowerShell (its pipe re-encodes a patch). Write every sha literally in `git worktree`,
`git commit` and `git push`: the guard denies a variable there (rule 19).

## Send (in the project)

The coder runs steps 1 to 3 and 5; the agent the project's `git.commit.subagents` allows runs 4
and 7 (any agent under the base's balanced policy, only the `runner` at strict); the
pusher runs step 6.

1. `git fetch hatchery`; `git rev-parse hatchery/main` prints `<B>`. Every later command names it.
2. `git worktree add ../<repo>-wt/carry-back-<slug> -b carry-back/<slug> <B>`. `<repo>` is the
   project's directory name; `<slug>` is kebab-case and names the path or the bug, never a person.
3. Make the change in that worktree, with its spec edit and harness cases;
   `node .claude/hooks/test-hooks.js` passes there.
4. One commit by the committing agent, from the coder's report: subject `Carry-back: <what
   changed>`, body: the reason, then the line `Carry-back-base: <B>` (the full sha), then the
   `Co-Authored-By` line of the model that wrote the change.
5. The send check, in the worktree; stop at the first refusal and report it verbatim:
   - `git rev-list carry-back/<slug> --not --remotes=hatchery` lists only the step 4 commit. Else:
     `carry-back: the branch is not cut from hatchery/main; rebuild: git worktree remove ../<repo>-wt/carry-back-<slug> && git branch -m carry-back/<slug> carry-back/<slug>-wrong-base && git worktree add ../<repo>-wt/carry-back-<slug> -b carry-back/<slug> <B>`.
     After the rebuild, bring the change over by its own commit `<c>`
     (`git diff <c>~1 <c> | git apply --3way` in the new worktree) and repeat steps 3 to 5. The
     `-wrong-base` branch is never pushed; deleting it is the owner's.
   - The branch is cut from `<B>` itself, not an older sha: `git merge-base --is-ancestor <B>
     carry-back/<slug>` exits 0 and
     `for c in $(git rev-list carry-back/<slug> --not <B>); do git log -1 --format=%b "$c" | grep -qx "Carry-back-base: <B>" || echo "$c"; done`
     prints nothing. Else: `carry-back: the branch is not cut from its Carry-back-base <B>`, and
     the rebuild above.
   - The path check, on every entry of `git diff --name-status -M <B> carry-back/<slug>` against
     the map `ownership.json` at `<B>`. An entry passes as (a), a base change, when its path is in
     `baseOwned` or `mixed` (an `R` entry: both paths); or as (b), a record, when it is an `M`
     entry under `docs/design/decisions/` or `docs/reference/` (a branch cut from a base older than
     the move of Hatchery's records to `docs/hatchery/`, ADR 0016 migration 3.4; from a newer base the
     records are base-owned, so an edit to one is (a)). From a newer base (b) still lets through an
     `M` on `docs/reference/README.md` and `docs/design/decisions/README.md`, which exist at that
     base and are project-owned; a carry-back never touches them, and the base refuses them at
     landing ("What the base does").
     At least one entry must be (a). An entry that is neither, which includes any `A`, `D` or `R`
     under the record directories (a downstream project never adds, removes or renames a Hatchery
     record):
     `carry-back: <path> is project-owned; a base change touches only the base-owned set and the record it updates`.
     Every entry (b), none (a): `carry-back: <path> is a record; a record moves only with the base change it describes`.
     The command, run from the worktree root (it loads that tree's `ownership.js`):

     ```
     git -c core.quotePath=false diff --name-status -M <B> carry-back/<slug> | node -e '
     const o = require("./.claude/hooks/ownership.js");
     const map = require("child_process").execFileSync("git", ["show", process.argv[1] + ":.claude/hooks/ownership.json"], { encoding: "utf8" });
     const l = o.parseMap(map);
     const base = (p) => ["baseOwned", "mixed"].includes(o.classOf(l, p));
     const rec = /^docs\/(design\/decisions|reference)\//;
     const a = [], b = [], bad = [];
     for (const line of require("fs").readFileSync(0, "utf8").split(/\r?\n/).filter(Boolean)) {
       const [st, ...ps] = line.split("\t");
       if (ps.every(base)) a.push(...ps);
       else if (st === "M" && rec.test(ps[0])) b.push(ps[0]);
       else bad.push(...ps.filter((p) => !base(p)));
     }
     for (const p of bad) console.log("carry-back: " + p + " is project-owned; a base change touches only the base-owned set and the record it updates");
     if (bad.length === 0 && a.length === 0) for (const p of b) console.log("carry-back: " + p + " is a record; a record moves only with the base change it describes");
     if (bad.length > 0 || a.length === 0) process.exitCode = 1;
     ' <B>
     ```

     No output and exit 0 passes; each line printed is a refusal (an empty branch exits 1 silently).
6. Pusher: `git push -u origin carry-back/<slug>` under its own checks. Rule 20 and check 5 scan
   it under the project's lists; a hit stops the send. A hit goes as rule 20's advice groups it:
   fixed, judged (the `commit` skill's `judge.md`), or the project owner's (`privacy.allow`,
   `privacy.identities`, the never and user allow lists, edited from the project's main session after
   asking the user, ADR 0018); never lifted by this skill. `git.push.branches` must match `carry-back/*`
   (the base default `["*"]` does; a project with a narrower list adds it).
7. The departure row: its `Carry-back` cell becomes `carry-back/<slug> at <sha7>` (the step 4
   commit), on the project's own `main`, in the commit that made the change there or in its next
   commit. A bug fixed only on the branch gets a row too (`Path` the fixed path, `Reason` the bug),
   so that the base's queue sees it.

## What the base does

The base runs its side from its workshop (`pull-from-downstream` skill); what a downstream project
sees of it is fixed here, and the project's tools read it exactly as written.

- A landing is one fresh commit on the base's `main`, under the base's identity, never the
  project's author or commit. Its subject is the branch commit's subject; its body is the branch
  commit's body above its trailers, `Carry-back-base:` line included, then any `Dropped: <path>
  (<why>)` and `Changed at review: <what> (ADR NNNN)` lines, then the line
  `Carry-back: <repo> carry-back/<slug> at <sha40>`, then the `Co-Authored-By` lines.
- A decline is one empty commit on the base's `main`, its subject
  `Carry-back declined: <repo> carry-back/<slug> at <sha40>: <reason>`.
- Refusals, reported for the project with the decline: `carry-back: the range is not one
  carry-back's own` (no `Carry-back-base:` line, a base the base's `main` does not hold, or a commit
  of the range without the line); `carry-back: the branch is not cut from its Carry-back-base <B>`;
  the two path-check texts of Send step 5. A change under `.claude/agreement/` or `.claude/rules/`,
  or a branch whose only entries are records under `docs/hatchery/`, is refused at review and filed
  as an idea instead (ADR 0019, item 1); an `M` on `docs/reference/README.md` or
  `docs/design/decisions/README.md` is refused at review too.
- A downstream project's idea titled `For the base: `, once filed, is named on one empty commit on
  the base's `main`, subject `Base ideas filed`, by a body line of its own per file,
  `Base-idea: <repo> docs/ideas/<file>` (ADR 0031, item 7). The base's queue and the project's next
  update compare that whole line as a string, so a changed character is a file never filed.
- The project's next update (the `update-from-hatchery` skill, conflicts step and base-line step)
  finds these commits in its incoming log: on a landing it takes the base's lines on the rowed path
  and deletes the row (the base's whole file when no other row names the path); on a decline it
  sets the cell to `none: <reason>`; on a `Base-idea:` line it deletes its copy of the idea.
  Nothing is relayed by hand.

## Rules

- A branch carrying several changes is landed as several commits or declined.
