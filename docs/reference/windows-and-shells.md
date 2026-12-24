---
verified: 2026-11-22
source: observed on this machine (Windows 11, Windows PowerShell 5.1.26100, Git Bash); findings linked below
---

# Windows and shells

What holds on the development machine for every agent. The rules these facts support are in
`CLAUDE.md` (Working in parallel); Hatchery keeps the same facts for the base in its
`docs/reference/claude-code-on-windows.md` [no-check: a file of the Hatchery tree].

## Shells

- Two tools: Git Bash (POSIX) and Windows PowerShell 5.1. In 5.1 `&&` and `||` do not exist (use
  `A; if ($?) { B }`), and `2>&1` on a native command wraps stderr in error records.
- PowerShell 5.1 splits a native command's arguments on double quotes: a commit or merge message with
  quotes goes in a file (`-F`), and arguments containing dots or dashes passed to `powershell -File` are quoted whole.
- `gh ... --jq` with special characters in the expression breaks in PowerShell; run `gh` from Git Bash.
- Bash heredocs: no apostrophes, no `\n` sequences; write such text with the Write or Edit tool. The
  same for text that mentions a destructive git command (the `git-guard` hook reads the command text).
- A heredoc or quoted text with backticks in the same Bash call as a git command is refused by the
  guard as an unexpanded argument (it reads the backticks as substitutions). Put the git command in a
  call of its own, after the call that writes the text.
- An unquoted variable in a git command (`git commit -F $M/msg`) is refused the same way, and nothing in
  that Bash call runs. Write the value out, or quote it (`"$M/msg"`).
- If `java` is not on PATH in a shell, set `JAVA_HOME` (path in `machines.md`); the git hooks need it.

## Working directory and git

- A `cd` to another repository inside a Bash call may not take effect. Name the repository:
  `git -C <path> ...`, and start any commit or push meant for another repository with
  `git -C <path> rev-parse --show-toplevel` (finding `../findings/2026-10-11-reported-push-that-never-happened.md`).
