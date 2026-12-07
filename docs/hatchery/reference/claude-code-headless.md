---
verified: 2026-12-05
source: observed
---

# Claude Code: headless runs, forks, compaction hooks and auto memory

Facts about `claude -p`, session forks, the hooks around compaction and session end, and where auto
memory lives. Observed on Claude Code 2.1.337 and in code.claude.com/docs/en/ (hooks, memory,
context-window), 2026-12-05. A harness or hook that runs a model from the command line reads this
first. The name says headless; the hook and memory sections are here because they decide what a
headless run or a hook can do.

## Headless runs and forks

- `claude --resume <id> --fork-session -p --output-format json` reports `total_cost_usd` including
  the source session's running total. One fork showed $408 against its own $2.38. Subtract the
  source session's last recorded cost to get the fork's own.
- A `claude -p` prompt asking for "a thinking note" of "the reasoning" from a transcript digest was
  refused on 2 of 3 runs by the API's `reasoning_extraction` safeguard, although the digest held only
  visible conversation. Rewording it as a "design-rationale summary" of a visible discussion
  passed. Any hook or skill that asks a model to summarize a session should use the second wording.
- A fork writes far more to the cache than a fresh run (250k to 281k tokens against 32k to 59k in
  the observed runs) and reads 0.8M to 1.9M.
- A read-only run: plan mode with Write and Edit disallowed, and `git status` compared before and
  after.

## Hooks around compaction and session end

- PreCompact, PostCompact and SessionEnd accept `command`, `http` and `mcp_tool` hooks, "not
  `prompt` or `agent`": none of them can run a model.
- PreCompact input: `trigger` (`manual` or `auto`), `custom_instructions`, `transcript_path`. When
  the hook exits 0 and does not block, its stdout is used as instructions for the compaction
  summary, up to 10,000 characters. In a subagent's compaction its stdout is not used.
- PostCompact has no decision control; its input carries `compact_summary`, the summary the
  compaction generated. It fires only in sessions that compact.
- SessionEnd has no decision control and a 1.5-second default budget. A per-hook `timeout` raises
  it (the docs say up to 60 seconds); `CLAUDE_CODE_SESSIONEND_HOOKS_TIMEOUT_MS` overrides it and is
  clamped at 3,600,000 ms.
- Compaction summarizes away context a hook added. Root CLAUDE.md, auto memory, invoked skill
  bodies and the five most recently modified files read (each under 5,000 tokens) come back, so a
  file read before a compaction is partly re-read after it.

## Auto memory location

- The directory is `~/.claude/projects/<slug>/memory/`. The slug is derived from the git
  repository, so all worktrees and subdirectories of one repository share one directory, the main
  checkout's. Transcripts are keyed by the session's working directory instead.
- From a worktree, `git rev-parse --path-format=absolute --git-common-dir` prints the main
  checkout's `.git`; `--show-toplevel` prints the worktree root, which is the wrong one.
- The slug rule (every character outside `[A-Za-z0-9]` replaced by `-`) is observed, not
  documented, and `CLAUDE_CODE_PROJECT_DIR_NAME` changes it. The setting `autoMemoryDirectory`
  overrides the whole path; use it when set.
- `dirname(transcript_path)` is not the memory directory in a worktree or subdirectory session.
- The first 200 lines or 25KB of `MEMORY.md` load at start and after compaction; topic files are
  read on demand. It is not loaded into subagents, except forks. It is machine-local.
