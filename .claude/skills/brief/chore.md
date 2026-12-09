Goal: <one sentence: the outcome, for example "the live server runs on 8765 from the main checkout"
or "task/Tnn's worktree and branches are gone, its merge being on origin/main">.

Exact commands, in order (nothing to interpret; stop at the first failure and report it):
1. <command>
2. <command>

Directory: <absolute path; use `git -C <path>` for git, and print `git rev-parse --show-toplevel`
before any commit or push>.

A worktree removal is one command, never a hand-written delete:
`powershell -ExecutionPolicy Bypass -File <main>\tools\worktree-remove.ps1 -Path <worktrees>\Tnn -WorktreeRoot <worktrees>`
(the long-path delete, the unlock and `git worktree prune` built in). Exit 4 names the process that holds a
file: report it, stop nothing; exit 2 or 5 is a refusal to report as it stands.

A commit (when the commands hold one): its message is a file (the brief's, or one you write with the Write tool), scanned with
`node .claude/hooks/privacy-scan.js --message <file>`; commit with `git commit -F <file>` only on exit 0, else stop
and report the HIT lines' class and place, never the matched text. Push only what a command above pushes: a skill's
name is not a request to push.

An update from the base (the `update-from-hatchery` skill) runs in a worktree the coordinator cuts
on branch `hatchery-update` (worktree paths: `docs/reference/machines.md`), never in the main
checkout, since git-guard refuses a subagent's commit on `main` (`.claude/project/git.md`): the
chore commits step 10 on that branch, pushes and merges nothing, and reports the branch tip; the
coordinator takes it by the skill's step 2, state `prepared` (the `--ff-only` merge), then removes
the worktree and the branch.

Do not touch: <paths, servers, emulators, ports that belong to others>. Stop only processes you
started, by PID (record them in <file>) or emulator serial.

Waiting: wait in the foreground (`until <check>; do sleep 5; done`); start no background sleep or
monitor loop, and leave nothing of yours running when you send the report: a leftover wakes you
again after the report and the coordinator reads each wake as a new result.

Verify by: <an independent read: `git branch -r --merged origin/main`, `git ls-remote origin task/Tnn`,
`curl http://localhost:<port>/stats`, the JSON summary of a sweep>.

Report: the output of the verification step, PIDs started, anything that failed. Under 15 lines.
On a failure that needs judgment, stop; the coordinator relaunches with a Sonnet-class agent.