- Prove a push from the remote: `bash tools/push-verified.sh` (push, fetch, compare SHAs, print
  VERIFIED; a task branch's merge is proved the same way, ADR 0043); `gh release view` for a release.
  On `main` it first runs `bash tools/main-news.sh`, which fetches and lists every commit on `origin/main`
  the local `main` lacks (short SHA, subject, session id, `BOARD`, `HANDOFF` or `IDEAS`); any listed commit
  stops the push with exit 3 and nothing is pushed: read them, merge, push again. While a branch
  `hold/main` exists on origin (the coordinator's hold around a closing sweep or a release, `wave` skill),
  a push of `main` stops with exit 4 and prints the hold's message.
  `main-news.sh` also prints one line on CI (T595): the last finished run on `main`, green or RED with how many
  in a row, or why it was not read; it never stops a push.
- The git hooks (`tools/git-hooks`, `git config core.hooksPath tools/git-hooks`, once per clone) run in
  worktrees too.

## Worktrees

- Gradle and Android build output exceeds the 260-character path limit: below the checkout, the
  deepest path (an `androidApp` dex-archive file of a nested Compose lambda) is 248 characters, 292 in a
  `dystopo-wt\Tnn` worktree and 299 in a `Tnn-verify` one (measured 2026-11-22, T349), so the package
  path, not the worktree root, puts it over and a shorter root would not bring it under. A plain
  `git worktree remove` then fails with "Filename too long". Set `git config core.longpaths true` once
  per clone (in the main checkout; its worktrees share the setting).
- Remove a worktree with one script, from the main checkout:
  `powershell -ExecutionPolicy Bypass -File tools\worktree-remove.ps1 -Path <worktrees>\Tnn -WorktreeRoot <worktrees>`
  (`-StopPid <pid>` for a Gradle daemon you started and recorded; `-DiscardChanges` to delete uncommitted
  work). It deletes with the long-path prefix, unlocks a locked entry and runs `git worktree prune`, one git
  command per call. It deletes nothing and exits 2 for a path that is not directly under `-WorktreeRoot`,
  is the main checkout, belongs to another repository or holds a junction or symbolic link; 5 for
  uncommitted changes; 4 when a process holds a file, naming it with its PID (stop it only if you
  started it, by that PID); 0 when removed. The header of the script has the rest.
- By hand, when the script cannot run: delete the directory with the long-path prefix, in PowerShell, single-quoted:
  `Remove-Item -LiteralPath ('\\?\' + $path) -Recurse -Force` (also removes read-only files), or
  `[System.IO.Directory]::Delete('\\?\' + $path, $true)` (fails on a read-only file), then
  `git worktree prune`. Without the prefix `Remove-Item` fails with "Could not find a part of the
  path"; with one backslash missing (`\?\`) it fails with "A drive with the name '\?\C' does not
  exist". Do not pass the prefix through Git Bash, which collapses `\\`. Fallback: an empty
  `robocopy <empty> <dir> /MIR`, then delete. A worktree the harness locked needs
  `git worktree unlock` first (finding `../findings/2026-10-12-windows-long-path-delete.md`).
- A Gradle daemon left running holds files in the worktree, and the delete is refused. Never run
  `./gradlew --stop`: it stops every Gradle daemon of the account, other agents' servers included
  (`CLAUDE.md`, Working in parallel). Run Gradle with `--no-daemon` in a worktree that will be removed
  (`tools/verify-task.ps1` does), or stop only a daemon you started, by its PID (`-StopPid`).
- Never create a junction or symlink inside a worktree that points at the main checkout: a recursive
  delete of the worktree follows it (finding `../findings/2026-10-09-junction-into-main-checkout.md`).

## Processes

- A tool call's process tree ends with the call. Servers, emulators and soak scripts are started
  detached with the PID written to a file, and stopped later by that PID only.
- Never stop a process by name or command-line substring (finding
  `../findings/2026-10-10-kill-by-command-line-substring.md`). Stop by PID, or by serial for an
  emulator (`adb -s emulator-NNNN emu kill`, or `android-emu.ps1 -Stop`).
- A script that starts a long-lived process (a Gradle daemon, an emulator) with `&`, a pipe or
  `Start-Process -Redirect...` hands it the script's inheritable handles, among them the caller's stdout
  pipe: the caller then waits for that process to exit although the script has finished. Start such a
  process through ShellExecute (`Start-Process` without `-NoNewWindow` or redirection, `cmd /c` writing
  the output to a log), as `Start-Detached` in `tools/android-emu.ps1` and `tools/android-push-pack.ps1`
  does (finding `../findings/2026-10-13-inherited-pipe-handles.md`).
- adb on this machine loses a host `adb forward` now and then, and under load a screen capture comes back
  empty or cut short; the device scripts retry both and count them (`captureRetries`, `forwardRestores`,
  `incompleteReadRetries`; `android-emulator.md` › Known quirks, T185). The forward goes when the emulator's
  transport closes (`%TEMP%\adb.log`: `connection terminated: read failed`); since T394 the device tour waits up to
  15 s for `GET /health` after bringing it back before it sends again. On Windows a refused connection to
  127.0.0.1 takes about 2 s to fail, so a re-forward costs that much more; a listener that comes back within those
  2 s is still reached by the same connect.

## Shared state

- The session scratchpad is shared by every agent of a session: unique file names per agent.
- The shared download cache (`DYSTOPO_CACHE`) is safe for concurrent readers; agents never delete
  inside it and never bump a cache version that would wipe it for the others.
- Agent shells delete permanently; a folder in the Recycle Bin was deleted by a person.
- The Gradle build cache (`~/.gradle/caches/build-cache-1`) is one per account, so a bad entry reaches every
  checkout whose inputs match it: a cached `androidApp` compile with a partial module file broke the unit-test
  compile in every worktree at one commit, and `androidApp`'s main compiles are not cached since (finding
  `../findings/2026-10-14-debug-test-compile-loses-internal-after-cache-hit.md`).
