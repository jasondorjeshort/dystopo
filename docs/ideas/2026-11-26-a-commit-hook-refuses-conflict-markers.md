---
date: 2026-11-26
kind: chore
related: [2026-11-22-a-lint-for-code-after-a-task-comment.md]
---

# A commit hook refuses conflict markers in tracked files

Source: coordinator (claude-fable-5-2), a triage; offered and accepted by the owner; not sanity-checked.

On 2026-11-26 a task branch was pushed with merge-conflict residue in two tracked docs (the line
`||||||| parent of ...` in `docs/findings/README.md` and `docs/reference/android-debug-routes.md`, and one entry
doubled). Nothing refused it: the privacy hooks read for places and names, and `check` does not read docs. It cost a
verifier's FIX round and a fix-up commit (T389 of wave 49).

The idea: `tools/git-hooks/pre-commit` refuses a staged text file that holds a line starting with a conflict marker
(seven `<`, `|` or `>` followed by a space, and a bare line of seven `=` between two of them), naming the file and the
line; fixtures that must hold such lines are listed by path. One pattern, no build.

Lever: the slip already reached a pushed branch, and four agents at once (ADR 0070) rebase more often.

## Open

- Whether the check belongs in the project's hook or in the base's push scan (then it is a report for Hatchery).
- Binary files and files that quote a marker on purpose (hook tests, this file's own kind of text).

Plan: [no-check: the script and its list are files the pass adds] one pass, no Gradle (Sonnet-class; a script and
its test). The check is this project's own hook, and the same
check is reported to Hatchery for its push scan in a `For the base: ` idea the task writes (the project builds its own
workflow and reports). `tools/git-hooks/pre-commit` (today one `exec` of `tools/PrivacyCheck.java staged`) first runs
`node tools/git-hooks/conflict-markers.js` and then the privacy check; both must pass. The script reads each staged
path (`git diff --cached --name-only --diff-filter=ACM`) from the index (`git show :<path>`, never the work tree),
skips what git calls binary (`--numstat` prints `-`), and refuses a line that starts with seven `<`, `|` or `>`
followed by a space or the line's end, and a line of exactly seven `=` only in a file that also holds one of the
first kind (a heading underline of seven `=` alone passes). It prints `path:line` and the line's start, exit 1.
Files that must hold such lines are listed by path in `tools/git-hooks/conflict-marker-allow.txt`; the pass runs the
check over `git ls-files` first and lists what it finds (the hook tests' fixtures, if any). Tests: a node test in a
temporary repository (a marker in a doc refused with its line; the underline alone passes; a binary file skipped; a
listed path passes; a merge in progress still checked), run by a line in `tools/git-hooks/` beside the hook and named
in `docs/reference/` where the hooks are described. Out of scope: the base-owned push scan
(`.claude/hooks/privacy-scan.js`), whitespace errors (`git diff --check` reports both, so it is not used whole), the
related lint for code after a task comment.
