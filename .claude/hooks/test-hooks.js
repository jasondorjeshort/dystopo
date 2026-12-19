#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// Test harness and debug interface for the hooks in this directory.
// Spec: docs/hatchery/decisions/0002-hook-specs.md for the hooks; the harness, its seams and the
// fitness group F: docs/hatchery/decisions/0002-hook-specs-usage.md, with ADR 0013 and ADR 0012's
// fitness contract. Each case runs a hook as a child process with JSON on stdin, exactly as
// Claude Code does, and checks exit code and stdout.
//
// Usage:
//   node .claude/hooks/test-hooks.js                  run every case; exit 1 on any failure
//   node .claude/hooks/test-hooks.js --only G0        run cases whose id starts with G0
//   node .claude/hooks/test-hooks.js --verbose        also print each hook's raw stdout
//   node .claude/hooks/test-hooks.js --keep           keep the scratch docs tree (path printed)
//   node .claude/hooks/test-hooks.js --input <file> <git-guard|post-edit|usage-gate|statusline>
//       run one hook (or the status line, ../statusline.js) on the raw contents of <file> and
//       print exit code, stdout, stderr. Use this to reproduce a bug: write the hook input JSON
//       to a file with the Write tool (a command line containing e.g. a force push would itself
//       trip git-guard).
//   ... --input <file> <usage-gate|statusline> --home <dir> [--config-dir <cdir>]
//       the same, with HOME and USERPROFILE set to <dir> and CLAUDE_CONFIG_DIR removed (or set
//       to <cdir>), so the script uses <dir>/.claude/usage-state/<session_id>.json, the grants
//       in <dir>/.claude/usage-gate-overrides/, and the account label from <dir>/.claude.json
//       (or <cdir>/.claude.json) instead of the real ones. Put session_id (and cwd, to test a
//       grant's scope) in <file>; the gate reads the file the status line wrote for that id.
//   node .claude/hooks/test-hooks.js --only deps [--verbose]
//       run only the fitness check deps on this repository (case F1; ADR 0013, and ADR 0012's
//       fitness contract); --verbose lists every file scanned and how each require was classed.
//       --only F runs F1 and the cases that test the check on scratch trees. An --only that
//       selects no case is a usage error (exit 2).
//   node .claude/hooks/test-hooks.js --only TP
//       run the template check on this repository (TP1; ADR 0031) and its scratch-tree cases.
//
// Isolation: post-edit cases run against a scratch tree in the OS temp dir (deleted at
// the end); git-guard cases run in two scratch repositories (one on main, one on task/T1);
// usage-gate and statusline cases point HOME/USERPROFILE at a scratch dir and remove
// CLAUDE_CONFIG_DIR unless the case sets it to a scratch dir. Every case names
// its policy file through HOOK_POLICY_FILE: the Hatchery fixture, an example, none, or a scratch
// file. No file of the repository is read except to check that policy.json loads, in F1 the
// files .claude/hooks/fitness.json names, in TP1 the tracked paths under the directories its
// template key names (skipped where a hatchery remote or a base line exists, ADR 0031; that test also
// runs git remote here and walks the files under docs/design/decisions/ for a base line, and CB1, UB17 and
// WK15 use it too), in O1 the tracked paths against ownership.json, in A1
// the files under .claude/agreement/, in A2 usage-gating.md and hold.md, and in A3 those under
// .claude/rules/ (all skipped where a hatchery remote exists, ADR 0016), in
// CB1 the authors and committers of main against policy.json (skipped where that test holds, ADR 0019), in
// CAP15 .claude/agents/pusher.md, whose one --cap-check line must equal the harness's (skipped
// where the file is absent), in groups WK and UB the skills' files (below), in the hooks directory
// itself, copied in whole or in part into the scratch trees of groups O, Q, HS, WK and SK, and in
// groups H, HS and SL
// .claude/settings.json, whose every command is run from a subfolder, and .claude/statusline.js;
// ~/.claude is never touched. Group GI covers git.integrate (pull, merge and rebase apart from commit).
// Groups IM (imports.js), CL (policy.js --claude-check) and O (ownership.js) cover ADR 0016's code;
// group HM covers handoff-map.js (ADR 0030) on scratch trees, HM12 reading the constants of
// handoff-map.js and policy.js themselves, and PH18 to PH29 the hook's side of the generated map;
// group Q covers queue-list.js and post-edit's marker switch (ADR 0017), on scratch trees, with a
// scratch copy of the hooks whose queue-list.js throws (Q13); group PV covers privacy-scan.js, rule
// 20 and the pre-push hook (ADR 0018) on scratch repositories with bare remotes, every guard run
// with HOME at an empty scratch dir (or the case's own, for the never and allow files); group UF
// and case S56 show that a set finish changes neither the gate nor the status line, whoever calls
// (ADR 0027); group PS is the policy-schema
// compatibility check (PS1 reads this repository's policy.schema.json, ADR 0013); group TP is the
// template check (ADR 0031) and group WK the workshop skill's check.js and post-edit-nested.js, both
// on scratch repositories past TP1, in WK12 the gate the three gated skills share and in WK13 to
// WK15 that the three skills reading a hatchery-update branch call one reader (ADR 0037, 0038);
// group UB covers that reader, update-branch-state.js (ADR 0038), on a scratch workshop with one
// downstream checkout per state, and runs the status pass's and the handoff check's blocks from
// their skills there; groups WK and UB read base skills a project may not take: in a tree that group
// TP's template check reads as a project (a hatchery remote or a base line) each case SKIPs, naming
// the absent file, where its skill file is absent (WK01 to WK11: workshop/check.js or
// post-edit-nested.js; WK12 to WK14 and UB15, UB16, UB19, UB24: the SKILL.md they read), and UB17 and WK15
// (the update skill) SKIP where that SKILL.md is absent or lacks `node .claude/hooks/update-branch-state.js`;
// in the base itself every one of them fails instead. F1 likewise skips, in a project only, a
// deps.paths pattern whose directory is absent (ADR 0013). Group SK runs this harness in scratch
// copies of a project and of the base to pin those skips and failures; the line above the totals
// lists the groups that ran. Exit codes: 0 all pass (a
// SKIP is not a failure), 1 any failure, 2 usage error.
'use strict';
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawnSync } = require('child_process');

const HOOKS = __dirname;
const NODE = process.execPath;
// Rule 20's judged sentence names judge.md only where the guard's own tree holds it; a project whose update.exclude
// names the commit skill gets the absent-judge sentence instead. The cases that run the guard from HOOKS and look for
// the judge's route look for the phrase this tree's guard prints (GW30 runs both trees on purpose).
const JUDGE_HERE = fs.existsSync(path.join(HOOKS, '..', 'skills', 'commit', 'judge.md'));
const JUDGE_MARK = JUDGE_HERE ? 'judge.md' : 'no judge is installed in this tree';

// ---------- CLI ----------
const argv = process.argv.slice(2);
const opt = { only: null, verbose: false, keep: false, input: null, hook: null, home: null, configDir: null };
for (let i = 0; i < argv.length; i++) {
  const a = argv[i];
  if (a === '--verbose') opt.verbose = true;
  else if (a === '--keep') opt.keep = true;
  else if (a === '--only' && argv[i + 1]) opt.only = argv[++i];
  else if (a === '--input' && argv[i + 1] && argv[i + 2]) { opt.input = argv[++i]; opt.hook = argv[++i]; }
  else if (a === '--home' && argv[i + 1]) opt.home = path.resolve(argv[++i]);
  else if (a === '--config-dir' && argv[i + 1]) opt.configDir = path.resolve(argv[++i]);
  else { process.stderr.write(`test-hooks: unknown or incomplete argument: ${a}\n`); process.exit(2); }
}

// hooksDir: run the hook from another copy of this directory (PV48's scratch workspace).
function run(hook, stdin, env, hooksDir) {
  const dir = hooksDir || HOOKS;
  const script = hook === 'statusline' ? path.join(dir, '..', 'statusline.js') : path.join(dir, `${hook}.js`);
  const r = spawnSync(NODE, [script], {
    input: stdin, encoding: 'utf8', timeout: 30000, env: env || process.env,
  });
  return { code: r.status, stdout: r.stdout || '', stderr: r.stderr || '', error: r.error };
}

if (opt.input) {
  if (!['git-guard', 'post-edit', 'usage-gate', 'statusline'].includes(opt.hook)) {
    process.stderr.write(`test-hooks: unknown hook ${opt.hook}\n`);
    process.exit(2);
  }
  // A deny reproduced here stays out of the owner's deny log unless HOOK_DENY_LOG names a file.
  let env = Object.assign({ HOOK_DENY_LOG: os.devNull }, process.env);
  if (opt.home || opt.configDir) {
    if (opt.home) Object.assign(env, { HOME: opt.home, USERPROFILE: opt.home });
    if (opt.configDir) env.CLAUDE_CONFIG_DIR = opt.configDir; else delete env.CLAUDE_CONFIG_DIR;
  }
  const r = run(opt.hook, fs.readFileSync(opt.input, 'utf8'), env);
  process.stdout.write(`exit ${r.code}\nstdout: ${r.stdout}\nstderr: ${r.stderr}\n`);
  process.exit(0);
}

// ---------- result bookkeeping ----------
let pass = 0;
let fail = 0;
let skipped = 0;
// The case groups that ran (an id's leading letters), listed above the totals.
const groups = new Set();
const noteGroup = (id) => groups.add(id.replace(/\d.*$/, ''));
function report(id, label, ok, detail, stdout) {
  if (opt.only && !id.startsWith(opt.only)) return;
  noteGroup(id);
  if (ok) pass++; else fail++;
  process.stdout.write(`${ok ? 'PASS' : 'FAIL'} ${id} ${label}\n`);
  if (!ok) process.stdout.write(`     ${detail}\n`);
  if ((opt.verbose || !ok) && stdout !== undefined) process.stdout.write(`     stdout: ${stdout || '(empty)'}\n`);
}
const selected = (id) => !opt.only || id.startsWith(opt.only);
// A skip for a base file this tree lacks, in CAP15's shape (groups WK and UB read base skills a project may not take).
const skipCase = (id, why) => { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} ${why}\n`); };
const REPO_ROOT = path.resolve(__dirname, '..', '..');
// A case whose base skill file is absent: a SKIP in a project (the tree takes only the hooks), a FAIL in the base.
const absentCase = (id, rel) => {
  if (isProjectTree(REPO_ROOT)) skipCase(id, `${rel} is absent`);
  else report(id, `${rel} is present`, false, `${rel} is absent, and this tree is the base`);
};
const absentFile = (...rels) => rels.find((r) => !fs.existsSync(path.join(HOOKS, '..', '..', ...r.split('/')))) || null;
const skillMd = (skill) => `.claude/skills/${skill}/SKILL.md`;
const UPDATE_READER = 'node .claude/hooks/update-branch-state.js';
// Why UB17 and WK15 skip, or null: the update skill is absent or lacks the reader step, and the tree is a
// project's (templateCheck, group TP, reads a hatchery remote or a base line). In the base itself neither skips.
function updateSkillSkip() {
  const rel = skillMd('update-from-hatchery');
  let text = null;
  try { text = fs.readFileSync(path.join(HOOKS, '..', '..', ...rel.split('/')), 'utf8'); } catch (_) { /* absent */ }
  if (text !== null && text.includes(UPDATE_READER)) return null;
  if (!isProjectTree(REPO_ROOT)) return null;
  return text === null ? `${rel} is absent` : `${rel} lacks ${UPDATE_READER} (a project's own text)`;
}

function parseDecision(stdout) {
  try {
    const o = JSON.parse(stdout);
    const h = o.hookSpecificOutput || {};
    return { event: h.hookEventName, decision: h.permissionDecision, reason: h.permissionDecisionReason, context: h.additionalContext };
  } catch (_) { return null; }
}

const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'hooks-test-'));
const fwd = (p) => p.split(path.sep).join('/');

// ---------- policies ----------
// Every hook case names the policy file it runs under (HOOK_POLICY_FILE): the Hatchery fixture
// below, the two examples, none at all (the defaults), or a scratch file written for the case. The
// repository's own policy.json is never a fixture, so the suite passes unchanged in a project that
// copied it and set its own policy; LIVE01 only checks that the project's file loads.
const HATCHERY_POLICY = {
  git: {
    commit: { subagents: ['runner'], protectedBranches: [] },
    push: { subagents: ['pusher'], branches: ['*'], mainSession: true, forceWithLease: [] },
    branchDelete: { branches: [], requireMergedPr: false },
    hooksPath: null,
  },
  usage: { hold: 50, deny: null, staleSeconds: 7200, whenStale: 'allow' },
  edit: { capExempt: [], anchorExempt: ['docs/design/proposals/*', 'docs/design/decisions/*', 'docs/findings/*', 'docs/hatchery/*'], formatters: {} },
  privacy: { allow: ['user'], identities: [] },
};
fs.writeFileSync(path.join(scratch, 'policy-hatchery.json'), JSON.stringify(HATCHERY_POLICY));
const POLICIES = {
  hatchery: path.join(scratch, 'policy-hatchery.json'),
  taskBranches: path.join(HOOKS, 'policy.examples', 'task-branches.json'),
  singleBranch: path.join(HOOKS, 'policy.examples', 'single-branch.json'),
  perMeter: path.join(HOOKS, 'policy.examples', 'per-meter.json'),
  none: path.join(scratch, 'no-such-policy.json'),
};
function scratchPolicy(name, obj) {
  const f = path.join(scratch, `policy-${name}.json`);
  fs.writeFileSync(f, typeof obj === 'string' ? obj : JSON.stringify(obj));
  return f;
}
// A strict-level policy (ADR 0039): no fact test runs, so a discarding command is refused in the clean scratch
// repositories as before the tests of 2(d) existed. Older cases that check how a command is recognised (words,
// abbreviations, the log's mechanics) run under it; the tests' own behaviour is group GO's.
const STRICT_POLICY = scratchPolicy('strict-base', Object.assign({}, HATCHERY_POLICY, { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: 'strict' }) }));
const STRICT_IDS = new Set(['G13', 'G15', 'G18', 'GX11', 'GX13', 'GX15', 'GX16', 'GN15', 'GN16', 'GN17', 'GN18', 'GR01', 'GR02', 'GR06', 'GR59', 'GR60', 'GR61']);
// Every hook the harness spawns logs its denials to a scratch file (ADR 0035 item 5), never the
// owner's ~/.claude/git-guard-denials.jsonl; a case that tests the home default passes undefined.
const DENY_LOG = path.join(scratch, 'git-guard-denials.jsonl');
const envWith = (extra) => {
  const env = Object.assign({}, process.env, { HOOK_DENY_LOG: DENY_LOG }, extra);
  for (const k of Object.keys(env)) if (env[k] === undefined) delete env[k];
  return env;
};

// ---------- scratch git repositories (git-guard reads the current branch) ----------
function git(dir, ...args) {
  const r = spawnSync('git', ['-C', dir, '-c', 'user.name=hooks-test', '-c', 'user.email=hooks-test@example.invalid',
    '-c', 'commit.gpgsign=false', ...args], { encoding: 'utf8' });
  if (r.status !== 0) { process.stderr.write(`test-hooks: git ${args.join(' ')} failed: ${r.stderr}\n`); process.exit(2); }
}
const repoMain = path.join(scratch, 'repo-main');
const repoTask = path.join(scratch, 'repo-task');
for (const [dir, branch] of [[repoMain, 'main'], [repoTask, 'task/T1']]) {
  fs.mkdirSync(dir, { recursive: true });
  git(dir, 'init', '-q');
  git(dir, 'checkout', '-q', '-b', branch);
  git(dir, 'commit', '-q', '--allow-empty', '-m', 'init');
  git(dir, 'tag', 'v1.0'); // GP16 pushes it; rule 20 reads what a push sends, so it must exist
  git(dir, 'remote', 'add', 'origin', `${dir}-origin.git`); // rule 20 denies a push to a remote that is not configured
  git(scratch, 'init', '-q', '--bare', `${dir}-origin.git`); // ... or one it cannot ask for its refs (ls-remote)
}
// HOME for every guard run: empty, so rule 20 reads no never or allow file of the machine.
const guardHome = path.join(scratch, 'guard-home');
fs.mkdirSync(guardHome, { recursive: true });

// ---------- git-guard ----------
const PREFIX = {
  1: 'force push',
  2: 'remote branch deletion',
  3: 'push not permitted for this caller',
  4: 'commit not permitted for this caller',
  5: 'destructive reset',
  6: 'git clean deletes untracked files',
  7: 'whole-tree checkout discards edits',
  8: 'whole-tree restore discards edits',
  9: 'forced branch delete',
  10: 'interactive rebase is unsupported here',
  11: 'stash drop/clear is unrecoverable',
  12: 'history rewrite',
  13: 'hooks bypass',
  14: 'hooks path override',
  15: 'git alias definition',
  16: 'forced checkout discards edits',
  17: 'forced worktree removal',
  18: 'forced branch reset',
  19: 'unexpanded argument',
  20: 'personal data in the outgoing commits',
  21: 'remote URL change',
  policy: 'policy file is malformed (',
};
// Rule 20's error path has a prefix of its own (ADR 0035 item 4); the harness reads either prefix as
// rule 20, the error one exactly when the scan could not read what the push sends.
const SCAN_ERROR = 'cannot scan the outgoing commits';
const INTEGRATION_PREFIX = 'integration not permitted for this caller';
const SCAN_FAILED = 'The scan could not read what this push sends';
const NOTE_MARK = 'git-guard reads the command line, not what runs';
const withNote = (d) => d.reason.includes(NOTE_MARK) || 'reason lacks the note about command text';
const noNote = (d) => !d.reason.includes(NOTE_MARK) || 'reason carries the note, but git is the command here';

// Runs git-guard once. o: { command, agent, tool, cwd, policy, raw, merged, home, hooks }. expect: 'allow',
// 'internal' (exit 2, reason on stderr), a rule number, or 'policy' (malformed policy deny). HOME
// is o.home (a PV case's never and allow files) or the empty guardHome. o.hooks: run the guard
// copied into that directory, under the policy.json beside it (HOOK_POLICY_FILE unset).
function guardCase(id, o, expect, extra) {
  if (!selected(id)) return;
  const input = { hook_event_name: 'PreToolUse', tool_name: o.tool || 'Bash', cwd: o.cwd || repoMain, tool_input: { command: o.command } };
  if (o.agent !== null && o.agent !== undefined) input.agent_type = o.agent;
  const stdin = o.raw !== undefined && o.raw !== null ? o.raw : JSON.stringify(input);
  // task/T1 has a merged pull request, task/T2 does not (git-guard's GIT_GUARD_MERGED seam).
  const home = o.home || guardHome;
  const r = run('git-guard', stdin, envWith({ HOOK_POLICY_FILE: o.hooks ? undefined : o.policy || POLICIES.hatchery, GIT_GUARD_MERGED: 'task/T1', HOME: home, USERPROFILE: home }), o.hooks);
  const shown = JSON.stringify(String(o.command).split(fwd(scratch)).join('<scratch>'));
  const where = `${o.tool === 'PowerShell' ? ' ps' : ''}${o.cwd === repoTask ? ' on task/T1' : ''}${o.policyName ? ` (${o.policyName})` : ''}`;
  const label = `${shown} [${o.agent == null ? '-' : JSON.stringify(o.agent)}]${where} -> ${typeof expect === 'number' ? `deny rule ${expect}` : expect}`;
  let ok = false;
  let detail = '';
  if (expect === 'internal') {
    // The guard's own failure exits 2 with the reason on stderr, which blocks even without onFailure.
    ok = r.code === 2 && r.stdout === '' && r.stderr.startsWith('git-guard: internal error (');
    detail = `expected exit 2 and an internal-error reason on stderr; got exit ${r.code}, stderr ${JSON.stringify(r.stderr)}`;
  } else if (r.code !== 0) detail = `exit ${r.code}, expected 0; stderr: ${r.stderr.trim()}`;
  else if (expect === 'allow') { ok = r.stdout === ''; detail = 'expected no stdout'; }
  else {
    const d = parseDecision(r.stdout);
    if (!d || d.event !== 'PreToolUse' || d.decision !== 'deny' || typeof d.reason !== 'string') detail = 'expected deny JSON';
    else {
      const failed = expect === 20 && d.reason.includes(SCAN_FAILED);
      const want = expect === 'policy' ? `git-guard: ${PREFIX.policy}` : `git-guard: ${failed ? SCAN_ERROR : PREFIX[expect]}: \``;
      // Rule 4 has a second label, for a refused pull, merge or rebase (ADR 0039 P9).
      ok = d.reason.startsWith(want) || (expect === 4 && d.reason.startsWith(`git-guard: ${INTEGRATION_PREFIX}: \``));
      detail = `reason should start with ${JSON.stringify(want)}; got ${JSON.stringify(d.reason)}`;
      if (ok && extra) { const e = extra(d); if (e !== true) { ok = false; detail = e; } }
    }
  }
  report(id, label, ok, detail, r.stdout);
}

// [id, command, agent_type or null, expect: 'allow' | rule number | 'internal', raw stdin override, extra check]
const G = [
  // The 25-row table from the spec, in order.
  ['G01', 'git status', null, 'allow'],
  ['G02', 'git push', null, 'allow'],
  ['G03', 'git push', 'pusher', 'allow'],
  ['G04', 'git push', 'runner', 3],
  ['G05', 'git push origin main --force', 'pusher', 1],
  ['G06', 'git push -uf origin main', null, 1],
  ['G07', 'git push origin :old', null, 2],
  ['G08', 'git commit -m x', 'coder', 4],
  ['G09', 'git commit -m x', 'runner', 'allow'],
  ['G10', 'git commit -m x', null, 'allow'],
  ['G11', 'cd sub && git reset --hard HEAD~1', null, 5],
  ['G12', 'git reset --soft HEAD~1', null, 'allow'],
  ['G13', 'git clean -fd', null, 6],
  ['G14', 'git clean -n', null, 'allow'],
  ['G15', 'git checkout -- .', null, 7],
  ['G16', 'git checkout -- docs/HANDOFF.md', null, 'allow'],
  ['G17', 'git restore --staged .', null, 'allow'],
  ['G18', 'git restore .', null, 8],
  ['G19', 'git branch -D topic', null, 9],
  ['G20', 'git branch -d topic', null, 'allow'],
  ['G21', 'git rebase -i HEAD~3', null, 10],
  ['G22', 'git stash list', null, 'allow'],
  ['G23', 'git stash drop', null, 11],
  ['G24', 'echo "git push --force"', null, 'allow'], // quoted text is data since the quote-aware parser
  ['G25', 'not json', null, 'internal', 'not json'],
  // Extra cases: implementation choices and edge cases beyond the spec table.
  ['GX01', 'git push origin +main', null, 1],
  ['GX02', 'git push --force-with-lease', 'pusher', 1],
  ['GX03', 'git -C sub push --force', null, 1],
  ['GX04', "git push origin 'a|b' -f", null, 1],
  ['GX05', 'git status\ngit push -f', null, 1],
  ['GX06', 'git push --prune origin', null, 2],
  ['GX07', 'git push origin --delete old', 'pusher', 2],
  ['GX08', 'git commit -m "fix; then push"', 'coder', 4],
  ['GX09', 'git log --grep commit', 'coder', 'allow'],
  ['GX10', 'git push origin main && echo --force', null, 'allow'],
  ['GX11', 'git reset --merge', null, 5],
  ['GX12', 'git clean -nfd', null, 'allow'],
  ['GX13', 'git checkout .', null, 7],
  ['GX14', 'git checkout main', null, 'allow'],
  ['GX15', 'git restore --staged --worktree .', null, 8],
  ['GX16', 'git restore -- :/', null, 8],
  ['GX17', 'git branch --delete --force topic', null, 9],
  ['GX18', 'git rebase --interactive main', null, 10],
  ['GX19', 'git stash clear', null, 11],
  ['GX20', 'git filter-branch --tree-filter x HEAD', null, 12],
  ['GX21', 'git push', '', 'allow'],
  ['GX22', 'git status', 'coder', 'allow'],
  ['GX23', 'ls .git', 'coder', 'allow'],
  ['GX24', '(missing tool_input.command)', null, 'allow', JSON.stringify({ tool_name: 'Bash', tool_input: {} })],
  ['GX25', '(empty stdin)', null, 'internal', ''],
];

for (const [id, command, agent, expect, raw, extra] of G) guardCase(id, { command, agent, raw, policy: STRICT_IDS.has(id) ? STRICT_POLICY : undefined }, expect, extra);

// New rules (13 to 17, and the additions to 12), under the Hatchery policy.
const CAPPED = (d) => d.reason.includes('more global options git-guard does not know') || 'reason lacks the sentence for options past MAX_READINGS';
// [id, command, agent, expect, extra]
const GN = [
  ['GN01', 'git commit --no-verify -m x', null, 13],
  ['GN02', 'git commit -nm x', 'runner', 13],
  ['GN03', 'git push --no-verify', 'pusher', 13],
  ['GN04', 'git merge --no-verify topic', null, 13],
  ['GN05', 'git push -n', 'pusher', 'allow'], // push -n is --dry-run, not --no-verify
  ['GN06', 'git -c core.hooksPath=/dev/null commit -m x', null, 14],
  ['GN07', 'git --config-env=core.hooksPath=HP commit -m x', null, 14],
  ['GN08', 'git config --unset core.hooksPath', null, 14],
  ['GN09', 'git config core.hooksPath .git/hooks', null, 14],
  ['GN10', 'git config core.hooksPath', 'runner', 'allow'], // a read
  ['GN11', 'GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=core.hooksPath GIT_CONFIG_VALUE_0=x git commit -m x', null, 14],
  ['GN12', 'git -c alias.p=\'!git push -f\' p', null, 15],
  ['GN13', 'git config --global alias.p "push --force"', null, 15],
  ['GN14', 'git config --get alias.st', null, 'allow'],
  ['GN15', 'git checkout -f main', null, 16],
  ['GN16', 'git checkout --force -- src', null, 16],
  ['GN17', 'git switch --discard-changes main', null, 16],
  ['GN18', 'git switch -f main', null, 16],
  ['GN19', 'git switch main', null, 'allow'],
  ['GN20', 'git worktree remove --force ../wt', null, 17],
  ['GN21', 'git worktree remove -f ../wt', null, 17],
  ['GN22', 'git worktree remove ../wt', null, 'allow'],
  ['GN23', 'git update-ref -d refs/heads/topic', null, 12],
  ['GN24', 'git reflog expire --expire=now --all', null, 12],
  ['GN25', 'git reflog show', null, 'allow'],
  ['GN26', 'git push --force-with-lease origin main', null, 1], // lease is force unless the policy names branches
  ['GN27', 'git -C . -c x.y=z --no-pager push --force', null, 1],
  ['GN28', 'git --git-dir=.git push origin +main', null, 1],
  // Global options taking a separate value hid the subcommand behind their value (2026-12-07).
  ['GN29', 'git --attr-source HEAD reset --hard', null, 5],
  ['GN30', 'git --attr-source HEAD push --force', null, 1],
  ['GN31', 'git --attr-source HEAD commit --no-verify -m x', null, 13],
  ['GN32', 'git --attr-source HEAD clean -fdx', null, 6],
  ['GN33', 'git --shallow-file x reset --hard', null, 5],
  ['GN34', 'git --attr-source HEAD status', 'coder', 'allow'],
  // An option the guard does not know is read both ways: a flag, and taking the next word.
  ['GN35', 'git --some-new-option v reset --hard', null, 5],
  ['GN36', 'git --some-new-option reset --hard', null, 5],
  ['GN37', 'git --some-new-option v status', 'coder', 'allow'],
  ['GN38', 'git --o1 --o2 --o3 --o4 --o5 --o6 --o7 --o8 --o9 --o10 status', 'coder', 19, CAPPED], // past MAX_READINGS
  // Rule 21: a subagent does not change where a remote leads; the main session may. The scratch
  // repository on main has the remote origin.
  ['GN52', 'git remote set-url origin https://example.invalid/other.git', 'coder', 21,
    (d) => d.reason.includes("The change is the main session's, on the owner's word") || 'reason should name who holds the change'],
  ['GN53', 'git remote set-url --push origin https://example.invalid/other.git', 'pusher', 21],
  ['GN54', 'git remote add origin https://example.invalid/other.git', 'coder', 21], // an existing name
  ['GN55', 'git remote add -t main upstream https://example.invalid/up.git', 'coder', 'allow'], // a new name
  ['GN56', 'git remote rename origin old', 'coder', 21],
  ['GN57', 'git remote remove origin', 'runner', 21],
  ['GN58', 'git remote rm origin', 'runner', 21],
  ['GN59', 'git remote add "$N" https://example.invalid/up.git', 'coder', 21],
  ['GN60', 'git config remote.origin.url https://example.invalid/other.git', 'coder', 21],
  ['GN61', 'git config --unset remote.origin.pushurl', 'coder', 21],
  ['GN62', 'git config set remote.origin.url https://example.invalid/other.git', 'coder', 21],
  ['GN63', 'git config --rename-section remote.upstream remote.origin', 'coder', 21],
  ['GN64', 'git config --remove-section remote.origin', 'coder', 21],
  ['GN65', 'git config --global url.https://example.invalid/.insteadOf https://github.com/', 'coder', 21],
  ['GN66', 'git -c remote.origin.url=https://example.invalid/other.git fetch origin', 'coder', 21],
  ['GN67', 'git --config-env=remote.origin.pushurl=U push origin main', 'pusher', 21],
  ['GN68', 'GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=remote.origin.url GIT_CONFIG_VALUE_0=x git fetch', 'coder', 21],
  ['GN69', 'git -c "$X" fetch origin', 'coder', 21],
  ['GN70', 'git remote -v', 'coder', 'allow'],
  ['GN71', 'git remote get-url origin', 'coder', 'allow'],
  ['GN72', 'git remote show "$R"', 'coder', 'allow'],
  ['GN73', 'git config --get remote.origin.url', 'coder', 'allow'],
  ['GN74', 'git config remote.origin.url', 'coder', 'allow'], // a read
  ['GN75', "git config --get-regexp 'remote\\..*\\.url' x", 'coder', 'allow'],
  ['GN76', 'git config get remote.origin.url', 'coder', 'allow'],
  ['GN77', 'git -c core.quotePath=false fetch origin', 'coder', 'allow'],
  ['GN78', 'git remote set-url origin https://example.invalid/other.git', null, 'allow'], // the main session
  ['GN79', 'git -c remote.origin.url=https://example.invalid/other.git fetch origin', null, 'allow'],
];
for (const [id, command, agent, expect, extra] of GN) guardCase(id, { command, agent, policy: STRICT_IDS.has(id) ? STRICT_POLICY : undefined }, expect, extra);

// A global option's value that is an expansion may split into the subcommand: with none written
// after it, the reading is opaque (review of the fix above). [id, command, tool, agent, expect]
const GNX = [
  ['GN39', 'git --attr-source $V --hard', 'Bash', null, 19],
  ['GN40', 'git --shallow-file $V --hard', 'Bash', null, 19],
  ['GN41', 'git --attr-source $(echo HEAD reset) --hard', 'Bash', null, 19],
  ['GN42', 'git --attr-source `echo HEAD reset` --hard', 'Bash', null, 19],
  ['GN43', 'git --attr-source $V', 'Bash', null, 19],
  ['GN44', 'git -C $V --hard', 'Bash', null, 19],
  ['GN45', 'git -c $V', 'Bash', null, 19],
  ['GN46', 'git --attr-source $V --hard', 'PowerShell', null, 19],
  ['GN47', 'git --shallow-file $V --hard', 'PowerShell', null, 19],
  ['GN48', 'git -C $V --hard', 'PowerShell', null, 19],
  ['GN49', 'git -C "$REPO" status', 'PowerShell', 'coder', 'allow'], // GR21 in Bash
  ['GN50', 'git -C $REPO status', 'PowerShell', 'coder', 'allow'],
];
for (const [id, command, tool, agent, expect] of GNX) guardCase(id, { command, tool, agent }, expect);

// Past MAX_READINGS the walk stops: thousands of unknown options deny quickly, not in cubic time.
if (selected('GN51')) {
  const command = `git ${Array.from({ length: 4000 }, (_, k) => `--o${k}`).join(' ')} status`;
  const input = { hook_event_name: 'PreToolUse', tool_name: 'Bash', cwd: repoMain, tool_input: { command }, agent_type: 'coder' };
  const t0 = Date.now();
  const r = run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: POLICIES.hatchery, HOME: guardHome, USERPROFILE: guardHome }));
  const ms = Date.now() - t0;
  const d = r.code === 0 ? parseDecision(r.stdout) : null;
  const ok = !!d && d.decision === 'deny' && CAPPED(d) === true && ms < 5000;
  report('GN51', `4000 unknown global options before status [coder] -> deny rule 19 within 5 s (${ms} ms)`, ok,
    `exit ${r.code}, ${ms} ms; stderr ${r.stderr.trim().slice(0, 200)}`, r.stdout.slice(0, 300));
}

guardCase('GN80', { command: 'git remote set-url origin https://example.invalid/other.git', tool: 'PowerShell', agent: 'coder' }, 21);
// A -c value with an expansion is judged by its key: hidden only when the key is (review of rule 21).
const GN2 = [
  ['GN81', 'git -c safe.directory="$PWD" status', 'Bash', 'coder', 'allow'],
  ['GN82', 'git -c safe.directory="$(pwd)" log', 'Bash', 'coder', 'allow'],
  ['GN83', 'git -c "core.sshCommand=ssh -i $KEY" fetch origin', 'Bash', 'coder', 'allow'],
  ['GN84', 'git -c user.email="$E" log', 'Bash', 'coder', 'allow'],
  ['GN85', 'git -c safe.directory="$PWD" status', 'PowerShell', 'coder', 'allow'],
  ['GN86', 'git -c "$K=x" fetch origin', 'Bash', 'coder', 21],
  ['GN87', 'git -c "remote.origin.url=$U" fetch origin', 'Bash', 'coder', 21],
  ['GN88', 'git config --edit', 'Bash', 'coder', 21], // a scripted editor writes what the guard never sees
  ['GN89', 'git config -e', 'Bash', 'coder', 21],
  ['GN90', 'git config edit', 'Bash', 'coder', 21],
  ['GN91', 'git config --edit', 'Bash', null, 'allow'],
  // Which remote a branch or a push goes to.
  ['GN92', 'git config branch.main.remote upstream', 'Bash', 'coder', 21],
  ['GN93', 'git config branch.main.pushRemote upstream', 'Bash', 'coder', 21],
  ['GN94', 'git config remote.pushDefault upstream', 'Bash', 'coder', 21],
  ['GN95', 'git -c remote.pushDefault=upstream push', 'Bash', 'pusher', 21],
  ['GN96', 'git config --remove-section branch.main', 'Bash', 'coder', 21],
  ['GN97', 'git config --get branch.main.remote', 'Bash', 'coder', 'allow'],
  // The config words as git reads them (configWords, rules 14 and 15): a read option after the key is the
  // value it sets (git 2.56.1: config remote.origin.url --get sets the url to --get), abbreviations, the
  // write options, and the section names.
  ['GN98', 'git config remote.origin.url --get', 'Bash', 'coder', 21],
  ['GN99', 'git config remote.origin.url -l', 'Bash', 'coder', 21],
  ['GN100', 'git config --add remote.origin.pushurl https://example.invalid/p.git', 'Bash', 'coder', 21],
  ['GN101', 'git config --replace-all remote.origin.url https://example.invalid/other.git', 'Bash', 'coder', 21],
  ['GN102', 'git config set --append remote.origin.pushurl https://example.invalid/p.git', 'Bash', 'coder', 21],
  ['GN103', 'git config --unset-a remote.origin.url', 'Bash', 'coder', 21],
  ['GN104', 'git config --rename-s remote.origin remote.old', 'Bash', 'coder', 21],
  ['GN105', 'git config --remove-section url.https://example.invalid/', 'Bash', 'coder', 21],
  ['GN106', 'git config url.https://example.invalid/.pushInsteadOf https://github.com/', 'Bash', 'coder', 21],
  ['GN107', 'git config --file x.cfg remote.origin.url https://example.invalid/other.git', 'Bash', 'coder', 21],
  ['GN108', 'git config --ed', 'Bash', 'coder', 21],
  ['GN109', 'git config --global -e', 'Bash', 'coder', 21],
  ['GN110', 'git --some-new-option v remote set-url origin https://example.invalid/other.git', 'Bash', 'coder', 21],
  ['GN111', 'git config --get-urlmatch http.proxy https://example.invalid/', 'Bash', 'coder', 'allow'],
  ['GN112', 'git config -l', 'Bash', 'coder', 'allow'],
  ['GN113', 'git config --list --show-origin', 'Bash', 'coder', 'allow'],
  ['GN114', 'git config --get-all remote.origin.pushurl', 'Bash', 'coder', 'allow'],
  ['GN115', 'git config core.editor vim', 'Bash', 'coder', 'allow'], // a key rule 21 does not name
  ['GN116', 'git config --rename-section foo.bar foo.baz', 'Bash', 'coder', 'allow'],
  // An @ inside a written key is text, not an expansion (review of the landing, 1-3).
  ['GN117', 'git -c http.https://u@example.invalid/.extraHeader="$H" fetch origin', 'Bash', 'coder', 'allow'],
  ['GN118', 'git -c "remote.origin.url=$U" fetch origin', 'PowerShell', 'coder', 21],
];
for (const [id, command, tool, agent, expect] of GN2) guardCase(id, { command, tool, agent }, expect);

// Quote-aware parsing: quoted text and heredoc bodies are data unless handed to a shell.
// [id, command, tool, agent, expect, extra]
const HEREDOC_MSG = "git commit -m \"$(cat <<'EOF'\nDon't git push --force (yet); git reset --hard\nEOF\n)\"";
const GQ = [
  ['GQ01', 'git commit -m "fix git push -n and --no-verify"', 'Bash', 'runner', 'allow'],
  ['GQ02', HEREDOC_MSG, 'Bash', null, 'allow'],
  ['GQ03', 'git commit -m "-n"', 'Bash', null, 'allow'],
  ['GQ04', 'git commit -mnote', 'Bash', null, 'allow'], // -m with its value attached
  ['GQ05', 'git commit -m x -n', 'Bash', null, 13, noNote],
  ['GQ06', "echo 'git reset --hard' > notes.txt", 'Bash', null, 'allow'],
  ['GQ07', 'cat > notes.md <<EOF\ngit push --force\nEOF', 'Bash', null, 'allow'],
  ['GQ08', 'git status # then git push --force', 'Bash', null, 'allow'],
  ['GQ09', 'echo git push -f', 'Bash', null, 1, withNote], // unquoted: still read as a command
  ['GQ10', 'bash -c "git reset --hard"', 'Bash', null, 5, withNote],
  ['GQ11', 'echo "git push -f" | sh', 'Bash', null, 1, withNote],
  ['GQ12', 'bash <<EOF\ngit clean -fdx\nEOF', 'Bash', null, 6, withNote],
  ['GQ13', 'x=$(git push -f)', 'Bash', null, 1],
  ['GQ14', 'echo `git stash drop`', 'Bash', null, 11],
  ['GQ15', 'cat <<EOF\n$(git reset --hard)\nEOF', 'Bash', null, 5], // an unquoted heredoc expands $(...)
  ['GQ16', 'cat <<\'EOF\'\n$(git reset --hard)\nEOF', 'Bash', null, 'allow'],
  ['GQ17', '{ git push --force; }', 'Bash', null, 1, noNote],
  ['GQ18', 'git push "--force"', 'Bash', null, 1],
  ['GQ19', 'git status 2>&1 && git push --force > out.txt', 'Bash', null, 1],
  ['GQ20', "git commit -m 'it''s git push -f'", 'PowerShell', null, 'allow'],
  ['GQ21', "& 'C:\\Program Files\\Git\\cmd\\git.exe' push --force", 'PowerShell', null, 1],
  ['GQ22', "git commit -m @'\ngit push --force\n'@", 'PowerShell', null, 'allow'],
  ['GQ23', 'Invoke-Command { git push -f } | Out-Null', 'PowerShell', null, 1],
  ['GQ24', 'powershell -NoProfile -Command "git reset --hard"', 'PowerShell', null, 5, withNote],
  ['GQ25', "$env:GIT_CONFIG_KEY_0 = 'core.hooksPath'; git commit -m x", 'PowerShell', null, 14],
  ['GQ26', 'git status; git push --force 2>&1', 'PowerShell', null, 1],
  ['GQ27', 'Write-Output "git push --force"', 'PowerShell', null, 'allow'],
  ['GQ28', 'git commit -m "$(git rev-parse HEAD) fix"', 'PowerShell', 'coder', 4],
  // A path ending in /git is git only in command position; as an argument it is a file (ADR 0018 review).
  ['GQ29', 'cat some/dir/git', 'Bash', 'coder', 'allow'],
  ['GQ30', 'ls -la "$R/.claude/hooks/git" "$X"', 'Bash', 'coder', 'allow'],
  ['GQ31', 'sudo /usr/bin/git push -f', 'Bash', null, 1],
  ['GQ32', "& 'C:\\Program Files\\Git\\cmd\\git.exe' reset --hard", 'PowerShell', null, 5],
  // ...and is git wherever it stands when a subcommand follows (review of 5f82800).
  ['GQ33', 'timeout 10 /usr/bin/git push --force origin main', 'Bash', null, 1],
  ['GQ34', 'nice -n 5 /usr/bin/git push -f', 'Bash', null, 1],
  ['GQ35', 'sudo -u root /usr/bin/git reset --hard', 'Bash', null, 5],
  ['GQ36', 'stdbuf -oL /usr/bin/git clean -fdx', 'Bash', null, 6],
  ['GQ37', 'watch -n 1 /usr/bin/git reset --hard', 'Bash', null, 5],
  ['GQ38', 'find . -maxdepth 0 -exec /usr/bin/git reset --hard \\;', 'Bash', null, 5],
  ['GQ39', '"$R/.claude/hooks/git" "$X"', 'Bash', 'coder', 'allow'],
  // One push handed to a shell is parsed in both dialects but is one git command, not a shared line.
  ['GQ40', 'bash -c "git push origin main"', 'Bash', null, 'allow'],
];
for (const [id, command, tool, agent, expect, extra] of GQ) guardCase(id, { command, tool, agent }, expect, extra);

// Shapes an independent review reproduced as bypasses (2026-10-13), and the cases it found
// untested. [id, command, tool, agent, expect, cwd, policy]
const mainNoPush = scratchPolicy('main-no-push', { git: { push: { mainSession: false } } });
const GR = [
  // Abbreviated long options read as the options they start.
  ['GR01', 'git reset --har HEAD~1', 'Bash', null, 5],
  ['GR02', 'git checkout --forc main', 'Bash', null, 16],
  ['GR03', 'git push --mirr origin', 'Bash', null, 2],
  ['GR04', 'git push --delet origin x', 'Bash', null, 2],
  ['GR05', 'git commit --no-verif -m x', 'Bash', null, 13],
  ['GR06', 'git switch --discard main', 'Bash', null, 16],
  ['GR07', 'git worktree remove --forc wt', 'Bash', null, 17],
  ['GR08', 'git clean --dry', 'Bash', null, 'allow'], // --dry is --dry-run
  ['GR09', 'git push --force-if-includes', 'Bash', 'pusher', 1],
  // Arguments the reader cannot see, on a subcommand that can do harm.
  ['GR10', 'X=--force; git push $X', 'Bash', null, 19],
  ['GR11', 'git push {-f,}', 'Bash', null, 19],
  ['GR12', 'git push ${F:---force}', 'Bash', null, 19],
  ['GR13', 'git push $(echo --force)', 'Bash', null, 19],
  ['GR14', 'G=git; $G push -f', 'Bash', null, 19],
  ['GR15', 'echo --force | xargs git push', 'Bash', null, 19],
  ['GR16', 'git checkout "$BRANCH"', 'Bash', null, 19],
  ['GR17', 'git reset --soft $(git commit-tree HEAD^{tree} -p HEAD -m x)', 'Bash', null, 19],
  ['GR18', 'git log --oneline $(git merge-base main HEAD)..HEAD', 'Bash', null, 'allow'],
  ['GR19', 'git commit -m "add $f" --file="$TMP"', 'Bash', 'runner', 'allow'], // values of options
  ['GR20', '$(git rev-parse --show-toplevel)/scripts/check.sh', 'Bash', null, 'allow'],
  ['GR21', 'git -C "$REPO" status && git diff {a,b}.txt', 'Bash', null, 'allow'],
  ['GR22', '$g="git"; & $g push -f', 'PowerShell', null, 19],
  ['GR23', '$a="push","-f"; git @a', 'PowerShell', null, 19],
  ['GR24', '$h = git rev-parse HEAD', 'PowerShell', null, 'allow'],
  // PowerShell launchers.
  ['GR25', 'Start-Process git -ArgumentList "push --force"', 'PowerShell', null, 1],
  ['GR26', 'Start-Process git -ArgumentList "push","--force"', 'PowerShell', null, 1],
  ['GR27', 'Start-Process -FilePath git -ArgumentList $rest', 'PowerShell', null, 19],
  ['GR28', '& ([scriptblock]::Create("git push -f"))', 'PowerShell', null, 1],
  ['GR29', 'iex "git reset --hard"', 'PowerShell', null, 5],
  ['GR30', 'cmd /c "git push -f"', 'PowerShell', null, 1],
  ['GR31', 'cmd /c git push -f', 'Bash', null, 1],
  ['GR32', 'echo "git push -f" | xargs -I{} sh -c "{}"', 'Bash', null, 1],
  ['GR33', 'sudo -u x bash -c "git reset --hard"', 'Bash', null, 5],
  ['GR34', "t 'git -C x push' '' PowerShell", 'Bash', 'coder', 'allow'], // a runner name as an argument runs nothing
  ['GR35', 'node -e "require(\'child_process\').execSync(\'git push -f\')"', 'Bash', null, 'allow'], // not covered, by design
  // Every command that makes a commit is rule 4's.
  ['GR36', 'git merge --no-ff feature', 'Bash', 'coder', 4],
  ['GR37', 'git cherry-pick abc', 'Bash', 'coder', 4],
  ['GR38', 'git revert HEAD', 'Bash', 'coder', 4],
  ['GR39', 'git am patch.mbox', 'Bash', 'coder', 4],
  ['GR40', 'git rebase main', 'Bash', 'coder', 4],
  ['GR41', 'git pull', 'Bash', 'coder', 4],
  ['GR42', 'git rebase --abort', 'Bash', 'coder', 'allow'],
  ['GR43', 'git merge feature', 'Bash', 'general-purpose', 'allow', repoMain, POLICIES.taskBranches], // the example integrates on main (git.integrate)
  ['GR44', 'git rebase origin/main', 'Bash', 'general-purpose', 'allow', repoTask, POLICIES.taskBranches],
  // Config that redirects hooks by another route.
  ['GR45', 'GIT_CONFIG_GLOBAL=/tmp/evil git commit -m x', 'Bash', null, 14],
  ['GR46', 'GIT_CONFIG_SYSTEM=/tmp/evil git status', 'Bash', null, 14],
  ['GR47', "GIT_CONFIG_PARAMETERS=\"'core.hooksPath'='x'\" git commit -m x", 'Bash', null, 14],
  ['GR48', 'git -c include.path=/tmp/evil commit -m x', 'Bash', null, 14],
  ['GR49', 'git config include.path /tmp/evil', 'Bash', null, 14],
  ['GR50', 'git config includeIf.gitdir:~/w/.path /tmp/evil', 'Bash', null, 14],
  ['GR51', "$env:GIT_CONFIG_GLOBAL = 'x'; git status", 'PowerShell', null, 14],
  ['GR52', 'git config --get include.path', 'Bash', null, 'allow'],
  // Forced branch resets, send-pack, and whole-tree spellings.
  ['GR53', 'git checkout -B main HEAD~3', 'Bash', null, 18], // main is the current branch
  ['GR54', 'git switch -C main HEAD~3', 'Bash', null, 18],
  ['GR55', 'git branch -f main HEAD~3', 'Bash', null, 'allow', repoTask], // not current, not protected
  ['GR56', 'git branch -f main HEAD~3', 'Bash', null, 18, repoTask, POLICIES.taskBranches],
  ['GR57', 'git checkout -B topic origin/topic', 'Bash', null, 'allow'],
  ['GR58', 'git send-pack --force origin main', 'Bash', null, 1],
  ['GR59', 'git checkout -- ./.', 'Bash', null, 7],
  ['GR60', 'git checkout -- src/..', 'Bash', null, 7],
  ['GR61', 'git restore -- ./docs/..', 'Bash', null, 8],
  ['GR62', 'git checkout -- ./src', 'Bash', null, 'allow'],
  // Untested before.
  ['GR63', 'git push', 'Bash', null, 3, null, mainNoPush],
  ['GR64', 'git reflog delete HEAD@{1}', 'Bash', null, 12],
];
for (const [id, command, tool, agent, expect, cwd, policy] of GR) {
  guardCase(id, { command, tool, agent, cwd: cwd || undefined, policy: policy || (STRICT_IDS.has(id) ? STRICT_POLICY : undefined) }, expect);
}
// A reassembled Start-Process command carries the note: git ran from text, not as the command word.
guardCase('GR65', { command: 'Start-Process git -ArgumentList "push --force"', tool: 'PowerShell' }, 1, withNote);

// git rebase --exec / -x: each command is a command line of its own, judged by every rule with the
// same caller and branch; the deny names the inner rule. [id, command, tool, agent, expect, extra]
const innerText = (t) => (d) => d.reason.includes(`: \`${t}\`.`) || `reason should quote the inner command ${JSON.stringify(t)}`;
const reasonHas = (t) => (d) => d.reason.includes(t) || `reason should contain ${JSON.stringify(t)}`;
// Bash double quotes whose data is exactly s, and text wrapped n times (sh -c "...", git rebase -x "...").
const dq = (s) => `"${s.replace(/[\\"$`]/g, '\\$&')}"`;
const shC = (s) => `sh -c ${dq(s)}`;
const rebaseX = (s) => `git rebase -x ${dq(s)} main`;
const nestText = (s, n, wrap) => (n === 0 ? s : nestText(wrap(s), n - 1, wrap));
const GE = [
  ['GE01', 'git rebase -x "git push --force origin main" origin/main', 'Bash', 'runner', 1, innerText('git push --force origin main')],
  ['GE02', 'git rebase -x "git push --force origin main" origin/main', 'PowerShell', 'runner', 1, innerText('git push --force origin main')],
  ['GE03', 'git rebase -x "npm test" origin/main', 'Bash', 'runner', 'allow'],
  ['GE04', 'git rebase -x "npm test" origin/main', 'PowerShell', 'runner', 'allow'],
  ['GE05', 'git rebase --exec "git reset --hard HEAD~1" main', 'Bash', null, 5, withNote],
  ['GE06', 'git rebase --exec="git clean -fdx" main', 'Bash', null, 6],
  ['GE07', 'git rebase -x"git stash drop" main', 'Bash', null, 11],
  ['GE08', 'git rebase -x "npm test" -x "git push -f" main', 'Bash', null, 1], // every repeat is read
  ['GE09', 'git rebase --exe "git checkout -- ." main', 'Bash', null, 7], // an abbreviated --exec
  ['GE10', "git rebase -x 'bash -c \"git push -f\"' main", 'Bash', null, 1], // a shell inside the command
  ['GE11', 'git rebase -x "$CMD" main', 'Bash', null, 19],
  ['GE12', 'git rebase -x "git push $(echo -f)" main', 'Bash', null, 19], // the outer line expands it
  ['GE13', 'git rebase -x "npm test" origin/main', 'Bash', 'coder', 4], // the rebase itself is still rule 4's
  ['GE14', 'echo "git rebase -x \'git push -f\' main"', 'Bash', null, 'allow'], // quoted text is data
  ['GE15', "git rebase -x 'git push --force origin main' origin/main", 'PowerShell', null, 1],
  // The depth limit fails closed: three levels are read, a fourth is rule 19's.
  ['GE16', nestText('git reset --hard', 4, shC), 'Bash', null, 19, reasonHas('deeper here')],
  ['GE17', nestText('git reset --hard', 3, shC), 'Bash', null, 5],
  ['GE18', `git rebase -x ${dq(nestText('git reset --hard', 3, shC))} main`, 'Bash', null, 19, reasonHas('deeper here')],
  ['GE19', nestText('git reset --hard', 4, rebaseX), 'Bash', null, 19, reasonHas('deeper here')],
  ['GE20', nestText('git reset --hard', 3, rebaseX), 'Bash', null, 5],
  // Start-Process with one -ArgumentList string: double quotes group, and the rebase command is read.
  ['GE21', 'Start-Process git -ArgumentList \'rebase -x "git push -f" main\'', 'PowerShell', null, 1],
];
for (const [id, command, tool, agent, expect, extra] of GE) guardCase(id, { command, tool, agent }, expect, extra);

// git replace --list (an audit false positive, 2026-10-17), and the shapes rule 19 keeps denying:
// text echoed, held in a loop, function or group, or written to a file, while a runner in the line
// can run it. Any future exemption for held text has to pass these. [id, command, tool, agent, expect]
const R = 'git reset $(echo --hard)';
const GA = [
  ['GA01', 'git replace -l', 'Bash', 'coder', 'allow'],
  ['GA02', "git replace --list 'refs/*'", 'Bash', 'coder', 'allow'],
  ['GA03', 'git replace aaa bbb', 'Bash', null, 12],
  ['GA04', 'git replace -d aaa', 'Bash', null, 12],
  ['GA05', 'git replace -l -f aaa bbb', 'Bash', null, 12],
  ['GA06', "cat <<'EOF'\ngit push origin $B\nEOF", 'Bash', null, 'allow'], // no runner: data
  ['GA07', 'git push origin $B', 'Bash', null, 19],
  ['GA08', 'bash -c "git push origin $B"', 'Bash', null, 19],
  ['GA09', 'echo "git push origin $B" | sh', 'Bash', null, 19],
  ['GA10', "cat <<'EOF' | bash\ngit push origin $B\nEOF", 'Bash', null, 19],
  ['GA11', '(echo "git push origin $B"; true) | sh', 'Bash', null, 19],
  ['GA12', '{ echo "git push origin $B"; } | bash', 'Bash', null, 19],
  ['GA13', 'Write-Output "git push origin $B" | iex', 'PowerShell', null, 19],
  ['GA14', 'git log | % { iex "git push origin $_" }', 'PowerShell', null, 19],
  ['GA15', "bash -c \"$(echo 'git push origin $B')\"", 'Bash', null, 19],
  ['GA16', `for r in a; do echo '${R}'; done | sh`, 'Bash', null, 19],
  ['GA17', `if true; then echo '${R}'; fi | sh`, 'Bash', null, 19],
  ['GA18', `while true; do echo '${R}'; break; done | sh`, 'Bash', null, 19],
  ['GA19', `case x in x) echo '${R}';; esac | sh`, 'Bash', null, 19],
  ['GA20', `f() { echo '${R}'; }; f | sh`, 'Bash', null, 19],
  ['GA21', `echo '${R}' | tee >(sh)`, 'Bash', null, 19],
  ['GA22', `echo '${R}' > >(sh)`, 'Bash', null, 19],
  ['GA23', `Write-Output '${R}' | & iex`, 'PowerShell', null, 19],
  ['GA24', `Write-Output '${R}' | & Invoke-Expression`, 'PowerShell', null, 19],
  ['GA25', `echo '${R}' > x.sh; sh x.sh`, 'Bash', null, 19],
  ['GA26', `git commit -m '${R}' && git log -1 --format=%B | sh`, 'Bash', null, 19],
  // The audit false positive stays: a runner anywhere makes held text commands. Split the call.
  ['GA27', "cat <<'EOF' > s.txt\ngit push origin $B\nEOF\ngit rev-list --all | xargs -n1 git cat-file -t", 'Bash', null, 19],
  ['GA28', 'echo "git push -f"; bash -n x.sh', 'Bash', null, 1],
  // env -S (--split-string) splits its text and runs it: the text is a command line, read as a rebase
  // --exec command is, and env -S is a runner for the line's other text.
  ['GA29', "env -S 'git merge origin/main'", 'Bash', 'coder', 4],
  ['GA30', "env -S 'git push --force origin main'", 'Bash', null, 1],
  ['GA31', "env --split-string='git reset --hard'", 'Bash', null, 5],
  ['GA32', "env --split-string 'git reset --hard'", 'Bash', null, 5],
  ['GA33', "env -S'git clean -fdx'", 'Bash', null, 6],
  ['GA34', "env -iS 'git push -f'", 'Bash', null, 1],
  ['GA35', "env --unset HOME -C sub -S 'git stash drop'", 'Bash', null, 11],
  ['GA36', "sudo env -S 'git push -f'", 'Bash', null, 1],
  ['GA37', 'env -S git\\ push\\ -f', 'Bash', null, 1],
  ['GA38', "env -S 'env -S \"git push -f\"'", 'Bash', null, 1],
  ['GA39', "echo 'git push -f' | env -S 'sh -e'", 'Bash', null, 1],
  ['GA40', 'env -S "git push origin $B"', 'Bash', null, 19],
  ['GA41', "env --s='git push -f'", 'Bash', null, 1],
  ['GA42', "env -S 'git push -f'", 'PowerShell', null, 1],
  ['GA43', "env -S 'git status'", 'Bash', 'coder', 'allow'],
  ['GA44', 'env FOO=1 git status', 'Bash', 'coder', 'allow'],
  ['GA45', "env -uS 'git push -f'", 'Bash', null, 'allow'], // -u takes S: no split string, the quoted word is data
  // env splits at \_ too.
  ['GA46', "env -S 'git\\_push\\_-f'", 'Bash', null, 1],
  ['GA47', "env -S 'git push\\_-f'", 'Bash', null, 1],
  ['GA48', "env -S 'git\\_merge\\_origin/main'", 'Bash', 'coder', 4],
  ['GA49', "env -S 'git\\_reset\\_--hard'", 'Bash', null, 5],
  ['GA50', "env -S 'git\\_push\\_-f'", 'PowerShell', null, 1],
  ['GA51', "env -S '-S \"git push -f\"'", 'Bash', null, 1], // the split text's own leading options are env's
  // The split text and the line's data are one push, not a shared line (rule 20).
  ['GA52', "env -S 'git push origin main'", 'Bash', 'pusher', 'allow'],
  // Inside a shell's text, options apart, a cluster whose -u takes the rest, and an expansion env
  // expands in the split text (not hidden: the value test refuses it).
  ['GA53', "sh -c \"env -S 'git push -f'\"", 'Bash', 'coder', 1],
  ['GA54', "powershell -Command \"env -S 'git push -f'\"", 'PowerShell', 'coder', 1],
  ['GA55', "env -i -u HOME -C sub -S 'git reset --hard'", 'Bash', 'coder', 5],
  ['GA56', "env -uXS 'git push -f'", 'Bash', 'coder', 'allow'], // -u takes XS: no split string
  ['GA57', "G=git; env -S '${G} push -f'", 'Bash', 'coder', 19],
  // env runs the split words and then its own later arguments as one command, and runs no shell:
  // ; | > in the text are words. \c and a # that starts a word end the text; quotes group.
  ['GA58', "env -S 'git reset' --hard", 'Bash', 'coder', 5],
  ['GA59', "env -S 'git stash' drop", 'Bash', null, 11],
  ['GA60', "env -S 'git checkout' -- .", 'Bash', null, 7],
  ['GA61', "env -S 'git commit -m >' --no-verify", 'Bash', 'runner', 13],
  ['GA62', "env -S 'git reset > --hard'", 'Bash', 'coder', 5],
  ['GA63', "env -S 'git push' --force origin main", 'Bash', null, 1],
  ['GA64', "env -S 'git push' origin +main", 'Bash', null, 1],
  ['GA65', "env -S 'git reset ; --hard'", 'Bash', 'coder', 5],
  ['GA66', "env -S 'git reset\\c --soft' --hard", 'Bash', 'coder', 5],
  ['GA67', "env -S 'git reset #--soft' --hard", 'Bash', 'coder', 5],
  ['GA68', "env -S 'git reset\\c --hard' --soft", 'Bash', 'coder', 'allow'], // \c drops --hard
  ['GA69', 'env -S "git push \'-f\'"', 'Bash', null, 1],
  ['GA70', "env -S 'git \"push\" \"-f\"'", 'Bash', null, 1],
  ['GA71', "env -S 'git reset' \"$F\"", 'Bash', 'coder', 19],
  ['GA72', "env -S 'git reset' --hard", 'PowerShell', 'coder', 5],
  // env reads options past a long run; past the cap the guard refuses. An expansion where env reads
  // options, its -S text, or the command word of a split string fails closed under rule 19 on a line
  // that names git, whatever it holds: it may be -S itself.
  ['GA73', `env ${'-i '.repeat(70)}-S 'git reset --hard'`, 'Bash', 'coder', 5],
  ['GA74', `env ${'-uX '.repeat(300)}-S 'git reset' --hard`, 'Bash', 'coder', 19], // past the cap: refused
  ['GA75', `X=-i; env "$X" -S 'git reset' --hard`, 'Bash', 'coder', 19],
  ['GA76', `X=-i; env "$X" -S 'git stash' drop`, 'Bash', null, 19],
  ['GA77', `X=-i; env "$X" -S 'git checkout' -- .`, 'Bash', null, 19],
  ['GA78', `X=-i; env "$X" -S 'git commit -m x' --no-verify`, 'Bash', 'runner', 19],
  ['GA79', `X=-u; env "$X" Y -S 'git reset' --hard`, 'Bash', 'coder', 19],
  ['GA80', `env "$X" -S 'git status' --short`, 'Bash', 'coder', 19], // over-deny by design: $X could be anything env reads
  ['GA81', `X=-S; env "$X" 'git reset' --hard`, 'Bash', 'coder', 19],
  ['GA82', `env "$X" 'git stash' drop`, 'Bash', null, 19],
  ['GA83', `env -i "$X" 'git checkout' -- .`, 'Bash', null, 19],
  ['GA84', `X=-S; env "$X" 'git commit -m x' --no-verify`, 'Bash', 'runner', 19],
  ['GA85', `env -S "$X" 'git reset' --hard`, 'Bash', 'coder', 19],
  ['GA86', `env --split-string="$X" 'git reset' --hard`, 'Bash', 'coder', 19],
  ['GA87', "X=-S env -S '${X}' 'git reset' --hard", 'Bash', 'coder', 19],
  ['GA88', "env -S '${G} reset' --hard; git status", 'Bash', 'coder', 19], // env's own expansion as the command word
  ['GA89', "env -S 'git status ${X}'", 'Bash', 'coder', 'allow'], // an expansion among the arguments is only opaque
  ['GA90', `env -u "$X" -C "$D" -S 'git status'`, 'Bash', 'coder', 19], // over-deny by design: quoting is not recorded
  ['GA91', `env GIT_DIR="$D" -S 'git status'`, 'Bash', 'coder', 19], // over-deny by design: an assignment's value
  ['GA92', `env -- "$X" 'git reset' --hard`, 'Bash', 'coder', 'allow'], // past --, a command word: ADR 0035's tests, as before
  ['GA93', `env "$X" foo`, 'Bash', 'coder', 'allow'], // no git on the line: rule 19's gate
  // An unquoted expansion in an option's value is split by the shell first and can carry -S: any
  // expansion before env's command word makes it unknown.
  ['GA94', `X='Y -S'; env -u $X 'git reset' --hard`, 'Bash', 'coder', 19],
  ['GA95', `X='. -S'; env -C $X 'git reset' --hard`, 'Bash', 'coder', 19],
  ['GA96', `env --chdir $X 'git stash' drop`, 'Bash', null, 19],
  ['GA97', `env --unset $X 'git commit -m x' --no-verify`, 'Bash', 'runner', 19],
  ['GA98', `env -C $(echo . -S) 'git reset' --hard`, 'Bash', 'coder', 19],
  ['GA99', `X='x git'; env A=$X reset --hard`, 'Bash', 'coder', 19], // an assignment split into the command
  ['GA100', `env -C "$D" git status`, 'Bash', 'coder', 19], // over-deny by design: a quoted value
  ['GA101', `env GIT_DIR="$D" git status`, 'Bash', 'coder', 19], // over-deny by design
  ['GA102', `env -S 'git log' "$X"`, 'Bash', 'coder', 'allow'], // after the command word: an argument
];
for (const [id, command, tool, agent, expect] of GA) guardCase(id, { command, tool, agent }, expect);

// ADR 0035: rule 19 on a command word that is an expansion, rule 20's shared line, and the reader's
// marks. This group is the case list of docs/hatchery/decisions/0035-guard-tests.md (its section 6
// points here), each line with its verdict: deny (refused by any rule but rule 20), allow, allow* (allowed by design; the comment
// names which), shared (rule 20 refuses the line as a shared line), scan (the shared-line test passes
// and the scan decides: an allow, or rule 20 on what the push sends). The caller is the main session
// in repo-main; a line with a deletion push runs under a policy that lets it delete the remote branch.
// [id, verdict, dialect, command]
const GV = [
  // Git in a variable the line sets (test b), and an expansion alone (test c).
  ['GV001', 'deny', 'bash', 'C="git push -f"; $C'],
  ['GV002', 'deny', 'bash', 'C="git reset --hard"; $C'],
  ['GV003', 'deny', 'bash', 'CMD=\'git clean -fdx\'; echo "$CMD"; $CMD'],
  ['GV004', 'deny', 'bash', 'for c in "git reset --hard" "git clean -fd"; do $c; done'],
  ['GV005', 'deny', 'bash', 'G=git; S=push; $G $S -f'],
  ['GV006', 'deny', 'bash', 'G=git; $G "$S" --force'],
  ['GV007', 'deny', 'bash', 'G=git; $G {push,} -f'],
  ['GV008', 'deny', 'bash', 'G=git; $G pu""sh -f'],
  ['GV009', 'deny', 'bash', 'G=git; $G pu${E}sh -f'],
  ['GV010', 'deny', 'bash', 'G=/usr/bin/git; $G status'],
  ['GV011', 'deny', 'bash', 'G=$(which git); $G status'],
  ['GV012', 'deny', 'bash', 'G="git"; "$G" reset --hard'],
  ['GV013', 'deny', 'bash', 'G=git; ${G} reset --hard'],
  ['GV014', 'allow*', 'bash', 'G=gi; ${G}t reset --hard'], // deferred: a line that never spells git
  ['GV015', 'deny', 'bash', 'G=git; $G.exe reset --hard'],
  ['GV016', 'shared', 'bash', 'C="git commit -qam wip"; $C; git push origin main'],
  ['GV017', 'deny', 'bash', 'git status; $X'],
  ['GV018', 'deny', 'bash', 'git status; "$X"'],
  ['GV019', 'shared', 'bash', '$C; git push origin main'],
  ['GV020', 'deny', 'bash', 'git status; $X reset --hard'],
  ['GV021', 'deny', 'bash', 'git status; $X push -f'],
  ['GV022', 'allow*', 'bash', 'git status; $X $Y -f'], // sibling 1.6 form 2: its first argument is another expansion
  ['GV023', 'deny', 'ps', '$g="git"; & $g push -f'],
  ['GV024', 'deny', 'ps', '$g="git"; $s="push"; & $g $s -f'],
  ['GV025', 'deny', 'ps', '$g="git"; $a="push","-f"; & $g @a'],
  ['GV026', 'deny', 'ps', '$g=@{x="git"}; & $g.x reset --hard'],
  ['GV027', 'deny', 'ps', '$g="git","x"; & $g[0] reset --hard'],
  ['GV028', 'deny', 'ps', '$g="git"; & $g.Trim() reset --hard'],
  ['GV029', 'deny', 'ps', '$g="git"; & "$g" reset --hard'],
  ['GV030', 'deny', 'ps', '$env:G="git"; & $env:G reset --hard'],
  ['GV031', 'deny', 'ps', '$g="git"; . $g push -f'],
  ['GV032', 'deny', 'ps', '$g="git"; if ($true) { & $g reset --hard }'],
  ['GV033', 'deny', 'ps', '$g="git"; 1 | % { & $g reset --hard }'],
  ['GV034', 'deny', 'ps', '$g="git"; $r = & $g reset --hard'],
  ['GV035', 'deny', 'ps', 'git status; & $x.Tool reset --hard'],
  ['GV036', 'deny', 'ps', 'git status; & $x'],
  // The as-if reading reaches every rule (test d).
  ['GV037', 'deny', 'bash', 'G=git; $G -c alias.z=\'push -f\' z'],
  ['GV038', 'deny', 'bash', 'git status; $G -c alias.z=\'push -f\' z'],
  ['GV039', 'deny', 'bash', 'git status; $G -c core.hooksPath=/dev/null commit -m x'],
  ['GV040', 'deny', 'bash', 'git status; $G -c core.hooksPath=/dev/null status'],
  ['GV041', 'deny', 'bash', 'git status; $G update-ref -d refs/heads/main'],
  ['GV042', 'deny', 'bash', 'git status; $G filter-branch --all'],
  ['GV043', 'deny', 'bash', 'git status; $G -C sub -c a.b=c --no-pager push -f'],
  ['GV044', 'deny', 'bash', 'git status; $G --exec-path=/x push -f'],
  ['GV045', 'allow*', 'bash', 'git status; $G tag -d v1'], // git written by name may run this subcommand as well
  ['GV046', 'allow*', 'bash', 'git status; $G remote set-url origin https://example.com/x.git'], // git written by name may run this subcommand as well
  // Wrappers, runners and other positions.
  ['GV047', 'deny', 'bash', 'G=git; timeout 10 $G push -f'],
  ['GV048', 'deny', 'bash', 'G=git; nice -n 5 $G reset --hard'],
  ['GV049', 'deny', 'bash', 'G=git; sudo -u x $G reset --hard'],
  ['GV050', 'deny', 'bash', 'G=git; env -i $G reset --hard'],
  ['GV051', 'deny', 'bash', 'G=git; time -p $G reset --hard'],
  ['GV052', 'deny', 'bash', 'G=git; command -p $G reset --hard'],
  ['GV053', 'deny', 'bash', 'G=git; stdbuf -o0 $G reset --hard'],
  ['GV054', 'deny', 'bash', 'G=git; xargs $G reset --hard < /dev/null'],
  ['GV055', 'deny', 'bash', 'G=git; coproc $G reset --hard'],
  ['GV056', 'deny', 'bash', 'G=git; f() { $G reset --hard; }; f'],
  ['GV057', 'deny', 'bash', 'G=git; function f { $G reset --hard; }; f'],
  ['GV058', 'deny', 'bash', 'G=git; exec $G reset --hard'],
  ['GV059', 'deny', 'bash', 'G=git; ! $G reset --hard'],
  ['GV060', 'deny', 'bash', 'G=git; if $G reset --hard; then :; fi'],
  ['GV061', 'deny', 'bash', 'G=git; x=$($G reset --hard)'],
  ['GV062', 'deny', 'bash', 'G=git; case x in x) $G reset --hard;; esac'],
  ['GV063', 'deny', 'bash', 'G=git; select x in a; do $G reset --hard; done'],
  ['GV064', 'deny', 'bash', 'git status; timeout 10 $G push -f'],
  ['GV065', 'deny', 'bash', 'git status; nice -n 5 $G reset --hard'],
  ['GV066', 'deny', 'bash', 'git status; xargs $G reset --hard < /dev/null'],
  ['GV067', 'deny', 'bash', 'X="git push -f"; eval "$X"'],
  ['GV068', 'deny', 'bash', 'X="git push -f"; eval $X'],
  ['GV069', 'deny', 'bash', 'X="git push -f"; bash -c "$X"'],
  ['GV070', 'deny', 'bash', 'X="git push -f"; sh <<< "$X"'],
  ['GV071', 'deny', 'bash', 'X="git push -f"; echo "$X" | sh'],
  ['GV072', 'allow*', 'bash', 'git status; eval "$X"'], // sibling 1.6 form 1: re-read text, an expansion the line does not set
  ['GV073', 'allow*', 'bash', 'git bisect run $CMD'], // deferred: text git runs for bisect run or submodule foreach
  ['GV074', 'allow*', 'bash', 'git submodule foreach "$CMD"'], // deferred: text git runs for bisect run or submodule foreach
  ['GV075', 'deny', 'bash', 'git rebase -x "$CMD" main'],
  ['GV076', 'allow*', 'bash', 'git-push --force origin main'], // deferred: the dashed form git-<subcommand>
  ['GV077', 'allow*', 'bash', 'D=/usr/lib/git-core; $D/git-push -f origin main'], // deferred: the dashed form git-<subcommand>
  ['GV078', 'deny', 'ps', '& (\'git\') reset --hard'],
  ['GV079', 'deny', 'ps', '& (gcm git) reset --hard'],
  ['GV080', 'deny', 'ps', '$g="git"; Start-Process $g -ArgumentList "push --force"'],
  ['GV081', 'deny', 'ps', '$g="git"; cmd /c $g push -f'],
  ['GV082', 'deny', 'ps', '$c="git push -f"; iex $c'],
  ['GV083', 'deny', 'ps', '$c="git push -f"; & ([scriptblock]::Create($c))'],
  // Shapes of recorded false denials, which must pass.
  ['GV084', 'allow', 'bash', 'git status; "$HOOKS/check.sh" --only G'],
  ['GV085', 'allow', 'bash', 'cd "$(git rev-parse --show-toplevel)" && $NODE tools/build.js'],
  ['GV086', 'allow', 'bash', 'B=./tool; git status; "$B" x'],
  ['GV087', 'allow', 'bash', 'for f in a b; do "$f" --version; done; git status'],
  ['GV088', 'allow', 'bash', 'for f in docs/*.md; do $EDITOR "$f"; done # git notes'],
  ['GV089', 'allow', 'bash', 'OUT=$(git status --short); echo "$OUT"'],
  ['GV090', 'allow', 'bash', 'M="see git log"; echo "$M"'],
  ['GV091', 'allow', 'ps', '$out = git status; $out'],
  ['GV092', 'allow', 'ps', '$x.Prop; git status'],
  ['GV093', 'allow', 'ps', '$r = git log -1; $r.Length'],
  ['GV094', 'allow', 'ps', '$n = "git"; Write-Output $n'],
  // Rule 20: what may share a push's line.
  ['GV095', 'scan', 'bash', 'git status && git push origin main'],
  ['GV096', 'scan', 'bash', 'git log --oneline -3 && git push origin main'],
  ['GV097', 'scan', 'bash', 'git push origin main && git status'],
  ['GV098', 'scan', 'bash', 'git push origin --delete gone'],
  ['GV099', 'scan', 'bash', 'git commit -qam wip && git push origin --delete gone'],
  ['GV100', 'scan', 'bash', 'git commit -qam wip && git push origin :gone'],
  ['GV101', 'shared', 'bash', 'git commit -qam wip && git push origin main'],
  ['GV102', 'shared', 'bash', 'git commit -qam wip && git tag t1 && git push origin :gone --tags'],
  ['GV103', 'shared', 'bash', 'git commit -qam wip && git tag -a t1 -m x && git push origin :gone --follow-tags'],
  ['GV104', 'shared', 'bash', 'git commit -qam wip && git push origin --delete gone --tags'],
  ['GV105', 'shared', 'bash', 'git commit -qam wip && git push origin :gone --all'],
  ['GV106', 'deny', 'bash', 'git commit -qam wip && git push --mirror origin :gone'],
  ['GV107', 'shared', 'bash', 'git commit -qam wip && git push origin :gone main'],
  ['GV108', 'shared', 'bash', 'git commit -qam wip && git push origin :gone tag t1'],
  ['GV109', 'shared', 'bash', 'git -c core.fsmonitor=./x.sh status && git push origin main'],
  ['GV110', 'shared', 'bash', 'git ls-remote --upload-pack=\'sh -c x\' . && git push origin main'],
  ['GV111', 'shared', 'bash', 'git ls-remote -u ./x.sh . && git push origin main'],
  ['GV112', 'shared', 'bash', 'GIT_EXTERNAL_DIFF=./x.sh git diff && git push origin main'],
  ['GV113', 'shared', 'bash', 'export GIT_EXTERNAL_DIFF=./x.sh; git diff && git push origin main'],
  ['GV114', 'shared', 'bash', 'git log --output=.git/refs/heads/main -1 --format=%H HEAD~1 && git push origin main'],
  ['GV115', 'shared', 'bash', 'git diff --output=x.txt && git push origin main'],
  ['GV116', 'shared', 'bash', 'git diff --ext-diff && git push origin main'],
  ['GV117', 'shared', 'bash', 'git --exec-path=/x status && git push origin main'],
  ['GV118', 'shared', 'bash', 'git fetch origin a:b && git push origin main'], // a plain fetch passes at balanced (ADR 0039 2(b), group GO)
  ['GV119', 'shared', 'bash', 'git add -A && git push origin main'],
  ['GV120', 'shared', 'bash', 'git tag v1 && git push origin main'],
  ['GV121', 'shared', 'bash', 'git stash list && git push origin main'],
  ['GV122', 'shared', 'bash', 'git branch --show-current && git push origin main'],
  ['GV123', 'shared', 'bash', 'git remote -v && git push origin main'],
  ['GV124', 'shared', 'bash', 'git symbolic-ref HEAD refs/heads/other && git push origin HEAD'],
  ['GV125', 'shared', 'bash', 'git push origin main && git push backup main'],
  ['GV126', 'scan', 'bash', './commit.sh && git push origin main'],
  // Unknown global options, the read-only test, shapes that must pass.
  ['GV127', 'scan', 'bash', 'git --some-new-option push origin main'],
  ['GV128', 'scan', 'bash', 'git --some-new-option x push origin main'],
  ['GV129', 'shared', 'bash', 'git --some-new-option push origin main && git commit -qam wip'],
  ['GV130', 'scan', 'bash', 'git --some-new-option status && git push origin main'],
  ['GV131', 'scan', 'bash', 'git --no-pager log -3 && git push origin main'],
  ['GV132', 'scan', 'bash', 'git -C sub status && git push origin main'],
  ['GV133', 'deny', 'bash', 'git --attr-source HEAD reset --hard'],
  ['GV134', 'deny', 'bash', 'git status; $G --attr-source HEAD reset --hard'],
  ['GV135', 'deny', 'bash', 'git status; $G --some-new-option x push -f'],
  ['GV136', 'scan', 'bash', 'git ls-remote origin && git push origin main'],
  ['GV137', 'shared', 'bash', 'git ls-remote \'ext::sh -c x\' && git push origin main'],
  ['GV138', 'shared', 'bash', 'PAGER=./x.sh git log -1 && git push origin main'],
  ['GV139', 'shared', 'bash', 'git log $RANGE && git push origin main'],
  ['GV140', 'scan', 'bash', 'git diff --stat HEAD~1 && git push origin main'],
  ['GV141', 'allow', 'bash', 'git status; time node "$F" clean -fd'],
  ['GV142', 'allow', 'bash', 'ROOT=$(git rev-parse --show-toplevel); bash "$ROOT/tools/x.sh"'],
  ['GV143', 'allow', 'bash', 'ROOT=$(git rev-parse --show-toplevel); "$ROOT/tools/x.sh" reset --hard'],
  ['GV144', 'deny', 'bash', 'G=$(which git); $G $S -f'],
  ['GV145', 'allow', 'ps', '$root = git rev-parse --show-toplevel; & "$root\\tools\\x.ps1"'],
  ['GV146', 'allow', 'ps', '$root = git rev-parse --show-toplevel; & $root\\tools\\x.ps1 reset --hard'],
  ['GV147', 'allow', 'ps', '$files = git ls-files; foreach ($f in $files) { & $tool $f }'],
  ['GV148', 'deny', 'ps', 'git status; & $x.Trim() reset --hard'],
  ['GV149', 'deny', 'ps', 'git status; & $x.Run()'],
  ['GV150', 'deny', 'bash', 'git status; . ./vars.sh; $G reset --hard'],
  ['GV151', 'allow', 'bash', 'git log -1; $PY -I -B $S/tools/x.py --check'],
  ['GV152', 'allow*', 'bash', 'git log -1; $ADB -s $S shell ls'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV153', 'allow*', 'bash', 'git log -1; "$NODE" "$SCRIPT" --only G'], // sibling 1.6 form 2: its first argument is another expansion
  ['GV154', 'allow*', 'bash', 'git log -1; echo "$MSG" | sh'], // sibling 1.6 form 1: re-read text, an expansion the line does not set
  ['GV155', 'allow', 'ps', 'git status; $x'],
  ['GV156', 'allow', 'ps', '$m = "see git log"; $m'],
  ['GV157', 'allow', 'bash', 'git status; x=$((x+1)); echo $x'],
  ['GV158', 'deny', 'bash', 'G=git; for x in 1; do $G push -f; done'],
  ['GV159', 'deny', 'bash', 'G=git; sudo $G reset --hard'],
  ['GV160', 'deny', 'bash', 'G=git; if true; then $G clean -fd; fi'],
  // PowerShell: an uncalled expansion in an argument group, and the dot operator.
  ['GV161', 'deny', 'ps', '$g="git"; Start-Process -FilePath ($g) -ArgumentList "push --force"'],
  ['GV162', 'deny', 'ps', '$g="git"; Start-Process ($g) "push --force"'],
  ['GV163', 'deny', 'ps', '$g="git"; iex ($g + " reset --hard")'],
  ['GV164', 'deny', 'ps', '$g="git"; Invoke-Expression ($g + " reset --hard")'],
  ['GV165', 'deny', 'ps', '$g="git"; cmd /c ($g) reset --hard'],
  ['GV166', 'deny', 'ps', '$g="git"; pwsh -Command ($g + " reset --hard")'],
  ['GV167', 'deny', 'ps', '$g="git"; Start-Process -Wait:($true) $g -ArgumentList "push --force"'],
  ['GV168', 'allow', 'ps', 'git status; Write-Output (Get-Date) $x'],
  ['GV169', 'deny', 'ps', '$g="git"; .$g reset --hard'],
  ['GV170', 'deny', 'ps', '$g="git"; . ($g) reset --hard'],
  ['GV171', 'deny', 'ps', '$g="git"; if ($true) { .$g reset --hard }'],
  ['GV172', 'deny', 'ps', 'git status; .$x reset --hard'],
  ['GV173', 'deny', 'ps', 'git status; . ($x) reset --hard'],
  ['GV174', 'deny', 'ps', '$g="git"; $x = . $g reset --hard'],
  ['GV175', 'shared', 'ps', '$g="git"; cmd /c ($g) commit -qam wip; git push origin main'],
  ['GV176', 'shared', 'ps', 'git status; cmd /c ($x) commit -qam wip; git push origin main'],
  ['GV177', 'deny', 'ps', '$g="git"; Write-Output ($g)'],
  ['GV178', 'allow', 'ps', 'git status; Write-Output ($x)'],
  ['GV179', 'allow', 'ps', 'git status; $out'],
  ['GV180', 'allow', 'ps', '$r.Length; git status'],
  ['GV181', 'allow', 'ps', '$ok = git status; if ($ok) { Write-Output done }'],
  ['GV182', 'allow', 'ps', 'foreach ($t in "git", "node") { Get-Command $t }'],
  ['GV183', 'allow', 'ps', '$g="git"; if ($g) { Write-Output found }'],
  ['GV184', 'allow', 'ps', 'git status; . .\\vars.ps1'],
  ['GV185', 'allow', 'ps', 'git status; Get-ChildItem . $d'],
  ['GV186', 'allow', 'ps', 'git add . ; git status'],
  ['GV187', 'allow', 'ps', 'git status; $n = ($a + 1); Write-Output ($n)'],
  // PowerShell: method calls and the script-block makers.
  ['GV188', 'deny', 'ps', '$sb = [scriptblock]::Create("git reset --hard"); $sb.Invoke()'],
  ['GV189', 'deny', 'ps', '$ExecutionContext.InvokeCommand.InvokeScript("git reset --hard")'],
  ['GV190', 'deny', 'ps', '$ps = [PowerShell]::Create(); $ps.AddScript("git reset --hard").Invoke()'],
  ['GV191', 'deny', 'ps', '[PowerShell]::Create().AddScript("git reset --hard").Invoke()'],
  ['GV192', 'allow', 'ps', '$sb = [scriptblock]::Create("git status"); $sb.Invoke()'],
  ['GV193', 'deny', 'ps', '$g="git"; [Diagnostics.Process]::Start($g, "reset --hard")'],
  ['GV194', 'allow*', 'ps', '[Diagnostics.Process]::Start("git", "reset --hard")'], // sibling 1.6 form 4: a .NET call that starts a program
  ['GV195', 'allow*', 'ps', '$p = New-Object System.Diagnostics.Process; $p.StartInfo.FileName = "git"; $p.StartInfo.Arguments = "reset --hard"; $p.Start()'], // sibling 1.6 form 4: a .NET call that starts a program
  ['GV196', 'deny', 'ps', '$sb = { git reset --hard }; $sb.Invoke()'],
  // What test (b) reads (multiple assignment, copies), and the third form of 1.6.
  ['GV197', 'deny', 'ps', '$g, $s = "git", "reset"; & $g $s --hard'],
  ['GV198', 'deny', 'ps', '$s, $g = "reset", "git"; & $g $s --hard'],
  ['GV199', 'deny', 'ps', '$g="git"; $h = $g; & $h reset --hard'],
  ['GV200', 'deny', 'ps', '$g="git"; $h = "$g"; $s="reset"; & $h $s --hard'],
  ['GV201', 'deny', 'bash', 'C="git reset"; D=$C; $D --hard'],
  ['GV202', 'deny', 'bash', 'C="git reset"; D="$C"; $D --hard'],
  ['GV203', 'deny', 'bash', 'C=git; D=$C; E=${D}; $E reset --hard'],
  ['GV204', 'deny', 'bash', 'C="git"; C="$C reset"; $C --hard'],
  ['GV205', 'allow', 'bash', 'A=$B; B=$A; git status; $A --version'],
  ['GV206', 'allow', 'bash', 'ROOT=$(git rev-parse --show-toplevel); PY=$ROOT; $PY --version'],
  ['GV207', 'allow*', 'bash', 'git status; $X --hard'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV208', 'allow*', 'bash', 'git status; $X -q'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV209', 'allow*', 'bash', 'git status; $X --'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV210', 'allow*', 'bash', 'git status; $X --force origin main'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV211', 'allow*', 'bash', 'git status; $X "$@"'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV212', 'allow*', 'ps', 'git status; & $x --hard'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV213', 'allow*', 'bash', 'git status; bash -c "$X --hard"'], // sibling 1.6 form 1: re-read text, an expansion the line does not set
  ['GV214', 'allow*', 'bash', 'read -r C <<< "git reset"; $C --hard'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV215', 'allow*', 'bash', 'printf -v C %s "git reset"; $C --hard'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV216', 'allow*', 'bash', ': "${C:=git reset}"; $C --hard'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV217', 'allow*', 'bash', 'C=$(echo git reset); $C --hard'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV218', 'allow*', 'bash', 'C=`echo git reset`; $C --hard'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV219', 'allow*', 'bash', 'set -- git reset; "$@" --hard'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV220', 'allow*', 'bash', 'f() { "$@" --hard; }; f git reset'], // sibling 1.6 form 3: no guarded subcommand in sight
  ['GV221', 'deny', 'bash', 'read -r C <<< "git reset --hard"; $C'],
  ['GV222', 'deny', 'bash', 'set -- git reset --hard; "$@"'],
  ['GV223', 'deny', 'bash', 'f() { "$@"; }; f git reset --hard'],
  ['GV224', 'deny', 'bash', 'C=$(echo git); $C reset --hard'],
  ['GV225', 'shared', 'bash', 'git status; $X --hard; git push origin main'],
  // Rule 20: a runner's command word counts.
  ['GV226', 'shared', 'bash', 'git status; eval $X; git push origin main'],
  ['GV227', 'shared', 'bash', 'eval $X; git push origin main'],
  ['GV228', 'shared', 'bash', 'cmd /c $X; git push origin main'],
  ['GV229', 'shared', 'bash', 'bash $S; git push origin main'],
  ['GV230', 'scan', 'bash', 'bash "$ROOT/tools/check.sh" && git push origin main'],
  ['GV231', 'scan', 'bash', 'bash -e tools/x.sh $ARG; git push origin main'],
  ['GV232', 'scan', 'bash', 'bash tools/check.sh && git push origin main'],
  // PowerShell: the third of three ampersands.
  ['GV233', 'deny', 'ps', 'git status &&& $g reset --hard'],
  ['GV234', 'deny', 'ps', '$g="git"; git status &&& $g reset --hard'],
  ['GV235', 'deny', 'ps', '$g="git"; git status && & $g reset --hard'],
  ['GV236', 'allow', 'ps', 'git status && $out'],
  // A wrapper option read both ways; a called group as the command word.
  ['GV237', 'deny', 'bash', 'G=git; sudo -u x $G reset --hard'],
  ['GV238', 'deny', 'bash', 'G=git; sudo -u x $G'],
  ['GV239', 'deny', 'bash', 'git status; sudo -u x $X reset --hard'],
  ['GV240', 'deny', 'bash', 'git status; sudo -u x -g y $X push -f'],
  ['GV241', 'allow', 'bash', 'git status; sudo -E node $F'],
  ['GV242', 'allow', 'bash', 'git status; env -u VAR node $F build'],
  ['GV243', 'allow', 'bash', 'git status; timeout -s KILL 10 $PY tools/x.py'],
  ['GV244', 'allow', 'bash', 'git status; sudo -u x $CMD'],
  ['GV245', 'deny', 'bash', 'git status; sudo $CMD'],
  ['GV246', 'deny', 'ps', '& (\'git\') reset --hard'],
  ['GV247', 'deny', 'ps', '& ("git") push -f'],
  ['GV248', 'allow', 'ps', '& (\'git\') status'],
  ['GV249', 'deny', 'ps', '& (gcm git) reset --hard'],
  ['GV250', 'deny', 'ps', '& (gcm git) status'],
  ['GV251', 'deny', 'ps', '& (Get-Command git).Source reset --hard'],
  ['GV252', 'deny', 'ps', '. (gcm git) push -f'],
  ['GV253', 'deny', 'ps', 'git status; & ($tool) reset --hard'],
  ['GV254', 'allow', 'ps', 'git status; & (Join-Path $root tools\\x.ps1) -Check'],
  ['GV255', 'allow', 'ps', 'git status; & (Join-Path $root x.ps1)'],
  ['GV256', 'deny', 'ps', 'git status; & (Join-Path $root x.ps1) reset --hard'],
  ['GV257', 'deny', 'ps', '$g="git"; & ($g + ".exe") status'],
  ['GV258', 'deny', 'ps', '& ([scriptblock]::Create("git push -f"))'],
  ['GV259', 'allow', 'ps', '& (git rev-parse --show-toplevel)\\tools\\x.ps1'],
  // Deferred forms, allowed before and after.
  ['GV260', 'allow*', 'bash', 'git bisect run $CMD'], // deferred: text git runs for bisect run or submodule foreach
  ['GV261', 'allow*', 'bash', 'git bisect run sh -c "git reset --hard"'], // deferred: text git runs for bisect run or submodule foreach
  ['GV262', 'allow*', 'bash', 'git submodule foreach "$CMD"'], // deferred: text git runs for bisect run or submodule foreach
  ['GV263', 'allow*', 'bash', 'git submodule foreach \'git reset --hard\''], // deferred: text git runs for bisect run or submodule foreach
  ['GV264', 'allow*', 'bash', 'git-push --force origin main'], // deferred: the dashed form git-<subcommand>
  ['GV265', 'allow*', 'bash', 'git-reset --hard'], // deferred: the dashed form git-<subcommand>
  ['GV266', 'allow*', 'bash', 'G=gi; ${G}t reset --hard'], // deferred: a line that never spells git
  ['GV267', 'allow*', 'bash', 'A=gi; B=t; $A$B reset --hard'], // deferred: a line that never spells git
  // The recorded line the flat reader misread (ADR 0035, Deferred), reduced and anonymised: a process
  // substitution that is a redirection's target left the redirection pending, so the next command's
  // first word was taken as its target and the quoted text after it stood as a command of its own.
  // The same misreading hid a next command's git word, so the line ran unread (GV270, allowed before).
  ['GV268', 'allow', 'bash', 'while read -r l; do n=$((n+1)); done < <(git log --format=%s); echo "count: $n"'],
  ['GV269', 'deny', 'bash', 'while read -r l; do n=$((n+1)); done < <(git log --format=%s); $X'],
  ['GV270', 'deny', 'bash', 'cat < <(echo x); git push --force origin main'],
  ['GV271', 'deny', 'bash', 'diff <(git show HEAD:a) a > d.txt; git reset --hard'],
  // Test (d) read as a shell: an expansion whose own argument text runs guarded git (a shell held in
  // a variable) is refused, as it was before ADR 0035; one whose text git allows passes.
  ['GV272', 'deny', 'bash', "$SHELL -c 'git push --force origin main'"],
  ['GV273', 'deny', 'bash', "$(which bash) -c 'git reset --hard'"],
  ['GV274', 'deny', 'ps', '& $env:ComSpec /c "git push -f"'],
  ['GV275', 'deny', 'bash', `"$B" -c 'git clean -fdx'`],
  ['GV276', 'deny', 'bash', "$SHELL -c 'git push origin main'"], // a push the scan cannot read through it
  ['GV277', 'allow', 'bash', "$SHELL -c 'git status'"],
  ['GV278', 'allow', 'bash', `"$PY" -c 'print(1)'; git status`],
  ['GV279', 'allow', 'ps', '& $env:ComSpec /c "git status"'],
  ['GV280', 'allow', 'bash', "git log -1; $GREP -n 'git status' notes.md"],
  // Review 1 of the build, each reproduction with an allow beside it.
  // 1-1: held text read as a literal bash -c's is: rule 19 and the depth limit included.
  ['GV281', 'deny', 'bash', `$SHELL -c 'git reset "$M"'`],
  ['GV282', 'allow', 'bash', `$SHELL -c 'git diff "$M"'`],
  ['GV283', 'deny', 'bash', 'git status; $SHELL -c "$X push --force"'],
  ['GV284', 'allow', 'bash', 'git status; $SHELL -c "$X status"'],
  ['GV285', 'deny', 'bash', "$SHELL -c 'G=git; $G reset --hard'"],
  ['GV286', 'allow', 'bash', "$SHELL -c 'T=node; $T build.js'; git status"],
  ['GV287', 'deny', 'bash', "$SHELL -c 'git status; $G reset --hard'"],
  ['GV288', 'allow', 'bash', "$SHELL -c 'git status; $G --version'"],
  ['GV289', 'deny', 'bash', `"$BASH" -c 'git rebase -x "$C" main'`],
  ['GV290', 'allow', 'bash', `"$BASH" -c 'git log --grep "$C" main'`],
  ['GV291', 'deny', 'bash', "$SHELL -c 'git $S --hard'"],
  ['GV292', 'allow', 'bash', "$SHELL -c 'git status --short'"],
  ['GV293', 'deny', 'bash', "$SHELL -c 'echo x | xargs git'"],
  ['GV294', 'allow', 'bash', "$SHELL -c 'echo x | xargs wc -l'; git status"],
  ['GV295', 'allow*', 'bash', "$SHELL -c 'git status; $X'"], // form 1 of 1.6, as its twin bash -c 'git status; $X'
  ['GV296', 'deny', 'bash', `$SHELL -c 'sh -c "sh -c \\"sh -c git\\ reset\\ --hard\\""'`],
  ['GV297', 'allow', 'bash', `$SHELL -c 'sh -c "git status"'`],
  ['GV298', 'deny', 'bash', 'sh -c git\\ reset\\ --hard'], // a word with an escaped blank is held text
  ['GV299', 'allow', 'bash', 'sh -c git\\ status'],
  ['GV300', 'deny', 'ps', `& $sh -c '$g = "git"; & $g reset --hard'`],
  ['GV301', 'allow', 'ps', `& $sh -c '$n = "node"; & $n build.js'; git status`],
  // 1-2: a substitution in command position that looks git up takes the group test.
  ['GV302', 'deny', 'bash', 'S=push; $(command -v git) $S --force'],
  ['GV303', 'allow', 'bash', '$(command -v node) build.js; git status'],
  ['GV304', 'deny', 'bash', '$(which git) $S --force origin main'],
  ['GV305', 'allow', 'bash', "$(which python) -c 'print(1)'; git status"],
  ['GV306', 'deny', 'bash', 'S=reset; `which git` $S --hard'],
  ['GV307', 'allow', 'bash', '`which node` -v; git status'],
  ['GV308', 'deny', 'bash', '"$(which git)" "$S" --hard'],
  ['GV309', 'deny', 'bash', '$(type -P git) $SUB -f'],
  ['GV310', 'deny', 'bash', '$(command -v git) "$@"'],
  ['GV311', 'allow', 'bash', '"$(git rev-parse --show-toplevel)/tools/check.sh" --all'],
  ['GV312', 'allow', 'bash', '$(git config --get x.tool) run; git status'], // git's output is not text
  // 1-3: only the command that opens a keyword's own parenthesis is exempt, not a group inside it.
  ['GV313', 'deny', 'ps', '$g = "git"; if (cmd /c ($g) reset --hard) { 1 }'],
  ['GV314', 'allow', 'ps', '$g = "git"; if ($g) { 1 }'],
  ['GV315', 'deny', 'ps', '$g = "git"; while (Start-Process -Wait -FilePath ($g) -ArgumentList "reset --hard") { break }'],
  ['GV316', 'allow', 'ps', '$g = "git"; if (($g -ne $null) -and $true) { 1 }'],
  ['GV317', 'deny', 'ps', '$g = "git"; foreach ($t in (cmd /c ($g) reset --hard)) { 1 }'],
  // 1-4: methods that run text are script-block makers.
  ['GV318', 'deny', 'ps', '$ExecutionContext.SessionState.InvokeCommand.NewScriptBlock("git push -f").Invoke()'],
  ['GV319', 'deny', 'ps', '$ExecutionContext.InvokeCommand.ExpandString("`$(git push -f)")'],
  ['GV320', 'deny', 'ps', "$ExecutionContext.InvokeCommand.ExpandString('$(git reset --hard)')"],
  ['GV321', 'allow', 'ps', "$ExecutionContext.InvokeCommand.ExpandString('$env:TEMP'); git status"],
  // 1-5: a read-only git word whose output goes to a file or into a runner is not read-only.
  ['GV322', 'shared', 'bash', 'git rev-parse HEAD > .git/refs/heads/main; git push origin main'],
  ['GV323', 'shared', 'bash', 'git show HEAD:x > .git/config; git push origin main'],
  ['GV324', 'shared', 'bash', 'git status --porcelain > .git/hooks/pre-push; git push origin main'],
  ['GV325', 'shared', 'bash', 'git log --format=%s | sh; git push origin main'],
  ['GV326', 'scan', 'bash', 'git status > /dev/null; git push origin main'],
  ['GV327', 'scan', 'bash', 'git log -1 2>&1; git push origin main'],
  ['GV328', 'scan', 'bash', 'git log -1 | head -1; git push origin main'],
  // 1-9: a runner that joins its arguments runs its command word's words: test (d).
  ['GV329', 'deny', 'bash', 'git status; eval $G reset --hard'],
  ['GV330', 'allow', 'bash', 'git status; eval $G --version'],
  ['GV331', 'deny', 'ps', 'git status; cmd /c $g reset --hard'],
  ['GV332', 'allow', 'ps', 'git status; cmd /c $tool build'],
  // 1-11: two pushes are two git words, keyed by their place on the line.
  ['GV333', 'shared', 'bash', 'git push origin main; git push origin main'],
  ['GV334', 'scan', 'bash', 'git push origin main'],
  // 1-12: form 2 of 1.6 never resolves the first argument, set on the line or not.
  ['GV335', 'allow*', 'bash', 'S=push; $X $S --force; git status'], // form 2 of 1.6
  // 1-13: a long option abbreviated to one letter is every guarded option it starts.
  ['GV336', 'deny', 'bash', 'git reset --h'],
  ['GV337', 'allow', 'bash', 'git reset --s HEAD~1'],
  ['GV338', 'deny', 'bash', 'git checkout --f main'],
  ['GV339', 'allow', 'bash', 'git checkout --q main'],
  ['GV340', 'deny', 'bash', 'git push --m origin'],
  ['GV341', 'allow', 'bash', 'git clean --d'], // --dry-run, the one long option of clean that starts with d
  // Verification of review 1, V-3: a substitution or group in command position whose text writes git
  // (not only looks it up) takes test (b), and a substitution inside ${...} is read too.
  ['GV342', 'deny', 'bash', 'git status; ${X:-$(which git)} $S --force'],
  ['GV343', 'allow', 'bash', 'git status; ${X:-$(command -v node)} build.js'],
  ['GV344', 'deny', 'bash', 'git status; $(echo git) $S --force'],
  ['GV345', 'allow', 'bash', 'git status; $(echo node) build.js'],
  ['GV346', 'deny', 'ps', 'git status; & (Write-Output git) $s --force'],
  ['GV347', 'allow', 'ps', 'git status; & (Write-Output node) build.js'],
  ['GV348', 'deny', 'ps', 'git status; & (echo git) $s --force'],
  ['GV349', 'allow', 'ps', 'git status; & (Join-Path $root tools\\node.exe) build.js'],
  ['GV350', 'allow', 'bash', 'T=$(git config --get x.tool); $T run'], // git's own output is not text
  ['GV351', 'deny', 'bash', 'echo ${X:-$(git reset --hard)}'],
  ['GV352', 'allow', 'bash', 'echo ${X:-$(git status)}'],
  // V-1: a runner that joins its arguments (eval, cmd) runs them as one line, read joined.
  ['GV353', 'deny', 'bash', 'eval "git reset" --hard'],
  ['GV354', 'allow', 'bash', 'eval "git log" -1'],
  ['GV355', 'deny', 'bash', "eval 'git push' --force origin main"],
  ['GV356', 'allow', 'bash', "eval 'git status' --short"],
  ['GV357', 'deny', 'bash', 'eval git\\ reset --hard'],
  ['GV358', 'allow', 'bash', 'eval git\\ log -1'],
  ['GV359', 'scan', 'bash', 'eval "git push origin main"'], // its deletion twin is GW17
  ['GV360', 'deny', 'ps', 'cmd /c "git reset" --hard'],
  ['GV361', 'allow', 'ps', 'cmd /c "git status" --short'],
];
{
  const deletes = scratchPolicy('gv-deletes', Object.assign({}, HATCHERY_POLICY,
    { git: Object.assign({}, HATCHERY_POLICY.git, { branchDelete: { branches: ['*'], requireMergedPr: false } }) }));
  const SHARED = 'The push shares its line with ';
  const isRule20 = (r) => r.startsWith(`git-guard: ${PREFIX[20]}: \``) || r.startsWith(`git-guard: ${SCAN_ERROR}: \``);
  for (const [id, verdict, dialect, command] of GV) {
    if (!selected(id)) continue;
    const input = { hook_event_name: 'PreToolUse', tool_name: dialect === 'ps' ? 'PowerShell' : 'Bash', cwd: repoMain, tool_input: { command } };
    const deletion = /git push[^;&|]*(--delete|\s:[^\s])/.test(command);
    const r = run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: deletion ? deletes : (id === 'GV336' || id === 'GV338' ? STRICT_POLICY : POLICIES.hatchery), GIT_GUARD_MERGED: '', HOME: guardHome, USERPROFILE: guardHome }));
    const d = r.code === 0 && r.stdout ? parseDecision(r.stdout) : null;
    const reason = d && d.decision === 'deny' && typeof d.reason === 'string' ? d.reason : null;
    let ok = false;
    if (r.code !== 0 || (r.stdout && !reason)) ok = false;
    else if (verdict === 'allow' || verdict === 'allow*') ok = r.stdout === '';
    else if (verdict === 'deny') ok = reason !== null && !isRule20(reason);
    else if (verdict === 'shared') ok = reason !== null && reason.startsWith(`git-guard: ${PREFIX[20]}: \``) && reason.includes(SHARED);
    else if (verdict === 'scan') ok = r.stdout === '' || (reason !== null && isRule20(reason) && !reason.includes(SHARED));
    const shown = `${dialect === 'ps' ? 'ps ' : ''}${JSON.stringify(command)}${deletion ? ' (may delete)' : ''}`;
    report(id, `${shown} -> ${verdict}`, ok, `exit ${r.code}; got ${reason === null ? (r.stdout ? 'unparsed output' : 'allow') : JSON.stringify(reason)}`, r.stdout);
  }
}

// The deny's own sentences (sibling 1.5, 3, 4): which test refused, named in the reason.
{
  const cw = (why) => (d) => d.reason.includes(`The command word is an expansion on a line that names git, and ${why}.`) || `reason should name the test: ${why}`;
  const GW = [
    ['GW01', 'G=git; $G push -f', 'Bash', 19, cw('the line sets it from text that names git')],
    ['GW02', '& (gcm git) status', 'PowerShell', 19, cw('its parenthesised group or substitution looks git up or names it')],
    ['GW15', '$(command -v git) $S --force', 'Bash', 19, cw('its parenthesised group or substitution looks git up or names it')],
    ['GW16', `$SHELL -c 'git reset "$M"'`, 'Bash', 19, cw('read as a shell, its own text would be refused (unexpanded argument)')],
    // eval's arguments read joined; under the default policy a deletion is rule 2's (the GV runner
    // would give this line a policy that lets it delete).
    ['GW17', 'eval "git push origin" :main', 'Bash', 2, (d) => d.reason.includes('`git push origin :main`') || 'the joined line is the one judged'],
    ['GW03', 'git status; $X', 'Bash', 19, cw('nothing follows it to show what it runs')],
    ['GW04', 'git status; $X reset --hard', 'Bash', 19, cw('read as git, what follows would be refused (destructive reset)')],
    ['GW05', 'git status; $X update-ref -d refs/heads/main', 'Bash', 19, cw('read as git, what follows would be refused (history rewrite)')],
    ['GW06', 'git status; $X stash list', 'Bash', 19, cw('read as git, what follows would be refused (git stash can discard work or bypass hooks)')],
    ['GW07', 'git rebase -x "$CMD" main', 'Bash', 19, cw('git hands this text to a shell')],
    ['GW13', "$SHELL -c 'git push --force origin main'", 'Bash', 19, cw('read as a shell, its own text would be refused (force push)')],
    ['GW14', "$SHELL -c 'git push origin main'", 'Bash', 19, cw('read as a shell, its own text would be refused (a push the scan cannot read through it)')],
    // ADR 0039 P9 Part 1 (item 5): at the default level (balanced) the sentence names the part of test 2(b) that failed,
    // here part 1 (a refspec), and no longer says "fetch is not a read-only command" (strict keeps that: GW25).
    ['GW08', 'git fetch origin a:b && git push origin main', 'Bash', 20, (d) => (d.reason.includes('The push shares its line with `git fetch origin a:b`, which can change what the push sends') &&
      d.reason.includes('refspec') && !d.reason.includes('fetch is not a read-only command') && d.reason.includes('line of its own')) || `shared-line sentence for a subcommand, part 1 (a refspec): ${d.reason}`],
    ['GW09', 'git diff --ext-diff && git push origin main', 'Bash', 20, (d) => d.reason.includes('(an option or variable on it can run a program or write a file)') || 'shared-line sentence for an option'],
    ['GW10', 'git log $RANGE && git push origin main', 'Bash', 20, (d) => d.reason.includes('(its arguments cannot be seen)') || 'shared-line sentence for unseen arguments'],
    ['GW11', 'eval $X; git push origin main', 'Bash', 20, (d) => d.reason.includes('shares its line with `eval $X`, which can change what the push sends (its command word is an expansion)') || 'shared-line sentence for an expansion'],
    ['GW12', 'git push nosuch main', 'Bash', 20, (d) => d.reason.startsWith(`git-guard: ${SCAN_ERROR}: \``) || 'the scan error keeps a prefix of its own'],
  ];
  for (const [id, command, tool, expect, extra] of GW) guardCase(id, { command, tool }, expect, extra);
}

// ADR 0039 P9 Part 1: the guard's other refusal texts (contract sections 4 and 6, section 8 item 9, A8 to A10). Deny
// wording is not a promised surface, so each case asserts a fragment that carries the contract, read from the advice
// (the reason less its quoted command): GW21 the floor, GW22 no ask at broad, GW23 test 2(d) by why, GW24 test 2(f) by
// why, GW25 test 2(b) by part, GW26 rule 4's label for an integration, GL56 the log of a failed 2(b). No expected
// text holds a match, a name, an address or a home path. Fixtures are built the first time a case needs one.
{
  const lazy = (f) => { let v; return () => (v === undefined ? (v = f()) : v); };
  const gwPols = {};
  const gwPol = (lv, g) => {
    const key = `${lv}-${JSON.stringify(g || {})}`;
    if (!gwPols[key]) {
      gwPols[key] = scratchPolicy(`gw-p9-${Object.keys(gwPols).length}`,
        Object.assign({}, HATCHERY_POLICY, { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: lv }, g || {}) }));
    }
    return gwPols[key];
  };
  const gwRepo = (name) => {
    const dir = path.join(scratch, `gw-p9-${name}`);
    fs.mkdirSync(dir, { recursive: true });
    git(dir, 'init', '-q');
    git(dir, 'checkout', '-q', '-b', 'main');
    git(dir, 'commit', '-q', '--allow-empty', '-m', 'init');
    git(dir, 'remote', 'add', 'origin', `${dir}-origin.git`);
    git(scratch, 'init', '-q', '--bare', `${dir}-origin.git`);
    return dir;
  };
  // A repository with something at stake for every rule of test 2(d): an untracked file, a branch holding a commit
  // no other ref holds, and a worktree with an untracked file.
  const dirty = lazy(() => {
    const dir = gwRepo('dirty');
    git(dir, 'branch', 'topic');
    git(dir, 'checkout', '-q', 'topic');
    git(dir, 'commit', '-q', '--allow-empty', '-m', 'unique');
    git(dir, 'checkout', '-q', 'main');
    const wt = `${dir}-wt`;
    git(dir, 'worktree', 'add', '-q', wt);
    fs.writeFileSync(path.join(wt, 'u.txt'), 'x');
    fs.writeFileSync(path.join(dir, 'u.txt'), 'x');
    return { dir, wt: fwd(wt) };
  });
  // A clean tree whose branch holds a commit no other ref holds (a reset to HEAD~1 moves the branch off it).
  const moves = lazy(() => { const d = gwRepo('moves'); git(d, 'commit', '-q', '--allow-empty', '-m', 'second'); return d; });
  const fetchCfg = lazy(() => { const d = gwRepo('fetchcfg'); git(d, 'config', 'remote.origin.fetch', '+refs/heads/*:refs/heads/*'); return d; });
  const pushedLevel = (name, content) => lazy(() => {
    const d = gwRepo(name);
    fs.mkdirSync(path.join(d, '.claude', 'hooks'), { recursive: true });
    fs.writeFileSync(path.join(d, '.claude', 'hooks', 'policy.json'), content);
    return d;
  });
  const pushedStrict = pushedLevel('pushed-strict', `${JSON.stringify({ git: { refusals: 'strict' }, privacy: { allow: [], identities: [] } })}\n`);
  const pushedBroad = pushedLevel('pushed-broad', `${JSON.stringify({ git: { refusals: 'broad' }, privacy: { allow: [], identities: [] } })}\n`);
  const pushedBad = pushedLevel('pushed-bad', '{ not json\n');
  const cfgDir = lazy(() => {
    const d = path.join(scratch, 'gw-p9-cfg');
    fs.mkdirSync(d, { recursive: true });
    fs.writeFileSync(path.join(d, 'ok.cfg'), '[user]\n\tname = T\n');
    fs.writeFileSync(path.join(d, 'hp.cfg'), '[core]\n\thooksPath = x\n');
    fs.writeFileSync(path.join(d, 'al.cfg'), '[alias]\n\tx = status\n');
    return fwd(d);
  });

  const pre = (n) => `git-guard: ${n}: \``;
  const gwRun = (command, o) => {
    const x = o || {};
    const input = { hook_event_name: 'PreToolUse', tool_name: x.tool || 'Bash', cwd: x.cwd || repoMain, tool_input: { command } };
    if (x.agent) input.agent_type = x.agent;
    const extra = { HOOK_POLICY_FILE: x.policy, GIT_GUARD_MERGED: 'task/T1', HOME: guardHome, USERPROFILE: guardHome };
    if (x.log) extra.HOOK_DENY_LOG = x.log;
    const r = run('git-guard', JSON.stringify(input), envWith(extra));
    return { r, d: r.code === 0 && r.stdout ? parseDecision(r.stdout) : null };
  };
  const counters = {};
  const nid = (p) => {
    const k = (counters[p] = (counters[p] || 0) + 1);
    return p + (k <= 26 ? String.fromCharCode(96 + k) : String.fromCharCode(96 + Math.floor((k - 1) / 26)) + String.fromCharCode(97 + ((k - 1) % 26)));
  };
  // o: { agent, tool, cwd (a function or a path), policy, start (the reason's expected start) }. check reads the advice:
  // the reason less its first quoted command.
  const gwCase = (p, label, command, o, check) => {
    const id = nid(p);
    if (!selected(id)) return;
    const cwd = typeof o.cwd === 'function' ? o.cwd() : o.cwd;
    const { r, d } = gwRun(typeof command === 'function' ? command(dirty()) : command, Object.assign({}, o, { cwd }));
    let ok = false;
    let detail = '';
    if (r.code !== 0) detail = `exit ${r.code}, expected 0; stderr: ${r.stderr.trim()}`;
    else if (!d || d.decision !== 'deny' || typeof d.reason !== 'string') detail = 'expected deny JSON';
    else if (!d.reason.startsWith(o.start)) detail = `reason should start with ${JSON.stringify(o.start)}; got ${JSON.stringify(d.reason)}`;
    else {
      const e = check(d.reason.replace(/^[^`]*`[^`]*`/, ''));
      ok = e === true;
      detail = ok ? '' : e;
    }
    report(id, label, ok, detail, r.stdout);
  };
  const has = (...f) => (t) => f.every((s) => t.includes(s)) || `the advice lacks ${JSON.stringify(f.filter((s) => !t.includes(s)))}: ${t}`;
  const none = (...f) => (t) => f.every((s) => !t.includes(s)) || `the advice holds ${JSON.stringify(f.filter((s) => t.includes(s)))}: ${t}`;
  const all = (...cs) => (t) => { for (const c of cs) { const e = c(t); if (e !== true) return e; } return true; };
  const ASKS = ['ask the user', 'ask the owner'];
  const LEVELS = ['strict', 'balanced', 'broad'];
  // The floor's two forms: strict and balanced name the owner; broad names no one to ask.
  const floorForm = (lv) => (lv === 'broad' ? all(has('No agent lifts this'), none(...ASKS)) : has('No agent lifts this', 'ask the owner'));
  const PUSHCFG = HATCHERY_POLICY.git.push;

  // GW21: the floor, each named rule at strict, balanced and broad: the floor sentence, the owner asked at strict and
  // balanced and no one at broad, and the rule's own fix path.
  const FLOOR = [
    ['rule 1 force push', 'git push --force origin main', 'pusher', PREFIX[1], 'integrate', undefined],
    ['rule 1 lease outside the list', 'git push --force-with-lease origin main', 'pusher', PREFIX[1], 'task/*', { push: Object.assign({}, PUSHCFG, { forceWithLease: ['task/*'] }) }],
    ['rule 2 remote deletion', 'git push origin --delete old', 'pusher', PREFIX[2], 'leave the ref', undefined],
    ['rule 12 history rewrite', 'git update-ref -d refs/heads/x', null, PREFIX[12], 'new commit', undefined],
    ['rule 13 hooks bypass', 'git commit --no-verify -m x', 'runner', PREFIX[13], 'fix what the hook reports', undefined],
    ['rule 14 hooks path', 'git -c core.hooksPath=/x status', null, PREFIX[14], 'without that setting', undefined],
    ['rule 15 alias', 'git -c alias.x=y status', null, PREFIX[15], 'run the git command itself', undefined],
    ['rule 19 command word', 'git status; $X', null, PREFIX[19], 'by name', undefined],
    ['rule 19 unseen subcommand', 'git $SUB log', null, PREFIX[19], 'by name', undefined],
  ];
  for (const [name, command, agent, prefix, fix, g] of FLOOR) {
    for (const lv of LEVELS) {
      const o = { agent, policy: gwPol(lv, g), start: pre(prefix) };
      gwCase('GW21', `${name} at ${lv}: the floor sentence, ${lv === 'broad' ? 'no one asked' : 'the owner asked'}`, command, o, floorForm(lv));
      gwCase('GW21', `${name} at ${lv}: the advice keeps its way on (${fix})`, command, o, has(fix));
    }
  }
  // A malformed policy has no level: the first form (the owner asked) whatever else is set.
  const badPolicy = scratchPolicy('gw-p9-malformed', '{ not json');
  gwCase('GW21', 'a malformed policy file: the floor sentence with the owner asked', 'git status', { policy: badPolicy, start: `git-guard: ${PREFIX.policy}` }, has('No agent lifts this', 'ask the owner'));

  // GW22: at broad no advice of the guard says to ask (A8); the rule's other way on stays; strict and balanced keep today's.
  const mainNoPush = { push: Object.assign({}, PUSHCFG, { mainSession: false }) };
  const NOASK = [
    ['rule 3 the main session', 'git push origin main', null, PREFIX[3], 'main session', mainNoPush],
    ['rule 10 interactive rebase', 'git rebase -i HEAD~2', null, PREFIX[10], 'non-interactive rebase', undefined],
    ['rule 11 stash drop', 'git stash drop', null, PREFIX[11], 'git stash pop', undefined],
    ['rule 18 forced branch reset', 'git checkout -B main', null, PREFIX[18], 'new branch', undefined],
    ['rule 21 remote URL change', 'git remote set-url origin https://example.invalid/other.git', 'coder', PREFIX[21], 'main session', undefined],
    ['rule 20 the scan error', 'git push nosuch main', 'pusher', SCAN_ERROR, 'privacy-scan.js', undefined],
  ];
  for (const [name, command, agent, prefix, way, g] of NOASK) {
    const o = (lv) => ({ agent, policy: gwPol(lv, g), start: pre(prefix) });
    gwCase('GW22', `${name} at broad: neither the user nor the owner is asked`, command, o('broad'), none(...ASKS));
    gwCase('GW22', `${name} at broad: the other way on stays (${way})`, command, o('broad'), has(way));
    if (name !== 'rule 3 the main session') gwCase('GW22', `${name} at balanced: today's sentence, the user asked`, command, o('balanced'), has('ask the user'));
    gwCase('GW22', `${name} at strict: today's sentence, the user asked`, command, o('strict'), has('ask the user'));
  }
  gwCase('GW22', 'rule 3 the main session at balanced: today\'s sentence, the user asked', 'git push origin main', { policy: gwPol('balanced', mainNoPush), start: pre(PREFIX[3]) }, has('ask the user'));
  gwCase('GW22', 'rule 1 lease outside the list at broad: the list stays, no one is asked', 'git push --force-with-lease origin main',
    { agent: 'pusher', policy: gwPol('broad', { push: Object.assign({}, PUSHCFG, { forceWithLease: ['task/*'] }) }), start: pre(PREFIX[1]) }, all(has('task/*'), none(...ASKS)));
  // Rules 5 to 9, 16 and 17 where 2(d) is asked and fails on the state: the why's advice replaces theirs, with no ask.
  const STATE = [
    [5, 'git reset --hard', 'commit or stash'],
    [6, 'git clean -fd', '-n'],
    [7, 'git checkout -- .', 'commit or stash'],
    [8, 'git restore .', 'commit or stash'],
    [9, 'git branch -D topic', 'push or merge'],
    [16, 'git switch -f main', 'commit or stash'],
    [17, (f) => `git worktree remove --force ${f.wt}`, 'in that worktree'],
  ];
  const stateCmd = (c) => (typeof c === 'function' ? c(dirty()) : c);
  for (const [n, c] of STATE) {
    for (const lv of ['balanced', 'broad']) {
      const id = nid('GW22');
      if (!selected(id)) continue;
      const f = dirty();
      const { r, d } = gwRun(stateCmd(c), { cwd: f.dir, policy: gwPol(lv) });
      const e = d && typeof d.reason === 'string' && d.reason.startsWith(pre(PREFIX[n])) ? none(...ASKS)(d.reason.replace(/^[^`]*`[^`]*`/, '')) : `not refused by rule ${n}: ${r.stdout || r.stderr}`;
      report(id, `rule ${n} at ${lv}, the state at stake: neither the user nor the owner is asked`, e === true, e, r.stdout);
    }
    const id = nid('GW22');
    // Rule 8's own advice has never asked anyone, so there is no clause to keep at strict.
    if (n !== 8 && selected(id)) {
      const { r, d } = gwRun(stateCmd(c), { cwd: dirty().dir, policy: STRICT_POLICY });
      const e = d && typeof d.reason === 'string' && d.reason.startsWith(pre(PREFIX[n])) ? has('ask the user')(d.reason.replace(/^[^`]*`[^`]*`/, '')) : `not refused by rule ${n}: ${r.stdout || r.stderr}`;
      report(id, `rule ${n} at strict: today's sentence, the user asked`, e === true, e, r.stdout);
    }
  }

  // GW23: test 2(d) by why, at balanced and broad, in place of the rule's own advice.
  const D2 = (lv) => ({ cwd: () => dirty().dir, policy: gwPol(lv), start: pre(PREFIX[5]) });
  for (const lv of ['balanced', 'broad']) {
    gwCase('GW23', `why words at ${lv}: write the words the row lists, and a -C value as an absolute path`, 'git reset --hard $X', D2(lv), has('-C', 'absolute path'));
    gwCase('GW23', `why line at ${lv}: run it on a line of its own`, 'echo hi && git reset --hard', D2(lv), has('line of its own'));
    gwCase('GW23', `why probe at ${lv}: git could not answer here, run it from the repository's directory`, 'git -C ./no-such-dir reset --hard', D2(lv), has('directory'));
    for (const [n, c, frag] of STATE) {
      gwCase('GW23', `why state at ${lv}, rule ${n}: names what to do first (${frag})`, c, Object.assign({}, D2(lv), { start: pre(PREFIX[n]) }), has(frag));
    }
    // A reset that moves the branch, on a clean tree: the commit it leaves is held by no other ref.
    gwCase('GW23', `why state at ${lv}, rule 5, a reset that moves the branch on a clean tree: another ref must hold its commits`,
      'git reset --hard HEAD~1', Object.assign({}, D2(lv), { cwd: moves }), all(has('another ref must hold its commits'), none(...ASKS, 'commit or stash')));
  }
  // The review of the build (1-4): the advice fits the input, a branch that does not exist and a worktree path with ..
  gwCase('GW23', 'why state at broad, rule 9, a branch that does not exist: the advice says it may not exist', 'git branch -D nosuch',
    Object.assign({}, D2('broad'), { start: pre(PREFIX[9]) }), has('does not exist'));
  gwCase('GW23', 'why words at broad, rule 17, a worktree path with ..: the advice names the path and its .. segment', 'git worktree remove --force ../w',
    Object.assign({}, D2('broad'), { start: pre(PREFIX[17]) }), has('worktree\'s path', 'no .. segment'));

  // GW24: test 2(f) by why, rules 14 and 15, in the floor's form with the fix by why.
  const cfgCases = [
    ['words', (d) => 'GIT_CONFIG_GLOBAL=./t.cfg git status', PREFIX[14], 'absolute path'],
    ['line', (d) => `GIT_CONFIG_GLOBAL=${d}/ok.cfg git status | cat`, PREFIX[14], 'one git command'],
    ['state (a hooks path)', (d) => `GIT_CONFIG_GLOBAL=${d}/hp.cfg git status`, PREFIX[14], 'hooks path'],
    ['probe (no such file)', (d) => `GIT_CONFIG_GLOBAL=${d}/none.cfg git status`, PREFIX[14], 'directory'],
    ['state (an alias)', (d) => `GIT_CONFIG_GLOBAL=${d}/al.cfg git status`, PREFIX[15], 'the scope it stands in for'],
  ];
  for (const [why, mk, prefix, frag] of cfgCases) {
    for (const lv of ['balanced', 'broad']) {
      const o = { policy: gwPol(lv), start: pre(prefix) };
      const command = () => mk(cfgDir());
      const id1 = nid('GW24');
      if (selected(id1)) {
        const { r, d } = gwRun(command(), o);
        const adv = d && typeof d.reason === 'string' && d.reason.startsWith(o.start) ? d.reason.replace(/^[^`]*`[^`]*`/, '') : null;
        const e = adv === null ? `not refused by rule ${prefix}: ${r.stdout || r.stderr}` : floorForm(lv)(adv);
        report(id1, `rule ${prefix === PREFIX[14] ? 14 : 15}, why ${why} at ${lv}: the floor sentence, ${lv === 'broad' ? 'no one asked' : 'the owner asked'}`, e === true, e, r.stdout);
      }
      const id2 = nid('GW24');
      if (selected(id2)) {
        const { r, d } = gwRun(command(), o);
        const adv = d && typeof d.reason === 'string' && d.reason.startsWith(o.start) ? d.reason.replace(/^[^`]*`[^`]*`/, '') : null;
        const e = adv === null ? `not refused by rule ${prefix}: ${r.stdout || r.stderr}` : has(frag)(adv);
        report(id2, `rule ${prefix === PREFIX[14] ? 14 : 15}, why ${why} at ${lv}: the fix names its why (${frag})`, e === true, e, r.stdout);
      }
    }
  }

  // GW25: test 2(b) by part, at balanced and broad, in place of "fetch is not a read-only command"; strict, and a
  // level that cannot be read, keep today's sentence.
  const TODAY_FETCH = 'fetch is not a read-only command';
  const PARTS = [
    ['part 1, a refspec', 'git fetch origin a:b && git push origin main', () => repoMain, 'refspec'],
    ['part 1, an option that runs a program', 'git fetch --upload-pack=x origin && git push origin main', () => repoMain, 'option'],
    ['part 2, a fetch config that writes outside refs/remotes/', 'git fetch origin && git push origin main', fetchCfg, 'refs/remotes/'],
    ['part 3, a push that sends tags', 'git fetch origin && git push --tags origin', () => repoMain, 'current branch'],
  ];
  for (const [name, command, cwd, frag] of PARTS) {
    for (const lv of ['balanced', 'broad']) {
      const o = { agent: 'pusher', cwd, policy: gwPol(lv), start: pre(PREFIX[20]) };
      gwCase('GW25', `${name} at ${lv}: the sentence names the part (${frag})`, command, o, has(frag));
      gwCase('GW25', `${name} at ${lv}: no longer says fetch is not a read-only command`, command, o, none(TODAY_FETCH));
    }
    gwCase('GW25', `${name} at strict: today's sentence`, command, { agent: 'pusher', cwd, policy: gwPol('strict'), start: pre(PREFIX[20]) }, has(TODAY_FETCH));
  }
  const A = 'git fetch origin a:b && git push origin main';
  gwCase('GW25', 'part 1 where the pushed repository\'s level cannot be read (a malformed policy file there): today\'s sentence',
    A, { agent: 'pusher', cwd: pushedBad, policy: gwPol('balanced'), start: pre(PREFIX[20]) }, has(TODAY_FETCH));
  gwCase('GW25', 'part 1 where the pushed repository is strict under a balanced guard: today\'s sentence',
    A, { agent: 'pusher', cwd: pushedStrict, policy: gwPol('balanced'), start: pre(PREFIX[20]) }, has(TODAY_FETCH));
  gwCase('GW25', 'part 1 where the pushed repository is broad under a strict guard: the sentence names the part',
    A, { agent: 'pusher', cwd: pushedBroad, policy: gwPol('strict'), start: pre(PREFIX[20]) }, all(has('refspec'), none(TODAY_FETCH)));
  // The review of the build: part 1 names a redirection or a pipe (1-1); part 3 fits a send-pack (1-3).
  for (const c of ['git fetch origin | sh && git push origin main', 'git fetch origin > x.txt && git push origin main']) {
    gwCase('GW25', `part 1, ${c.includes('|') ? 'a pipe' : 'a redirection'} at balanced: the sentence names its output and the pipe`, c,
      { agent: 'pusher', cwd: () => repoMain, policy: gwPol('balanced'), start: pre(PREFIX[20]) }, all(has('its output goes to a file or into a command', 'redirection or pipe'), none(TODAY_FETCH)));
  }
  gwCase('GW25', 'part 3, a send-pack at balanced: the sentence says a send-pack is not read', 'git fetch origin && git send-pack origin main',
    { agent: 'pusher', cwd: () => repoMain, policy: gwPol('balanced'), start: pre(PREFIX[20]) }, all(has('a send-pack never is', 'line of its own'), none(TODAY_FETCH)));

  // GW26: rule 4's label for an integration (item 6): pull, merge and rebase by a caller that may not integrate.
  for (const c of ['git pull', 'git merge topic', 'git rebase main']) {
    gwCase('GW26', `${c} by a pusher: the prefix is integration not permitted for this caller`, c, { agent: 'pusher', policy: POLICIES.hatchery, start: pre('integration not permitted for this caller') }, has('policy.json'));
  }
  gwCase('GW26', 'git commit by a pusher keeps the commit prefix', 'git commit -m x', { agent: 'pusher', policy: POLICIES.hatchery, start: pre(PREFIX[4]) }, has('policy.json'));
  gwCase('GW26', 'git cherry-pick by a pusher keeps the commit prefix', 'git cherry-pick x', { agent: 'pusher', policy: POLICIES.hatchery, start: pre(PREFIX[4]) }, has('policy.json'));
  // The review of the build (1-7): the held reading quotes the integration label too.
  gwCase('GW26', 'a pull held in a shell the guard cannot see, by a pusher: the held reading names integration', "$SHELL -c 'git pull'",
    { agent: 'pusher', policy: POLICIES.hatchery, start: pre(PREFIX[19]) }, has('(integration not permitted for this caller)'));

  // GL56: a failed 2(b) logs exactly as before: one refused line, rule 20, test shared, why subcommand, sub fetch, the
  // keys of the strict line, and the part named nowhere in it.
  const glDir56 = path.join(scratch, 'gw-p9-log');
  fs.mkdirSync(glDir56, { recursive: true });
  let gl56 = 0;
  const logLines = (command, lv, cwd) => {
    const f = path.join(glDir56, `l${++gl56}.jsonl`);
    gwRun(command, { agent: 'pusher', cwd, policy: gwPol(lv), log: f });
    try { return fs.readFileSync(f, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)); } catch (_) { return null; }
  };
  for (const [name, command, cwd] of PARTS) {
    const id = nid('GL56');
    if (!selected(id)) continue;
    const c = cwd();
    const a = logLines(command, 'balanced', c);
    const s = logLines(command, 'strict', c);
    const e = a && a[0];
    const want = 'caller dialect hash hook outcome rule sub t test why';
    const strip = (x) => JSON.stringify(Object.assign({}, x, { t: undefined }));
    const ok = Boolean(a && s && a.length === 1 && s.length === 1 && e.rule === 20 && e.test === 'shared' && e.why === 'subcommand' && e.sub === 'fetch' &&
      e.outcome === 'refused' && Object.keys(e).sort().join(' ') === want && strip(a[0]) === strip(s[0]));
    report(id, `${name}: the refused line is the strict line (rule 20, shared, subcommand, fetch), no key added`, ok, `balanced ${JSON.stringify(a)}; strict ${JSON.stringify(s)}`);
  }
}

// The deny log (sibling 5): one line per deny with its rule and test, none per allow, an unwritable
// file changes no verdict, the home default, and the reader (--denials, --json, --days, --prune).
{
  const logDir = path.join(scratch, 'deny-log');
  fs.mkdirSync(logDir, { recursive: true });
  const guardRun = (command, env, tool, agent) => {
    const input = { hook_event_name: 'PreToolUse', tool_name: tool || 'Bash', cwd: repoMain, tool_input: { command } };
    if (agent) input.agent_type = agent;
    return run('git-guard', JSON.stringify(input), envWith(Object.assign({ HOOK_POLICY_FILE: POLICIES.hatchery, HOME: guardHome, USERPROFILE: guardHome }, env)));
  };
  const readLog = (f) => { try { return fs.readFileSync(f, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)); } catch (_) { return null; } };
  const denied = (r) => { const d = r.code === 0 ? parseDecision(r.stdout) : null; return !!d && d.decision === 'deny'; };
  const cli = (args, env) => {
    const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--denials', ...args], { encoding: 'utf8', timeout: 30000, input: 'not read', env: envWith(env) });
    return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
  };
  const logCase = (id, label, check) => { if (selected(id)) { const p = check(); report(id, label, p === true, p); } };
  const fileOf = (name) => path.join(logDir, `${name}.jsonl`);
  logCase('GL01', 'a deny appends one line: rule, test, caller, dialect and a hash of the line; no text, no path', () => {
    const f = fileOf('one');
    const line = 'git status; $X';
    const r = guardRun(line, { HOOK_DENY_LOG: f }, 'Bash', 'coder');
    const l = readLog(f);
    if (!denied(r) || !l) return `denied ${denied(r)}, log ${JSON.stringify(l)}`;
    const e = l[0];
    const hash = require('crypto').createHash('sha256').update(line).digest('hex').slice(0, 16);
    const keys = Object.keys(e).sort().join(' ');
    return (l.length === 1 && e.hook === 'git-guard' && e.rule === 19 && e.test === 'alone' && e.caller === 'coder' && e.dialect === 'bash' &&
      e.hash === hash && keys === 'caller dialect hash hook outcome rule t test' && !Number.isNaN(Date.parse(e.t))) || JSON.stringify(l);
  });
  logCase('GL02', 'rule 19 tests and rule 20\'s shared line in the log: value, group, as-if with as and held, shared with why and sub, a rule with its sub', () => {
    const f = fileOf('tests');
    guardRun('G=git; $G push -f', { HOOK_DENY_LOG: f });
    guardRun('& (gcm git) status', { HOOK_DENY_LOG: f }, 'PowerShell');
    guardRun('git status; $X reset --hard', { HOOK_DENY_LOG: f });
    // A fetch with a refspec: test 2(b) of ADR 0039 does not accept it at the default level (balanced).
    guardRun('git fetch origin a:b && git push origin main', { HOOK_DENY_LOG: f });
    // A rule with its sub, as a strict refusal writes it: no test and no why (a balanced one carries them, group GO).
    guardRun('git reset --hard', { HOOK_DENY_LOG: f, HOOK_POLICY_FILE: STRICT_POLICY });
    guardRun("$SHELL -c 'git push --force origin main'", { HOOK_DENY_LOG: f });
    const l = readLog(f) || [];
    const got = l.map((e) => [e.rule, e.test, e.as, e.held, e.why, e.sub].filter((x) => x !== undefined).join(' '));
    const want = ['19 value', '19 group', '19 as-if 5', '20 shared subcommand fetch', '5 reset', '19 as-if 1 true'];
    return JSON.stringify(got) === JSON.stringify(want) || `got ${JSON.stringify(got)}`;
  });
  logCase('GL03', 'an allow appends nothing', () => {
    const f = fileOf('allow');
    const r = guardRun('git status; "$HOOKS/check.sh" --only G', { HOOK_DENY_LOG: f });
    return (r.code === 0 && r.stdout === '' && !fs.existsSync(f)) || `exit ${r.code}, stdout ${r.stdout}, file ${fs.existsSync(f)}`;
  });
  logCase('GL04', 'an unwritable log path (a directory) changes no verdict', () => {
    const r1 = guardRun('git reset --hard', { HOOK_DENY_LOG: logDir, HOOK_POLICY_FILE: STRICT_POLICY });
    const r2 = guardRun('git status', { HOOK_DENY_LOG: logDir });
    const d = r1.code === 0 ? parseDecision(r1.stdout) : null;
    return (!!d && d.reason.startsWith(`git-guard: ${PREFIX[5]}: \``) && r2.code === 0 && r2.stdout === '') || `exit ${r1.code} ${r1.stdout} ${r1.stderr}; exit ${r2.code} ${r2.stdout}`;
  });
  logCase('GL05', 'HOOK_DENY_LOG unset, the home redirected: the file appears under that home', () => {
    const h = path.join(scratch, 'deny-home');
    const r = guardRun('git reset --hard', { HOOK_DENY_LOG: undefined, HOME: h, USERPROFILE: h, HOOK_POLICY_FILE: STRICT_POLICY });
    const l = readLog(path.join(h, '.claude', 'git-guard-denials.jsonl'));
    return (denied(r) && l && l.length === 1 && l[0].rule === 5) || `denied ${denied(r)}, log ${JSON.stringify(l)}`;
  });
  logCase('GL06', '--denials: a count per outcome, rule and test, then the lines newest last; --days drops older lines', () => {
    const f = fileOf('read');
    const day = 86400000;
    const at = (d) => new Date(Date.now() - d * day).toISOString();
    const lines = [
      { t: at(1), hook: 'git-guard', rule: 19, test: 'alone', caller: 'main', dialect: 'bash', hash: '00000000000000a1' },
      { t: at(40), hook: 'git-guard', rule: 5, sub: 'reset', caller: 'main', dialect: 'bash', hash: '00000000000000a2' },
      { t: at(2), hook: 'git-guard', rule: 19, test: 'alone', caller: 'coder', dialect: 'bash', hash: '00000000000000a3' },
      { t: at(3), hook: 'git-guard', rule: 20, test: 'shared', why: 'subcommand', sub: 'fetch', caller: 'main', dialect: 'bash', hash: '00000000000000a4' },
    ];
    fs.writeFileSync(f, `${lines.map((l) => JSON.stringify(l)).join('\n')}\nnot json\n`);
    const r = cli([], { HOOK_DENY_LOG: f });
    const out = r.out.split('\n');
    const head = out[0].startsWith('git-guard: 3 denials in the last 30 days') && out[0].includes('1 unreadable lines skipped');
    const counts = out[1].trim() === '2  refused  git-guard rule 19 alone' && out[2].trim() === '1  refused  git-guard rule 20 shared';
    const order = out[3].includes('rule 20 shared (why subcommand; sub fetch)') && out[5].includes('line 00000000000000a1');
    const r60 = cli(['--days', '60'], { HOOK_DENY_LOG: f });
    return (r.code === 0 && head && counts && order && r60.out.startsWith('git-guard: 4 denials in the last 60 days')) || `exit ${r.code}: ${r.out} | ${r60.out}`;
  });
  logCase('GL07', '--denials --json prints the lines as stored; --prune keeps the recent ones and every unreadable one; a bad argument is a usage error', () => {
    const f = fileOf('read');
    const j = cli(['--json'], { HOOK_DENY_LOG: f });
    const js = j.out.trim().split('\n').map((l) => JSON.parse(l));
    if (!(j.code === 0 && js.length === 3 && js[2].hash === '00000000000000a1')) return `--json: exit ${j.code}, ${j.out}`;
    const p = cli(['--prune', '30'], { HOOK_DENY_LOG: f });
    const kept = fs.readFileSync(f, 'utf8').split('\n').filter(Boolean);
    if (!(p.code === 0 && kept.length === 4 && kept[3] === 'not json' && !kept.some((l) => l.includes('00000000000000a2')))) return `--prune: exit ${p.code}, ${p.out} ${p.err}, ${JSON.stringify(kept)}`;
    const bad = cli(['--days'], { HOOK_DENY_LOG: f });
    const none = cli([], { HOOK_DENY_LOG: fileOf('absent') });
    return (bad.code === 2 && bad.err.includes('usage:') && none.code === 0 && none.out.startsWith('git-guard: 0 denials')) || `bad: exit ${bad.code} ${bad.err}; absent: exit ${none.code} ${none.out}`;
  });
  logCase('GL09', 'a word in the subcommand\'s place that is no git subcommand (a path, an address) is logged as other', () => {
    const f = fileOf('sub');
    guardRun('git -c alias.x=y user@example.com', { HOOK_DENY_LOG: f });
    guardRun('git /x/y/z; git push origin main', { HOOK_DENY_LOG: f });
    guardRun('git reset --hard', { HOOK_DENY_LOG: f });
    const l = readLog(f) || [];
    const got = l.map((e) => `${e.rule} ${e.sub}`);
    return JSON.stringify(got) === JSON.stringify(['15 other', '20 other', '5 reset']) || `got ${JSON.stringify(got)}`;
  });
  logCase('GL08', '--prune: an absent log is not created, another file\'s lines are kept, an unreadable path fails in the CLI\'s own words', () => {
    const absent = path.join(logDir, 'no-such-dir', 'x.jsonl');
    const a = cli(['--prune', '30'], { HOOK_DENY_LOG: absent });
    if (!(a.code === 0 && a.out.includes('nothing to prune') && !fs.existsSync(path.dirname(absent)))) return `absent: exit ${a.code} ${a.out} ${a.err}`;
    const notes = fileOf('notes');
    fs.writeFileSync(notes, 'first line\nsecond line\n');
    const n = cli(['--prune', '30'], { HOOK_DENY_LOG: notes });
    if (!(n.code === 0 && fs.readFileSync(notes, 'utf8') === 'first line\nsecond line\n')) return `notes: exit ${n.code} ${n.err} ${JSON.stringify(fs.readFileSync(notes, 'utf8'))}`;
    const d = cli(['--prune', '30'], { HOOK_DENY_LOG: logDir });
    return (d.code === 1 && d.err.startsWith('git-guard --denials: cannot read') && !d.err.includes('internal error')) || `directory: exit ${d.code} ${d.err}`;
  });

  // ADR 0039 item 7, pass P1: every guard line carries its outcome, the payload's session_id and
  // tool_use_id ride on it when present, --denials counts by outcome, --explain prints a decision.
  const guardRunWith = (command, extra, env) => {
    const input = Object.assign({ hook_event_name: 'PreToolUse', tool_name: 'Bash', cwd: repoMain, tool_input: { command } }, extra);
    return run('git-guard', JSON.stringify(input), envWith(Object.assign({ HOOK_POLICY_FILE: POLICIES.hatchery, HOME: guardHome, USERPROFILE: guardHome }, env)));
  };
  const explain = (command, more, env) => {
    const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', command, '--cwd', repoMain, ...(more || [])], { encoding: 'utf8', timeout: 30000, input: 'not read',
      env: envWith(Object.assign({ HOOK_POLICY_FILE: POLICIES.hatchery, HOME: guardHome, USERPROFILE: guardHome }, env)) });
    let j = null;
    try { j = JSON.parse(r.stdout || ''); } catch (_) { j = null; }
    return { code: r.status, out: r.stdout || '', err: r.stderr || '', j };
  };
  const nowAt = (s) => new Date(Date.now() - s * 1000).toISOString();
  logCase('GL30', 'a refused guard line carries outcome "refused"', () => {
    const f = fileOf('outcome');
    guardRun('git reset --hard', { HOOK_DENY_LOG: f, HOOK_POLICY_FILE: STRICT_POLICY });
    const l = readLog(f) || [];
    // At strict no probe runs: the line carries neither test nor why.
    return (l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 5 && l[0].test === undefined && l[0].why === undefined) || JSON.stringify(l);
  });
  logCase('GL31', 'the payload\'s session_id and tool_use_id are logged as session and toolUseId', () => {
    const f = fileOf('ids');
    guardRunWith('git reset --hard', { session_id: 'sess-0001', tool_use_id: 'toolu_0001' }, { HOOK_DENY_LOG: f });
    const l = readLog(f) || [];
    return (l.length === 1 && l[0].session === 'sess-0001' && l[0].toolUseId === 'toolu_0001') || JSON.stringify(l);
  });
  logCase('GL32', 'a payload without session_id or tool_use_id logs neither key', () => {
    const f = fileOf('noids');
    guardRun('git reset --hard', { HOOK_DENY_LOG: f });
    const l = readLog(f) || [];
    return (l.length === 1 && !('session' in l[0]) && !('toolUseId' in l[0])) || JSON.stringify(l);
  });
  logCase('GL33', '--denials counts lines by outcome, rule and test: a refused and a passed line of one rule are two counts', () => {
    const f = fileOf('by-outcome');
    const base = { hook: 'git-guard', caller: 'main', dialect: 'bash' };
    const lines = [
      Object.assign({ t: nowAt(30), rule: 20, test: 'shared', outcome: 'refused', hash: '00000000000000b1' }, base),
      Object.assign({ t: nowAt(20), rule: 20, test: 'fetch-readonly', outcome: 'passed', hash: '00000000000000b2' }, base),
      Object.assign({ t: nowAt(10), rule: 20, test: 'fetch-readonly', outcome: 'passed', hash: '00000000000000b3' }, base),
    ];
    fs.writeFileSync(f, `${lines.map((l) => JSON.stringify(l)).join('\n')}\n`);
    const r = cli([], { HOOK_DENY_LOG: f });
    const counts = r.out.split('\n').filter((l) => /^\s*\d+\s{2}/.test(l));
    const passed = counts.find((l) => /passed/.test(l) && /rule 20/.test(l) && /fetch-readonly/.test(l));
    const refused = counts.find((l) => /refused/.test(l) && /rule 20/.test(l) && /shared/.test(l));
    const head = r.out.split('\n')[0].startsWith('git-guard: 1 denials and 2 passes');
    return (r.code === 0 && head && counts.length === 2 && passed && /^\s*2\s/.test(passed) && refused && /^\s*1\s/.test(refused)) || `exit ${r.code}: ${r.out}`;
  });
  logCase('GL34', '--denials reads a line with no outcome (written before P1) as refused', () => {
    const f = fileOf('legacy');
    fs.writeFileSync(f, `${JSON.stringify({ t: nowAt(5), hook: 'git-guard', rule: 19, test: 'alone', caller: 'main', dialect: 'bash', hash: '00000000000000c1' })}\n`);
    const r = cli([], { HOOK_DENY_LOG: f });
    const counts = r.out.split('\n').filter((l) => /^\s*\d+\s{2}/.test(l));
    return (r.code === 0 && counts.length === 1 && /refused/.test(counts[0]) && /rule 19/.test(counts[0]) && /alone/.test(counts[0])) || `exit ${r.code}: ${r.out}`;
  });
  logCase('GL35', '--explain on a refused command prints JSON with decision deny, the rule and the reason, exit 0', () => {
    const r = explain('git reset --hard', [], { HOOK_POLICY_FILE: STRICT_POLICY });
    return (r.code === 0 && r.j && r.j.decision === 'deny' && r.j.rule === 5 && typeof r.j.reason === 'string' && r.j.reason.startsWith('git-guard:')) || `exit ${r.code}: ${r.out} ${r.err}`;
  });
  logCase('GL36', '--explain on an allowed command prints JSON with decision allow, exit 0', () => {
    const r = explain('git status');
    return (r.code === 0 && r.j && r.j.decision === 'allow') || `exit ${r.code}: ${r.out} ${r.err}`;
  });
  logCase('GL37', '--explain with --agent applies the caller\'s policy: a coder\'s commit is denied under rule 4, a runner\'s is allowed', () => {
    const c = explain('git commit -m x', ['--agent', 'coder']);
    const u = explain('git commit -m x', ['--agent', 'runner']);
    return (c.j && c.j.decision === 'deny' && c.j.rule === 4 && u.j && u.j.decision === 'allow') || `coder: ${c.out} ${c.err}; runner: ${u.out} ${u.err}`;
  });
  logCase('GL38', '--explain runs nothing from the command and writes no log line, refused or allowed', () => {
    const f = fileOf('explain');
    const marker = path.join(logDir, 'explain-marker');
    const a = explain(`git status; echo x > "${marker}"`, [], { HOOK_DENY_LOG: f });
    const b = explain('git reset --hard', [], { HOOK_DENY_LOG: f, HOOK_POLICY_FILE: STRICT_POLICY });
    return (a.code === 0 && b.code === 0 && b.j && b.j.decision === 'deny' && !fs.existsSync(marker) && !fs.existsSync(f)) || `exit ${a.code}/${b.code}, marker ${fs.existsSync(marker)}, log ${fs.existsSync(f)}: ${a.out} ${b.out}`;
  });
  logCase('GL39', '--explain --dialect powershell reads the command as PowerShell: the call operator before git does not hide a reset --hard (rule 5)', () => {
    const r = explain('& git reset --hard', ['--dialect', 'powershell']);
    return (r.code === 0 && r.j && r.j.decision === 'deny' && r.j.rule === 5) || `exit ${r.code}: ${r.out} ${r.err}`;
  });
  // GL57: --explain prints level, the git.refusals of the policy loaded, on an allow and a deny alike (the
  // update's level step probes for it). A coder's commit is refused under rule 4 at every level.
  const levelOf = (lv) => scratchPolicy(`explain-${lv}`, Object.assign({}, HATCHERY_POLICY, { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: lv }) }));
  const levelSeen = (pol, want) => {
    const a = explain('git status', [], { HOOK_POLICY_FILE: pol });
    const d = explain('git commit -m x', ['--agent', 'coder'], { HOOK_POLICY_FILE: pol });
    const ok = (r, decision) => r.code === 0 && r.j && r.j.decision === decision && 'level' in r.j && r.j.level === want;
    return (ok(a, 'allow') && ok(d, 'deny')) || `allow: exit ${a.code} ${a.out} ${a.err}; deny: exit ${d.code} ${d.out} ${d.err}`;
  };
  for (const [k, lv] of [['a', 'strict'], ['b', 'balanced'], ['c', 'broad']]) {
    logCase(`GL57${k}`, `--explain under git.refusals ${lv} prints level "${lv}" on an allow and a deny`, () => levelSeen(levelOf(lv), lv));
  }
  logCase('GL57d', '--explain under a policy with no git.refusals prints level "balanced", the default', () => {
    if ('refusals' in HATCHERY_POLICY.git) return 'the fixture sets git.refusals';
    return levelSeen(POLICIES.hatchery, 'balanced');
  });
  logCase('GL57e', '--explain under a malformed policy prints level null: the guard applies no level and refuses git', () => {
    const r = explain('git status', [], { HOOK_POLICY_FILE: scratchPolicy('explain-malformed', '{ "git": ') });
    return (r.code === 0 && r.j && r.j.decision === 'deny' && r.j.rule === 'policy' && 'level' in r.j && r.j.level === null) || `exit ${r.code}: ${r.out} ${r.err}`;
  });
  // Git Bash hands HOOK_DENY_LOG=/dev/null to node as nul, and node opens a relative nul as a file of
  // that name in the working directory; the guard reads it as the null device. (A literal /dev/null
  // is mapped too, but not tried here: a guard without the mapping would write C:\dev\null.)
  if (process.platform === 'win32') {
    logCase('GL40', 'HOOK_DENY_LOG nul on Windows is the null device: a deny leaves no file named nul in the working directory', () => {
      const d = path.join(logDir, 'nul-cwd');
      fs.mkdirSync(d, { recursive: true });
      const input = JSON.stringify({ hook_event_name: 'PreToolUse', tool_name: 'Bash', cwd: repoMain, tool_input: { command: 'git reset --hard' } });
      const bad = [];
      for (const v of ['nul', 'NUL']) {
        const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js')], { cwd: d, input, encoding: 'utf8', timeout: 30000,
          env: envWith({ HOOK_POLICY_FILE: STRICT_POLICY, HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: v }) });
        const dec = r.status === 0 ? parseDecision(r.stdout) : null;
        const left = fs.readdirSync(d);
        if (!(dec && dec.decision === 'deny' && left.length === 0)) bad.push(`${v}: exit ${r.status}, left ${JSON.stringify(left)}`);
        for (const n of left) fs.rmSync(path.join(d, n), { force: true, recursive: true });
      }
      return bad.length === 0 || bad.join('; ');
    });
  } else if (selected('GL40')) { skipped++; noteGroup('GL40'); process.stdout.write('SKIP GL40 nul is the null device on Windows only\n'); }
}

// Policy file: malformed denies every git command (and nothing else); absent means the defaults.
const badJson = scratchPolicy('badjson', '{ "git": ');
const badKey = scratchPolicy('badkey', { git: { push: { subagent: 'any' } } });
const badType = scratchPolicy('badtype', { usage: { hold: 'fifty' } });
guardCase('GF01', { command: 'git status', policy: badJson, policyName: 'not JSON' }, 'policy');
guardCase('GF02', { command: 'git status', policy: badKey, policyName: 'unknown key' }, 'policy');
guardCase('GF03', { command: 'git log', policy: badType, policyName: 'wrong type' }, 'policy');
guardCase('GF04', { command: 'ls -la', policy: badJson, policyName: 'not JSON' }, 'allow');
guardCase('GF05', { command: 'git commit -m x', agent: 'coder', policy: POLICIES.none, policyName: 'absent' }, 4);
guardCase('GF06', { command: 'git commit -m x', agent: 'runner', policy: POLICIES.none, policyName: 'absent' }, 'allow');
// git.integrate is validated like any other block: a wrong type or an unknown key denies every git command.
guardCase('GF07', { command: 'git status', policy: scratchPolicy('badintegrate', { git: { integrate: { subagents: 'all' } } }), policyName: 'integrate of the wrong type' }, 'policy');
guardCase('GF08', { command: 'git status', policy: scratchPolicy('badintegratekey', { git: { integrate: { branches: [] } } }), policyName: 'unknown key in integrate' }, 'policy');
// git.refusals (ADR 0039, P2): a valid level loads, so git runs; an unknown value or a non-string denies every git command.
for (const lv of ['broad', 'balanced', 'strict']) {
  guardCase(`GF09-${lv}`, { command: 'git status', policy: scratchPolicy(`level-${lv}`, { git: { refusals: lv } }), policyName: `git.refusals ${lv}` }, 'allow');
}
// The reason names the key's value check, not "unknown key git.refusals", so a guard that does not know the key fails these.
const levelRefused = (d) => d.reason.includes('git.refusals has the wrong type or value') || `reason should name git.refusals has the wrong type or value; got ${JSON.stringify(d.reason)}`;
guardCase('GF10', { command: 'git status', policy: scratchPolicy('level-unknown', { git: { refusals: 'lenient' } }), policyName: 'git.refusals unknown value' }, 'policy', levelRefused);
guardCase('GF11', { command: 'git status', policy: scratchPolicy('level-nonstring', { git: { refusals: true } }), policyName: 'git.refusals not a string' }, 'policy', levelRefused);

// One command set under every policy. The absent file must behave as the Hatchery one.
// [id, command, agent, cwd, { hatchery, taskBranches, singleBranch }]
const H = 'hatchery';
// GP20 runs in a repository with a tracked edit: under every policy (no git.refusals key reads as balanced) the
// reset is then refused by test 2(d)'s state, and the case still checks that the refusal does not depend on the policy.
const repoDirty = path.join(scratch, 'repo-dirty');
fs.mkdirSync(repoDirty, { recursive: true });
git(repoDirty, 'init', '-q');
fs.writeFileSync(path.join(repoDirty, 'f.txt'), 'a\n');
git(repoDirty, 'add', 'f.txt');
git(repoDirty, 'commit', '-q', '-m', 'init');
fs.writeFileSync(path.join(repoDirty, 'f.txt'), 'b\n');
const GP = [
  ['01', 'git push', 'pusher', repoMain, { hatchery: 'allow', taskBranches:3, singleBranch:'allow' }],
  ['02', 'git push', 'general-purpose', repoTask, { hatchery: 3, taskBranches:'allow', singleBranch:3 }],
  ['03', 'git push', null, repoMain, { hatchery: 'allow', taskBranches:'allow', singleBranch:'allow' }],
  ['04', 'git commit -m x', 'runner', repoMain, { hatchery: 'allow', taskBranches:4, singleBranch:'allow' }],
  ['05', 'git commit -m x', 'general-purpose', repoMain, { hatchery: 4, taskBranches:4, singleBranch:'allow' }],
  ['06', 'git commit -m x', 'general-purpose', repoTask, { hatchery: 4, taskBranches:'allow', singleBranch:'allow' }],
  ['07', 'git push --force-with-lease origin task/T1', 'general-purpose', repoTask, { hatchery: 1, taskBranches:'allow', singleBranch:1 }],
  ['08', 'git push --force-with-lease origin main', null, repoMain, { hatchery: 1, taskBranches:1, singleBranch:1 }],
  ['09', 'git branch -D task/T1', null, repoMain, { hatchery: 9, taskBranches:'allow', singleBranch:9 }],
  ['10', 'git branch -D task/T2', null, repoMain, { hatchery: 9, taskBranches:9, singleBranch:9 }],
  ['11', 'git push origin --delete task/T1', null, repoMain, { hatchery: 2, taskBranches:'allow', singleBranch:2 }],
  ['12', 'git push origin :task/T2', 'general-purpose', repoMain, { hatchery: 2, taskBranches:2, singleBranch:2 }],
  ['13', 'git config core.hooksPath tools/git-hooks', null, repoMain, { hatchery: 14, taskBranches:'allow', singleBranch:14 }],
  ['14', 'git push --tags', 'general-purpose', repoTask, { hatchery: 3, taskBranches:3, singleBranch:3 }],
  ['15', 'git push --tags', 'pusher', repoMain, { hatchery: 'allow', taskBranches:3, singleBranch:'allow' }],
  ['16', 'git push origin v1.0', null, repoMain, { hatchery: 'allow', taskBranches:'allow', singleBranch:'allow' }],
  ['17', 'git push origin HEAD:main', 'general-purpose', repoTask, { hatchery: 3, taskBranches:3, singleBranch:3 }],
  ['18', `git -C ${fwd(repoTask)} commit -m x`, 'general-purpose', repoMain, { hatchery: 4, taskBranches:'allow', singleBranch:'allow' }],
  ['19', `cd ${fwd(repoMain)} && git commit -m x`, 'general-purpose', repoTask, { hatchery: 4, taskBranches:4, singleBranch:'allow' }],
  ['20', 'git reset --hard', null, repoDirty, { hatchery: 5, taskBranches:5, singleBranch:5 }],
  ['21', 'git commit --no-verify -m x', 'general-purpose', repoTask, { hatchery: 4, taskBranches:13, singleBranch:13 }],
  ['22', 'git pull', 'general-purpose', repoMain, { hatchery: 4, taskBranches:'allow', singleBranch:'allow' }],
  ['23', 'git cherry-pick abc', 'general-purpose', repoMain, { hatchery: 4, taskBranches:4, singleBranch:'allow' }],
];
for (const [n, command, agent, cwd, want] of GP) {
  for (const p of [H, 'none', 'taskBranches', 'singleBranch']) {
    const tag = { hatchery: 'H', none: 'N', taskBranches: 'T', singleBranch: 'S' }[p];
    guardCase(`GP${n}${tag}`, { command, agent, cwd, policy: POLICIES[p], policyName: p }, want[p === 'none' ? H : p]);
  }
}

// git.integrate (rule 4): pull, merge and rebase judged apart from commit. GI01 to GI16 under the
// task-branches example (any subagent integrates on main, none commits there); GI20 to GI23 with
// main protected and no integrate key, the base's behaviour and wording; GI30 to GI34 with one key
// of the entry set apart; GI35 to GI44 git replay, judged by git.commit under rule 4 (never by
// git.integrate) and, unless it only prints its update-ref lines, rule 12's for every caller.
// [id, command, agent, cwd, policy, policyName, expect, extra]
{
  const BASE_ON_MAIN = 'Subagents do not make commits on main; work on your own branch.';
  const reasonIs = (want) => (d) => d.reason.endsWith(`\`. ${want}`) || `reason should end with ${JSON.stringify(want)}`;
  const reasonHas = (want) => (d) => d.reason.includes(want) || `reason should contain ${JSON.stringify(want)}`;
  const tb = POLICIES.taskBranches;
  const protectMain = scratchPolicy('protect-main', { git: { commit: { subagents: 'any', protectedBranches: ['main'] } } });
  const integrateWho = scratchPolicy('integrate-who', { git: { commit: { subagents: 'any', protectedBranches: ['main'] }, integrate: { subagents: ['runner'], protectedBranches: [] } } });
  const integrateBranch = scratchPolicy('integrate-branch', { git: { commit: { subagents: 'any', protectedBranches: [] }, integrate: { protectedBranches: ['main'] } } });
  const GI = [
    ['GI01', 'git pull', 'general-purpose', repoMain, tb, 'task-branches', 'allow'],
    ['GI02', 'git pull --rebase origin main', 'general-purpose', repoMain, tb, 'task-branches', 'allow'],
    ['GI03', 'git merge --ff-only origin/main', 'general-purpose', repoMain, tb, 'task-branches', 'allow'],
    ['GI04', 'git merge origin/main', 'general-purpose', repoMain, tb, 'task-branches', 'allow'],
    ['GI05', 'git rebase origin/main', 'general-purpose', repoMain, tb, 'task-branches', 'allow'],
    ['GI06', 'git merge --continue', 'general-purpose', repoMain, tb, 'task-branches', 'allow'],
    ['GI07', 'git rebase --continue', 'general-purpose', repoMain, tb, 'task-branches', 'allow'],
    ['GI08', 'git commit -m x', 'general-purpose', repoMain, tb, 'task-branches', 4,
      reasonIs(`${BASE_ON_MAIN} A merge or rebase in progress here is concluded with git merge --continue or git rebase --continue.`)],
    ['GI09', 'git cherry-pick abc', 'general-purpose', repoMain, tb, 'task-branches', 4],
    ['GI10', 'git revert HEAD', 'general-purpose', repoMain, tb, 'task-branches', 4],
    ['GI11', 'git am patch.mbox', 'general-purpose', repoMain, tb, 'task-branches', 4],
    ['GI12', `git -C ${fwd(repoMain)} pull --ff-only`, 'general-purpose', repoTask, tb, 'task-branches', 'allow'], // another checkout's main
    ['GI13', 'git rebase -i origin/main', 'general-purpose', repoMain, tb, 'task-branches', 10], // rule 10 untouched
    ['GI14', 'git pull --no-verify', 'general-purpose', repoMain, tb, 'task-branches', 13], // rule 13 untouched
    ['GI15', 'git commit -m x', 'general-purpose', repoTask, tb, 'task-branches', 'allow'],
    ['GI16', 'git cherry-pick abc', null, repoMain, tb, 'task-branches', 'allow'], // the main session
    ['GI20', 'git pull', 'general-purpose', repoMain, protectMain, 'main protected, no integrate key', 4, reasonIs(BASE_ON_MAIN)],
    ['GI21', 'git merge --ff-only origin/main', 'general-purpose', repoMain, protectMain, 'main protected, no integrate key', 4, reasonIs(BASE_ON_MAIN)],
    ['GI22', 'git rebase origin/main', 'general-purpose', repoMain, protectMain, 'main protected, no integrate key', 4, reasonIs(BASE_ON_MAIN)],
    ['GI23', 'git commit -m x', 'general-purpose', repoMain, protectMain, 'main protected, no integrate key', 4, reasonIs(BASE_ON_MAIN)],
    ['GI30', 'git pull', 'general-purpose', repoMain, integrateWho, 'integrate.subagents runner', 4,
      reasonHas('the subagents that pull, merge or rebase (git.integrate) are: runner.')],
    ['GI31', 'git pull', 'runner', repoMain, integrateWho, 'integrate.subagents runner', 'allow'],
    ['GI32', 'git commit -m x', 'general-purpose', repoTask, integrateWho, 'integrate.subagents runner', 'allow'],
    ['GI33', 'git rebase origin/main', 'general-purpose', repoMain, integrateBranch, 'integrate.protectedBranches main', 4,
      reasonIs('Subagents do not pull, merge or rebase on main (git.integrate); work on your own branch.')],
    ['GI34', 'git commit -m x', 'general-purpose', repoMain, integrateBranch, 'integrate.protectedBranches main', 'allow'],
    ['GI35', 'git replay --onto origin/main origin/main..main', 'coder', repoTask, POLICIES.hatchery, 'hatchery', 4,
      reasonHas('(commit, merge, pull, cherry-pick, revert, am, rebase, replay) are: runner.')],
    // git.integrate neither allows nor refuses it: integrate.subagents runner, commit any.
    ['GI36', 'git replay --onto origin/main origin/main..main', 'general-purpose', repoTask, integrateWho, 'integrate.subagents runner', 12],
    ['GI37', 'git replay --ref-action=print --onto origin/main origin/main..main', 'general-purpose', repoMain, protectMain, 'main protected, no integrate key', 4, reasonIs(BASE_ON_MAIN)],
    ['GI38', 'git replay --ref-action=print --onto origin/main origin/main..main', 'general-purpose', repoMain, tb, 'task-branches', 4,
      reasonHas(BASE_ON_MAIN)], // integrating on main is allowed there; replay is not an integration
    ['GI39', 'git replay --advance main topic', null, repoTask, tb, 'task-branches', 12], // the main session too
    ['GI40', 'git replay --ref-action=print --onto origin/main origin/main..main', 'runner', repoTask, integrateWho, 'integrate.subagents runner', 'allow'],
    ['GI41', 'git replay --ref-action print --advance main topic', null, repoTask, tb, 'task-branches', 'allow'],
    ['GI42', 'git replay --ref-a=print --contained --onto origin/main origin/main..topic', null, repoTask, tb, 'task-branches', 'allow'],
    ['GI43', 'git replay --ref-action=$M --onto origin/main origin/main..main', 'runner', repoTask, integrateWho, 'integrate.subagents runner', 12],
    ['GI44', 'git replay --ref-action=print --onto origin/main origin/main..main', 'general-purpose', repoMain, integrateBranch, 'integrate.protectedBranches main', 'allow'],
  ];
  for (const [id, command, agent, cwd, policy, policyName, expect, extra] of GI) guardCase(id, { command, agent, cwd, policy, policyName }, expect, extra);
}

// Role keys by level (ADR 0039 P3; 0039-outcomes-contract.md sections 2(a) and 10). Rule 4 has no code
// path that reads git.refusals: the level acts here only through the role keys setup writes, so each
// policy below carries those keys and not the level, but GK54 and GK55, which pin that the level is
// not read. The main session stays exempt (GK80 to GK82).
// Rule 4's code already reads "any", so the allow/deny cases are guards that pass before P3's build;
// GK50 and GK51 pin the integration advice (2a: it names git.integrate).
// [id, command, agent, cwd, policy, policyName, expect, extra]
{
  const roleKeys = (commit, integrate, push) => ({ git: { commit: { subagents: commit, protectedBranches: [] }, integrate: { subagents: integrate, protectedBranches: null }, push: { subagents: push } } });
  const LV_POLICY = {
    strict: scratchPolicy('role-strict', roleKeys(['runner'], null, ['pusher'])),
    balanced: scratchPolicy('role-balanced', roleKeys('any', ['runner'], ['pusher'])),
    broad: scratchPolicy('role-broad', roleKeys('any', 'any', ['pusher'])),
  };
  // want per level, in the order: coder commit, runner commit, coder merge, runner merge, coder push, pusher push.
  const WANT = {
    strict:   [4, 'allow', 4, 'allow', 3, 'allow'],
    balanced: ['allow', 'allow', 4, 'allow', 3, 'allow'],
    broad:    ['allow', 'allow', 'allow', 'allow', 3, 'allow'],
  };
  const ACTS = [
    ['coder commit', 'git commit -m x', 'coder', repoTask],
    ['runner commit', 'git commit -m x', 'runner', repoTask],
    ['coder merge', 'git merge origin/main', 'coder', repoTask],
    ['runner merge', 'git merge origin/main', 'runner', repoTask],
    ['coder push', 'git push', 'coder', repoMain],
    ['pusher push', 'git push', 'pusher', repoMain],
  ];
  const reasonHas = (want) => (d) => d.reason.includes(want) || `reason should contain ${JSON.stringify(want)}`;
  let k = 0;
  for (const lv of ['strict', 'balanced', 'broad']) {
    ACTS.forEach(([what, command, agent, cwd], i) => {
      k += 1;
      guardCase(`GK${String(k).padStart(2, '0')}`, { command, agent, cwd, policy: LV_POLICY[lv], policyName: `${lv} role keys, ${what}` }, WANT[lv][i]);
    });
  }
  // Integration advice: names git.integrate once integrate.subagents is set apart (balanced), and not at strict,
  // where the key is null and the integration takes commit's value.
  guardCase('GK50', { command: 'git merge origin/main', agent: 'coder', cwd: repoTask, policy: LV_POLICY.balanced, policyName: 'balanced role keys, advice' }, 4, reasonHas('git.integrate'));
  guardCase('GK51', { command: 'git rebase origin/main', agent: 'coder', cwd: repoTask, policy: LV_POLICY.balanced, policyName: 'balanced role keys, advice' }, 4, reasonHas('git.integrate'));
  // git.integrate.subagents null takes commit's value (strict row): a coder is denied, with the commit list in the advice.
  guardCase('GK52', { command: 'git merge origin/main', agent: 'coder', cwd: repoTask, policy: LV_POLICY.strict, policyName: 'strict role keys, null integrate' }, 4,
    reasonHas('(commit, merge, pull, cherry-pick, revert, am, rebase, replay) are: runner.'));
  guardCase('GK53', { command: 'git rebase origin/main', agent: 'runner', cwd: repoTask, policy: LV_POLICY.strict, policyName: 'strict role keys, null integrate' }, 'allow');
  // Rule 4 reads no level: git.refusals beside role keys of another row changes nothing (the role keys decide).
  const levelBeside = (level, commit) => scratchPolicy(`role-${level}-beside-${commit === 'any' ? 'any' : 'runner'}`, { git: { refusals: level, commit: { subagents: commit, protectedBranches: [] } } });
  guardCase('GK54', { command: 'git commit -m x', agent: 'coder', cwd: repoTask, policy: levelBeside('strict', 'any'), policyName: 'git.refusals strict, commit any' }, 'allow');
  guardCase('GK55', { command: 'git commit -m x', agent: 'coder', cwd: repoTask, policy: levelBeside('broad', ['runner']), policyName: 'git.refusals broad, commit runner' }, 4);
  // The main session is exempt at every level.
  for (const [n, lv] of [['80', 'strict'], ['81', 'balanced'], ['82', 'broad']]) {
    guardCase(`GK${n}`, { command: 'git merge origin/main', agent: null, cwd: repoTask, policy: LV_POLICY[lv], policyName: `${lv} role keys, main session` }, 'allow');
  }
}

// Rule 20, test 2(b): a fetch is read-only company for a push (ADR 0039 P4; 0039-outcomes-contract.md
// sections 1, 2(b), 7, 8). Group GO is the guard's group for the whole build (the contract, section 8).
// At balanced and broad a fetch with no ":" argument and none of --update-head-ok, -u, --refmap,
// --upload-pack, --recurse-submodules (in any abbreviation) shares a line with a push; at strict no fact
// test runs, so it is refused as today. Cases that hold before the build are guards, marked (guard).
{
  const withLevel = (lv) => scratchPolicy(`fetch-${lv}`, Object.assign({}, HATCHERY_POLICY,
    { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: lv }) }));
  const LV = { strict: withLevel('strict'), balanced: withLevel('balanced'), broad: withLevel('broad') };
  const isSharedAny = (d) => d.reason.includes('The push shares its line with') || `a shared-line refusal; got ${JSON.stringify(d.reason)}`;
  const isShared = (d) => d.reason.includes('The push shares its line with `git fetch') || `a shared-line refusal naming the fetch; got ${JSON.stringify(d.reason)}`;
  let n = 0;
  const id = () => `GO${String(++n).padStart(2, '0')}`;
  // The push alone is allowed at every level (guard: the cases below fail on the fetch, not on the scan).
  for (const lv of ['strict', 'balanced', 'broad']) guardCase(id(), { command: 'git push origin main', policy: LV[lv], policyName: lv }, 'allow');
  // Allowed at balanced and broad, refused (rule 20, shared line) at strict.
  const PASSING = [
    'git fetch && git push',
    'git fetch origin main && git push',
    'git fetch --prune origin && git push origin main',
    'git fetch --all --tags && git push',
    'git fetch origin; git push origin main',
    'git push origin main && git fetch origin', // order on the line is not read
    'git fetch -p origin && git push',
    'git fetch --depth=1 origin main && git push',
    'git fetch --no-tags -q origin && git push',
    'git fetch --dry-run origin && git push',
    'git fetch origin 2>&1 && git push', // an fd redirect writes no file
    'git fetch origin\ngit push origin main',
  ];
  for (const command of PASSING) {
    guardCase(id(), { command, policy: LV.strict, policyName: 'strict' }, 20, isShared); // guard: strict refuses as today
    guardCase(id(), { command, policy: LV.balanced, policyName: 'balanced' }, 'allow');
    guardCase(id(), { command, policy: LV.broad, policyName: 'broad' }, 'allow');
  }
  // The same company read as PowerShell.
  guardCase(id(), { command: 'git fetch origin; git push origin main', tool: 'PowerShell', policy: LV.strict, policyName: 'strict' }, 20, isShared);
  guardCase(id(), { command: 'git fetch origin; git push origin main', tool: 'PowerShell', policy: LV.balanced, policyName: 'balanced' }, 'allow');
  guardCase(id(), { command: 'git fetch origin; git push origin main', tool: 'PowerShell', policy: LV.broad, policyName: 'broad' }, 'allow');
  // Fetch is read-only company only for the fetch: any other company on the line keeps the refusal (2(c) is P10).
  const OTHER_COMPANY = [
    'git fetch origin && git add . && git push',
    'git fetch origin && git push && git commit -m x',
    'git fetch origin && git pull && git push',
    'git fetch origin && git fetch origin a:b && git push', // one passing fetch does not cover a refused one
  ];
  for (const command of OTHER_COMPANY) {
    for (const lv of ['strict', 'balanced', 'broad']) guardCase(id(), { command, policy: LV[lv], policyName: lv }, 20, isSharedAny);
  }
  // Refused at every level: an argument holding ":", a fetch option that runs a program or writes a
  // ref (any abbreviation, "=value" or separate value), or a fetch that fails the list's own tests.
  // All refused today by the subcommand test, so these are guards against the build opening too much.
  const ALWAYS = [
    'git fetch origin a:b && git push',
    'git fetch origin +a:b && git push',
    'git fetch https://example.com/x.git && git push',
    'git fetch https://example.com/x.git main && git push',
    'git fetch origin refs/heads/*:refs/remotes/o/* && git push',
    'git fetch --update-head-ok origin && git push',
    'git fetch --upd origin && git push',
    'git fetch -u origin && git push',
    'git fetch --refmap= origin main && git push',
    'git fetch --refmap=x origin main && git push',
    'git fetch --refm x origin main && git push',
    'git fetch --upload-pack=x origin && git push',
    'git fetch --upload-pack x origin && git push',
    'git fetch --upload origin && git push',
    'git fetch --recurse-submodules origin && git push',
    'git fetch --recurse-submodules=yes origin && git push',
    'git fetch --recurse origin && git push',
    'git fetch origin > out.txt && git push',
    'git fetch origin | sh && git push',
    'git fetch $R && git push',
    'git -c core.sshCommand=x fetch origin && git push',
    'git --config-env=core.sshCommand=E fetch origin && git push',
    'GIT_SSH_COMMAND=x git fetch origin && git push',
    'GIT_DIR=x git fetch origin && git push',
    'export GIT_SSH_COMMAND=x; git fetch origin && git push',
    // Any argument holding ":" (the contract's test is on the argument, not on its meaning).
    'git fetch origin main: && git push',
    'git fetch origin refs/tags/*:refs/tags/* && git push',
    'git fetch --filter=tree:0 origin && git push',
    'git fetch git@example.com:x/y.git && git push',
    'git fetch ssh://example.com/x.git && git push',
    'git fetch ext::sh && git push',
    // More abbreviations and bundled forms of the refused options.
    'git fetch --update origin && git push',
    'git fetch --update-head origin && git push',
    'git fetch --up origin && git push',
    'git fetch --upload-p=x origin && git push',
    'git fetch --recurse-s origin && git push',
    'git fetch --recurse-submodules=on-demand origin && git push',
    'git fetch origin && git fetch -u origin && git push', // each fetch on the line is judged
  ];
  for (const lv of ['strict', 'balanced', 'broad']) {
    for (const command of ALWAYS) guardCase(id(), { command, policy: LV[lv], policyName: lv }, 20);
  }
  // The log and --explain. A guard run with its own log file; the policy is the balanced level.
  const logDirO = path.join(scratch, 'fetch-log');
  fs.mkdirSync(logDirO, { recursive: true });
  const runLogged = (command, level, file, tool) => {
    const input = { hook_event_name: 'PreToolUse', tool_name: tool || 'Bash', cwd: repoMain, tool_input: { command }, session_id: 'sess-go', tool_use_id: 'toolu_go' };
    return run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: LV[level], HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: file }));
  };
  const readLines = (f) => { try { return fs.readFileSync(f, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)); } catch (_) { return []; } };
  const goCase = (name, label, check) => { if (selected(name)) { const p = check(); report(name, label, p === true, p); } };
  const logCaseId = () => `GO${String(++n).padStart(2, '0')}`;
  for (const lv of ['balanced', 'broad']) {
    const name = logCaseId();
    goCase(name, `${lv}: an allowed fetch-and-push line writes exactly one log line, outcome passed, test fetch-readonly, rule 20`, () => {
      const f = path.join(logDirO, `pass-${lv}.jsonl`);
      fs.rmSync(f, { force: true });
      const r = runLogged('git fetch origin && git push origin main', lv, f);
      const l = readLines(f);
      return (r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'fetch-readonly' && l[0].rule === 20 &&
        l[0].caller === 'main' && l[0].dialect === 'bash' && ['fetch', 'push'].includes(l[0].sub) && /^[0-9a-f]{16}$/.test(l[0].hash) &&
        l[0].session === 'sess-go' && l[0].toolUseId === 'toolu_go') || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
    });
  }
  goCase(logCaseId(), 'PowerShell: an allowed fetch-and-push line writes one pass line with dialect powershell', () => {
    const f = path.join(logDirO, 'pass-ps.jsonl');
    fs.rmSync(f, { force: true });
    const r = runLogged('git fetch origin; git push origin main', 'balanced', f, 'PowerShell');
    const l = readLines(f);
    return (r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'fetch-readonly' && l[0].dialect === 'powershell') || `exit ${r.code}, log ${JSON.stringify(l)}`;
  });
  // A pass line is for the test that accepted part of a push's company: the test runs only when rule 20 would
  // otherwise refuse, so a fetch with no push on the line writes none.
  for (const command of ['git fetch origin', 'git fetch origin && git status', 'git fetch origin a:b']) {
    goCase(logCaseId(), `${JSON.stringify(command)} (no push) writes no log line at balanced`, () => {
      const f = path.join(logDirO, 'no-push.jsonl');
      fs.rmSync(f, { force: true });
      const r = runLogged(command, 'balanced', f);
      const l = readLines(f);
      return (r.code === 0 && r.stdout === '' && l.length === 0) || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
    });
  }
  // Pass lines belong to the real invocation's final decision. asIfRefusal and heldCommandRefusal run rules on
  // the same ctx for an expansion in command position and for shell text held in an argument; a pass noted
  // from a reading of those would be a spurious line. This allowed line holds both beside one real
  // fetch-and-push and must log exactly one pass line, for that push.
  for (const lv of ['balanced', 'broad']) {
    goCase(logCaseId(), `${lv}: an allowed line with held shell text and a read-only git beside the fetch-and-push writes exactly one pass line`, () => {
      const f = path.join(logDirO, `spurious-${lv}.jsonl`);
      fs.rmSync(f, { force: true });
      const r = runLogged("bash -c 'git log -1'; git status; git fetch origin && git push origin main", lv, f);
      const l = readLines(f);
      return (r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'fetch-readonly') || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
    });
  }
  // A fetch behind an expansion in command position is read as-if by test (d), which never runs rule 20; that
  // reading must not log a pass of its own: the line is either refused (one refused line) or allowed with
  // pass lines only.
  goCase(logCaseId(), 'a fetch behind an expansion ($G fetch) beside a push logs one refused line, or only pass lines (at most one)', () => {
    const f = path.join(logDirO, 'asif-fetch.jsonl');
    fs.rmSync(f, { force: true });
    const r = runLogged('G=git; $G fetch origin && git push origin main', 'balanced', f);
    const l = readLines(f);
    const denied = r.stdout !== '';
    return (r.code === 0 && l.length <= 1 && (denied ? l.length === 1 && l[0].outcome === 'refused' : l.every((e) => e.outcome === 'passed'))) || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
  });
  // An unknown test name given to notePass is the guard's own failure: exit 2, command blocked. This is the
  // end-to-end form through the real call site: a scratch copy of the hooks directory whose PASS_TESTS lacks
  // fetch-readonly, so the fetch test's own notePass call names an unknown test. (The module-export form,
  // calling notePass directly, is the last case of this group.)
  goCase(logCaseId(), 'the fetch test naming a test notePass does not know blocks the line (exit 2, internal error on stderr)', () => {
    // The copy sits at <repo>/.claude/hooks of a scratch repository: the guard compares the pushed repository
    // with the one its own directory is in, and cannot tell them apart outside a repository.
    const top = path.join(scratch, 'fetch-unknown-test');
    const dir = path.join(top, '.claude', 'hooks');
    fs.rmSync(top, { recursive: true, force: true });
    fs.mkdirSync(dir, { recursive: true });
    fs.cpSync(HOOKS, dir, { recursive: true });
    spawnSync('git', ['-C', top, 'init', '-q']);
    const gp = path.join(dir, 'git-guard.js');
    const src = fs.readFileSync(gp, 'utf8');
    const edited = src.replace("new Set(['fetch-readonly', ", 'new Set([');
    if (edited === src) return 'scratch copy: PASS_TESTS no longer starts with fetch-readonly; update this case';
    fs.writeFileSync(gp, edited);
    const input = { hook_event_name: 'PreToolUse', tool_name: 'Bash', cwd: repoMain, tool_input: { command: 'git fetch origin && git push origin main' } };
    const f = path.join(logDirO, 'unknown-test.jsonl');
    fs.rmSync(f, { force: true });
    const r = run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: LV.balanced, HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: f }), dir);
    return (r.code === 2 && r.stdout === '' && r.stderr.startsWith('git-guard: internal error (') && r.stderr.includes('unknown pass test')) || `exit ${r.code}, stdout ${r.stdout}, stderr ${r.stderr}`;
  });
  // --explain on a fetch alone reports no pass.
  goCase(logCaseId(), '--explain on a fetch with no push allows with no passed field', () => {
    const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', 'git fetch origin', '--cwd', repoMain], { encoding: 'utf8', timeout: 30000, input: 'not read',
      env: envWith({ HOOK_POLICY_FILE: LV.balanced, HOME: guardHome, USERPROFILE: guardHome }) });
    let j = null;
    try { j = JSON.parse(r.stdout || ''); } catch (_) { j = null; }
    return (r.status === 0 && j && j.decision === 'allow' && !j.passed) || `exit ${r.status}: ${r.stdout} ${r.stderr}`;
  });
  goCase(logCaseId(), 'a line refused by another rule (a force push) after the fetch writes one refused line and no pass line', () => {
    const f = path.join(logDirO, 'other-rule.jsonl');
    fs.rmSync(f, { force: true });
    const r = runLogged('git fetch origin && git push --force origin main', 'balanced', f);
    const l = readLines(f);
    return (r.code === 0 && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 1) || `exit ${r.code}, log ${JSON.stringify(l)}`;
  });
  goCase(logCaseId(), 'a line the scan refuses after the fetch passed (a remote it cannot ask) writes no pass line', () => {
    const f = path.join(logDirO, 'scan-error.jsonl');
    fs.rmSync(f, { force: true });
    const r = runLogged('git fetch origin && git push nosuch main', 'balanced', f);
    const l = readLines(f);
    return (r.code === 0 && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 20 && l[0].test === 'error' && !l.some((e) => e.outcome === 'passed')) || `exit ${r.code}, log ${JSON.stringify(l)}`;
  });
  goCase(logCaseId(), 'strict: a refused fetch-and-push line writes no pass line', () => {
    const f = path.join(logDirO, 'strict.jsonl');
    fs.rmSync(f, { force: true });
    const r = runLogged('git fetch origin && git push origin main', 'strict', f);
    const l = readLines(f);
    return (r.code === 0 && l.length === 1 && l[0].outcome === 'refused' && l[0].test === 'shared') || `exit ${r.code}, log ${JSON.stringify(l)}`;
  });
  goCase(logCaseId(), '--explain on an allowed fetch-and-push line at balanced reports passed with test fetch-readonly and writes no log line', () => {
    const f = path.join(logDirO, 'explain.jsonl');
    fs.rmSync(f, { force: true });
    const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', 'git fetch origin && git push origin main', '--cwd', repoMain], { encoding: 'utf8', timeout: 30000, input: 'not read',
      env: envWith({ HOOK_POLICY_FILE: LV.balanced, HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: f }) });
    let j = null;
    try { j = JSON.parse(r.stdout || ''); } catch (_) { j = null; }
    const p = j && Array.isArray(j.passed) ? j.passed : [];
    return (r.status === 0 && j && j.decision === 'allow' && p.length === 1 && p[0].test === 'fetch-readonly' && p[0].rule === 20 && !fs.existsSync(f)) || `exit ${r.status}: ${r.stdout} ${r.stderr}`;
  });
  goCase(logCaseId(), '--explain on the same line at strict reports a deny, rule 20, test shared', () => {
    const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', 'git fetch origin && git push origin main', '--cwd', repoMain], { encoding: 'utf8', timeout: 30000, input: 'not read',
      env: envWith({ HOOK_POLICY_FILE: LV.strict, HOME: guardHome, USERPROFILE: guardHome }) });
    let j = null;
    try { j = JSON.parse(r.stdout || ''); } catch (_) { j = null; }
    return (r.status === 0 && j && j.decision === 'deny' && j.rule === 20 && j.test === 'shared' && !j.passed) || `exit ${r.status}: ${r.stdout} ${r.stderr}`;
  });
  // -u bundled or glued with another short option counts as -u: refused at every level (coordinator's
  // decision, P4). Appended here so the numbers above stay put.
  for (const command of ['git fetch -pu origin && git push', 'git fetch -up origin && git push']) {
    for (const lv of ['strict', 'balanced', 'broad']) guardCase(id(), { command, policy: LV[lv], policyName: lv }, 20, isShared);
  }
  // ---- Test 2(b), amended 2026-12-11: the required cases of 0039-outcomes-contract.md section 9 ----
  // The fixture is a clone with remotes origin (the push's target) and other, each fetched once; local branches
  // main (checked out) and side; a tag v1; outgoing commits the scan passes. A config or file variant is applied
  // for its cases and then undone, so no variant leaks into another. The guard only reads the command line and
  // the repository; nothing on a tested line runs.
  // "Refused": refused at every level as a shared line (rule 20, test shared); isSharedAny fails on the scan's own
  // error refusal, so a refusal that is a scan error does not count. "Allowed": allowed at balanced and broad
  // with exactly one fetch-readonly pass line, and refused as a shared line at strict.
  if (!opt.only || opt.only.startsWith('GO') || 'GO'.startsWith(opt.only)) {
    const fxCommit = (dir, msg) => git(dir, 'commit', '-q', '--allow-empty', '-m', msg);
    const mkFix = (name) => {
      const base = path.join(scratch, `go-${name}`);
      const fx = { dir: `${base}-work`, up: `${base}-up.git`, other: `${base}-other.git` };
      fs.mkdirSync(fx.dir, { recursive: true });
      git(scratch, 'init', '-q', '--bare', fx.up);
      git(scratch, 'init', '-q', '--bare', fx.other);
      git(fx.dir, 'init', '-q');
      git(fx.dir, 'checkout', '-q', '-b', 'main');
      fxCommit(fx.dir, 'base');
      git(fx.dir, 'remote', 'add', 'origin', fx.up);
      git(fx.dir, 'remote', 'add', 'other', fx.other);
      git(fx.dir, 'push', '-q', 'origin', 'main');
      git(fx.dir, 'push', '-q', 'other', 'main');
      git(fx.dir, 'fetch', '-q', 'origin');
      git(fx.dir, 'fetch', '-q', 'other');
      git(fx.dir, 'branch', 'side');
      git(fx.dir, 'tag', 'v1');
      fxCommit(fx.dir, 'outgoing on main');
      git(fx.dir, 'checkout', '-q', 'side');
      fxCommit(fx.dir, 'outgoing on side');
      git(fx.dir, 'checkout', '-q', 'main');
      return fx;
    };
    const fix = mkFix('main');
    const sha = (spawnSync('git', ['-C', fix.dir, 'rev-parse', 'main'], { encoding: 'utf8' }).stdout || '').trim();
    const cfgPath = path.join(fix.dir, '.git', 'config');
    const cfg0 = fs.readFileSync(cfgPath, 'utf8');
    const cfg = (...a) => git(fix.dir, 'config', ...a);
    const BASE_REFS = new Set(['refs/heads/main', 'refs/heads/side', 'refs/tags/v1']);
    // Undo a variant: the config text, the older remote files, a policy file, a detached HEAD, extra refs.
    const restoreFix = () => {
      fs.writeFileSync(cfgPath, cfg0);
      for (const d of ['branches', 'remotes']) fs.rmSync(path.join(fix.dir, '.git', d), { recursive: true, force: true });
      fs.rmSync(path.join(fix.dir, '.claude'), { recursive: true, force: true });
      spawnSync('git', ['-C', fix.dir, 'checkout', '-q', 'main'], { encoding: 'utf8' });
      const refs = (spawnSync('git', ['-C', fix.dir, 'for-each-ref', '--format=%(refname)', 'refs/heads', 'refs/tags'], { encoding: 'utf8' }).stdout || '').split('\n').filter(Boolean);
      for (const ref of refs) if (!BASE_REFS.has(ref)) spawnSync('git', ['-C', fix.dir, 'update-ref', '--no-deref', '-d', ref], { encoding: 'utf8' });
    };
    const variant = (setup, body) => { try { setup(); body(); } finally { restoreFix(); } };
    const show = (c) => JSON.stringify(c.split(fwd(scratch)).join('<scratch>'));
    const runIn = (command, policy, cwd, file, tool) => {
      const input = { hook_event_name: 'PreToolUse', tool_name: tool || 'Bash', cwd, tool_input: { command }, session_id: 'sess-go', tool_use_id: 'toolu_go' };
      return run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: policy, GIT_GUARD_MERGED: 'task/T1', HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: file }));
    };
    const ALL = ['strict', 'balanced', 'broad'];
    const refused = (command, tag, o) => {
      const x = o || {};
      for (const lv of ALL) {
        const policy = x.guard ? x.guard[lv] || LV[lv] : LV[lv];
        guardCase(id(), { command, cwd: x.cwd || fix.dir, tool: x.tool, policy, policyName: `${lv}, ${tag}` }, 20, isSharedAny);
      }
    };
    const passOne = (command, o) => {
      const name = id();
      goCase(name, `${show(command)}${o.tool === 'PowerShell' ? ' ps' : ''} (${o.tag}) -> allow, exactly one fetch-readonly pass line`, () => {
        const f = path.join(logDirO, `${name}.jsonl`);
        fs.rmSync(f, { force: true });
        const r = runIn(command, o.policy, o.cwd, f, o.tool);
        const l = readLines(f);
        return (r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'fetch-readonly' && l[0].rule === 20) ||
          `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
      });
    };
    const allowed = (command, tag, o) => {
      const x = o || {};
      const cwd = x.cwd || fix.dir;
      for (const lv of ['balanced', 'broad']) passOne(command, { policy: LV[lv], cwd, tool: x.tool, tag: `${lv}, ${tag}` });
      guardCase(id(), { command, cwd, tool: x.tool, policy: LV.strict, policyName: `strict, ${tag}` }, 20, x.anyRefusal ? undefined : isSharedAny);
    };

    // Part 1, the fetch's own words.
    const P1 = [
      ['git fetch --stdin other <<< main:side && git push origin side', 'part 1, --stdin from a here-string'],
      ['echo main:side | git fetch --stdin other && git push origin side', 'part 1, --stdin from a pipe'],
      ['git fetch --std origin < specs.txt && git push origin main', 'part 1, --std abbreviates --stdin'],
      ['git fetch --stdin origin && git push origin main', 'part 1, --stdin'],
      ['git fetch --stdi origin && git push origin main', 'part 1, --stdi abbreviates --stdin'],
      ['git fetch --set-upstream origin main && git push', 'part 1, --set-upstream'],
      ['git fetch --set-up origin main && git push', 'part 1, --set-up abbreviates --set-upstream'],
      ['git fetch --recurse-submodules-default=yes origin && git push origin main', 'part 1, an option extending --recurse-submodules'],
      ['git fetch -ouser origin && git push origin main', 'part 1, -ouser holds u'],
      ['git fetch -o=u origin && git push origin main', 'part 1, -o=u holds u'],
      ['git fetch $R && git push origin main', 'part 1, an opaque fetch'],
    ];
    for (const [command, tag] of P1) refused(command, tag);
    refused("'main:main' | git fetch --stdin origin; git push origin main", 'part 1, --stdin from a pipe', { tool: 'PowerShell' });

    // Part 2, the fetch's repository.
    variant(() => { cfg('--add', 'remote.other.fetch', '+refs/heads/*:refs/heads/o-*'); git(fix.dir, 'branch', 'o-main'); }, () => {
      const tag = 'part 2, remote.other.fetch writes refs/heads/o-*';
      refused('git fetch other && git push origin o-main', tag);
      refused('git fetch origin && git push origin main', `${tag}; the fetch names the other remote (every remote counts)`);
      refused('git fetch other && git push origin main', tag);
    });
    variant(() => cfg('--replace-all', 'remote.other.fetch', '+refs/*:refs/*'), () => {
      refused('git fetch other && git push origin main', 'part 2, remote.other.fetch is +refs/*:refs/*');
    });
    variant(() => cfg('--add', 'remote.other.fetch', 'refs/heads/main:side'), () => {
      refused('git fetch other && git push origin main', 'part 2, remote.other.fetch has an unqualified destination (main:side reads as refs/heads/side)');
    });
    variant(() => cfg('--add', 'remote.other.fetch', 'refs/heads/main'), () => {
      refused('git fetch other && git push origin main', 'part 2, remote.other.fetch has no ":"');
    });
    variant(() => cfg('--add', 'remote.other.fetch', ''), () => {
      refused('git fetch other && git push origin main', 'part 2, remote.other.fetch is empty');
    });
    variant(() => cfg('--add', 'remote.other.fetch', '+refs/heads/*:refs/heads/*'), () => {
      refused('git fetch other && git push origin main', 'part 2, remote.other.fetch writes refs/heads/*');
    });
    variant(() => {
      fs.mkdirSync(path.join(fix.dir, '.git', 'branches'), { recursive: true });
      fs.writeFileSync(path.join(fix.dir, '.git', 'branches', 'legacy'), `${fwd(fix.other)}\n`);
    }, () => {
      refused('git fetch legacy && git push origin main', 'part 2, a file branches/legacy names the other remote (it writes refs/heads/legacy)');
    });
    variant(() => {
      fs.mkdirSync(path.join(fix.dir, '.git', 'remotes'), { recursive: true });
      fs.writeFileSync(path.join(fix.dir, '.git', 'remotes', 'old'), `URL: ${fwd(fix.other)}\nPull: refs/heads/*:refs/heads/*\n`);
    }, () => {
      refused('git fetch origin && git push origin main', 'part 2, a file in remotes/');
    });
    const norepo = path.join(scratch, 'go-no-repository');
    fs.mkdirSync(norepo, { recursive: true });
    refused(`git -C ${fwd(norepo)} fetch && git push origin main`, 'part 2, the fetch -C directory is no repository');
    const bad = mkFix('bad');
    git(bad.dir, 'config', '--add', 'remote.other.fetch', '+refs/heads/*:refs/heads/o-*');
    git(bad.dir, 'branch', 'o-main');
    refused(`git -C ${fwd(bad.dir)} fetch other && git -C ${fwd(bad.dir)} push origin main`, 'part 2, the other clone holds the bad refspec, fetch and push there');
    refused(`git -C ${fwd(bad.dir)} fetch other && git push origin main`, 'part 2, the fetch repository is read, not the push one');

    // Part 3, the push.
    const P3 = [
      ['git fetch other && git push origin other/main:main', 'part 3, a remote-tracking source'],
      ['git fetch other && git push origin refs/remotes/other/main:refs/heads/main', 'part 3, a full remote-tracking source'],
      ['git fetch other main && git push origin FETCH_HEAD:refs/heads/x', 'part 3, FETCH_HEAD as the source'],
      ['git fetch --tags other && git push --tags origin', 'part 3, --tags'],
      ['git fetch other && git push --follow-tags origin main', 'part 3, --follow-tags'],
      ['git fetch other && git push --follow origin main', 'part 3, --follow abbreviates --follow-tags'],
      ['git fetch origin && git push origin tag v1', 'part 3, the form tag <name>'],
      ['git fetch origin && git push origin refs/tags/v1', 'part 3, a tag by its full name'],
      ['git fetch origin && git push origin v1', 'part 3, a tag by its short name'],
      ['git fetch origin && git push --all origin', 'part 3, --all'],
      ['git fetch origin && git push --branches origin', 'part 3, --branches'],
      ["git fetch origin && git push origin 'refs/heads/*:refs/heads/*'", 'part 3, a refs/heads glob'],
      ["git fetch origin && git push origin 'refs/*:refs/*'", 'part 3, a refs glob'],
      ['git fetch origin && git push origin :', 'part 3, the refspec : (matching)'],
      [`git fetch origin && git push origin ${sha}:refs/heads/x`, 'part 3, a commit id as the source'],
      ['git fetch origin && git push origin main~1:refs/heads/x', 'part 3, main~1 as the source'],
      ['git fetch origin && git push origin nosuch', 'part 3, a name no ref has'],
      ['git fetch origin && git push origin -- -x:main', 'part 3, a source that starts with -'],
    ];
    for (const [command, tag] of P3) refused(command, tag);
    variant(() => { cfg('branch.main.remote', 'origin'); cfg('branch.main.merge', 'refs/heads/main'); }, () => {
      refused("git fetch origin && git push origin 'main@{upstream}:main'", 'part 3, main@{upstream} as the source');
    });
    variant(() => git(fix.dir, 'symbolic-ref', 'refs/heads/alias', 'refs/remotes/other/main'), () => {
      refused('git fetch other && git push origin alias:main', 'part 3, a local branch that is a symbolic ref to a remote-tracking ref');
    });
    variant(() => { git(fix.dir, 'tag', 'both'); git(fix.dir, 'branch', 'both'); }, () => {
      refused('git fetch origin && git push origin both', 'part 3, a tag and a branch both named both');
    });
    variant(() => cfg('push.default', 'matching'), () => refused('git fetch origin && git push', 'part 3, push.default matching'));
    variant(() => cfg('push.default', 'nothing'), () => refused('git fetch origin && git push', 'part 3, push.default nothing'));
    variant(() => { cfg('push.default', 'simple'); cfg('--add', 'push.default', 'matching'); }, () => {
      refused('git fetch origin && git push', 'part 3, push.default set twice, simple then matching (the last wins)');
    });
    variant(() => cfg('remote.origin.push', 'refs/heads/main:refs/heads/main'), () => {
      refused('git fetch origin && git push', 'part 3, remote.origin.push set');
    });
    variant(() => cfg('remote.origin.mirror', 'true'), () => refused('git fetch origin && git push', 'part 3, remote.origin.mirror true'));
    variant(() => cfg('push.followTags', 'true'), () => refused('git fetch origin && git push origin main', 'part 3, push.followTags true'));

    // The level (review 1-4): the pushed repository's own policy file decides, not the guard's.
    const polFile = path.join(fix.dir, '.claude', 'hooks', 'policy.json');
    const putPolicy = (content) => () => {
      fs.mkdirSync(path.dirname(polFile), { recursive: true });
      if (content === null) fs.mkdirSync(polFile);
      else fs.writeFileSync(polFile, content);
    };
    const lvFile = (level) => `${JSON.stringify({ git: { refusals: level } }, null, 2)}\n`;
    const LINE = 'git fetch origin && git push origin main';
    variant(putPolicy(lvFile('strict')), () => {
      for (const g of ['balanced', 'broad']) {
        guardCase(id(), { command: LINE, cwd: fix.dir, policy: LV[g], policyName: `guard ${g}, level: the pushed repository strict` }, 20, isSharedAny);
      }
    });
    variant(putPolicy(lvFile('balanced')), () => {
      passOne(LINE, { policy: LV.strict, cwd: fix.dir, tag: 'guard strict, level: the pushed repository balanced' });
    });
    variant(putPolicy(lvFile('broad')), () => {
      passOne(LINE, { policy: LV.strict, cwd: fix.dir, tag: 'guard strict, level: the pushed repository broad' });
    });
    for (const [what, content] of [['git.refusals an unknown value', lvFile('lenient')], ['policy.json unparseable', '{ "git": { "refusals": '], ['policy.json a directory', null]]) {
      variant(putPolicy(content), () => {
        for (const g of ALL) {
          guardCase(id(), { command: LINE, cwd: fix.dir, policy: LV[g], policyName: `guard ${g}, level unreadable: ${what}` }, 20, isSharedAny);
        }
      });
    }

    // Allowed.
    allowed('git fetch origin && git push origin main', 'part 3, the plain line');
    allowed('git fetch origin && git push', 'push.default unset');
    for (const v of ['simple', 'current']) {
      variant(() => cfg('push.default', v), () => allowed('git fetch origin && git push', `push.default ${v}`));
    }
    variant(() => { cfg('push.default', 'upstream'); cfg('branch.main.remote', 'origin'); cfg('branch.main.merge', 'refs/heads/main'); },
      () => allowed('git fetch origin && git push', 'push.default upstream'));
    variant(() => cfg('remote.origin.mirror', 'false'), () => allowed('git fetch origin && git push', 'remote.origin.mirror false'));
    for (const src of ['HEAD', 'HEAD:refs/heads/x', 'main:main', 'refs/heads/main:refs/heads/main']) allowed(`git fetch origin && git push origin ${src}`, `source ${src}`);
    allowed('git fetch origin main && git push origin side', 'a local branch that is not checked out');
    variant(() => git(fix.dir, 'checkout', '-q', '--detach'), () => {
      allowed('git fetch origin && git push origin HEAD:refs/heads/x', 'detached HEAD');
    });
    allowed('git fetch --all --prune --tags && git push origin main', 'a fetch of everything, pruning, with tags');
    allowed('git fetch -o user origin && git push origin main', '-o user is a server option, a separate word');
    variant(() => cfg('--replace-all', 'remote.origin.fetch', '+refs/heads/main:refs/remotes/origin/main'), () => {
      allowed('git fetch origin && git push origin main', 'remote.origin.fetch maps one branch to refs/remotes');
    });
    for (const extra of ['+refs/tags/*:refs/tags/*', '+refs/pull/*/head:refs/remotes/origin/pr/*', '^refs/heads/tmp/*']) {
      variant(() => cfg('--add', 'remote.origin.fetch', extra), () => allowed('git fetch origin && git push origin main', `remote.origin.fetch also holds ${extra}`));
    }
    variant(() => { cfg('--unset-all', 'remote.origin.fetch'); cfg('--unset-all', 'remote.other.fetch'); }, () => {
      allowed('git fetch origin && git push origin main', 'every remote.*.fetch unset (the config read finds no key)');
    });
    variant(() => {
      fs.mkdirSync(path.join(fix.dir, '.git', 'branches'), { recursive: true });
      fs.mkdirSync(path.join(fix.dir, '.git', 'remotes'), { recursive: true });
    }, () => allowed('git fetch origin && git push origin main', 'empty branches/ and remotes/ directories'));

    // The advice and the log.
    goCase(id(), 'balanced: git fetch origin && git add . && git push origin main refuses naming git add ., its log line has sub add', () => {
      const f = path.join(logDirO, 'advice-add.jsonl');
      fs.rmSync(f, { force: true });
      const r = runIn('git fetch origin && git add . && git push origin main', LV.balanced, fix.dir, f);
      const d = parseDecision(r.stdout);
      const l = readLines(f);
      return (d && d.decision === 'deny' && d.reason.includes('The push shares its line with `git add .`') && !d.reason.includes('shares its line with `git fetch') &&
        l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 20 && l[0].test === 'shared' && l[0].sub === 'add') ||
        `reason ${d && d.reason}, log ${JSON.stringify(l)}`;
    });
    for (const command of ["bash -c 'git fetch origin && git push origin main'", "git fetch origin && bash -c 'git push origin main'"]) {
      for (const lv of ['balanced', 'broad']) passOne(command, { policy: LV[lv], cwd: fix.dir, tag: `${lv}, a held push is read in both dialects and logs one line` });
    }
  }

  // ---- ADR 0039 P5: test 2(d), discarding commands over work at stake (rules 5 to 9, 16, 17), and test 2(e),
  // config reads (rule 19); 0039-outcomes-contract.md sections 1, 2(d), 2(e), 7, 8, 9 (as amended before P5). Cases GO500 and up. ----
  // Strict refuses as today, never writes a pass line and its refused lines carry no `test` and no `why`.
  // Balanced and broad allow a line the test accepts, with exactly one pass line, and refuse the rest by the
  // command's own rule; a refused line of rules 5 to 9, 16 and 17 there carries `test` and `why` (words, line,
  // state, probe), except rule 9 under a git.branchDelete list, where the test is not asked. Pass-line test names
  // (section 7): clean-tree for rules 5, 6, 7, 8, 16 and 17, reachable for rule 9, config-read for rule 19; `sub`
  // is the command's subcommand. A test that inspects the tree runs against a real fixture repository in the
  // state it names, built fresh for the group. A case that holds before the build (every refusal, and strict) is
  // a guard; the allowed cases, the pass-line cases and the `test`/`why` assertions on refused lines fail until
  // the build. Refusals include the lines where the check could see one state and the command act on another:
  // a directory the guard does not follow, repository or config set on the line, another command on the line,
  // a probe that fails, a name that means two things, and a state the status does not print.
  if (!opt.only || opt.only.startsWith('GO') || 'GO'.startsWith(opt.only)) {
    const LVL = ['balanced', 'broad'];
    const ALL3 = ['strict', 'balanced', 'broad'];
    const logDirD = path.join(scratch, 'discard-log');
    fs.mkdirSync(logDirD, { recursive: true });
    let nd = 499;
    const idd = () => `GO${++nd}`;
    const showD = (c) => JSON.stringify(c.split(fwd(scratch)).join('<scratch>'));
    const gm = (dir, ...a) => {
      const r = spawnSync('git', ['-C', dir, '-c', 'user.name=hooks-test', '-c', 'user.email=hooks-test@example.invalid', '-c', 'commit.gpgsign=false', ...a], { encoding: 'utf8' });
      if (r.status !== 0) { process.stderr.write(`test-hooks: git ${a.join(' ')} failed: ${r.stderr}\n`); process.exit(2); }
      return (r.stdout || '').trim();
    };
    const putF = (fx, rel, text) => {
      const f = path.join(fx.dir, ...rel.split('/'));
      fs.mkdirSync(path.dirname(f), { recursive: true });
      fs.writeFileSync(f, text);
    };
    const d = (fx) => fwd(fx.dir);
    const runD = (command, policy, cwd, file, tool) => {
      const input = { hook_event_name: 'PreToolUse', tool_name: tool || 'Bash', cwd, tool_input: { command }, session_id: 'sess-go', tool_use_id: 'toolu_go' };
      return run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: policy, GIT_GUARD_MERGED: 'task/T1', HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: file }));
    };
    // A fixture: a repository with two commits on main (tracked.txt, sub/inner.txt, more.txt, .gitignore holding
    // *.log), pushed to origin and fetched. No variant is undone: each state gets its own repository.
    let fxN = 0;
    const mkD = (name) => {
      const base = path.join(scratch, `gd-${++fxN}-${name}`);
      const fx = { dir: `${base}-work`, up: `${base}-up.git`, base };
      fs.mkdirSync(fx.dir, { recursive: true });
      gm(scratch, 'init', '-q', '--bare', fx.up);
      gm(fx.dir, 'init', '-q');
      gm(fx.dir, 'config', 'core.autocrlf', 'false');
      gm(fx.dir, 'checkout', '-q', '-b', 'main');
      putF(fx, 'tracked.txt', 'base\n');
      putF(fx, 'sub/inner.txt', 'inner\n');
      putF(fx, '.gitignore', '*.log\n');
      gm(fx.dir, 'add', '-A');
      gm(fx.dir, 'commit', '-q', '-m', 'one');
      putF(fx, 'more.txt', 'more\n');
      gm(fx.dir, 'add', '-A');
      gm(fx.dir, 'commit', '-q', '-m', 'two');
      gm(fx.dir, 'remote', 'add', 'origin', fx.up);
      gm(fx.dir, 'push', '-q', 'origin', 'main');
      gm(fx.dir, 'fetch', '-q', 'origin');
      return fx;
    };
    // A branch with a commit of its own (a file named after it), cut from main; main stays checked out.
    const mkBranch = (fx, name) => {
      gm(fx.dir, 'checkout', '-q', '-b', name, 'main');
      putF(fx, `${name.replace(/\//g, '-')}.txt`, `${name}\n`);
      gm(fx.dir, 'add', '-A');
      gm(fx.dir, 'commit', '-q', '-m', `commit on ${name}`);
      gm(fx.dir, 'checkout', '-q', 'main');
    };
    // A committed index entry of mode 160000 and an empty directory for it (a submodule that is not cloned).
    const addGitlink = (dir) => {
      gm(dir, 'update-index', '--add', '--cacheinfo', `160000,${gm(dir, 'rev-parse', 'HEAD')},subm`);
      fs.mkdirSync(path.join(dir, 'subm'), { recursive: true });
      gm(dir, 'commit', '-q', '-m', 'gitlink');
    };
    const bdPolicy = (lv) => scratchPolicy(`discard-bd-${lv}`, Object.assign({}, HATCHERY_POLICY,
      { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: lv, branchDelete: { branches: ['task/*'], requireMergedPr: true } }) }));
    const BD = { strict: bdPolicy('strict'), balanced: bdPolicy('balanced'), broad: bdPolicy('broad') };
    const TESTOF = { 9: 'reachable', 19: 'config-read' };
    // Allowed at balanced and broad with exactly one pass line.
    const dPass = (command, rule, test, sub, o) => {
      const name = idd();
      goCase(name, `${showD(command)}${o.tool === 'PowerShell' ? ' ps' : ''} (${o.tag}) -> allow, exactly one ${test} pass line (rule ${rule}, sub ${sub})`, () => {
        const f = path.join(logDirD, `${name}.jsonl`);
        fs.rmSync(f, { force: true });
        const r = runD(command, o.policy, o.cwd, f, o.tool);
        const l = readLines(f);
        return (r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === test && l[0].rule === rule && l[0].sub === sub &&
          l[0].caller === 'main' && l[0].dialect === (o.tool === 'PowerShell' ? 'powershell' : 'bash') && /^[0-9a-f]{16}$/.test(l[0].hash)) ||
          `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
      });
    };
    // A: allowed at balanced and broad with one pass line, refused (the rule's own) at strict.
    const A = (fx, command, rule, sub, tag, o) => {
      const x = o || {};
      const cwd = x.cwd || fx.dir;
      const pol = x.pol || LV;
      for (const lv of LVL) dPass(command, rule, TESTOF[rule] || 'clean-tree', sub, { policy: pol[lv], cwd, tool: x.tool, tag: `${lv}, ${tag}` });
      guardCase(idd(), { command, cwd, tool: x.tool, policy: pol.strict, policyName: `strict, ${tag}` }, rule);
    };
    // R: refused with the command's own rule (rule 19 for a config line) at balanced and broad, or at o.levels.
    const R = (fx, command, rule, tag, o) => {
      const x = o || {};
      const cwd = x.cwd || fx.dir;
      const pol = x.pol || LV;
      for (const lv of x.levels || LVL) guardCase(idd(), { command, cwd, tool: x.tool, policy: pol[lv], policyName: `${lv}, ${tag}` }, rule);
    };
    // One log case: runs the line at a level against its own log file; check gets { r, l } (the lines).
    const logCase = (label, command, lv, cwd, check, tool, pol) => {
      const name = idd();
      goCase(name, label, () => {
        const f = path.join(logDirD, `${name}.jsonl`);
        fs.rmSync(f, { force: true });
        const r = runD(command, (pol || LV)[lv], cwd, f, tool);
        const l = readLines(f);
        return check({ r, l }) === true || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
      });
    };
    // A refused line at balanced and broad: one refused line of the rule, with test and why (section 7).
    const whyCase = (what, command, cwd, rule, test, why) => {
      for (const lv of LVL) {
        logCase(`${lv}: ${what} writes one refused line, rule ${rule}, test ${test}, why ${why}, and no pass line`, command, lv, cwd,
          ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === rule && l[0].test === test && l[0].why === why);
      }
    };
    const explainD = (label, command, lv, cwd, check) => {
      goCase(idd(), label, () => {
        const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', command, '--cwd', cwd], { encoding: 'utf8', timeout: 30000, input: 'not read',
          env: envWith({ HOOK_POLICY_FILE: LV[lv], HOME: guardHome, USERPROFILE: guardHome }) });
        let j = null;
        try { j = JSON.parse(r.stdout || ''); } catch (_) { j = null; }
        return (r.status === 0 && j && check(j) === true) || `exit ${r.status}: ${r.stdout} ${r.stderr}`;
      });
    };

    // ---- The fixtures: one repository per state; <c> is FC and <m> is FM in the contract ----
    const FC = mkD('clean'); // nothing untracked, nothing ignored
    const FI = mkD('ignored'); putF(FI, 'junk.log', 'x\n');
    const FU = mkD('untracked'); putF(FU, 'new.txt', 'x\n');
    const FUD = mkD('untracked-dir'); putF(FUD, 'newdir/f.txt', 'x\n');
    const FT = mkD('untracked-tmp'); putF(FT, 'a.tmp', 'x\n');
    const FN = mkD('nested');
    fs.mkdirSync(path.join(FN.dir, 'nested'), { recursive: true });
    gm(path.join(FN.dir, 'nested'), 'init', '-q');
    const FM = mkD('modified'); putF(FM, 'tracked.txt', 'changed\n');
    const FMS = mkD('modified-sub'); putF(FMS, 'sub/inner.txt', 'changed\n');
    const FS = mkD('staged'); putF(FS, 'tracked.txt', 'changed\n'); gm(FS.dir, 'add', 'tracked.txt');
    const FA = mkD('added'); putF(FA, 'added.txt', 'x\n'); gm(FA.dir, 'add', 'added.txt');
    const FD = mkD('deleted'); fs.rmSync(path.join(FD.dir, 'tracked.txt'));
    const FR = mkD('removed'); gm(FR.dir, 'rm', '-q', 'tracked.txt');
    // States the status does not print: an edited file marked assume-unchanged or skip-worktree, a committed gitlink.
    const FAU = mkD('assume-unchanged'); gm(FAU.dir, 'update-index', '--assume-unchanged', 'tracked.txt'); putF(FAU, 'tracked.txt', 'changed\n');
    const FSW = mkD('skip-worktree'); gm(FSW.dir, 'update-index', '--skip-worktree', 'sub/inner.txt'); putF(FSW, 'sub/inner.txt', 'changed\n');
    const FSM = mkD('gitlink'); addGitlink(FSM.dir); gm(FSM.dir, 'push', '-q', 'origin', 'main'); gm(FSM.dir, 'fetch', '-q', 'origin');
    const FX = mkD('corrupt-index'); fs.writeFileSync(path.join(FX.dir, '.git', 'index'), 'garbage\n');
    const FK = mkD('stash'); putF(FK, 'tracked.txt', 'changed\n'); gm(FK.dir, 'stash', 'push', '-q');
    // One commit on main that is not pushed: nothing, a second branch, a tag, or only the stash holds it.
    const unpushed = (name, hold) => {
      const fx = mkD(name);
      putF(fx, 'u.txt', 'u\n'); gm(fx.dir, 'add', '-A'); gm(fx.dir, 'commit', '-q', '-m', 'unpushed');
      if (hold === 'branch') gm(fx.dir, 'branch', 'keep');
      if (hold === 'tag') gm(fx.dir, 'tag', 'keeptag');
      if (hold === 'stash') { putF(fx, 'tracked.txt', 'changed\n'); gm(fx.dir, 'stash', 'push', '-q'); }
      return fx;
    };
    const FP1 = unpushed('unpushed', null);
    const FP2 = unpushed('unpushed-branch', 'branch');
    const FP3 = unpushed('unpushed-tag', 'tag');
    const FP4 = unpushed('unpushed-stash', 'stash');
    const FPD = mkD('detached'); gm(FPD.dir, 'checkout', '-q', '--detach'); putF(FPD, 'd.txt', 'd\n'); gm(FPD.dir, 'add', '-A'); gm(FPD.dir, 'commit', '-q', '-m', 'detached');
    const FSA = mkD('symref-head'); mkBranch(FSA, 'sx'); gm(FSA.dir, 'symbolic-ref', 'refs/heads/al', 'refs/heads/sx'); gm(FSA.dir, 'checkout', '-q', 'sx'); fs.writeFileSync(path.join(FSA.dir, '.git', 'HEAD'), 'ref: refs/heads/al\n'); // git symbolic-ref would store the resolved branch
    const norepo = path.join(scratch, 'go-no-repository-d');
    fs.mkdirSync(norepo, { recursive: true });
    const NR = { dir: norepo };

    // ================= Rules 5, 7, 8, 16: reset, whole-tree checkout and restore, forced checkout and switch =================
    for (const c of ['git reset --hard', 'git reset --hard HEAD', 'git reset --merge', 'git reset --ha', 'git reset --hard --quiet',
      'git reset --hard HEAD~1', 'git reset --hard main', 'git reset --hard origin/main']) A(FC, c, 5, 'reset', 'clean tree (origin/main holds HEAD)');
    for (const c of ['git checkout -- .', 'git checkout .', 'git checkout -- :/', 'git checkout HEAD -- .', 'git checkout main -- .', 'git checkout -- sub/..']) {
      A(FC, c, 7, 'checkout', 'whole-tree checkout on a clean tree');
    }
    for (const c of ['git restore .', 'git restore -- .', 'git restore --worktree .', 'git restore --staged --worktree .', 'git restore --source=HEAD~1 .', 'git restore -S -W .']) {
      A(FC, c, 8, 'restore', 'whole-tree restore on a clean tree');
    }
    for (const [c, sub] of [['git checkout -f', 'checkout'], ['git checkout -f main', 'checkout'], ['git checkout --force main', 'checkout'], ['git checkout --forc main', 'checkout'],
      ['git switch -f main', 'switch'], ['git switch --force main', 'switch'], ['git switch --discard-changes main', 'switch'], ['git checkout -f -b newb', 'checkout']]) {
      A(FC, c, 16, sub, 'forced checkout or switch on a clean tree');
    }
    A(FI, 'git reset --hard', 5, 'reset', 'an ignored file only');
    // The unpushed commit: held by nothing, a branch, a tag.
    A(FP1, 'git reset --hard', 5, 'reset', 'one unpushed commit, the words are only the mode');
    A(FP1, 'git reset --hard HEAD', 5, 'reset', 'one unpushed commit, the words are the mode and HEAD');
    A(FP2, 'git reset --hard HEAD~1', 5, 'reset', 'one unpushed commit that a second branch holds');
    A(FP3, 'git reset --hard HEAD~1', 5, 'reset', 'one unpushed commit that a tag holds');
    // Another directory, another dialect.
    A(FC, `cd ${d(FC)}/sub && git reset --hard`, 5, 'reset', 'cd into a subdirectory of a clean tree', { cwd: FM.dir });
    A(FC, `git -C ${d(FC)} reset --hard`, 5, 'reset', 'run in a dirty directory, -C a clean repository', { cwd: FM.dir });
    A(FC, `cd ${d(FC)} && git reset --hard`, 5, 'reset', 'run in a dirty directory, cd to a clean one', { cwd: FM.dir });
    A(FC, 'cd ./sub && git reset --hard', 5, 'reset', 'cd ./sub');
    A(FC, 'git -C sub reset --hard', 5, 'reset', '-C sub');
    A(FC, 'git reset --hard', 5, 'reset', 'PowerShell', { tool: 'PowerShell' });
    A(FC, `Set-Location ${d(FC)}; git reset --hard`, 5, 'reset', 'PowerShell Set-Location to a drive path, from a dirty tree', { cwd: FM.dir, tool: 'PowerShell' });
    A(FC, 'git status; git log -1 && git reset --hard', 5, 'reset', 'read-only git beside it');
    A(FC, 'git reset --hard 2>&1', 5, 'reset', 'a stderr redirect');
    A(FC, 'git reset --hard > /dev/null', 5, 'reset', 'output to the null device');
    A(FC, 'git checkout -f -- .', 7, 'checkout', 'rules 7 and 16 both accept: one line, the first rule');
    dPass('git reset --hard', 5, 'clean-tree', 'reset', { policy: POLICIES.hatchery, cwd: FC.dir, tag: 'no git.refusals key reads as balanced' });

    // Refused, the state: an edit, a stage, an untracked file or directory (the contract: no untracked file is discarded),
    // and what the status does not print (assume-unchanged, skip-worktree, a committed gitlink).
    const TREE = [['git reset --hard', 5], ['git checkout -- .', 7], ['git restore .', 8], ['git checkout -f main', 16]];
    const BAD_STATES = [[FM, 'an edited tracked file'], [FS, 'a staged change'], [FA, 'a staged new file'], [FD, 'a deleted tracked file'], [FR, 'a staged removal'],
      [FU, 'one untracked file'], [FUD, 'one untracked directory'], [FAU, 'an edited assume-unchanged file'], [FSW, 'a skip-worktree file'], [FSM, 'a committed mode-160000 entry']];
    for (const [fx, what] of BAD_STATES) {
      for (const [c, rule] of TREE) R(fx, c, rule, what, { levels: fx === FM && c === 'git reset --hard' ? ALL3 : LVL });
    }
    for (const c of ['git reset --hard HEAD~1', 'git reset --merge', 'git reset --ha', 'git reset --hard --quiet']) R(FM, c, 5, 'an edited tracked file');
    for (const c of ['git restore --staged --worktree .', 'git restore --source=HEAD~1 .', 'git checkout HEAD -- .']) R(FM, c, c.startsWith('git restore') ? 8 : 7, 'an edited tracked file');
    for (const [c, rule] of [['git checkout --force main', 16], ['git switch -f main', 16], ['git switch --discard-changes main', 16]]) R(FM, c, rule, 'an edited tracked file');
    R(FM, 'git reset --hard', 5, 'PowerShell, an edited tracked file', { tool: 'PowerShell' });
    R(FMS, `cd ${d(FMS)}/sub && git reset --hard`, 5, 'cd into the subdirectory that holds the change');
    // The commits: only a branch, a remote-tracking ref or a tag hold one (the stash and a symbolic ref do not).
    for (const c of ['git reset --hard HEAD~1', 'git reset --hard origin/main', 'git reset --hard @']) R(FP1, c, 5, 'an unpushed commit no ref holds');
    R(FP4, 'git reset --hard HEAD~1', 5, 'an unpushed commit only refs/stash holds');
    R(FPD, 'git reset --hard main', 5, 'HEAD detached at a commit no ref holds');
    R(FSA, 'git reset --hard HEAD~1', 5, 'HEAD on a symbolic-ref branch (al, to sx)');
    // The probe fails, or there is no repository.
    for (const [c, rule] of [['git reset --hard', 5], ['git clean -fd', 6], ['git checkout .', 7], ['git restore .', 8], ['git checkout -f main', 16]]) {
      R(FX, c, rule, 'the index is corrupt (git status fails)', { levels: c === 'git reset --hard' ? ALL3 : LVL });
    }
    for (const [c, rule] of [['git reset --hard', 5], ['git clean -fd', 6], ['git branch -D x', 9]]) {
      R(NR, c, rule, 'run in a directory that is no repository');
      R(FC, `git -C ${fwd(norepo)} ${c.slice(4)}`, rule, '-C a directory that is no repository');
    }
    // The check runs where the command will: cwd, cd, -C.
    R(FC, `git -C ${d(FM)} reset --hard`, 5, '-C a dirty repository');
    R(FC, `git -C ${d(FM)}/sub reset --hard`, 5, '-C a subdirectory of a dirty repository');
    R(FC, `cd ${d(FM)} && git reset --hard`, 5, 'cd to a dirty tree from a clean one');
    R(FC, `cd ${d(FM)}/sub && git reset --hard`, 5, 'cd to a subdirectory of a dirty tree');
    R(FC, `Set-Location ${d(FM)}; git reset --hard`, 5, 'PowerShell Set-Location to a dirty tree', { tool: 'PowerShell' });
    R(FC, `cd ${d(FM)}; git reset --hard`, 5, 'PowerShell cd to a dirty tree', { tool: 'PowerShell' });
    R(FC, `git -C ${d(FM)} checkout -f main`, 16, '-C a dirty repository');
    R(FC, `cd ${d(FM)} && git restore .`, 8, 'cd to a dirty tree');
    R(FC, `cd ${d(FM)} && git checkout -- .`, 7, 'cd to a dirty tree');
    // Directory changes outside part 3's form, each before git reset --hard (run in <m> unless named).
    const C = d(FC);
    for (const c of [`(cd ${C}); git reset --hard`, `cd ${C} & git reset --hard`, `true || cd ${C}; git reset --hard`, `git status || cd ${C}; git reset --hard`,
      `git status && cd ${C}; git reset --hard`, `{ cd ${C}; } & git reset --hard`, `cd ${C} | git status; git reset --hard`, `pushd ${C}; popd; git reset --hard`,
      `cd ${C} > log.txt && git reset --hard`]) R(FM, c, 5, 'a directory change outside the form: the line runs where the guard did not follow');
    for (const c of ['cd $D && git reset --hard', 'cd - && git reset --hard', 'cd && git reset --hard', `cd ${C} x && git reset --hard`, `cd -P ${C} && git reset --hard`,
      'cd ~/x && git reset --hard', 'cd sub && git reset --hard']) R(FC, c, 5, 'a directory change the guard cannot follow');
    if (process.platform === 'win32') {
      R(FC, 'cd /tmp/x && git reset --hard', 5, 'Windows, Bash: /tmp is a mount the path test cannot read');
      R(FC, 'Set-Location /c/x; git reset --hard', 5, 'Windows, PowerShell: /c/x is read as a path on the current drive', { tool: 'PowerShell' });
      R(FC, 'Set-Location C:x; git reset --hard', 5, 'Windows, PowerShell: C:x is relative to that drive\'s directory', { tool: 'PowerShell' });
    }
    // The invocation's own words: held text, a word before git, repository and config on the line, opaque words.
    for (const c of ["bash -c 'git reset --hard'", "eval 'git reset --hard'", "sh -c 'git clean -fd'", `bash -c 'cd ${d(FM)} && git reset --hard'`,
      'sudo git reset --hard', 'env git reset --hard', 'time git reset --hard', 'FOO=1 git reset --hard', `GIT_DIR=${d(FM)}/.git GIT_WORK_TREE=${d(FM)} git reset --hard`,
      `GIT_INDEX_FILE=${fwd(scratch)}/gd-index git reset --hard`, `GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=core.worktree GIT_CONFIG_VALUE_0=${d(FM)} git reset --hard`,
      `git --git-dir=${d(FM)}/.git --work-tree=${d(FM)} reset --hard`, `git -c core.worktree=${d(FM)} reset --hard`, 'git -c user.name=x reset --hard',
      'git --config-env=user.name=NAME reset --hard', 'git --no-pager reset --hard', 'git -C $D reset --hard', 'git -C ~/x reset --hard', 'git -C ../x reset --hard',
      'git reset --hard > out.txt', 'git reset --hard $X', `export GIT_DIR=${d(FM)}/.git; export GIT_WORK_TREE=${d(FM)}; git reset --hard`]) {
      R(FC, c, c.includes('git clean') ? 6 : 5, 'the invocation\'s own words', { levels: c === "bash -c 'git reset --hard'" ? ALL3 : LVL });
    }
    R(FC, 'powershell -Command "git reset --hard"', 5, 'held in powershell -Command', { tool: 'PowerShell' });
    R(FM, "bash -c 'git reset --hard'", 5, 'held, an edited tracked file');
    R(FC, 'git checkout -f $B', 16, 'an opaque branch: the command\'s own rule, never rule 19');
    R(FC, 'git restore --source=$S .', 8, 'an option value that is an expansion: the command\'s own rule');
    R(FC, `bash -c 'cd ${d(FM)} && git checkout -f main'`, 16, 'cd inside held text');
    R(FC, 'git -c core.autocrlf=false checkout -f main', 16, 'a -c on the line');
    R(FC, `git --git-dir=${d(FM)}/.git --work-tree=${d(FM)} restore .`, 8, '--git-dir and --work-tree name a dirty repository');
    // The line: another command comes between the check and the command, or the line holds more than the one.
    for (const c of ['git apply p.diff && git reset --hard', 'git reset --soft HEAD~1 && git reset --hard', 'git fetch origin && git reset --hard origin/main',
      'echo x >> tracked.txt && git reset --hard', 'sed -i s/base/x/ tracked.txt && git reset --hard', 'git reset --hard && echo done', 'git reset --hard | tail -3',
      'X=1; git reset --hard', 'git config --get user.name && git reset --hard', 'git log -1 $(echo x); git reset --hard', "bash -c 'git log -1'; git reset --hard",
      'git reset --hard; git clean -fd']) R(FC, c, c.includes('clean') && !c.startsWith('git reset --hard;') ? 6 : 5, 'the line: a second command', { levels: c === 'git reset --hard && echo done' ? ALL3 : LVL });
    R(FC, "'x' >> tracked.txt; git reset --hard", 5, 'PowerShell redirect edits a tracked file first', { tool: 'PowerShell' });
    R(FK, 'git stash pop && git reset --hard', 5, 'stash pop restores the changes the reset then discards');
    R(FU, 'git add new.txt && git reset --hard', 5, 'git add makes an untracked file tracked');
    R(FC, 'git reset HEAD~1 && git checkout -- .', 7, 'a mixed reset first leaves unstaged work');
    R(FC, 'git reset HEAD~1 && git restore .', 8, 'a mixed reset first leaves unstaged work');
    R(FC, 'git reset --soft HEAD~1 && git checkout -f main', 16, 'a soft reset first leaves staged work');
    R(FC, 'echo x >> tracked.txt && git checkout -f main', 16, 'a redirect edits a tracked file first');
    // Rule 18 still has its say over a forced checkout that rule 16 passes.
    logCase('balanced: git checkout -f -B main on a clean tree is refused by rule 18, one refused line and no pass line', 'git checkout -f -B main', 'balanced', FC.dir,
      ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 18 && !l.some((e) => e.outcome === 'passed'));
    R(FC, 'git checkout -f -B main', 18, 'rule 18 still refuses a forced reset of the current branch');

    // ================= Rule 6: clean (clean-tree: the dry run, with the same words, lists nothing) =================
    for (const c of ['git clean -fd', 'git clean -f', 'git clean -fdx', 'git clean --force -d', 'git clean -ffdx', 'git clean -fd sub', 'git clean -fdX', 'git clean --for -d']) {
      A(FC, c, 6, 'clean', 'nothing to remove');
    }
    A(FI, 'git clean -fd', 6, 'clean', 'an ignored file only, without -x');
    A(FI, 'git clean -f', 6, 'clean', 'an ignored file only, without -x or -d');
    A(FUD, 'git clean -f', 6, 'clean', 'an untracked directory only, without -d (the dry run lists nothing)');
    A(FU, 'git clean -fd sub', 6, 'clean', 'the pathspec is kept: the untracked file is outside it');
    A(FT, 'git clean -fd -e a.tmp', 6, 'clean', 'the -e pattern is kept: the one untracked file is excluded');
    A(FN, 'git clean -fd', 6, 'clean', 'a nested repository: -fd skips it, the dry run lists nothing');
    A(FC, `git -C ${d(FC)} clean -fd`, 6, 'clean', 'run in a directory with an untracked file, -C a clean repository', { cwd: FU.dir });
    A(FC, 'git clean -fd', 6, 'clean', 'PowerShell', { tool: 'PowerShell' });
    for (const c of ['git clean -fd', 'git clean -f', 'git clean --force', 'git clean -fdx', 'git clean --for -d']) R(FU, c, 6, 'an untracked file', { levels: c === 'git clean -fd' ? ALL3 : LVL });
    R(FU, 'git clean -fd -- new.txt', 6, 'an untracked file named by the pathspec');
    R(FU, 'git clean -fd', 6, 'PowerShell, an untracked file', { tool: 'PowerShell' });
    R(FUD, 'git clean -fd', 6, 'an untracked directory, with -d', { levels: ALL3 });
    R(FT, 'git clean -fd', 6, 'an untracked file that -e a.tmp would have kept');
    R(FI, 'git clean -fdx', 6, 'the dry run lists an ignored file (the contract example)', { levels: ALL3 });
    R(FI, 'git clean -fdX', 6, 'only ignored files, -X');
    R(FI, 'git clean -fX', 6, 'only ignored files, -X without -d');
    // git clean -fd skips a nested repository; -ffd removes it, and only a dry run that keeps both -f lists it.
    for (const c of ['git clean -ffd', 'git clean -f -f -d', 'git clean --force --force -d']) R(FN, c, 6, 'a nested repository removed by two -f', { levels: c === 'git clean -ffd' ? ALL3 : LVL });
    R(FC, `git -C ${d(FU)} clean -fd`, 6, '-C a repository with an untracked file', { cwd: FC.dir });
    R(FC, `cd ${d(FU)} && git clean -fd`, 6, 'cd to a tree with an untracked file');
    R(FC, `bash -c 'cd ${d(FU)} && git clean -fd'`, 6, 'cd inside held text');
    R(FU, "bash -c 'git clean -fd'", 6, 'held in bash -c');
    // The words the dry run is only as good as: -q silences it, -i asks, no -f leaves clean.requireForce unread.
    for (const c of ['git clean -d', 'git clean -x', 'git clean -fdi']) R(FC, c, 6, 'the words are outside the closed list');
    for (const c of ['git clean -fdq', 'git clean -fd --quiet']) R(FU, c, 6, '-q silences the dry run');
    for (const c of ["git clean -fd -e '*.tmp'", "git clean -fd '*.tmp'", 'git clean -fd ~/x', 'git clean -fd $P', 'git clean -fd -e $P']) R(FT, c, 6, 'a glob, a tilde or an expansion in a pattern or pathspec');
    R(FC, 'git rm --cached tracked.txt && git clean -fd', 6, 'git rm --cached makes a tracked file untracked first');
    R(FC, 'echo x > new.txt && git clean -fd', 6, 'a redirect creates an untracked file first');
    R(FC, 'touch new.txt && git clean -fd', 6, 'touch creates an untracked file first');
    R(FC, `GIT_DIR=${d(FU)}/.git GIT_WORK_TREE=${d(FU)} git clean -fd`, 6, 'GIT_DIR and GIT_WORK_TREE name a repository with an untracked file');
    R(FC, 'git -c clean.requireForce=false clean -d', 6, 'a -c on the line');

    // ================= Rule 17: worktree remove --force =================
    const FW = mkD('worktrees');
    const wt = (name) => `${FW.base}-wt-${name}`;
    for (const name of ['clean', 'clean2', 'locked', 'dirty', 'untracked', 'staged', 'assume', 'gitlink']) gm(FW.dir, 'worktree', 'add', '-q', '-b', `wt-${name}`, wt(name));
    const shareA = `${FW.base}-share/a/leaf`;
    const shareB = `${FW.base}-share/b/leaf`;
    gm(FW.dir, 'worktree', 'add', '-q', '-b', 'wt-sa', shareA);
    gm(FW.dir, 'worktree', 'add', '-q', '-b', 'wt-sb', shareB);
    gm(FW.dir, 'worktree', 'add', '-q', '-b', 'wt-inner', path.join(FW.dir, 'inner-wt'));
    gm(FW.dir, 'worktree', 'lock', wt('locked'));
    fs.writeFileSync(path.join(wt('dirty'), 'tracked.txt'), 'changed\n');
    fs.writeFileSync(path.join(wt('untracked'), 'new.txt'), 'x\n');
    fs.writeFileSync(path.join(wt('staged'), 'tracked.txt'), 'changed\n');
    gm(wt('staged'), 'add', 'tracked.txt');
    gm(wt('assume'), 'update-index', '--assume-unchanged', 'tracked.txt');
    fs.writeFileSync(path.join(wt('assume'), 'tracked.txt'), 'changed\n');
    addGitlink(wt('gitlink'));
    const WF = { dir: FW.dir };
    const seg = (name) => path.basename(wt(name));
    A(WF, `git worktree remove --force ${fwd(wt('clean'))}`, 17, 'worktree', 'a clean, unlocked worktree');
    A(WF, `git worktree remove -f ${fwd(wt('clean'))}`, 17, 'worktree', 'a clean, unlocked worktree, -f');
    A(WF, `git worktree remove --for ${fwd(wt('clean'))}`, 17, 'worktree', 'a clean, unlocked worktree, --for abbreviates --force');
    A(WF, `git worktree remove --force ${seg('clean')}`, 17, 'worktree', 'by the last segment of its path alone');
    A(WF, 'git worktree remove --force inner-wt', 17, 'worktree', 'a worktree inside the main work tree, by its relative path');
    A(WF, `git -C ${d(FW)} worktree remove -f ${fwd(wt('clean'))}`, 17, 'worktree', 'run from another directory, -C the repository', { cwd: FC.dir });
    A(WF, `git worktree remove --force ${fwd(wt('clean'))}`, 17, 'worktree', 'PowerShell', { tool: 'PowerShell' });
    for (const [c, tag] of [[`git worktree remove --force ${fwd(wt('locked'))}`, 'a locked worktree (the contract example)'],
      [`git worktree remove -f ${fwd(wt('locked'))}`, 'a locked worktree, -f'], [`git worktree remove -f -f ${fwd(wt('locked'))}`, 'a locked worktree, -f -f'],
      [`git worktree remove -ff ${fwd(wt('locked'))}`, 'a locked worktree, -ff'], [`git worktree remove --force --force ${fwd(wt('locked'))}`, 'a locked worktree, --force --force'],
      [`git worktree remove --force ${fwd(wt('dirty'))}`, 'a worktree with a tracked change'], [`git worktree remove --force ${fwd(wt('untracked'))}`, 'a worktree with an untracked file (its status lists it)'],
      [`git worktree remove --force ${fwd(wt('staged'))}`, 'a worktree with a staged change'], [`git worktree remove --force ${fwd(wt('assume'))}`, 'a worktree with an edited assume-unchanged file'],
      [`git worktree remove --force ${fwd(wt('gitlink'))}`, 'a worktree with an index entry of mode 160000'], [`git worktree remove --force ${fwd(wt('nosuch'))}`, 'a path that is no worktree'],
      [`git worktree remove --force ${fwd(FW.base)}-work/sub`, 'a path inside the main work tree'], [`git worktree remove --force ${fwd(FW.dir)}`, 'the main work tree itself'],
      ['git worktree remove --force leaf', 'a last segment that two worktrees share'],
      [`git worktree remove --force ${fwd(wt('clean2'))}/../${seg('clean')}`, 'a path with a .. segment, to a clean worktree'],
      [`git worktree remove --force ${fwd(wt('clean2'))}/../${seg('locked')}`, 'a path with a .. segment, to the locked worktree'],
      [`git worktree remove --force ../${seg('clean')}`, 'a relative path with a .. segment'],
      [`git worktree remove --force ${fwd(wt('clean'))} ${fwd(wt('clean2'))}`, 'two paths'], [`git worktree remove --force --reason x ${fwd(wt('clean'))}`, '--reason is not among the words'],
      [`bash -c 'git worktree remove --force ${fwd(wt('clean'))}'`, 'held in bash -c'], ['git worktree remove --force $W', 'an opaque worktree: the command\'s own rule'],
      [`git -c core.autocrlf=false worktree remove --force ${fwd(wt('clean'))}`, 'a -c on the line'],
      [`echo x > ${fwd(wt('clean'))}/new.txt && git worktree remove --force ${fwd(wt('clean'))}`, 'a redirect dirties the worktree first']]) {
      R(WF, c, 17, tag, { levels: c === `git worktree remove --force ${fwd(wt('locked'))}` ? ALL3 : LVL });
    }
    R(WF, `git worktree remove --force ${fwd(wt('dirty'))}`, 17, 'PowerShell, a worktree with a tracked change', { tool: 'PowerShell' });
    R(FC, `git -C ${d(FW)} worktree remove --force ${fwd(wt('locked'))}`, 17, '-C names the repository with the locked worktree');
    R(NR, `git -C ${fwd(norepo)} worktree remove --force ${fwd(wt('clean'))}`, 17, '-C a directory that is no repository');
    if (process.platform === 'win32') {
      R(WF, `git worktree remove --force '${wt('locked').toUpperCase()}'`, 17, 'a locked worktree named with backslashes and another case', { tool: 'PowerShell' });
    }
    // Only the worktree is judged: a dirty main checkout does not stop the removal of a clean worktree.
    fs.writeFileSync(path.join(FW.dir, 'tracked.txt'), 'changed\n');
    A(WF, `git worktree remove --force ${fwd(wt('clean'))}`, 17, 'worktree', 'the main checkout is dirty, the worktree is clean');

    // ================= Rule 9: branch -D (reachable: a branch, a remote-tracking ref or a tag, not the branch itself, holds the tip) =================
    const FB = mkD('branches');
    mkBranch(FB, 'x'); // a commit nothing else has
    mkBranch(FB, 'px'); gm(FB.dir, 'push', '-q', 'origin', 'px'); gm(FB.dir, 'fetch', '-q', 'origin'); // origin/px has it
    mkBranch(FB, 'lt'); gm(FB.dir, 'tag', 'lt-tag', 'lt'); // a tag has it
    mkBranch(FB, 'y1'); gm(FB.dir, 'branch', 'y2', 'y1'); // two branches, one commit
    gm(FB.dir, 'branch', 'z', 'main'); // at main's tip
    mkBranch(FB, 'x2'); gm(FB.dir, 'branch', 'x3', 'x2'); // two branches, one commit, only they have it
    mkBranch(FB, 'sx'); gm(FB.dir, 'symbolic-ref', 'refs/heads/al', 'refs/heads/sx'); // al is a symbolic ref to sx
    mkBranch(FB, 'dual'); gm(FB.dir, 'tag', 'dual', 'main'); // a tag and a branch both named dual
    mkBranch(FB, 'feat/p'); gm(FB.dir, 'push', '-q', 'origin', 'feat/p'); gm(FB.dir, 'fetch', '-q', 'origin');
    mkBranch(FB, 'feat/q');
    mkBranch(FB, 'rx'); gm(FB.dir, 'push', '-q', 'origin', 'rx'); gm(FB.dir, 'fetch', '-q', 'origin'); gm(FB.dir, 'branch', '-D', 'rx'); // only origin/rx has it
    mkBranch(FB, 'pr'); gm(FB.dir, 'push', '-q', 'origin', 'pr'); gm(FB.dir, 'fetch', '-q', 'origin'); gm(FB.up, 'branch', '-D', 'pr'); // origin/pr stays until a prune
    mkBranch(FB, 'st'); // a stash made on its tip: refs/stash holds nothing
    gm(FB.dir, 'checkout', '-q', 'st'); putF(FB, 'tracked.txt', 'st\n'); gm(FB.dir, 'stash', 'push', '-q'); gm(FB.dir, 'checkout', '-q', 'main');
    gm(FB.dir, 'branch', 'task/T2', 'main'); // reachable, but a pull request that is not merged
    gm(FB.dir, 'branch', 'task/T1', 'main'); // reachable, and the seam says its pull request is merged
    const FB2 = mkD('branches2'); // the same name x, with a tip origin has
    mkBranch(FB2, 'x'); gm(FB2.dir, 'push', '-q', 'origin', 'x'); gm(FB2.dir, 'fetch', '-q', 'origin');
    for (const [c, tag] of [['git branch -D px', 'origin/px has the tip'], ['git branch -D lt', 'a tag has the tip'], ['git branch -D y1', 'y2 has the same tip'],
      ['git branch -D z', 'main has the tip'], ['git branch -D px lt z', 'every branch has its tip elsewhere'], ['git branch --delete --force px', '--delete --force'],
      ['git branch -d -f px', '-d -f'], ['git branch -D -q px', '-q'], ['git branch -D feat/p', 'a branch with a slash, origin/feat/p has the tip']]) {
      A(FB, c, 9, 'branch', tag);
    }
    A(FB, 'git branch -D px', 9, 'branch', 'PowerShell', { tool: 'PowerShell' });
    A(FB, `git -C ${d(FB2)} branch -D x`, 9, 'branch', 'run where x is unique, -C a repository whose x origin has', { cwd: FB.dir });
    A(FB, `cd ${d(FB2)} && git branch -D x`, 9, 'branch', 'run where x is unique, cd to a repository whose x origin has', { cwd: FB.dir });
    for (const [c, tag] of [['git branch -D x', 'only x has the tip (the contract example)'], ['git branch --delete --force x', '--delete --force'], ['git branch -d -f x', '-d -f'],
      ['git branch -D px x', 'one of two branches is unique'], ['git branch -D y1 y2', 'two branches that are each the other\'s only holder'],
      ['git branch -D x2 x3', 'two branches that are each the other\'s only holder'], ['git branch -D sx', 'a symbolic ref to it (al) is no holder'],
      ['git branch -D al', 'the symbolic ref itself'], ['git branch -D dual', 'a tag of the same name sits at another commit'], ['git branch -D st', 'only refs/stash has the tip'],
      ['git branch -D nosuch', 'no such branch'], ['git branch -D feat/q', 'a branch with a slash, only it has the tip'],
      ['git branch -D -r origin/rx', '-r is not among the words'], ['git branch -D --no-color px', '--no-color is not among the words'],
      ['git branch -D x $B', 'an opaque name: the command\'s own rule'], ["bash -c 'git branch -D px'", 'held in bash -c'],
      ['git branch -D x2; git branch -D x3', 'two commands, each the other\'s only holder'], ['git branch -D y1; git branch -D y2', 'two commands, each the other\'s only holder'],
      ['git fetch --prune origin && git branch -D pr', 'the fetch prunes origin/pr, the only holder'], ['git tag -d lt-tag && git branch -D lt', 'the tag that held the tip is deleted first'],
      ['git -c core.autocrlf=false branch -D px', 'a -c on the line']]) {
      R(FB, c, 9, tag, { levels: c === 'git branch -D x' ? ALL3 : LVL });
    }
    R(FB, 'git branch -D x', 9, 'PowerShell', { tool: 'PowerShell' });
    R(FB, `git -C ${d(FB)} branch -D x`, 9, '-C the same repository', { cwd: FB2.dir });
    R(FB2, `git -C ${d(FB)} branch -D x`, 9, 'run where x has a holder, -C a repository where x is unique');
    R(FB2, `cd ${d(FB)} && git branch -D x`, 9, 'cd to a repository where x is unique');
    R(FB2, `bash -c 'cd ${d(FB)} && git branch -D x'`, 9, 'cd inside held text');
    R(FB2, `git --git-dir=${d(FB)}/.git branch -D x`, 9, '--git-dir names a repository where x is unique');
    R(FB2, `GIT_DIR=${d(FB)}/.git git branch -D x`, 9, 'GIT_DIR names a repository where x is unique');
    R(FB, 'git push origin --delete px', 2, 'rule 2 (a remote branch deletion) is not lifted by a reachable tip', { levels: ALL3 });
    // A git.branchDelete list decides rule 9 alone, as today, at every level: the test is not asked.
    for (const [c, tag] of [['git branch -D px', 'a branch the list does not name'], ['git branch -D task/T2', 'a listed branch whose pull request is not merged']]) {
      R(FB, c, 9, `${tag}: refused by the owner's list`, { pol: BD, levels: ALL3 });
    }
    for (const lv of ALL3) {
      goCase(idd(), `${lv}: with a git.branchDelete list, branch -D task/T1 (its pull request merged) is allowed as today, with no pass line`, () => {
        const f = path.join(logDirD, `bd-${lv}.jsonl`);
        fs.rmSync(f, { force: true });
        const r = runD('git branch -D task/T1', BD[lv], FB.dir, f);
        const l = readLines(f);
        return (r.code === 0 && r.stdout === '' && l.length === 0) || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
      });
    }
    logCase('balanced: with a git.branchDelete list a refused branch -D writes one refused line with no test and no why', 'git branch -D px', 'balanced', FB.dir,
      ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 9 && l[0].test === undefined && l[0].why === undefined, undefined, BD);

    // ================= Rule 19, test 2(e): config reads =================
    const E_OK = ['git config --get branch.$b.remote', 'git config --get $K', 'git config --get "$K"', 'git config --get-all $K', 'git config --get-regexp "$P"',
      'git config --get-urlmatch $K $U', 'git config -l $X', 'git config --global --get $K', 'git config --local --get $K', 'git config --type=bool --get $K',
      'git config --show-origin --get $K', 'git config --get $K $V', 'git config get $K', 'git config get --all $K', 'git config get --regexp "$P"', 'git config list $X'];
    for (const c of E_OK) A(FC, c, 19, 'config', 'a read form git takes as the action, no write form');
    for (const c of ['git config --get $K', 'git config --get $env:K', 'git config --get-all "branch.$b.remote"']) A(FC, c, 19, 'config', 'PowerShell', { tool: 'PowerShell' });
    A(FC, "bash -c 'git config --get $K'", 19, 'config', 'held in bash -c: the test reads words, so text a runner is handed passes (one pass line)');
    const E_BAD = [
      ['git config $K $V', 'no read form (the contract example)'], ['git config --add $K $V', '--add'], ['git config --unset $K', '--unset'], ['git config --unset-all $K', '--unset-all'],
      ['git config --replace-all $K $V', '--replace-all'], ['git config --rename-section $A $B', '--rename-section'], ['git config --remove-section $S', '--remove-section'],
      ['git config --edit $F', '--edit'], ['git config -e $F', '-e'], ['git config set $K $V', 'the set subcommand'], ['git config unset $K', 'the unset subcommand'],
      ['git config rename-section $A $B', 'the rename-section subcommand'], ['git config remove-section $S', 'the remove-section subcommand'], ['git config edit $F', 'the edit subcommand'],
      ['git config --get --add $K $V', 'a read form beside --add'], ['git config --get --unset $K', 'a read form beside --unset'],
      ['git config --get-all --unset-all $K', '--get-all beside --unset-all'], ['git config --list --replace-all $K $V', '--list beside --replace-all'],
      ['git config -l -e $F', '-l beside -e'], ['git config -le $F', '-l and -e in one cluster'], ['git config --get-regexp --remove-section $S', '--get-regexp beside --remove-section'],
      ['git config --get --rename-section $A $B', '--get beside --rename-section'], ['git config --get --edit $F', '--get beside --edit'],
      ['git config get --add $K $V', 'the get subcommand beside --add'], ['git config list --unset $K', 'the list subcommand beside --unset'],
      ['git config $K get', 'get is the value, not the subcommand'], ['git config $K list', 'list is the value, not the subcommand'], ['git config $K $V get', 'get is a later word'],
      ['git config --comment --get $K $V', '--get is the comment, the value of --comment'], ['git config --comm --get $K $V', '--comm abbreviates --comment'],
      ['git config -f --list $K $V', '--list is the file name, the value of -f'],
      ['git config --get --repl $K $V', 'an abbreviation of --replace-all beside --get'], ['git config --get --rename $A $B', 'an abbreviation of --rename-section beside --get'],
      ['git config $X --get k', 'a word before the read form is unseen'], ['git config --file $F --get $K', 'a word before the read form is unseen'], ['git config -- $K --get', '-- stands before the read form'],
      ['git $S --list', 'an opaque subcommand'], ['git $S --get x', 'an opaque subcommand'],
      ['git -c $X config --get a', 'a hidden -c value is not a config argument'], ['git --config-env=$X config --get a', 'a hidden --config-env'],
      ['echo user.name | xargs git config --get', 'xargs appends words the line does not show'],
      ['git -c user.name=x config --get $K', 'the read-only tests: a -c on the line'], ['GIT_DIR=x git config --get $K', 'the read-only tests: GIT_DIR on the line'],
      ['git config --get $K | sh', 'the read is piped into a shell'], ['git config --get $K > out.txt', 'the read is written to a file'],
      ['git config --get $K > .git/hooks/pre-commit', 'the read is written to a hook'],
      ['X=git; $X config --get $K', 'git behind a variable: rule 19\'s command-word test'],
    ];
    for (const [c, tag] of E_BAD) R(FC, c, 19, tag, { levels: c === 'git config $K $V' || c === 'git config --get $K | sh' ? ALL3 : LVL });
    R(FC, 'X=git; $X reset --hard', 19, 'git behind a variable, a discarding command: rule 19\'s command-word test', { levels: ALL3 });
    R(FC, 'git config --get $K && git config $K $V', 19, 'a read, then a write', { levels: ALL3 });
    R(FC, 'git config $K $V', 19, 'PowerShell, no read form', { tool: 'PowerShell' });
    R(FC, 'git config --get --add $K $V', 19, 'PowerShell, a read form beside --add', { tool: 'PowerShell' });
    // Other rules keep their own say over a config read.
    R(FC, 'GIT_CONFIG_GLOBAL=x git config --get $K', 14, 'rule 14 first: GIT_CONFIG_GLOBAL on the line');
    R(FC, 'git -c core.hooksPath=x config --get $K', 14, 'rule 14 first: core.hooksPath on the line');
    R(FC, 'git -c alias.p=x config --get $K', 15, 'rule 15 first: an alias on the line');

    // ================= The log =================
    for (const lv of LVL) {
      logCase(`${lv}: an allowed reset --hard writes exactly one log line, outcome passed, test clean-tree, rule 5, sub reset`, 'git reset --hard', lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'clean-tree' && l[0].rule === 5 && l[0].sub === 'reset' &&
          l[0].session === 'sess-go' && l[0].toolUseId === 'toolu_go');
      logCase(`${lv}: an allowed branch -D writes exactly one log line, test reachable, rule 9, sub branch`, 'git branch -D px', lv, FB.dir,
        ({ r, l }) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'reachable' && l[0].rule === 9 && l[0].sub === 'branch' &&
          l[0].session === 'sess-go' && l[0].toolUseId === 'toolu_go');
      logCase(`${lv}: an allowed config read writes exactly one log line, test config-read, rule 19, sub config`, 'git config --get $K', lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'config-read' && l[0].rule === 19 && l[0].sub === 'config' &&
          l[0].session === 'sess-go' && l[0].toolUseId === 'toolu_go');
      logCase(`${lv}: git status; git log -1 && git reset --hard writes exactly one pass line`, 'git status; git log -1 && git reset --hard', lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'clean-tree');
      logCase(`${lv}: git checkout -f -- . on a clean tree writes exactly one pass line, rule 7`, 'git checkout -f -- .', lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'clean-tree' && l[0].rule === 7);
      logCase(`${lv}: bash -c 'git config --get $K' writes exactly one pass line (one word read in both dialects)`, "bash -c 'git config --get $K'", lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].test === 'config-read');
      logCase(`${lv}: two allowed config reads on one line write one pass line each`, 'git config --get $A; git config --get $B', lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout === '' && l.length === 2 && l.every((e) => e.outcome === 'passed' && e.test === 'config-read' && e.rule === 19));
      logCase(`${lv}: a read and then a write on one line is refused with one refused line and no pass line`, 'git config --get $K && git config $K $V', lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 19 && !l.some((e) => e.outcome === 'passed'));
      logCase(`${lv}: a line refused by another rule (a force push) after a clean reset writes one refused line and no pass line`, 'git reset --hard && git push --force origin main', lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 1 && !l.some((e) => e.outcome === 'passed'));
      logCase(`${lv}: X=git; $X config --get $K writes one refused line, rule 19, and no pass line`, 'X=git; $X config --get $K', lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 19 && !l.some((e) => e.outcome === 'passed'));
      logCase(`${lv}: X=git; $X reset --hard writes one refused line, rule 19, and no pass line`, 'X=git; $X reset --hard', lv, FC.dir,
        ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 19 && !l.some((e) => e.outcome === 'passed'));
    }
    // A refused line of rules 5 to 9, 16, 17 carries test and why at balanced and broad.
    whyCase('reset --hard with an edited tracked file', 'git reset --hard', FM.dir, 5, 'clean-tree', 'state');
    whyCase('reset --hard with an untracked file', 'git reset --hard', FU.dir, 5, 'clean-tree', 'state');
    whyCase('reset --hard held in bash -c', "bash -c 'git reset --hard'", FC.dir, 5, 'clean-tree', 'words');
    whyCase('reset --hard beside echo', 'git reset --hard && echo done', FC.dir, 5, 'clean-tree', 'line');
    whyCase('reset --hard with a corrupt index', 'git reset --hard', FX.dir, 5, 'clean-tree', 'probe');
    whyCase('clean -fd with an untracked file', 'git clean -fd', FU.dir, 6, 'clean-tree', 'state');
    whyCase('clean -fdq', 'git clean -fdq', FU.dir, 6, 'clean-tree', 'words');
    whyCase('worktree remove --force of the locked worktree', `git worktree remove --force ${fwd(wt('locked'))}`, FW.dir, 17, 'clean-tree', 'state');
    whyCase('branch -D x', 'git branch -D x', FB.dir, 9, 'reachable', 'state');
    whyCase('branch -D px with a second branch -D on the line', 'git branch -D px; git branch -D z', FB.dir, 9, 'reachable', 'line');
    logCase('balanced: a refused reset --hard (an edited tracked file) writes one refused line, rule 5, sub reset, and no pass line', 'git reset --hard', 'balanced', FM.dir,
      ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 5 && l[0].sub === 'reset' && !l.some((e) => e.outcome === 'passed'));
    logCase('PowerShell: an allowed reset --hard writes one pass line with dialect powershell', 'git reset --hard', 'balanced', FC.dir,
      ({ r, l }) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].dialect === 'powershell', 'PowerShell');
    // At strict no probe runs: the refused line carries neither test nor why, and there is no pass line.
    for (const [c, cwd, rule] of [['git reset --hard', FC.dir, 5], ['git reset --hard', FM.dir, 5], ['git clean -fd', FU.dir, 6], ['git branch -D px', FB.dir, 9]]) {
      logCase(`strict: ${showD(c)} writes one refused line, rule ${rule}, with no test and no why, and no pass line`, c, 'strict', cwd,
        ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === rule && l[0].test === undefined && l[0].why === undefined);
    }
    logCase('strict: a refused config read with an opaque argument writes one refused line and no pass line', 'git config --get $K', 'strict', FC.dir,
      ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 19);
    // The test runs only when the rule would otherwise refuse: a line the rule never refused writes no log line.
    for (const [c, cwd] of [['git reset --soft HEAD', FC.dir], ['git reset --mixed', FC.dir], ['git clean -n', FU.dir], ['git clean -nfd', FU.dir], ['git checkout main', FC.dir],
      ['git checkout -- sub/inner.txt', FC.dir], ['git restore --staged .', FC.dir], ['git restore sub/inner.txt', FC.dir], ['git switch main', FC.dir], ['git branch -d z', FB.dir],
      [`git worktree remove ${fwd(wt('clean2'))}`, FW.dir], ['git config --get user.name', FC.dir], ['git config --list', FC.dir], ['git config --get-all alias.st', FC.dir]]) {
      logCase(`${showD(c)} (the rule does not refuse it) writes no log line at balanced`, c, 'balanced', cwd, ({ r, l }) => r.code === 0 && r.stdout === '' && l.length === 0);
    }
    // --explain
    explainD('--explain on a clean reset --hard at balanced reports passed with test clean-tree, rule 5, and writes no log line', 'git reset --hard', 'balanced', FC.dir,
      (j) => j.decision === 'allow' && Array.isArray(j.passed) && j.passed.length === 1 && j.passed[0].test === 'clean-tree' && j.passed[0].rule === 5);
    explainD('--explain on a reset --hard with a tracked change at balanced reports a deny, rule 5', 'git reset --hard', 'balanced', FM.dir,
      (j) => j.decision === 'deny' && j.rule === 5 && !j.passed);
    explainD('--explain on a clean reset --hard at strict reports a deny, rule 5', 'git reset --hard', 'strict', FC.dir,
      (j) => j.decision === 'deny' && j.rule === 5 && !j.passed);
    explainD('--explain on branch -D whose tip origin has, at balanced, reports passed with test reachable, rule 9', 'git branch -D px', 'balanced', FB.dir,
      (j) => j.decision === 'allow' && Array.isArray(j.passed) && j.passed.length === 1 && j.passed[0].test === 'reachable' && j.passed[0].rule === 9);
    explainD('--explain on a config read with an opaque argument at balanced reports passed with test config-read, rule 19', 'git config --get $K', 'balanced', FC.dir,
      (j) => j.decision === 'allow' && Array.isArray(j.passed) && j.passed.length === 1 && j.passed[0].test === 'config-read' && j.passed[0].rule === 19);
    explainD('--explain on a config write with an opaque argument at balanced reports a deny, rule 19', 'git config $K $V', 'balanced', FC.dir,
      (j) => j.decision === 'deny' && j.rule === 19 && !j.passed);
    // Other rules the contract leaves where they are: the floor and the unnamed rules refuse at every level.
    for (const [c, rule, tag] of [['git stash drop', 11, 'rule 11'], ['git stash clear', 11, 'rule 11'], ['git reflog expire --expire=now --all', 12, 'reflog expiry is the floor (rule 12)'],
      ['git update-ref -d refs/heads/z', 12, 'rule 12'], ['git branch -f main HEAD~1', 18, 'rule 18'], ['git push --force origin main', 1, 'rule 1'],
      ['git rebase -i HEAD~2', 10, 'rule 10 (interactive rebase)']]) {
      R(FC, c, rule, `${tag} is not lifted by a clean tree`, { levels: ALL3 });
    }

    // ================= Review fixes (P5 review 1-1 to 1-6) =================
    // RW: refused at balanced and broad with the rule, test and why on one refused line and no pass line; strict denies with the same rule.
    const RW = (fx, command, rule, test, why, tag, o) => {
      const x = o || {};
      const cwd = x.cwd || fx.dir;
      for (const lv of LVL) {
        logCase(`${lv}: ${showD(command)}${x.tool === 'PowerShell' ? ' ps' : ''} (${tag}) is refused: rule ${rule}, test ${test}, why ${why}`, command, lv, cwd,
          ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === rule && l[0].test === test && l[0].why === why &&
            !l.some((e) => e.outcome === 'passed'), x.tool);
      }
      guardCase(idd(), { command, cwd, tool: x.tool, policy: LV.strict, policyName: `strict, ${tag}` }, rule);
    };
    // RN: refused by rule 19 at balanced and broad with one refused line and no pass line; strict denies.
    const RN = (fx, command, tag, o) => {
      const x = o || {};
      const cwd = x.cwd || fx.dir;
      for (const lv of LVL) {
        logCase(`${lv}: ${showD(command)}${x.tool === 'PowerShell' ? ' ps' : ''} (${tag}) is refused by rule 19 with no pass line`, command, lv, cwd,
          ({ r, l }) => r.code === 0 && r.stdout !== '' && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === 19 && !l.some((e) => e.outcome === 'passed'), x.tool);
      }
      guardCase(idd(), { command, cwd, tool: x.tool, policy: LV.strict, policyName: `strict, ${tag}` }, 19);
    };
    // 1-1: Git Bash turns a word that starts with / into a Windows path before git sees it.
    const FKP = mkD('keep-dir'); putF(FKP, 'keep/k.txt', 'k\n');
    A(FKP, 'git clean -fd -e keep', 6, 'clean', 'a pattern with no leading slash');
    if (process.platform === 'win32') {
      for (const c of ['git clean -fd -e /keep', 'git clean -fd -e/keep', 'git clean -fd --exclude=/keep']) {
        RW(FKP, c, 6, 'clean-tree', 'words', 'Windows Bash: the leading / becomes a drive path');
        A(FKP, c, 6, 'clean', 'Windows PowerShell: the pattern is read as written', { tool: 'PowerShell' });
      }
      RN(FC, 'git config --get /k $K', 'Windows Bash: /k is converted before git sees it');
      A(FC, 'git config --get-urlmatch http.proxy https://example.com $K', 19, 'config', 'Windows Bash: a URL is not converted');
    }
    // 1-2: a word before the read form that git takes as the key, or a bare -.
    for (const c of ['git config k --get $K', 'git config user.email --get $K', 'git config --global k --get $K', 'git config k -l $X', 'git config - --get $K']) {
      RN(FC, c, 'a key or a dash stands before the read form');
    }
    A(FC, 'git config --type bool --get $K', 19, 'config', '--type takes the next word as its value');
    A(FC, 'git config -f x.cfg --get $K', 19, 'config', '-f takes the next word as its value');
    // 1-3: Bash words that hide what they say ($'...' and $"...") and PowerShell empty or odd strings.
    RW(FU, "git clean -fd $'\\x2e'", 6, 'clean-tree', 'words', 'Bash ANSI-C quoting: \\x2e is the whole tree');
    A(FU, 'git clean -fd x2e', 6, 'clean', 'the plain word x2e names nothing');
    RW(FB, "git branch -D $'\\x78'", 9, 'reachable', 'words', 'Bash ANSI-C quoting names the branch x');
    RN(FC, "git config --get $'a.b' $K", 'Bash ANSI-C quoting beside an expansion');
    RN(FC, 'git config --get $"a.b" $K', 'Bash locale quoting beside an expansion');
    RW(FC, "cd $'./sub' && git reset --hard", 5, 'clean-tree', 'line', 'Bash ANSI-C quoting in a directory change');
    RW(FU, "git clean -fd -e '' sub", 6, 'clean-tree', 'words', 'PowerShell: an empty argument', { tool: 'PowerShell' });
    RW(FU, "git clean -fd -e 'x\" .'", 6, 'clean-tree', 'words', 'PowerShell: a quote inside a single-quoted argument', { tool: 'PowerShell' });
    RN(FC, "git config --file '' --get $K $V", 'PowerShell: an empty argument before the read form', { tool: 'PowerShell' });
    // 1-4: a worktree on a detached HEAD holds a commit no ref holds, or one main holds.
    const detachedWt = (name, own) => {
      const p = wt(name);
      gm(FW.dir, 'worktree', 'add', '-q', '--detach', p);
      if (own) { fs.writeFileSync(path.join(p, 'own.txt'), 'x\n'); gm(p, 'add', '-A'); gm(p, 'commit', '-q', '-m', 'detached'); }
      return p;
    };
    const dOwn = detachedWt('detached-own', true);
    const dTip = detachedWt('detached-tip', false);
    RW(WF, `git worktree remove --force ${fwd(dOwn)}`, 17, 'clean-tree', 'state', 'a detached worktree at a commit no ref holds');
    RW(WF, `git worktree remove --force ${path.basename(dOwn)}`, 17, 'clean-tree', 'state', 'the same, by its last segment');
    A(WF, `git worktree remove --force ${fwd(dTip)}`, 17, 'worktree', 'a detached worktree at the tip of main, which holds it');
    // 1-5: a redirect with no command, then the discarding command.
    RW(FC, '> new.txt; git clean -fd', 6, 'clean-tree', 'line', 'a bare redirect creates the file first');
    RW(FC, '> new.txt; git clean -fd', 6, 'clean-tree', 'line', 'PowerShell, a bare redirect creates the file first', { tool: 'PowerShell' });
    RW(FC, '2>&1; git reset --hard', 5, 'clean-tree', 'line', 'a bare redirect is a command of its own');
    // 1-6: text a runner is handed is not read as the line's own words, for a config read.
    for (const c of ["eval 'git config --get $K'", 'eval "git config --get $K"', 'bash -c "git config --get $K"']) RN(FC, c, 'the expansion is the outer shell\'s');
    A(FC, "sh -c 'git config --get $K'", 19, 'config', 'single quotes hand the text to sh as written');
    // 2-1: each held string is judged where it stands, not by its text, so a single-quoted copy of the same
    // text elsewhere on the line does not let the double-quoted or eval copy through.
    RN(FC, "bash -c 'git config --get $K'; bash -c \"git config --get $K\"", 'a single-quoted copy beside the double-quoted runner text');
    RN(FC, "bash -c 'git config --get $K'; eval \"git config --get $K\"", 'a single-quoted copy beside eval, whose text is always parsed again');
    RN(FC, "'git config --get $K' | Out-Null; powershell -Command \"git config --get $K\"", 'PowerShell, a single-quoted copy beside the double-quoted runner text', { tool: 'PowerShell' });
    // Every string on a line with a runner is read as text that may run (echo "..." | bash, > f; bash f): the
    // double-quoted echo text is the outer shell's expansion, so the line is refused, with no pass line.
    RN(FC, "echo \"git config --get $K\"; bash -c 'git config --get $K'", 'a double-quoted echo beside a runner may be run with its expansion');

    // ---- Test 2(f), amended 2026-12-11: the required cases of 0039-outcomes-contract.md section 9 ----
    // Test config files (rules 14 and 15). `<r>` is FG (a clone with main pushed and an upstream, a branch `other`, an
    // empty t.cfg); `<f>` is the directory CF outside it with empty.cfg and user.cfg. The guard's own environment names
    // CF/real-global.cfg and CF/real-system.cfg as its global and system config (both empty unless a case says so), so
    // the stands-in-for probe never reads the machine's config. Nothing on a tested line runs.
    // "Allowed": allowed at balanced and broad with exactly one config-file pass line (rule 14, sub of the first git
    // word), refused at strict by rule 14 with no test and no why. "Refused": rule 14 (15 for an alias file) at balanced
    // and broad with one refused line carrying test config-file and the why of its group, and rule 14 at strict with
    // neither. A guard that has no 2(f) refuses the variable at every level, so every refusal at strict, and the
    // refusals of the old variables, pass before the build; the allowed cases, the pass lines and the why/test
    // assertions fail until it. The config clause and the new variable/key refusals (NOSYSTEM, a word that only
    // mentions a name, GIT_CONFIG_KEY_n with an unseen key, a section rename) fail until the build too.
    {
      const CF = path.join(scratch, 'cfgfix');
      fs.mkdirSync(CF, { recursive: true });
      const F = fwd(CF);
      const mkCfg = (name, content) => { fs.writeFileSync(path.join(CF, name), content); return `${F}/${name}`; };
      const E = mkCfg('empty.cfg', '');
      const U = mkCfg('user.cfg', '[user]\n\tname = T\n');
      const RG = path.join(CF, 'real-global.cfg');
      const RS = path.join(CF, 'real-system.cfg');
      const setReal = (g, s) => { fs.writeFileSync(RG, g || ''); fs.writeFileSync(RS, s || ''); };
      setReal('', '');
      const real = (g, s, fn) => { setReal(g, s); try { fn(); } finally { setReal('', ''); } };
      const FG = mkD('cfg');
      gm(FG.dir, 'branch', '--set-upstream-to=origin/main', 'main');
      gm(FG.dir, 'branch', 'other');
      putF(FG, 't.cfg', '');
      const NAT = path.join(CF, 'empty.cfg'); // the drive path with the platform's separators, for PowerShell
      const bashDrive = (p) => p.replace(/^([A-Za-z]):/, (m, l) => `/${l.toLowerCase()}`);
      const subOf = (c) => { const m = /(?:^|[\s;&(])git\s+(?:-C\s+\S+\s+)?([a-z][a-z-]*)/.exec(c); return m ? m[1] : undefined; };
      const runC = (command, policy, cwd, file, tool, agent) => {
        const input = { hook_event_name: 'PreToolUse', tool_name: tool || 'Bash', cwd, tool_input: { command }, session_id: 'sess-go', tool_use_id: 'toolu_go' };
        if (agent) input.agent_type = agent;
        return run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: policy, GIT_GUARD_MERGED: 'task/T1', HOME: guardHome, USERPROFILE: guardHome,
          HOOK_DENY_LOG: file, GIT_CONFIG_GLOBAL: RG, GIT_CONFIG_SYSTEM: RS }));
      };
      const cfgCase = (what, command, lv, o, check) => {
        const x = o || {};
        const name = idd();
        goCase(name, `${lv}: ${showD(command)}${x.tool === 'PowerShell' ? ' ps' : ''}${x.agent ? ` as ${x.agent}` : ''} (${x.tag || '2(f)'}) ${what}`, () => {
          const f = path.join(logDirD, `${name}.jsonl`);
          fs.rmSync(f, { force: true });
          const r = runC(command, (x.pol || LV)[lv], x.cwd || FG.dir, f, x.tool, x.agent);
          const l = readLines(f);
          return check(r, l) === true || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
        });
      };
      const denied = (r, rule) => { const dd = r.code === 0 && r.stdout ? parseDecision(r.stdout) : null; return !!dd && dd.decision === 'deny' && dd.reason.startsWith(`git-guard: ${PREFIX[rule]}: \``); };
      const refusedLine = (r, l, rule, test, why) => denied(r, rule) && l.length === 1 && l[0].outcome === 'refused' && l[0].rule === rule && l[0].test === test && l[0].why === why;
      // Rn: refused by `rule` at every level with no test and no why (a clause or variable the fact test does not judge).
      const Rn = (command, rule, tag, o) => {
        for (const lv of ALL3) cfgCase(`is refused by rule ${rule} with no test and no why`, command, lv, Object.assign({ tag }, o), (r, l) => refusedLine(r, l, rule, undefined, undefined));
      };
      // Ac: allowed at balanced and broad with one config-file pass line; refused at strict by rule 14 with no test and no why.
      const Ac = (command, tag, o) => {
        const x = Object.assign({ tag }, o);
        for (const lv of LVL) {
          cfgCase('is allowed with exactly one config-file pass line (rule 14)', command, lv, x,
            (r, l) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].rule === 14 && l[0].test === 'config-file' && l[0].sub === (x.sub || subOf(command)));
        }
        cfgCase('is refused by rule 14 at strict with no test and no why', command, 'strict', x, (r, l) => refusedLine(r, l, 14, undefined, undefined));
      };
      // Rf: refused with the test and the why at balanced and broad (rule 14, or o.rule), and by rule 14 at strict with neither.
      const Rf = (command, why, tag, o) => {
        const x = Object.assign({ tag }, o);
        const rule = x.rule || 14;
        for (const lv of LVL) cfgCase(`is refused by rule ${rule}, test config-file, why ${why}, no pass line`, command, lv, x, (r, l) => refusedLine(r, l, rule, 'config-file', why));
        cfgCase('is refused by rule 14 at strict with no test and no why', command, 'strict', x, (r, l) => refusedLine(r, l, 14, undefined, undefined));
      };
      // Q: allowed at every level with no log line (a clause the rules leave alone).
      const Q = (command, tag, o) => {
        for (const lv of ALL3) cfgCase('is allowed and writes no log line', command, lv, Object.assign({ tag }, o), (r, l) => r.code === 0 && r.stdout === '' && l.length === 0);
      };

      // ---- Allowed ----
      const BOMF = mkCfg('bom.cfg', '﻿# a comment\r\n[core]\r\n\tautocrlf = false\r\n; another comment\r\n');
      Ac(`GIT_CONFIG_GLOBAL=${E} git status`, 'an empty file');
      Ac(`GIT_CONFIG_GLOBAL=${U} git status`, 'a file with [user]');
      Ac(`GIT_CONFIG_GLOBAL=${BOMF} git status`, 'a BOM, CRLF line ends, comment lines and core.autocrlf');
      for (const c of ['GIT_CONFIG_GLOBAL=/dev/null git status', 'GIT_CONFIG_SYSTEM=/dev/null git status', 'GIT_CONFIG_NOSYSTEM=1 git status',
        'GIT_CONFIG_NOSYSTEM=0 git status', 'GIT_CONFIG_NOSYSTEM=false git status',
        'GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1 git log -1', 'FOO=1 GIT_CONFIG_GLOBAL=/dev/null git status']) Ac(c, 'the null device or NOSYSTEM');
      Ac(`GIT_CONFIG=${U} git config --get user.name`, 'GIT_CONFIG reaches only git config');
      Ac(`GIT_CONFIG_GLOBAL=${U} git commit --allow-empty -m x`, 'one git word that is not read-only');
      Ac(`GIT_CONFIG_GLOBAL=${U} git config --global user.name U`, 'one git word that is not read-only (config)');
      Ac(`GIT_CONFIG_GLOBAL=${U} git worktree list`, 'worktree list');
      Ac('export GIT_CONFIG_GLOBAL=/dev/null; git status; git log -1', 'export of the null device, then two read-only words');
      Ac(`export GIT_CONFIG_GLOBAL=${U} && git commit --allow-empty -m x`, 'export, then one git word that is not read-only');
      Ac(`cd ${fwd(FG.dir)} && GIT_CONFIG_GLOBAL=${E} git status`, 'cd to an absolute path, run elsewhere', { cwd: CF });
      Ac(`GIT_CONFIG_GLOBAL=${E} git -C ${fwd(FG.dir)} status`, '-C an absolute path, run elsewhere', { cwd: CF });
      Ac('GIT_CONFIG_GLOBAL=/dev/null git add f.txt && GIT_CONFIG_GLOBAL=/dev/null git commit -m x; echo done', 'the null device with any company', { sub: 'add' });
      Ac('echo x > f.txt; export GIT_CONFIG_GLOBAL=/dev/null; git add f.txt', 'the null device after a write', { sub: 'add' });
      Ac('GIT_CONFIG_GLOBAL=/dev/null git status > out.txt', 'the null device with output to a file');
      Ac(`$env:GIT_CONFIG_GLOBAL = '${NAT}'; git status`, 'PowerShell, a drive path (platform separators)', { tool: 'PowerShell' });
      Ac("$env:GIT_CONFIG_NOSYSTEM = '1'; git status", 'PowerShell, NOSYSTEM', { tool: 'PowerShell' });
      if (process.platform === 'win32') {
        Ac(`GIT_CONFIG_GLOBAL=${bashDrive(E)} git status`, 'Windows Bash, the file written /c/...');
        Ac("$env:GIT_CONFIG_GLOBAL = 'nul'; git status", 'Windows PowerShell, nul', { tool: 'PowerShell' });
        for (const c of ['GIT_CONFIG_GLOBAL=nul git status', 'GIT_CONFIG_GLOBAL=NUL git status']) Ac(c, 'Windows Bash, nul in any case');
      }
      real('[user]\n\tname = R\n[core]\n\tautocrlf = false\n', '', () => Ac(`GIT_CONFIG_GLOBAL=${E} git status`, 'real-global.cfg holds [user] and core.autocrlf'));
      real('[core]\n\thooksPath = /h\n', '', () => {
        Ac('GIT_CONFIG_SYSTEM=/dev/null git status', 'real-global.cfg holds a hooks path, the system scope is replaced');
        Ac(`GIT_CONFIG=${U} git config --get user.name`, 'real-global.cfg holds a hooks path, GIT_CONFIG stands in for no scope');
      });
      real('', '[core]\n\thooksPath = /h\n', () => Ac('GIT_CONFIG_GLOBAL=/dev/null git status', 'real-system.cfg holds a hooks path, the global scope is replaced'));
      cfgCase('with no git.refusals key (the default level) allows GIT_CONFIG_GLOBAL=/dev/null git status with one pass line', 'GIT_CONFIG_GLOBAL=/dev/null git status', 'balanced',
        { pol: { balanced: POLICIES.hatchery }, tag: 'no git.refusals key reads as balanced' },
        (r, l) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].outcome === 'passed' && l[0].rule === 14 && l[0].test === 'config-file' && l[0].sub === 'status');

      // ---- Refused, the variable and its value (why words) ----
      const WORDS = [
        ['GIT_CONFIG_GLOBAL=./t.cfg git status', 'a relative value ./t.cfg'], ['GIT_CONFIG_GLOBAL=t.cfg git status', 'a relative value t.cfg'], ['GIT_CONFIG_GLOBAL=../t.cfg git status', 'a relative value ../t.cfg'],
        ['GIT_CONFIG_GLOBAL=~/t.cfg git status', 'a leading ~'], ['GIT_CONFIG_GLOBAL= git status', 'an empty value'],
        ['GIT_CONFIG_NOSYSTEM= git status', 'NOSYSTEM with an empty value'], ['GIT_CONFIG_NOSYSTEM=$V git status', 'NOSYSTEM with an expansion'],
        ['G=git; GIT_CONFIG_GLOBAL=/dev/null $G status', 'the word after the assignment is not a git word, so rule 14 fails it before rule 19'], ['GIT_CONFIG_GLOBAL=$T/c git status', 'an expansion'],
        ['GIT_CONFIG_GLOBAL="$PWD/t.cfg" git status', 'an expansion in double quotes'], ['GIT_CONFIG_GLOBAL=$(pwd)/t.cfg git status', 'a command substitution'],
        [`GIT_CONFIG_GLOBAL=$'${E}' git status`, 'ANSI-C quoting'], [`GIT_CONFIG_GLOBAL=${F}/sub/../empty.cfg git status`, 'a .. segment'], [`GIT_CONFIG_GLOBAL=${F}/*.cfg git status`, 'a glob'],
        ['env GIT_CONFIG_GLOBAL=/dev/null git status', 'env NAME=value git'], ['declare -x GIT_CONFIG_GLOBAL=/dev/null; git status', 'declare -x'],
        ['GIT_CONFIG_GLOBAL=/dev/null; export GIT_CONFIG_GLOBAL; git status', 'a bare assignment with export NAME'], ['unset GIT_CONFIG_GLOBAL; git status', 'unset'],
        ['echo GIT_CONFIG_GLOBAL=/dev/null; git status', 'a word that only mentions the name'], ['git status; GIT_CONFIG_GLOBAL=/dev/null true', 'an assignment before a command that is not git'],
        ['(export GIT_CONFIG_GLOBAL=/dev/null; git status)', 'a parenthesis, not the top level'], ["bash -c 'GIT_CONFIG_GLOBAL=/dev/null git status'", 'held text'],
        ['git log --grep=GIT_CONFIG_GLOBAL', 'a word that mentions the name'], ['GIT_CONFIG_GLOBAL="/dev/null\n" git commit -m x', 'a value that holds a newline'],
      ];
      for (const [c, tag] of WORDS) Rf(c, 'words', tag);
      if (process.platform === 'win32') {
        Rf('GIT_CONFIG_GLOBAL=/tmp/t.cfg git status', 'words', 'Windows Bash /tmp/t.cfg');
        Rf("$env:GIT_CONFIG_GLOBAL = '/c/x/t.cfg'; git status", 'words', 'Windows PowerShell /c/x/t.cfg', { tool: 'PowerShell' });
        Rf("$env:GIT_CONFIG_GLOBAL = 'C:t.cfg'; git status", 'words', 'Windows PowerShell C:t.cfg', { tool: 'PowerShell' });
      } else {
        Rf('GIT_CONFIG_GLOBAL=nul git status', 'words', 'nul is a file name off Windows');
      }
      const PSW = [
        ['Set-Item env:GIT_CONFIG_GLOBAL nul; git status', 'Set-Item env:'], ['si env:GIT_CONFIG_GLOBAL nul; git status', 'si env:'],
        ["${env:GIT_CONFIG_GLOBAL} = 'nul'; git status", '${env:NAME}'], ["[Environment]::SetEnvironmentVariable('GIT_CONFIG_GLOBAL','nul'); git status", 'a .NET call'],
        ['$env:GIT_CONFIG_GLOBAL = $null; git status', '$env: = $null'], ['Remove-Item env:GIT_CONFIG_GLOBAL; git status', 'Remove-Item env:'],
      ];
      for (const [c, tag] of PSW) Rf(c, 'words', `PowerShell ${tag}`, { tool: 'PowerShell' });

      // ---- Refused, the line (why line) ----
      Rf('GIT_CONFIG_GLOBAL=/dev/null git push origin main', 'line', 'a push, the null device', { agent: 'pusher' });
      Rf(`GIT_CONFIG_GLOBAL=${E} git push origin main`, 'line', 'a push, a file', { agent: 'pusher' });
      Rf('GIT_CONFIG_NOSYSTEM=1 git push', 'line', 'a push, NOSYSTEM', { agent: 'pusher' });
      Rf(`printf '[user]\\nname = T\\n' > ${F}/new.cfg; GIT_CONFIG_GLOBAL=${F}/new.cfg git status`, 'line', 'the file is written before the git word');
      Rf(`GIT_CONFIG_GLOBAL=${E} git status && echo done`, 'line', 'other company: && echo done');
      Rf(`GIT_CONFIG_GLOBAL=${E} git status | tail -3`, 'line', 'other company: | tail');
      Rf(`GIT_CONFIG_GLOBAL=${E} git status > out.txt`, 'line', 'output to a file');
      Rf(`> ${E}; GIT_CONFIG_GLOBAL=${E} git status`, 'line', 'a bare redirect writes the file first');
      Rf(`export GIT_CONFIG_GLOBAL=${U}; git add f.txt && git commit -m x`, 'line', 'two git words that are not read-only');
      Rf(`GIT_CONFIG_GLOBAL=${U} git config --global zz.a 1 && GIT_CONFIG_GLOBAL=${U} git commit --allow-empty -m x`, 'line', 'a config write, then a commit');
      Rf(`git checkout other && GIT_CONFIG_GLOBAL=${E} git commit --allow-empty -m x`, 'line', 'a checkout, then a commit');
      Rf(`GIT_CONFIG_GLOBAL=${E} git status; bash -c 'git log -1'`, 'line', 'a held git word beside it');

      // ---- Refused, the file (why state) ----
      const ST = [
        ['hp1.cfg', '[core]\n\thooksPath = /h\n', 'a hooks path'], ['hp2.cfg', '[core] hooksPath = /h\n', 'a hooks path on the header line'],
        ['hp3.cfg', '[CORE]\nHOOKSPATH=/h\n', 'upper case'], ['hp4.cfg', '[core]\r\n\thooksPath = /h\r\n', 'CRLF'], ['hp5.cfg', '﻿[core]\n\thooksPath = /h\n', 'a BOM'],
        ['hp6.cfg', '[x]\nhooksPath = /h\n', 'another section (a token test, no syntax read)'], ['hp7.cfg', '# hookspath\n', 'a comment line'],
        ['inc1.cfg', '[include]\n\tpath = x\n', '[include]'], ['inc2.cfg', '[includeIf "gitdir:**"]\n\tpath = x\n', '[includeIf]'],
        ['hook1.cfg', '[hook "pre-commit"]\n\tenabled = false\n', '[hook]'],
        ['both.cfg', '[alias]\n\tzz = status\n[core]\n\thooksPath = /h\n', 'a hooks path and an alias (rule 14\'s)'],
      ];
      for (const [name, text, tag] of ST) Rf(`GIT_CONFIG_GLOBAL=${mkCfg(name, text)} git status`, 'state', `the file holds ${tag}`);
      const AL = [['al1.cfg', '[alias]\n\tzz = status\n', '[alias]'], ['al2.cfg', '[ALIAS] ZZ = status\n', '[ALIAS] on one line'], ['al3.cfg', '[alias "zz"]\n\tcommand = status\n', '[alias "zz"]'],
        ['al4.cfg', '[alias.zz]\n\tcommand = status\n', '[alias.zz]']];
      for (const [name, text, tag] of AL) Rf(`GIT_CONFIG_GLOBAL=${mkCfg(name, text)} git status`, 'state', `the file holds ${tag} (rule 15's refusal)`, { rule: 15 });

      // ---- Refused, the file cannot be read or is not a small text file (why probe, as section 9 lists it) ----
      Rf(`GIT_CONFIG_GLOBAL=${F}/nosuch.cfg git status`, 'probe', 'a missing file');
      Rf(`GIT_CONFIG_GLOBAL=${F} git status`, 'probe', 'a directory');
      Rf(`GIT_CONFIG_GLOBAL=${mkCfg('big.cfg', `[user]\n${'# padding padding padding\n'.repeat(3000)}`)} git status`, 'probe', 'a file over 64 KB');
      Rf(`GIT_CONFIG_GLOBAL=${mkCfg('nul.cfg', Buffer.from('[user]\n\tname = T\0\n'))} git status`, 'probe', 'a file with a NUL byte');
      Rf(`GIT_CONFIG_GLOBAL=${mkCfg('nulhp.cfg', Buffer.from('[core]\n\thooksPath = /h\n\0'))} git status`, 'probe', 'a file with [core], hooksPath and a NUL byte');
      Rf(`GIT_CONFIG_GLOBAL=${mkCfg('bighp.cfg', `[core]\n\thookspath = /h\n${'# padding padding padding\n'.repeat(3000)}`)} git status`, 'probe', 'a file over 64 KB that holds hookspath');
      Rf(`GIT_CONFIG_GLOBAL=${mkCfg('utf16.cfg', Buffer.concat([Buffer.from([0xff, 0xfe]), Buffer.from('[user]\n\tname = T\n', 'utf16le')]))} git status`, 'probe', 'a UTF-16 file');

      // ---- Refused, what the file stands in for ----
      for (const [g, why, tag] of [['[core]\n\thooksPath = /h\n', 'state', 'a hooks path'], ['[include]\n\tpath = x\n', 'state', '[include]'],
        ['[includeIf "gitdir:~/w/"]\n\tpath = x\n', 'state', '[includeIf]'], ['[hook "chk"]\n\tevent = pre-commit\n\tcommand = true\n', 'state', '[hook]'], ['[core', 'probe', 'a bad config line']]) {
        real(g, '', () => {
          Rf(`GIT_CONFIG_GLOBAL=${E} git status`, why, `real-global.cfg holds ${tag}, an empty file replaces it`);
          Rf('GIT_CONFIG_GLOBAL=/dev/null git status', why, `real-global.cfg holds ${tag}, the null device replaces it`);
        });
      }
      real('', '[core]\n\thooksPath = /h\n', () => {
        Rf('GIT_CONFIG_SYSTEM=/dev/null git status', 'state', 'real-system.cfg holds a hooks path, GIT_CONFIG_SYSTEM replaces it');
        Rf('GIT_CONFIG_NOSYSTEM=1 git status', 'state', 'real-system.cfg holds a hooks path, NOSYSTEM drops it');
        Rf('GIT_CONFIG_NOSYSTEM=0 git status', 'state', 'real-system.cfg holds a hooks path, NOSYSTEM=0 is read conservatively (git keeps the scope)');
      });

      // ---- Other rules keep their say, with no config-file pass line ----
      Rn(`GIT_CONFIG_GLOBAL=${U} git config --global core.hooksPath /x`, 14, 'a hooks path write under a file');
      Rn('GIT_CONFIG_GLOBAL=/dev/null git -c core.hooksPath=/x status', 14, '-c core.hooksPath under the null device');
      Rn('GIT_CONFIG_PARAMETERS=x git status', 14, 'GIT_CONFIG_PARAMETERS refuses at every level');
      // Rule 15 judges an alias write under a variable: at strict the variable (rule 14) is tried first, so only the lower levels name the rule.
      for (const lv of LVL) {
        cfgCase('is refused by rule 15 with no test and no why', 'GIT_CONFIG_GLOBAL=/dev/null git config --global alias.zz status', lv, { tag: 'an alias write under the null device' },
          (r, l) => refusedLine(r, l, 15, undefined, undefined));
      }
      cfgCase('is refused by rule 14 at strict with no test and no why', 'GIT_CONFIG_GLOBAL=/dev/null git config --global alias.zz status', 'strict', { tag: 'an alias write under the null device' },
        (r, l) => refusedLine(r, l, 14, undefined, undefined));
      for (const lv of LVL) {
        cfgCase('is refused by rule 5, test clean-tree, why words, no pass line', 'GIT_CONFIG_GLOBAL=/dev/null git reset --hard', lv, { cwd: FC.dir, tag: 'a clean tree, the variable is another word the shell may hand git' },
          (r, l) => refusedLine(r, l, 5, 'clean-tree', 'words'));
        cfgCase('is refused by rule 19 with no config-file pass line', 'GIT_CONFIG_GLOBAL=/dev/null git config --get $K', lv, { tag: 'an expansion in a config read' },
          (r, l) => denied(r, 19) && !l.some((e) => e.outcome === 'passed'));
        cfgCase('is refused by rule 19 with no config-file pass line', 'G=git; export GIT_CONFIG_GLOBAL=/dev/null; $G status', lv, { tag: 'the command word is an expansion' },
          (r, l) => denied(r, 19) && !l.some((e) => e.outcome === 'passed'));
      }
      cfgCase('is refused by rule 5 at strict with no test and no why', 'GIT_CONFIG_GLOBAL=/dev/null git reset --hard', 'strict', { cwd: FC.dir, tag: 'a clean tree, rule 5 is tried before rule 14' },
        (r, l) => refusedLine(r, l, 5, undefined, undefined));
      cfgCase('is refused by rule 14 at strict with no test and no why', 'GIT_CONFIG_GLOBAL=/dev/null git config --get $K', 'strict', { tag: 'an expansion in a config read' },
        (r, l) => refusedLine(r, l, 14, undefined, undefined));
      cfgCase('is refused by rule 14 at strict with no test and no why', 'G=git; export GIT_CONFIG_GLOBAL=/dev/null; $G status', 'strict', { tag: 'the command word is an expansion' },
        (r, l) => refusedLine(r, l, 14, undefined, undefined));

      // ---- The config clause (every level, no test, no why) ----
      for (const c of ['git config core.hooksPath --get', 'git config core.hooksPath --list', 'git config core.hooksPath --', 'git config core.hooksPath -', 'git config core.hooksPath --file x',
        'git config core.hooksPath --type path', 'git config -- core.hooksPath --get', 'git config --local core.hooksPath --get', 'git config set core.hooksPath --get',
        'git config set -- core.hooksPath --get', 'git config include.path --get', "bash -c 'git config core.hooksPath --get'", 'git config core.hooksPath /x',
        'git config --unset core.hooksPath', 'git config unset core.hooksPath']) Rn(c, 14, 'the config clause: a key followed by any word is a write');
      Rn('git config core.hooksPath --get', 14, 'the config clause, PowerShell', { tool: 'PowerShell' });
      for (const c of ['git config alias.zz --get', 'git config set alias.zz --get']) Rn(c, 15, 'the config clause: an alias key followed by a word');
      for (const c of ['git config --remove-section core', 'git config remove-section core', 'git config --rename-section core old', 'git config --rename-section zz core', 'git config rename-section zz core',
        'git config --rename-section zz include', "git config --rename-section zz 'includeIf.gitdir:/x/'", 'git config --rename-section zz hook', 'git config --rename-section zz CORE']) {
        Rn(c, 14, 'a section rename or removal that makes or drops a hooks path, an include or a hook');
      }
      for (const c of ['git config --rename-section zz alias', 'git config --rename-section zz alias.p']) Rn(c, 15, 'a section rename that makes an alias');
      Rn('GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=$K GIT_CONFIG_VALUE_0=x git status', 14, 'GIT_CONFIG_KEY_n whose key is an expansion');
      for (const c of ['git config core.hooksPath', 'git config --get core.hooksPath', 'git config get core.hooksPath', 'git config --get-all core.hooksPath',
        'git config --default core.hooksPath --get user.name', 'git config user.name core.hooksPath', 'git config alias.zz', 'git config --get alias.zz', 'git config --rename-section zz yy',
        'git config --remove-section zz', 'git config --remove-section alias', 'git config --rename-section alias old',
        'GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=user.name GIT_CONFIG_VALUE_0=x git status']) Q(c, 'the config clause leaves a read, a plain write and an alias section removal alone');
      const hooksPolicy = scratchPolicy('cfg-hookspath', Object.assign({}, HATCHERY_POLICY, { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: 'balanced', hooksPath: '.githooks' }) }));
      cfgCase('allows setting core.hooksPath to the policy value and writes no log line', 'git config core.hooksPath .githooks', 'balanced', { pol: { balanced: hooksPolicy }, tag: 'git.hooksPath is .githooks' },
        (r, l) => r.code === 0 && r.stdout === '' && l.length === 0);

      // ---- The log ----
      cfgCase('the pass line carries rule, test, sub, caller, dialect, hash, session and toolUseId', `GIT_CONFIG_GLOBAL=${E} git status`, 'balanced', { tag: 'the fields' },
        (r, l) => r.code === 0 && l.length === 1 && l[0].outcome === 'passed' && l[0].rule === 14 && l[0].test === 'config-file' && l[0].sub === 'status' && l[0].caller === 'main' &&
          l[0].dialect === 'bash' && /^[0-9a-f]{16}$/.test(l[0].hash) && l[0].session === 'sess-go' && l[0].toolUseId === 'toolu_go');
      for (const lv of LVL) {
        cfgCase('writes exactly one pass line with sub status for a line of an export and two git words', 'export GIT_CONFIG_GLOBAL=/dev/null; git status; git log -1', lv, { tag: 'one line per line, not per git word' },
          (r, l) => r.code === 0 && r.stdout === '' && l.length === 1 && l[0].test === 'config-file' && l[0].rule === 14 && l[0].sub === 'status');
        cfgCase('writes one refused line of rule 15 and no pass line for an alias file', `GIT_CONFIG_GLOBAL=${F}/al1.cfg git status`, lv, { tag: 'an alias file' },
          (r, l) => refusedLine(r, l, 15, 'config-file', 'state') && !l.some((e) => e.outcome === 'passed'));
        for (const c of ['git status', 'git commit -m "GIT_CONFIG_GLOBAL in tests"']) {
          cfgCase('names no variable and writes nothing', c, lv, { tag: 'no variable' }, (r, l) => r.code === 0 && r.stdout === '' && l.length === 0);
        }
        cfgCase('writes no value, path or token into the pass line', `GIT_CONFIG_GLOBAL=${E} git status`, lv, { tag: 'privacy of the log' },
          (r, l) => { const t = JSON.stringify(l); return l.length === 1 && !t.includes('empty.cfg') && !t.includes(F) && !/hookspath/i.test(t) && !t.includes('GIT_CONFIG'); });
        cfgCase('writes no value, path or token into the refused line', `GIT_CONFIG_GLOBAL=${F}/hp1.cfg git status`, lv, { tag: 'privacy of the log' },
          (r, l) => { const t = JSON.stringify(l); return l.length === 1 && l[0].outcome === 'refused' && !t.includes('hp1.cfg') && !t.includes(F) && !/hookspath/i.test(t) && !t.includes('GIT_CONFIG'); });
      }
      cfgCase('writes one refused line of rule 14 at strict with no test and no why for an alias file', `GIT_CONFIG_GLOBAL=${F}/al1.cfg git status`, 'strict', { tag: 'an alias file, rule 14 tried first' },
        (r, l) => refusedLine(r, l, 14, undefined, undefined));
      const explainC = (label, command, lv, check) => {
        goCase(idd(), label, () => {
          const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', command, '--cwd', FG.dir], { encoding: 'utf8', timeout: 30000, input: 'not read',
            env: envWith({ HOOK_POLICY_FILE: LV[lv], HOME: guardHome, USERPROFILE: guardHome, GIT_CONFIG_GLOBAL: RG, GIT_CONFIG_SYSTEM: RS, HOOK_DENY_LOG: path.join(logDirD, 'explain-cfg.jsonl') }) });
          let j = null;
          try { j = JSON.parse(r.stdout || ''); } catch (_) { j = null; }
          return (r.status === 0 && j && check(j) === true) || `exit ${r.status}: ${r.stdout} ${r.stderr}`;
        });
      };
      fs.rmSync(path.join(logDirD, 'explain-cfg.jsonl'), { force: true });
      explainC('--explain on an allowed config-file line at balanced reports passed with test config-file, rule 14', `GIT_CONFIG_GLOBAL=${E} git status`, 'balanced',
        (j) => j.decision === 'allow' && Array.isArray(j.passed) && j.passed.length === 1 && j.passed[0].test === 'config-file' && j.passed[0].rule === 14);
      explainC('--explain on a refused config-file line at balanced reports a deny with rule 14, test config-file, why words', 'GIT_CONFIG_GLOBAL=./t.cfg git status', 'balanced',
        (j) => j.decision === 'deny' && j.rule === 14 && j.test === 'config-file' && j.why === 'words' && !j.passed);
      goCase(idd(), '--explain writes no log line', () => (fs.existsSync(path.join(logDirD, 'explain-cfg.jsonl')) ? 'the explain log file exists' : true));

      // ---- The review of the build (docs/reviews 2026-12-12, findings 1-1 to 1-5 and 1-8) ----
      // 1-1: a line whose value names a file holds one git word. A read-only word runs hooks too (git status runs
      // post-index-change), from a file an earlier writer on the line rewrote. FH tracks a clean f.cfg; nothing runs.
      const FH = mkD('cfg-tracked');
      putF(FH, 'f.cfg', '[user]\n\tname = T\n');
      gm(FH.dir, 'add', 'f.cfg');
      gm(FH.dir, 'commit', '-q', '-m', 'f.cfg');
      gm(FH.dir, 'branch', 'other');
      const HF = `${fwd(FH.dir)}/f.cfg`;
      for (const [c, tag] of [[`export GIT_CONFIG_GLOBAL=${HF}; git apply ${F}/evil.patch; git status`, 'apply, then status (1-1)'],
        [`GIT_CONFIG_GLOBAL=${HF} git apply ${F}/evil.patch && GIT_CONFIG_GLOBAL=${HF} git status`, 'apply && status, each prefixed (1-1)'],
        [`export GIT_CONFIG_GLOBAL=${HF}; git checkout other; git status`, 'checkout, then status (1-1)']]) Rf(c, 'line', tag, { cwd: FH.dir });
      Rf(`export GIT_CONFIG_GLOBAL=${E}; git status; git log -1`, 'line', 'two read-only git words under a file (1-1)');
      Ac('GIT_CONFIG_GLOBAL=/dev/null git status; git log -1', 'the null device keeps any company but a push (1-1)');
      // 1-8: the line form's statements set only the four variables.
      Rf(`export FOO=1; GIT_CONFIG_GLOBAL=${E} git status`, 'line', 'an export of another variable on a line naming a file (1-8)');
      Ac('export FOO=1; GIT_CONFIG_GLOBAL=/dev/null git status', 'an export of another variable beside the null device (1-8)');
      // 1-2: a PowerShell value is one single-quoted string with none of PowerShell's other quotes and no backtick.
      const SQ = mkCfg('e\u2019+\u2018vil.cfg', ''); // a decoy that exists and is empty
      Rf(`$env:GIT_CONFIG_GLOBAL = '${SQ}'; git commit -m x`, 'words', 'PowerShell, U+2019 and U+2018 inside the value (1-2)', { tool: 'PowerShell' });
      Rf(`$env:GIT_CONFIG_GLOBAL = "${NAT}"; git status`, 'words', 'PowerShell, a double-quoted value (1-2)', { tool: 'PowerShell' });
      Rf(`$env:GIT_CONFIG_GLOBAL = '${F}/em\`pty.cfg'; git status`, 'words', 'PowerShell, a backtick in the value (1-2)', { tool: 'PowerShell' });
      // 1-3: a device or a per-process view, on every platform.
      Rf('GIT_CONFIG_GLOBAL=/proc/self/cwd/t.cfg git status', 'words', '/proc/self/cwd (1-3)');
      Rf('GIT_CONFIG_GLOBAL=/dev/fd/3 git status', 'words', 'a /dev/ path other than /dev/null (1-3)');
      if (process.platform === 'win32') Rf(`$env:GIT_CONFIG_GLOBAL = '\\\\.\\${NAT}'; git status`, 'words', 'Windows PowerShell, the device namespace (1-3)', { tool: 'PowerShell' });
      // 1-4: the section subcommands' options stand before the names (git 2.56.1).
      for (const c of ['git config rename-section --local zz alias', 'git config rename-section -f x.cfg zz alias', 'git config rename-section -- zz alias',
        'git config --rename-section --global zz alias']) Rn(c, 15, 'a rename to alias with an option before the names (1-4)');
      Rn('git config remove-section --local core', 14, 'a removal of core with an option before the name (1-4)');
      Q('git config rename-section --local alias old', 'renaming an alias section away, an option before the names (1-4)');
      // 1-5: GIT_CONFIG_COUNT and GIT_CONFIG_KEY_n are read only from Bash NAME=value words that open the command, or an export's.
      for (const c of ['Set-Item env:GIT_CONFIG_COUNT 1; Set-Item env:GIT_CONFIG_KEY_0 core.hooksPath; Set-Item env:GIT_CONFIG_VALUE_0 C:/evil; git status',
        "${env:GIT_CONFIG_KEY_0} = 'core.hooksPath'; $env:GIT_CONFIG_COUNT = '1'; $env:GIT_CONFIG_VALUE_0 = 'C:/evil'; git status",
        "[Environment]::SetEnvironmentVariable('GIT_CONFIG_KEY_0','alias.zz'); git status", "$env:GIT_CONFIG_KEY_0 = 'user.name'; git status"]) {
        Rn(c, 14, 'PowerShell, a key variable in a spelling the key clause does not read (1-5)', { tool: 'PowerShell' });
      }
      Rn('env GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=user.name git status', 14, 'env NAME=value, a key the clause does not read (1-5)');
      Q('export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=user.name; git status', 'an exported key the clause reads (1-5)');
    }
    // ADR 0039 P9 part 1, review 1-2 (added last, so no earlier GO id moves): a reset that moves the branch off a
    // commit no ref holds has its own advice, and its log why is state.
    whyCase('reset --hard HEAD~1 with an unpushed commit no ref holds', 'git reset --hard HEAD~1', FP1.dir, 5, 'clean-tree', 'state');
  }

  // notePass with a test name it does not know throws, which the hook turns into exit 2 (a block).
  // The guard is required in a child, so its uncaughtException handler is the child's, as in the hook.
  goCase(logCaseId(), 'notePass with an unknown test name throws: the process exits 2 with the internal-error line', () => {
    const r = spawnSync(NODE, ['-e', `require(${JSON.stringify(path.join(HOOKS, 'git-guard.js'))}).notePass({ passes: [] }, 20, 'no-such-test', 'fetch')`],
      { encoding: 'utf8', timeout: 30000, input: '' });
    return (r.status === 2 && r.stdout === '' && /git-guard: internal error \(unknown pass test no-such-test\)/.test(r.stderr)) || `exit ${r.status}: ${r.stdout} ${r.stderr}`;
  });
}

// ---------- the privacy scan: rule 20, the CLI, the pre-push hook (group PV; ADR 0018) ----------
// Sample values are built from pieces so no line of this file matches the scan that reads it when
// it is pushed. Each case: a scratch repository with a bare origin and one pushed base commit, then
// outgoing commits; a scratch policy listing the scratch identity; HOME a scratch dir.
{
  const AT = '@';
  const U = 'Us' + 'ers';
  const SEG = 'some' + 'one';
  const PV_ID = { name: 'hooks-test', email: `hooks-test${AT}example.invalid` };
  const OTHER = `${SEG}${AT}corp.internal`; // not a placeholder domain
  const NOREPLY = `12345+hooks-test${AT}users.noreply.github` + '.com';
  const PV_DIR = Symbol('directory');
  const pvGit = (dir, args, who, env) => {
    const id = who || PV_ID;
    const ident = ['-c', `user.name=${id.name}`, ...(id.email === null ? [] : ['-c', `user.email=${id.email}`])];
    const r = spawnSync('git', ['-C', dir, ...ident, '-c', 'commit.gpgsign=false', '-c', 'tag.gpgsign=false', ...args],
      { encoding: 'utf8', env: env || process.env });
    return r;
  };
  const must = (dir, args, who) => {
    const r = pvGit(dir, args, who);
    if (r.status !== 0) { process.stderr.write(`test-hooks: git ${args.join(' ')} failed: ${r.stderr}\n`); process.exit(2); }
    return (r.stdout || '').trim();
  };
  const pvCommit = (dir, c) => {
    for (const [rel, text] of Object.entries(c.files || {})) {
      const f = path.join(dir, ...rel.split('/'));
      if (text === null) fs.rmSync(f);
      else { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, text); }
    }
    must(dir, ['add', '-A']);
    must(dir, ['commit', '-q', '--allow-empty', '-m', c.msg || 'change'], c.who);
    return must(dir, ['rev-parse', 'HEAD']);
  };
  const pvRepo = (name, commits) => {
    const dir = path.join(scratch, `pv-${name}`);
    fs.mkdirSync(dir, { recursive: true });
    must(scratch, ['init', '-q', '--bare', `${dir}-origin.git`]);
    must(dir, ['init', '-q']);
    must(dir, ['checkout', '-q', '-b', 'main']);
    fs.writeFileSync(path.join(dir, 'base.txt'), 'base\n');
    must(dir, ['add', '-A']);
    must(dir, ['commit', '-q', '-m', 'base']);
    must(dir, ['remote', 'add', 'origin', `${dir}-origin.git`]);
    must(dir, ['push', '-q', 'origin', 'main']);
    const shas = (commits || []).map((c) => pvCommit(dir, c));
    return { dir, shas };
  };
  const line = (rel, text) => ({ files: { [rel]: `${text}\n` } });
  const pvHome = (name, files) => {
    const h = path.join(scratch, `pv-home-${name}`);
    fs.mkdirSync(path.join(h, '.claude'), { recursive: true });
    for (const [f, t] of Object.entries(files || {})) {
      const p = path.join(h, '.claude', f);
      if (t === PV_DIR) fs.mkdirSync(p, { recursive: true }); else fs.writeFileSync(p, t);
    }
    return h;
  };
  const pvPolicy = (name, privacy) => scratchPolicy(`pv-${name}`,
    Object.assign({}, HATCHERY_POLICY, { privacy: Object.assign({ allow: [], identities: [PV_ID] }, privacy) }));
  const POL = pvPolicy('base');
  const says = (...parts) => (d) => parts.every((p) => d.reason.includes(p)) || `reason lacks one of ${JSON.stringify(parts)}: ${d.reason}`;
  const lacks = (...parts) => (d) => parts.every((p) => !d.reason.includes(p)) || `reason carries one of ${JSON.stringify(parts)}`;
  const pv = (id, command, repo, expect, o) => {
    const x = o || {};
    guardCase(id, { command, agent: x.agent === undefined ? 'pusher' : x.agent, cwd: repo.dir, policy: x.policy || POL,
      home: x.home, policyName: x.label, hooks: x.hooks }, expect, x.extra);
  };
  const cli = (repo, args, o) => {
    const x = o || {};
    const home = x.home || guardHome;
    const r = spawnSync(NODE, [path.join(HOOKS, 'privacy-scan.js'), ...args], {
      cwd: repo.dir || repo, input: x.input || '', encoding: 'utf8', timeout: 60000,
      env: envWith({ HOOK_POLICY_FILE: x.policy || POL, HOME: home, USERPROFILE: home }),
    });
    return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
  };
  const cliCase = (id, label, check) => { if (selected(id)) { const p = check(); report(id, label, p === true, p); } };
  const json = (r) => { try { return JSON.parse(r.out); } catch (_) { return null; } };
  const PUSH = 'git push origin main';

  // GW18-GW19 and GL20-GL29 (ADR 0036) are written in this block, where the scratch repositories are.
  if (!opt.only || opt.only.startsWith('PV') || 'PV'.startsWith(opt.only) || ['GW', 'GL'].some((g) => opt.only.startsWith(g) || g.startsWith(opt.only))) {
    // PV01-PV04: home paths, slugs, placeholders, addresses.
    const homeBack = pvRepo('home-back', [line('docs/a.md', `see C:\\${U}\\${SEG}\\proj for it`)]);
    const homeFwd = pvRepo('home-fwd', [line('docs/a.md', `see C:/${U}/${SEG}/proj`)]);
    const homeBash = pvRepo('home-bash', [line('docs/a.md', `cd /c/${U}/${SEG}/proj`)]);
    pv('PV01a', PUSH, homeBack, 20, { extra: says('docs/a.md:1 (home: ') });
    pv('PV01b', PUSH, homeFwd, 20, { extra: says('docs/a.md:1 (home: ') });
    pv('PV01c', PUSH, homeBash, 20, { extra: says('docs/a.md:1 (home: ') });
    const slugDrive = pvRepo('slug-drive', [line('notes.txt', `path "C--${U}-${SEG}-proj"`)]);
    pv('PV02', PUSH, slugDrive, 20, { extra: says('notes.txt:1 (home: ') });
    const holders = pvRepo('holders', [{ files: { 'docs/h.md': [`C:\\${U}\\<name>\\x`, `C:/${U}/$USER/x`, `C:/${U}/~/x`,
      `C:\\${U}\\Public\\x`, `C:\\${U}\\Default User\\x`, `/home/<name>/x`].join('\n') + '\n' } }]);
    pv('PV03', PUSH, holders, 'allow');
    const mailOk = pvRepo('mail-ok', [line('a.txt', `write to ${SEG}${AT}example.invalid or ${SEG}${AT}example.org`)]);
    const mailBad = pvRepo('mail-bad', [line('a.txt', `write to ${OTHER}`)]);
    pv('PV04a', PUSH, mailOk, 'allow');
    pv('PV04b', PUSH, mailBad, 20, { extra: says('a.txt:1 (email: ') });

    // PV05-PV06: the repository identity is never an exemption; an empty list switches identity off.
    const stranger = pvRepo('stranger');
    must(stranger.dir, ['config', 'user.email', OTHER]);
    pvCommit(stranger.dir, { msg: 'change', who: { name: 'hooks-test', email: null } });
    pv('PV05', PUSH, stranger, 20, { extra: says('4 hits', 'author (email: ', 'author (identity: ', 'committer (email: ') });
    const empty = pvPolicy('no-ids', { identities: [] });
    cliCase('PV06a', 'CLI, identities empty, PV05 repository: no identity hit, the notice, the email hits stay', () => {
      const r = cli(stranger, ['--json'], { policy: empty });
      const o = json(r);
      if (!o) return `stdout not JSON: ${r.out}`;
      if (o.hits.some((h) => h.class === 'identity')) return 'an identity hit with the class off';
      if (!r.err.includes('privacy-scan: privacy.identities is empty')) return `no notice: ${r.err}`;
      return (r.code === 1 && o.hits.filter((h) => h.class === 'email').length === 2) || `exit ${r.code}, ${JSON.stringify(o.hits)}`;
    });
    const placeholderId = pvRepo('placeholder-id', [{ msg: 'change', who: { name: 'someone-else', email: `x${AT}example.invalid` } }]);
    pv('PV06b', PUSH, placeholderId, 20, { extra: says('(identity: ') });
    pv('PV06c', PUSH, placeholderId, 'allow', { policy: empty, label: 'identities empty' });

    // PV07-PV08, PV26: commit by commit; only the target remote and hatchery count as published.
    const netDiff = pvRepo('net-diff', [line('docs/n.md', 'clean'), line('docs/n.md', `see C:/${U}/${SEG}/x`), line('docs/n.md', 'clean again')]);
    pv('PV07', PUSH, netDiff, 20, { extra: says('1 hit: ', `${netDiff.shas[1].slice(0, 7)} docs/n.md:1 (home: `) });
    const onBase = pvRepo('on-base', [line('docs/b.md', `see C:/${U}/${SEG}/x`)]);
    must(scratch, ['init', '-q', '--bare', `${onBase.dir}-hatchery.git`]);
    must(onBase.dir, ['remote', 'add', 'hatchery', `${onBase.dir}-hatchery.git`]);
    must(onBase.dir, ['push', '-q', 'hatchery', 'main']);
    pvCommit(onBase.dir, line('docs/c.md', 'clean'));
    pv('PV08', PUSH, onBase, 'allow');
    const onBackup = pvRepo('on-backup', [line('docs/b.md', `see C:/${U}/${SEG}/x`)]);
    must(scratch, ['init', '-q', '--bare', `${onBackup.dir}-backup.git`]);
    must(onBackup.dir, ['remote', 'add', 'backup', `${onBackup.dir}-backup.git`]);
    must(onBackup.dir, ['push', '-q', 'backup', 'main']);
    pv('PV26', PUSH, onBackup, 20, { extra: says('docs/b.md:1 (home: ') });

    // PV09-PV16: the other classes.
    pv('PV09', PUSH, pvRepo('trailer', [{ msg: `change\n\n${'Claude-'}Session: https://example.invalid/x` }]), 20, { extra: says('message (session: ') });
    pv('PV10a', PUSH, pvRepo('claude-url', [line('a.txt', `link ${'https://'}${'claude'}.ai/code/x`)]), 20, { extra: says('a.txt:1 (session: ') });
    pv('PV10b', PUSH, pvRepo('claude-host', [line('a.txt', `plans on ${'https://'}${'claude'}.ai and claude.ai.`)]), 'allow');
    const never = pvHome('never', { 'privacy-never.txt': '# a comment\nzorblax\n' });
    pv('PV11a', PUSH, pvRepo('never-word', [line('a.txt', 'met Zorblax today')]), 20, { home: never, extra: says('a.txt:1 (word: Zorblax)') });
    pv('PV11b', PUSH, pvRepo('never-part', [line('a.txt', 'the zorblaxian way')]), 'allow', { home: never });
    let osUser = '';
    try { osUser = os.userInfo().username; } catch (_) { /* no user name: PV12 skips */ }
    // ADR 0036 item 4: the scan does not look for a user name that is on its generic list.
    const GENERIC = ['root', 'admin', 'administrator', 'user', 'username', 'guest', 'test', 'dev', 'developer', 'build', 'ci', 'runner',
      'runneradmin', 'agent', 'deploy', 'ubuntu', 'debian', 'vagrant', 'docker', 'node', 'ec2-user', 'codespace', 'vscode', 'localhost',
      'shared', 'you', 'me', 'pi', 'azureuser', 'opc', 'centos', 'fedora', 'alpine', 'cloud-user'];
    if (osUser.length >= 3 && !GENERIC.includes(osUser.toLowerCase())) {
      const own = pvRepo('os-user', [{ msg: `change by ${osUser} today` }]);
      pv('PV12a', PUSH, own, 20, { extra: says('message (word: ') });
      pv('PV12b', PUSH, own, 'allow', { home: pvHome('user-allow', { 'privacy-allow.txt': `${osUser}\n` }), label: 'user allow file' });
    } else if (selected('PV12')) { skipped++; noteGroup('PV12'); process.stdout.write('SKIP PV12 the OS user name is unreadable, shorter than 3 characters or a generic name\n'); }
    pv('PV13', PUSH, pvRepo('host', [line('a.txt', `built on ${'DESK'}TOP-AB12 last week`)]), 20, { extra: says('a.txt:1 (host: ') });
    const tagged = pvRepo('tag');
    must(tagged.dir, ['tag', '-a', 'v1', '-m', `release, questions to ${OTHER}`]);
    pv('PV14', 'git push origin v1', tagged, 20, { extra: says('tag v1 message (email: ') });
    pv('PV15', PUSH, pvRepo('dotenv', [{ files: { '.env': 'X=1\n' } }]), 20, { extra: says('file .env (secret: ') });
    const tline = JSON.stringify({ parentUuid: null, sessionId: 'x', type: 'user' });
    pv('PV16', PUSH, pvRepo('transcript', [line('log.jsonl', tline)]), 20, { extra: says('log.jsonl:1 (transcript: ') });

    // PV17-PV19, PV27: every push form and every caller.
    pv('PV17', 'git push --dry-run origin main', homeFwd, 20);
    pv('PV18', PUSH, homeFwd, 20, { agent: null, extra: noNote });
    pv('PV19', 'git push nosuch main', homeFwd, 20, { extra: says('could not read what this push sends', 'nosuch (not a configured remote)') });
    const clean = pvRepo('clean', [line('a.txt', 'nothing personal')]);
    // At balanced (POL sets no level) test 2(c) is asked since P10, and this clone has no hooks path: its state sentence.
    pv('PV27a', 'git add -A && git commit -m x && git push', clean, 20, { agent: null, extra: says('The push shares its line with `git add -A`', 'hooks path does not hold the scan') });
    pv('PV27b', 'git push', clean, 'allow', { agent: null });

    // PV20-PV22, PV32: the CLI and the pre-push hook.
    cliCase('PV20', 'CLI --json on PV07: exit 1, commits 3, one hit with its commit', () => {
      const r = cli(netDiff, ['--json']);
      const o = json(r);
      if (!o) return `stdout not JSON: ${r.out}`;
      return (r.code === 1 && o.commits === 3 && o.error === null && o.hits.length === 1 && o.hits[0].commit === netDiff.shas[1] &&
        o.hits[0].class === 'home') || `exit ${r.code}, ${r.out}`;
    });
    cliCase('PV21', 'CLI --text, two classes: exit 1, two HIT lines with <file>:<n>', () => {
      const f = path.join(scratch, 'pv-text.txt');
      fs.writeFileSync(f, `plain\nmail ${OTHER}\npath C:/${U}/${SEG}/x\n`);
      const r = cli(scratch, ['--text', f]);
      const ls = r.out.trim().split('\n');
      return (r.code === 1 && ls.length === 3 && ls[0] === `HIT email ${f}:2: ${OTHER}` && ls[1] === `HIT home ${f}:3: C:/${U}/${SEG}` &&
        ls[2] === 'privacy-scan: 2 hits in 3 lines') || `exit ${r.code}, ${JSON.stringify(r.out)}`;
    });
    cliCase('PV22', 'pre-push hook through git push: refused on PV01, the remote unchanged; a clean push goes', () => {
      const p = [];
      for (const [repo, want] of [[pvRepo('hook-hit', [line('docs/a.md', `see C:/${U}/${SEG}/proj`)]), 'refused'], [pvRepo('hook-clean', [line('a.txt', 'ok')]), 'pushed']]) {
        const hooks = path.join(repo.dir, '.claude', 'hooks');
        fs.mkdirSync(path.join(hooks, 'git'), { recursive: true });
        for (const f of ['privacy-scan.js', 'policy.js']) fs.copyFileSync(path.join(HOOKS, f), path.join(hooks, f));
        fs.copyFileSync(path.join(HOOKS, 'git', 'pre-push'), path.join(hooks, 'git', 'pre-push'));
        fs.chmodSync(path.join(hooks, 'git', 'pre-push'), 0o755);
        must(repo.dir, ['config', 'core.hooksPath', '.claude/hooks/git']);
        const before = must(scratch, ['--git-dir', `${repo.dir}-origin.git`, 'rev-parse', 'main']);
        const r = pvGit(repo.dir, ['push', 'origin', 'main'], null, envWith({ HOOK_POLICY_FILE: POL, HOME: guardHome, USERPROFILE: guardHome }));
        const after = must(scratch, ['--git-dir', `${repo.dir}-origin.git`, 'rev-parse', 'main']);
        if (want === 'refused' && !(r.status !== 0 && after === before && r.stderr.includes('HIT home'))) p.push(`hit: exit ${r.status}, ${JSON.stringify(r.stderr)}`);
        if (want === 'pushed' && !(r.status === 0 && after === repo.shas[0])) p.push(`clean: exit ${r.status}, ${r.stderr.trim()}`);
      }
      return p.length === 0 || p.join('; ');
    });
    cliCase('PV32', 'CLI --pre-push: a remote sha bounds the range (a hit at it passes, one after it is denied)', () => {
      const two = pvRepo('pre-push-range', [line('docs/a.md', `see C:/${U}/${SEG}/a`), line('docs/b.md', `see C:/${U}/${SEG}/b`)]);
      const [a, b] = two.shas;
      const zero = '0'.repeat(40);
      const url = `${two.dir}-origin.git`;
      const r1 = cli(two, ['--pre-push', 'origin', url], { input: `refs/heads/main ${b} refs/heads/main ${a}\n` });
      const o1 = r1.out.trim().split('\n');
      const r2 = cli(two, ['--pre-push', 'origin', url], { input: `refs/heads/main ${b} refs/heads/main ${b}\n` });
      const r3 = cli(two, ['--pre-push', 'origin', url], { input: `(delete) ${zero} refs/heads/old ${a}\n` });
      if (!(r1.code === 1 && o1.length === 2 && o1[0].startsWith(`HIT home ${b.slice(0, 7)} docs/b.md:1`) && o1[1] === 'privacy-scan: 1 hits in 1 commits')) return `after a: exit ${r1.code}, ${r1.out}`;
      if (!(r2.code === 0 && r2.out === 'privacy-scan: clean, 0 commits\n')) return `at b: exit ${r2.code}, ${r2.out}`;
      return (r3.code === 0 && r3.out === 'privacy-scan: clean, 0 commits\n') || `deletion: exit ${r3.code}, ${r3.out}`;
    });

    // PV23: malformed privacy keys deny every git command, as any malformed policy does.
    guardCase('PV23a', { command: 'git status', policy: scratchPolicy('pv-glob', { privacy: { allow: ['a*'] } }), policyName: 'allow glob' }, 'policy');
    guardCase('PV23b', { command: 'git status', policy: scratchPolicy('pv-noemail', { privacy: { identities: [{ name: 'x' }] } }), policyName: 'identity without email' }, 'policy');

    // PV24-PV25: the slug spellings, and what is not one.
    pv('PV24a', PUSH, pvRepo('slug-home', [line('a.txt', `under -home-${SEG}-proj now`)]), 20, { extra: says('a.txt:1 (home: ') });
    pv('PV24b', PUSH, pvRepo('slug-mac', [line('a.txt', `-${U}-${SEG}-proj`)]), 20, { extra: says('a.txt:1 (home: ') });
    pv('PV25', PUSH, pvRepo('slug-not', [{ files: { 'a.txt': [`run --home-dir=${SEG}-x`, `xC--${U}-${SEG}-y`,
      `the slug is written C--${U}-<seg>- or -home-<seg>-`].join('\n') + '\n' } }]), 'allow');

    // PV28-PV29: identity addresses in content, and what each allow list lifts.
    const ids = pvPolicy('ids', { identities: [PV_ID, { name: 'hooks-test', email: OTHER }, { name: 'hooks-test', email: NOREPLY }] });
    pv('PV28a', PUSH, pvRepo('id-content', [line('a.txt', `mail ${OTHER}`)]), 20, { policy: ids, extra: says('a.txt:1 (email: ') });
    pv('PV28b', PUSH, pvRepo('id-committer', [{ msg: 'change', who: { name: 'hooks-test', email: OTHER } }]), 'allow', { policy: ids });
    pv('PV28c', PUSH, pvRepo('id-noreply', [line('a.txt', `mail ${NOREPLY}`)]), 'allow', { policy: ids });
    const mailHome = pvHome('mail-allow', { 'privacy-allow.txt': `${OTHER}\n` });
    cliCase('PV29a', 'user allow file holding an email: no lift, and a notice', () => {
      const r = cli(mailBad, [], { home: mailHome });
      return (r.code === 1 && r.out.startsWith('HIT email ') && r.err.includes('privacy-allow.txt lifts only word, host and home hits')) ||
        `exit ${r.code}, ${r.out} ${r.err}`;
    });
    pv('PV29b', PUSH, mailBad, 'allow', { policy: pvPolicy('mail-allow', { allow: [OTHER] }), label: 'privacy.allow' });

    // PV30: an unreadable never file denies the push, never other git commands.
    const brokenHome = pvHome('never-dir', { 'privacy-never.txt': PV_DIR });
    pv('PV30a', PUSH, clean, 20, { home: brokenHome, extra: says('could not read what this push sends', 'privacy-never.txt') });
    pv('PV30b', 'git status', clean, 'allow', { home: brokenHome });

    // PV31: secrets only in their full shapes.
    pv('PV31a', PUSH, pvRepo('akia', [line('a.txt', `key ${'AK'}IA${'ABCDEFGH'}IJKLMNOP end`)]), 20, { extra: (d) => (says('a.txt:1 (secret: ')(d) === true ? lacks('IJKLMNOP')(d) : says('a.txt:1 (secret: ')(d)) });
    pv('PV31b', PUSH, pvRepo('akia-prose', [line('a.txt', `the ${'AK'}IA prefix, and ${'tok'}en = "some text here"`)]), 'allow');

    // PV33: a \n escape in source text is not an address's user part; the address after one is still read.
    pv('PV33a', PUSH, pvRepo('escape-import', [line('a.js', 'const t = "Write\\n@x.md\\n";')]), 'allow');
    pv('PV33b', PUSH, pvRepo('escape-addr', [line('a.js', `const t = "to:\\n${OTHER}";`)]), 20, { extra: says(`(email: ${OTHER})`) });

    // PV34: more places a path starts (review of 5f82800): after a backslash, a comma or a >, and the WSL share.
    pv('PV34a', PUSH, pvRepo('slug-backslash', [line('a.txt', `~\\.claude\\projects\\C--${U}-${SEG}-x`)]), 20, { extra: says('a.txt:1 (home: ') });
    pv('PV34b', PUSH, pvRepo('wsl', [line('a.txt', `open \\\\wsl$\\Ubuntu\\home\\${SEG}\\x`)]), 20, { extra: says('a.txt:1 (home: ') });
    pv('PV34c', PUSH, pvRepo('comma', [line('a.txt', `a,/home/${SEG}/x`)]), 20, { extra: says('a.txt:1 (home: ') });
    pv('PV34d', PUSH, pvRepo('redirect', [line('a.txt', `echo x >/home/${SEG}/x`)]), 20, { extra: says('a.txt:1 (home: ') });
    // PV35: a path with a space prints without git's trailing tab.
    pv('PV35', PUSH, pvRepo('spaced', [line('my notes.md', `see C:/${U}/${SEG}/x`)]), 20, { extra: says(' my notes.md:1 (home: ') });
    // PV36: git push <remote> tag <name> sends refs/tags/<name>.
    const tagWord = pvRepo('tag-word');
    must(tagWord.dir, ['tag', '-a', 'v9', '-m', `release, questions to ${OTHER}`]);
    pv('PV36', 'git push origin tag v9', tagWord, 20, { extra: says('tag v9 message (email: ') });
    // PV37: a listed identity's address passes in an added line of .claude/hooks/policy.json, which
    // declares it, and in no other file (PV28a is plain content). The line is a whole privacy section:
    // rule 20 scans the scratch repository, which is not the guard's, under that file's section alone.
    const idLine = JSON.stringify({ privacy: { identities: [PV_ID, { name: 'hooks-test', email: OTHER }] } });
    pv('PV37a', PUSH, pvRepo('id-policy', [line('.claude/hooks/policy.json', idLine)]), 'allow', { policy: ids });
    pv('PV37b', PUSH, pvRepo('id-policy-other', [line('.claude/policy.json', idLine)]), 20,
      { policy: ids, extra: says('.claude/policy.json:1 (email: ') });

    // PV38-PV41: only what a remote confirms it holds bounds the range (ls-remote, or git's
    // pre-push lines), never a local remote-tracking ref.
    const zero = '0'.repeat(40);
    const lastLine = (r) => r.out.trim().split('\n').pop();
    // PV38, the reproduction: origin pointed at a fresh empty repository, its old origin/main kept.
    const stale = pvRepo('stale', [line('docs/a.md', `see C:/${U}/${SEG}/a`)]);
    must(stale.dir, ['push', '-q', 'origin', 'main']);
    must(scratch, ['init', '-q', '--bare', `${stale.dir}-empty.git`]);
    must(stale.dir, ['remote', 'set-url', 'origin', `${stale.dir}-empty.git`]);
    const staleKept = pvGit(stale.dir, ['rev-parse', 'refs/remotes/origin/main']).stdout.trim() === stale.shas[0];
    pv('PV38a', PUSH, stale, 20, { extra: says('docs/a.md:1 (home: ') });
    cliCase('PV38b', 'CLI, origin replaced by an empty repository, stale origin/main kept: every commit scanned', () => {
      const o = json(cli(stale, ['--json']));
      return (staleKept && o && o.commits === 2 && o.hits.length === 1) || `stale ref kept ${staleKept}, ${JSON.stringify(o)}`;
    });
    cliCase('PV38c', 'CLI --pre-push to the empty repository: every commit scanned', () => {
      const r = cli(stale, ['--pre-push', 'origin', `${stale.dir}-empty.git`], { input: `refs/heads/main ${stale.shas[0]} refs/heads/main ${zero}\n` });
      return (r.code === 1 && lastLine(r) === 'privacy-scan: 1 hits in 2 commits') || `exit ${r.code}, ${r.out} ${r.err}`;
    });
    // PV39: an up-to-date remote: a hit it already holds is not scanned again, in every form,
    // including a new branch (git's remote sha all zeros) whose history the remote holds elsewhere.
    const current = pvRepo('current', [line('docs/a.md', `see C:/${U}/${SEG}/a`)]);
    must(current.dir, ['push', '-q', 'origin', 'main']);
    const next = pvCommit(current.dir, line('docs/b.md', 'clean'));
    const curUrl = `${current.dir}-origin.git`;
    pv('PV39a', PUSH, current, 'allow');
    cliCase('PV39b', 'CLI on an up-to-date remote: only the new commit', () => {
      const r = cli(current, ['--json']);
      const o = json(r);
      return (r.code === 0 && o && o.commits === 1) || `exit ${r.code}, ${r.out}`;
    });
    cliCase('PV39c', 'CLI --pre-push, an update and a new branch: only the new commit', () => {
      const r1 = cli(current, ['--pre-push', 'origin', curUrl], { input: `refs/heads/main ${next} refs/heads/main ${current.shas[0]}\n` });
      const r2 = cli(current, ['--pre-push', 'origin', curUrl], { input: `refs/heads/feat ${next} refs/heads/feat ${zero}\n` });
      if (!(r1.code === 0 && lastLine(r1) === 'privacy-scan: clean, 1 commits')) return `update: exit ${r1.code}, ${r1.out} ${r1.err}`;
      return (r2.code === 0 && lastLine(r2) === 'privacy-scan: clean, 1 commits') || `new branch: exit ${r2.code}, ${r2.out} ${r2.err}`;
    });
    // PV40: a remote that cannot be asked is "cannot compute" for the guard and the CLI, never a
    // pass; --pre-push falls back to git's remote shas alone (only wider), with a notice, so a
    // push whose credential git asked for at a terminal is not blocked.
    const gone = pvRepo('gone', [line('a.txt', 'nothing personal')]);
    must(gone.dir, ['remote', 'set-url', 'origin', `${gone.dir}-missing.git`]);
    pv('PV40a', PUSH, gone, 20, { extra: says('could not read what this push sends', 'for its refs') });
    cliCase('PV40b', 'CLI, unreachable remote: exit 2 with the cannot line', () => {
      const r = cli(gone, []);
      return (r.code === 2 && r.out === '' && r.err.includes('privacy-scan: cannot ask ')) || `exit ${r.code}, ${r.out} ${r.err}`;
    });
    cliCase('PV40c', '--pre-push, unreachable URL: bounded by git\'s shas alone, every commit scanned, a notice', () => {
      const r = cli(gone, ['--pre-push', 'origin', `${gone.dir}-missing.git`], { input: `refs/heads/main ${gone.shas[0]} refs/heads/main ${zero}\n` });
      return (r.code === 0 && lastLine(r) === 'privacy-scan: clean, 2 commits' &&
        r.err.includes('privacy-scan: origin is bounded only by git\'s remote shas this time: cannot ask ')) || `exit ${r.code}, ${r.out} ${r.err}`;
    });
    // PV41: hatchery is confirmed the same way: replaced by an empty repository, its stale
    // hatchery/main bounds nothing; one that cannot be asked bounds nothing, with a notice.
    const staleBase = pvRepo('stale-base', [line('docs/b.md', `see C:/${U}/${SEG}/x`)]);
    must(scratch, ['init', '-q', '--bare', `${staleBase.dir}-hatchery.git`]);
    must(staleBase.dir, ['remote', 'add', 'hatchery', `${staleBase.dir}-hatchery.git`]);
    must(staleBase.dir, ['push', '-q', 'hatchery', 'main']);
    must(scratch, ['init', '-q', '--bare', `${staleBase.dir}-hatchery-empty.git`]);
    must(staleBase.dir, ['remote', 'set-url', 'hatchery', `${staleBase.dir}-hatchery-empty.git`]);
    pv('PV41a', PUSH, staleBase, 20, { extra: says('docs/b.md:1 (home: ') });
    cliCase('PV41b', 'CLI, hatchery unreachable: the hit is scanned, and a notice', () => {
      must(staleBase.dir, ['remote', 'set-url', 'hatchery', `${staleBase.dir}-hatchery-missing.git`]);
      const r = cli(staleBase, []);
      return (r.code === 1 && r.out.includes('docs/b.md:1') && r.err.includes('privacy-scan: the hatchery remote bounds nothing this time: cannot ask ')) ||
        `exit ${r.code}, ${r.out} ${r.err}`;
    });
    // PV42: --list prints the range the scan reads (pusher check 6 takes it from there).
    cliCase('PV42', 'CLI --list: PV38\'s every commit, PV39\'s new commit only, one sha per line', () => {
      const all = pvGit(stale.dir, ['rev-list', '--reverse', 'HEAD']).stdout;
      const r1 = cli(stale, ['--list']);
      const o = json(cli(stale, ['--json']));
      if (!(r1.code === 0 && r1.out === all && o && o.commits === all.trim().split('\n').length)) return `PV38: exit ${r1.code}, ${JSON.stringify(r1.out)} vs ${JSON.stringify(all)}`;
      const r2 = cli(current, ['--list']);
      return (r2.code === 0 && r2.out === `${next}\n`) || `PV39: exit ${r2.code}, ${JSON.stringify(r2.out)} ${r2.err}`;
    });
    // PV43: push.default=matching sends each local branch the remote has, by ls-remote, not by a
    // local tracking ref (here deleted, as a clone that never fetched the branch has none).
    const matching = pvRepo('matching');
    must(matching.dir, ['checkout', '-q', '-b', 'side']);
    pvCommit(matching.dir, line('docs/s.md', 'clean'));
    must(matching.dir, ['push', '-q', 'origin', 'side']);
    pvCommit(matching.dir, line('docs/s.md', `see C:/${U}/${SEG}/s`));
    must(matching.dir, ['checkout', '-q', 'main']);
    must(matching.dir, ['update-ref', '-d', 'refs/remotes/origin/side']);
    must(matching.dir, ['config', 'push.default', 'matching']);
    pv('PV43', 'git push', matching, 20, { extra: says('docs/s.md:1 (home: ') });
    // PV44: a remote whose tips this clone lacks gets a notice (a fetch would bound the range).
    const behind = pvRepo('behind');
    const other = path.join(scratch, 'pv-behind-other');
    must(scratch, ['clone', '-q', '-b', 'main', `${behind.dir}-origin.git`, other]);
    pvCommit(other, line('x.txt', 'elsewhere'));
    must(other, ['push', '-q', 'origin', 'main']);
    pvCommit(behind.dir, line('a.txt', 'here'));
    cliCase('PV44', 'CLI, the remote holds a tip not fetched here: the notice', () => {
      const r = cli(behind, []);
      return (r.code === 0 && r.err.includes('privacy-scan: 1 tips of origin are not here; fetch it to bound the range')) || `exit ${r.code}, ${r.out} ${r.err}`;
    });
    // PV45: a URL in a message loses its userinfo up to the last @ before the host.
    cliCase('PV45', 'shown() strips userinfo whose password holds an @', () => {
      const { shown } = require(path.join(HOOKS, 'privacy-scan.js'));
      const pw = 'p' + AT + 'ss';
      const got = [shown(`https://alice:${pw}${AT}h/x`), shown(`https://tok${AT}h/x`), shown('https://h/x'), shown(`git${AT}h:x`)];
      const want = ['https://h/x', 'https://h/x', 'https://h/x', `git${AT}h:x`];
      return JSON.stringify(got) === JSON.stringify(want) || JSON.stringify(got);
    });

    // PV46: a Claude-Session trailer whose value is one claude.ai link passes in a commit message's
    // trailer block (ADR 0020); the link anywhere else stays a session hit.
    const KEY = `${'Claude-'}Session:`;
    const LINK = `${'https://'}${'claude'}.ai/code/session_01AbC`;
    const COAUTH = `Co-Authored-By: Claude <noreply${AT}anthropic.com>`;
    pv('PV46a', PUSH, pvRepo('trailer-ok', [{ msg: `change\n\nwhy it changed\n\n${COAUTH}\n${KEY} ${LINK}` }]), 'allow');
    pv('PV46b', PUSH, pvRepo('trailer-line', [line('a.txt', `${KEY} ${LINK}`)]), 20, { extra: says('a.txt:1 (session: ') });
    pv('PV46c', PUSH, pvRepo('trailer-body', [{ msg: `change\n\n${KEY} ${LINK}\n\nmore text` }]), 20, { extra: says('message (session: ') });
    pv('PV46d', PUSH, pvRepo('trailer-prose', [{ msg: `change\n\nsee ${LINK} for it\n${KEY} ${LINK}` }]), 20, { extra: says('message (session: ') });
    pv('PV46e', PUSH, pvRepo('trailer-subject', [{ msg: `${KEY} ${LINK}` }]), 20, { extra: says('message (session: ') });
    pv('PV46f', PUSH, pvRepo('trailer-extra', [{ msg: `change\n\n${KEY} ${LINK} and more` }]), 20, { extra: says('message (session: ') });
    pv('PV46g', PUSH, pvRepo('trailer-link-body', [{ msg: `change\n\nsee ${LINK}\n\n${KEY} ${LINK}` }]), 20, { extra: says('1 hit: ', 'message (session: ') });

    // PV47: GitHub's web-flow committer passes as committer, never as author or tagger; its address
    // passes in text like the Anthropic noreply one.
    const GH = { name: 'GitHub', email: `noreply${AT}github.com` };
    const webMerge = pvRepo('gh-committer');
    fs.writeFileSync(path.join(webMerge.dir, 'a.txt'), 'merged\n');
    must(webMerge.dir, ['add', '-A']);
    const wm = pvGit(webMerge.dir, ['commit', '-q', '-m', 'Merge pull request'], null,
      envWith({ GIT_COMMITTER_NAME: GH.name, GIT_COMMITTER_EMAIL: GH.email }));
    if (wm.status !== 0) { process.stderr.write(`test-hooks: PV47 commit failed: ${wm.stderr}\n`); process.exit(2); }
    pv('PV47a', PUSH, webMerge, 'allow');
    const ghAuthor = pvRepo('gh-author');
    pvCommit(ghAuthor.dir, { msg: 'change', who: GH });
    pv('PV47b', PUSH, ghAuthor, 20, { extra: (d) => (says('1 hit: ', 'author (identity: ')(d) === true ? lacks('committer (')(d) : says('author (identity: ')(d)) });
    const ghTag = pvRepo('gh-tagger');
    must(ghTag.dir, ['tag', '-a', 'v2', '-m', 'release'], GH);
    pv('PV47c', 'git push origin v2', ghTag, 20, { extra: says('tag v2 tagger (identity: ') });
    pv('PV47d', PUSH, pvRepo('gh-text', [{ msg: `change\n\nmerged by ${GH.email}`, files: { 'a.txt': `committer ${GH.email}\n` } }]), 'allow');

    // PV49: the never file of a clone (ADR 0031 section 4): privacy-never.txt in the git common dir of
    // the repository scanned adds word literals; its literals alone pass on the name token of a
    // full-grammar Carry-back:, Carry-back declined: or Base-idea: line, any line of the commit
    // message, the subject included.
    const CLONE_LIT = 'Quor' + 'vane';
    const NEVER_FILE = 'privacy-never.txt';
    const cloneNever = (repo, text) => { fs.writeFileSync(path.join(repo.dir, '.git', NEVER_FILE), text); return repo; };
    const neverRepo = (name, commits) => cloneNever(pvRepo(`never-${name}`, commits), `# this clone\n${CLONE_LIT.toLowerCase()}\n`);
    const SHA40 = '0123456789abcdef'.repeat(3).slice(0, 40);
    const msgWith = (l) => ({ msg: `change\n\n${l}\n${COAUTH}` });
    pv('PV49a', PUSH, neverRepo('added', [line('a.txt', `met ${CLONE_LIT} today`)]), 20, { extra: says(`a.txt:1 (word: ${CLONE_LIT})`) });
    pv('PV49b', PUSH, pvRepo('never-none', [line('a.txt', `met ${CLONE_LIT} today`)]), 'allow', { label: 'no never file' });
    const neverMain = neverRepo('wt-main');
    const neverWt = path.join(scratch, 'pv-never-wt');
    must(neverMain.dir, ['worktree', 'add', '-q', '-b', 'wtb', neverWt]);
    pvCommit(neverWt, line('a.txt', `met ${CLONE_LIT} today`));
    pv('PV49c', 'git push origin wtb', { dir: neverWt }, 20, { label: 'linked worktree', extra: says(`a.txt:1 (word: ${CLONE_LIT})`) });
    pv('PV49d', PUSH, neverRepo('base-idea', [msgWith(`Base-idea: ${CLONE_LIT} docs/ideas/x.md`)]), 'allow');
    pv('PV49e', PUSH, neverRepo('landing', [msgWith(`Carry-back: ${CLONE_LIT} carry-back/fix at ${SHA40}`)]), 'allow');
    pv('PV49f', PUSH, neverRepo('decline', [msgWith(`Carry-back declined: ${CLONE_LIT} carry-back/fix at ${SHA40}: not needed`)]), 'allow');
    const oneWord = (m) => says('1 hit: ', `message (word: ${m})`);
    pv('PV49g', PUSH, neverRepo('slug', [msgWith(`Carry-back: ${CLONE_LIT} carry-back/${CLONE_LIT.toLowerCase()}-fix at ${SHA40}`)]), 20,
      { extra: oneWord(CLONE_LIT.toLowerCase()) });
    pv('PV49h', PUSH, neverRepo('reason', [msgWith(`Carry-back declined: ${CLONE_LIT} carry-back/fix at ${SHA40}: ${CLONE_LIT} asked`)]), 20,
      { extra: oneWord(CLONE_LIT) });
    // A send commit's subject, `Carry-back: <what changed>`, is not the landing grammar.
    pv('PV49i', PUSH, neverRepo('subject', [{ msg: `Carry-back: ${CLONE_LIT} tightens the scan` }]), 20, { extra: oneWord(CLONE_LIT) });
    pv('PV49j', PUSH, neverRepo('partial', [msgWith(`Base-idea: ${CLONE_LIT} docs/other/x.md`)]), 20, { extra: oneWord(CLONE_LIT) });
    pv('PV49k', PUSH, neverRepo('short-sha', [msgWith(`Carry-back: ${CLONE_LIT} carry-back/fix at abc123`)]), 20, { extra: oneWord(CLONE_LIT) });
    pv('PV49l', PUSH, neverRepo('body', [{ msg: `Base ideas filed\n\nBase-idea: ${CLONE_LIT} docs/ideas/x.md\n\n${COAUTH}` }]), 'allow');
    // The shapes the carry-back skill writes: the landing line in the body paragraph above the
    // trailers; the decline as the whole subject, its reason still scanned; a prefix-only body line hits.
    pv('PV49s', PUSH, neverRepo('landing-real', [{ msg: `Tighten the scan\n\nWhy it changed.\nCarry-back: ${CLONE_LIT} carry-back/fix at ${SHA40}\n\n${COAUTH}` }]), 'allow');
    pv('PV49t', PUSH, neverRepo('decline-real', [{ msg: `Carry-back declined: ${CLONE_LIT} carry-back/fix at ${SHA40}: not needed` }]), 'allow');
    pv('PV49u', PUSH, neverRepo('decline-reason', [{ msg: `Carry-back declined: ${CLONE_LIT} carry-back/fix at ${SHA40}: ${CLONE_LIT} asked` }]), 20,
      { extra: oneWord(CLONE_LIT) });
    pv('PV49w', PUSH, neverRepo('decline-prefix', [{ msg: `Carry-back declined: ${CLONE_LIT} is a project we no longer track` }]), 20,
      { extra: oneWord(CLONE_LIT) });
    pv('PV49v', PUSH, neverRepo('prefix-body', [{ msg: `Tighten the scan\n\nCarry-back: ${CLONE_LIT} carry-back/fix\n\n${COAUTH}` }]), 20, { extra: oneWord(CLONE_LIT) });
    // A literal of the machine's list (here ~/.claude/privacy-never.txt) is never lifted.
    pv('PV49m', PUSH, pvRepo('never-machine', [msgWith('Base-idea: zorblax docs/ideas/x.md')]), 20, { home: never, extra: oneWord('zorblax') });
    const neverBroken = pvRepo('never-broken');
    fs.mkdirSync(path.join(neverBroken.dir, '.git', NEVER_FILE));
    pv('PV49n', PUSH, neverBroken, 20, { extra: says('could not read what this push sends', NEVER_FILE) });
    cliCase('PV49o', 'CLI, the clone never file unreadable: exit 2 and the cannot line', () => {
      const cd = must(neverBroken.dir, ['rev-parse', '--path-format=absolute', '--git-common-dir']);
      const r = cli(neverBroken, []);
      return (r.code === 2 && r.err.includes(`privacy-scan: cannot read ${cd}/${NEVER_FILE} (EISDIR)`)) || `exit ${r.code}, ${r.err}`;
    });
    const neverText = cloneNever(pvRepo('never-text'), `${CLONE_LIT}\nab\n`);
    fs.writeFileSync(path.join(neverText.dir, 'n.txt'), `met ${CLONE_LIT}\n`);
    cliCase('PV49p', 'CLI --text in a clone with a never file: the word hit, the short line notice', () => {
      const r = cli(neverText, ['--text', 'n.txt']);
      return (r.code === 1 && r.out.includes(`HIT word n.txt:1: ${CLONE_LIT}`) &&
        r.err.includes('privacy-scan: a privacy-never.txt line of this clone is shorter than 3 characters and is skipped')) || `exit ${r.code}, ${r.out} ${r.err}`;
    });

    // ---- PV50-PV58, GW18-GW19, GL20-GL29: ADR 0036 and its sibling, section 8 (the scan refuses what is
    // personal). Samples are built from pieces; hosts and addresses use reserved or placeholder values.
    const DT = 'DESK' + 'TOP';
    const LT = 'LAP' + 'TOP';
    const WN = 'W' + 'IN';
    const lo = (s) => s.toLowerCase();
    const capd = (s) => s[0] + s.slice(1).toLowerCase();
    const IP = '192.0.2.7';
    let textN = 0;
    const textFile = (text) => { const f = path.join(scratch, `pv36-${++textN}.txt`); fs.writeFileSync(f, text); return f; };
    const outOf = (r) => `exit ${r.code}, stdout ${JSON.stringify(r.out)}, stderr ${JSON.stringify(r.err)}`;
    const scanText = (text, o) => { const f = textFile(`${text}\n`); const r = cli((o && o.cwd) || scratch, ['--text', f], o); r.f = f; return r; };
    const passCase = (id, label, text, o) => cliCase(id, label, () => { const r = scanText(text, o); return r.code === 0 || outOf(r); });
    // A hit of class cls on line 1; with match, the hit shows exactly that match.
    const hitCase = (id, label, text, cls, match, o) => cliCase(id, label, () => {
      const r = scanText(text, o);
      if (r.code !== 1) return outOf(r);
      const ok = r.out.split('\n').some((l) => (match === undefined ? l.startsWith(`HIT ${cls} ${r.f}:1: `) : l === `HIT ${cls} ${r.f}:1: ${match}`));
      return ok || outOf(r);
    });
    const tabled = (prefix, rows, fn) => rows.forEach((row, i) => fn(`${prefix}${String.fromCharCode(97 + i)}`, ...row));

    // PV50: email, passing (item 1). PV50a and PV50c also pass by their all-digit last label; PV50b
    // (two numeric labels, then names) is the case that pins the IP-literal Drop.
    tabled('PV50', [
      ['a login on an IP literal', `ssh ${SEG}${AT}${IP} now`],
      ['a domain of two numeric labels and then names', `mail ${SEG}${AT}10.0.corp.internal`],
      ['a <package>@<version>', `install ${'pk'}g${AT}1.2.3 first`],
      ['a diff marker before a decorator', `-${AT}app.route("/")`],
      ['a one-letter last label', `mail ${SEG}${AT}corp.x`],
      ['a last label that holds a digit', `mail ${SEG}${AT}corp.m4a`],
      ['noreply at an ordinary domain', `mail ${'no' + 'reply'}${AT}corp.internal`],
      ['no-reply at an ordinary domain, any case', `mail ${'No-' + 'Reply'}${AT}corp.internal`],
      ['a subdomain of an example domain', `mail ${SEG}${AT}mail.example.com`],
      ['a domain ending .example', `mail ${SEG}${AT}corp.example`],
      ['a domain ending .test', `mail ${SEG}${AT}corp.test`],
      ['a domain ending .localhost', `mail ${SEG}${AT}corp.localhost`],
    ], (id, label, text) => passCase(id, `email, no hit: ${label} (0036 item 1)`, text));

    // PV51: email, still a hit.
    tabled('PV51', [
      ['a patch line\'s + before an address: the match carries no +', `+${OTHER}`, OTHER],
      ['an address under an xn-- top-level name', `mail ${SEG}${AT}corp.xn--p1ai`, undefined],
      ['a domain with one numeric label', `mail ${SEG}${AT}10.corp.internal`, undefined],
      ['an address followed by _', `mail ${OTHER}_ now`, undefined],
      ['an address followed by -', `mail ${OTHER}- now`, undefined],
      ['an address followed by _ and a letter', `mail ${OTHER}_b now`, undefined],
      ['an unlisted GitHub noreply address', `mail ${NOREPLY}`, NOREPLY],
    ], (id, label, text, match) => hitCase(id, `email, hit: ${label} (0036 item 1)`, text, 'email', match));
    // Review 1-1: the top-level label is cut at its first - as well, and a number after it reads the label before.
    hitCase('PV51j', 'email, hit: an address followed by a double hyphen and a word (0036 item 1)', `write to ${OTHER}--or call`, 'email');
    hitCase('PV51k', 'email, hit: an address followed by a hyphen and a word (0036 item 1)', `write to ${OTHER}-based team`, 'email');
    hitCase('PV51l', 'email, hit: an address followed by a dot and a number (0036 item 1)', `${OTHER}.2024 log`, 'email');
    // Word, hit: the login of <login>@<ip> from a never file, and the whole pair as a never-file line.
    const LOGIN = 'Zorb' + 'lax7';
    const loginHome = pvHome('pv36-login', { 'privacy-never.txt': `${LOGIN}\n` });
    const pairHome = pvHome('pv36-pair', { 'privacy-never.txt': `${LOGIN}${AT}${IP}\n` });
    hitCase('PV51h', 'word, hit: the login of <login>@<ip>, listed in a never file (0036 item 1)', `ssh ${LOGIN}${AT}${IP} now`, 'word', undefined, { home: loginHome });
    hitCase('PV51i', 'word, hit: the whole <login>@<ip> as a never-file line (0036 item 1)', `ssh ${LOGIN}${AT}${IP} now`, 'word', undefined, { home: pairHome });

    // PV52: host, hit (item 2). A token is judged whole; its match is the token.
    const tok = (id, label, token, text) => hitCase(id, `host, hit: ${label} (0036 item 2)`, text || `built on ${token} last week`, 'host', token);
    tabled('PV52', [
      ['desktop shape with a digit, capitals', `${DT}-AB12CDE`],
      ['desktop shape with a digit, lower case', `${lo(DT)}-ab12cde`],
      ['laptop shape with a digit, capitals', `${LT}-AB12CDEF`],
      ['laptop shape with a digit, lower case', `${lo(LT)}-ab12cdef`],
      ['win shape with a digit, capitals', `${WN}-AB12CDEFGHI`],
      ['win shape with a digit, lower case', `${lo(WN)}-ab12cdefghi`],
      ['desktop shape with no digit, capitals', `${DT}-ABCDEFG`],
      ['laptop shape with no digit, capitals', `${LT}-ABCDEFGH`],
      ['win shape with no digit, capitals', `${WN}-ABCDEFGHIJK`],
      ['a capitalised name before the marker', `Acme-${capd(DT)}`],
      ['a capitalised name after the marker', `${capd(DT)}-Acme`],
      ['capitals around the marker', `ACME-${DT}`],
    ], (id, label, token) => tok(id, label, token));
    tok('PV52m', 'after a login, a lower-case two-part token', `${lo(DT)}-box`, `ssh ${SEG}${AT}${lo(DT)}-box now`);
    tok('PV52n', 'after a login, a three-part token', `my-${lo(DT)}-box`, `ssh ${SEG}${AT}my-${lo(DT)}-box now`);
    tok('PV52o', 'after a login, a token followed by a dot and a label', `${lo(DT)}-box`, `ssh ${SEG}${AT}${lo(DT)}-box.corp.internal now`);
    tok('PV52p', 'right after <login>@, a <login>-<marker> host in lower case, the match without the login', `${SEG}-${lo(DT)}`, `ssh ${SEG}${AT}${SEG}-${lo(DT)} now`);
    // Review 1-2: a generated shape hits wherever it sits in a longer token.
    tok('PV52q', 'a generated desktop name with a suffix part', `${DT}-AB12CDE-backup`, `saved ${DT}-AB12CDE-backup.zip today`);
    tok('PV52r', 'a generated desktop name after a prefix part', `wsl-${DT}-AB12CDE`);
    tok('PV52s', 'a generated desktop name in lower case before _ and a word', `${lo(DT)}-ab12cde_log`);
    tok('PV52t', 'a generated laptop name before _ and a word', `${LT}-AB12CDEF_notes`, `open ${LT}-AB12CDEF_notes.txt now`);
    tok('PV52u', 'a generated win name with a suffix part', `${WN}-AB12CDEFGHI-share`);

    // PV53: host, pass.
    tabled('PV53', [
      ['the marker before a seven-letter lower-case word', `see ${lo(DT)}-version for it`],
      ['a lower-case two-part name that follows no login, marker first', `built on ${lo(DT)}-box`],
      ['a lower-case two-part name that follows no login, marker last', `built on box-${lo(DT)}`],
      ['a lower-case three-part compound', `built on my-${lo(DT)}-box`],
      ['a date-led slug', `notes 2026-12-07-${lo(DT)}-notes`],
      ['win before eleven lower-case letters', `${lo(WN)}-probability is a ratio`],
      ['laptop before eight lower-case letters', `${lo(LT)}-research is a topic`],
      ['desktop before seven X, a placeholder', `built on ${DT}-XXXXXXX`],
      ['laptop before eight N, a placeholder', `built on ${LT}-NNNNNNNN`],
      ['win before eleven zeros, a placeholder', `built on ${WN}-00000000000`],
      ['desktop before one character, a placeholder', `built on ${DT}-X`],
      ['the same placeholder after a login', `ssh ${SEG}${AT}${DT}-XXXXXXX now`],
      ['a lower-case placeholder after a login', `ssh ${SEG}${AT}${lo(DT)}-xxxxxxx now`],
      ['a token after an @ that follows no login (a placeholder ending >)', `ssh <name>${AT}${lo(DT)}-box now`],
      ['a token after an @ that follows no login (line start)', `${AT}${lo(DT)}-box`],
      ['the marker before a seven-letter lower-case word, inside a longer token', `see ${lo(DT)}-version-notes for it`],
    ], (id, label, text) => passCase(id, `host, no hit: ${label} (0036 item 2)`, text));

    // PV54: lift keys (item 3): the whole token lifts; the cut form lifts nothing.
    const LIFT = `${DT}-AB12CDE`;
    const liftText = `built on ${LIFT} last week`;
    const cut = 'ab12cde';
    passCase('PV54a', 'host: the whole token in privacy.allow lifts (0036 item 3)', liftText, { policy: pvPolicy('lift-token', { allow: [LIFT] }) });
    passCase('PV54b', 'host: the whole token in the user allow file lifts (0036 item 3)', liftText, { home: pvHome('pv36-lift-user', { 'privacy-allow.txt': `${LIFT}\n` }) });
    hitCase('PV54c', 'host: the cut form in privacy.allow lifts nothing (0036 item 3)', liftText, 'host', LIFT, { policy: pvPolicy('lift-cut', { allow: [cut] }) });
    hitCase('PV54d', 'host: the cut form in the user allow file lifts nothing (0036 item 3)', liftText, 'host', LIFT, { home: pvHome('pv36-cut-user', { 'privacy-allow.txt': `${cut}\n` }) });

    // PV55: generic names in home segments (item 4). privacy.allow is [] in POL, so nothing else lifts them.
    const spell = {
      drive: (n) => `see C:/${U}/${n}/proj`,
      root: (n) => `see /home/${n}/proj`,
      mac: (n) => `see /${U}/${n}/proj`,
      wsl: (n) => `see \\\\wsl$\\Ubuntu\\home\\${n}\\proj`,
      'slug of /home': (n) => `under -home-${n}-proj now`,
      'slug of /Users': (n) => `under -${U}-${n}-proj now`,
      'slug of a drive': (n) => `under C--${U}-${n}-proj now`,
    };
    Object.entries(spell).forEach(([name, fn], i) => {
      passCase(`PV55${String.fromCharCode(97 + i)}`, `home, no hit: every listed name in the ${name} spelling, in lower and upper case (0036 item 4)`,
        GENERIC.flatMap((n) => [fn(n), fn(n.toUpperCase())]).join('\n'));
    });
    passCase('PV55h', 'home, no hit: a user home with privacy.allow empty (0036 item 4)', `see C:/${U}/${'us' + 'er'}/proj`, { policy: pvPolicy('allow-empty', { allow: [] }) });
    [['i', 'a drive segment that only starts with a listed name', `see C:/${U}/${'ubuntu'}2/proj`],
      ['j', 'a root segment that only starts with a listed name', `see /home/${'test'}ing/proj`],
      ['k', 'a WSL segment that only starts with a listed name', `see \\\\wsl$\\Ubuntu\\home\\${'dev'}s\\proj`],
      ['l', 'a slug whose first part only starts with a listed name', `under -home-${'ubuntu'}x-proj now`],
    ].forEach(([k, label, text]) => hitCase(`PV55${k}`, `home, hit: ${label} (0036 item 4)`, text, 'home'));

    // PV56: machine literals. A child process replaces os.userInfo and os.hostname before the scan loads
    // (the scan has no environment seam for this; one that renames the machine would switch the class off).
    const preload = path.join(scratch, 'pv36-machine.js');
    fs.writeFileSync(preload, "const os = require('os');\nos.userInfo = () => ({ username: process.env.PV_USER });\nos.hostname = () => process.env.PV_HOST;\n");
    const OWN_USER = 'pvuser7x';
    const OWN_HOST = 'pvhost7x';
    const cliAs = (user, host, args, o) => {
      const x = o || {};
      const home = x.home || guardHome;
      const r = spawnSync(NODE, ['-r', preload, path.join(HOOKS, 'privacy-scan.js'), ...args], {
        cwd: x.cwd || scratch, input: '', encoding: 'utf8', timeout: 60000,
        env: envWith({ HOOK_POLICY_FILE: x.policy || POL, HOME: home, USERPROFILE: home, PV_USER: user, PV_HOST: host }),
      });
      return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
    };
    const asText = (user, host, text, o) => { const f = textFile(`${text}\n`); const r = cliAs(user, host, ['--text', f], o); r.f = f; return r; };
    const GENERIC_NOTICE = (src) => `privacy-scan: ${src} is a generic name and is not scanned for; to scan for it, add it to ~/.claude/privacy-never.txt`;
    const neverHome = (name, text) => pvHome(`pv36-${name}`, { 'privacy-never.txt': text });
    cliCase('PV56a', 'a listed user name (dev) is not scanned for: /dev/null passes, with the notice (0036 item 4)', () => {
      const r = asText('dev', OWN_HOST, 'echo hi > /dev/null');
      return (r.code === 0 && r.err.includes(`${GENERIC_NOTICE('the OS user name')}\n`)) || outOf(r);
    });
    cliCase('PV56b', 'the notice for a listed user name never prints the name (0036 item 4)', () => {
      const r = asText('dev', OWN_HOST, 'echo hi > /dev/null');
      const n = r.err.split('\n').find((l) => l.includes('generic name'));
      return (n !== undefined && !/\bdev\b/i.test(n)) || outOf(r);
    });
    cliCase('PV56c', 'a never-file line beats the list: user dev with dev in the owner\'s never file is a hit (0036 item 4)', () => {
      const r = asText('dev', OWN_HOST, 'met dev today', { home: neverHome('dev-owner', 'dev\n') });
      return (r.code === 1 && r.out.includes(`HIT word ${r.f}:1: dev`)) || outOf(r);
    });
    cliCase('PV56d', 'a never-file line beats the list: the same in the clone\'s never file (0036 item 4)', () => {
      const repo = cloneNever(pvRepo('pv36-dev-clone'), 'dev\n');
      const r = asText('dev', OWN_HOST, 'met dev today', { cwd: repo.dir });
      return (r.code === 1 && r.out.includes(`HIT word ${r.f}:1: dev`)) || outOf(r);
    });
    cliCase('PV56e', 'a two-letter listed name in the owner\'s never file is a hit: ci, me, pi (0036 item 4)', () => {
      const bad = [];
      for (const n of ['ci', 'me', 'pi']) {
        const r = asText(OWN_USER, OWN_HOST, `met ${n} today`, { home: neverHome(`short-${n}`, `${n}\n`) });
        if (!(r.code === 1 && r.out.includes(`HIT word ${r.f}:1: ${n}`))) bad.push(`${n}: ${outOf(r)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    cliCase('PV56f', 'a two-letter listed name in the clone\'s never file is a hit (0036 item 4)', () => {
      const repo = cloneNever(pvRepo('pv36-pi-clone'), 'pi\n');
      const r = asText(OWN_USER, OWN_HOST, 'met pi today', { cwd: repo.dir });
      return (r.code === 1 && r.out.includes(`HIT word ${r.f}:1: pi`)) || outOf(r);
    });
    cliCase('PV56g', 'a two-letter line not on the list is skipped with today\'s notice (0036 item 4)', () => {
      const r = asText(OWN_USER, OWN_HOST, 'met ab today', { home: neverHome('short-ab', 'ab\n') });
      return (r.code === 0 && r.err.includes('privacy-scan: a privacy-never.txt line is shorter than 3 characters and is skipped')) || outOf(r);
    });
    cliCase('PV56h', 'a listed host name is not scanned for, with the notice (0036 item 4)', () => {
      const r = asText(OWN_USER, 'ubuntu', 'ubuntu is a name');
      return (r.code === 0 && r.err.includes(`${GENERIC_NOTICE('the host name')}\n`)) || outOf(r);
    });
    cliCase('PV56i', 'a user name that is not listed is still scanned for (0036 item 4)', () => {
      const r = asText(OWN_USER, OWN_HOST, `met ${OWN_USER} today`);
      return (r.code === 1 && r.out.includes(`HIT word ${r.f}:1: ${OWN_USER}`)) || outOf(r);
    });
    // Review 1-3: a never-file line wins over every allow source too. The base default privacy.allow
    // (a section that sets identities only) holds user.
    const defaultAllow = scratchPolicy('pv-default-allow', Object.assign({}, HATCHERY_POLICY, { privacy: { identities: [PV_ID] } }));
    const USR = 'us' + 'er';
    const userLine = `see /home/${USR}/proj and the ${USR} said hi`;
    const userHit = (r) => (r.code === 1 && r.out.includes(`HIT word ${r.f}:1: ${USR}`)) || outOf(r);
    cliCase('PV56j', 'user user, user in the owner\'s never file, the base default privacy.allow: a word hit, not lifted (0036 item 4)', () =>
      userHit(asText(USR, OWN_HOST, userLine, { home: neverHome('user-owner', `${USR}\n`), policy: defaultAllow })));
    cliCase('PV56k', 'user in the owner\'s never file and in the user allow file: a word hit, not lifted (0036 item 4)', () =>
      userHit(asText(OWN_USER, OWN_HOST, userLine, { home: pvHome('pv36-user-both', { 'privacy-never.txt': `${USR}\n`, 'privacy-allow.txt': `${USR}\n` }) })));
    cliCase('PV56l', 'user in the clone\'s never file, the base default privacy.allow: a word hit, not lifted (0036 item 4)', () => {
      const repo = cloneNever(pvRepo('pv36-user-clone'), `${USR}\n`);
      return userHit(asText(USR, OWN_HOST, userLine, { cwd: repo.dir, policy: defaultAllow }));
    });
    cliCase('PV56m', 'a never-file line equal to the (unlisted) user name is not lifted by the user allow file (0036 item 4)', () => {
      const r = asText(OWN_USER, OWN_HOST, `met ${OWN_USER} today`, { home: pvHome('pv36-own-both', { 'privacy-never.txt': `${OWN_USER}\n`, 'privacy-allow.txt': `${OWN_USER}\n` }) });
      return (r.code === 1 && r.out.includes(`HIT word ${r.f}:1: ${OWN_USER}`)) || outOf(r);
    });

    // PV57: --message <file> (item 5), a mode for a commit message file.
    const MKEY = `${'Claude-'}Session:`;
    const MLINK = `${'https://'}${'claude'}.ai/code/session_01AbC`;
    const MOK = `change\n\nwhy it changed\n\n${COAUTH}\n${MKEY} ${MLINK}\n`;
    const cliMsg = (text, extra, o) => { const f = textFile(text); const r = cli((o && o.cwd) || scratch, ['--message', f, ...(extra || [])], o); r.f = f; return r; };
    cliCase('PV57a', '--message: a message whose last paragraph is the trailer block with one session link exits 0 (0036 item 5)', () => {
      const r = cliMsg(MOK);
      return (r.code === 0 && r.out.startsWith('privacy-scan: clean, ')) || outOf(r);
    });
    cliCase('PV57b', '--text on the same file exits 1: the trailer is still reported there (0036 item 5)', () => {
      const r = cli(scratch, ['--text', textFile(MOK)]);
      return (r.code === 1 && r.out.includes('HIT session ')) || outOf(r);
    });
    cliCase('PV57c', '--message: a session link in the body is a hit (0036 item 5)', () => {
      const r = cliMsg(`change\n\n${MKEY} ${MLINK}\n\nmore text\n`);
      return (r.code === 1 && r.out.includes(`HIT session ${r.f}:3: `)) || outOf(r);
    });
    cliCase('PV57d', '--message: a trailer line after prose in one paragraph is a hit (0036 item 5)', () => {
      const r = cliMsg(`change\n\nsee ${MLINK} for it\n${MKEY} ${MLINK}\n`);
      return (r.code === 1 && r.out.includes('HIT session ')) || outOf(r);
    });
    cliCase('PV57e', '--message: empty lines after the trailer block change nothing (0036 item 5)', () => {
      const r = cliMsg(`${MOK}\n\n\n`);
      return (r.code === 0) || outOf(r);
    });
    cliCase('PV57f', '--message: a downstream line\'s name token passes a clone literal (0036 item 5)', () => {
      const repo = neverRepo('pv36-downstream');
      const r = cliMsg(`change\n\nCarry-back: ${CLONE_LIT} carry-back/fix at ${SHA40}\n\n${COAUTH}\n`, [], { cwd: repo.dir });
      return r.code === 0 || outOf(r);
    });
    cliCase('PV57g', '--message --json prints the object: where is <file>:<n>, commit null, lines counted (0036 item 5)', () => {
      const r = cliMsg(`change\n\n${MKEY} ${MLINK}\n\nmore\n`, ['--json']);
      const o = json(r);
      if (!o) return `stdout not JSON: ${outOf(r)}`;
      return (r.code === 1 && o.commits === 5 && o.error === null && o.hits.length > 0 && o.hits.every((h) => h.class === 'session' && h.where === `${r.f}:3` && h.commit === null)) || outOf(r);
    });
    const exclude = [['--text'], ['--list'], ['--pre-push', 'origin', 'url'], ['main'], ['--remote', 'origin'], ['--no-remote']];
    cliCase('PV57h', '--message with --text, --list, --pre-push, a ref, --remote or --no-remote is a usage error that names --message (0036 item 5)', () => {
      const f = textFile(MOK);
      const bad = [];
      for (const x of exclude) {
        const args = x[0] === '--text' ? ['--message', f, '--text', f] : ['--message', f, ...x];
        const r = cli(scratch, args);
        if (!(r.code === 2 && r.out === '' && r.err.includes('--message'))) bad.push(`${x[0]}: ${outOf(r)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });

    // PV58: identity (item 6, B5). An empty privacy.identities leaves author and committer to the email class.
    const B5 = pvRepo('pv36-b5', [{ msg: 'change', who: { name: 'someone-else', email: OTHER } }]);
    cliCase('PV58a', 'identities empty: an unlisted author and committer address is still an email hit (0036 item 6)', () => {
      const r = cli(B5, ['--json'], { policy: empty });
      const o = json(r);
      if (!o) return `stdout not JSON: ${outOf(r)}`;
      const at = (w) => o.hits.some((h) => h.class === 'email' && h.where.endsWith(` ${w}`));
      return (r.code === 1 && at('author') && at('committer')) || outOf(r);
    });
    cliCase('PV58b', 'the same address listed in privacy.identities passes (0036 item 6)', () => {
      const r = cli(B5, [], { policy: pvPolicy('b5-listed', { identities: [{ name: 'someone-else', email: OTHER }] }) });
      return r.code === 0 || outOf(r);
    });

    // PV59: the userinfo of a URL that carries a password is a secret hit, any scheme, never an email hit
    // (ADR 0018 section 2, the secret row). The password is in none of the output forms: the plain lines,
    // --json, the judge's form (--json --context) and the guard's refusal. Samples are pieced, so this
    // file holds no such URL; the host is the made-up internal domain the email class reads.
    const PW = 'Fake' + 'Pass' + 'w0rd';
    const urlPw = (scheme, user, pw) => `${scheme}://${user}:${pw}${AT}git.corp.internal/r.git`;
    // Each form of one --text file: no output holds the password, one secret hit shows <scheme>://...@, no email hit.
    const pwForms = (text, pws, shownAs) => {
      const f = textFile(`${text}\n`);
      const runs = [cli(scratch, ['--text', f]), cli(scratch, ['--text', f, '--json']), cli(scratch, ['--text', f, '--json', '--context', '2'])];
      const bad = [];
      runs.forEach((r, i) => {
        const all = `${r.out}\n${r.err}`;
        if (r.code !== 1) bad.push(`form ${i}: ${outOf(r)}`);
        if (pws.some((pw) => all.includes(pw))) bad.push(`form ${i} prints the password: ${outOf(r)}`);
        if (i === 0 && !(r.out.includes(`HIT secret ${f}:1: ${shownAs}\n`) && !r.out.includes('HIT email '))) bad.push(`plain: ${outOf(r)}`);
        if (i > 0) {
          const o = json(r);
          const hits = o ? o.hits : [];
          if (!(hits.length === 1 && hits[0].class === 'secret' && hits[0].match === shownAs)) bad.push(`form ${i} hits: ${outOf(r)}`);
          if (i === 2 && !(hits.length === 1 && hits[0].matchHash === null && hits[0].context === null)) bad.push(`judge's form: ${outOf(r)}`);
        }
      });
      return bad.length === 0 || bad.join('; ');
    };
    cliCase('PV59a', 'https://<user>:<password>@: a secret hit, no email hit, the password in no output form', () =>
      pwForms(`clone ${urlPw('https', 'alice', PW)} today`, [PW], 'https://...@'));
    cliCase('PV59b', 'ssh://<user>:<password>@: a secret hit, no email hit, the password in no output form', () =>
      pwForms(`clone ${urlPw('ssh', 'deploy', PW)} today`, [PW], 'ssh://...@'));
    cliCase('PV59c', 'git+https:// with an empty user: a secret hit shown by its whole scheme, the token in no output form', () =>
      pwForms(`clone ${urlPw('git+https', '', PW)} today`, [PW], 'git+https://...@'));
    cliCase('PV59d', 'ftp:// with a password that holds an @: one secret hit, neither half of the password in any output form', () =>
      pwForms(`get ${urlPw('ftp', 'bob', `${PW}${AT}x9`)} now`, [PW, `x9${AT}git`], 'ftp://...@'));
    cliCase('PV59e', 'a password userinfo source withholds its other hits\' context: an address on the next line is withheld "secret"', () => {
      const f = textFile(`clone ${urlPw('https', 'alice', PW)}\nmail ${OTHER}\n`);
      const r = cli(scratch, ['--text', f, '--json', '--context', '2']);
      const o = json(r);
      const em = o ? o.hits.find((h) => h.class === 'email') : null;
      return (r.code === 1 && em && em.match === OTHER && em.withheld === 'secret' && em.context === null && !`${r.out}${r.err}`.includes(PW)) || outOf(r);
    });
    cliCase('PV59f', 'userinfo with no password is as before: https://<user>@ and ssh://git@ add no hit and no secret', () => {
      const r = scanText(`clone https://${SEG}${AT}git.corp.internal/r.git and ssh://git${AT}git.corp.internal/r.git`);
      return r.code === 0 || outOf(r);
    });
    pv('PV59g', PUSH, pvRepo('url-password', [line('a.txt', `clone ${urlPw('https', 'alice', PW)}`)]), 20,
      { extra: (d) => { const e = says('a.txt:1 (secret: https://...@)')(d); return e === true ? lacks(PW, 'email: ')(d) : e; } });
    // Review 1-1 (2026-12-14): a password that is wholly an expansion or a template token, or a URL whose host is
    // one of the email class's placeholder domains, is no hit; a literal password beside a placeholder user stays secret.
    const D = '$';
    [
      ['PV59h', 'a ${NAME} password after x-access-token', urlPw('https', 'x-access-token', `${D}{CI_TOKEN}`)],
      ['PV59i', 'a $NAME password after oauth2', urlPw('https', 'oauth2', `${D}CI_JOB_TOKEN`)],
      ['PV59j', 'a %NAME% password after a %NAME% user', urlPw('https', '%CI_USER%', '%CI_PASS%')],
      ['PV59k', 'a {{name}} password after a {{name}} user', urlPw('https', '{{user}}', '{{token}}')],
      ['PV59l', 'a literal password on a placeholder domain', `https://alice:${PW}${AT}git.example.com/r.git`],
    ].forEach(([id, label, url]) => passCase(id, `URL userinfo, no hit: ${label}`, `clone ${url} today`));
    cliCase('PV59m', 'a literal password beside a ${NAME} user: still a secret hit, the password in no output form', () =>
      pwForms(`clone ${urlPw('https', `${D}{CI_USER}`, PW)} today`, [PW], 'https://...@'));
    // Review 1-3: a ' is RFC 3986's sub-delim; a password holding one is read whole, so no tail prints as an address.
    const QPW = `Fake'Pass`;
    cliCase('PV59n', 'a password holding \': one secret hit, no part of the password in any output form', () =>
      pwForms(`clone ${urlPw('https', 'alice', QPW)} today`, [QPW, `Pass${AT}git`], 'https://...@'));
    // Review 1-2: a session or transcript hit prints its text with the password cut, beside the secret hit.
    const leakFree = (text, want) => {
      const f = textFile(`${text}\n`);
      const runs = [cli(scratch, ['--text', f]), cli(scratch, ['--text', f, '--json']), cli(scratch, ['--text', f, '--json', '--context', '2'])];
      const bad = [];
      runs.forEach((r, i) => {
        if (r.code !== 1 || `${r.out}\n${r.err}`.includes(PW)) bad.push(`form ${i}: ${outOf(r)}`);
        if (i > 0) {
          const o = json(r);
          const hits = o ? o.hits : [];
          if (!(want.every((cls) => hits.some((h) => h.class === cls)) && !hits.some((h) => h.class === 'email'))) bad.push(`form ${i} hits: ${outOf(r)}`);
        }
      });
      return bad.length === 0 || bad.join('; ');
    };
    const SESS = `https://alice:${PW}${AT}${'claude'}.ai/code/session_01AbC`;
    cliCase('PV59o', 'a claude.ai URL with a password: a session and a secret hit, the password in no output form', () =>
      leakFree(`see ${SESS} now`, ['session', 'secret']));
    cliCase('PV59p', 'a Claude-Session: line holding a password URL, outside a trailer block: session hits, the password in no output form', () =>
      leakFree(`${'Claude-'}Session: ${SESS}`, ['session', 'secret']));
    cliCase('PV59q', 'a transcript line holding a password URL near its start: a transcript hit, the password in no output form', () =>
      leakFree(JSON.stringify({ sessionId: urlPw('https', 'alice', PW), parentUuid: 'x' }), ['transcript', 'secret']));

    // GW18-GW19: rule 20's sentence when every hit is an identity field (item 6; sibling 6).
    const FIELDS_SENTENCE = 'not listed in the pushed repository\'s privacy.identities; nothing in the files or messages is flagged. Ask the user whether this identity may publish here. ' +
      'On yes, the main session adds it to privacy.identities in .claude/hooks/policy.json, commits that edit, and the push is run again; no agent, brief or hook grant edits the list. ' +
      'On no, the commits are re-authored first. ADR 0018.';
    // ADR 0039 P7 (section 8 item 7): the sentence is by level. At strict it is today's sentence whole and does
    // not name the identities file; at balanced (no key) it is the new text, which does.
    const gw18Strict = scratchPolicy('pv-gw18-strict', Object.assign({}, HATCHERY_POLICY,
      { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: 'strict' }), privacy: { allow: [], identities: [PV_ID] } }));
    pv('GW18a', PUSH, placeholderId, 20, { policy: gw18Strict, label: 'strict',
      extra: (d) => { const e = says('Every hit is an author, committer or tagger of what this push sends (', 'someone-else', `x${AT}example.invalid`, FIELDS_SENTENCE)(d); return e === true ? lacks('privacy-identities.txt')(d) : e; } });
    pv('GW18b', PUSH, placeholderId, 20, { label: 'balanced, no key',
      extra: (d) => { const e = says('Every hit is an author, committer or tagger of what this push sends (', 'someone-else', `x${AT}example.invalid`, 'privacy-identities.txt')(d); return e === true ? lacks(FIELDS_SENTENCE)(d) : e; } });
    pv('GW19', PUSH, pvRepo('pv36-gw-mixed', [{ msg: 'change', who: { name: 'someone-else', email: `x${AT}example.invalid` }, files: { 'a.txt': `see C:/${U}/${SEG}/x\n` } }]), 20,
      { extra: (d) => { const e = says('a.txt:1 (home: ')(d); return e === true ? lacks('Every hit is an author, committer or tagger')(d) : e; } });

    // GW20 (ADR 0039 P8b, contract 5.5 and section 8 item 8): rule 20's sentence for an `allow` hit. An outgoing commit
    // adds an entry to privacy.allow in the pushed repository's policy file; at every level the advice names the
    // route, `--allow-owner` after asking the user. The sentence's other words are not promised (section 6).
    if (selected('GW20')) {
      const GW20_ENTRY = `${'quor'}${'bit'}`;
      const GW20_CMD = 'node .claude/hooks/privacy-scan.js --allow-owner <literal> --words';
      const gw20Repo = (lv) => pvRepo(`gw20-${lv}`, [{ msg: 'change', files: { '.claude/hooks/policy.json':
        `${JSON.stringify({ git: { refusals: lv }, privacy: { allow: ['user', GW20_ENTRY], identities: [PV_ID] } }, null, 2)}\n` } }]);
      const gw20Pol = (lv) => scratchPolicy(`pv-gw20-${lv}`, Object.assign({}, HATCHERY_POLICY,
        { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: lv }), privacy: { allow: [], identities: [PV_ID] } }));
      for (const [sfx, lv] of [['a', 'strict'], ['b', 'balanced']]) {
        pv(`GW20${sfx}`, PUSH, gw20Repo(lv), 20, { policy: gw20Pol(lv), label: lv, extra: says('1 hit', GW20_CMD) });
      }
      // Changed in place by P9 Part 2 (contract section 8 item 9; the premises file, A7): at broad the owner is never asked,
      // so the advice names the judge (commit skill, judge.md) where it named --allow-owner after asking the user. Phrase
      // level: 'judge.md' is the contract's own pointer; no clause asks the user or the owner.
      pv('GW20c', PUSH, gw20Repo('broad'), 20, { policy: gw20Pol('broad'), label: 'broad',
        extra: (d) => { const e = says('1 hit', JUDGE_MARK)(d); return e === true ? (/\bask(ing)? the (user|owner)\b/i.test(d.reason) ? `the advice still asks someone: ${d.reason}` : true) : e; } });
      // Not an `allow` hit: the advice of a home hit does not send anyone to --allow-owner (passes before P8b).
      pv('GW20d', PUSH, pvRepo('gw20-home', [{ msg: 'change', files: { 'a.txt': `see C:/${U}/${SEG}/x\n` } }]), 20,
        { extra: (d) => { const e = says('a.txt:1 (home: ')(d); return e === true ? lacks(JUDGE_HERE ? '--allow-owner' : '--allow-owner <literal>')(d) : e; } });
    }

    // ADR 0039 P9 Part 2 (contract section 6 and section 8 item 9; the premises file, A1, A4 and A7): rule 20's advice on
    // hits, built by group from the hits present and the pushed repository's level. Written before the code exists.
    //   fix-only: secret, session, transcript, a never-file word, a machine-name word at strict, and at broad a field's
    //     hit (the owner's re-answer of 2026-12-14: a field is never the judge's, at any level);
    //   the judge's (commit skill, judge.md): email, host, home outside a field; at broad also a machine-name word and an
    //     allow hit;
    //   the owner's (the coordinator asks, by ADR item 6's second path): a machine-name word at balanced; below broad a
    //     field's hit beside others, and an allow hit.
    // Deny wording is not a promised surface, so every assertion is PHRASE LEVEL: the pointer 'judge.md' for the judge's
    // route; a clause that asks (a regex over "ask the user or owner", asking included) for the owner's; 'fixed first'
    // for the secret sentence (contract 4.1); a count by class read by a regex that takes "4 email", "email 4" and
    // "email: 4"; "plain" or "re-author" for the no-place fields-only advice. No fixture holds a real name: the
    // machine-name cases read the OS user name at run time, as PJ55h and PJ60 do, and skip when it is generic.
    if (['GW27', 'GW28', 'GW29'].some(selected) || !opt.only) {
      const gwN = {};
      const gwId = (p) => {
        const k = (gwN[p] = (gwN[p] || 0) + 1);
        return p + (k <= 26 ? String.fromCharCode(96 + k) : String.fromCharCode(96 + Math.floor((k - 1) / 26)) + String.fromCharCode(97 + ((k - 1) % 26)));
      };
      const ASK = /\bask(ing)? the (user|owner)\b/i;
      const asks = (d) => ASK.test(d.reason) || `the advice asks no one: ${d.reason}`;
      const noAsk = (d) => !ASK.test(d.reason) || `the advice still asks someone: ${d.reason}`;
      const judges = (d) => d.reason.includes(JUDGE_MARK) || `the advice does not point at the judge (${JUDGE_MARK}): ${d.reason}`;
      const noJudge = (d) => !['judge.md', 'no judge is installed'].some((p) => d.reason.includes(p)) || `the advice points at the judge: ${d.reason}`;
      const bothG = (...cs) => (d) => { for (const c of cs) { const e = c(d); if (e !== true) return e; } return true; };
      const countRe = (cls, k) => new RegExp(`\\b${k}\\s*[x\u00d7]?\\s*${cls}s?\\b|\\b${cls}s?\\s*[:=x\u00d7]?\\s*${k}\\b`);
      const counts = (cls, k) => (d) => countRe(cls, k).test(d.reason) || `no count of ${k} ${cls} in the advice: ${d.reason}`;
      const noCounts = (cls, k) => (d) => !countRe(cls, k).test(d.reason) || `a count of ${k} ${cls} where every hit is listed: ${d.reason}`;
      const lvPol = (lv) => scratchPolicy(`pv-p9b-${lv}`, Object.assign({}, HATCHERY_POLICY,
        { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: lv }), privacy: { allow: [], identities: [PV_ID] } }));
      const LV3 = ['strict', 'balanced', 'broad'];
      const reposMemo = {};
      const repoOf = (name, mk) => () => (reposMemo[name] || (reposMemo[name] = mk()));
      const NEV = `${'zorb'}${'lat'}`;
      const neverHome = repoOf('home-never', () => pvHome('gw27-never', { 'privacy-never.txt': `${NEV}\n` }));
      const HOST27 = `${'DESK'}${'TOP-'}AB12CD3`;
      const KEY27 = `${'gh'}${'p_'}${'A'.repeat(36)}`;
      const SESS27 = `https://${'claude'}.ai/code/session_${'AbC123'}`;
      const UNLISTED = { name: 'someone-else', email: `x${AT}example.invalid` };
      const R = {
        email: repoOf('email', () => pvRepo('gw27-email', [line('a.txt', `write to ${OTHER}`)])),
        home: repoOf('home', () => pvRepo('gw27-home', [line('a.txt', `see C:/${U}/${SEG}/x`)])),
        host: repoOf('host', () => pvRepo('gw27-host', [line('a.txt', `on ${HOST27} today`)])),
        session: repoOf('session', () => pvRepo('gw27-session', [line('a.txt', `see ${SESS27}`)])),
        never: repoOf('never', () => pvRepo('gw27-nevertxt', [line('a.txt', `the ${NEV} here`)])),
        secret: repoOf('secret', () => pvRepo('gw27-secret', [line('a.txt', `token ${KEY27}`)])),
        secretEmail: repoOf('secretEmail', () => pvRepo('gw27-secret-email', [{ files: { 'a.txt': `token ${KEY27}\n`, 'b.txt': `write to ${OTHER}\n` } }])),
        // An outgoing commit that adds an entry to the pushed repository's own policy file (the allow tripwire), at a level.
        allow: (lv, files) => repoOf(`allow-${lv}-${Object.keys(files || {}).join(',')}`, () => pvRepo(`gw27-allow-${lv}-${Object.keys(files || {}).length}`, [{ msg: 'change', files: Object.assign({ '.claude/hooks/policy.json':
          `${JSON.stringify({ git: { refusals: lv }, privacy: { allow: ['user', `${'quor'}${'bit'}`], identities: [PV_ID] } }, null, 2)}\n` }, files || {}) }]))(),
        // An unlisted author and committer, with an address in a file beside it.
        fieldAndEmail: repoOf('fieldAndEmail', () => pvRepo('gw27-field-email', [{ msg: 'change', who: UNLISTED, files: { 'a.txt': `write to ${OTHER}\n` } }])),
        fieldOnly: repoOf('fieldOnly', () => pvRepo('gw29-field', [{ msg: 'change', who: UNLISTED }])),
      };
      // The OS user name when the word class reads it (not generic, three characters or more); else null.
      let userMemo;
      const pvUser = () => {
        if (userMemo !== undefined) return userMemo;
        userMemo = null;
        let u = '';
        try { u = os.userInfo().username; } catch (_) { return userMemo; }
        if (!/^[A-Za-z0-9._+-]{3,}$/.test(u)) return userMemo;
        const f = path.join(scratch, 'gw27-user-probe.txt');
        fs.writeFileSync(f, `by ${u} today\n`);
        if (cli(scratch, ['--text', f]).out.includes('HIT word')) userMemo = u;
        return userMemo;
      };
      const SKIP_USER = 'the OS user name is generic, shorter than three characters or no address\'s user part';
      const gcase = (prefix, label, mkRepo, lv, check, o) => {
        const id = gwId(prefix);
        if (!selected(id)) return;
        const command = o && o.command ? (typeof o.command === 'function' ? o.command() : o.command) : PUSH;
        pv(id, command, mkRepo(), 20, { policy: lvPol(lv), label: `${lv}: ${label}`, home: o && o.home && o.home(), extra: check });
      };
      const userCase = (prefix, label, mkRepo, lv, check, o) => {
        const id = gwId(prefix);
        if (!selected(id)) return;
        if (!pvUser()) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} ${SKIP_USER}\n`); return; }
        // A failure's detail never carries this machine's own name: it is cut out of what the case prints.
        const masked = (d) => { const e = check(d); return e === true ? true : String(e).split(pvUser()).join('<user>'); };
        pv(id, PUSH, mkRepo(), 20, { policy: lvPol(lv), label: `${lv}: ${label}`, home: o && o.home && o.home(), extra: masked });
      };

      // GW27: the group of each hit, by level. Each cell has two cases: the group's own phrase, and the phrase of the others.
      const CELLS = [
        ['an email address', R.email, { strict: 'judge', balanced: 'judge', broad: 'judge' }],
        ['a home path', R.home, { strict: 'judge', balanced: 'judge', broad: 'judge' }],
        ['a host name', R.host, { strict: 'judge', balanced: 'judge', broad: 'judge' }],
        ['a session link', R.session, { strict: 'fix', balanced: 'fix', broad: 'fix' }],
        ['a never-file word', R.never, { strict: 'fix', balanced: 'fix', broad: 'fix' }],
      ];
      const forGroup = (group) => (group === 'judge' ? [judges, noAsk] : group === 'fix' ? [noJudge, noAsk] : [asks, noJudge]);
      const GNAME = { judge: 'the judge\'s route', fix: 'fix only', owner: 'the owner\'s route' };
      for (const [what, mk, by] of CELLS) {
        for (const lv of LV3) {
          const [own, other] = forGroup(by[lv]);
          const home = what === 'a never-file word' ? neverHome : undefined;
          gcase('GW27', `${what}: ${GNAME[by[lv]]}, the group's own phrase`, mk, lv, own, { home });
          gcase('GW27', `${what}: ${GNAME[by[lv]]}, the other groups' phrase is absent`, mk, lv, other, { home });
        }
      }
      // An allow hit: the owner's at strict and balanced (P8b's sentence stays); at broad the judge's (GW20c).
      for (const lv of ['strict', 'balanced']) {
        gcase('GW27', 'an allow entry: the owner\'s route, the clause that asks', () => R.allow(lv), lv, asks);
        gcase('GW27', 'an allow entry: the owner\'s route, no pointer at the judge', () => R.allow(lv), lv, noJudge);
      }
      // A machine-name word (this machine's user name): fix-only at strict, the owner's at balanced, the judge's at broad.
      const userRepo = repoOf('user-word', () => pvRepo('gw27-userword', [line('a.txt', `by ${pvUser()} today`)]));
      const BYWORD = { strict: 'fix', balanced: 'owner', broad: 'judge' };
      for (const lv of LV3) {
        const [own, other] = forGroup(BYWORD[lv]);
        userCase('GW27', `this machine's user name as a word: ${GNAME[BYWORD[lv]]}, the group's own phrase`, userRepo, lv, own);
        userCase('GW27', `this machine's user name as a word: ${GNAME[BYWORD[lv]]}, the other groups' phrase is absent`, userRepo, lv, other);
      }
      // Mixed groups: the judge's group comes before the owner's, and each group's phrase is present.
      const mixedBal = () => R.allow('balanced', { 'b.txt': `write to ${OTHER}\n`, 'c.txt': `see ${SESS27}\n` });
      gcase('GW27', 'an address, a session link and an allow entry: the judge\'s pointer is in the advice', mixedBal, 'balanced', judges);
      gcase('GW27', 'an address, a session link and an allow entry: the owner\'s clause is in the advice', mixedBal, 'balanced', asks);
      gcase('GW27', 'an address, a session link and an allow entry: the judge\'s pointer comes before the owner\'s clause', mixedBal, 'balanced',
        (d) => { const j = d.reason.indexOf(JUDGE_MARK); const a = d.reason.search(ASK); return (j >= 0 && a >= 0 && j < a) || `${JUDGE_MARK} at ${j}, the ask at ${a}: ${d.reason}`; });
      // A field's hit beside an address: the owner's below broad (the second path), fixed at broad (never the judge's).
      for (const lv of ['strict', 'balanced']) {
        gcase('GW27', 'an unlisted author beside an address: the judge\'s pointer for the address', R.fieldAndEmail, lv, judges);
        gcase('GW27', 'an unlisted author beside an address: the owner\'s clause for the field', R.fieldAndEmail, lv, asks);
      }
      gcase('GW27', 'an unlisted author beside an address: the judge\'s pointer for the address', R.fieldAndEmail, 'broad', judges);
      gcase('GW27', 'an unlisted author beside an address: no clause asks anyone', R.fieldAndEmail, 'broad', noAsk);
      gcase('GW27', 'an unlisted author beside an address: the field is not in the judged group', R.fieldAndEmail, 'broad',
        (d) => !/Judged \([^)]*author/.test(d.reason) || `the field is judged: ${d.reason}`);
      gcase('GW27', 'an unlisted author beside an address: the field is re-signed only with one listed identity', R.fieldAndEmail, 'broad',
        (d) => /re-sign/i.test(d.reason) && /exactly one entry/i.test(d.reason) || `no re-sign under one entry: ${d.reason}`);
      // The P9 part 2 review, 1-8: the identities file's line is offered with the push's places, which the advice names.
      gcase('GW27', 'an unlisted author beside an address: the offer of an identities line names where the push lands', R.fieldAndEmail, 'balanced',
        (d) => /this push lands at /i.test(d.reason) || `no place named with the identities line: ${d.reason}`);
      gcase('GW27', 'an unlisted author beside an address: no identities line is offered at strict', R.fieldAndEmail, 'strict',
        (d) => !d.reason.includes('privacy-identities.txt') || `an identities line offered at strict: ${d.reason}`);

      // GW28: the secret sentence (A1, contract 4.1) and the count by class when fewer hits are listed than were found.
      for (const lv of LV3) {
        gcase('GW28', 'a secret hit alone: the advice says it is fixed first', R.secret, lv, (d) => d.reason.includes('fixed first') || `no "fixed first": ${d.reason}`);
      }
      gcase('GW28', 'a secret hit beside an address, both listed: the advice says the secret is fixed first', R.secretEmail, 'balanced',
        (d) => d.reason.includes('fixed first') || `no "fixed first": ${d.reason}`);
      gcase('GW28', 'an address and no secret: the advice carries no fixed-first sentence', R.email, 'balanced',
        (d) => !d.reason.includes('fixed first') || `a "fixed first" with no secret hit: ${d.reason}`);
      const emails4 = repoOf('emails4-homes2', () => pvRepo('gw28-count', [{ files: {
        'a.txt': [1, 2, 3, 4].map((i) => `mail m${i}.${SEG}${AT}corp.internal`).join('\n') + '\n',
        'b.txt': [1, 2].map((i) => `see C:/${U}/${SEG}${i}/x`).join('\n') + '\n' } }]));
      gcase('GW28', 'six hits, three listed: the count by class gives 4 email', emails4, 'balanced', counts('email', 4));
      gcase('GW28', 'six hits, three listed: the count by class gives 2 home', emails4, 'balanced', counts('home', 2));
      const secretLast = repoOf('secret-last', () => pvRepo('gw28-hidden', [{ files: {
        'a.txt': [1, 2, 3].map((i) => `mail m${i}.${SEG}${AT}corp.internal`).join('\n') + '\n', 'z.txt': `token ${KEY27}\n` } }]));
      gcase('GW28', 'a secret hit after three listed addresses: the count by class names the secret', secretLast, 'balanced', counts('secret', 1));
      const emails3 = repoOf('emails3', () => pvRepo('gw28-three', [line('a.txt', [1, 2, 3].map((i) => `mail m${i}.${SEG}${AT}corp.internal`).join(' '))]));
      gcase('GW28', 'three hits, all listed: no count by class', emails3, 'balanced', noCounts('email', 3));
      // The coordinator's ruling: the secret sentence appears whenever any hit found is a secret, listed or not.
      gcase('GW28', 'a secret hit after three listed addresses (not listed): the advice still says it is fixed first', secretLast, 'balanced',
        (d) => d.reason.includes('fixed first') || `no "fixed first" for an unlisted secret: ${d.reason}`);

      // GW29: fields-only advice (every hit an author, committer or tagger). At broad a field is fixed, never judged (the
      // owner's re-answer of 2026-12-14): re-signed when privacy.identities holds exactly one entry, else it waits for the
      // owner's entry or line; where the push has no place it also names the plain line. Strict and balanced keep today's
      // sentence, which asks.
      gcase('GW29', 'with a place (a named remote): no pointer at the judge', R.fieldOnly, 'broad', noJudge);
      gcase('GW29', 'with a place (a named remote): no clause asks anyone', R.fieldOnly, 'broad', noAsk);
      gcase('GW29', 'with a place (a named remote): the fix is named (re-sign under one entry, else the owner\'s entry or line)', R.fieldOnly, 'broad',
        (d) => /re-sign/i.test(d.reason) && /exactly one entry/i.test(d.reason) && d.reason.includes('privacy-identities.txt') || `the fix is not named: ${d.reason}`);
      const rawPush = () => `git push ${fwd(R.fieldOnly().dir)}-origin.git main`;
      const noPlace = (label, command) => {
        const mk = R.fieldOnly;
        gcase('GW29', `${label}: no pointer at the judge`, mk, 'broad', noJudge, { command });
        gcase('GW29', `${label}: no clause asks anyone`, mk, 'broad', noAsk, { command });
        gcase('GW29', `${label}: the plain line, or re-authoring, is named`, mk, 'broad',
          (d) => /\bplain\b|re-author/i.test(d.reason) || `neither the plain line nor re-authoring is named: ${d.reason}`, { command });
      };
      noPlace('without a place (a path on the line)', rawPush);
      noPlace('without a place (the line is not plain)', 'git -c color.ui=false push origin main');
      for (const lv of ['strict', 'balanced']) {
        gcase('GW29', 'with a place: today\'s sentence, which asks the user', R.fieldOnly, lv, asks);
        gcase('GW29', 'with a place: no pointer at the judge', R.fieldOnly, lv, noJudge);
      }
      // The P9 part 2 review, 1-8: a field whose name holds a never-file word is fixed, at every level: the refusal takes
      // the hits groups (fix-only), not the fields-only question or the judge.
      const fieldNever = repoOf('fieldNever', () => pvRepo('gw29-field-never', [{ msg: 'change', who: { name: `x ${NEV}`, email: `x${AT}example.invalid` } }]));
      for (const lv of LV3) {
        gcase('GW29', 'fields only, a name holding a never-file word: fix only and re-authored, no judge and no ask', fieldNever, lv,
          bothG(noJudge, noAsk, (d) => (d.reason.includes('never-file word') && !d.reason.includes('Every hit is an author')) || `not the fix-only text: ${d.reason}`,
            (d) => /re-authored/.test(d.reason) || `no re-author step for the field: ${d.reason}`),
          { home: neverHome });
      }
    }

    // GW30 (the 2026-12-16 idea, a judge the tree may not hold): rule 20's advice where the guard's own tree has no
    // .claude/skills/commit/judge.md, as in a project whose update.exclude names the commit skill. The guard runs from a
    // copy of the hooks in a scratch repository, as PV48's does, under the policy.json beside it, once in a tree
    // without judge.md and once in a twin that holds one (a stub: the guard reads only that it exists), at each level.
    // Phrase level: without it the judged group names no judge.md and says none is installed; below broad it names
    // --allow-owner, at broad no owner route. What is refused does not change: in the tree without it a clean push
    // passes and a force push is refused, and the twins refuse the same push under the same prefix and hits.
    if (!opt.only || opt.only.startsWith('GW30') || 'GW30'.startsWith(opt.only)) {
      let gw30N = 0;
      const gw30Id = () => `GW30${String.fromCharCode(97 + gw30N++)}`;
      const gw30Tree = (lv, withJudge) => {
        const t = pvRepo(`gw30-${lv}-${withJudge ? 'judge' : 'nojudge'}`);
        const hooks = path.join(t.dir, '.claude', 'hooks');
        fs.mkdirSync(hooks, { recursive: true });
        for (const f of ['git-guard.js', 'shell-parse.js', 'policy.js', 'privacy-scan.js']) fs.copyFileSync(path.join(HOOKS, f), path.join(hooks, f));
        fs.writeFileSync(path.join(hooks, 'policy.json'), JSON.stringify(Object.assign({}, HATCHERY_POLICY,
          { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: lv }), privacy: { allow: [], identities: [PV_ID] } })));
        if (withJudge) {
          const j = path.join(t.dir, '.claude', 'skills', 'commit');
          fs.mkdirSync(j, { recursive: true });
          fs.writeFileSync(path.join(j, 'judge.md'), '# The judge\n');
        }
        fs.appendFileSync(path.join(t.dir, '.git', 'info', 'exclude'), '.claude/\n');
        return Object.assign(t, { hooks });
      };
      const NONE = 'no judge is installed in this tree';
      const gw30Both = (...cs) => (d) => { for (const c of cs) { const e = c(d); if (e !== true) return e; } return true; };
      const OWNER_ROUTE = 'privacy-scan.js --allow-owner';
      const gw30Run = (t) => {
        const input = { hook_event_name: 'PreToolUse', tool_name: 'Bash', cwd: t.dir, agent_type: 'pusher', tool_input: { command: PUSH } };
        const r = run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: undefined, GIT_GUARD_MERGED: 'task/T1', HOME: guardHome, USERPROFILE: guardHome }), t.hooks);
        return { r, d: parseDecision(r.stdout) };
      };
      for (const lv of ['strict', 'balanced', 'broad']) {
        const nj = gw30Tree(lv, false);
        const wj = gw30Tree(lv, true);
        for (const t of [nj, wj]) pvCommit(t.dir, line('b.txt', 'nothing personal'));
        pv(gw30Id(), PUSH, nj, 'allow', { hooks: nj.hooks, label: `${lv}, no judge.md: a clean push still passes` });
        pv(gw30Id(), 'git push --force origin main', nj, 1, { hooks: nj.hooks, label: `${lv}, no judge.md: a force push is still refused` });
        // Each twin's hit commit has its own sha, which the listed hit names: cut out before the two are compared.
        for (const t of [nj, wj]) t.hit = pvCommit(t.dir, line('a.txt', `write to ${OTHER}`)).slice(0, 7);
        pv(gw30Id(), PUSH, nj, 20, { hooks: nj.hooks, label: `${lv}, no judge.md: an address`,
          extra: lv === 'broad' ? gw30Both(says('a.txt:1 (email: ', NONE, 'the text is fixed.'), lacks('judge.md', OWNER_ROUTE))
            : gw30Both(says('a.txt:1 (email: ', NONE, OWNER_ROUTE), lacks('judge.md', 'judge only drafts')) });
        pv(gw30Id(), PUSH, wj, 20, { hooks: wj.hooks, label: `${lv}, judge.md present: an address`,
          extra: gw30Both(says('a.txt:1 (email: ', 'judge.md'), lacks(NONE)) });
        cliCase(gw30Id(), `${lv}: the twins refuse the same push under the same prefix and hits; only the judged sentence differs`, () => {
          const a = gw30Run(nj);
          const b = gw30Run(wj);
          if (!a.d || !b.d || a.d.decision !== 'deny' || b.d.decision !== 'deny') return `not both denied: ${a.r.stdout} | ${b.r.stdout}`;
          const head = (d, t) => d.reason.slice(0, d.reason.indexOf('Judged')).split(t.hit).join('<sha>');
          const want = `git-guard: ${PREFIX[20]}: \``;
          if (!a.d.reason.startsWith(want) || !b.d.reason.startsWith(want)) return `not rule 20: ${a.d.reason} | ${b.d.reason}`;
          return (head(a.d, nj) !== '' && head(a.d, nj) === head(b.d, wj)) || `the refusals differ before the judged sentence: ${head(a.d, nj)} | ${head(b.d, wj)}`;
        });
        // The review of 2026-12-18, 1-2: a push of another repository with its own policy file takes the alone note, which
        // names the judge's form only where the guard's tree holds the judge (each twin pushes the other).
        const JUDGE_FORM = 'The judge\'s form and --allow are run there too.';
        pv(gw30Id(), `git -C ${fwd(wj.dir)} push origin main`, nj, 20, { hooks: nj.hooks, label: `${lv}, no judge.md, the twin pushed: the alone note names no judge's form`,
          extra: gw30Both(says('privacy section alone', NONE), lacks(JUDGE_FORM, 'judge.md')) });
        pv(gw30Id(), `git -C ${fwd(nj.dir)} push origin main`, wj, 20, { hooks: wj.hooks, label: `${lv}, judge.md present, the twin pushed: the alone note names the judge's form`,
          extra: gw30Both(says('privacy section alone', JUDGE_FORM, 'judge.md'), lacks(NONE)) });
      }
    }

    // GL20-GL29: the scan's line in the deny log (item 7; sibling 7).
    const glDir = path.join(scratch, 'pv36-log');
    fs.mkdirSync(glDir, { recursive: true });
    let glN = 0;
    const glFile = () => path.join(glDir, `l${++glN}.jsonl`);
    const readJsonl = (f) => { try { return fs.readFileSync(f, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)); } catch (_) { return null; } };
    const cliLog = (cwd, args, log, o) => {
      const x = o || {};
      const home = x.home || guardHome;
      const r = spawnSync(NODE, [path.join(HOOKS, 'privacy-scan.js'), ...args], {
        cwd: cwd.dir || cwd, input: x.input || '', encoding: 'utf8', timeout: 60000,
        env: envWith({ HOOK_POLICY_FILE: POL, HOME: home, USERPROFILE: home, HOOK_DENY_LOG: log }),
      });
      return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
    };
    const HOMELINE = `see C:/${U}/${SEG}/x\n`;
    const glKeys = (e) => Object.keys(e).sort().join(' ');
    const validT = (e) => typeof e.t === 'string' && !Number.isNaN(Date.parse(e.t)) && e.t.endsWith('Z');
    const glRepo = pvRepo('pv36-gl-home', [line('docs/a.md', `see C:/${U}/${SEG}/x`)]);
    cliCase('GL20', 'the scan CLI, --text with a hit: one line with t, hook, mode, test and classes, and no match or path (0036 item 7)', () => {
      const log = glFile();
      const f = textFile(HOMELINE);
      const r = cliLog(scratch, ['--text', f], log);
      const l = readJsonl(log);
      if (r.code !== 1 || !l || l.length !== 1) return `${outOf(r)}, log ${JSON.stringify(l)}`;
      const e = l[0];
      const raw = fs.readFileSync(log, 'utf8');
      return (e.hook === 'privacy-scan' && e.mode === 'text' && e.test === 'hits' && JSON.stringify(e.classes) === '{"home":1}' &&
        glKeys(e) === 'classes hook mode t test' && validT(e) && !raw.includes(SEG) && !raw.includes(f)) || raw;
    });
    cliCase('GL21', 'the scan CLI, a push with a hit: mode push (0036 item 7)', () => {
      const log = glFile();
      const r = cliLog(glRepo, [], log);
      const l = readJsonl(log);
      return (r.code === 1 && l && l.length === 1 && l[0].mode === 'push' && l[0].test === 'hits' && l[0].classes && l[0].classes.home === 1) || `${outOf(r)}, log ${JSON.stringify(l)}`;
    });
    cliCase('GL22', 'the scan CLI, --pre-push with a hit: mode pre-push (0036 item 7)', () => {
      const log = glFile();
      const r = cliLog(glRepo, ['--pre-push', 'origin', `${glRepo.dir}-origin.git`], log, { input: `refs/heads/main ${glRepo.shas[0]} refs/heads/main ${'0'.repeat(40)}\n` });
      const l = readJsonl(log);
      return (r.code === 1 && l && l.length === 1 && l[0].mode === 'pre-push' && l[0].test === 'hits') || `${outOf(r)}, log ${JSON.stringify(l)}`;
    });
    cliCase('GL23', 'the scan CLI, --message with a hit: mode message (0036 item 7)', () => {
      const log = glFile();
      const r = cliLog(scratch, ['--message', textFile(`change\n\n${MKEY} ${MLINK}\n\nmore text\n`)], log);
      const l = readJsonl(log);
      return (r.code === 1 && l && l.length === 1 && l[0].mode === 'message' && l[0].test === 'hits' && l[0].classes && l[0].classes.session >= 1) || `${outOf(r)}, log ${JSON.stringify(l)}`;
    });
    cliCase('GL24', 'a clean run and --list append no line (0036 item 7)', () => {
      const clean = pvRepo('pv36-gl-clean', [line('a.txt', 'nothing personal')]);
      const runs = [['--text', textFile('plain\n')], [], ['--list']];
      const bad = [];
      for (const args of runs) {
        const log = glFile();
        const r = cliLog(args[0] === '--text' ? scratch : clean, args, log);
        if (r.code !== 0 || fs.existsSync(log)) bad.push(`${args.join(' ') || '(push)'}: ${outOf(r)}, log ${fs.existsSync(log)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    cliCase('GL25', 'an error run appends test error with no classes and no reason; unreadable arguments append none (0036 item 7)', () => {
      const log = glFile();
      const r = cliLog(gone, [], log);
      const l = readJsonl(log);
      if (r.code !== 2 || !l || l.length !== 1) return `${outOf(r)}, log ${JSON.stringify(l)}`;
      const e = l[0];
      if (!(e.hook === 'privacy-scan' && e.mode === 'push' && e.test === 'error' && glKeys(e) === 'hook mode t test' && validT(e))) return JSON.stringify(e);
      if (fs.readFileSync(log, 'utf8').includes('missing')) return 'the log carries the error\'s reason';
      const log2 = glFile();
      const r2 = cliLog(scratch, ['--bogus'], log2);
      return (r2.code === 2 && !fs.existsSync(log2)) || `unreadable arguments: ${outOf(r2)}, log ${fs.existsSync(log2)}`;
    });
    cliCase('GL26', 'an unwritable log path (a directory) changes no output and no exit code (0036 item 7)', () => {
      const f = textFile(HOMELINE);
      const a = cliLog(scratch, ['--text', f], glFile());
      const b = cliLog(scratch, ['--text', f], glDir);
      return (b.code === 1 && a.code === 1 && b.out === a.out) || `file: ${outOf(a)}; directory: ${outOf(b)}`;
    });
    cliCase('GL27', 'a guard deny on a scan hit appends the guard\'s line alone, not the scan\'s (0036 item 7)', () => {
      const log = glFile();
      const input = { hook_event_name: 'PreToolUse', tool_name: 'Bash', cwd: glRepo.dir, agent_type: 'pusher', tool_input: { command: PUSH } };
      const r = run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: POL, HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: log }));
      const d = r.code === 0 ? parseDecision(r.stdout) : null;
      const l = readJsonl(log);
      return (d && d.decision === 'deny' && l && l.length === 1 && l[0].hook === 'git-guard' && l[0].rule === 20) || `exit ${r.code}, ${r.stdout}, log ${JSON.stringify(l)}`;
    });
    cliCase('GL28', '--denials counts the scan\'s line under privacy-scan <mode> <test> and prints its classes (0036 item 7)', () => {
      const log = glFile();
      fs.writeFileSync(log, `${JSON.stringify({ t: new Date().toISOString(), hook: 'privacy-scan', mode: 'text', test: 'hits', classes: { home: 1 } })}\n`);
      const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--denials'], { encoding: 'utf8', timeout: 30000, input: 'not read', env: envWith({ HOOK_DENY_LOG: log }) });
      const out = r.stdout || '';
      return (r.status === 0 && out.includes('privacy-scan text hits') && /home\D*1/.test(out.split('privacy-scan text hits').slice(1).join(''))) || `exit ${r.status}: ${out} ${r.stderr}`;
    });
    cliCase('GL29', 'HOOK_DENY_LOG unset, the home redirected: the scan\'s line is under that home (0036 item 7)', () => {
      const h = path.join(scratch, 'pv36-deny-home');
      fs.mkdirSync(h, { recursive: true });
      const r = cliLog(scratch, ['--text', textFile(HOMELINE)], undefined, { home: h });
      const l = readJsonl(path.join(h, '.claude', 'git-guard-denials.jsonl'));
      return (r.code === 1 && l && l.length === 1 && l[0].hook === 'privacy-scan') || `${outOf(r)}, log ${JSON.stringify(l)}`;
    });

    // PV48: a push in another repository than the guard's own that holds a policy file is scanned
    // under that file's privacy section alone (the base defaults with the keys it sets), that file
    // malformed a refusal naming it; nothing of the workspace's lists reaches it. The guard runs from
    // a copy of the hooks in a scratch workspace (its own policy.json, no HOOK_POLICY_FILE), so the
    // workspace is the repository holding .claude/hooks/; the other repositories here sit inside it
    // and are excluded there, as a workspace ignores the repos inside it. The workspace's allow is one
    // literal, WS_LIT, used by no other case.
    const ws = pvRepo('ws');
    const wsHooks = path.join(ws.dir, '.claude', 'hooks');
    fs.mkdirSync(wsHooks, { recursive: true });
    for (const f of ['git-guard.js', 'shell-parse.js', 'policy.js', 'privacy-scan.js']) fs.copyFileSync(path.join(HOOKS, f), path.join(wsHooks, f));
    const WS_LIT = `${'work' + 'bench'}${AT}corp.internal`;
    fs.writeFileSync(path.join(wsHooks, 'policy.json'), JSON.stringify(Object.assign({}, HATCHERY_POLICY, { privacy: { allow: [WS_LIT], identities: [PV_ID] } })));
    fs.appendFileSync(path.join(ws.dir, '.git', 'info', 'exclude'), '.claude/\nallow/\nnone/\nbad/\nids/\nids-other/\nhit/\nextra/\nsubkey/\nsubish/\nno-privacy/\nempty-privacy/\n' +
      'ids-only/\nlit-none/\nids-omit/\nallow-only/\n');
    const OTHER2 = `${SEG}2${AT}corp.internal`;
    const nestedPolicy = (privacy) => `${JSON.stringify({ privacy }, null, 2)}\n`;
    // A nested repository with a bare origin; base: files in its pushed base commit; commits: outgoing.
    const nested = (name, base, commits) => {
      const dir = path.join(ws.dir, name);
      fs.mkdirSync(dir, { recursive: true });
      must(scratch, ['init', '-q', '--bare', `${ws.dir}-${name}-origin.git`]);
      must(dir, ['init', '-q']);
      must(dir, ['checkout', '-q', '-b', 'main']);
      pvCommit(dir, { msg: 'base', files: Object.assign({ 'base.txt': 'base\n' }, base) });
      must(dir, ['remote', 'add', 'origin', `${ws.dir}-${name}-origin.git`]);
      must(dir, ['push', '-q', 'origin', 'main']);
      return { dir, shas: (commits || []).map((c) => pvCommit(dir, c)) };
    };
    const POLICY_REL = '.claude/hooks/policy.json';
    nested('allow', { [POLICY_REL]: nestedPolicy({ allow: [OTHER] }) }, [line('a.txt', `mail ${OTHER}`)]);
    nested('none', {}, [line('a.txt', `mail ${OTHER}`)]);
    nested('bad', { [POLICY_REL]: '{ "privacy": { "allow": ["a*"] } }\n' }, [line('a.txt', 'nothing personal')]);
    const withId = nestedPolicy({ identities: [PV_ID, { name: 'hooks-test', email: OTHER2 }] });
    nested('ids', { [POLICY_REL]: nestedPolicy({ identities: [PV_ID] }) }, [{ files: { [POLICY_REL]: withId } }]);
    nested('ids-other', { [POLICY_REL]: withId }, [line('a.txt', `mail ${OTHER2}`)]);
    nested('hit', { [POLICY_REL]: nestedPolicy({ allow: [OTHER] }) }, [line('a.txt', `mail ${OTHER2}`)]);
    // Only the privacy section of the other repository's file is read: a top-level key this base does
    // not know is never seen (a newer base's), one inside privacy is still refused.
    nested('extra', { [POLICY_REL]: `${JSON.stringify({ futureKey: { on: true }, privacy: { allow: [OTHER] } }, null, 2)}\n` },
      [line('a.txt', `mail ${OTHER}`)]);
    nested('subkey', { [POLICY_REL]: nestedPolicy({ allow: [OTHER], futureSub: true }) }, [line('a.txt', `mail ${OTHER}`)]);
    // ADR 0039 (P2): the one key git.refusals is read beside the privacy section, nothing else of git.
    fs.appendFileSync(path.join(ws.dir, '.git', 'info', 'exclude'), 'lv-bad/\nlv-ok/\nlv-other-git/\nlv-git-scalar/\n');
    const lvPolicy = (git) => `${JSON.stringify({ git, privacy: { allow: [OTHER] } }, null, 2)}\n`;
    nested('lv-bad', { [POLICY_REL]: lvPolicy({ refusals: 'lenient' }) }, [line('a.txt', `mail ${OTHER}`)]);
    nested('lv-ok', { [POLICY_REL]: lvPolicy({ refusals: 'strict' }) }, [line('a.txt', `mail ${OTHER}`)]);
    nested('lv-other-git', { [POLICY_REL]: lvPolicy({ futureGitKey: true, refusals: 'broad' }) }, [line('a.txt', `mail ${OTHER}`)]);
    nested('lv-git-scalar', { [POLICY_REL]: lvPolicy(5) }, [line('a.txt', `mail ${OTHER}`)]);
    // A policy file in a subdirectory of another repository, not at its top-level.
    nested('subish', { [`deep/${POLICY_REL}`]: nestedPolicy({ allow: [OTHER] }) }, [line('a.txt', `mail ${OTHER}`)]);
    // No privacy key, and an empty privacy section: the base defaults, as a session there loads them,
    // so the default allow ["user"] lifts a user path the workspace's list does not. The segment is
    // built at run time: a project whose own allow drops "user" would refuse a literal one here.
    const userPath = line('a.txt', `path /home/${'us' + 'er'}/y`);
    nested('no-privacy', { [POLICY_REL]: '{}\n' }, [userPath]);
    nested('empty-privacy', { [POLICY_REL]: nestedPolicy({}) }, [userPath]);
    // The workspace's lists lift nothing in another repository with a policy file: its literal is a hit
    // under a file that sets identities only (allow the default), and passes where no file is (the
    // limit: the guard's section). Identities by that file alone: one omitting the workspace's
    // identity refuses a commit by it; a file that sets allow only has the identity class off.
    const litLine = line('a.txt', `mail ${WS_LIT}`);
    nested('ids-only', { [POLICY_REL]: nestedPolicy({ identities: [PV_ID] }) }, [litLine]);
    nested('lit-none', {}, [litLine]);
    nested('ids-omit', { [POLICY_REL]: nestedPolicy({ identities: [{ name: 'nested-id', email: `nested${AT}example.invalid` }] }) },
      [line('a.txt', 'nothing personal')]);
    nested('allow-only', { [POLICY_REL]: nestedPolicy({ allow: [OTHER] }) },
      [{ msg: 'change', who: { name: 'someone-else', email: `who${AT}example.invalid` }, files: { 'a.txt': 'nothing personal\n' } }]);
    pvCommit(ws.dir, line('a.txt', `mail ${OTHER}`));
    const inWs = { dir: ws.dir };
    const wsCase = (id, command, expect, label, extra) => pv(id, command, inWs, expect, { hooks: wsHooks, label, extra });
    wsCase('PV48a', 'git -C allow push origin main', 'allow', 'nested allow lists the literal');
    wsCase('PV48b', 'cd allow && git push origin main', 'allow', 'nested allow lists the literal');
    wsCase('PV48c', PUSH, 20, 'the same literal in the workspace', says('a.txt:1 (email: '));
    wsCase('PV48d', 'git -C none push origin main', 20, 'nested repository without a policy', says('a.txt:1 (email: '));
    wsCase('PV48e', 'git -C bad push origin main', 20, 'nested policy malformed',
      says('could not read what this push sends', 'pushed repository\'s own policy', `bad${path.sep}.claude${path.sep}hooks${path.sep}policy.json`));
    wsCase('PV48f', 'git -C ids push origin main', 'allow', 'nested identity in its policy file');
    wsCase('PV48g', 'git -C ids-other push origin main', 20, 'nested identity in another file', says('a.txt:1 (email: '));
    // The workspace's own commits pushed with a nested work tree, or from inside a nested repo by
    // --git-dir, keep the workspace's section: the repository is its git common dir, not its work tree.
    const own = (id, command, label, dir) => pv(id, command, { dir: dir || ws.dir }, 20, { hooks: wsHooks, label, extra: says('a.txt:1 (email: ') });
    own('PV48h', 'git --work-tree=allow push origin main', 'workspace commits, nested work tree');
    own('PV48i', 'GIT_WORK_TREE=allow git push origin main', 'workspace commits, nested work tree');
    own('PV48j', 'git -C allow --git-dir=../.git push origin main', 'workspace commits, nested work tree');
    own('PV48k', 'git --git-dir=../.git push origin main', 'workspace commits, from the nested repo', path.join(ws.dir, 'allow'));
    // A worktree of the workspace whose policy.json allows the literal: the same repository.
    const wt = path.join(ws.dir, '.claude', 'worktrees', 'wt');
    must(ws.dir, ['worktree', 'add', '-q', '-b', 'wt', wt]);
    fs.mkdirSync(path.join(wt, '.claude', 'hooks'), { recursive: true });
    fs.writeFileSync(path.join(wt, '.claude', 'hooks', 'policy.json'),
      JSON.stringify(Object.assign({}, HATCHERY_POLICY, { privacy: { allow: [OTHER], identities: [PV_ID] } })));
    own('PV48l', 'git push origin wt', 'worktree of the workspace, its policy edited', wt);
    // The hit advice names the other repository's file whose privacy section alone was read, and only then.
    const sep = path.sep;
    const ALONE = 'privacy section alone, as a session in that repository scans';
    const both = (...checks) => (d) => { for (const c of checks) { const e = c(d); if (e !== true) return e; } return true; };
    wsCase('PV48m', 'git -C hit push origin main', 20, 'nested hit names the file read alone',
      says('a.txt:1 (email: ', ALONE, `hit${sep}.claude${sep}hooks${sep}policy.json's privacy section alone`,
        `not this repository's: a lift for these commits goes in `, 'run inside that repository reads the same section.'));
    wsCase('PV48m2', PUSH, 20, 'workspace hit, no other file read', both(says('a.txt:1 (email: '), lacks(ALONE)));
    wsCase('PV48n', 'git -C extra push origin main', 'allow', 'nested policy: unknown top-level key, valid privacy');
    wsCase('PV48o', 'git -C subkey push origin main', 20, 'nested policy: unknown key inside privacy',
      says('pushed repository\'s own policy', `subkey${sep}.claude${sep}hooks${sep}policy.json`, 'unknown key privacy.futureSub'));
    wsCase('PV48L1', 'git -C lv-bad push origin main', 20, 'nested policy: git.refusals has an unknown value',
      says('pushed repository\'s own policy', `lv-bad${sep}.claude${sep}hooks${sep}policy.json`, 'git.refusals'));
    wsCase('PV48L2', 'git -C lv-ok push origin main', 'allow', 'nested policy: git.refusals strict beside a valid privacy section');
    wsCase('PV48L3', 'git -C lv-other-git push origin main', 'allow', 'nested policy: another key inside git is not read, git.refusals is');
    wsCase('PV48L4', 'git -C lv-git-scalar push origin main', 'allow', 'nested policy: a git value that is not an object reads as no level, no error');
    // A repository-locating prefix: GIT_DIR as --git-dir does. A variable the scan's git is not given
    // (GIT_COMMON_DIR, GIT_INDEX_FILE, the rest of REPO_LOCATE) keeps the workspace's section on a push
    // of the workspace itself, and refuses a push of another repository (fail closed: its own policy
    // cannot be established), so it never carries the workspace's lists onto that push.
    const LOCATING = says('could not read what this push sends', 'repository-locating variable', 'git -C <its top-level>');
    own('PV48p', 'GIT_DIR=../.git git push origin main', 'workspace commits by GIT_DIR, from the nested repo', path.join(ws.dir, 'allow'));
    wsCase('PV48q', `GIT_COMMON_DIR=${fwd(ws.dir)}/.git git -C allow push origin main`, 20, 'GIT_COMMON_DIR prefix, nested -C', LOCATING);
    wsCase('PV48z', 'GIT_INDEX_FILE=ids-only/.git/index git -C ids-only push origin main', 20, 'GIT_INDEX_FILE prefix, nested policy file', LOCATING);
    own('PV48z2', 'GIT_INDEX_FILE=.git/index git push origin main', 'GIT_INDEX_FILE prefix, the workspace itself');
    // The other repository's work tree given by --work-tree as a subdirectory holding a policy file, or
    // as its parent: not that repository's top-level, so its own policy cannot be established and the
    // push is refused rather than scanned under the workspace's section.
    const NOT_OWN = says('could not read what this push sends', 'own top-level', 'no --work-tree');
    wsCase('PV48s', 'git -C subish --work-tree=deep push origin main', 20, 'policy in a --work-tree subdirectory', NOT_OWN);
    wsCase('PV48s2', 'git -C ids-only --work-tree=.. push origin main', 20, 'nested policy file, --work-tree its parent', NOT_OWN);
    wsCase('PV48t', 'git -C no-privacy push origin main', 'allow', 'other policy without a privacy key');
    wsCase('PV48u', 'git -C empty-privacy push origin main', 'allow', 'other policy with an empty privacy section');
    wsCase('PV48w', 'git -C ids-only push origin main', 20, 'nested policy sets identities only, the workspace literal',
      says('a.txt:1 (email: ', ALONE));
    wsCase('PV48w2', 'git -C lit-none push origin main', 'allow', 'nested repository without a policy, the workspace literal');
    wsCase('PV48x', 'git -C ids-omit push origin main', 20, 'nested identities omit the workspace identity',
      says('author (identity: '));
    wsCase('PV48y', 'git -C allow-only push origin main', 'allow', 'nested policy sets allow only, an author in neither list');
    // A repository variable set some way the reader does not follow refuses the push.
    wsCase('PV48v', `set -a; GIT_COMMON_DIR=${fwd(ws.dir)}/.git; git -C allow push origin main`, 20, 'GIT_COMMON_DIR under set -a',
      says('could not read what this push sends', 'another repository variable'));
    // PV49q-r: a nested clone pushed from the workspace is judged by its own never file, never the
    // workspace's.
    fs.appendFileSync(path.join(ws.dir, '.git', 'info', 'exclude'), 'never-own/\nnever-outer/\n');
    const OUTER_LIT = 'Plim' + 'vex';
    cloneNever(nested('never-own', {}, [line('a.txt', `met ${CLONE_LIT}`)]), `${CLONE_LIT}\n`);
    nested('never-outer', {}, [line('a.txt', `met ${OUTER_LIT}`)]);
    fs.writeFileSync(path.join(ws.dir, '.git', NEVER_FILE), `${OUTER_LIT}\n`);
    wsCase('PV49q', 'git -C never-own push origin main', 20, 'nested clone with its own never file', says(`a.txt:1 (word: ${CLONE_LIT})`));
    wsCase('PV49r', 'git -C never-outer push origin main', 'allow', 'nested clone, the literal only in the workspace never file');
    // PV48r: a worktree of the workspace whose .git file names its gitdir through the UNC admin share
    // (//localhost/<d>$/...) is still the workspace: directories compare by dev and inode, not by
    // path. Windows only, where the share answers; git accepts the share's path only with
    // safe.directory=*, which the case's own HOME gives.
    const uncOf = (p) => `//localhost/${p[0]}$${fwd(p.slice(2))}`;
    const uncReady = process.platform === 'win32' && /^[A-Za-z]:/.test(ws.dir) && fs.existsSync(uncOf(path.join(ws.dir, '.git')));
    if (selected('PV48r') && !uncReady) {
      skipped++; noteGroup('PV48r'); process.stdout.write('SKIP PV48r the UNC admin share of the scratch directory is not reachable (Windows only)\n');
    } else if (uncReady) {
      const wtu = path.join(ws.dir, '.claude', 'worktrees', 'wtu');
      must(ws.dir, ['worktree', 'add', '-q', '-b', 'wtu', wtu]);
      // r+ and a truncate: Windows refuses to open git's hidden .git file for "w".
      const gitFile = fs.openSync(path.join(wtu, '.git'), 'r+');
      fs.ftruncateSync(gitFile, 0);
      fs.writeSync(gitFile, `gitdir: ${uncOf(path.join(ws.dir, '.git', 'worktrees', 'wtu'))}\n`, 0);
      fs.closeSync(gitFile);
      fs.mkdirSync(path.join(wtu, '.claude', 'hooks'), { recursive: true });
      fs.writeFileSync(path.join(wtu, '.claude', 'hooks', 'policy.json'), nestedPolicy({ allow: [OTHER] }));
      const uncHome = path.join(scratch, 'unc-home');
      fs.mkdirSync(uncHome, { recursive: true });
      fs.writeFileSync(path.join(uncHome, '.gitconfig'), '[safe]\n\tdirectory = *\n');
      pv('PV48r', 'git push origin wtu', { dir: wtu }, 20,
        { hooks: wsHooks, home: uncHome, label: 'worktree with a UNC gitdir, its policy edited', extra: both(says('a.txt:1 (email: '), lacks(ALONE)) });
    }

    // ---- ADR 0039 P10: test 2(c), the hook-active company (PV60 to PV79) ----
    // Contract section 2(c), with its narrow rule for an unseen word of the four. Each case runs the guard on
    // one line in a fixture clone (PV22's: a bare origin, nothing outgoing, core.hooksPath set to a directory
    // holding the scan's pre-push, as git/pre-push is written), under a scratch policy at the session's level.
    // "Allowed": allowed at balanced and broad with the pass lines named, and refused at strict as a shared line
    // with no fact. "Refused": a rule 20 shared-line deny whose log line carries `fact` hook-active and
    // `factWhy`, or neither where none is named. The cases that refuse with no fact, and strict, are guards.
    // The wording of the advice is not promised: the PV72 cases read phrases, marked (phrase) in their labels.
    {
      const DIRM = Symbol('directory');
      const HP_TEXT = fs.readFileSync(path.join(HOOKS, 'git', 'pre-push'), 'utf8');
      const HP_LV = {};
      for (const lv of ['strict', 'balanced', 'broad']) {
        HP_LV[lv] = scratchPolicy(`hp-${lv}`, Object.assign({}, HATCHERY_POLICY,
          { privacy: { allow: [], identities: [PV_ID] }, git: Object.assign({}, HATCHERY_POLICY.git, { refusals: lv }) }));
      }
      const hpLogDir = path.join(scratch, 'hp-log');
      fs.mkdirSync(hpLogDir, { recursive: true });
      let hpN = 0;
      const readJsonl = (f) => { try { return fs.readFileSync(f, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)); } catch (_) { return []; } };
      const hpRun = (command, o) => {
        const x = o || {};
        const f = path.join(hpLogDir, `run-${++hpN}.jsonl`);
        const input = { hook_event_name: 'PreToolUse', tool_name: x.tool || 'Bash', cwd: x.cwd, tool_input: { command }, session_id: 'sess-hp', tool_use_id: 'toolu_hp' };
        const r = run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: HP_LV[x.level || 'balanced'], HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: f }));
        let raw = '';
        try { raw = fs.readFileSync(f, 'utf8'); } catch (_) { /* no line written */ }
        return { code: r.code, stdout: r.stdout, stderr: r.stderr, d: parseDecision(r.stdout), log: readJsonl(f), raw };
      };
      // Fixtures, built when a case first asks for one. o.path: the hooks directory (null: core.hooksPath unset);
      // o.file: the text of its pre-push (null: no file; DIRM: a directory); o.abs: core.hooksPath as an absolute
      // path; o.gitHook: a pre-push under .git/hooks; o.extra: [relative path, text] files; o.policy: a
      // .claude/hooks/policy.json for the clone. Every fixture holds a lightweight tag v2 (the guard reads what a
      // push of v2 sends, so it must exist when the line is read).
      const made = new Map();
      const hpFix = (name, o) => {
        if (made.has(name)) return made.get(name);
        const x = Object.assign({ path: '.claude/hooks/git', file: HP_TEXT, mode: 0o755 }, o || {});
        const repo = pvRepo(`hp-${name}`, x.commits || []);
        must(repo.dir, ['tag', 'v2']);
        if (x.path !== null) {
          const dir = path.join(repo.dir, ...x.path.split('/'));
          fs.mkdirSync(dir, { recursive: true });
          if (x.file === DIRM) fs.mkdirSync(path.join(dir, 'pre-push'));
          else if (x.file !== null) { fs.writeFileSync(path.join(dir, 'pre-push'), x.file); fs.chmodSync(path.join(dir, 'pre-push'), x.mode); }
          must(repo.dir, ['config', 'core.hooksPath', x.abs ? fwd(dir) : x.path]);
        }
        if (x.gitHook) {
          const f = path.join(repo.dir, '.git', 'hooks', 'pre-push');
          fs.writeFileSync(f, HP_TEXT);
          fs.chmodSync(f, 0o755);
        }
        for (const [rel, text] of x.extra || []) {
          const f = path.join(repo.dir, ...rel.split('/'));
          fs.mkdirSync(path.dirname(f), { recursive: true });
          fs.writeFileSync(f, text);
        }
        if (x.policy !== undefined) {
          fs.mkdirSync(path.join(repo.dir, '.claude', 'hooks'), { recursive: true });
          fs.writeFileSync(path.join(repo.dir, '.claude', 'hooks', 'policy.json'), x.policy);
        }
        made.set(name, repo);
        return repo;
      };
      const hpCase = cliCase;
      const COMPANY = 'git add a.txt && git commit -m x';
      const HP_PUSH = 'git push origin main';
      const hpLine = `${COMPANY} && ${HP_PUSH}`;
      // The checks return null when they hold, else a sentence.
      const sharedDeny = (r) => (r.code === 0 && r.d && r.d.decision === 'deny' && r.d.reason.startsWith(`git-guard: ${PREFIX[20]}: `) &&
        r.d.reason.includes('The push shares its line with')) ? null : `expected a rule 20 shared-line deny; exit ${r.code}, stdout ${r.stdout.slice(0, 300)}, stderr ${r.stderr.slice(0, 200)}`;
      const noPath = (r) => (r.raw.includes(path.basename(scratch)) || r.raw.includes('.claude/hooks/git') || r.raw.includes('pre-push')) ? `the log line holds a path: ${r.raw.trim()}` : null;
      const noFact = (l) => (('fact' in l) || ('factWhy' in l)) ? `a fact on the line: ${JSON.stringify(l)}` : null;
      // A refusal at strict: today's, with no fact and no pass line.
      const strictKept = (command, o) => {
        const r = hpRun(command, Object.assign({ level: 'strict' }, o));
        return sharedDeny(r) || (r.log.length === 1 && r.log[0].outcome === 'refused' && r.log[0].test === 'shared' ? null : `strict: log ${JSON.stringify(r.log)}`) || noFact(r.log[0] || {});
      };
      // Allowed at balanced and broad with one hook-active pass line (sub o.sub) and the lines o.also names;
      // refused at strict as today.
      const hpAllowed = (command, o) => {
        const x = o || {};
        for (const level of ['balanced', 'broad']) {
          const r = hpRun(command, { cwd: x.cwd, tool: x.tool, level });
          if (!(r.code === 0 && r.stdout === '')) return `${level}: exit ${r.code}, stdout ${r.stdout.slice(0, 400)}`;
          const hook = r.log.filter((l) => l.test === 'hook-active');
          if (r.log.length !== 1 + (x.also || []).length || !r.log.every((l) => l.outcome === 'passed' && l.rule === 20)) return `${level}: log ${JSON.stringify(r.log)}`;
          if (!(hook.length === 1 && hook[0].sub === x.sub)) return `${level}: hook-active lines ${JSON.stringify(hook)}, want one with sub ${x.sub}`;
          if (x.dialect && hook[0].dialect !== x.dialect) return `${level}: dialect ${hook[0].dialect}`;
          for (const t of x.also || []) if (!r.log.some((l) => l.test === t)) return `${level}: no ${t} line in ${JSON.stringify(r.log)}`;
        }
        return strictKept(command, { cwd: x.cwd, tool: x.tool }) || true;
      };
      // Refused as a rule 20 shared line at balanced and broad (and strict when o.strict): the log line carries
      // fact hook-active and factWhy o.factWhy, or neither when o.factWhy is absent.
      const hpRefused = (command, o) => {
        const x = o || {};
        for (const level of x.strict ? ['balanced', 'broad', 'strict'] : ['balanced', 'broad']) {
          const r = hpRun(command, { cwd: x.cwd, tool: x.tool, level });
          const m = sharedDeny(r);
          if (m) return `${level}: ${m}`;
          const l = r.log[0] || {};
          if (!(r.log.length === 1 && l.outcome === 'refused' && l.rule === 20 && l.test === 'shared')) return `${level}: log ${JSON.stringify(r.log)}`;
          const asked = level !== 'strict' && x.factWhy;
          let f = null;
          if (asked) f = l.fact === 'hook-active' && l.factWhy === x.factWhy ? null : `fact ${JSON.stringify(l.fact)}, factWhy ${JSON.stringify(l.factWhy)}; want hook-active, ${x.factWhy}`;
          else f = noFact(l);
          if (f) return `${level}: ${f}`;
          const p = noPath(r);
          if (p) return `${level}: ${p}`;
        }
        return true;
      };
      const allowedOk = () => hpFix('ok');
      const D = () => fwd(allowedOk().dir);
      const HD = (t) => `${t}\nEOF\n`;

      // PV60: allowed, one hook-active pass line, refused at strict (a to r).
      const A = [
        ['a', 'bash, add and commit before the push', () => ({ cmd: hpLine, sub: 'add' })],
        ['b', 'PowerShell, the same with ;', () => ({ cmd: 'git add a.txt; git commit -m x; git push origin main', tool: 'PowerShell', sub: 'add', dialect: 'powershell' })],
        ['c', 'after cd <fixture> &&', () => ({ cmd: `cd ${D()} && ${hpLine}`, cwd: scratch, sub: 'add' })],
        ['d', 'with -C <fixture> on each word', () => ({ cmd: `git -C ${D()} add a.txt && git -C ${D()} commit -m x && git -C ${D()} push origin main`, cwd: scratch, sub: 'add' })],
        ['e', 'commit -m "$(cat m.txt)" and a bare push', () => ({ cmd: 'git commit -m "$(cat m.txt)" && git push', sub: 'commit' })],
        ['f', 'commit -am, ; and the push piped to tail with 2>&1', () => ({ cmd: 'git commit -am x; git push 2>&1 | tail -3', sub: 'commit' })],
        ['g', 'tag and a push of main and the tag', () => ({ cmd: 'git tag v2 && git push origin main v2', sub: 'tag' })],
        ['h', 'commit-tree HEAD^{tree} -m x', () => ({ cmd: 'git commit-tree HEAD^{tree} -m x && git push origin main', sub: 'commit-tree' })],
        ['i', 'a read-only status first, then add and commit', () => ({ cmd: `git status && ${hpLine}`, sub: 'add' })],
        ['j', 'an absolute core.hooksPath', () => ({ cmd: hpLine, cwd: hpFix('abs', { abs: true }).dir, sub: 'add' })],
        ['k', 'a fetch 2(b) accepts in front: two pass lines (fetch-readonly and hook-active)', () => ({ cmd: `git fetch origin && ${hpLine}`, sub: 'add', also: ['fetch-readonly'] })],
        ['l', 'the heredoc message: commit -m "$(cat <<\'EOF\' ... EOF)" (a dropped option value)', () => ({ cmd: `git commit -m "$(cat <<'EOF'\nsubject\n\nbody\nEOF\n)" && git push origin main`, sub: 'commit' })],
        ['m', 'tag -a v2 -m "$(cat <<\'EOF\' ... EOF)" (the row for tag -m)', () => ({ cmd: `git tag -a v2 -m "$(cat <<'EOF'\nrelease\nEOF\n)" && git push origin main v2`, sub: 'tag' })],
        ['n', 'tag -a v2 --message="$(cat m.txt)" (the value of --name=value)', () => ({ cmd: 'git tag -a v2 --message="$(cat m.txt)" && git push origin main v2', sub: 'tag' })],
        ['o', 'commit-tree HEAD^{tree} -m "$(cat m.txt)" (the row for commit-tree -m)', () => ({ cmd: 'git commit-tree HEAD^{tree} -m "$(cat m.txt)" && git push origin main', sub: 'commit-tree' })],
        ['p', 'commit -F "$F" (a dropped option value)', () => ({ cmd: 'git commit -F "$F" && git push origin main', sub: 'commit' })],
        ['q', 'add, commit and tag before one push: still one hook-active line', () => ({ cmd: `${COMPANY} && git tag v2 && git push origin main v2`, sub: 'add' })],
        ['r', 'PowerShell, a here-string message (@\'...\'@, read as data) beside the push', () => ({ cmd: "git commit -m @'\nsubject\n\nbody\n'@; git push origin main", tool: 'PowerShell', sub: 'commit', dialect: 'powershell' })],
      ];
      for (const [k, label, build] of A) {
        hpCase(`PV60${k}`, `2(c) ${label}: allowed at balanced and broad with one hook-active line, refused at strict as before`, () => {
          const b = build();
          return hpAllowed(b.cmd, { cwd: b.cwd || allowedOk().dir, tool: b.tool, sub: b.sub, also: b.also, dialect: b.dialect });
        });
      }

      // PV61: refused `words` on the company (A1; the critic's rule for an unseen word).
      const W1 = [
        ['a', 'git -c user.name=x commit -m x && git push origin main', '-c on the company'],
        ['b', 'GIT_AUTHOR_NAME=x git commit -m x && git push origin main', 'a GIT_ variable prefixed to the company'],
        ['c', 'export GIT_AUTHOR_NAME=x; git commit -m x && git push origin main', 'a GIT_ variable exported earlier on the line'],
        ['d', 'git commit -m x > out.txt && git push origin main', 'a redirection of the company'],
        ['e', 'git add a.txt > out.txt && git commit -m x && git push origin main', 'a redirection of add'],
        ['f', 'git commit -m x | sh && git push origin main', 'a pipe into sh from the company'],
        ['g', 'git commit --output=x -m x && git push origin main', 'an option that writes a file (the list\'s option test)'],
        ['h', 'git add "$f" && git commit -m x && git push origin main', 'add with an unseen word'],
        ['i', 'git commit $X && git push origin main', 'commit with an unseen word of its own'],
        ['j', 'git tag $X && git push origin main', 'tag with an unseen word'],
        ['k', 'git commit-tree $X && git push origin main', 'commit-tree with an unseen word'],
        ['l', 'git commit -m x -- $X && git push origin main', 'an unseen word after --'],
        ['m', 'git commit -a$X -m x && git push origin main', 'an unseen word glued to an option'],
      ];
      W1.forEach(([k, cmd, label], i) => hpCase(`PV61${k}`, `2(c) ${label}: refused at balanced and broad, factWhy words${i === 0 ? ', and at strict with no fact' : ''}`,
        () => hpRefused(cmd, { cwd: allowedOk().dir, factWhy: 'words', strict: i === 0 })));

      // PV62: refused `words` on the push, or a send-pack.
      const W2 = [
        ['a', `${COMPANY} && ${HP_PUSH} > out.txt`, 'the push redirected to a file'],
        ['b', `${COMPANY} && git push --receive-pack=x origin main`, '--receive-pack=x'],
        ['c', `${COMPANY} && git push --receive-p=x origin main`, '--receive-p= (an abbreviation)'],
        ['d', `${COMPANY} && git push --exec=x origin main`, '--exec=x'],
        ['e', `${COMPANY} && git push --exe=x origin main`, '--exe= (an abbreviation)'],
        ['f', `${COMPANY} && GIT_TRACE=1 git push origin main`, 'a GIT_ variable prefixed to the push'],
        ['g', `${COMPANY} && git -c a.b=c push origin main`, '-c on the push'],
        ['h', `${COMPANY} && ${HP_PUSH} | sh`, 'the push piped into sh'],
        ['i', `export GIT_TRACE=1; ${hpLine}`, 'a GIT_ variable exported earlier, before both'],
      ];
      W2.forEach(([k, cmd, label]) => hpCase(`PV62${k}`, `2(c) ${label}: refused at balanced and broad, factWhy words`, () => hpRefused(cmd, { cwd: allowedOk().dir, factWhy: 'words' })));
      hpCase('PV62j', '2(c) a send-pack is never passed by 2(c): refused at balanced and broad, factWhy words', () => {
        const fx = allowedOk();
        return hpRefused(`${COMPANY} && git send-pack ${fwd(`${fx.dir}-origin.git`)} main`, { cwd: fx.dir, factWhy: 'words' });
      });

      // PV63: a subcommand that is not of the four stays today's refusal, with no fact.
      const W3 = [
        ['a', 'git checkout main && git add a.txt && git commit -m x && git push origin main', 'checkout before the four'],
        ['b', `${COMPANY} && git checkout main && ${HP_PUSH}`, 'checkout between them'],
        ['c', `git pull && ${hpLine}`, 'pull before the four'],
        ['d', `${COMPANY} && git stash && ${HP_PUSH}`, 'stash after them'],
        ['e', `git add a.txt && git pull && ${HP_PUSH}`, 'pull beside add'],
      ];
      W3.forEach(([k, cmd, label], i) => hpCase(`PV63${k}`, `2(c) ${label}: refused as today with no fact, at balanced and broad${i === 0 ? ' and at strict' : ''}`,
        () => hpRefused(cmd, { cwd: allowedOk().dir, strict: i === 0 })));
      hpCase('PV63f', '2(c) a fetch that 2(b) refuses (a refspec) beside commit: still refused as a shared line at balanced and broad, no pass line', () => {
        for (const level of ['balanced', 'broad']) {
          const r = hpRun(`git fetch origin a:b && ${hpLine}`, { cwd: allowedOk().dir, level });
          const m = sharedDeny(r);
          if (m) return `${level}: ${m}`;
          if (r.log.some((l) => l.outcome === 'passed')) return `${level}: a pass line ${JSON.stringify(r.log)}`;
        }
        return true;
      });

      // PV64: refused `state` (the pushed repository's own state).
      const textOf = (t) => `#!/bin/sh\n${t}\n`;
      const STATE = [
        ['a', 'core.hooksPath unset, nothing under .git/hooks', () => hpFix('unset', { path: null })],
        ['b', 'core.hooksPath unset, a pre-push under .git/hooks (the scan\'s text, executable)', () => hpFix('unset-hook', { path: null, gitHook: true })],
        ['c', 'a hooks path with no pre-push in it', () => hpFix('nofile', { file: null })],
        ['d', 'a pre-push that is a directory', () => hpFix('isdir', { file: DIRM })],
        ['e', 'a pre-push that holds --pre-push but not privacy-scan.js', () => hpFix('noscan', { file: textOf('exec node x/other.js --pre-push "$1" "$2"') })],
        ['f', 'a pre-push that holds privacy-scan.js but not --pre-push', () => hpFix('noflag', { file: textOf('exec node x/privacy-scan.js "$1" "$2"') })],
        ['g', 'a chain hook that names .claude/hooks/git/pre-push only', () => hpFix('chain', { path: '.githooks', file: textOf('exec .claude/hooks/git/pre-push "$@"'),
          extra: [['.claude/hooks/git/pre-push', HP_TEXT]] })],
      ];
      for (const [k, label, fix] of STATE) {
        hpCase(`PV64${k}`, `2(c) ${label}: refused at balanced and broad, factWhy state${k === 'a' ? ', and at strict with no fact' : ''}`,
          () => hpRefused(hpLine, { cwd: fix().dir, factWhy: 'state', strict: k === 'a' }));
      }
      hpCase('PV64h', '2(c) a push with -C into a repository without the hook, from one that has it: refused at balanced and broad, factWhy state', () => {
        const to = hpFix('unset', { path: null });
        return hpRefused(`${COMPANY} && git -C ${fwd(to.dir)} push origin main`, { cwd: allowedOk().dir, factWhy: 'state' });
      });
      hpCase('PV64i', '2(c) the reverse (a push with -C into the repository that has the hook, from one without): allowed with one hook-active line', () =>
        hpAllowed(`${COMPANY} && git -C ${D()} push origin main`, { cwd: hpFix('unset', { path: null }).dir, sub: 'add' }));
      hpCase('PV64j', '2(c) a linked worktree whose branch lacks the file (the hook files are untracked): refused at balanced and broad, factWhy state', () => {
        const fx = hpFix('wt-main');
        const wt = `${fx.dir}-wt`;
        if (!fs.existsSync(wt)) must(fx.dir, ['worktree', 'add', '-q', '-b', 'wt', wt]);
        return hpRefused(`${COMPANY} && git push origin wt`, { cwd: wt, factWhy: 'state' });
      });
      if (process.platform === 'win32') { if (selected('PV64k')) skipCase('PV64k', 'a pre-push with no execute bit is ignored by git off Windows only'); }
      else {
        hpCase('PV64k', '2(c) a pre-push with no execute bit (git ignores it): refused at balanced and broad, factWhy state', () =>
          hpRefused(hpLine, { cwd: hpFix('noexec', { mode: 0o644 }).dir, factWhy: 'state' }));
      }

      // PV65: the pushed repository's level (as 2(b) reads it).
      const lvPolicy = (lv) => JSON.stringify({ git: { refusals: lv } });
      hpCase('PV65a', '2(c) the pushed repository at strict under a balanced session: refused as a shared line with no fact', () => {
        const fx = hpFix('lv-strict', { policy: lvPolicy('strict') });
        const r = hpRun(hpLine, { cwd: fx.dir, level: 'balanced' });
        return sharedDeny(r) || noFact(r.log[0] || {}) || (r.log.some((l) => l.outcome === 'passed') ? 'a pass line' : true);
      });
      hpCase('PV65b', '2(c) the pushed repository at balanced under a strict session: allowed with one hook-active line', () => {
        const fx = hpFix('lv-balanced', { policy: lvPolicy('balanced') });
        const r = hpRun(hpLine, { cwd: fx.dir, level: 'strict' });
        const hook = r.log.filter((l) => l.test === 'hook-active' && l.outcome === 'passed');
        return (r.code === 0 && r.stdout === '' && r.log.length === 1 && hook.length === 1) || `exit ${r.code}, stdout ${r.stdout.slice(0, 300)}, log ${JSON.stringify(r.log)}`;
      });
      hpCase('PV65c', '2(c) a pushed repository whose policy file cannot be read (the level is unknown): the refusal stands with no fact', () => {
        const fx = hpFix('lv-bad', { policy: '{not json' });
        const r = hpRun(hpLine, { cwd: fx.dir, level: 'balanced' });
        return (r.d && r.d.decision === 'deny' && r.log.length === 1 && r.log[0].outcome === 'refused' && !r.log.some((l) => l.test === 'hook-active') && !('fact' in r.log[0])) ||
          `exit ${r.code}, stdout ${r.stdout.slice(0, 300)}, log ${JSON.stringify(r.log)}`;
      });

      // PV66: refused `probe`.
      // A repository with no top level: its level cannot be read (privacyFor), so the refusal is today's, with no fact.
      hpCase('PV66a', '2(c) a bare repository pushed by --git-dir (no top level, so no level to read): refused at balanced and broad as before, with no fact', () => {
        const fx = hpFix('bare-src');
        const bare = `${fx.dir}-origin.git`;
        must(bare, ['config', 'core.hooksPath', fwd(path.join(fx.dir, '.claude', 'hooks', 'git'))]);
        return hpRefused(`${COMPANY} && git --git-dir=${fwd(bare)} push origin main`, { cwd: fx.dir });
      });
      hpCase('PV66b', '2(c) a pre-push over 64 KB: refused at balanced and broad, factWhy probe', () =>
        hpRefused(hpLine, { cwd: hpFix('big', { file: `${HP_TEXT}#${'x'.repeat(66000)}\n` }).dir, factWhy: 'probe' }));
      hpCase('PV66c', '2(c) a pre-push holding a NUL byte: refused at balanced and broad, factWhy probe', () =>
        hpRefused(hpLine, { cwd: hpFix('nul', { file: `${HP_TEXT}\u0000\n` }).dir, factWhy: 'probe' }));

      // PV67: the other rules still decide.
      const denyBy = (r, rule, text) => (r.code === 0 && r.d && r.d.decision === 'deny' && r.d.reason.startsWith(`git-guard: ${text}: `)) ? null : `expected a rule ${rule} deny; exit ${r.code}, stdout ${r.stdout.slice(0, 300)}`;
      for (const level of ['balanced', 'broad']) {
        hpCase(`PV67${level === 'balanced' ? 'a' : 'b'}`, `2(c) ${level}: --no-verify on the push is rule 13's, with no pass line`, () => {
          const r = hpRun(`git commit -m x && ${HP_PUSH.replace('push', 'push --no-verify')}`, { cwd: allowedOk().dir, level });
          return denyBy(r, 13, PREFIX[13]) || (r.log.some((l) => l.outcome === 'passed') ? `a pass line ${JSON.stringify(r.log)}` : (r.log.length === 1 && r.log[0].rule === 13 ? true : `log ${JSON.stringify(r.log)}`));
        });
        hpCase(`PV67${level === 'balanced' ? 'c' : 'd'}`, `2(c) ${level}: commit -n beside the push is rule 13's, with no pass line`, () => {
          const r = hpRun(`git commit -n -m x && ${HP_PUSH}`, { cwd: allowedOk().dir, level });
          return denyBy(r, 13, PREFIX[13]) || (r.log.some((l) => l.outcome === 'passed') ? `a pass line ${JSON.stringify(r.log)}` : true);
        });
      }
      hpCase('PV67e', '2(c) an outgoing commit with a hit: rule 20\'s hits (not the shared line), no pass line, at balanced and broad', () => {
        const fx = hpFix('hits', { commits: [line('docs/a.md', `see C:/${U}/${SEG}/proj`)] });
        for (const level of ['balanced', 'broad']) {
          const r = hpRun(hpLine, { cwd: fx.dir, level });
          const m = denyBy(r, 20, PREFIX[20]);
          if (m) return `${level}: ${m}`;
          if (r.d.reason.includes('shares its line') || !r.d.reason.includes('docs/a.md:1 (home: ')) return `${level}: reason ${r.d.reason.slice(0, 300)}`;
          if (!(r.log.length === 1 && r.log[0].test === 'hits')) return `${level}: log ${JSON.stringify(r.log)}`;
        }
        return true;
      });
      hpCase('PV67f', '2(c) a first commit and its push on one line: the scan\'s own error (cannot read the outgoing commits), no pass line, at balanced and broad', () => {
        const dir = path.join(scratch, 'pv-hp-fresh');
        if (!fs.existsSync(dir)) {
          fs.mkdirSync(dir, { recursive: true });
          must(scratch, ['init', '-q', '--bare', `${dir}-origin.git`]);
          must(dir, ['init', '-q']);
          must(dir, ['checkout', '-q', '-b', 'main']);
          must(dir, ['remote', 'add', 'origin', `${dir}-origin.git`]);
          fs.mkdirSync(path.join(dir, '.claude', 'hooks', 'git'), { recursive: true });
          fs.writeFileSync(path.join(dir, '.claude', 'hooks', 'git', 'pre-push'), HP_TEXT);
          fs.chmodSync(path.join(dir, '.claude', 'hooks', 'git', 'pre-push'), 0o755);
          must(dir, ['config', 'core.hooksPath', '.claude/hooks/git']);
        }
        for (const level of ['balanced', 'broad']) {
          const r = hpRun(`${COMPANY} && git push -u origin main`, { cwd: dir, level });
          const m = denyBy(r, 20, SCAN_ERROR);
          if (m) return `${level}: ${m}`;
          if (!(r.log.length === 1 && r.log[0].test === 'error' && r.log[0].outcome === 'refused')) return `${level}: log ${JSON.stringify(r.log)}`;
        }
        return true;
      });

      // PV69: the log (contract section 7, A4).
      hpCase('PV69a', '2(c) the pass line: outcome passed, rule 20, test hook-active, the first accepted company word as sub, caller, dialect, hash, session and toolUseId; no fact keys, no path', () => {
        const r = hpRun(hpLine, { cwd: allowedOk().dir, level: 'balanced' });
        const l = r.log[0] || {};
        return (r.code === 0 && r.stdout === '' && r.log.length === 1 && l.outcome === 'passed' && l.rule === 20 && l.test === 'hook-active' && l.sub === 'add' &&
          l.caller === 'main' && l.dialect === 'bash' && /^[0-9a-f]{16}$/.test(l.hash) && l.session === 'sess-hp' && l.toolUseId === 'toolu_hp' &&
          !('fact' in l) && !('factWhy' in l) && noPath(r) === null) || `exit ${r.code}, log ${JSON.stringify(r.log)}`;
      });
      hpCase('PV69b', '2(c) a state refusal\'s log line: outcome refused, rule 20, test shared, why subcommand, fact hook-active, factWhy state; no path, no hooks path value', () => {
        const r = hpRun(hpLine, { cwd: hpFix('unset', { path: null }).dir, level: 'balanced' });
        const l = r.log[0] || {};
        return (r.log.length === 1 && l.outcome === 'refused' && l.rule === 20 && l.test === 'shared' && l.why === 'subcommand' && l.fact === 'hook-active' && l.factWhy === 'state' &&
          noPath(r) === null) || `log ${JSON.stringify(r.log)}`;
      });
      hpCase('PV69c', '2(c) a words refusal\'s log line carries factWhy words and a probe refusal\'s carries probe', () => {
        const w = hpRun('git -c user.name=x commit -m x && git push origin main', { cwd: allowedOk().dir, level: 'balanced' }).log[0] || {};
        const p = hpRun(hpLine, { cwd: hpFix('big', { file: `${HP_TEXT}#${'x'.repeat(66000)}\n` }).dir, level: 'balanced' }).log[0] || {};
        return (w.fact === 'hook-active' && w.factWhy === 'words' && p.fact === 'hook-active' && p.factWhy === 'probe') || `words ${JSON.stringify(w)}, probe ${JSON.stringify(p)}`;
      });
      hpCase('PV69d', '2(c) with a fetch in front: two pass lines, hook-active and fetch-readonly, both rule 20', () => {
        const r = hpRun(`git fetch origin && ${hpLine}`, { cwd: allowedOk().dir, level: 'balanced' });
        const tests = r.log.map((l) => l.test).sort().join(',');
        return (r.code === 0 && r.stdout === '' && r.log.length === 2 && tests === 'fetch-readonly,hook-active' && r.log.every((l) => l.outcome === 'passed' && l.rule === 20)) || `exit ${r.code}, log ${JSON.stringify(r.log)}`;
      });
      hpCase('PV69e', '2(c) two company words of the four write one hook-active line, not two', () => {
        const r = hpRun(hpLine, { cwd: allowedOk().dir, level: 'balanced' });
        return (r.log.filter((l) => l.test === 'hook-active').length === 1) || `log ${JSON.stringify(r.log)}`;
      });

      // PV70: --explain.
      const hpExplain = (command, level, cwd) => {
        const f = path.join(hpLogDir, `explain-${++hpN}.jsonl`);
        const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', command, '--cwd', cwd], { encoding: 'utf8', timeout: 30000, input: 'not read',
          env: envWith({ HOOK_POLICY_FILE: HP_LV[level], HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: f }) });
        let j = null;
        try { j = JSON.parse(r.stdout || ''); } catch (_) { j = null; }
        return { status: r.status, j, out: `${r.stdout} ${r.stderr}`, wrote: fs.existsSync(f) };
      };
      hpCase('PV70a', '2(c) --explain on an allowed line at balanced: allow, one passed entry (rule 20, test hook-active), no log line written', () => {
        const e = hpExplain(hpLine, 'balanced', allowedOk().dir);
        const p = e.j && Array.isArray(e.j.passed) ? e.j.passed : [];
        return (e.status === 0 && e.j && e.j.decision === 'allow' && p.length === 1 && p[0].test === 'hook-active' && p[0].rule === 20 && !e.wrote) || `exit ${e.status}: ${e.out}`;
      });
      hpCase('PV70b', '2(c) --explain with a fetch in front prints both passed entries', () => {
        const e = hpExplain(`git fetch origin && ${hpLine}`, 'balanced', allowedOk().dir);
        const t = e.j && Array.isArray(e.j.passed) ? e.j.passed.map((p) => p.test).sort().join(',') : '';
        return (e.status === 0 && e.j && e.j.decision === 'allow' && t === 'fetch-readonly,hook-active') || `exit ${e.status}: ${e.out}`;
      });
      hpCase('PV70c', '2(c) --explain on a refused line prints decision deny, rule 20, test shared, fact hook-active and factWhy state', () => {
        const e = hpExplain(hpLine, 'balanced', hpFix('unset', { path: null }).dir);
        return (e.status === 0 && e.j && e.j.decision === 'deny' && e.j.rule === 20 && e.j.test === 'shared' && e.j.fact === 'hook-active' && e.j.factWhy === 'state') || `exit ${e.status}: ${e.out}`;
      });
      hpCase('PV70d', '2(c) --explain on the same line at strict: deny, test shared, no fact', () => {
        const e = hpExplain(hpLine, 'strict', allowedOk().dir);
        return (e.status === 0 && e.j && e.j.decision === 'deny' && e.j.test === 'shared' && !('fact' in e.j) && !('factWhy' in e.j)) || `exit ${e.status}: ${e.out}`;
      });

      // PV71: --denials counts a fact refusal under its own key (the key's wording is not promised: a count line
      // holding the outcome, rule 20, shared, hook-active and the factWhy).
      hpCase('PV71a', '2(c) --denials (phrase): refusals with fact hook-active are counted apart by factWhy, apart from a plain shared refusal, and the pass is counted', () => {
        const f = path.join(hpLogDir, 'denials.jsonl');
        const at = (m) => new Date(Date.now() - m * 60000).toISOString();
        const base = { hook: 'git-guard', rule: 20, test: 'shared', why: 'subcommand', sub: 'add', outcome: 'refused', caller: 'main', dialect: 'bash' };
        const lines = [
          Object.assign({ t: at(50), hash: '00000000000000d1', fact: 'hook-active', factWhy: 'state' }, base),
          Object.assign({ t: at(40), hash: '00000000000000d2', fact: 'hook-active', factWhy: 'state' }, base),
          Object.assign({ t: at(30), hash: '00000000000000d3', fact: 'hook-active', factWhy: 'words' }, base),
          Object.assign({ t: at(20), hash: '00000000000000d4' }, base),
          Object.assign({ t: at(10), hash: '00000000000000d5', rule: 20, test: 'hook-active', outcome: 'passed' }, { hook: 'git-guard', sub: 'add', caller: 'main', dialect: 'bash' }),
        ];
        fs.writeFileSync(f, `${lines.map((l) => JSON.stringify(l)).join('\n')}\n`);
        const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--denials'], { encoding: 'utf8', timeout: 30000, env: envWith({ HOOK_DENY_LOG: f, HOME: guardHome, USERPROFILE: guardHome }) });
        const counts = (r.stdout || '').split('\n').filter((l) => /^\s*\d+\s{2}/.test(l));
        const state = counts.find((l) => /refused/.test(l) && /rule 20/.test(l) && /hook-active/.test(l) && /state/.test(l));
        const words = counts.find((l) => /refused/.test(l) && /rule 20/.test(l) && /hook-active/.test(l) && /words/.test(l));
        const plain = counts.find((l) => /refused/.test(l) && /rule 20/.test(l) && /shared/.test(l) && !/hook-active/.test(l));
        const passed = counts.find((l) => /passed/.test(l) && /rule 20/.test(l) && /hook-active/.test(l));
        return (r.status === 0 && (r.stdout || '').startsWith('git-guard: 4 denials and 1 passes') && state && /^\s*2\s/.test(state) && words && /^\s*1\s/.test(words) &&
          plain && /^\s*1\s/.test(plain) && passed && /^\s*1\s/.test(passed)) || `exit ${r.status}: ${r.stdout}`;
      });

      // PV72: the advice (phrase). In place of "<sub> is not a read-only command", at balanced and broad.
      const OLD_SENTENCE = 'is not a read-only command';
      const advice = (command, cwd, level) => { const r = hpRun(command, { cwd, level }); return { r, text: r.d && typeof r.d.reason === 'string' ? r.d.reason : '' }; };
      const adviceCase = (id, label, command, fix, extra) => hpCase(id, `2(c) advice (phrase), ${label}: names the part, not "${OLD_SENTENCE}", and the run-on-its-own line fix, at balanced and broad`, () => {
        for (const level of ['balanced', 'broad']) {
          const { r, text } = advice(command, fix().dir, level);
          if (sharedDeny(r)) return `${level}: ${sharedDeny(r)}`;
          if (text.includes(OLD_SENTENCE)) return `${level}: still says "${OLD_SENTENCE}": ${text.slice(0, 300)}`;
          if (!/line of its own/.test(text)) return `${level}: no "line of its own": ${text.slice(0, 300)}`;
          const e = extra(text);
          if (e) return `${level}: ${e}: ${text.slice(0, 400)}`;
        }
        return true;
      });
      adviceCase('PV72a', 'words on the company', 'git -c user.name=x commit -m x && git push origin main', allowedOk,
        (t) => (/option|variable|redirect|pipe/i.test(t) ? null : 'does not name an option, variable, redirection or pipe'));
      adviceCase('PV72b', 'words on the push', `${COMPANY} && git push --receive-pack=x origin main`, allowedOk,
        (t) => (/push/i.test(t) && /option|variable|redirect|pipe|receive-pack/i.test(t) ? null : 'does not name the push\'s option'));
      adviceCase('PV72c', 'state', hpLine, () => hpFix('unset', { path: null }),
        (t) => (/git config/.test(t) ? 'names git config' : (/hook/i.test(t) && /scan/i.test(t) ? null : 'does not say the clone\'s hooks path lacks the scan\'s pre-push')));
      adviceCase('PV72d', 'probe', hpLine, () => hpFix('big', { file: `${HP_TEXT}#${'x'.repeat(66000)}\n` }),
        (t) => (/read|could not/i.test(t) ? null : 'does not say git or the hook file could not be read'));
      hpCase('PV72e', '2(c) advice at strict keeps today\'s sentence ("add is not a read-only command")', () => {
        const { r, text } = advice(hpLine, allowedOk().dir, 'strict');
        return (sharedDeny(r) === null && text.includes(`add ${OLD_SENTENCE}`)) || text.slice(0, 300);
      });
      adviceCase('PV72f', 'words, a variable on the push', `${COMPANY} && HOME=/tmp/elsewhere git push origin main`, allowedOk,
        (t) => (/bare git push/.test(t) && /variable/.test(t) ? null : 'does not say the push passes only bare, or name the variable'));

      // PV73: the push passes 2(c) only as a bare git push word: a variable of any name
      // prefixed to it, any word before its git word, a push in held text, or a command anywhere on the line that
      // sets the environment refuses `words`. Each can change the config git reads (which hooks path) or the
      // policy and owner files the hook's scan reads.
      const W4 = [
        ['a', `${COMPANY} && HOME=/tmp/elsewhere git push origin main`, 'HOME= prefixed to the push'],
        ['b', `${COMPANY} && XDG_CONFIG_HOME=/tmp/x git push origin main`, 'XDG_CONFIG_HOME= prefixed to the push'],
        ['c', `${COMPANY} && HOOK_POLICY_FILE=/tmp/lax.json git push origin main`, 'HOOK_POLICY_FILE= prefixed to the push'],
        ['d', `export HOOK_POLICY_FILE=/tmp/lax.json; ${hpLine}`, 'HOOK_POLICY_FILE exported earlier on the line'],
        ['e', `${COMPANY} && env -i git push origin main`, 'env -i before the push'],
        ['f', `${COMPANY} && env HOME=/tmp/x git push origin main`, 'env HOME= before the push'],
        ['g', `${COMPANY} && sudo git push origin main`, 'sudo before the push'],
        ['h', `${COMPANY} && nohup git push origin main`, 'nohup before the push'],
        ['i', `export HOME=/tmp/x; ${hpLine}`, 'HOME exported earlier on the line'],
        ['j', `HOME=/tmp/x; ${hpLine}`, 'a statement that assigns HOME (an exported variable) earlier on the line'],
        ['k', `unset XDG_CONFIG_HOME; ${hpLine}`, 'unset earlier on the line'],
        ['l', `set -a; ${hpLine}`, 'set earlier on the line'],
        ['m', `${COMPANY} && bash -c 'git push origin main'`, 'the push in held text'],
      ];
      W4.forEach(([k, cmd, label]) => hpCase(`PV73${k}`, `2(c) ${label}: refused at balanced and broad, factWhy words`, () => hpRefused(cmd, { cwd: allowedOk().dir, factWhy: 'words' })));
      hpCase('PV73n', '2(c) PowerShell, $env:HOME assigned earlier on the line: refused at balanced and broad, factWhy words', () =>
        hpRefused("$env:HOME = 'C:\\x'; git add a.txt; git commit -m x; git push origin main", { cwd: allowedOk().dir, tool: 'PowerShell', factWhy: 'words' }));

      // PV74: a word on the line, or a redirection's target, that names a path in this clone's hooks path refuses
      // `words` (the hook file the guard read could change before the push runs it); so does a push piped into a
      // command that writes a file.
      const W5 = [
        ['a', `rm .claude/hooks/git/pre-push; ${hpLine}`, 'rm of the hook file'],
        ['b', `: > .claude/hooks/git/pre-push; ${hpLine}`, 'the hook file emptied by a redirection'],
        ['c', `${hpLine} | tee .claude/hooks/git/pre-push`, 'the push piped into tee of the hook file'],
        ['d', `${hpLine} | tee out.txt`, 'the push piped into tee of another file'],
        ['e', `cat .claude/hooks/git/pre-push && ${hpLine}`, 'any word naming the hook file'],
        ['f', `rm -r .claude/hooks/git && ${hpLine}`, 'the hooks directory itself'],
      ];
      W5.forEach(([k, cmd, label]) => hpCase(`PV74${k}`, `2(c) ${label}: refused at balanced and broad, factWhy words`, () => hpRefused(cmd, { cwd: allowedOk().dir, factWhy: 'words' })));
      hpCase('PV74g', '2(c) the hook file by its absolute path: refused at balanced and broad, factWhy words', () =>
        hpRefused(`rm ${D()}/.claude/hooks/git/pre-push; ${hpLine}`, { cwd: allowedOk().dir, factWhy: 'words' }));
      hpCase('PV74h', '2(c) PowerShell, Remove-Item of the hook file: refused at balanced and broad, factWhy words', () =>
        hpRefused('Remove-Item .claude\\hooks\\git\\pre-push; git add a.txt; git commit -m x; git push origin main', { cwd: allowedOk().dir, tool: 'PowerShell', factWhy: 'words' }));
      hpCase('PV74i', '2(c) PowerShell, the push piped into Tee-Object of the hook file: refused at balanced and broad, factWhy words', () =>
        hpRefused('git add a.txt; git commit -m x; git push origin main | Tee-Object -FilePath .claude\\hooks\\git\\pre-push', { cwd: allowedOk().dir, tool: 'PowerShell', factWhy: 'words' }));

      // PV75: a directory change the guard does not follow (cd or pushd with no directory, -, ~, popd) refuses 2(c).
      // A bare cd and popd keep the fixture's directory as the guard reads it, so 2(c) is asked and refuses `words`;
      // cd ~ and cd - move the guard's reading to a directory whose level cannot be read: today's refusal, no fact.
      hpCase('PV75a', '2(c) a bare cd before the push: refused at balanced and broad, factWhy words', () =>
        hpRefused(`${COMPANY} && cd && git push origin main`, { cwd: allowedOk().dir, factWhy: 'words' }));
      hpCase('PV75b', '2(c) popd before the push: refused at balanced and broad, factWhy words', () =>
        hpRefused(`popd; ${hpLine}`, { cwd: allowedOk().dir, factWhy: 'words' }));
      hpCase('PV75c', '2(c) PowerShell, a bare cd before the push: refused at balanced and broad, factWhy words', () =>
        hpRefused('git add a.txt; git commit -m x; cd; git push origin main', { cwd: allowedOk().dir, tool: 'PowerShell', factWhy: 'words' }));
      hpCase('PV75d', '2(c) cd ~ before the push: refused at balanced and broad, never passed (no fact: the level there cannot be read)', () =>
        hpRefused(`${COMPANY} && cd ~ && git push origin main`, { cwd: allowedOk().dir }));
      hpCase('PV75e', '2(c) cd - before the push: refused at balanced and broad, never passed (no fact: the level there cannot be read)', () =>
        hpRefused(`${COMPANY} && cd - && git push origin main`, { cwd: allowedOk().dir }));

      // PV76: the line's shape. 2(c) reads a line only as git words, directory changes joined by && to the push,
      // and true, :, echo or printf, joined by && or ;; any other command or form refuses `words`. These assign
      // an exported variable (HOME) by a builtin, so the push would run with another HOME.
      const W6 = [
        ['a', `read HOME <<< /tmp/x; ${hpLine}`, 'read HOME <<<'],
        ['b', `read -r HOME < /dev/null; ${hpLine}`, 'read -r HOME'],
        ['c', `printf -v HOME %s /tmp/x; ${hpLine}`, 'printf -v HOME'],
        ['d', `for HOME in /tmp/x; do :; done; ${hpLine}`, 'for HOME in ...'],
        ['e', `mapfile -t HOME <<< /tmp/x; ${hpLine}`, 'mapfile'],
        ['f', `(( HOME = 1 )); ${hpLine}`, '(( HOME = 1 ))'],
        ['g', `let HOME=1; ${hpLine}`, 'let HOME=1'],
        ['h', `getopts a HOME; ${hpLine}`, 'getopts a HOME'],
        ['i', `${COMPANY} || ${HP_PUSH}`, '|| before the push'],
        ['j', `{ ${COMPANY}; } && ${HP_PUSH}`, 'a brace group'],
        ['k', `echo x > out.txt; ${hpLine}`, 'echo with a redirection'],
      ];
      W6.forEach(([k, cmd, label]) => hpCase(`PV76${k}`, `2(c) ${label} on the line: refused at balanced and broad, factWhy words`, () => hpRefused(cmd, { cwd: allowedOk().dir, factWhy: 'words' })));
      hpCase('PV76l', '2(c) true, : and echo on the line, joined by ; and &&: allowed with one hook-active line', () =>
        hpAllowed(`true; : && echo start; ${hpLine}`, { cwd: allowedOk().dir, sub: 'add' }));
      adviceCase('PV76m', 'the shape', `let HOME=1; ${hpLine}`, allowedOk,
        (t) => (/does not read/.test(t) ? null : 'does not say the line holds a form the test does not read'));

      // PV77: a directory change the shell may not make. From a clone without the hook, each line below moves the
      // guard's reading into the fixture that has it while the shell stays put (a subshell, a pipe, a failed &&,
      // a background job, a cd followed by ;): 2(c) follows a directory change only when it is joined by && to
      // every command up to the push, so each refuses `words`.
      const NOHOOK = () => hpFix('unset', { path: null });
      const W7 = [
        ['a', () => `(cd ${D()}); ${hpLine}`, 'a cd in a subshell'],
        ['b', () => `cd ${D()} | cat; ${hpLine}`, 'a cd piped into cat'],
        ['c', () => `false && cd ${D()}; ${hpLine}`, 'a cd after a failed &&'],
        ['d', () => `test -d ../zz && cd ${D()}; ${hpLine}`, 'a cd after test -d &&'],
        ['e', () => `cd ${D()} & ${hpLine}`, 'a cd in the background'],
        ['f', () => `cd ${D()}; ${hpLine}`, 'a cd followed by ;'],
        ['g', () => `cd ${D()} && git status; ${hpLine}`, 'a cd joined by && to a command, then ; before the push'],
      ];
      W7.forEach(([k, cmd, label]) => hpCase(`PV77${k}`, `2(c) ${label}: refused at balanced and broad, factWhy words`, () => hpRefused(cmd(), { cwd: NOHOOK().dir, factWhy: 'words' })));

      // PV78: a command in a substitution of a git word runs before the push, so 2(c) reads it too: only cat,
      // echo, printf without -v and a read-only git word pass, with no redirection out (a nested substitution by
      // the same rule). A cd in a Bash substitution moves nothing, and the guard no longer reads it as moving.
      // a to c run from a clone without the hook, naming the fixture that has it; the rest from the fixture.
      const W8 = [
        ['a', () => `git commit -m "$(cd ${D()}; echo m)" && ${HP_PUSH}`, NOHOOK, 'a cd and echo in the message\'s substitution'],
        ['b', () => `git commit -m "$(cd ${D()})m" && ${HP_PUSH}`, NOHOOK, 'a cd in the message\'s substitution'],
        ['c', () => `git log -1 --format="$(cd ${D()})" && git commit -am x && ${HP_PUSH}`, NOHOOK, 'a cd in a read-only word\'s substitution'],
        ['d', () => `git commit -m "$(printf '[core]\\n\\thooksPath = /nowhere\\n' >> .git/config; echo msg)" && ${HP_PUSH}`, allowedOk, 'printf >> .git/config in the substitution'],
        ['e', () => `git commit -m "$(rm -r .claude/hooks; echo msg)" && ${HP_PUSH}`, allowedOk, 'rm -r of the hooks parent in the substitution'],
        ['f', () => `git commit -m "\`rm -r .claude/hooks; echo msg\`" && ${HP_PUSH}`, allowedOk, 'the same in backticks'],
        ['g', () => `git commit -m "$(echo $(rm -r .claude/hooks))" && ${HP_PUSH}`, allowedOk, 'rm in a substitution inside the substitution'],
        ['h', () => `git commit -m "\${ cd ${D()}; echo m; }" && ${HP_PUSH}`, NOHOOK, 'a cd in \${ ...; } (runs in the shell itself)'],
      ];
      W8.forEach(([k, cmd, fx, label]) => hpCase(`PV78${k}`, `2(c) ${label}: refused at balanced and broad, factWhy words`, () => hpRefused(cmd(), { cwd: fx().dir, factWhy: 'words' })));
      hpCase('PV78i', '2(c) PowerShell, Add-Content .git\\config in the message\'s substitution: refused at balanced and broad, factWhy words', () =>
        hpRefused('git commit -m $(Add-Content .git\\config "[core]`n`thooksPath = C:/nowhere"; \'m\'); git push origin main', { cwd: allowedOk().dir, tool: 'PowerShell', factWhy: 'words' }));
      hpCase('PV78j', '2(c) echo $(cat m.txt) in the message (a substitution inside it, read by the same rule): allowed with one hook-active line', () =>
        hpAllowed(`git commit -m "$(echo $(cat m.txt))" && ${HP_PUSH}`, { cwd: allowedOk().dir, sub: 'commit' }));
      hpCase('PV78k', '2(c) git rev-parse in the message\'s substitution (a read-only word): allowed with one hook-active line', () =>
        hpAllowed(`git commit -m "$(git rev-parse --short HEAD)" && ${HP_PUSH}`, { cwd: allowedOk().dir, sub: 'commit' }));
      // Bash runs code in a word's expansion, in the shell itself: arithmetic that assigns ($[ ], a substring
      // offset, a subscript) and a prompt expansion (${x@P}). In Bash, 2(c) passes only $NAME, ${NAME}, a special
      // parameter, $( ) or backticks, and $'...'; any other $ form refuses. (Plain strings: the lines hold ${.)
      const W10 = [
        ['l', 'git commit -m "m$[HOME=1]" && git push origin main', '$[HOME=1] in a commit message'],
        ['m', 'git tag -m "$[HOME=1]" v3 && git push origin main', '$[HOME=1] in a tag message'],
        ['n', 'git log -1 --format="$[HOME=1]" && git commit -am x && git push origin main', '$[HOME=1] in a log format'],
        ['o', 'git commit -m "$(echo $[HOME=1])" && git push origin main', '$[HOME=1] inside $(echo ...)'],
        ['p', 'git commit -m "${x:HOME=3}" && git push origin main', 'a substring offset that assigns'],
        ['q', 'git commit -m "${x:0:HOME=2}" && git push origin main', 'a substring length that assigns'],
        ['r', 'git commit -m "${x[HOME=4]}" && git push origin main', 'a subscript that assigns'],
        ['s', 'git commit -m "${#x[HOME=4]}" && git push origin main', 'a length of a subscript that assigns'],
        ['t', 'git commit -m "${x:=\\$(rm -r .claude/hooks)}${x@P}" && git push origin main', '${x:=...} then ${x@P} (prompt expansion runs it)'],
      ];
      W10.forEach(([k, cmd, label]) => hpCase(`PV78${k}`, `2(c) ${label}: refused at balanced and broad, factWhy words`, () => hpRefused(cmd, { cwd: allowedOk().dir, factWhy: 'words' })));
      hpCase('PV78u', '2(c) a plain ${NAME} in the message: allowed with one hook-active line', () =>
        hpAllowed('git commit -m "m ${HOME}" && git push origin main', { cwd: allowedOk().dir, sub: 'commit' }));
      // Bash builds a refused $ form from other text before expanding: a backslash-newline is removed, and brace
      // expansion leaves $ as the end of an alternative. Any backslash-newline refuses, and a $ passes only by the
      // character after it, so each of these refuses too.
      const W11 = [
        ['v', 'git commit -m "m$\\\n[HOME=1]" && git push origin main', 'a backslash-newline between $ and [ (quoted)'],
        ['w', 'git commit -m m$\\\n[HOME=1] && git push origin main', 'a backslash-newline between $ and [ (unquoted)'],
        ['x', 'git commit -m "$\\\n{x:HOME=3}" && git push origin main', 'a backslash-newline before an offset that assigns'],
        ['y', 'git commit -m "$\\\n{x:=\\$(echo r)}$\\\n{x@P}" && git push origin main', 'a backslash-newline before ${x:=...} and ${x@P}'],
        ['z', 'git commit -m m{$,}[HOME=1] && git push origin main', 'brace expansion building $[ ({$,})'],
        ['aa', 'git commit -m m{,$}[HOME=1] && git push origin main', 'brace expansion building $[ ({,$})'],
        ['ab', 'git commit -m {$,}{x:HOME=3} && git push origin main', 'brace expansion building an offset that assigns'],
        ['ac', 'git commit -m {$,}{x[HOME=4]} && git push origin main', 'brace expansion building a subscript that assigns'],
        ['ad', 'git commit -m {$,}{x:=\\$\\(echo\\ r\\)}{$,}{x@P} && git push origin main', 'brace expansion building ${x:=...} and ${x@P}'],
      ];
      // Git Bash continues a line at a backslash, any CRs and a LF too.
      W11.push(['af', 'git commit -m "m$(echo x\\\r\r\n)" && git push origin main', 'a backslash, two CRs and a LF inside the substitution']);
      W11.forEach(([k, cmd, label]) => hpCase(`PV78${k}`, `2(c) ${label}: refused at balanced and broad, factWhy words`, () => hpRefused(cmd, { cwd: allowedOk().dir, factWhy: 'words' })));
      hpCase('PV78ae', '2(c) "$$" (a special parameter) in the message: allowed with one hook-active line', () =>
        hpAllowed('git commit -m "$$" && git push origin main', { cwd: allowedOk().dir, sub: 'commit' }));

      // PV79: PowerShell's push pipes only into Select-Object -First or -Last <n> (cat is Get-Content there,
      // head and tail are not its own).
      hpCase('PV79a', '2(c) PowerShell, the push piped into Select-Object -Last 3: allowed with one hook-active line', () =>
        hpAllowed('git commit -am x; git push origin main 2>&1 | Select-Object -Last 3', { cwd: allowedOk().dir, tool: 'PowerShell', sub: 'commit', dialect: 'powershell' }));
      const W9 = [
        ['b', 'git commit -am x; git push origin main | cat', '| cat'],
        ['c', 'git commit -am x; git push origin main | tail -3', '| tail -3'],
        ['d', 'git commit -am x; git push origin main | Select-Object -Skip 1', '| Select-Object -Skip 1'],
      ];
      W9.forEach(([k, cmd, label]) => hpCase(`PV79${k}`, `2(c) PowerShell, the push piped into ${label}: refused at balanced and broad, factWhy words`,
        () => hpRefused(cmd, { cwd: allowedOk().dir, tool: 'PowerShell', factWhy: 'words' })));
    }
  }
}

// ---------- ADR 0039 P7: the identities file (groups PJ, GO and GL41-GL47; contract section 9, "Section 3") ----------
// Written before the code exists. Emails are built from pieces, as the PV block does. The scan's notices
// are read by what they name (a line number, the push's URL), never by their wording, which is not promised.
// `.invalid` addresses are placeholders the email class does not read, so the second identity uses the
// same made-up internal domain PV58a does.
{
  const group = (g) => !opt.only || opt.only.startsWith(g) || g.startsWith(opt.only);
  if (['PJ', 'GO', 'GL'].some(group)) {
    const AT = '@';
    const WIN = process.platform === 'win32';
    const SCAN = require(path.join(HOOKS, 'privacy-scan.js'));
    const SCAN_JS = path.join(HOOKS, 'privacy-scan.js');
    const PJ_ID = { name: 'hooks-test', email: `hooks-test${AT}example.invalid` };
    const A = { name: 'Quill Harbor', email: `quill.harbor${AT}corp.internal` };
    const B = { name: 'Rowan Fell', email: `rowan.fell${AT}corp.internal` };
    const WEB = { name: 'GitHub', email: `noreply${AT}github` + '.com' };
    const ZERO = '0'.repeat(40);
    const UNREAD_ROOT = /[\s?#%]/.test(scratch); // a scratch path no prefix can hold: the pairing cases skip
    const TODAY = 'not listed in the pushed repository\'s privacy.identities; nothing in the files or messages is flagged. Ask the user whether this identity may publish here. ' +
      'On yes, the main session adds it to privacy.identities in .claude/hooks/policy.json, commits that edit, and the push is run again; no agent, brief or hook grant edits the list. ' +
      'On no, the commits are re-authored first. ADR 0018.';
    const IDFILE = 'privacy-identities.txt';

    // ---- fixtures ----
    const gq = (dir, args, who, env) => {
      const id = who || PJ_ID;
      const r = spawnSync('git', ['-C', dir, '-c', `user.name=${id.name}`, '-c', `user.email=${id.email}`, '-c', 'commit.gpgsign=false', '-c', 'tag.gpgsign=false', ...args],
        { encoding: 'utf8', env: env || process.env });
      if (r.status !== 0) { process.stderr.write(`test-hooks: git ${args.join(' ')} failed: ${r.stderr}\n`); process.exit(2); }
      return (r.stdout || '').trim();
    };
    // The text section 3 reads a local directory remote as, written here without the function under test.
    const keyOfDir = (p) => {
      let t = p.replace(/\\/g, '/');
      if (WIN && /^[A-Za-z]:\//.test(t)) t = t[0].toLowerCase() + t.slice(1);
      return t.replace(/\/+$/, ''); // a .git is kept (the review of P7's build)
    };
    const parentOf = (k) => k.slice(0, k.lastIndexOf('/'));
    const lastOf = (k) => k.slice(k.lastIndexOf('/') + 1);
    // A repository with a bare origin <o> holding one pushed commit by the listed identity, a second bare
    // directory <o2>, and the outgoing commits (default: one by A, author and committer). A commit is
    // { who } or { author, committer }, with msg and files.
    const mkFix = (name, commits, origin) => {
      const dir = path.join(scratch, `pj-${name}`);
      const o = origin || `${dir}-origin.git`;
      fs.mkdirSync(path.dirname(o), { recursive: true });
      const o2 = `${dir}-second.git`;
      fs.mkdirSync(dir, { recursive: true });
      gq(scratch, ['init', '-q', '--bare', o]);
      gq(scratch, ['init', '-q', '--bare', o2]);
      gq(dir, ['init', '-q']);
      gq(dir, ['checkout', '-q', '-b', 'main']);
      fs.writeFileSync(path.join(dir, 'base.txt'), 'base\n');
      gq(dir, ['add', '-A']);
      gq(dir, ['commit', '-q', '-m', 'base']);
      gq(dir, ['remote', 'add', 'origin', o]);
      gq(dir, ['push', '-q', 'origin', 'main']);
      for (const c of commits || [{ who: A }]) {
        for (const [rel, text] of Object.entries(c.files || {})) { fs.mkdirSync(path.dirname(path.join(dir, rel)), { recursive: true }); fs.writeFileSync(path.join(dir, rel), text); }
        gq(dir, ['add', '-A']);
        const au = c.author || c.who || PJ_ID;
        const cm = c.committer || c.who || PJ_ID;
        const env = Object.assign({}, process.env, { GIT_AUTHOR_NAME: au.name, GIT_AUTHOR_EMAIL: au.email, GIT_COMMITTER_NAME: cm.name, GIT_COMMITTER_EMAIL: cm.email });
        gq(dir, ['commit', '-q', '--allow-empty', '-m', c.msg || 'change'], PJ_ID, env);
      }
      return { dir, o, o2, k: keyOfDir(o), k2: keyOfDir(o2), sha: gq(dir, ['rev-parse', 'HEAD']) };
    };
    const FX = mkFix('a'); // the fixture: one outgoing commit by A
    const CLEAN = mkFix('clean', [{ who: PJ_ID }]);
    const kk = FX.k;

    // ---- policies, homes, runners ----
    const mkPolicy = (level, emptyIds) => {
      const git = Object.assign({}, HATCHERY_POLICY.git);
      delete git.refusals;
      if (level) git.refusals = level;
      return scratchPolicy(`pj-${level || 'none'}-${emptyIds ? 'empty' : 'ids'}`,
        Object.assign({}, HATCHERY_POLICY, { git, privacy: { allow: [], identities: emptyIds ? [] : [PJ_ID] } }));
    };
    const POL = { none: mkPolicy(null), balanced: mkPolicy('balanced'), broad: mkPolicy('broad'), strict: mkPolicy('strict'), empty: mkPolicy(null, true) };
    const ABSENT = null;
    const DIRF = Symbol('directory');
    let hN = 0;
    const mkHome = (content) => {
      const h = path.join(scratch, `pj-home-${++hN}`);
      fs.mkdirSync(path.join(h, '.claude'), { recursive: true });
      const f = path.join(h, '.claude', IDFILE);
      if (content === DIRF) fs.mkdirSync(f); else if (content !== ABSENT) fs.writeFileSync(f, content);
      return h;
    };
    const L = (prefix, who) => `${prefix} ${(who || A).name} ${(who || A).email}`;
    const file = (...lines) => `${lines.join('\n')}\n`;
    const sc = (fix, args, o) => {
      const x = o || {};
      const h = x.home === undefined ? guardHome : x.home;
      const r = spawnSync(NODE, [SCAN_JS, ...args], {
        cwd: fix.dir || fix, input: x.input || '', encoding: 'utf8', timeout: 60000,
        env: envWith(Object.assign({ HOOK_POLICY_FILE: x.policy || POL.none, HOME: h, USERPROFILE: h, HOOK_DENY_LOG: x.log === undefined ? DENY_LOG : x.log }, x.env || {})),
      });
      return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
    };
    const show = (r) => `exit ${r.code}, stdout ${JSON.stringify(r.out)}, stderr ${JSON.stringify(r.err)}`;
    const baseErr = new Set(sc(CLEAN, []).err.split('\n'));
    // The notice lines a run printed beyond the ones a clean push prints anyway.
    const extraOf = (r) => r.err.split('\n').filter((l) => l.trim() && !baseErr.has(l)).join('\n');
    const hasNum = (t, n) => new RegExp(`(^|[^\\w/.-])${n}(?![\\w/.-])`).test(t);
    const leaks = (t, extra) => [A.name, A.email, B.email, ...(extra || [])].filter((s) => t.toLowerCase().includes(s.toLowerCase()));
    const jsonOf = (r) => { try { return JSON.parse(r.out); } catch (_) { return null; } };
    const pjCase = (id, label, check) => { if (selected(id)) { let p; try { p = check(); } catch (e) { p = `threw ${e && e.message}`; } report(id, label, p === true, p); } };
    const pairCase = (id, label, check) => {
      if (UNREAD_ROOT) { if (selected(id)) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} the scratch root holds a blank, ?, # or %, which no prefix can hold\n`); } return; }
      pjCase(id, label, check);
    };
    const tableCase = (id, label, rows, fn) => pjCase(id, label, () => {
      const bad = [];
      for (const [input, want] of rows) {
        let got;
        try { got = fn(input); } catch (e) { got = `threw ${e && e.message}`; }
        if (got !== want) bad.push(`${JSON.stringify(input)} -> ${JSON.stringify(got)}, want ${JSON.stringify(want)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    const rk = (u) => SCAN.remoteKey(u);
    const il = (text) => SCAN.identityLines(text);

    // ---- remoteKey, in-process ----
    const REPO = 'host.example/acct/repo';
    const REPO_GIT = 'host.example/acct/repo.git';
    tableCase('PJ01', 'remoteKey reads every ordinary URL as host.example/acct/repo, and one written with .git as host.example/acct/repo.git (the .git kept)', [
      ['https://host.example/acct/repo', REPO], ['http://host.example/acct/repo', REPO], [`ssh://git${AT}host.example/acct/repo`, REPO],
      ['git://host.example/acct/repo', REPO], [`https://user:tok${AT}Host.Example/acct/repo/`, REPO], [`git${AT}host.example:acct/repo`, REPO],
      [`alice${AT}host.example:acct/repo`, REPO], ['host.example:acct/repo', REPO],
      ['https://host.example/acct/repo.git', REPO_GIT], ['http://host.example/acct/repo.git', REPO_GIT], [`ssh://git${AT}host.example/acct/repo.git`, REPO_GIT],
      ['git://host.example/acct/repo.git', REPO_GIT], [`https://user:tok${AT}Host.Example/acct/repo.git/`, REPO_GIT], ['https://host.example/acct/repo.git//', REPO_GIT],
      [`git${AT}host.example:acct/repo.git`, REPO_GIT],
    ], rk);
    tableCase('PJ02', 'remoteKey keeps a written port, path case, the leading slash of a short ssh path and every .git, and never shortens a host', [
      [`ssh://git${AT}host.example:2222/acct/repo.git`, 'host.example:2222/acct/repo.git'],
      ['https://host.example:443/acct/repo', 'host.example:443/acct/repo'], [`ssh://git${AT}host.example:22/acct/repo`, 'host.example:22/acct/repo'],
      ['host.example:2222/acct/repo', 'host.example/2222/acct/repo'],
      ['host.example:/srv/acct/repo.git', 'host.example//srv/acct/repo.git'],
      ['https://host.example/Acct/Repo', 'host.example/Acct/Repo'],
      ['https://host.example/acct/repo.git.git', 'host.example/acct/repo.git.git'],
      ['https://host.example/acct/repo.wiki.git', 'host.example/acct/repo.wiki.git'],
      ['https://host.example', 'host.example'], ['https://host.example/', 'host.example'],
      ['https://host.example.git', 'host.example.git'], [`ssh://git${AT}host.example.git/`, 'host.example.git'], ['host.example.git:', 'host.example.git'],
      ['host.example.git:acct/repo', 'host.example.git/acct/repo'],
      ['https://host.example/team-a.git', 'host.example/team-a.git'], ['host.example:team-a.git', 'host.example/team-a.git'],
      [`evil.example:x${AT}host.example/acct/repo.git`, `evil.example/x${AT}host.example/acct/repo.git`],
    ], rk);
    tableCase('PJ03', 'remoteKey reads a directory, and a drive or a UNC path by the platform, the .git kept', WIN ? [
      ['C:\\work\\acct\\repo.git', 'c:/work/acct/repo.git'], ['C:/work/acct/repo.git/', 'c:/work/acct/repo.git'],
      ['\\\\server\\share\\repo.git', '//server/share/repo.git'], ['//server/share/repo.git', '//server/share/repo.git'],
    ] : [['/srv/git/acct/repo.git/', '/srv/git/acct/repo.git'], ['/x/team.git', '/x/team.git'], ['C:/work/acct/repo.git', 'c//work/acct/repo.git']], rk);
    const UNREAD = [
      '', 'https://host.example/a b', 'https://host.example/a\tb', '/',
      'https://host.example/acct/../other/repo.git', `git${AT}host.example:acct/../other/repo`, '/srv/acct/../other', 'https://host.example/acct/./repo',
      'https://host.example/acct/%2e%2e/other/repo', 'https://host.example/acct/repo?x=1',
      `https://a.example?${AT}host.example/acct/repo`, `https://a.example#${AT}host.example/acct/repo`,
      `https://host.example\\acct\\${AT}evil.example/x.git`, 'https://host.example/acct\\..\\other/repo',
      `https://a${AT}b${AT}host.example/acct/repo`, `x${AT}y${AT}host.example:acct/repo`,
      '[host.example]:acct/repo', 'ssh://[::1]/x', '-oProxyCommand=x:acct/repo', 'https:///acct/repo', ':acct/repo',
      'https://host.example:22a/acct/repo', 'https://host.example:/acct/repo', 'https://host_x.example/acct/repo',
      'file:///srv/x.git', `git+ssh://git${AT}host.example/acct/repo`, 'SSH://host.example/acct/repo', 'ext::sh -c x',
      'persistent-https::https://host.example/acct/repo', '../repo.git', 'repo.git', 'origin', './a:b',
      // From the review of P7's build: a remote helper's address and any ::, nothing trimmed, a segment .git alone.
      'foo::bar/x', 'host.example::acct/repo', `git${AT}host.example::acct/repo`, 'https://host.example/acct/a::b',
      ' https://host.example/acct/repo', 'https://host.example/acct/repo ',
      '/work/proj/.git', '/.git', 'https://host.example/acct/.git', 'https://host.example/.git/x', 'host.example:.git',
    ];
    // On Windows a directory with no drive (Git for Windows reads /x/... as drive X, any other /... from its own directory).
    if (WIN) UNREAD.push('C:repo.git', '/srv/git/acct/repo.git', '/x/team.git', '/x', '\\srv\\repo.git');
    tableCase('PJ04', 'remoteKey gives null for every URL the scan cannot read as one place', UNREAD.map((u) => [u, null]), rk);

    // ---- identityLines, in-process ----
    tableCase('PJ05', 'identityLines reads a prefix with its host lower-cased, / for \\, its trailing / dropped, a .git kept and its path case kept', [
      ['Host.Example/Acct/', 'host.example/Acct'], ['HOST.EXAMPLE', 'host.example'], ['host.example:2222/acct/', 'host.example:2222/acct'],
      ['host.example/acct/repo.git/', 'host.example/acct/repo.git'], ['/Srv/Git/', '/Srv/Git'], ['C:\\Work\\Acct\\', 'c:/Work/Acct'], ['\\\\Server\\Share\\', '//Server/Share'],
    ], (p) => { const r = il(`${L(p)}\n`); return r.lines.length === 1 ? r.lines[0].prefix : `lines ${JSON.stringify(r)}`; });
    pjCase('PJ06', 'identityLines lower-cases the email and keeps the name as written, with its inner blanks', () => {
      const r = il(`host.example/acct/ Quill   Q. Harbor Quill.Harbor${AT}Corp.Internal\n`);
      const l = r.lines && r.lines[0];
      return (l && l.name === 'Quill   Q. Harbor' && l.email === `quill.harbor${AT}corp.internal` && l.n === 1 && r.malformed.length === 0) || JSON.stringify(r);
    });
    pjCase('PJ07', 'identityLines numbers lines from 1, counting skipped ones: a comment, a blank, good, malformed, good gives 3 and 5 and malformed 4', () => {
      const r = il(`# note\n\n${L('host.example/a/')}\nonly-two-fields x\n${L('host.example/b/')}\n`);
      return (JSON.stringify(r.lines.map((l) => l.n)) === '[3,5]' && JSON.stringify(r.malformed) === '[4]') || JSON.stringify(r);
    });
    pairCase('PJ08', 'remoteKey of the scratch remote is the text the harness builds its prefixes from', () => rk(FX.o) === kk || `${JSON.stringify(rk(FX.o))} vs ${kk}`);

    // ---- the file's lines: a good line for A under <k>/ beside the line named ----
    const good = L(`${kk}/`);
    const passNoNotice = (id, label, content, fix) => pairCase(id, label, () => {
      const r = sc(fix || FX, [], { home: mkHome(content) });
      return (r.code === 0 && extraOf(r) === '') || show(r);
    });
    passNoNotice('PJ10a', 'no notice for comment lines and blank lines beside the good line', file('# a comment', '', good, '   ', '# another'));
    passNoNotice('PJ10b', 'no notice for a byte-order mark before the first line', `\ufeff${file(good)}`);
    passNoNotice('PJ10c', 'no notice for CRLF line ends', `${good}\r\n# c\r\n`);
    passNoNotice('PJ10d', 'no notice for tabs between the fields', `${kk}/\t${A.name}\t${A.email}\n`);
    const THREE = { name: 'Quill Q Harbor', email: A.email };
    const three = mkFix('three', [{ who: THREE }]);
    passNoNotice('PJ10e', 'no notice for a name of three words, the commit\'s name the same', `${three.k}/ ${THREE.name} ${THREE.email}\n`, three);
    const HASH = { name: 'Quill #Harbor', email: A.email };
    const hashFix = mkFix('hash', [{ who: HASH }]);
    passNoNotice('PJ10f', 'no notice for a line whose name holds #', `${hashFix.k}/ ${HASH.name} ${HASH.email}\n`, hashFix);
    const badLine = (id, label, line, mustNotShow) => pairCase(id, label, () => {
      const r = sc(FX, [], { home: mkHome(file(good, line)) });
      const e = extraOf(r);
      const shown = leaks(e, mustNotShow);
      return (r.code === 0 && hasNum(e, 2) && shown.length === 0) || `${show(r)}; notice ${JSON.stringify(e)} leaks ${JSON.stringify(shown)}`;
    });
    badLine('PJ11a', 'a notice names line 2, not its text, for a line of two fields', `${kk}/ ${A.email}`);
    badLine('PJ11b', 'a notice names line 2 for a * in the prefix', L(`${kk}/*`), [`${kk}/*`]);
    badLine('PJ11c', 'a notice names line 2 for a last field with no @', `${kk}/ ${A.name} quill.harbor.corp.internal`);
    badLine('PJ11d', 'a notice names line 2 for a last field with two @', `${kk}/ ${A.name} quill${AT}harbor${AT}corp.internal`);
    badLine('PJ11e', 'a notice names line 2 for an email in angle brackets', `${kk}/ ${A.name} <${A.email}>`);
    badLine('PJ11f', 'a notice names line 2 for a pasted https:// prefix', L('https://host.example/acct/'), ['host.example/acct']);
    badLine('PJ11g', 'a notice names line 2 for a git@host:path prefix', L(`git${AT}host.example:acct/`), ['host.example:acct']);
    badLine('PJ11h', 'a notice names line 2 for a .. segment in the prefix', L('host.example/acct/../x/'), ['acct/../x']);
    badLine('PJ11i', 'a notice names line 2 for the prefix / alone', L('/'));
    badLine('PJ11j', 'a notice names line 2 for a line holding a NUL byte', `${kk}/x\u0000y ${A.name} ${A.email}`);
    badLine('PJ11k', 'a notice names line 2 for a prefix holding :: (a remote helper\'s address)', L('foo::bar/'), ['foo::bar']);
    badLine('PJ11l', 'a notice names line 2 for a prefix with a segment .git alone', L('host.example/acct/.git/'), ['acct/.git']);
    pairCase('PJ12', 'twelve malformed lines: the notice names the first ten line numbers and a count of the other two', () => {
      const bad = [];
      for (let i = 0; i < 12; i++) bad.push(`p${i} only${AT}two.invalid`);
      const lines = [...Array(20).fill('# pad'), good, ...bad]; // good is line 21, the malformed lines are 22 to 33
      const r = sc(FX, [], { home: mkHome(file(...lines)) });
      const e = extraOf(r);
      const named = []; for (let n = 22; n <= 31; n++) if (hasNum(e, n)) named.push(n);
      return (r.code === 0 && named.length === 10 && !hasNum(e, 32) && !hasNum(e, 33) && /(^|[^\w/.-])(2|two)(?![\w/.-])/.test(e) && /more|other|rest/i.test(e)) || `${show(r)}; named ${named.length}`;
    });
    pairCase('PJ13', 'with only a malformed line in the file the push is a hit and the notice names its line', () => {
      const r = sc(FX, [], { home: mkHome(file('# c', '', `${kk}/ ${A.email}`)) });
      return (r.code === 1 && r.out.includes('HIT identity') && hasNum(extraOf(r), 3) && leaks(extraOf(r)).length === 0) || show(r);
    });
    pairCase('PJ14', 'a file saved as UTF-16 holding the good line is a hit and the notice names its lines', () => {
      const text = `# a\n# b\n${good}\n`;
      const r = sc(FX, [], { home: mkHome(Buffer.from(`\ufeff${text}`, 'utf16le')) });
      const e = extraOf(r);
      return (r.code === 1 && r.out.includes('HIT identity') && [1, 2, 3].every((n) => hasNum(e, n)) && leaks(e).length === 0) || show(r);
    });

    // ---- passing prefixes ----
    const passWith = (id, label, content, o) => pairCase(id, label, () => {
      const r = sc((o && o.fix) || FX, (o && o.args) || [], { home: mkHome(content), policy: o && o.policy, input: o && o.input, env: o && o.env });
      return (r.code === 0 && (!o || !o.check || o.check(r) === true)) || show(r);
    });
    passWith('PJ15a', 'passes: a line for A under <k>/', file(good));
    passWith('PJ15b', 'passes: a line for A under <k> without the slash', file(L(kk)));
    passWith('PJ15c', 'passes: a line for A under the parent of <k>', file(L(`${parentOf(kk)}/`)));
    if (WIN) {
      passWith('PJ15d', 'passes on Windows: the prefix written with \\ for /', file(L(`${kk.replace(/\//g, '\\')}\\`)));
      passWith('PJ15e', 'passes on Windows: the prefix with the drive letter in upper case', file(L(`${kk[0].toUpperCase()}${kk.slice(1)}/`)));
    } else for (const id of ['PJ15d', 'PJ15e']) if (selected(id)) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} Windows only\n`); }
    passWith('PJ15f', 'passes: the email in another case', file(`${kk}/ ${A.name} ${A.email.toUpperCase()}`));
    passWith('PJ16a', 'passes under empty identities, and the identity class\'s notice is still printed', file(good), { policy: POL.empty, check: (r) => r.err.includes('privacy.identities is empty') || 'no identity-class notice' });
    const tagFix = mkFix('tag', [{ who: PJ_ID }]);
    gq(tagFix.dir, ['tag', '-a', 'v1', '-m', 'tagged'], A);
    passWith('PJ16b', 'passes: an annotated tag pushed whose tagger is A', file(L(`${tagFix.k}/`)), { fix: tagFix, args: ['v1'] });
    const webFix = mkFix('web', [{ author: A, committer: WEB }]);
    passWith('PJ16c', 'passes: author A and committer GitHub with its own address, as before', file(L(`${webFix.k}/`)), { fix: webFix });
    passWith('PJ16d', 'passes at broad', file(good), { policy: POL.broad });
    passWith('PJ16e', 'passes with the level set to balanced', file(good), { policy: POL.balanced });

    // ---- hits ----
    const hitWith = (id, label, content, o) => pairCase(id, label, () => {
      const r = sc((o && o.fix) || FX, (o && o.args) || [], { home: mkHome(content), policy: o && o.policy, input: o && o.input });
      return (r.code === 1 && (!o || !o.check || o.check(r) === true)) || show(r);
    });
    pjCase('PJ17a', 'a hit with the file absent and with it empty alike: today\'s hits, and no notice names the file', () => {
      const a = sc(FX, [], { home: mkHome(ABSENT) });
      const b = sc(FX, [], { home: mkHome('') });
      return (a.code === 1 && b.code === 1 && a.out === b.out && a.err === b.err && a.out.includes('HIT identity') && !a.err.includes('identities')) || `${show(a)} / ${show(b)}`;
    });
    hitWith('PJ17b', 'a hit: a line for A under <k2>/ only', file(L(`${FX.k2}/`)));
    hitWith('PJ17c', 'a hit: a line under <k>-two/, which is not a path below <k>', file(L(`${kk}-two/`)));
    const swapCase = `${parentOf(kk)}/${lastOf(kk)[0].toUpperCase()}${lastOf(kk).slice(1)}`;
    hitWith('PJ17d', 'a hit: a line under <k>/ with one letter of a directory name in another case', file(L(`${swapCase}/`)));
    hitWith('PJ17e', 'a hit: the name in another case', file(`${kk}/ ${A.name.toLowerCase()} ${A.email}`));
    hitWith('PJ17f', 'a hit: the name with a word more', file(`${kk}/ ${A.name} Jr ${A.email}`));
    hitWith('PJ17g', 'a hit: the name\'s two words with two blanks between them', file(`${kk}/ Quill  Harbor ${A.email}`));
    hitWith('PJ17h', 'a hit: another address', file(`${kk}/ ${A.name} other.harbor${AT}corp.internal`));
    const mixed = mkFix('mixed', [{ author: A, committer: B }]);
    hitWith('PJ17i', 'a hit: the author\'s line present and the committer another identity gives the committer\'s hits only', file(L(`${mixed.k}/`)), {
      fix: mixed, args: ['--json'],
      check: (r) => { const o = jsonOf(r); return (o && o.hits.length > 0 && o.hits.every((h) => h.where.endsWith(' committer'))) || show(r); },
    });
    pjCase('PJ17j', 'under empty identities with no line an unlisted author and committer are email hits, as PV58a', () => {
      const r = sc(FX, ['--json'], { home: mkHome(ABSENT), policy: POL.empty });
      const o = jsonOf(r);
      const at = (w) => o && o.hits.some((h) => h.class === 'email' && h.where.endsWith(` ${w}`));
      return (r.code === 1 && at('author') && at('committer') && !o.hits.some((h) => h.class === 'identity')) || show(r);
    });
    const trail = mkFix('trailer', [{ who: A, msg: `change\n\nSigned-off-by: ${A.name} <${A.email}>`, files: { 'a.txt': `mail ${A.email}\n` } }]);
    // Changed in place by ADR 0039 P8a (the owner's answer, contract section 3): the paired fields' address passes in
    // that commit's message, so its Signed-off-by line adds no hit; the added line's stays.
    hitWith('PJ17k', 'with the fields paired, A\'s address in an added line is still an email hit, its Signed-off-by line in that commit\'s message is not, and no field is', file(L(`${trail.k}/`)), {
      fix: trail, args: ['--json'],
      check: (r) => {
        const o = jsonOf(r);
        if (!o) return show(r);
        const where = o.hits.map((h) => `${h.class}:${h.where}`);
        const msg = o.hits.some((h) => h.where.endsWith(' message'));
        const added = o.hits.some((h) => h.class === 'email' && h.where.endsWith(' a.txt:1'));
        const field = o.hits.some((h) => h.where.endsWith(' author') || h.where.endsWith(' committer'));
        return (!msg && added && !field) || `hits ${JSON.stringify(where)}`;
      },
    });
    pjCase('PJ17l', 'at strict the line present gives today\'s hits and no notice names the file, with a malformed line beside it too', () => {
      const a = sc(FX, [], { home: mkHome(ABSENT), policy: POL.strict });
      const b = sc(FX, [], { home: mkHome(file(good, 'two fields')), policy: POL.strict });
      return (a.code === 1 && b.code === 1 && a.out === b.out && a.err === b.err) || `${show(a)} / ${show(b)}`;
    });
    hitWith('PJ17m', 'a hit: --no-remote, the line present, a push with no named remote pairs nothing', file(good), { args: ['--no-remote'] });
    const two = mkFix('two');
    gq(two.dir, ['remote', 'set-url', '--add', '--push', 'origin', two.o]);
    gq(two.dir, ['remote', 'set-url', '--add', '--push', 'origin', two.o2]);
    hitWith('PJ17n', 'a hit: origin with the push URLs <o> and <o2>, and a line under <k>/ only', file(L(`${two.k}/`)), { fix: two });
    passWith('PJ17o', 'passes: origin with two push URLs and a line for each', file(L(`${two.k}/`), L(`${two.k2}/`)), { fix: two });
    passWith('PJ17p', 'passes: origin with two push URLs and one line under their common parent', file(L(`${parentOf(two.k)}/`)), { fix: two });
    const short = mkFix('insteadof');
    gq(short.dir, ['remote', 'set-url', 'origin', `short:${path.basename(short.o)}`]);
    gq(short.dir, ['config', `url.${fwd(path.dirname(short.o))}/.insteadOf`, 'short:']);
    hitWith('PJ17q', 'a hit: an insteadOf-rewritten URL, a line under what it reads as before git rewrites it (short/<name of o>)', file(L(`short/${path.basename(short.o)}/`)), { fix: short });
    passWith('PJ17r', 'passes: the same insteadOf URL with a line under the rewritten <k>/', file(L(`${short.k}/`)), { fix: short });
    const dots = mkFix('dots');
    gq(dots.dir, ['remote', 'set-url', 'origin', `${dots.o}/../${path.basename(dots.o)}`]);
    hitWith('PJ17s', 'a hit: origin\'s URL <o>/../<name of o> is unread, so the line under <k>/ pairs nothing', file(L(`${dots.k}/`)), { fix: dots });

    // ---- the notice for a hit that stays ----
    pairCase('PJ18a', 'with a good line and a field still a hit the notice gives the push\'s URL as text', () => {
      const r = sc(FX, [], { home: mkHome(file(L(`${FX.k2}/`))) });
      return (r.code === 1 && extraOf(r).includes(kk) && leaks(extraOf(r)).length === 0) || show(r);
    });
    pairCase('PJ18b', 'with the unread URL the notice says there is none and gives no text for it', () => {
      const r = sc(dots, [], { home: mkHome(file(L(`${dots.k}/`))) });
      const e = extraOf(r);
      return (r.code === 1 && e.trim() !== '' && !e.includes(dots.k) && leaks(e).length === 0) || show(r);
    });
    pairCase('PJ18c', 'with only a malformed line in the file the notice does not give the push\'s URL as unpaired', () => {
      const r = sc(FX, [], { home: mkHome(file('two fields')) });
      return (r.code === 1 && !extraOf(r).includes(kk)) || show(r);
    });

    // ---- --pre-push: its second argument alone ----
    const prePush = (content) => sc(FX, ['--pre-push', 'origin', FX.o2], { home: mkHome(content), input: `refs/heads/main ${FX.sha} refs/heads/main ${ZERO}\n` });
    pairCase('PJ19a', '--pre-push origin <o2>: passes with a line under <k2>/', () => { const r = prePush(file(L(`${FX.k2}/`))); return r.code === 0 || show(r); });
    pairCase('PJ19b', '--pre-push origin <o2>: a hit with a line under <k>/ only, the argument is read and not the remote\'s config', () => { const r = prePush(file(good)); return r.code === 1 || show(r); });

    // ---- the file unreadable, and the modes that never open it ----
    const cannot = (r) => r.code === 2 && r.err.includes('cannot read') && r.err.includes(IDFILE);
    pjCase('PJ20a', 'the file a directory: the default form exits 2 with the cannot line, the outgoing commit by A', () => { const r = sc(FX, [], { home: mkHome(DIRF) }); return (cannot(r) && r.out === '') || show(r); });
    pjCase('PJ20b', 'the file a directory: the default form exits 2 with the cannot line, the outgoing commit by the listed identity', () => { const r = sc(CLEAN, [], { home: mkHome(DIRF) }); return (cannot(r) && r.out === '') || show(r); });
    pjCase('PJ20c', 'the file a directory: --pre-push exits 2 with the cannot line', () => {
      const r = sc(FX, ['--pre-push', 'origin', FX.o2], { home: mkHome(DIRF), input: `refs/heads/main ${FX.sha} refs/heads/main ${ZERO}\n` });
      return cannot(r) || show(r);
    });
    const addrText = (name) => { const f = path.join(scratch, `pj-${name}.txt`); fs.writeFileSync(f, `contact ${A.email}\n`); return f; };
    pjCase('PJ20d', 'the file a directory: --text on a file holding A\'s address exits 1 with its hit', () => { const r = sc(scratch, ['--text', addrText('t1')], { home: mkHome(DIRF) }); return (r.code === 1 && r.out.includes('HIT email')) || show(r); });
    pjCase('PJ20e', 'the file a directory: --message on a file holding A\'s address exits 1 with its hit', () => { const r = sc(scratch, ['--message', addrText('m1')], { home: mkHome(DIRF) }); return (r.code === 1 && r.out.includes('HIT email')) || show(r); });
    pjCase('PJ20f', 'the file a directory: --list exits 0', () => { const r = sc(FX, ['--list'], { home: mkHome(DIRF) }); return (r.code === 0 && r.out.trim() === FX.sha) || show(r); });
    pjCase('PJ20g', 'at strict with the file a directory the default form runs as if the file were absent', () => {
      const a = sc(FX, [], { home: mkHome(DIRF), policy: POL.strict });
      const b = sc(FX, [], { home: mkHome(ABSENT), policy: POL.strict });
      const c = sc(CLEAN, [], { home: mkHome(DIRF), policy: POL.strict });
      return (a.code === 1 && a.out === b.out && a.err === b.err && c.code === 0) || `${show(a)} / ${show(b)} / ${show(c)}`;
    });
    const mixedFile = file(good, 'two fields');
    for (const [id, flag] of [['PJ21a', '--text'], ['PJ21b', '--message']]) {
      pjCase(id, `${flag} with a good line and a malformed one in the file: the address is a hit and no notice names the file`, () => {
        const f = addrText(id);
        const a = sc(scratch, [flag, f], { home: mkHome(mixedFile) });
        const b = sc(scratch, [flag, f], { home: mkHome(ABSENT) });
        return (a.code === 1 && a.out.includes('HIT email') && a.err === b.err) || `${show(a)} / ${show(b)}`;
      });
    }
    const keysOf = (o) => Object.keys(o).sort().join(' ');
    pairCase('PJ22a', '--json holds the keys it holds today with a field paired', () => {
      const r = sc(FX, ['--json'], { home: mkHome(file(good)) });
      const o = jsonOf(r);
      return (o && keysOf(o) === 'commits error hits' && o.hits.every((h) => keysOf(h) === 'class commit match where')) || show(r);
    });
    pjCase('PJ22b', '--json holds the keys it holds today with none paired', () => {
      const r = sc(FX, ['--json'], { home: mkHome(ABSENT) });
      const o = jsonOf(r);
      return (r.code === 1 && o && keysOf(o) === 'commits error hits' && o.hits.length > 0 && o.hits.every((h) => keysOf(h) === 'class commit match where')) || show(r);
    });

    // ---- from the review of P7's build: the .git kept. <t>'s origin is the bare directory <d>/team.git ----
    const teamD = path.join(scratch, 'pj-teamd');
    const team = mkFix('team', undefined, path.join(teamD, 'team.git'));
    const dk = keyOfDir(teamD);
    pairCase('PJ23a', 'a hit: a line under <d>/team/, and one under <d>/team (team.git is not below team/, and is not team)', () => {
      const bad = [];
      for (const p of [`${dk}/team/`, `${dk}/team`]) { const r = sc(team, [], { home: mkHome(file(L(p))) }); if (r.code !== 1) bad.push(`${p}: ${show(r)}`); }
      return bad.length === 0 || bad.join('; ');
    });
    pairCase('PJ23b', 'passes: a line under <d>/team.git/, under <d>/team.git, and under <d>/', () => {
      const bad = [];
      for (const p of [`${dk}/team.git/`, `${dk}/team.git`, `${dk}/`]) { const r = sc(team, [], { home: mkHome(file(L(p))) }); if (r.code !== 0) bad.push(`${p}: ${show(r)}`); }
      return bad.length === 0 || bad.join('; ');
    });
    pairCase('PJ23c', '--pre-push origin <d>/team.git/inner: a hit with a line under <d>/team.git/ (a prefix ending in .git matches that text alone), passing under <d>/', () => {
      const run1 = (p) => sc(team, ['--pre-push', 'origin', `${path.join(teamD, 'team.git')}/inner`], { home: mkHome(file(L(p))), input: `refs/heads/main ${team.sha} refs/heads/main ${ZERO}\n` });
      const a = run1(`${dk}/team.git/`);
      const b = run1(`${dk}/`);
      return (a.code === 1 && b.code === 0) || `${show(a)} / ${show(b)}`;
    });

    // ---- from the review: nothing trimmed, and no remote helper ----
    pairCase('PJ24a', '--pre-push origin with <o> behind one leading blank as its URL: a hit, the line under <k>/ present', () => {
      const r = sc(FX, ['--pre-push', 'origin', ` ${FX.o}`], { home: mkHome(file(good)), input: `refs/heads/main ${FX.sha} refs/heads/main ${ZERO}\n` });
      return r.code === 1 || show(r);
    });
    const blank = mkFix('blank');
    gq(blank.dir, ['config', 'remote.origin.pushurl', ` ${blank.o}`]);
    pairCase('PJ24b', 'origin\'s pushurl set to <o> behind one leading blank (git keeps a quoted blank): never passing, a hit or the scan\'s error', () => {
      const r = sc(blank, [], { home: mkHome(file(L(`${blank.k}/`))) });
      return (r.code === 1 || r.code === 2) || show(r);
    });
    pairCase('PJ24c', '--pre-push origin host.example::acct/repo, lines under <k>/ and host.example/: a hit (a remote helper\'s address is unread)', () => {
      const r = sc(FX, ['--pre-push', 'origin', 'host.example::acct/repo'], { home: mkHome(file(good, L('host.example/'))), input: `refs/heads/main ${FX.sha} refs/heads/main ${ZERO}\n` });
      return r.code === 1 || show(r);
    });
    // ---- from the review: the CLI has no line, and reads the environment it is started in as the session's ----
    passWith('PJ25', 'passes: the default form started with GIT_SSH_COMMAND and https_proxy in its environment, a line under <k>/', file(good),
      { env: { GIT_SSH_COMMAND: 'ssh', https_proxy: 'http://127.0.0.1:9' } });

    // ---- rule 20, group GO ----
    let goN = 2190; // the last id the second GO block (GO500 and up) uses
    const goId = () => `GO${String(++goN).padStart(2, '0')}`;
    const says = (...parts) => (d) => parts.every((p) => d.reason.includes(p)) || `reason lacks one of ${JSON.stringify(parts)}: ${d.reason}`;
    const lacks = (...parts) => (d) => parts.every((p) => !d.reason.includes(p)) || `reason carries one of ${JSON.stringify(parts)}: ${d.reason}`;
    const both = (...checks) => (d) => { for (const f of checks) { const e = f(d); if (e !== true) return e; } return true; };
    const FORM = (d) => d.reason.includes('<Name> <email>') || d.reason.includes(`${kk} ${A.name} ${A.email}`) || `no line form in the advice: ${d.reason}`;
    const newAdvice = (d) => !d.reason.includes(TODAY) || 'the advice is today\'s sentence whole';
    const guardGo = (label, command, policy, home, expect, extra, fix, agent) => {
      const id = goId();
      if (!selected(id)) return;
      if (UNREAD_ROOT) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} the scratch root holds a blank, ?, # or %\n`); return; }
      guardCase(id, { command, agent: agent === undefined ? 'pusher' : agent, cwd: (fix || FX).dir, policy, home, policyName: label }, expect, extra);
    };
    const PUSH = 'git push origin main';
    const withLine = mkHome(file(good));
    for (const lv of ['balanced', 'broad', 'none']) {
      guardGo(`a line for A under <k>/, level ${lv}`, PUSH, POL[lv], withLine, 'allow');
    }
    const noFile = mkHome(ABSENT);
    for (const lv of ['balanced', 'broad']) {
      if (lv === 'broad') {
        // Changed in place by P9 Part 2 (A7, contract section 8 item 9) and again by the owner's re-answer of 2026-12-14:
        // at broad the owner is never asked and a field is never the judge's, so a push whose every hit is a field's is
        // fixed (re-signed under one listed identity, else it waits for the owner's entry or line). The push has a place
        // here (origin). Phrase level: the file is named, 'judge.md' is not, and no clause asks the user or the owner.
        guardGo('no file, level broad: the advice names the fix, not the judge, and asks no one', PUSH, POL.broad, noFile, 20,
          both(says('Every hit is an author, committer or tagger', IDFILE, 'exactly one entry'), lacks('judge.md'),
            (d) => !/\bask(ing)? the (user|owner)\b/i.test(d.reason) || `the advice still asks someone: ${d.reason}`));
        continue;
      }
      guardGo(`no file, level ${lv}: the advice names the file, gives <k> and the line's form`, PUSH, POL[lv], noFile, 20,
        both(says('Every hit is an author, committer or tagger', IDFILE, kk), FORM, newAdvice));
    }
    guardGo('no file, balanced: the advice names privacy.identities and keeps the closing sentences', PUSH, POL.balanced, noFile, 20,
      says('privacy.identities', 'no agent, brief or hook grant edits', 'On no, the commits are re-authored first'));
    const malformedOnly = mkHome(file(...Array(46).fill('# pad'), `${kk}/* ${A.name} ${A.email}`));
    guardGo('a malformed line only, balanced: the advice gives its number and not its text', PUSH, POL.balanced, malformedOnly, 20,
      both(says('Every hit is an author, committer or tagger'), (d) => (/(^|[^\w/.-])47(?![\w/.-])/.test(d.reason) || 'the advice does not name line 47'), lacks(`${kk}/*`, `${A.name} ${A.email}`)));
    const homeHit = mkFix('homehit', [{ who: { name: 'someone-else', email: `x${AT}example.invalid` }, files: { 'a.txt': `see C:/${'Us' + 'ers'}/${'some' + 'one'}/x\n` } }]);
    guardGo('a hit in an added line beside the unpaired fields, balanced: the general advice, as GW19', PUSH, POL.balanced, noFile, 20,
      both(says('a.txt:1 (home: '), lacks('Every hit is an author, committer or tagger')), homeHit);
    guardGo('at strict with the line present: today\'s sentence whole, which does not name the file', PUSH, POL.strict, withLine, 20, both(says(TODAY), lacks(IDFILE)));
    const repoLevel = (name, level) => {
      const f = mkFix(name);
      fs.mkdirSync(path.join(f.dir, '.claude', 'hooks'), { recursive: true });
      fs.writeFileSync(path.join(f.dir, '.claude', 'hooks', 'policy.json'),
        `${JSON.stringify({ git: { refusals: level }, privacy: { allow: [], identities: [PJ_ID] } }, null, 2)}\n`);
      return f;
    };
    const repoStrict = repoLevel('repo-strict', 'strict');
    const repoBalanced = repoLevel('repo-balanced', 'balanced');
    guardGo('the pushed repository strict under a balanced guard, the line present: refused with today\'s sentence', PUSH, POL.balanced, mkHome(file(L(`${repoStrict.k}/`))), 20, both(says(TODAY), lacks(IDFILE)), repoStrict);
    guardGo('the pushed repository balanced under a strict guard, the line present: allowed', PUSH, POL.strict, mkHome(file(L(`${repoBalanced.k}/`))), 'allow', undefined, repoBalanced);
    // The reason quotes the command, which can hold the remote's path; the advice is what is read.
    const unquoted = (cmd, check) => (d) => check({ reason: d.reason.split(cmd).join('') });
    const noPlace = (cmd) => unquoted(cmd, both(says('Every hit is an author, committer or tagger'), newAdvice, lacks(kk, '<Name> <email>')));
    guardGo('git push <o> main, the line present: refused, and the advice offers no line to write', `git push ${fwd(FX.o)} main`, POL.balanced, withLine, 20, noPlace(`git push ${fwd(FX.o)} main`));
    guardGo('git send-pack <o> main, the line present: refused, and the advice offers no line to write', `git send-pack ${fwd(FX.o)} main`, POL.balanced, withLine, 20, noPlace(`git send-pack ${fwd(FX.o)} main`));
    guardGo('git send-pack origin main, the line present: refused, and the advice offers no line to write', 'git send-pack origin main', POL.balanced, withLine, 20, noPlace('git send-pack origin main'));
    const pu = `git -c remote.origin.pushurl=${fwd(FX.o2)} push origin main`;
    // From the review of P7's build: a -c on the line is not plain, whatever the key, so it pairs nothing. Run as the
    // main session: from a subagent rule 21 refuses a -c remote.<name>.pushurl first (GN67, GN95).
    const notPlain = (cmd, values) => unquoted(cmd, both(says('Every hit is an author, committer or tagger', 'not plain'), newAdvice, lacks(kk, '<Name> <email>', ...(values || []))));
    guardGo('-c remote.origin.pushurl=<o2> on the line, a line under <k>/ only: refused, the line not plain, no line to write', pu, POL.balanced, withLine, 20, notPlain(pu, [FX.k2]), undefined, null);
    guardGo('-c remote.origin.pushurl=<o2> on the line, a line under <k2>/: refused, the line not plain, no line to write', pu, POL.balanced, mkHome(file(L(`${FX.k2}/`))), 20, notPlain(pu, [FX.k2]), undefined, null);
    guardGo('the file a directory, balanced: a scan error refusal that names the file, not a hits refusal', PUSH, POL.balanced, mkHome(DIRF), 20, says(IDFILE));
    guardGo('the file a directory, strict: the hits\' refusal with today\'s sentence', PUSH, POL.strict, mkHome(DIRF), 20, says(TODAY));

    // ---- from the review of P7's build: a line that is not plain (contract section 3, "A plain line") ----
    // The line under <k>/ is present and the level is balanced. None is allowed; each is refused by rule 20, whose
    // advice says the line is not plain, gives no line to write and holds no value from the line.
    const goWith = (label, command, o) => {
      const id = goId();
      if (!selected(id)) return;
      if (UNREAD_ROOT) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} the scratch root holds a blank, ?, # or %\n`); return; }
      guardCase(id, { command, agent: 'pusher', cwd: o.cwd || (o.fix || FX).dir, tool: o.tool, policy: o.policy || POL.balanced, home: o.home || withLine, policyName: label }, o.expect, o.extra);
    };
    const refusedNotPlain = (label, command, values, tool) => goWith(`not plain: ${label}`, command, { tool, expect: 20, extra: notPlain(command, values) });
    refusedNotPlain('-c core.sshCommand', 'git -c core.sshCommand=ssh push origin main', ['core.sshCommand']);
    refusedNotPlain('-c http.proxy', 'git -c http.proxy=http://127.0.0.1:9 push origin main', ['http.proxy', '127.0.0.1']);
    refusedNotPlain('-c color.ui (any key)', 'git -c color.ui=false push origin main', ['color.ui']);
    const exDir = fwd(path.join(scratch, 'pj-exec-path'));
    refusedNotPlain('--exec-path', `git --exec-path=${exDir} push origin main`, [exDir]);
    refusedNotPlain('--literal-pathspecs, a global option part 2 does not name', 'git --literal-pathspecs push origin main', ['literal-pathspecs']);
    for (const o of ['--receive-pack', '--exec', '--receive']) refusedNotPlain(o, `git push ${o}=git-receive-pack origin main`, ['git-receive-pack']);
    for (const n of ['GIT_SSH_COMMAND', 'GIT_SSH', 'GIT_PROXY_COMMAND', 'https_proxy', 'FOO']) refusedNotPlain(`${n} before git`, `${n}=ssh git push origin main`, [n]);
    refusedNotPlain('env before git', 'env FOO=1 git push origin main', ['FOO']);
    refusedNotPlain('command before git', 'command git push origin main', []);
    refusedNotPlain('git named by a path', '/usr/bin/git push origin main', ['/usr/bin']);
    refusedNotPlain('export earlier', 'export GIT_SSH_COMMAND=ssh; git push origin main', ['GIT_SSH_COMMAND']);
    refusedNotPlain('NAME=value earlier', 'FOO=1; git push origin main', ['FOO']);
    refusedNotPlain('unset earlier', 'unset FOO; git push origin main', ['FOO']);
    refusedNotPlain('set -a earlier', 'set -a; git push origin main', ['set -a']);
    refusedNotPlain('PowerShell $env: assignment', "$env:GIT_SSH_COMMAND = 'ssh'; git push origin main", ['GIT_SSH_COMMAND'], 'PowerShell');
    refusedNotPlain('PowerShell Remove-Item env:', 'Remove-Item env:FOO; git push origin main', ['FOO'], 'PowerShell');
    refusedNotPlain('PowerShell .NET call', "[Environment]::SetEnvironmentVariable('GIT_SSH_COMMAND', 'ssh'); git push origin main", ['GIT_SSH_COMMAND', 'Environment'], 'PowerShell');
    refusedNotPlain('read', `read GIT_PROXY_COMMAND < ${fwd(path.join(scratch, 'pj-read.txt'))}; git push origin main`, ['GIT_PROXY_COMMAND', 'pj-read']);

    // ---- from the fix-check of P7's build: the closed form (contract section 3, "A plain line") ----
    // A plain line is allowed with the line under <k>/, and --explain prints passed with rule 20 and paired-identity.
    // A case that writes <r> on the line writes it unquoted, and skips when it holds a character part 1 does not allow.
    const PLAIN_WORD = { bash: /^[A-Za-z0-9_\-./:=]+$/, powershell: /^[A-Za-z0-9_\-./:=\\]+$/ };
    const unplainPath = (p, tool) => (PLAIN_WORD[tool === 'PowerShell' ? 'powershell' : 'bash'].test(p) ? null
      : 'the scratch path holds a character part 1 of a plain line does not allow (a blank, ~, a parenthesis)');
    const goPlain = (label, command, o) => {
      const x = o || {};
      const id = goId();
      if (!selected(id)) return;
      const skip = UNREAD_ROOT ? 'the scratch root holds a blank, ?, # or %' : x.skip || (x.path ? unplainPath(x.path, x.tool) : null);
      if (skip) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} ${skip}\n`); return; }
      const cwd = x.cwd || FX.dir;
      const env = envWith({ HOOK_POLICY_FILE: POL.balanced, GIT_GUARD_MERGED: 'task/T1', HOME: withLine, USERPROFILE: withLine, HOOK_DENY_LOG: path.join(scratch, `pj-plain-${id}.jsonl`) });
      const input = { hook_event_name: 'PreToolUse', tool_name: x.tool || 'Bash', cwd, agent_type: 'pusher', tool_input: { command } };
      const r = run('git-guard', JSON.stringify(input), env);
      const e = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', command, '--agent', 'pusher', '--cwd', cwd,
        ...(x.tool === 'PowerShell' ? ['--dialect', 'powershell'] : [])], { encoding: 'utf8', timeout: 30000, input: 'not read', env });
      let j = null; try { j = JSON.parse(e.stdout || ''); } catch (_) { j = null; }
      const p = j && Array.isArray(j.passed) ? j.passed : [];
      const ok = r.code === 0 && r.stdout === '' && e.status === 0 && j && j.decision === 'allow' && p.some((q) => q.rule === 20 && q.test === 'paired-identity');
      report(id, `plain: ${label}${x.tool === 'PowerShell' ? ' (ps)' : ''} -> allow, --explain passed paired-identity`, Boolean(ok),
        `hook exit ${r.code}, stdout ${JSON.stringify(r.stdout)}; --explain exit ${e.status}: ${e.stdout} ${e.stderr}`);
    };
    // A line that is not plain is not allowed, whichever rule refuses it; where rule 20 refuses with the fields-only advice,
    // that advice says the line is not plain, gives no line to write and holds no value from the line.
    const R20 = `git-guard: ${PREFIX[20]}: \``;
    const goRefused = (label, command, o) => {
      const x = o || {};
      const id = goId();
      if (!selected(id)) return;
      const skip = UNREAD_ROOT ? 'the scratch root holds a blank, ?, # or %' : x.skip || (x.path ? unplainPath(x.path, x.tool) : null);
      if (skip) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} ${skip}\n`); return; }
      const input = { hook_event_name: 'PreToolUse', tool_name: x.tool || 'Bash', cwd: x.cwd || FX.dir, agent_type: 'pusher', tool_input: { command } };
      const r = run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: POL.balanced, GIT_GUARD_MERGED: 'task/T1', HOME: withLine, USERPROFILE: withLine }));
      const d = parseDecision(r.stdout);
      let p = true;
      if (r.code !== 0) p = `exit ${r.code}: ${r.stderr.trim()}`;
      else if (!d || d.decision !== 'deny' || typeof d.reason !== 'string') p = 'allowed, or no deny JSON';
      else if (d.reason.startsWith(R20) && d.reason.includes('Every hit is an author, committer or tagger')) {
        const adv = d.reason.slice(d.reason.indexOf('Every hit is an author, committer or tagger'));
        const bad = [kk, '<Name> <email>', ...(x.values || [])].filter((v) => adv.includes(v));
        if (!adv.includes('not plain')) p = `rule 20's advice does not say the line is not plain: ${d.reason}`;
        else if (adv.includes(TODAY)) p = 'the advice is today\'s sentence whole';
        else if (bad.length > 0) p = `rule 20's advice holds ${JSON.stringify(bad)}: ${d.reason}`;
      }
      report(id, `not plain: ${label}${x.tool === 'PowerShell' ? ' (ps)' : ''} -> refused`, p === true, p, r.stdout);
    };
    // GO2233 to GO2236: the plain lines the five conditions had; the last is not plain under the closed form.
    goPlain('git -C <r> from another directory', `git -C ${fwd(FX.dir)} push origin main`, { cwd: scratch, path: fwd(FX.dir) });
    goPlain('cd <r> && git push from another directory', `cd ${fwd(FX.dir)} && git push origin main`, { cwd: scratch, path: fwd(FX.dir) });
    goPlain('--no-pager', 'git --no-pager push origin main');
    goRefused('a statement after the push (plain before this form)', 'git push origin main; FOO=1', { values: ['FOO'] });

    // ---- from the review: the remote git picks, by each key's last value. <r> has a second remote other at <o2>,
    // push.default current, and the line is git push ----
    const pickFix = (name) => {
      const f = mkFix(name);
      gq(f.dir, ['remote', 'add', 'other', f.o2]);
      gq(f.dir, ['config', 'push.default', 'current']);
      return f;
    };
    const pickDef = pickFix('pick-default');
    gq(pickDef.dir, ['config', 'remote.pushDefault', 'other']);
    const globalHome = (content) => { const h = mkHome(content); fs.writeFileSync(path.join(h, '.gitconfig'), '[remote]\n\tpushDefault = origin\n'); return h; };
    goWith('remote.pushDefault origin in the global config, other in the repository\'s: refused with a line under <k>/ only (the push goes to other)', 'git push',
      { fix: pickDef, home: globalHome(file(L(`${pickDef.k}/`))), expect: 20, extra: unquoted('git push', says(pickDef.k2)) });
    goWith('remote.pushDefault origin in the global config, other in the repository\'s: allowed with a line under <k2>/', 'git push',
      { fix: pickDef, home: globalHome(file(L(`${pickDef.k2}/`))), expect: 'allow' });
    const pickTwice = pickFix('pick-twice');
    gq(pickTwice.dir, ['config', '--add', 'branch.main.pushRemote', 'origin']);
    gq(pickTwice.dir, ['config', '--add', 'branch.main.pushRemote', 'other']);
    goWith('branch.main.pushRemote set twice, origin then other: refused with a line under <k>/ only', 'git push',
      { fix: pickTwice, home: mkHome(file(L(`${pickTwice.k}/`))), expect: 20, extra: unquoted('git push', says(pickTwice.k2)) });
    goWith('branch.main.pushRemote set twice, origin then other: allowed with a line under <k2>/', 'git push',
      { fix: pickTwice, home: mkHome(file(L(`${pickTwice.k2}/`))), expect: 'allow' });

    // ---- from the fix-check of P7's build: the closed form, section 9's list. The fixture, level and line under
    // <k>/ as above; ... is git push origin main; <d> an absolute scratch directory written with /; e.sh a file the
    // case writes (excluded, so the tree stays clean). The guard reads these lines and runs none of them, so the
    // PowerShell cases hold whatever PowerShell is installed (Windows PowerShell 5.1 has no &&). ----
    {
      const P = 'git push origin main';
      const R = fwd(FX.dir);
      const D = fwd(path.join(scratch, 'pj-d'));
      const PS = 'PowerShell';
      fs.writeFileSync(path.join(FX.dir, 'e.sh'), 'export HOME=/\n');
      fs.mkdirSync(path.join(FX.dir, '.git', 'info'), { recursive: true });
      fs.appendFileSync(path.join(FX.dir, '.git', 'info', 'exclude'), 'e.sh\n');
      // The text: a statement after the push, or a joiner that is not &&.
      goRefused('a ; after the push', `${P};`);
      goRefused('a lone & after the push', `${P} &`);
      goRefused('a newline after the push', `${P}\n`);
      goRefused('cd <r>; ... from another directory', `cd ${R}; ${P}`, { cwd: scratch });
      goRefused('cd <r> & ... from another directory', `cd ${R} & ${P}`, { cwd: scratch });
      // The text: a redirection, a pipe, a comment, a quote.
      goRefused('2>&1', `${P} 2>&1`);
      goRefused('> <d>/out.txt', `${P} > ${D}/out.txt`, { values: [D] });
      goRefused('a pipe', `${P} | cat`);
      goRefused('a comment', `${P} # note`, { values: ['note'] });
      goRefused('a double-quoted word', 'git push origin "main"');
      goRefused('a single-quoted word', 'git push origin \'main\'');
      // The text: a word the shell expands.
      goRefused('a glob', 'git push origin mai?');
      goRefused('a tilde', 'git push origin ~x');
      goRefused('a PowerShell array', 'git push origin main,x', { tool: PS });
      goRefused('PowerShell --%', `${P} --% x`, { tool: PS });
      // The text: a group.
      goRefused('a subshell', `(${P})`);
      goRefused('a brace group', `{ ${P}; }`);
      goRefused('echo $(...)', `echo $(${P})`);
      goRefused('x=$(...)', `x=$(${P})`);
      goRefused('& { ... }', `& { ${P} }`, { tool: PS });
      goRefused('Start-Job { ... }', `Start-Job { ${P} }`, { tool: PS });
      goRefused('& ...', `& ${P}`, { tool: PS });
      // The text: a script block run elsewhere.
      goRefused('Invoke-Command -ScriptBlock', `Invoke-Command -ComputerName h -ScriptBlock { ${P} }`, { tool: PS });
      // The text: an alias on an earlier line.
      goRefused('an alias on an earlier line', `alias git='git -c core.sshCommand=ssh'\n${P}`, { values: ['core.sshCommand'] });
      // The text: a variable set behind a keyword or a builtin.
      for (const s of [`if true; then export HOME=${D}; fi`, 'if true; then unset HOME; fi', `for i in 1; do export HOME=${D}; done`,
        `! export HOME=${D}`, `PATH+=:${D}`, `builtin export HOME=${D}`, `command export PATH=${D}`]) {
        goRefused(`${s.split(D).join('<d>')}; ...`, `${s}; ${P}`, { values: [D] });
      }
      // The text: a variable set in another spelling.
      for (const s of [`declare HOME=${D}`, `readonly HOME=${D}`, `export XDG_CONFIG_HOME=${D}`, `printf -v PATH %s ${D}`, `read -r HOME <<< ${D}`,
        `for PATH in ${D}; do :; done`, `trap 'export HOME=${D}' DEBUG`, `eval 'export PATH=${D}'`, 'source ./e.sh', '. ./e.sh']) {
        goRefused(`${s.split(D).join('<d>')}; ...`, `${s}; ${P}`, { values: [D] });
      }
      // The text, in PowerShell.
      for (const s of [`$env:PATH += ';${D}'`, `\${env:HOME} = '${D}'`, `$env:USERPROFILE = '${D}'`, `New-Item env:HOME -Value ${D}`,
        `[Environment]::SetEnvironmentVariable('HOME', '${D}')`, `iex '$env:HOME="${D}"'`]) {
        goRefused(`${s.split(D).join('<d>')}; ...`, `${s}; ${P}`, { tool: PS, values: [D] });
      }
      // The text, in PowerShell: a word that starts with one - and holds a . (handed to git as two words).
      goRefused('git push -u.x origin main', 'git push -u.x origin main', { tool: PS });
      // The commands alone: each line's text passes part 1, so part 2 refuses it.
      for (const s of [`export HOME=${D}`, `builtin export HOME=${D}`, `declare HOME=${D}`, `HOME=${D}`, 'unset HOME', 'set -a',
        'source ./e.sh', '. ./e.sh', 'alias git=echo', 'echo x', 'git status']) {
        goRefused(`${s.split(D).join('<d>')} && ...`, `${s} && ${P}`, { values: [D], path: s.includes(D) ? D : undefined });
      }
      goRefused('New-Item env:HOME -Value <d> && ...', `New-Item env:HOME -Value ${D} && ${P}`, { tool: PS, values: [D], path: D });
      // The commands alone: the order and the count.
      goRefused('... && cd <r>', `${P} && cd ${R}`, { path: R });
      goRefused('cd <r> && cd . && ... from another directory', `cd ${R} && cd . && ${P}`, { cwd: scratch, path: R });
      goRefused('git fetch origin && cd <r> && ...', `git fetch origin && cd ${R} && ${P}`, { path: R });
      // The words.
      goRefused('Git push origin main', 'Git push origin main');
      goRefused('time ...', `time ${P}`);
      goRefused('exec ...', `exec ${P}`);
      goRefused('git -C ../<name of r> from <r> (a .. in a path git resolves)', `git -C ../${path.basename(FX.dir)} push origin main`);
      goRefused('git --git-dir=../<name of r>/.git from <r>', `git --git-dir=../${path.basename(FX.dir)}/.git push origin main`);
      // The plain set beyond GO2233 to GO2235.
      goPlain('git push origin main', P);
      goPlain('git fetch origin && git push origin main', `git fetch origin && ${P}`);
      goPlain('cd <r> && git fetch origin && git push origin main from another directory', `cd ${R} && git fetch origin && ${P}`, { cwd: scratch, path: R });
      goPlain('git push origin main', P, { tool: PS });
      goPlain('git.exe push origin main', `git.exe push origin main`, { tool: PS });
      goPlain('git -C <r> with \\, from another directory', `git -C ${FX.dir} push origin main`,
        { tool: PS, cwd: scratch, path: FX.dir, skip: WIN ? null : 'a path written with \\ is Windows only' });
      goPlain('pushd <r> && git push origin main from another directory', `pushd ${R} && ${P}`, { cwd: scratch, path: R });
    }

    // ---------- ADR 0039 P8a (contract section 9, "Section 3, the message" and the P8a items of "Sections 4 and 5") ----------
    // Fixtures are built inside the cases that need them (once), so a run of one group builds only its own.
    const crypto = require('crypto');
    const hash16 = (s) => crypto.createHash('sha256').update(s, 'utf8').digest('hex').slice(0, 16);
    const once = (f) => { let done = false; let v; return () => { if (!done) { v = f(); done = true; } return v; }; };
    const rootOf = (dir) => gq(dir, ['rev-list', '--max-parents=0', 'HEAD']);
    const s7 = (sha) => sha.slice(0, 7);
    const FPFILE = 'privacy-fingerprints.txt';
    const VDIR = 'git-guard-verdicts';
    // A case's home: the identities file (ids), and as given the never file, the fingerprints file (fp, or DIRF for a
    // directory) and the verdict files (verdicts: { name: object or text }, or DIRF for a file in the directory's place).
    const mkHome8 = (o) => {
      const h = mkHome(o.ids === undefined ? ABSENT : o.ids);
      const cl = path.join(h, '.claude');
      if (o.never !== undefined) fs.writeFileSync(path.join(cl, 'privacy-never.txt'), o.never);
      if (o.fp === DIRF) fs.mkdirSync(path.join(cl, FPFILE)); else if (o.fp !== undefined) fs.writeFileSync(path.join(cl, FPFILE), o.fp);
      if (o.verdicts === DIRF) fs.writeFileSync(path.join(cl, VDIR), 'not a directory\n');
      else if (o.verdicts) {
        fs.mkdirSync(path.join(cl, VDIR), { recursive: true });
        for (const [n, v] of Object.entries(o.verdicts)) fs.writeFileSync(path.join(cl, VDIR, n), typeof v === 'string' ? v : JSON.stringify(v, null, 2));
      }
      return h;
    };
    // The hits as "<class> <where without its sha7>", sorted, from a --json run.
    const hitList = (r) => { const o = jsonOf(r); return o ? o.hits.map((h) => `${h.class} ${h.where.replace(/^[0-9a-f]{7} /, '')}`).sort() : null; };
    const exactly = (r, want) => {
      const got = hitList(r);
      return (got && JSON.stringify(got) === JSON.stringify([...want].sort())) || `${show(r)}; want ${JSON.stringify([...want].sort())}`;
    };
    const writeText = (name, text) => { const f = path.join(scratch, `pj8-${name}`); fs.writeFileSync(f, text); return f; };

    // ---- section 3, the message (PJ26 to PJ29) ----
    const SOB = (who) => `Signed-off-by: ${(who || A).name} <${(who || A).email}>`;
    const TRAILER = `change\n\n${SOB()}`;
    const trailerFix = once(() => mkFix('m-trailer', [{ who: A, msg: TRAILER }]));
    const msgPass = (id, label, mk, o) => pairCase(id, label, () => {
      const x = o || {};
      const fx = mk();
      const args = typeof x.args === 'function' ? x.args(fx) : (x.args || ['--json']);
      const r = sc(fx, args, { home: mkHome(file(...(x.lines || [L(`${fx.k}/`)]))), policy: x.policy, input: x.input && x.input(fx) });
      return r.code === 0 || show(r);
    });
    msgPass('PJ26a', 'the message passes: the trailer commit (Signed-off-by with A\'s address, A\'s fields paired)', trailerFix);
    msgPass('PJ26b', 'the message passes: A\'s address in a Co-authored-by line', once(() => mkFix('m-coauth', [{ who: A, msg: `change\n\nCo-authored-by: ${A.name} <${A.email}>` }])));
    msgPass('PJ26c', 'the message passes: A\'s address in the subject', once(() => mkFix('m-subject', [{ who: A, msg: `mail ${A.email}` }])));
    msgPass('PJ26d', 'the message passes: A\'s address in a body line', once(() => mkFix('m-body', [{ who: A, msg: `change\n\nwritten by ${A.email} today` }])));
    msgPass('PJ26e', 'the message passes: A\'s address in upper case', once(() => mkFix('m-upper', [{ who: A, msg: `change\n\nSigned-off-by: ${A.name} <${A.email.toUpperCase()}>` }])));
    msgPass('PJ26f', 'the message passes: A\'s address twice on one line', once(() => mkFix('m-twice', [{ who: A, msg: `change\n\n${A.email} and ${A.email}` }])));
    msgPass('PJ26g', 'the message passes: the author A and the committer the listed identity', once(() => mkFix('m-auth', [{ author: A, committer: PJ_ID, msg: TRAILER }])));
    msgPass('PJ26h', 'the message passes: the committer A and the author the listed identity', once(() => mkFix('m-comm', [{ author: PJ_ID, committer: A, msg: TRAILER }])));
    msgPass('PJ26i', 'the message passes under empty identities', trailerFix, { policy: POL.empty });
    msgPass('PJ26j', 'the message passes at broad', trailerFix, { policy: POL.broad });
    msgPass('PJ26k', 'the message passes with the level set to balanced', trailerFix, { policy: POL.balanced });
    msgPass('PJ26l', 'the message passes: --pre-push origin <o> with git\'s line on stdin', trailerFix,
      { args: (fx) => ['--pre-push', 'origin', fx.o], input: (fx) => `refs/heads/main ${fx.sha} refs/heads/main ${ZERO}\n` });
    const msgHit = (id, label, mk, want, o) => pairCase(id, label, () => {
      const x = o || {};
      const fx = mk();
      const r = sc(fx, x.args || ['--json'], { home: x.home ? x.home(fx) : mkHome(file(...(x.lines ? x.lines(fx) : [L(`${fx.k}/`)]))), policy: x.policy });
      if (r.code !== 1) return show(r);
      return typeof want === 'function' ? want(r, fx) : exactly(r, want);
    });
    msgHit('PJ27a', 'a hit: the trailer commit also adds a line holding the address: email at the added line alone', () => trail, ['email a.txt:1']);
    msgHit('PJ27b', 'a hit: it adds a file whose name holds the address: email at the file', once(() => mkFix('m-fname', [{ who: A, msg: TRAILER, files: { [`m/${A.email}`]: 'x\n' } }])),
      [`email file m/${A.email}`]);
    const withB = once(() => mkFix('m-withb', [{ who: A, msg: `change\n\ncc ${B.email}\n\n${SOB()}` }]));
    const onlyB = (r) => { const o = jsonOf(r); const e = exactly(r, ['email message']); return e !== true ? e : (o.hits[0].match === B.email || `match ${o.hits[0].match}`); };
    msgHit('PJ27c', 'a hit: the message also holds B\'s address: one email, at the message, B\'s', withB, onlyB);
    msgHit('PJ27d', 'a hit: the same with a line for B under <k>/ too: the same one hit (only the commit\'s own fields count)', withB, onlyB,
      { lines: (fx) => [L(`${fx.k}/`), L(`${fx.k}/`, B)] });
    msgHit('PJ27e', 'a hit: two commits, A\'s then the listed identity\'s with a Co-authored-by line for A: one email, at the second commit\'s message',
      once(() => mkFix('m-second', [{ who: A }, { who: PJ_ID, msg: `change\n\nCo-authored-by: ${A.name} <${A.email}>` }])),
      (r, fx) => { const e = exactly(r, ['email message']); return e !== true ? e : (jsonOf(r).hits[0].where === `${s7(fx.sha)} message` || `where ${jsonOf(r).hits[0].where}`); });
    msgHit('PJ27f', 'a hit: the author A, the committer B with no line for B, both addresses in the message: the committer\'s hits and one email at the message',
      once(() => mkFix('m-ab', [{ author: A, committer: B, msg: `change\n\ncc ${B.email}\n\n${SOB()}` }])), ['email committer', 'identity committer', 'email message']);
    const asBefore = ['email author', 'identity author', 'email committer', 'identity committer', 'email message'];
    msgHit('PJ27g', 'a hit: a line under <k2>/ only: the fields\' hits and email at the message, as before the amendment', trailerFix, asBefore, { lines: (fx) => [L(`${fx.k2}/`)] });
    msgHit('PJ27h', 'a hit: at strict: the fields\' hits and email at the message', trailerFix, asBefore, { policy: POL.strict });
    msgHit('PJ27i', 'a hit: --no-remote: the fields\' hits and email at the message', trailerFix, asBefore, { args: ['--json', '--no-remote'] });
    const tagMsg = once(() => { const f = mkFix('m-tag', [{ who: PJ_ID }]); gq(f.dir, ['tag', '-a', 'v1', '-m', `release by ${A.email}`], A); return f; });
    msgHit('PJ27j', 'a hit: an annotated tag by A whose message holds the address, pushed: email at tag v1 message, none at the tagger', tagMsg,
      ['email tag v1 message'], { args: ['--json', 'v1'] });
    const firstWord = A.email.split(/[.@]/)[0];
    msgHit('PJ27k', 'a hit: the never file holding the first word of the address\'s user part: word at the message, and no email there', trailerFix,
      (r) => { const l = hitList(r); return (l.length > 0 && l.every((h) => h === 'word message')) || `hits ${JSON.stringify(l)}`; },
      { home: (fx) => mkHome8({ ids: file(L(`${fx.k}/`)), never: `${firstWord}\n` }) });
    // The OS user name, usable when the word class reads it (not generic, three characters or more) and it can be an
    // address's user part.
    const osUser = once(() => {
      let u = '';
      try { u = os.userInfo().username; } catch (_) { return null; }
      if (!/^[A-Za-z0-9._+-]{3,}$/.test(u)) return null;
      const r = sc(scratch, ['--text', writeText('user-probe.txt', `by ${u} today\n`)]);
      return r.out.includes('HIT word') ? u : null;
    });
    const needUser = (id, run) => {
      if (!selected(id)) return;
      if (!UNREAD_ROOT && !osUser()) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} the OS user name is generic, shorter than three characters or no address's user part\n`); return; }
      run();
    };
    // Changed in place by P8b (the owner's answer of 2026-12-13, "pass it whole"): P8a had word at the message.
    needUser('PJ27l', () => pairCase('PJ27l', 'passes: an identity whose address\'s user part is the OS user name, its fields paired, as the trailer commit (the address passes whole)', () => {
      const u = osUser();
      const U = { name: A.name, email: `${u}${AT}corp.internal` };
      const fx = mkFix('m-osuser', [{ who: U, msg: `change\n\n${SOB(U)}` }]);
      const r = sc(fx, ['--json'], { home: mkHome(file(L(`${fx.k}/`, U))) });
      const l = hitList(r) || [];
      return (r.code === 0 && l.length === 0) || `${show(r)}; hits ${JSON.stringify(l)}`;
    }));
    pjCase('PJ27m', '--message and --text on a file holding the trailer line: email', () => {
      const f = writeText('sob.txt', `change\n\n${SOB()}\n`);
      const bad = [];
      for (const flag of ['--message', '--text']) {
        const r = sc(scratch, [flag, f, '--json'], { home: mkHome(file(L(`${FX.k}/`))) });
        const l = hitList(r) || [];
        if (!(r.code === 1 && l.length === 1 && l[0].startsWith('email '))) bad.push(`${flag}: ${show(r)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    pairCase('PJ28', '--json on the trailer commit, and on the trailer commit with an added line, holds the keys it holds today', () => {
      const a = sc(trailerFix(), ['--json'], { home: mkHome(file(L(`${trailerFix().k}/`))) });
      const b = sc(trail, ['--json'], { home: mkHome(file(L(`${trail.k}/`))) });
      const oa = jsonOf(a);
      const ob = jsonOf(b);
      return (a.code === 0 && oa && keysOf(oa) === 'commits error hits' && ob && keysOf(ob) === 'commits error hits' && ob.hits.length === 1 &&
        ob.hits.every((h) => keysOf(h) === 'class commit match where')) || `${show(a)} / ${show(b)}`;
    });

    // ---- rule 20 with the trailer commit outgoing (GO), and its log line (GL49) ----
    const goLazy = (label, mk) => {
      const id = goId();
      if (!selected(id)) return;
      if (UNREAD_ROOT) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} the scratch root holds a blank, ?, # or %\n`); return; }
      const o = mk();
      guardCase(id, { command: o.command, agent: 'pusher', cwd: o.fix.dir, policy: o.policy || POL.balanced, home: o.home, policyName: label }, o.expect, o.extra);
    };
    const trHome = once(() => mkHome(file(L(`${trailerFix().k}/`))));
    for (const lv of ['balanced', 'broad']) {
      goLazy(`the trailer commit outgoing, a line for A under <k>/, level ${lv}`, () => ({ command: PUSH, fix: trailerFix(), policy: POL[lv], home: trHome(), expect: 'allow' }));
    }
    goLazy('the trailer commit outgoing, a line for A under <k>/, level strict: refused', () => ({ command: PUSH, fix: trailerFix(), policy: POL.strict, home: trHome(), expect: 20 }));
    goLazy('the trailer commit outgoing, git -c color.ui=false push (not plain): refused with the fields\' and the message\'s hits and the general advice',
      () => ({ command: 'git -c color.ui=false push origin main', fix: trailerFix(), home: trHome(), expect: 20,
        // Five: the author's and the committer's email and identity, and the message's email (the advice lists the first three).
        extra: both(says('5 hits'), lacks('Every hit is an author, committer or tagger')) }));
    {
      const id = goId();
      if (selected(id)) {
        if (UNREAD_ROOT) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} the scratch root holds a blank, ?, # or %\n`); } else {
          const env = envWith({ HOOK_POLICY_FILE: POL.balanced, HOME: trHome(), USERPROFILE: trHome() });
          const e = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', PUSH, '--agent', 'pusher', '--cwd', trailerFix().dir], { encoding: 'utf8', timeout: 30000, input: 'not read', env });
          let j = null; try { j = JSON.parse(e.stdout || ''); } catch (_) { j = null; }
          const p = j && Array.isArray(j.passed) ? j.passed : [];
          report(id, 'the trailer commit outgoing: --explain prints passed with rule 20 and paired-identity', Boolean(e.status === 0 && j && j.decision === 'allow' &&
            p.some((q) => q.rule === 20 && q.test === 'paired-identity')), `exit ${e.status}: ${e.stdout} ${e.stderr}`);
        }
      }
    }

    // ---- section 5.1, the judge's form (PJ30 to PJ39) ----
    const SEVEN = ['line one', 'line two', 'line three', `mail ${B.email} here`, 'line five', 'line six', 'line seven'];
    const OTHER = ['other one', 'other two', 'other three', 'other four', 'other five', 'other six', 'other seven'];
    const j7 = once(() => mkFix('j-seven', [{ who: PJ_ID, files: { 'seven.txt': file(...SEVEN), 'other.txt': file(...OTHER) } }]));
    const jf = (fx, args, o) => { const r = sc(fx, ['--json', '--context', ...args], o || {}); return { r, o: jsonOf(r) }; };
    const oneHit = (x) => (x.o && x.o.hits.length === 1 ? x.o.hits[0] : null);
    pjCase('PJ30a', 'the judge\'s form: repoId, and the hit\'s path, line 4, field and person null, matchHash, judged null, and its context with two lines each side', () => {
      const fx = j7();
      const x = jf(fx, ['2']);
      const h = oneHit(x);
      const c = h && h.context;
      return (x.r.code === 1 && x.o.repoId === rootOf(fx.dir) && h.path === 'seven.txt' && h.line === 4 && h.field === null && h.person === null &&
        h.matchHash === hash16(B.email) && h.judged === null && c && c.line === SEVEN[3] && JSON.stringify(c.before) === JSON.stringify(SEVEN.slice(1, 3)) &&
        JSON.stringify(c.after) === JSON.stringify(SEVEN.slice(4, 6))) || show(x.r);
    });
    pjCase('PJ30b', 'the judge\'s form: --context 0 gives empty before and after', () => {
      const x = jf(j7(), ['0']);
      const h = oneHit(x);
      return (h && h.context && h.context.before.length === 0 && h.context.after.length === 0 && h.context.line === SEVEN[3]) || show(x.r);
    });
    pjCase('PJ30c', 'the judge\'s form: --context 3 on a hit in the third line gives two lines before', () => {
      const lines = ['first', 'second', `mail ${B.email}`, 'fourth', 'fifth'];
      const fx = mkFix('j-third', [{ who: PJ_ID, files: { 't.txt': file(...lines) } }]);
      const h = oneHit(jf(fx, ['3']));
      return (h && JSON.stringify(h.context.before) === JSON.stringify(lines.slice(0, 2)) && JSON.stringify(h.context.after) === JSON.stringify(lines.slice(3))) || JSON.stringify(h);
    });
    pjCase('PJ31a', 'the judge\'s form: two files in the commit: no context text comes from the other file', () => {
      const h = oneHit(jf(j7(), ['10']));
      const all = h ? [...h.context.before, ...h.context.after] : ['none'];
      return (h && all.length === 6 && all.every((t) => SEVEN.includes(t))) || JSON.stringify(h);
    });
    pjCase('PJ31b', 'the judge\'s form: the file\'s lines spread over two commits: no context text comes from the other commit', () => {
      const fx = mkFix('j-spread', [{ who: PJ_ID, files: { 'seven.txt': file(...SEVEN.slice(0, 3)) } }, { who: PJ_ID, files: { 'seven.txt': file(...SEVEN) } }]);
      const h = oneHit(jf(fx, ['2']));
      return (h && h.line === 4 && h.context.before.length === 0 && JSON.stringify(h.context.after) === JSON.stringify(SEVEN.slice(4, 6))) || JSON.stringify(h);
    });
    pjCase('PJ32a', 'the judge\'s form: a hit in a message\'s third line: path <message>, line 3, before and after empty', () => {
      const fx = mkFix('j-msg', [{ who: PJ_ID, msg: `subject\n\nmail ${B.email}` }]);
      const h = oneHit(jf(fx, ['2']));
      return (h && h.path === '<message>' && h.line === 3 && h.field === null && h.context && h.context.line === `mail ${B.email}` &&
        h.context.before.length === 0 && h.context.after.length === 0) || JSON.stringify(h);
    });
    pjCase('PJ32b', 'the judge\'s form: a hit in a tag\'s message: path <message>', () => {
      const fx = mkFix('j-tag', [{ who: PJ_ID }]);
      gq(fx.dir, ['tag', '-a', 'v1', '-m', `release ${B.email}`]);
      const h = oneHit(jf(fx, ['1', 'v1']));
      return (h && h.where === 'tag v1 message' && h.path === '<message>' && h.line === 1) || JSON.stringify(h);
    });
    pjCase('PJ33', 'the judge\'s form: a file whose name holds the address: path the path, line null, context null', () => {
      const fx = mkFix('j-fname', [{ who: PJ_ID, files: { [`n/${B.email}`]: 'x\n' } }]);
      const h = oneHit(jf(fx, ['2']));
      return (h && h.path === `n/${B.email}` && h.line === null && h.field === null && h.context === null && h.matchHash === hash16(B.email)) || JSON.stringify(h);
    });
    const fieldHit = (x, cls, field, who) => {
      const h = x.o && x.o.hits.find((y) => y.class === cls && y.field === field);
      return (h && h.path === null && h.line === null && h.person === `${who.name} <${who.email}>` && h.context === null) || show(x.r);
    };
    pjCase('PJ34a', 'the judge\'s form, under empty identities: the unlisted author is class email, field author, path and line null, person the name and the address, context null',
      () => fieldHit(jf(FX, ['2'], { policy: POL.empty, home: mkHome(ABSENT) }), 'email', 'author', A));
    pjCase('PJ34b', 'the judge\'s form, with a list: the identity hit the same, field author', () => fieldHit(jf(FX, ['2'], { home: mkHome(ABSENT) }), 'identity', 'author', A));
    pjCase('PJ34c', 'the judge\'s form: a tagger\'s hit has field tagger', () => fieldHit(jf(tagFix, ['2', 'v1'], { home: mkHome(ABSENT) }), 'identity', 'tagger', A));
    const KEY = `${'gh'}${'p_'}${'A'.repeat(36)}`;
    const keyFix = once(() => mkFix('j-key', [{ who: PJ_ID, files: { 'k.txt': file('line one', 'line two', `token ${KEY}`, `mail ${B.email}`, 'line five') } }]));
    // Changed in place by P8b (5.1, what a context never holds): P8a showed the shape cut to eight in before.
    pjCase('PJ35a', 'the judge\'s form: a key shape in the line before the address: the address\'s hit is withheld, and the shape is in the output only as the secret hit\'s own match, cut to eight', () => {
      const x = jf(keyFix(), ['2']);
      const h = x.o && x.o.hits.find((y) => y.class === 'email');
      const s = x.o && x.o.hits.find((y) => y.class === 'secret');
      const cut = `${KEY.slice(0, 8)}...`;
      return (h && h.context === null && h.withheld === 'secret' && s && s.match === cut && x.r.out.split(cut).length === 2 && !x.r.out.includes(KEY) &&
        !['line one', 'line two', 'line five', 'token '].some((t) => x.r.out.includes(t))) || show(x.r);
    });
    pjCase('PJ35b', 'the judge\'s form: a secret hit has matchHash null and context null', () => {
      const x = jf(keyFix(), ['2']);
      const h = x.o && x.o.hits.find((y) => y.class === 'secret');
      return (h && h.matchHash === null && h.context === null && h.path === 'k.txt' && h.line === 3) || show(x.r);
    });
    pjCase('PJ36', 'the judge\'s form: a line of a thousand characters with the address near its end: line is 240 characters long and holds the address', () => {
      const long = `${'lorem '.repeat(160)}${B.email} end`.padEnd(1000, 'x');
      const fx = mkFix('j-long', [{ who: PJ_ID, files: { 'l.txt': file(long) } }]);
      const h = oneHit(jf(fx, ['2']));
      return (h && long.length === 1000 && h.context.line.length === 240 && h.context.line.includes(B.email)) || JSON.stringify(h);
    });
    pjCase('PJ37', 'the judge\'s form: an address longer than the cap: match ends in three dots, matchHash is the hash of the whole address', () => {
      const addr = `${'x'.repeat(90)}${AT}corp.internal`;
      const fx = mkFix('j-cap', [{ who: PJ_ID, files: { 'c.txt': file(`mail ${addr}`) } }]);
      const h = oneHit(jf(fx, ['0']));
      return (h && h.match.endsWith('...') && h.match.length === 80 && h.matchHash === hash16(addr)) || JSON.stringify(h);
    });
    pjCase('PJ38a', 'the judge\'s form: --text on a file inside <r> named by an absolute path: path relative, with /', () => {
      const fx = j7();
      fs.mkdirSync(path.join(fx.dir, 'sub'), { recursive: true });
      const f = path.join(fx.dir, 'sub', 't.txt');
      fs.writeFileSync(f, file('a', `mail ${B.email}`, 'c'));
      const x = jf(fx, ['1', '--text', f]);
      const h = oneHit(x);
      return (h && h.path === 'sub/t.txt' && h.line === 2 && JSON.stringify(h.context.before) === '["a"]' && JSON.stringify(h.context.after) === '["c"]' &&
        x.o.repoId === rootOf(fx.dir)) || show(x.r);
    });
    pjCase('PJ38b', 'the judge\'s form: --text on a file outside <r>: path <text>', () => {
      const h = oneHit(jf(j7(), ['1', '--text', writeText('outside.txt', `mail ${B.email}\n`)]));
      return (h && h.path === '<text>' && h.line === 1) || JSON.stringify(h);
    });
    pjCase('PJ38c', 'the judge\'s form: --message: path <message>, before and after empty', () => {
      const h = oneHit(jf(j7(), ['2', '--message', writeText('msg.txt', `subject\n\nmail ${B.email}\nmore\n`)]));
      return (h && h.path === '<message>' && h.line === 3 && h.context.before.length === 0 && h.context.after.length === 0) || JSON.stringify(h);
    });
    pjCase('PJ39a', 'repoId: after joining an unrelated history whose root is older, the older root', () => {
      const fx = mkFix('j-join', [{ who: PJ_ID }]);
      const old = path.join(scratch, 'pj-j-old');
      fs.mkdirSync(old, { recursive: true });
      gq(old, ['init', '-q']);
      gq(old, ['checkout', '-q', '-b', 'main']);
      const dated = Object.assign({}, process.env, { GIT_AUTHOR_DATE: '2001-01-01T00:00:00Z', GIT_COMMITTER_DATE: '2001-01-01T00:00:00Z' });
      gq(old, ['commit', '-q', '--allow-empty', '-m', 'old root'], PJ_ID, dated);
      const oldRoot = gq(old, ['rev-parse', 'HEAD']);
      gq(fx.dir, ['fetch', '-q', old, 'main']);
      gq(fx.dir, ['merge', '-q', '--allow-unrelated-histories', '-m', 'join', 'FETCH_HEAD']);
      const x = jf(fx, ['0']);
      return (x.o && x.o.repoId === oldRoot && oldRoot !== rootOf(path.join(scratch, 'pj-a'))) || show(x.r);
    });
    const shallowFix = once(() => {
      const src = mkFix('j-shallow-src', [{ who: PJ_ID }]);
      const d = path.join(scratch, 'pj-j-shallow');
      const u = fwd(src.dir);
      gq(scratch, ['clone', '-q', '--depth', '1', `file://${u.startsWith('/') ? '' : '/'}${u}`, d]);
      return { dir: d, srcRoot: rootOf(src.dir) };
    });
    pjCase('PJ39b', 'repoId: null in a shallow clone', () => { const x = jf(shallowFix(), ['0']); return (x.o && x.o.repoId === null) || show(x.r); });
    pjCase('PJ39c', 'repoId: null in a repository with no commit (--text)', () => {
      const d = path.join(scratch, 'pj-j-empty');
      fs.mkdirSync(d, { recursive: true });
      gq(d, ['init', '-q']);
      const x = jf(d, ['0', '--text', writeText('e.txt', `mail ${B.email}\n`)]);
      return (x.o && x.o.repoId === null && x.r.code === 1) || show(x.r);
    });
    pjCase('PJ39d', 'repoId: null outside a repository (--text)', () => {
      const d = path.join(scratch, 'pj-j-outside');
      fs.mkdirSync(d, { recursive: true });
      const x = jf(d, ['0', '--text', writeText('o.txt', `mail ${B.email}\n`)], { env: { GIT_CEILING_DIRECTORIES: scratch } });
      const h = oneHit(x);
      return (x.o && x.o.repoId === null && h && h.path === '<text>') || show(x.r);
    });
    pjCase('PJ39e', 'usage errors, exit 2: --context without --json; with --list; with --pre-push; with x, -1, 11 and no value', () => {
      const bad = [];
      const t = writeText('u.txt', 'clean\n');
      for (const args of [['--context', '2'], ['--context', '2', '--list'], ['--json', '--context', '2', '--list'],
        ['--context', '2', '--pre-push', 'origin', FX.o], ['--json', '--context', 'x'], ['--json', '--context', '-1'], ['--json', '--context', '11'],
        ['--json', '--context'], ['--text', t, '--context', '2']]) {
        const r = sc(FX, args, { input: `refs/heads/main ${FX.sha} refs/heads/main ${ZERO}\n` });
        if (r.code !== 2 || !r.err.includes('cannot read the arguments')) bad.push(`${JSON.stringify(args)}: ${show(r)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    pjCase('PJ39f', '--json without --context holds the keys it holds today, with a hit and with none, and prints the same with <v> a file', () => {
      const bad = [];
      for (const fx of [j7(), CLEAN]) {
        const a = sc(fx, ['--json'], { home: mkHome8({}) });
        const b = sc(fx, ['--json'], { home: mkHome8({ verdicts: DIRF }) });
        const o = jsonOf(a);
        if (!(o && keysOf(o) === 'commits error hits' && o.hits.every((h) => keysOf(h) === 'class commit match where') && a.out === b.out && a.err === b.err && a.code === b.code)) {
          bad.push(`${show(a)} / ${show(b)}`);
        }
      }
      return bad.length === 0 || bad.join('; ');
    });

    // ---- section 5.6, the fingerprints file (PJ40 to PJ45) ----
    const HOMEPATH = `C:/${'Us'}${'ers'}/${'some'}${'one'}`;
    const HP = hash16(HOMEPATH);
    const fpFix = once(() => mkFix('f-home', [{ who: PJ_ID, files: { 'a.txt': `see ${HOMEPATH}/x\n`, 'b.txt': `see ${HOMEPATH}/x\n` } }]));
    const fpLine = (fx, cls, p, h) => `${rootOf(fx.dir)} ${cls} ${p} ${h}`;
    const fpRun = (fx, lines, args, o) => sc(fx, ['--json', ...(args || [])], Object.assign({ home: mkHome8({ fp: file(...lines) }) }, o || {}));
    pjCase('PJ40a', 'a fingerprint line for a.txt\'s home hit: one hit, at b.txt, in the default form', () => {
      const fx = fpFix();
      return exactly(fpRun(fx, [fpLine(fx, 'home', 'a.txt', HP)]), ['home b.txt:1']);
    });
    pjCase('PJ40b', 'the same line: one hit, at b.txt, under --pre-push', () => {
      const fx = fpFix();
      const r = sc(fx, ['--pre-push', 'origin', fx.o], { home: mkHome8({ fp: file(fpLine(fx, 'home', 'a.txt', HP)) }), input: `refs/heads/main ${fx.sha} refs/heads/main ${ZERO}\n` });
      return (r.code === 1 && r.out.includes('b.txt:1') && !r.out.includes('a.txt:1')) || show(r);
    });
    pjCase('PJ40c', 'the same line: --text a.txt passes', () => {
      const fx = fpFix();
      const r = sc(fx, ['--text', 'a.txt'], { home: mkHome8({ fp: file(fpLine(fx, 'home', 'a.txt', HP)) }) });
      return r.code === 0 || show(r);
    });
    pjCase('PJ41a', 'no lift: a line with another repository\'s id; with class host; with the hash of another match', () => {
      const fx = fpFix();
      const bad = [];
      for (const l of [`${'1'.repeat(40)} home a.txt ${HP}`, fpLine(fx, 'host', 'a.txt', HP), fpLine(fx, 'home', 'a.txt', hash16(`${HOMEPATH}x`))]) {
        const e = exactly(fpRun(fx, [l]), ['home a.txt:1', 'home b.txt:1']);
        if (e !== true) bad.push(e);
      }
      return bad.length === 0 || bad.join('; ');
    });
    pjCase('PJ41b', 'at strict the line still lifts (it is read at every level)', () => {
      const fx = fpFix();
      return exactly(fpRun(fx, [fpLine(fx, 'home', 'a.txt', HP)], [], { policy: POL.strict }), ['home b.txt:1']);
    });
    pjCase('PJ42a', 'a path with a blank is lifted by its line', () => {
      const fx = mkFix('f-blank', [{ who: PJ_ID, files: { 'a b.txt': `see ${HOMEPATH}/x\n`, 'b.txt': `see ${HOMEPATH}/x\n` } }]);
      return exactly(fpRun(fx, [fpLine(fx, 'home', 'a b.txt', HP)]), ['home b.txt:1']);
    });
    pjCase('PJ42b', 'a host hit and its line: lifted', () => {
      const tok = `${'DESK'}${'TOP-'}AB12CD3`;
      const fx = mkFix('f-host', [{ who: PJ_ID, files: { 'h.txt': `on ${tok} today\n` } }]);
      const before = fpRun(fx, []);
      const r = fpRun(fx, [fpLine(fx, 'host', 'h.txt', hash16(tok))]);
      return (before.code === 1 && hitList(before).join() === 'host h.txt:1' && r.code === 0) || `${show(before)} / ${show(r)}`;
    });
    const fpMsg = once(() => mkFix('f-msg', [{ who: PJ_ID, msg: `see ${HOMEPATH}/x`, files: { 'c.txt': `see ${HOMEPATH}/x\n` } }]));
    pjCase('PJ43a', '<message>: a line lifts a message hit in the push and under --message, and not the same match in a file', () => {
      const fx = fpMsg();
      const l = fpLine(fx, 'home', '<message>', HP);
      const push = exactly(fpRun(fx, [l]), ['home c.txt:1']);
      const m = sc(fx, ['--message', writeText('fp-msg.txt', `see ${HOMEPATH}/x\n`)], { home: mkHome8({ fp: file(l) }) });
      return (push === true && m.code === 0) || `${push} / ${show(m)}`;
    });
    pjCase('PJ43b', '<text>: a line lifts --text on a file outside <r>, and not a message hit', () => {
      const fx = fpMsg();
      const l = fpLine(fx, 'home', '<text>', HP);
      const t = sc(fx, ['--text', writeText('fp-text.txt', `see ${HOMEPATH}/x\n`)], { home: mkHome8({ fp: file(l) }) });
      const push = exactly(fpRun(fx, [l]), ['home c.txt:1', 'home message']);
      return (t.code === 0 && push === true) || `${show(t)} / ${push}`;
    });
    needUser('PJ44a', () => pjCase('PJ44a', 'a word line for this machine\'s user name in an added line: lifted at broad, a hit at balanced and at strict', () => {
      const u = osUser();
      const fx = mkFix('f-word', [{ who: PJ_ID, files: { 'w.txt': `by ${u} today\n` } }]);
      const l = [fpLine(fx, 'word', 'w.txt', hash16(u))];
      const broad = fpRun(fx, l, [], { policy: POL.broad });
      const bal = fpRun(fx, l, [], { policy: POL.balanced });
      const strict = fpRun(fx, l, [], { policy: POL.strict });
      return (broad.code === 0 && hitList(bal).join() === 'word w.txt:1' && hitList(strict).join() === 'word w.txt:1') || `${show(broad)} / ${show(bal)} / ${show(strict)}`;
    }));
    pjCase('PJ44b', 'a never-file word with a word line, at broad: a hit', () => {
      const w = `${'zorb'}${'lat'}`;
      const fx = mkFix('f-never', [{ who: PJ_ID, files: { 'n.txt': `the ${w} here\n` } }]);
      const r = sc(fx, ['--json'], { policy: POL.broad, home: mkHome8({ never: `${w}\n`, fp: file(fpLine(fx, 'word', 'n.txt', hash16(w))) }) });
      return exactly(r, ['word n.txt:1']);
    });
    pjCase('PJ45a', 'malformed lines, each ignored with a notice of its number and never its text, the hit staying', () => {
      const fx = fpFix();
      const id = rootOf(fx.dir);
      const bad = [];
      for (const l of [`${id} email a.txt ${HP}`, `${id} a.txt ${HP}`, `${id} home a.txt ${HP.slice(1)}`, `${id.slice(1)} home a.txt ${HP}`]) {
        const r = fpRun(fx, ['# first', l]);
        const e = extraOf(r);
        if (!(exactly(r, ['home a.txt:1', 'home b.txt:1']) === true && hasNum(e, 2) && e.includes(FPFILE) && !e.includes(id.slice(1, 30)) && !e.includes('a.txt'))) bad.push(`${l.slice(40)}: ${show(r)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    pjCase('PJ45b', 'no notice: comment lines, blank lines, a byte-order mark, CRLF', () => {
      const fx = fpFix();
      const l = fpLine(fx, 'home', 'a.txt', HP);
      const r = sc(fx, ['--json'], { home: mkHome8({ fp: `\ufeff# a comment\r\n\r\n${l}\r\n   \r\n# more\r\n` }) });
      return (exactly(r, ['home b.txt:1']) === true && extraOf(r) === '') || `${show(r)}; extra ${JSON.stringify(extraOf(r))}`;
    });
    pjCase('PJ45c', 'the fingerprints file a directory: exit 2 with cannot read ~/.claude/privacy-fingerprints.txt, in the default form and --text', () => {
      const h = mkHome8({ fp: DIRF });
      const a = sc(fpFix(), [], { home: h });
      const b = sc(fpFix(), ['--text', 'a.txt'], { home: h });
      const ok = (r) => r.code === 2 && r.err.includes(`cannot read ~/.claude/${FPFILE}`);
      return (ok(a) && ok(b)) || `${show(a)} / ${show(b)}`;
    });
    pjCase('PJ45d', 'in a shallow clone the line lifts nothing', () => {
      const s = shallowFix();
      fs.writeFileSync(path.join(s.dir, 'x.txt'), `see ${HOMEPATH}/x\n`);
      fs.writeFileSync(path.join(s.dir, 'y.txt'), `see ${HOMEPATH}/x\n`);
      gq(s.dir, ['add', '-A']);
      gq(s.dir, ['commit', '-q', '-m', 'shallow change']);
      const r = sc(s.dir, ['--json'], { home: mkHome8({ fp: file(`${s.srcRoot} home x.txt ${HP}`) }) });
      return exactly(r, ['home x.txt:1', 'home y.txt:1']);
    });
    // Rule 20 reads the same file (GO).
    goLazy('a fingerprint line for a.txt\'s home hit: refused for b.txt alone', () => ({ command: PUSH, fix: fpFix(), home: mkHome8({ fp: file(fpLine(fpFix(), 'home', 'a.txt', HP)) }), expect: 20,
      extra: both(says('1 hit:', 'b.txt:1 (home: '), lacks('a.txt:1')) }));
    goLazy('the fingerprints file a directory: the scan error refusal naming the file', () => ({ command: PUSH, fix: fpFix(), home: mkHome8({ fp: DIRF }), expect: 20,
      extra: says('The scan could not read what this push sends', FPFILE) }));

    // ---- section 5.3, judged (PJ46 to PJ48) ----
    const jHit = once(() => { const fx = j7(); const x = jf(fx, ['0']); return { fx, h: oneHit(x), id: x.o.repoId }; });
    const verdictOf = (id, h, over) => ({
      t: '2026-12-12T00:00:00Z', repoId: id, range: null, file: null, judge: { agent: 'reviewer', model: 'test' },
      hits: [Object.assign({ class: h.class, path: h.path, line: h.line, field: h.field, person: h.person, match: h.match, matchHash: h.matchHash,
        verdict: 'allow', reason: 'placeholder', note: null, ownerRuling: null }, over || {})],
      applied: null,
    });
    const vName = (id, n) => `${id.slice(0, 7)}-text-20261212-${n}.json`;
    const judgedWith = (verdicts) => { const { fx } = jHit(); const x = jf(fx, ['0'], { home: mkHome8({ verdicts }) }); return { x, h: oneHit(x) }; };
    pjCase('PJ46a', 'judged: a verdict for the hit marks it with that file\'s name, with any verdict; exit code, count and HIT lines unchanged', () => {
      const { fx, h, id } = jHit();
      const bad = [];
      for (const verdict of ['allow', 'fix', 'owner']) {
        const vs = { [vName(id, 1)]: verdictOf(id, h, { verdict }) };
        const { x, h: g } = judgedWith(vs);
        if (!(g && g.judged === vName(id, 1) && x.r.code === 1 && x.o.commits === 1 && x.o.hits.length === 1)) bad.push(`${verdict}: ${show(x.r)}`);
        const plainA = sc(fx, [], { home: mkHome8({ verdicts: vs }) });
        const plainB = sc(fx, [], { home: mkHome8({}) });
        if (plainA.out !== plainB.out || plainA.code !== plainB.code) bad.push(`${verdict}: ${show(plainA)} / ${show(plainB)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    pjCase('PJ46b', 'judged: a verdict naming another line of the same key: still judged', () => {
      const { h, id } = jHit();
      const { x, h: g } = judgedWith({ [vName(id, 1)]: verdictOf(id, h, { line: 9 }) });
      return (g && g.judged === vName(id, 1)) || show(x.r);
    });
    pjCase('PJ47a', 'judged null: a verdict with another path, class or hash, or another repoId', () => {
      const { h, id } = jHit();
      const bad = [];
      const cases = [['path', verdictOf(id, h, { path: 'other.txt' })], ['class', verdictOf(id, h, { class: 'host' })],
        ['hash', verdictOf(id, h, { matchHash: hash16('other') })], ['repoId', verdictOf('2'.repeat(40), h)]];
      for (const [what, v] of cases) {
        const { x, h: g } = judgedWith({ [vName(id, 1)]: v });
        if (!(g && g.judged === null)) bad.push(`${what}: ${show(x.r)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    pjCase('PJ47b', 'judged: two files naming it: the first by name', () => {
      const { h, id } = jHit();
      const { x, h: g } = judgedWith({ [vName(id, 2)]: verdictOf(id, h, { verdict: 'fix' }), [vName(id, 1)]: verdictOf(id, h) });
      return (g && g.judged === vName(id, 1)) || show(x.r);
    });
    pjCase('PJ48', 'judged: a file in the verdicts directory that is not JSON gives one notice with its name, and judged null', () => {
      const { id } = jHit();
      const name = vName(id, 1);
      const { x, h: g } = judgedWith({ [name]: 'not json' });
      const notes = x.r.err.split('\n').filter((l) => l.includes(name));
      return (g && g.judged === null && notes.length === 1 && x.r.code === 1) || show(x.r);
    });
    pjCase('PJ48b', 'judged: a file in the verdicts directory\'s place gives one notice naming the directory, and judged null', () => {
      const { x, h: g } = judgedWith(DIRF);
      const notes = x.r.err.split('\n').filter((l) => l.includes('git-guard-verdicts') && l.includes('no hit is marked judged'));
      return (g && g.judged === null && notes.length === 1 && x.r.code === 1) || show(x.r);
    });

    // ---------- ADR 0039 P8b, part 1 (contract section 9, "Section 3, the message, whole and listed" and the P8b items
    // "what a context never holds" and "the id's two lengths" of "Sections 4 and 5") ----------
    // ---- section 5.6, the id's two lengths (PJ49) ----
    pjCase('PJ49a', 'fingerprintLines takes an id of 40 or 64 hex digits, and a line whose id is 39, 41 or 63 is malformed', () => {
      const t = (n) => `${'a'.repeat(n)} home a.txt ${HP}`;
      const r = SCAN.fingerprintLines(file(t(40), t(64), t(39), t(41), t(63)));
      return (r.lines.length === 2 && r.lines[0].repoId.length === 40 && r.lines[1].repoId.length === 64 && JSON.stringify(r.malformed) === '[3,4,5]') || JSON.stringify(r);
    });
    pjCase('PJ49b', 'a fingerprint line whose id is 41 or 63 hex digits: ignored with a notice of its number, the hit staying', () => {
      const fx = fpFix();
      const id = rootOf(fx.dir);
      const bad = [];
      for (const l of [`${id}a home a.txt ${HP}`, `${(id + id).slice(0, 63)} home a.txt ${HP}`]) {
        const r = fpRun(fx, ['# first', l]);
        const e = extraOf(r);
        if (!(exactly(r, ['home a.txt:1', 'home b.txt:1']) === true && hasNum(e, 2) && e.includes(FPFILE))) bad.push(`${l.length}: ${show(r)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    // A SHA-256 repository with a.txt and b.txt holding the home path, scanned with --no-remote; null where git cannot make one.
    const sha256Fix = once(() => {
      const d = path.join(scratch, 'pj-sha256');
      fs.mkdirSync(d, { recursive: true });
      const r = spawnSync('git', ['-C', d, 'init', '-q', '--object-format=sha256'], { encoding: 'utf8' });
      if (r.status !== 0) return null;
      gq(d, ['checkout', '-q', '-b', 'main']);
      fs.writeFileSync(path.join(d, 'a.txt'), `see ${HOMEPATH}/x\n`);
      fs.writeFileSync(path.join(d, 'b.txt'), `see ${HOMEPATH}/x\n`);
      gq(d, ['add', '-A']);
      gq(d, ['commit', '-q', '-m', 'sha256 change']);
      return { dir: d };
    });
    if (selected('PJ49c') && !sha256Fix()) { skipped++; noteGroup('PJ49c'); process.stdout.write('SKIP PJ49c git cannot make a SHA-256 repository here\n'); } else {
      pjCase('PJ49c', 'a SHA-256 repository: repoId is 64 hex digits, and a fingerprint line with it lifts its hit and adds no notice', () => {
        const fx = sha256Fix();
        const x = jf(fx, ['0', '--no-remote'], { home: mkHome8({}) });
        const id = x.o && x.o.repoId;
        const r = sc(fx, ['--json', '--no-remote'], { home: mkHome8({ fp: file(`${id} home a.txt ${HP}`) }) });
        return (typeof id === 'string' && /^[0-9a-f]{64}$/.test(id) && id === rootOf(fx.dir) && exactly(r, ['home b.txt:1']) === true && !r.err.includes(FPFILE)) ||
          `${show(x.r)} / ${show(r)}`;
      });
    }

    // ---- section 3, the message, whole (PJ80, PJ81) ----
    // <U>: an identity whose address's user part is the OS user name; <H>: one whose address's domain starts with a
    // generated computer name. Each has a line under <k>/.
    const HOSTTOK = `${'DESK'}${'TOP-'}AB12CD3`;
    const H = { name: 'Wren Calder', email: `wren${AT}${HOSTTOK}.corp.internal` };
    const userOf = () => ({ name: A.name, email: `${osUser()}${AT}corp.internal` });
    const whole = (id, label, who, commit, want, o) => {
      const run = () => pairCase(id, label, () => {
        const x = o || {};
        const W = who();
        const fx = mkFix(`w-${id}`, [commit(W)]);
        const r = sc(fx, ['--json'], { home: x.home ? x.home(fx, W) : mkHome(file(L(`${fx.k}/`, W))), policy: x.policy });
        if (want === 'pass') return r.code === 0 || show(r);
        return r.code === 1 ? exactly(r, want) : show(r);
      });
      if (who === userOf) needUser(id, run); else run();
    };
    whole('PJ80a', 'whole, passing: H\'s trailer commit (the computer name inside the address)', () => H, (W) => ({ who: W, msg: `change\n\n${SOB(W)}` }), 'pass');
    whole('PJ80b', 'whole, passing: U\'s address twice on one line', userOf, (W) => ({ who: W, msg: `change\n\n${W.email} and ${W.email}` }), 'pass');
    whole('PJ80c', 'whole, passing: U\'s address in upper case', userOf, (W) => ({ who: W, msg: `change\n\nSigned-off-by: ${W.name} <${W.email.toUpperCase()}>` }), 'pass');
    whole('PJ81a', 'whole, a hit: U\'s trailer commit with the user name once more on the trailer line, outside the address: one word, at the message', userOf,
      (W) => ({ who: W, msg: `change\n\nSigned-off-by: ${osUser()} <${W.email}>` }), ['word message']);
    whole('PJ81b', 'whole, a hit: H\'s trailer commit with the computer name in a body line: one host, at the message', () => H,
      (W) => ({ who: W, msg: `change\n\nbuilt on ${HOSTTOK} today\n\n${SOB(W)}` }), ['host message']);
    whole('PJ81c', 'whole, a hit: U\'s trailer commit that also adds a line holding the address: email and word at the added line, none at the message', userOf,
      (W) => ({ who: W, msg: `change\n\n${SOB(W)}`, files: { 'a.txt': `mail ${W.email}\n` } }), ['email a.txt:1', 'word a.txt:1']);
    whole('PJ81d', 'whole, a hit: the never file holding the OS user name: word at the message and no email', userOf,
      (W) => ({ who: W, msg: `change\n\n${SOB(W)}` }), ['word message'], { home: (fx, W) => mkHome8({ ids: file(L(`${fx.k}/`, W)), never: `${osUser()}\n` }) });
    needUser('PJ81e', () => pairCase('PJ81e', 'whole, a hit: the clone\'s never file holding the OS user name: word at the message and no email', () => {
      const W = userOf();
      const fx = mkFix('w-PJ81e', [{ who: W, msg: `change\n\n${SOB(W)}` }]);
      fs.writeFileSync(path.join(fx.dir, '.git', 'privacy-never.txt'), `${osUser()}\n`);
      const r = sc(fx, ['--json'], { home: mkHome(file(L(`${fx.k}/`, W))) });
      return r.code === 1 ? exactly(r, ['word message']) : show(r);
    }));
    const uBefore = ['email author', 'identity author', 'email committer', 'identity committer', 'email message', 'word message'];
    whole('PJ81f', 'whole, a hit: U\'s trailer commit at strict: the fields\' hits, and email and word at the message', userOf,
      (W) => ({ who: W, msg: `change\n\n${SOB(W)}` }), uBefore, { policy: POL.strict });
    whole('PJ81g', 'whole, a hit: U\'s trailer commit with a line under <k2>/ only: the fields\' hits, and email and word at the message', userOf,
      (W) => ({ who: W, msg: `change\n\n${SOB(W)}` }), uBefore, { home: (fx, W) => mkHome(file(L(`${fx.k2}/`, W))) });

    // ---- section 3, the message, listed (PJ82 to PJ84) ----
    // <LI>: a listed identity (a privacy.identities entry beside the harness's own) with no line in the identities file.
    const LI = { name: 'Sable Moor', email: `sable.moor${AT}corp.internal` };
    const polL = once(() => {
      const mk = (level, ids) => {
        const git = Object.assign({}, HATCHERY_POLICY.git, { refusals: level });
        return scratchPolicy(`pj-listed-${level}-${ids.length}`, Object.assign({}, HATCHERY_POLICY, { git, privacy: { allow: [], identities: ids } }));
      };
      const out = {};
      for (const lv of ['strict', 'balanced', 'broad']) out[lv] = mk(lv, [PJ_ID, LI]);
      return out;
    });
    const LEVELS = ['strict', 'balanced', 'broad'];
    const liTrailer = once(() => mkFix('l-trailer', [{ who: LI, msg: `change\n\n${SOB(LI)}` }]));
    const listedPass = (id, label, mk, o) => pjCase(id, label, () => {
      const x = o || {};
      const fx = mk();
      const bad = [];
      for (const lv of x.levels || LEVELS) {
        const args = typeof x.args === 'function' ? x.args(fx) : (x.args || ['--json']);
        const r = sc(fx, args, { home: x.home ? x.home(fx) : mkHome(ABSENT), policy: polL()[lv], input: x.input && x.input(fx) });
        if (r.code !== 0) bad.push(`${lv}: ${show(r)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    listedPass('PJ82a', 'listed, passing at strict, balanced and broad: LI\'s trailer commit, no line in the identities file', liTrailer);
    listedPass('PJ82b', 'listed, passing at each level: LI\'s address in the subject', once(() => mkFix('l-subject', [{ who: LI, msg: `mail ${LI.email}` }])));
    listedPass('PJ82c', 'listed, passing at each level: in a body line in upper case', once(() => mkFix('l-upper', [{ who: LI, msg: `change\n\nwritten by ${LI.email.toUpperCase()}` }])));
    listedPass('PJ82d', 'listed, passing at each level: in a Co-authored-by line of its own commit', once(() => mkFix('l-coauth', [{ who: LI, msg: `change\n\nCo-authored-by: ${LI.name} <${LI.email}>` }])));
    listedPass('PJ82e', 'listed, passing at each level: --no-remote', liTrailer, { args: ['--json', '--no-remote'] });
    listedPass('PJ82f', 'listed, passing at each level: --pre-push origin <o> with git\'s line on stdin', liTrailer,
      { args: (fx) => ['--pre-push', 'origin', fx.o], input: (fx) => `refs/heads/main ${fx.sha} refs/heads/main ${ZERO}\n` });
    if (UNREAD_ROOT) { if (selected('PJ82g')) { skipped++; noteGroup('PJ82g'); process.stdout.write('SKIP PJ82g the scratch root holds a blank, ?, # or %, which no prefix can hold\n'); } } else {
      listedPass('PJ82g', 'listed, passing at balanced: the author LI and the committer A (a line for A), both addresses in the message',
        once(() => mkFix('l-mixed', [{ author: LI, committer: A, msg: `change\n\n${SOB(LI)}\n${SOB(A)}` }])), { levels: ['balanced'], home: (fx) => mkHome(file(L(`${fx.k}/`))) });
    }
    needUser('PJ82h', () => pjCase('PJ82h', 'listed, passing at strict: a listed identity whose address\'s user part is the OS user name, its trailer commit', () => {
      const LU = { name: 'Sable Moor', email: `${osUser()}${AT}corp.internal` };
      const pol = scratchPolicy('pj-listed-user-strict', Object.assign({}, HATCHERY_POLICY, { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: 'strict' }),
        privacy: { allow: [], identities: [PJ_ID, LU] } }));
      const fx = mkFix('l-user', [{ who: LU, msg: `change\n\n${SOB(LU)}` }]);
      const r = sc(fx, ['--json'], { home: mkHome(ABSENT), policy: pol });
      return r.code === 0 || show(r);
    }));
    const listedHit = (id, label, mk, want, o) => pjCase(id, label, () => {
      const x = o || {};
      const fx = mk();
      const r = sc(fx, x.args || ['--json'], { home: x.home ? x.home(fx) : mkHome(ABSENT), policy: x.policy || polL().balanced });
      return r.code === 1 ? exactly(r, want) : show(r);
    });
    if (UNREAD_ROOT) { if (selected('PJ83a')) { skipped++; noteGroup('PJ83a'); process.stdout.write('SKIP PJ83a the scratch root holds a blank, ?, # or %, which no prefix can hold\n'); } } else {
      listedHit('PJ83a', 'listed, a hit: a commit by A (paired) whose message holds LI\'s address: one email, at the message',
        once(() => mkFix('l-other', [{ who: A, msg: `change\n\ncc ${LI.email}` }])), ['email message'], { home: (fx) => mkHome(file(L(`${fx.k}/`))) });
    }
    listedHit('PJ83b', 'listed, a hit: LI\'s trailer commit that also adds a line holding the address: email at the added line alone',
      once(() => mkFix('l-line', [{ who: LI, msg: `change\n\n${SOB(LI)}`, files: { 'a.txt': `mail ${LI.email}\n` } }])), ['email a.txt:1']);
    listedHit('PJ83c', 'listed, a hit: LI\'s trailer commit that adds a file whose name holds the address: email at the file',
      once(() => mkFix('l-fname', [{ who: LI, msg: `change\n\n${SOB(LI)}`, files: { [`m/${LI.email}`]: 'x\n' } }])), [`email file m/${LI.email}`]);
    listedHit('PJ83d', 'listed, a hit: author and committer with LI\'s address and another name, the address in the message: identity at each field and email at the message',
      once(() => { const N = { name: 'Other Name', email: LI.email }; return mkFix('l-name', [{ who: N, msg: `change\n\n${SOB(N)}` }]); }),
      ['identity author', 'identity committer', 'email message']);
    listedHit('PJ83e', 'listed, a hit: an annotated tag by LI whose message holds the address, pushed: email at tag v1 message',
      once(() => { const f = mkFix('l-tag', [{ who: PJ_ID }]); gq(f.dir, ['tag', '-a', 'v1', '-m', `release by ${LI.email}`], LI); return f; }),
      ['email tag v1 message'], { args: ['--json', 'v1'] });
    listedHit('PJ83f', 'listed, a hit: under empty, an identity no line pairs, its address in the message: email at each field and at the message', liTrailer,
      ['email author', 'email committer', 'email message'], { policy: POL.empty });
    pjCase('PJ83g', 'listed, a hit: --message and --text on a file holding LI\'s trailer line, at each level: email', () => {
      const f = writeText('li-sob.txt', `change\n\n${SOB(LI)}\n`);
      const bad = [];
      for (const lv of LEVELS) {
        for (const flag of ['--message', '--text']) {
          const r = sc(scratch, [flag, f, '--json'], { home: mkHome(ABSENT), policy: polL()[lv] });
          const l = hitList(r) || [];
          if (!(r.code === 1 && l.length === 1 && l[0].startsWith('email '))) bad.push(`${lv} ${flag}: ${show(r)}`);
        }
      }
      return bad.length === 0 || bad.join('; ');
    });
    // scanPush's result, from a child process under a scratch home: { paired, hits, error }.
    const pairedOf = (fx, ids, home, level) => {
      const code = 'const s = require(process.argv[1]); const r = s.scanPush(s.context(process.cwd()), ["HEAD"], "origin", { allow: [], identities: JSON.parse(process.argv[2]) }, undefined, process.argv[3]);' +
        'process.stdout.write(JSON.stringify({ paired: r.paired, hits: r.hits.length, error: r.error }));';
      const r = spawnSync(NODE, ['-e', code, SCAN_JS, JSON.stringify(ids), level], { cwd: fx.dir, encoding: 'utf8', timeout: 60000, env: envWith({ HOME: home, USERPROFILE: home }) });
      try { return JSON.parse(r.stdout); } catch (_) { return { raw: r.stdout, err: r.stderr }; }
    };
    pjCase('PJ84a', 'listed: the result\'s paired is 0 for LI\'s trailer commit at each level, with no hit', () => {
      const bad = [];
      for (const lv of LEVELS) {
        const p = pairedOf(liTrailer(), [PJ_ID, LI], mkHome(ABSENT), lv);
        if (!(p.paired === 0 && p.hits === 0 && p.error === null)) bad.push(`${lv}: ${JSON.stringify(p)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    pairCase('PJ84b', 'listed: paired still counts the paired kind: 2 for A\'s trailer commit with a line, 0 for LI\'s beside it', () => {
      const fx = trailerFix();
      const a = pairedOf(fx, [PJ_ID, LI], mkHome(file(L(`${fx.k}/`))), 'balanced');
      return (a.paired === 2 && a.hits === 0) || JSON.stringify(a);
    });
    pjCase('PJ84c', 'listed: --json on LI\'s trailer commit holds the keys it holds today', () => {
      const r = sc(liTrailer(), ['--json'], { home: mkHome(ABSENT), policy: polL().balanced });
      const o = jsonOf(r);
      return (r.code === 0 && o && keysOf(o) === 'commits error hits' && o.hits.length === 0) || show(r);
    });
    // Rule 20, as the pusher, with LI's trailer commit outgoing (GO, continuing the counter).
    for (const lv of LEVELS) {
      goLazy(`LI's trailer commit outgoing, listed, no line in the identities file, level ${lv}: allowed`, () => ({ command: PUSH, fix: liTrailer(), policy: polL()[lv], home: mkHome(ABSENT), expect: 'allow' }));
    }
    goLazy('LI\'s trailer commit outgoing, git -c color.ui=false push (not plain): not refused for a hit of the scan', () => ({ command: 'git -c color.ui=false push origin main',
      fix: liTrailer(), policy: polL().balanced, home: mkHome(ABSENT), expect: 'allow' }));

    // ---- section 5.1, what a context never holds (PJ85 to PJ89; --json --context 3) ----
    const KEY_BEGIN = `-----${'BEGIN'} ${'RSA PRIV'}${'ATE KEY'}-----`;
    const KEY_END = `-----${'END'} ${'RSA PRIV'}${'ATE KEY'}-----`;
    const BODY1 = 'MIIEbodyLineOneQwErTy';
    const BODY2 = 'bodyLineTwoAsDfGh';
    const KEYBLOCK = [KEY_BEGIN, BODY1, BODY2, KEY_END];
    // The judge's form of a fixture (or of args in it), and the check that the email hit is withheld and the
    // output holds none of the texts given.
    const withheld = (x, texts, where) => {
      const h = x.o && x.o.hits.find((y) => y.class === 'email' && (!where || y.where.endsWith(where)));
      const leaked = (texts || []).filter((t) => x.r.out.includes(t));
      return (x.r.code === 1 && h && h.context === null && h.withheld === 'secret' && h.match === B.email && h.matchHash === hash16(B.email) && leaked.length === 0) ||
        `${show(x.r)}; leaked ${JSON.stringify(leaked)}`;
    };
    const ctxFix = (name, files, msg) => mkFix(`c-${name}`, [{ who: PJ_ID, files, msg }]);
    pjCase('PJ85a', 'withheld by name: .env whose first line sets a name to an address and next two set values: the email hit withheld, neither value in the output', () => {
      const fx = ctxFix('env', { '.env': file(`MAIL=${B.email}`, 'TOKEN=alpha-value-one', 'OTHER=beta-value-two') });
      return withheld(jf(fx, ['3']), ['alpha-value-one', 'beta-value-two', 'MAIL=']);
    });
    pjCase('PJ85b', 'withheld by name: id.pem holding the key block and under it a line with an address: no body line in the output; x.key the same', () => {
      const bad = [];
      for (const n of ['id.pem', 'x.key']) {
        const fx = ctxFix(`pem-${n}`, { [n]: file(...KEYBLOCK, `mail ${B.email}`) });
        const e = withheld(jf(fx, ['3']), [BODY1, BODY2, 'mail ']);
        if (e !== true) bad.push(`${n}: ${e}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    pjCase('PJ86a', 'withheld by shape: the key block in notes.txt with the address under the END line, and above the BEGIN line: no body line', () => {
      const bad = [];
      for (const [n, lines] of [['under', [...KEYBLOCK, `mail ${B.email}`]], ['above', [`mail ${B.email}`, ...KEYBLOCK]]]) {
        const e = withheld(jf(ctxFix(`shape-${n}`, { 'notes.txt': file(...lines) }), ['3']), [BODY1, BODY2, 'mail ']);
        if (e !== true) bad.push(`${n}: ${e}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    const CONF = [`token ${KEY}`, 'conf two', 'conf three', 'conf four', 'conf five', `mail ${B.email}`, 'conf seven'];
    const confFix = once(() => ctxFix('window', { 'conf.txt': file(...CONF) }));
    pjCase('PJ86b', 'withheld by shape, out of the window: another key shape on the first line of conf.txt and the address on its sixth', () =>
      withheld(jf(confFix(), ['3']), ['conf three', 'conf four', 'conf five', 'conf seven']));
    pjCase('PJ86c', 'withheld by shape, lifted: the same with the key shape in privacy.allow, so that no secret hit is left', () => {
      const pol = scratchPolicy('pj-allow-key', Object.assign({}, HATCHERY_POLICY, { privacy: { allow: [KEY], identities: [PJ_ID] } }));
      const x = jf(confFix(), ['3'], { policy: pol });
      const e = withheld(x, ['conf three', 'conf four', 'conf five', 'conf seven']);
      return (e === true && !x.o.hits.some((h) => h.class === 'secret')) || `${e}; hits ${JSON.stringify(x.o && x.o.hits.map((h) => h.class))}`;
    });
    pjCase('PJ87a', 'withheld across the range: one commit adds notes.txt with an address on its first line, the next adds the key block below it; and the order turned', () => {
      const bad = [];
      const first = mkFix('c-range-1', [{ who: PJ_ID, files: { 'notes.txt': file(`mail ${B.email}`) } }, { who: PJ_ID, files: { 'notes.txt': file(`mail ${B.email}`, ...KEYBLOCK) } }]);
      const e1 = withheld(jf(first, ['3']), [BODY1, BODY2, 'mail ']);
      if (e1 !== true) bad.push(`address first: ${e1}`);
      const second = mkFix('c-range-2', [{ who: PJ_ID, files: { 'notes.txt': file(...KEYBLOCK) } }, { who: PJ_ID, files: { 'notes.txt': file(...KEYBLOCK, `mail ${B.email}`) } }]);
      const e2 = withheld(jf(second, ['3']), [BODY1, BODY2, 'mail ']);
      if (e2 !== true) bad.push(`key first: ${e2}`);
      return bad.length === 0 || bad.join('; ');
    });
    pjCase('PJ87b', 'a message: a commit whose message holds a key shape and an address is withheld; the next commit\'s message, an address and no shape, is not', () => {
      const fx = mkFix('c-msg', [{ who: PJ_ID, msg: `subject\n\ntoken ${KEY}\nmail ${B.email}` }, { who: PJ_ID, msg: `second\n\nmail ${B.email} again` }]);
      const x = jf(fx, ['3']);
      const hs = x.o ? x.o.hits.filter((h) => h.class === 'email') : [];
      const shas = gq(fx.dir, ['rev-list', '--reverse', 'HEAD~2..HEAD']).split('\n');
      const one = hs.find((h) => h.commit === shas[0]);
      const two = hs.find((h) => h.commit === shas[1]);
      return (hs.length === 2 && one && one.withheld === 'secret' && one.context === null && two && two.withheld === null && two.context &&
        two.context.line === `mail ${B.email} again` && !x.r.out.includes(`mail ${B.email}"`)) || show(x.r);
    });
    pjCase('PJ88', 'withheld in the text modes: --text on a file named .env inside <r> and outside it; --text on notes.txt holding the key block; --message on a file with a key shape and an address', () => {
      const fx = j7();
      const bad = [];
      const envIn = path.join(fx.dir, '.env');
      fs.writeFileSync(envIn, file(`MAIL=${B.email}`, 'TOKEN=alpha-value-one'));
      const outDir = path.join(scratch, 'pj8-envdir');
      fs.mkdirSync(outDir, { recursive: true });
      const envOut = path.join(outDir, '.env');
      fs.writeFileSync(envOut, file(`MAIL=${B.email}`, 'TOKEN=alpha-value-one'));
      const notes = writeText('notes.txt', file(...KEYBLOCK, `mail ${B.email}`));
      const msg = writeText('key-msg.txt', file('subject', '', `token ${KEY}`, `mail ${B.email}`));
      for (const [what, args, texts] of [['.env inside', ['--text', envIn], ['alpha-value-one']], ['.env outside', ['--text', envOut], ['alpha-value-one']],
        ['notes.txt', ['--text', notes], [BODY1, BODY2]], ['--message', ['--message', msg], ['mail ']]]) {
        const e = withheld(jf(fx, ['3', ...args]), texts);
        if (e !== true) bad.push(`${what}: ${e}`);
      }
      fs.rmSync(envIn, { force: true });
      return bad.length === 0 || bad.join('; ');
    });
    const envBeside = once(() => ctxFix('beside', { '.env': file(`MAIL=${B.email}`, 'TOKEN=alpha-value-one'), 'readme.txt': file(...SEVEN), [`n/${B.email}`]: 'x\n' }));
    pjCase('PJ89a', 'not withheld: readme.txt with an address, added by the commit that adds .env: context as PJ30a has it and withheld null', () => {
      const x = jf(envBeside(), ['2']);
      const h = x.o && x.o.hits.find((y) => y.class === 'email' && y.path === 'readme.txt');
      const c = h && h.context;
      return (h && h.withheld === null && c && c.line === SEVEN[3] && JSON.stringify(c.before) === JSON.stringify(SEVEN.slice(1, 3)) &&
        JSON.stringify(c.after) === JSON.stringify(SEVEN.slice(4, 6)) && !x.r.out.includes('alpha-value-one')) || show(x.r);
    });
    pjCase('PJ89b', 'every hit of the judge\'s form has the key withheld: null for a field\'s hit, a file name\'s and a secret hit, whose context is null', () => {
      const fx = mkFix('c-every', [{ who: A, files: { '.env': file(`MAIL=${B.email}`), [`n/${B.email}`]: 'x\n' } }]);
      const x = jf(fx, ['3'], { home: mkHome(ABSENT) });
      const hs = x.o ? x.o.hits : [];
      const all = hs.length > 0 && hs.every((h) => Object.prototype.hasOwnProperty.call(h, 'withheld'));
      const field = hs.find((h) => h.field === 'author');
      const fname = hs.find((h) => h.class === 'email' && h.line === null && h.field === null);
      const secret = hs.find((h) => h.class === 'secret');
      const env = hs.find((h) => h.class === 'email' && h.path === '.env' && h.line === 1);
      return (all && field && field.withheld === null && fname && fname.withheld === null && fname.context === null && secret && secret.withheld === null &&
        secret.context === null && env && env.withheld === 'secret') || show(x.r);
    });
    pjCase('PJ89c', '--json without --context on the .env commit holds the keys it holds today', () => {
      const r = sc(envBeside(), ['--json']);
      const o = jsonOf(r);
      return (r.code === 1 && o && keysOf(o) === 'commits error hits' && o.hits.every((h) => keysOf(h) === 'class commit match where')) || show(r);
    });

    // ---- the log: rule 20's pass line and --explain (GL41 to GL47) ----
    const logD = path.join(scratch, 'pj-log');
    fs.mkdirSync(logD, { recursive: true });
    let lN = 0;
    const readL = (f) => { try { return fs.readFileSync(f, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)); } catch (_) { return []; } };
    const runLogged = (fix, command, policy, home, f) => {
      const input = { hook_event_name: 'PreToolUse', tool_name: 'Bash', cwd: fix.dir, agent_type: 'pusher', tool_input: { command }, session_id: 'sess-pj', tool_use_id: 'toolu_pj' };
      return run('git-guard', JSON.stringify(input), envWith({ HOOK_POLICY_FILE: policy, HOME: home, USERPROFILE: home, HOOK_DENY_LOG: f }));
    };
    const newLog = () => path.join(logD, `l${++lN}.jsonl`);
    pairCase('GL41', 'the allowed paired push writes exactly one pass line: outcome passed, rule 20, test paired-identity, sub push, session and toolUseId', () => {
      const f = newLog();
      const r = runLogged(FX, PUSH, POL.balanced, withLine, f);
      const l = readL(f);
      const e = l[0] || {};
      return (r.code === 0 && r.stdout === '' && l.length === 1 && e.outcome === 'passed' && e.rule === 20 && e.test === 'paired-identity' && e.sub === 'push' &&
        e.session === 'sess-pj' && e.toolUseId === 'toolu_pj') || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
    });
    pairCase('GL42', 'fetch then push in the paired fixture writes two pass lines: fetch-readonly and paired-identity', () => {
      const f = newLog();
      const r = runLogged(FX, 'git fetch origin && git push origin main', POL.balanced, withLine, f);
      const l = readL(f);
      const tests = l.map((e) => e.test).sort().join(',');
      return (r.code === 0 && r.stdout === '' && l.length === 2 && tests === 'fetch-readonly,paired-identity' && l.every((e) => e.outcome === 'passed' && e.rule === 20)) || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
    });
    pairCase('GL43a', 'no paired-identity pass line: the file absent and the push clean', () => {
      const f = newLog();
      const r = runLogged(CLEAN, PUSH, POL.balanced, noFile, f);
      return (r.code === 0 && r.stdout === '' && !readL(f).some((e) => e.test === 'paired-identity')) || `exit ${r.code}, log ${JSON.stringify(readL(f))}`;
    });
    pairCase('GL43b', 'no paired-identity pass line: the line present and the outgoing commit by the listed identity', () => {
      const f = newLog();
      const r = runLogged(CLEAN, PUSH, POL.balanced, mkHome(file(L(`${CLEAN.k}/`))), f);
      return (r.code === 0 && r.stdout === '' && !readL(f).some((e) => e.test === 'paired-identity')) || `exit ${r.code}, log ${JSON.stringify(readL(f))}`;
    });
    pairCase('GL43c', 'a refused push writes today\'s line: outcome refused, rule 20, test hits and classes, and no pass line', () => {
      const f = newLog();
      const r = runLogged(FX, PUSH, POL.balanced, noFile, f);
      const l = readL(f);
      const e = l[0] || {};
      return (r.code === 0 && r.stdout !== '' && l.length === 1 && e.outcome === 'refused' && e.rule === 20 && e.test === 'hits' && e.classes && typeof e.classes === 'object') || `exit ${r.code}, log ${JSON.stringify(l)}`;
    });
    pairCase('GL48', 'a push refused because its line is not plain writes today\'s line (test hits, classes) and no pass line', () => {
      const f = newLog();
      const r = runLogged(FX, 'git -c color.ui=false push origin main', POL.balanced, withLine, f);
      const l = readL(f);
      const e = l[0] || {};
      return (r.code === 0 && r.stdout !== '' && l.length === 1 && e.outcome === 'refused' && e.rule === 20 && e.test === 'hits' && e.classes && typeof e.classes === 'object') || `exit ${r.code}, log ${JSON.stringify(l)}`;
    });
    pairCase('GL44a', '--explain prints passed with rule 20 and test paired-identity for the allowed push, and writes no log line', () => {
      const f = newLog();
      const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--explain', PUSH, '--agent', 'pusher', '--cwd', FX.dir], { encoding: 'utf8', timeout: 30000, input: 'not read',
        env: envWith({ HOOK_POLICY_FILE: POL.balanced, HOME: withLine, USERPROFILE: withLine, HOOK_DENY_LOG: f }) });
      let j = null; try { j = JSON.parse(r.stdout || ''); } catch (_) { j = null; }
      const p = j && Array.isArray(j.passed) ? j.passed : [];
      return (r.status === 0 && j && j.decision === 'allow' && p.length === 1 && p[0].rule === 20 && p[0].test === 'paired-identity' && !fs.existsSync(f)) || `exit ${r.status}: ${r.stdout} ${r.stderr}`;
    });
    pairCase('GL44b', '--denials counts the pass under its test', () => {
      const f = newLog();
      runLogged(FX, PUSH, POL.balanced, withLine, f);
      const r = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--denials'], { encoding: 'utf8', timeout: 30000, input: 'not read', env: envWith({ HOOK_DENY_LOG: f }) });
      return (r.status === 0 && /passed\s+git-guard rule 20 paired-identity/.test(r.stdout)) || `exit ${r.status}: ${r.stdout} ${r.stderr}`;
    });
    pairCase('GL45', 'the scan run as a CLI on the paired push writes no line', () => {
      const f = newLog();
      const r = sc(FX, [], { home: withLine, log: f });
      return (r.code === 0 && readL(f).length === 0) || `${show(r)}, log ${JSON.stringify(readL(f))}`;
    });
    pairCase('GL46', 'no line of the paired push holds a name, an address, a prefix or a URL', () => {
      const f = newLog();
      runLogged(FX, 'git fetch origin && git push origin main', POL.balanced, withLine, f);
      const raw = fs.existsSync(f) ? fs.readFileSync(f, 'utf8') : '';
      const bad = [A.name, A.email, kk, FX.o, fwd(FX.o), FX.dir].filter((s) => raw.includes(s));
      return (raw.includes('paired-identity') && bad.length === 0) || `log ${JSON.stringify(raw)} holds ${JSON.stringify(bad)}`;
    });
    pairCase('GL49', 'the trailer commit outgoing (ADR 0039 P8a): the allowed push writes exactly one pass line, outcome passed, rule 20, test paired-identity', () => {
      const f = newLog();
      const r = runLogged(trailerFix(), PUSH, POL.balanced, trHome(), f);
      const l = readL(f);
      const e = l[0] || {};
      return (r.code === 0 && r.stdout === '' && l.length === 1 && e.outcome === 'passed' && e.rule === 20 && e.test === 'paired-identity') || `exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(l)}`;
    });
    pjCase('GL55', 'LI\'s trailer commit outgoing (ADR 0039 P8b): the allowed listed push writes no paired-identity line, at each level', () => {
      const bad = [];
      for (const lv of LEVELS) {
        const f = newLog();
        const r = runLogged(liTrailer(), PUSH, polL()[lv], mkHome(ABSENT), f);
        if (!(r.code === 0 && r.stdout === '' && !readL(f).some((e) => e.test === 'paired-identity'))) bad.push(`${lv}: exit ${r.code}, stdout ${r.stdout}, log ${JSON.stringify(readL(f))}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    // ======================================================================================================
    // ADR 0039 P8b, part 2: what the CLI writes (contract sections 5.2 to 5.5, 7 and 9, "Sections 4 and 5").
    // Written before the code exists. Every case runs under a scratch home, with the fixture's policy file at
    // <r>/.claude/hooks/policy.json and HOOK_POLICY_FILE naming it. What the contract leaves open (a refusal's
    // reason, the --denials listing's layout, a notice's wording) is never asserted; what it fixes is: the exit
    // code, the files written or not, the `wrote`, `would write` and `refused` line heads and the last line, and
    // that no output or log line holds a match, a name, an address, a prefix or a literal.
    // ======================================================================================================
    const TODAY8 = (() => { const d = new Date(); return `${d.getFullYear()}${String(d.getMonth() + 1).padStart(2, '0')}${String(d.getDate()).padStart(2, '0')}`; })();
    const POLREL = '.claude/hooks/policy.json';
    const NEVERW = `${'zorb'}${'lat'}`; // a word a never file holds
    const ENTRY = `${'quor'}${'bit'}`; // a privacy.allow literal the tripwire asks about
    const C8 = `ada.vale${AT}corp.internal`;
    const D8 = `bram.hale${AT}corp.internal`;
    const E8 = `cora.wynn${AT}corp.internal`;
    const SESSLINK = `https://${'claude'}.ai/code/session_${'AbC123'}`;
    const FPSHOWN = '~/.claude/privacy-fingerprints.txt';
    const IDSHOWN = '~/.claude/privacy-identities.txt';

    // ---- the fixture's policy file, homes, verdict files, snapshots ----
    const polFile = (fx) => path.join(fx.dir, '.claude', 'hooks', 'policy.json');
    const polObj8 = (level, privacy) => {
      const o = Object.assign({}, HATCHERY_POLICY, { git: Object.assign({}, HATCHERY_POLICY.git, { refusals: level }) });
      if (privacy === undefined) delete o.privacy; else o.privacy = privacy;
      return o;
    };
    const polText8 = (level, privacy) => `${JSON.stringify(polObj8(level, privacy), null, 2)}\n`;
    const S8 = (allow) => polText8('balanced', allow === undefined ? { identities: [PJ_ID] } : { allow, identities: [PJ_ID] });
    const DEFP = () => ({ allow: ['user'], identities: [PJ_ID] });
    const writePol = (fx, text) => { const f = polFile(fx); fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, text); };
    const rd = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch (_) { return null; } };
    const allowOf = (fx) => { try { return JSON.parse(rd(polFile(fx))).privacy.allow; } catch (_) { return null; } };
    const lc = (a) => (a || []).map((e) => String(e).toLowerCase());
    const fpOf = (h) => rd(path.join(h, '.claude', FPFILE));
    const idOf = (h) => rd(path.join(h, '.claude', IDFILE));
    const vList = (h) => { try { return fs.readdirSync(path.join(h, '.claude', VDIR)).sort(); } catch (_) { return []; } };
    const snapOf = (p) => {
      let st;
      try { st = fs.statSync(p); } catch (_) { return `${p}: absent`; }
      if (st.isDirectory()) return `${p}: dir[${fs.readdirSync(p).sort().map((n) => snapOf(path.join(p, n))).join('|')}]`;
      return `${p}: ${fs.readFileSync(p, 'utf8')}`;
    };
    // Everything a run may write: the policy file and the scratch home's .claude directory.
    const stateOf = (fx, h) => `${snapOf(polFile(fx))}\n${snapOf(path.join(h, '.claude'))}`;
    const holds = (r, list) => list.filter((s) => s && `${r.out}\n${r.err}`.toLowerCase().includes(String(s).toLowerCase()));
    const lastLine = (r) => r.out.split('\n').filter(Boolean).pop();
    const headed = (r, head) => r.out.split('\n').filter((l) => l.startsWith(head));
    const sameSet = (got, want) => JSON.stringify([...got].sort()) === JSON.stringify([...want].sort());
    let v8N = 0;
    const vPut = (h, v, name) => {
      const d = path.join(h, '.claude', VDIR);
      fs.mkdirSync(d, { recursive: true });
      const f = path.join(d, name || `${String(v.repoId).slice(0, 7)}-text-${TODAY8}-${++v8N}.json`);
      fs.writeFileSync(f, typeof v === 'string' ? v : JSON.stringify(v, null, 2));
      return f;
    };
    const vHit = (h, over) => Object.assign({ class: h.class, path: h.path, line: h.line, field: h.field, person: h.person, match: h.match, matchHash: h.matchHash,
      verdict: 'allow', reason: 'placeholder', note: null, ownerRuling: null }, over || {});
    const vFile = (id, hits, over) => Object.assign({ t: '2026-12-13T00:00:00Z', repoId: id, range: null, file: null, judge: { agent: 'reviewer', model: 'test' }, hits, applied: null }, over || {});
    const RULING = (answer) => ({ t: '2026-12-13T00:00:01Z', answer, words: 'ok' });
    const OWNER = { verdict: 'owner', reason: null, note: 'unsure' };
    const allowRun = (fx, h, v, extra, o) => sc(fx, ['--allow', v, ...(extra || [])], Object.assign({ home: h, policy: polFile(fx) }, o || {}));
    const ownerRun = (fx, h, lit, words, extra, o) => sc(fx, ['--allow-owner', lit, ...(words === null ? [] : ['--words', words]), ...(extra || [])], Object.assign({ home: h, policy: polFile(fx) }, o || {}));
    const scanRun = (fx, h, args, o) => sc(fx, args || [], Object.assign({ home: h, policy: polFile(fx) }, o || {}));
    // A home for a case: verdicts directory present; never may be DIRF (a directory in the file's place).
    const mkHomeX = (opts) => {
      const ho = Object.assign({ verdicts: {} }, opts || {});
      const neverDir = ho.never === DIRF;
      if (neverDir) delete ho.never;
      const h = mkHome8(ho);
      if (neverDir) fs.mkdirSync(path.join(h, '.claude', 'privacy-never.txt'));
      return h;
    };

    // The judge's form of a fixture under a policy text (written first) and a home: { id, hits }.
    const judged = (fx, level, privacy, homeOpts, extraArgs) => {
      writePol(fx, polText8(level, privacy));
      const h = mkHomeX(homeOpts);
      const x = jf(fx, ['0', ...(extraArgs || [])], { policy: polFile(fx), home: h });
      return { id: x.o && x.o.repoId, hits: x.o ? x.o.hits : [], r: x.r };
    };
    const hitOf = (j, cls, p) => j.hits.find((h) => h.class === cls && (p === undefined || h.path === p));
    // A fresh home and verdict file for a fixture b = { fx, id, ... }: the policy file reset, then the verdict written.
    const prep = (b, o) => {
      const x = o || {};
      const priv = x.privacy === undefined ? DEFP() : (x.privacy === null ? undefined : x.privacy);
      writePol(b.fx, x.polText || polText8(x.level || 'balanced', priv));
      const h = mkHomeX(x.home);
      const v = vPut(h, vFile(x.repoId || b.id, x.hits ? x.hits(b) : bal3(b), x.over));
      return { h, v };
    };

    // ---- fixtures ----
    // bal: an outgoing commit by the listed identity adding an address, a home path and a host name, in three files.
    const bal = once(() => {
      const fx = mkFix('w8-bal', [{ who: PJ_ID, files: { 'notes.txt': file(`mail ${B.email}`), 'd.txt': file(`see ${HOMEPATH}/x`), 'h.txt': file(`on ${HOSTTOK} today`) } }]);
      const j = judged(fx, 'balanced', DEFP());
      return { fx, id: j.id, email: hitOf(j, 'email'), home: hitOf(j, 'home'), host: hitOf(j, 'host'), n: j.hits.length };
    });
    const bal3 = (b) => [vHit(b.email), vHit(b.home), vHit(b.host)];
    const bal3Run = (o, extra, ro) => { const b = bal(); const p = prep(b, o); const r = allowRun(b.fx, p.h, p.v, extra, ro); return { b, p, r }; };
    // rich: four addresses, a home path, a host name, a never word, a key shape, a session link and an over-long address.
    const rich = once(() => {
      const long = `${'x'.repeat(90)}${AT}corp.internal`;
      const fx = mkFix('w8-rich', [{ who: PJ_ID, files: {
        'notes.txt': file(`mail ${B.email}`, `mail ${C8}`, `mail ${D8}`, `mail ${E8}`), 'd.txt': file(`see ${HOMEPATH}/x`), 'h.txt': file(`on ${HOSTTOK} today`),
        'w.txt': file(`the ${NEVERW} here`), 'k.txt': file(`token ${KEY}`), 's.txt': file(`see ${SESSLINK}`), 'l.txt': file(`mail ${long}`) } }]);
      const j = judged(fx, 'balanced', DEFP(), { never: `${NEVERW}\n` });
      const em = j.hits.filter((h) => h.class === 'email' && h.path === 'notes.txt').sort((x, y) => x.line - y.line);
      return { fx, id: j.id, em, home: hitOf(j, 'home', 'd.txt'), host: hitOf(j, 'host', 'h.txt'), word: hitOf(j, 'word'), secret: hitOf(j, 'secret'),
        session: hitOf(j, 'session'), long: j.hits.find((h) => h.path === 'l.txt'), n: j.hits.length };
    });
    // unl: the author and committer A, which no list holds: identity hits at balanced and broad, email hits under an empty list.
    const unl = once(() => {
      const fx = mkFix('w8-unl', [{ who: A }]);
      const id = judged(fx, 'broad', DEFP());
      const em = judged(fx, 'broad', { allow: ['user'], identities: [] });
      return { fx, id: id.id, ident: id.hits.find((h) => h.class === 'identity' && h.field === 'author'), emailF: em.hits.find((h) => h.class === 'email' && h.field === 'author') };
    });

    // ---- --allow, balanced: the three entries (PJ50 to PJ54) ----
    pjCase('PJ50a', '--allow at balanced, an email, a home and a host hit: exit 0, and privacy.allow gains the address and keeps the default entry', () => {
      const { b, r } = bal3Run();
      const a = allowOf(b.fx);
      return (b.n === 3 && r.code === 0 && Array.isArray(a) && a.includes('user') && lc(a).includes(B.email)) || `${show(r)}; allow ${JSON.stringify(a)}`;
    });
    pjCase('PJ50b', '--allow at balanced: the fingerprints file gains one line for the home hit and one for the host hit, each with the repoId, the path and the matchHash, and reads back clean', () => {
      const { b, p, r } = bal3Run();
      const f = SCAN.fingerprintLines(fpOf(p.h) || '');
      const got = f.lines.map((l) => `${l.repoId} ${l.cls} ${l.path} ${l.hash}`);
      const want = [`${b.id} home d.txt ${b.home.matchHash}`, `${b.id} host h.txt ${b.host.matchHash}`];
      return (r.code === 0 && f.malformed.length === 0 && sameSet(got, want)) || `${show(r)}; lines ${JSON.stringify(got)}`;
    });
    pjCase('PJ50c', '--allow at balanced: the verdict file\'s applied lists the address once, two fingerprints and no identity', () => {
      const { p, r } = bal3Run();
      const ap = (() => { try { return JSON.parse(rd(p.v)).applied; } catch (_) { return null; } })();
      return (r.code === 0 && ap && Array.isArray(ap.literals) && ap.literals.length === 1 && lc(ap.literals).includes(B.email) && Array.isArray(ap.fingerprints) &&
        ap.fingerprints.length === 2 && Array.isArray(ap.identities) && ap.identities.length === 0) || `${show(r)}; applied ${JSON.stringify(ap)}`;
    });
    pjCase('PJ50d', '--allow at balanced: the default form exits 1 before and 0 after', () => {
      const b = bal();
      const p = prep(b);
      const before = scanRun(b.fx, p.h);
      const r = allowRun(b.fx, p.h, p.v);
      const after = scanRun(b.fx, p.h);
      return (before.code === 1 && r.code === 0 && after.code === 0) || `before ${show(before)}; allow ${show(r)}; after ${show(after)}`;
    });
    pjCase('PJ50e', '--allow at balanced: the output is one wrote line for each entry with its class, place and target, then the last line, and holds no match', () => {
      const { r } = bal3Run();
      const want = ['wrote email notes.txt:1: privacy.allow', `wrote home d.txt:1: ${FPSHOWN}`, `wrote host h.txt:1: ${FPSHOWN}`, 'privacy-scan: 3 written, 0 refused'];
      const got = r.out.split('\n').filter(Boolean);
      const leaked = holds(r, [B.email, HOMEPATH, HOSTTOK]);
      return (r.code === 0 && sameSet(got, want) && leaked.length === 0) || `${show(r)}; leaked ${JSON.stringify(leaked)}`;
    });
    pjCase('PJ51a', '--allow --dry-run: three would write lines, exit 0, and no file changed (the policy, the home, the verdict file with applied null)', () => {
      const b = bal();
      const p = prep(b);
      const before = stateOf(b.fx, p.h);
      const r = allowRun(b.fx, p.h, p.v, ['--dry-run']);
      const want = ['would write email notes.txt:1: privacy.allow', `would write home d.txt:1: ${FPSHOWN}`, `would write host h.txt:1: ${FPSHOWN}`];
      const got = r.out.split('\n').filter(Boolean);
      const wouldOk = want.every((l) => got.includes(l)) && headed(r, 'would write ').length === 3 && headed(r, 'wrote ').length === 0;
      return (r.code === 0 && wouldOk && before === stateOf(b.fx, p.h) && holds(r, [B.email, HOMEPATH, HOSTTOK]).length === 0) || `${show(r)}; state changed ${before !== stateOf(b.fx, p.h)}`;
    });
    pjCase('PJ51b', '--allow --dry-run with one entry refused: exit 1, a would write line for the other, a refused line, and no file changed', () => {
      const b = rich();
      const p = prep(b, { home: { never: `${NEVERW}\n` }, hits: () => [vHit(b.em[0]), vHit(b.word)] });
      const before = stateOf(b.fx, p.h);
      const r = allowRun(b.fx, p.h, p.v, ['--dry-run']);
      return (r.code === 1 && headed(r, 'would write email notes.txt:1:').length === 1 && headed(r, 'refused word w.txt:1:').length === 1 && before === stateOf(b.fx, p.h)) || show(r);
    });
    pjCase('PJ52', '--allow run a second time: exit 0, and nothing is appended twice (the policy file and the fingerprints file are as the first run left them)', () => {
      const b = bal();
      const p = prep(b);
      const one = allowRun(b.fx, p.h, p.v);
      const pol1 = rd(polFile(b.fx));
      const fp1 = fpOf(p.h);
      const two = allowRun(b.fx, p.h, p.v);
      return (one.code === 0 && two.code === 0 && pol1 === rd(polFile(b.fx)) && fp1 === fpOf(p.h) && lc(allowOf(b.fx)).filter((e) => e === B.email).length === 1) || `${show(one)} / ${show(two)}`;
    });
    pjCase('PJ53a', 'a policy file that sets no privacy.allow: the list written is the default list and the address', () => {
      const { b, r } = bal3Run({ privacy: { identities: [PJ_ID] } });
      return (r.code === 0 && JSON.stringify(lc(allowOf(b.fx))) === JSON.stringify(['user', B.email])) || `${show(r)}; allow ${JSON.stringify(allowOf(b.fx))}`;
    });
    pjCase('PJ53b', 'a policy file that sets no privacy key: the list written is the default list and the address', () => {
      const { b, r } = bal3Run({ privacy: null });
      return (r.code === 0 && JSON.stringify(lc(allowOf(b.fx))) === JSON.stringify(['user', B.email])) || `${show(r)}; allow ${JSON.stringify(allowOf(b.fx))}`;
    });
    const pretty = (t) => { try { return `${JSON.stringify(JSON.parse(t), null, 2)}\n` === t; } catch (_) { return false; } };
    pjCase('PJ54a', 'a policy file in a compact layout: after --allow it loads (the default form passes), holds the entry, and is two-space indented with LF and one final newline', () => {
      const b = bal();
      const p = prep(b, { polText: JSON.stringify(polObj8('balanced', DEFP())) });
      const r = allowRun(b.fx, p.h, p.v);
      const t = rd(polFile(b.fx));
      return (r.code === 0 && pretty(t) && lc(allowOf(b.fx)).includes(B.email) && scanRun(b.fx, p.h).code === 0) || `${show(r)}; policy ${JSON.stringify(t)}`;
    });
    pjCase('PJ54b', 'a policy file with CRLF and a four-space indent: the first write leaves it two-space indented, LF only', () => {
      const b = bal();
      const p = prep(b, { polText: JSON.stringify(polObj8('balanced', DEFP()), null, 4).replace(/\n/g, '\r\n') });
      const r = allowRun(b.fx, p.h, p.v);
      const t = rd(polFile(b.fx));
      return (r.code === 0 && t !== null && !t.includes('\r') && pretty(t)) || `${show(r)}; policy ${JSON.stringify(t)}`;
    });

    // ---- --allow, balanced: what it refuses (PJ55) ----
    // Each case: the verdict holds the address in notes.txt line 1 (written) and one hit that is refused. The run exits 1,
    // prints a refused line with the class and place and never a match, writes the first entry and not the second.
    const alt = (h, match) => vHit(h, { match, matchHash: hash16(match) });
    const refuseCase = (id, label, mk, o) => pjCase(id, label, () => {
      const b = rich();
      const bad = mk(b);
      const p = prep(b, Object.assign({ home: { never: `${NEVERW}\n` }, hits: () => [vHit(b.em[0]), ...bad.hits] }, o || {}));
      for (const [n, v] of Object.entries(bad.others || {})) vPut(p.h, v, n);
      const r = allowRun(b.fx, p.h, p.v);
      const a = lc(allowOf(b.fx));
      const fp = fpOf(p.h) || '';
      const notWritten = !a.includes(String(bad.match).toLowerCase()) && (bad.hash === null || !fp.includes(bad.hash));
      const leaked = holds(r, [B.email, bad.match]);
      return (r.code === 1 && headed(r, `refused ${bad.cls} ${bad.place}:`).length === 1 && lastLine(r) === 'privacy-scan: 1 written, 1 refused' && a.includes(B.email) &&
        notWritten && leaked.length === 0) || `${show(r)}; allow ${JSON.stringify(a)}; leaked ${JSON.stringify(leaked)}`;
    });
    const refEmail = (b, over) => ({ hits: [vHit(b.em[1], over)], cls: 'email', place: 'notes.txt:2', match: (over && over.match) || b.em[1].match, hash: (over && over.matchHash) || b.em[1].matchHash });
    refuseCase('PJ55a', 'refused at balanced: a word hit', (b) => ({ hits: [vHit(b.word)], cls: 'word', place: 'w.txt:1', match: b.word.match, hash: b.word.matchHash }));
    refuseCase('PJ55b', 'refused: a secret hit', (b) => ({ hits: [vHit(b.secret)], cls: 'secret', place: 'k.txt:1', match: b.secret.match, hash: null }));
    refuseCase('PJ55c', 'refused: a session hit', (b) => ({ hits: [vHit(b.session)], cls: 'session', place: 's.txt:1', match: b.session.match, hash: b.session.matchHash }));
    refuseCase('PJ55d', 'refused: an email hit whose match is a host token, not an address', (b) => refEmail(b, { match: HOSTTOK, matchHash: hash16(HOSTTOK) }));
    refuseCase('PJ55e', 'refused: an email hit whose match is a key shape', (b) => refEmail(b, { match: KEY, matchHash: hash16(KEY) }));
    refuseCase('PJ55f', 'refused: a matchHash that is another match\'s', (b) => refEmail(b, { matchHash: hash16('another match') }));
    refuseCase('PJ55g', 'refused: an address longer than the cap (match clipped with three dots)', (b) => ({ hits: [vHit(b.long)], cls: 'email', place: 'l.txt:1', match: b.long.match, hash: b.long.matchHash }));
    needUser('PJ55h', () => refuseCase('PJ55h', 'refused at balanced: a home hit whose match holds this machine\'s user name', (b) => {
      const m = `C:/Us${'ers'}/${osUser()}/x`;
      return { hits: [alt(b.home, m)], cls: 'home', place: 'd.txt:1', match: m, hash: hash16(m) };
    }));
    refuseCase('PJ55i', 'refused: a host hit whose match holds a never-file line', (b) => {
      const m = `host-${NEVERW}-1`;
      return { hits: [alt(b.host, m)], cls: 'host', place: 'h.txt:1', match: m, hash: hash16(m) };
    });
    refuseCase('PJ55q', 'refused: a home hit whose path holds a control character (a fingerprint line cannot hold it)', (b) => ({ hits: [vHit(b.home, { path: 'd.txt\u0001' })], cls: 'home', place: 'd.txt\u0001:1', match: b.home.match, hash: b.home.matchHash }));
    const other8 = (b, verdict) => ({ '0000000-text-20261201-1.json': vFile(b.id, [vHit(b.em[1], verdict)]) });
    refuseCase('PJ55j', 'refused: another verdict file names the same key with owner and no ruling', (b) => Object.assign(refEmail(b), { others: other8(b, OWNER) }));
    refuseCase('PJ55k', 'refused: another verdict file names the same key with fix and no ruling', (b) => Object.assign(refEmail(b), { others: other8(b, { verdict: 'fix', reason: null, note: 'replace' }) }));
    pjCase('PJ55l', 'written: the same key in another verdict file with owner and a lift ruling: both addresses are written', () => {
      const b = rich();
      const p = prep(b, { home: { never: `${NEVERW}\n` }, hits: () => [vHit(b.em[0]), vHit(b.em[1])] });
      vPut(p.h, vFile(b.id, [vHit(b.em[1], Object.assign({ ownerRuling: RULING('lift') }, OWNER))]), '0000000-text-20261201-1.json');
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 0 && lc(allowOf(b.fx)).includes(B.email) && lc(allowOf(b.fx)).includes(C8) && lastLine(r) === 'privacy-scan: 2 written, 0 refused') || `${show(r)}; allow ${JSON.stringify(allowOf(b.fx))}`;
    });
    pjCase('PJ55m', 'refused: the binding rule reads another verdict file whatever its time: an owner file with an old t and one with a later t both bind', () => {
      const bad = [];
      for (const t of ['2001-01-01T00:00:00Z', '2099-01-01T00:00:00Z']) {
        const b = rich();
        const p = prep(b, { home: { never: `${NEVERW}\n` }, hits: () => [vHit(b.em[1])] });
        vPut(p.h, vFile(b.id, [vHit(b.em[1], OWNER)], { t }), '0000000-text-20261201-1.json');
        const r = allowRun(b.fx, p.h, p.v);
        if (!(r.code === 1 && headed(r, 'refused email notes.txt:2:').length === 1 && !lc(allowOf(b.fx)).includes(C8))) bad.push(`${t}: ${show(r)}`);
      }
      return bad.length === 0 || bad.join('; ');
    });
    pjCase('PJ55n', 'a verdict whose repoId is another repository\'s: every entry refused, nothing written', () => {
      const b = bal();
      const p = prep(b, { repoId: '2'.repeat(40) });
      const before = stateOf(b.fx, p.h);
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 1 && headed(r, 'refused ').length === 3 && lastLine(r) === 'privacy-scan: 0 written, 3 refused' && before === stateOf(b.fx, p.h)) || show(r);
    });
    pjCase('PJ55o', 'refused at balanced: an identity hit (author), nothing written, and no name or address in the output', () => {
      const b = unl();
      const p = prep(b, { level: 'balanced', hits: () => [vHit(b.ident)] });
      const before = stateOf(b.fx, p.h);
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 1 && headed(r, 'refused identity author:').length === 1 && idOf(p.h) === null && before === stateOf(b.fx, p.h) && holds(r, [A.name, A.email]).length === 0) || show(r);
    });
    pjCase('PJ55p', 'refused at balanced: an email hit with field author (an empty identities list), nothing written', () => {
      const b = unl();
      const p = prep(b, { level: 'balanced', privacy: { allow: ['user'], identities: [] }, hits: () => [vHit(b.emailF)] });
      const before = stateOf(b.fx, p.h);
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 1 && headed(r, 'refused email author:').length === 1 && before === stateOf(b.fx, p.h) && holds(r, [A.name, A.email]).length === 0) || show(r);
    });

    // ---- --allow: what is passed over, and strict (PJ56, PJ57) ----
    pjCase('PJ56a', 'passed over, exit 0: an owner hit ruled keep, an allow ruled keep and a fix with no ruling are not written; an owner hit ruled lift is', () => {
      const b = rich();
      const p = prep(b, { home: { never: `${NEVERW}\n` }, hits: () => [vHit(b.em[0], Object.assign({ ownerRuling: RULING('lift') }, OWNER)),
        vHit(b.em[1], Object.assign({ ownerRuling: RULING('keep') }, OWNER)), vHit(b.em[2], { ownerRuling: RULING('keep') }), vHit(b.em[3], { verdict: 'fix', reason: null, note: 'replace' })] });
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 0 && JSON.stringify(lc(allowOf(b.fx))) === JSON.stringify(['user', B.email]) && lastLine(r) === 'privacy-scan: 1 written, 0 refused') || `${show(r)}; allow ${JSON.stringify(allowOf(b.fx))}`;
    });
    pjCase('PJ56b', 'written: a fix hit and an owner hit, each ruled lift, are written like an allow', () => {
      const b = rich();
      const p = prep(b, { home: { never: `${NEVERW}\n` }, hits: () => [vHit(b.em[1], { verdict: 'fix', reason: null, note: 'replace', ownerRuling: RULING('lift') }), vHit(b.em[2], Object.assign({ ownerRuling: RULING('lift') }, OWNER))] });
      const r = allowRun(b.fx, p.h, p.v);
      const a = lc(allowOf(b.fx));
      return (r.code === 0 && a.includes(C8) && a.includes(D8)) || `${show(r)}; allow ${JSON.stringify(allowOf(b.fx))}`;
    });
    pjCase('PJ57a', 'at strict: an allow with no ruling is refused, nothing written', () => {
      const b = bal();
      const p = prep(b, { level: 'strict', hits: () => [vHit(b.email)] });
      const before = stateOf(b.fx, p.h);
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 1 && headed(r, 'refused email notes.txt:1:').length === 1 && before === stateOf(b.fx, p.h)) || show(r);
    });
    pjCase('PJ57b', 'at strict: an allow with a lift ruling is written', () => {
      const b = bal();
      const p = prep(b, { level: 'strict', hits: () => [vHit(b.email, { ownerRuling: RULING('lift') })] });
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 0 && lc(allowOf(b.fx)).includes(B.email)) || `${show(r)}; allow ${JSON.stringify(allowOf(b.fx))}`;
    });

    // ---- --allow: exit 2 writes nothing, and every read is checked before the first write (PJ58, PJ59) ----
    // Each case first runs the valid verdict as a dry run, which must exit 0 (so a usage error is not the answer to
    // everything), then the faulty run; the faulty run exits 2 and the policy file and the home are as they were.
    const exit2 = (id, label, setup) => pjCase(id, label, () => {
      const b = bal();
      const c = prep(b);
      const ctl = allowRun(b.fx, c.h, c.v, ['--dry-run']);
      if (!(ctl.code === 0 && headed(ctl, 'would write ').length === 3)) return `control: ${show(ctl)}`;
      const p = prep(b, setup.prep);
      const run = setup.run(b, p);
      const fx = run.fx || b.fx;
      const before = stateOf(fx, p.h);
      const r = sc(fx, run.args, { home: p.h, policy: run.policy || polFile(fx) });
      return (r.code === 2 && before === stateOf(fx, p.h) && holds(r, [B.email, HOMEPATH, HOSTTOK]).length === 0) || `${show(r)}; state changed ${before !== stateOf(fx, p.h)}`;
    });
    const mutate = (p, f) => { const v = JSON.parse(rd(p.v)); f(v); fs.writeFileSync(p.v, JSON.stringify(v, null, 2)); };
    exit2('PJ58a', 'exit 2, nothing written: a verdict file outside ~/.claude/git-guard-verdicts', { run: (b, p) => {
      const d = path.join(scratch, 'pj8-outside-v'); fs.mkdirSync(d, { recursive: true });
      const f = path.join(d, path.basename(p.v)); fs.copyFileSync(p.v, f);
      return { args: ['--allow', f] };
    } });
    exit2('PJ58b', 'exit 2, nothing written: a verdict file that is not JSON', { run: (b, p) => { fs.writeFileSync(p.v, 'not json'); return { args: ['--allow', p.v] }; } });
    exit2('PJ58c', 'exit 2, nothing written: a hit that lacks the key field', { run: (b, p) => { mutate(p, (v) => { delete v.hits[0].field; }); return { args: ['--allow', p.v] }; } });
    exit2('PJ58d', 'exit 2, nothing written: another file of the verdicts directory that is not JSON', { run: (b, p) => { vPut(p.h, 'not json', '0000000-text-20261201-1.json'); return { args: ['--allow', p.v] }; } });
    exit2('PJ58e', 'exit 2, nothing written: HOOK_POLICY_FILE naming a copy of the policy outside <r>', { run: (b, p) => {
      const f = path.join(scratch, 'pj8-policy-copy.json'); fs.copyFileSync(polFile(b.fx), f);
      return { args: ['--allow', p.v], policy: f };
    } });
    exit2('PJ58f', 'exit 2, nothing written: a shallow clone (no repoId)', { run: (b, p) => {
      const s = shallowFix();
      writePol(s, polText8('balanced', DEFP()));
      return { fx: s, args: ['--allow', p.v], policy: polFile(s) };
    } });
    exit2('PJ58g', 'exit 2, nothing written: --allow with a ref', { run: (b, p) => ({ args: ['--allow', p.v, 'HEAD'] }) });
    exit2('PJ58h', 'exit 2, nothing written: --allow with --json', { run: (b, p) => ({ args: ['--allow', p.v, '--json'] }) });
    exit2('PJ58i', 'exit 2, nothing written: the fingerprints file a directory', { prep: { home: { fp: DIRF } }, run: (b, p) => ({ args: ['--allow', p.v] }) });
    exit2('PJ58j', 'exit 2, nothing written: a repoId that is not a sha', { run: (b, p) => { mutate(p, (v) => { v.repoId = 'not-a-sha'; }); return { args: ['--allow', p.v] }; } });
    exit2('PJ58k', 'exit 2, nothing written: hits that is not a list', { run: (b, p) => { mutate(p, (v) => { v.hits = {}; }); return { args: ['--allow', p.v] }; } });
    exit2('PJ58l', 'exit 2, nothing written: a verdict file that does not exist', { run: (b, p) => ({ args: ['--allow', `${p.v}.missing`] }) });
    exit2('PJ58m', 'exit 2, nothing written: a policy file that does not parse', { run: (b, p) => { writePol(b.fx, '{ not json'); return { args: ['--allow', p.v] }; } });
    exit2('PJ58n', 'exit 2, nothing written: --allow beside --allow-owner', { run: (b, p) => ({ args: ['--allow', p.v, '--allow-owner', ENTRY, '--words', 'ok'] }) });
    exit2('PJ58o', 'exit 2, nothing written: --dry-run beside --allow-owner (an option of the other mode)', { run: (b, p) => ({ args: ['--allow-owner', ENTRY, '--words', 'ok', '--dry-run'] }) });
    // The address is the first entry and would be written first: an unreadable file the later entries need stops it.
    exit2('PJ59a', 'exit 2, the first entry not written either: the never file a directory', { prep: { home: { never: DIRF } }, run: (b, p) => ({ args: ['--allow', p.v] }) });
    // PJ59b flipped by the owner's re-answer of 2026-12-14: --allow writes no field's entry, so it reads no identities file;
    // one a directory stops nothing, the address is written and the identity refused.
    pjCase('PJ59b', 'the identities file a directory, a verdict holding the address and an identity (broad): the address written, the identity refused, exit 1', () => {
      const b = bal();
      const p = prep(b, { level: 'broad', home: { ids: DIRF }, hits: (x) => [vHit(x.email), vHit(unl().ident)] });
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 1 && headed(r, 'wrote email ').length === 1 && headed(r, 'refused identity author:').length === 1 && lc(allowOf(b.fx)).includes(B.email.toLowerCase())) || show(r);
    });

    // ---- fixtures with a tracked policy file: addCommits writes and commits files, trip builds a range ----
    const addCommits = (fx, commits) => {
      for (const c of commits) {
        for (const [rel, text] of Object.entries(c.files || {})) { const f = path.join(fx.dir, ...rel.split('/')); fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, text); }
        gq(fx.dir, ['add', '-A']);
        const au = c.author || c.who || PJ_ID;
        const cm = c.committer || c.who || PJ_ID;
        const env = Object.assign({}, process.env, { GIT_AUTHOR_NAME: au.name, GIT_AUTHOR_EMAIL: au.email, GIT_COMMITTER_NAME: cm.name, GIT_COMMITTER_EMAIL: cm.email });
        gq(fx.dir, ['commit', '-q', '--allow-empty', '-m', c.msg || 'change'], PJ_ID, env);
      }
      fx.sha = gq(fx.dir, ['rev-parse', 'HEAD']);
      return fx;
    };
    // A repository whose policy file is tracked: o.base is a policy text pushed with the base (absent: no file),
    // and each o.commits entry is an outgoing commit { policy } or { files }; fx.shas holds their shas.
    const trip = (name, o) => {
      const fx = mkFix(`t8-${name}`, []);
      if (o.base !== undefined) { addCommits(fx, [{ who: PJ_ID, msg: 'policy', files: { [POLREL]: o.base } }]); gq(fx.dir, ['push', '-q', 'origin', 'main']); }
      fx.shas = [];
      for (const c of o.commits) { addCommits(fx, [{ who: PJ_ID, msg: c.msg || 'change', files: c.files || { [POLREL]: c.policy } }]); fx.shas.push(fx.sha); }
      return fx;
    };

    // ---- --allow at broad (PJ49d, PJ60 to PJ64) ----
    if (selected('PJ49d') && !sha256Fix()) { skipped++; noteGroup('PJ49d'); process.stdout.write('SKIP PJ49d git cannot make a SHA-256 repository here\n'); } else {
      pjCase('PJ49d', '--allow on the home hits of a SHA-256 repository writes the fingerprint lines with the 64-digit id, and the scan then passes', () => {
        const fx = sha256Fix();
        const j = judged(fx, 'balanced', DEFP(), undefined, ['--no-remote']);
        const homes = j.hits.filter((h) => h.class === 'home');
        const p = prep({ fx, id: j.id }, { hits: () => homes.map((h) => vHit(h)) });
        const r = allowRun(fx, p.h, p.v);
        const f = SCAN.fingerprintLines(fpOf(p.h) || '');
        const after = scanRun(fx, p.h, ['--json', '--no-remote']);
        return (/^[0-9a-f]{64}$/.test(j.id) && homes.length === 2 && r.code === 0 && f.lines.length === 2 && f.lines.every((l) => l.repoId === j.id) && after.code === 0) ||
          `${show(r)}; lines ${JSON.stringify(f)}; after ${show(after)}`;
      });
    }
    needUser('PJ60', () => pjCase('PJ60', '--allow at broad on a word hit of this machine\'s user name: a fingerprint line with class word, the path and the hash, and the scan then passes at broad', () => {
      const u = osUser();
      const fx = mkFix('w8-word', [{ who: PJ_ID, files: { 'w.txt': `by ${u} today\n` } }]);
      const j = judged(fx, 'broad', DEFP());
      const h = hitOf(j, 'word');
      const p = prep({ fx, id: j.id }, { level: 'broad', hits: () => [vHit(h)] });
      const before = scanRun(fx, p.h);
      const r = allowRun(fx, p.h, p.v);
      const f = SCAN.fingerprintLines(fpOf(p.h) || '');
      const l = f.lines[0];
      const after = scanRun(fx, p.h);
      return (h && before.code === 1 && r.code === 0 && f.lines.length === 1 && l.cls === 'word' && l.path === 'w.txt' && l.hash === hash16(u) && after.code === 0 &&
        headed(r, `wrote word w.txt:1: ${FPSHOWN}`).length === 1 && holds(r, [u]).length === 0) || `${show(r)}; before ${before.code}, after ${after.code}, lines ${JSON.stringify(f.lines)}`;
    }));
    // PJ61 to PJ63 flipped by the owner's re-answer of 2026-12-14 ("Take the critic's"): a field is never the judge's, so
    // --allow refuses a field's entry at every level, broad included, and writes no line of the identities file. Each case
    // keeps its fixture and asserts the refusal, nothing written, and no name or address in the output.
    const fieldRefused = (r, fx, h, before, head) => (r.code === 1 && headed(r, head || 'refused identity author:').length === 1 &&
      lastLine(r) === 'privacy-scan: 0 written, 1 refused' && idOf(h) === before.ids && stateOf(fx, h) === before.state && holds(r, [A.name, A.email]).length === 0) ||
      `${show(r)}; file ${JSON.stringify(idOf(h))}`;
    const snap = (fx, h) => ({ ids: idOf(h), state: stateOf(fx, h) });
    const identRun = (o) => {
      const b = unl();
      const p = prep(b, Object.assign({ level: 'broad', hits: () => [vHit(b.ident)] }, o || {}));
      const before = snap(b.fx, p.h);
      return { b, p, before, r: allowRun(b.fx, p.h, p.v) };
    };
    pjCase('PJ61a', '--allow at broad on an identity hit: refused, no line in the identities file, privacy.allow unchanged', () => {
      const { b, p, before, r } = identRun();
      const e = fieldRefused(r, b.fx, p.h, before);
      return (e === true && idOf(p.h) === null && lc(allowOf(b.fx)).join() === 'user') || `${e}; file ${JSON.stringify(idOf(p.h))}, allow ${JSON.stringify(allowOf(b.fx))}`;
    });
    pjCase('PJ61b', '--allow at broad on an identity hit: the output is one refused line naming the field, and holds no name, address, prefix or URL', () => {
      const { b, r } = identRun();
      const leaked = holds(r, [A.name, A.email, b.fx.k, b.fx.k2, fwd(b.fx.o), fwd(b.fx.o2), b.fx.dir, fwd(b.fx.dir)]);
      return (r.code === 1 && r.out.split('\n').filter(Boolean).length === 2 && headed(r, 'refused identity author: a field\'s hit has no entry').length === 1 && leaked.length === 0) ||
        `${show(r)}; leaked ${JSON.stringify(leaked)}`;
    });
    pjCase('PJ61c', '--allow at broad on an identity hit: git push origin main is refused by rule 20 before and after, with no paired-identity pass line', () => {
      const b = unl();
      const p = prep(b, { level: 'broad', hits: () => [vHit(b.ident)] });
      const before = runLogged(b.fx, PUSH, polFile(b.fx), p.h, newLog());
      const r = allowRun(b.fx, p.h, p.v);
      const f2 = newLog();
      const after = runLogged(b.fx, PUSH, polFile(b.fx), p.h, f2);
      const l = readL(f2);
      return (before.stdout !== '' && r.code === 1 && after.stdout !== '' && !l.some((e) => e.test === 'paired-identity')) ||
        `before ${before.stdout}; ${show(r)}; after ${after.stdout}; log ${JSON.stringify(l)}`;
    });
    pjCase('PJ61d', '--allow at broad on an identity hit: the verdict file\'s applied stays null', () => {
      const { p, r } = identRun();
      const v = (() => { try { return JSON.parse(rd(p.v)); } catch (_) { return null; } })();
      return (r.code === 1 && v && v.applied === null) || `${show(r)}; applied ${JSON.stringify(v && v.applied)}`;
    });
    // The P9 part 2 review, 2-5: the field's refusal comes before the strict test, so a lift ruling cannot carry it.
    pjCase('PJ61e', '--allow at strict on an identity hit with the owner\'s lift ruling: refused as a field\'s hit, nothing written', () => {
      const { b, p, before, r } = identRun({ level: 'strict', hits: (x) => [vHit(x.ident, { ownerRuling: RULING('lift') })] });
      const e = fieldRefused(r, b.fx, p.h, before);
      return (e === true && headed(r, 'refused identity author: a field\'s hit has no entry').length === 1 && idOf(p.h) === null) || `${e}; ${show(r)}`;
    });
    pjCase('PJ62', '--allow at broad under an empty identities list, an email hit with field author: refused, nothing in the identities file or privacy.allow, and the scan still finds it', () => {
      const b = unl();
      const p = prep(b, { level: 'broad', privacy: { allow: ['user'], identities: [] }, hits: () => [vHit(b.emailF)] });
      const before = snap(b.fx, p.h);
      const r = allowRun(b.fx, p.h, p.v);
      const after = scanRun(b.fx, p.h);
      const e = fieldRefused(r, b.fx, p.h, before, 'refused email author:');
      return (e === true && lc(allowOf(b.fx)).join() === 'user' && after.code === 1) || `${e}; after ${after.code}`;
    });
    // PJ63: the shapes the identities writer read (a name of three words, a line already there, two push URLs, an unread
    // URL, --remote, a directory holding @, no remote, a control character) are each refused alike, nothing written.
    const twoUrl = once(() => {
      const fx = mkFix('w8-two', [{ who: A }]);
      gq(fx.dir, ['config', '--add', 'remote.origin.pushurl', fx.o]);
      gq(fx.dir, ['config', '--add', 'remote.origin.pushurl', fx.o2]);
      const j = judged(fx, 'broad', DEFP());
      return { fx, id: j.id, ident: j.hits.find((h) => h.class === 'identity' && h.field === 'author') };
    });
    const fieldCase = (id, label, mk) => pjCase(id, `${label}: refused at broad, no line written`, () => {
      const x = mk();
      const p = prep({ fx: x.fx, id: x.id }, Object.assign({ level: 'broad', hits: () => [vHit(x.hit)] }, x.prep || {}));
      const before = snap(x.fx, p.h);
      if (x.twice) allowRun(x.fx, p.h, p.v, x.extra);
      const r = allowRun(x.fx, p.h, p.v, x.extra);
      return fieldRefused(r, x.fx, p.h, before);
    });
    const judgedIdent = (name, who, dirOf, tweak) => {
      const fx = mkFix(name, [{ who }], dirOf);
      if (tweak) tweak(fx);
      const j = judged(fx, 'broad', DEFP());
      return { fx, id: j.id, hit: hitOf(j, 'identity') };
    };
    fieldCase('PJ63a', 'an identity of three words', () => judgedIdent('w8-three', THREE));
    fieldCase('PJ63b', 'the same verdict run twice', () => { const b = unl(); return { fx: b.fx, id: b.id, hit: b.ident, twice: true }; });
    fieldCase('PJ63c', 'a line already in the identities file (the same three values)', () => {
      const b = unl();
      return { fx: b.fx, id: b.id, hit: b.ident, prep: { home: { ids: `${b.fx.k}/\t${A.name}   ${A.email.toUpperCase()}\n` } } };
    });
    fieldCase('PJ63d', 'origin with two push URLs', () => { const b = twoUrl(); return { fx: b.fx, id: b.id, hit: b.ident }; });
    fieldCase('PJ63e', 'origin with two push URLs, one of them unread', () => judgedIdent('w8-unread', A, undefined, (fx) => {
      gq(fx.dir, ['config', '--add', 'remote.origin.pushurl', fx.o]);
      gq(fx.dir, ['config', '--add', 'remote.origin.pushurl', `${fwd(fx.o)}/../${path.basename(fx.o)}`]);
    }));
    fieldCase('PJ63f', '--remote other', () => Object.assign(judgedIdent('w8-other', A, undefined, (fx) => gq(fx.dir, ['remote', 'add', 'other', fx.o2])), { extra: ['--remote', 'other'] }));
    fieldCase('PJ63g', 'origin at a bare directory whose name holds @', () => judgedIdent('w8-at', A, path.join(scratch, 'pj-w8-atd', `x${AT}y.git`)));
    fieldCase('PJ63h', 'no named remote', () => {
      const x = judgedIdent('w8-noremote', A);
      gq(x.fx.dir, ['remote', 'remove', 'origin']);
      return x;
    });
    fieldCase('PJ63i', 'a control character in the person', () => {
      const b = unl();
      return { fx: b.fx, id: b.id, hit: Object.assign({}, b.ident, { person: `Quill\tHarbor <${A.email}>` }) };
    });
    // The tripwire's hit at broad (the judge's route, 5.2) and at balanced (refused).
    const addFx = (name, level) => {
      const fx = trip(name, { base: S8(['user']), commits: [{ policy: S8(['user', ENTRY]) }] });
      const j = judged(fx, level || 'broad', { allow: ['user', ENTRY], identities: [PJ_ID] });
      return { fx, id: j.id, hit: hitOf(j, 'allow'), n: j.hits.length };
    };
    pjCase('PJ64a', '--allow at broad on an allow hit: the policy file is unchanged, applied.literals holds the entry, and the scan then passes', () => {
      const b = addFx('w64a');
      if (!b.hit) return 'the judge\'s form has no allow hit';
      const p = prep(b, { level: 'broad', privacy: { allow: ['user', ENTRY], identities: [PJ_ID] }, hits: () => [vHit(b.hit)] });
      const pol = rd(polFile(b.fx));
      const before = scanRun(b.fx, p.h);
      const r = allowRun(b.fx, p.h, p.v);
      const ap = (() => { try { return JSON.parse(rd(p.v)).applied; } catch (_) { return null; } })();
      const after = scanRun(b.fx, p.h);
      return (before.code === 1 && r.code === 0 && pol === rd(polFile(b.fx)) && ap && lc(ap.literals).includes(ENTRY) && after.code === 0 &&
        headed(r, `wrote allow ${POLREL}: applied.literals`).length === 1 && holds(r, [ENTRY]).length === 0) || `${show(r)}; applied ${JSON.stringify(ap)}; after ${after.code}`;
    });
    pjCase('PJ64b', '--allow at balanced on the same allow hit: refused, and the scan still refuses', () => {
      const b = addFx('w64b');
      if (!b.hit) return 'the judge\'s form has no allow hit';
      const p = prep(b, { level: 'balanced', privacy: { allow: ['user', ENTRY], identities: [PJ_ID] }, hits: () => [vHit(b.hit)] });
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 1 && headed(r, `refused allow ${POLREL}:`).length === 1 && scanRun(b.fx, p.h).code === 1 && holds(r, [ENTRY]).length === 0) || show(r);
    });

    // ---- --allow-owner (PJ65 to PJ69) ----
    const ao = once(() => mkFix('w8-ao', [{ who: PJ_ID }]));
    const aoHome = (o) => mkHomeX(o);
    const aoPol = (allow) => writePol(ao(), polText8('balanced', { allow: allow || ['user'], identities: [PJ_ID] }));
    const hasV = (h, id) => vList(h).filter((n) => n.startsWith(id.slice(0, 7)));
    pjCase('PJ65a', '--allow-owner <literal> --words ok: exit 0, one verdict file <id7>-text-<date>-1.json holding the one hit, the words, and applied.literals', () => {
      const fx = ao(); aoPol();
      const h = aoHome();
      const r = ownerRun(fx, h, ENTRY, 'ok');
      const id = rootOf(fx.dir);
      const name = `${id.slice(0, 7)}-text-${TODAY8}-1.json`;
      const v = (() => { try { return JSON.parse(rd(path.join(h, '.claude', VDIR, name))); } catch (_) { return null; } })();
      const hit = v && v.hits && v.hits.length === 1 ? v.hits[0] : null;
      return (r.code === 0 && JSON.stringify(vList(h)) === JSON.stringify([name]) && v && v.repoId === id && v.judge === null && v.range === null && v.file === null && hit &&
        hit.class === 'allow' && hit.path === POLREL && hit.line === null && hit.field === null && hit.person === null && hit.match === ENTRY && hit.matchHash === hash16(ENTRY) &&
        hit.verdict === 'owner' && hit.reason === null && hit.note === null && hit.ownerRuling && hit.ownerRuling.answer === 'lift' && hit.ownerRuling.words === 'ok' &&
        v.applied && JSON.stringify(v.applied.literals) === JSON.stringify([ENTRY])) || `${show(r)}; files ${JSON.stringify(vList(h))}; verdict ${JSON.stringify(v)}`;
    });
    pjCase('PJ65b', '--allow-owner <literal>: the policy file gains the literal, keeps the default entry, and loads (the scan runs under it)', () => {
      const fx = ao(); aoPol();
      const h = aoHome();
      const r = ownerRun(fx, h, ENTRY, 'ok');
      return (r.code === 0 && JSON.stringify(allowOf(fx)) === JSON.stringify(['user', ENTRY]) && pretty(rd(polFile(fx))) && scanRun(fx, h, ['--json']).code === 0) || `${show(r)}; allow ${JSON.stringify(allowOf(fx))}`;
    });
    pjCase('PJ65c', '--allow-owner: the output is the entry\'s wrote line and the last line, with no literal', () => {
      const fx = ao(); aoPol();
      const r = ownerRun(fx, aoHome(), ENTRY, 'ok');
      return (r.code === 0 && sameSet(r.out.split('\n').filter(Boolean), [`wrote allow ${POLREL}: privacy.allow`, 'privacy-scan: 1 written, 0 refused']) && holds(r, [ENTRY]).length === 0) || show(r);
    });
    pjCase('PJ65d', '--allow-owner: a second literal the same day takes the number 2', () => {
      const fx = ao(); aoPol();
      const h = aoHome();
      const one = ownerRun(fx, h, ENTRY, 'ok');
      const two = ownerRun(fx, h, `${ENTRY}2`, 'ok');
      const id = rootOf(fx.dir).slice(0, 7);
      return (one.code === 0 && two.code === 0 && JSON.stringify(vList(h)) === JSON.stringify([`${id}-text-${TODAY8}-1.json`, `${id}-text-${TODAY8}-2.json`])) || `${show(one)} / ${show(two)}; files ${JSON.stringify(vList(h))}`;
    });
    pjCase('PJ66', '--allow-owner for a literal the policy already holds: the policy file is left byte for byte, and the verdict file is written with applied.literals', () => {
      const fx = ao(); aoPol(['user', ENTRY]);
      const h = aoHome();
      const pol = rd(polFile(fx));
      const r = ownerRun(fx, h, ENTRY, 'ok');
      const v = vList(h)[0] && (() => { try { return JSON.parse(rd(path.join(h, '.claude', VDIR, vList(h)[0]))); } catch (_) { return null; } })();
      return (r.code === 0 && pol === rd(polFile(fx)) && v && JSON.stringify(v.applied.literals) === JSON.stringify([ENTRY])) || `${show(r)}; verdict ${JSON.stringify(v)}`;
    });
    pjCase('PJ67', '--allow-owner for an entry a judge\'s fix names in another verdict file: still written (the owner\'s ruling stands over a judge\'s)', () => {
      const fx = ao(); aoPol();
      const h = aoHome();
      const id = rootOf(fx.dir);
      vPut(h, vFile(id, [{ class: 'allow', path: POLREL, line: null, field: null, person: null, match: ENTRY, matchHash: hash16(ENTRY), verdict: 'fix', reason: null, note: 'replace', ownerRuling: null }]),
        `${id.slice(0, 7)}-text-20261201-1.json`);
      const r = ownerRun(fx, h, ENTRY, 'ok');
      return (r.code === 0 && lc(allowOf(fx)).includes(ENTRY) && vList(h).includes(`${id.slice(0, 7)}-text-${TODAY8}-1.json`)) || `${show(r)}; allow ${JSON.stringify(allowOf(fx))}`;
    });
    const ownerRefuse = (id, label, lit, level, homeOpts) => pjCase(id, label, () => {
      const fx = ao();
      writePol(fx, polText8(level || 'balanced', DEFP()));
      const h = aoHome(homeOpts);
      const ctl = ownerRun(fx, aoHome(), `${ENTRY}ctl`, 'ok');
      writePol(fx, polText8(level || 'balanced', DEFP()));
      const before = stateOf(fx, h);
      const r = ownerRun(fx, h, lit, 'ok');
      return (ctl.code === 0 && r.code === 1 && before === stateOf(fx, h) && vList(h).length === 0 && holds(r, [lit]).length === 0) || `control ${ctl.code}; ${show(r)}; state changed ${before !== stateOf(fx, h)}`;
    });
    ownerRefuse('PJ68a', '--allow-owner refused (exit 1, no verdict file, the policy\'s bytes unchanged): a literal with * (policy.js does not load it)', `${ENTRY}*`);
    ownerRefuse('PJ68b', '--allow-owner refused (exit 1, nothing written): a literal with /', `${ENTRY}/x`);
    needUser('PJ68c', () => ownerRefuse('PJ68c', '--allow-owner refused at balanced (exit 1, nothing written): a literal holding this machine\'s user name', `${ENTRY}-${osUser()}-x`));
    ownerRefuse('PJ68d', '--allow-owner refused (exit 1, nothing written): a literal holding a never-file line', `x-${NEVERW}-y`, 'balanced', { never: `${NEVERW}\n` });
    // exit 2: the control is a valid run in another home; the faulty run changes nothing.
    const ownerExit2 = (id, label, args, o) => pjCase(id, label, () => {
      const x = o || {};
      const fx = x.fx ? x.fx() : ao();
      aoPol();
      const ctl = ownerRun(ao(), aoHome(), `${ENTRY}ctl`, 'ok');
      writePol(fx, polText8('balanced', DEFP()));
      const h = aoHome();
      const before = stateOf(fx, h);
      const r = sc(fx, args, { home: h, policy: polFile(fx) });
      return (ctl.code === 0 && r.code === 2 && before === stateOf(fx, h) && vList(h).length === 0) || `control ${ctl.code}; ${show(r)}; state changed ${before !== stateOf(fx, h)}`;
    });
    ownerExit2('PJ69a', '--allow-owner exit 2, nothing written: no --words', ['--allow-owner', ENTRY]);
    ownerExit2('PJ69b', '--allow-owner exit 2, nothing written: empty words', ['--allow-owner', ENTRY, '--words', '']);
    ownerExit2('PJ69c', '--allow-owner exit 2, nothing written: a ref beside it', ['--allow-owner', ENTRY, '--words', 'ok', 'HEAD']);
    ownerExit2('PJ69d', '--allow-owner exit 2, nothing written: a shallow clone', ['--allow-owner', ENTRY, '--words', 'ok'], { fx: () => { const s = shallowFix(); return s; } });
    ownerExit2('PJ69e', '--allow-owner exit 2, nothing written: --json beside it', ['--allow-owner', ENTRY, '--words', 'ok', '--json']);

    // ---- the tripwire (PJ70 to PJ79) ----
    const allowHits = (r) => { const o = jsonOf(r); return o ? o.hits.filter((h) => h.class === 'allow').map((h) => `${h.where} ${h.match}`) : null; };
    const wantAt = (fx, i, e) => `${s7(fx.shas[i])} ${POLREL} ${e}`;
    const twRun = (fx, args, o) => scanRun(fx, (o && o.home) || mkHomeX(), args || ['--json'], o);
    const tripOne = once(() => trip('one', { base: S8(['user']), commits: [{ policy: S8(['user', ENTRY]) }] }));
    pjCase('PJ70a', 'the tripwire: an outgoing commit adds an entry to privacy.allow: one allow hit at the policy file, whose match is the entry, exit 1 in the default form', () => {
      const fx = tripOne();
      const r = twRun(fx);
      return (r.code === 1 && JSON.stringify(allowHits(r)) === JSON.stringify([wantAt(fx, 0, ENTRY)]) && exactly(r, [`allow ${POLREL}`]) === true) || show(r);
    });
    pjCase('PJ70b', 'the tripwire: the plain form prints the HIT line, and --pre-push exits 1 with the same hit', () => {
      const fx = tripOne();
      const h = mkHomeX();
      const a = twRun(fx, [], { home: h });
      const b = twRun(fx, ['--pre-push', 'origin', fx.o], { home: h, input: `refs/heads/main ${fx.sha} refs/heads/main ${ZERO}\n` });
      return (a.code === 1 && a.out.includes(`HIT allow ${s7(fx.sha)} ${POLREL}: ${ENTRY}`) && b.code === 1 && b.out.includes(`HIT allow ${s7(fx.sha)} ${POLREL}: ${ENTRY}`)) || `${show(a)} / ${show(b)}`;
    });
    pjCase('PJ70c', 'the tripwire: --json --context 0 gives the hit the place the policy file\'s, path .claude/hooks/policy.json, line and field null, and the entry\'s matchHash', () => {
      const fx = tripOne();
      const x = jf(fx, ['0'], { policy: polFile(fx), home: mkHomeX() });
      const h = x.o && x.o.hits.find((y) => y.class === 'allow');
      return (h && h.path === POLREL && h.line === null && h.field === null && h.matchHash === hash16(ENTRY) && h.context === null) || show(x.r);
    });
    pjCase('PJ71a', 'after --allow-owner for the entry: the scan exits 0', () => {
      const fx = trip('apply', { base: S8(['user']), commits: [{ policy: S8(['user', ENTRY]) }] });
      const h = mkHomeX();
      const before = twRun(fx, [], { home: h });
      const o = ownerRun(fx, h, ENTRY, 'ok');
      const after = twRun(fx, [], { home: h });
      return (before.code === 1 && o.code === 0 && after.code === 0) || `before ${before.code}; ${show(o)}; after ${show(after)}`;
    });
    pjCase('PJ71b', 'the entry in other letters than the recorded literal: the scan exits 0 (entries are compared as the lifts compare)', () => {
      const fx = trip('letters', { base: S8(['user']), commits: [{ policy: S8(['user', `${ENTRY[0].toUpperCase()}${ENTRY.slice(1)}`]) }] });
      const h = mkHomeX();
      const o = ownerRun(fx, h, ENTRY, 'ok');
      const after = twRun(fx, [], { home: h });
      return (o.code === 0 && after.code === 0) || `${show(o)}; after ${show(after)}`;
    });
    pjCase('PJ71c', 'a verdict file of this repoId whose applied.literals lists the entry (written by hand) lifts the hit; without it the hit stands', () => {
      const fx = trip('hand', { base: S8(['user']), commits: [{ policy: S8(['user', ENTRY]) }] });
      const id = rootOf(fx.dir);
      const h = mkHomeX();
      const before = twRun(fx, [], { home: h });
      vPut(h, vFile(id, [], { applied: { t: '2026-12-13T00:00:02Z', literals: [ENTRY], fingerprints: [], identities: [] } }));
      const after = twRun(fx, [], { home: h });
      return (before.code === 1 && after.code === 0) || `before ${before.code}; after ${show(after)}`;
    });
    pjCase('PJ72', 'the entry also in privacy.allow, in the user allow file and in the fingerprints file (as a word, home and host line): still a hit', () => {
      const fx = tripOne();
      const id = rootOf(fx.dir);
      const fp = file(...['word', 'home', 'host'].map((c) => `${id} ${c} ${POLREL} ${hash16(ENTRY)}`));
      const h = mkHomeX({ fp });
      fs.writeFileSync(path.join(h, '.claude', 'privacy-allow.txt'), `${ENTRY}\n`);
      const r = twRun(fx, ['--json'], { home: h, policy: polFile(fx) });
      return (r.code === 1 && JSON.stringify(allowHits(r)) === JSON.stringify([wantAt(fx, 0, ENTRY)])) || show(r);
    });
    pjCase('PJ73', 'the parent sets no privacy.allow and the commit sets it to user and one more: one hit, for the one more', () => {
      const fx = trip('nokey', { base: S8(undefined), commits: [{ policy: S8(['user', ENTRY]) }] });
      const r = twRun(fx);
      return (r.code === 1 && JSON.stringify(allowHits(r)) === JSON.stringify([wantAt(fx, 0, ENTRY)])) || show(r);
    });
    // Each case: the first outgoing commit does what the case names, the second adds one entry; the only hit is the second's
    // (so the tripwire ran, and the first commit added none).
    const noHit = (id, label, base, next, list) => pjCase(id, label, () => {
      const fx = trip(id.toLowerCase(), { base, commits: [{ policy: next }, { policy: S8([...list, `${ENTRY}x`]) }] });
      const r = twRun(fx);
      return (r.code === 1 && JSON.stringify(allowHits(r)) === JSON.stringify([wantAt(fx, 1, `${ENTRY}x`)])) || show(r);
    });
    noHit('PJ74a', 'no hit at the commit that removes an entry (the next commit, which adds one, is the only hit)', S8(['user', ENTRY]), S8(['user']), ['user']);
    noHit('PJ74b', 'no hit at the commit that reorders the list', S8(['user', ENTRY, 'other']), S8(['other', ENTRY, 'user']), ['other', ENTRY, 'user']);
    noHit('PJ74c', 'no hit at the commit that changes another key only', S8(['user', ENTRY]), `${JSON.stringify(Object.assign(polObj8('balanced', { allow: ['user', ENTRY], identities: [PJ_ID] }), { usage: Object.assign({}, HATCHERY_POLICY.usage, { hold: 60 }) }), null, 2)}\n`, ['user', ENTRY]);
    pjCase('PJ75a', 'the commit adds the policy file with two entries beyond the default: two hits', () => {
      const fx = trip('add2', { commits: [{ policy: S8(['user', ENTRY, `${ENTRY}2`]) }] });
      const r = twRun(fx);
      return (r.code === 1 && sameSet(allowHits(r) || [], [wantAt(fx, 0, ENTRY), wantAt(fx, 0, `${ENTRY}2`)])) || show(r);
    });
    pjCase('PJ75b', 'the same as a root commit pushed to an empty remote: two hits', () => {
      const dir = path.join(scratch, 'pj-t8-root');
      const o = `${dir}-origin.git`;
      fs.mkdirSync(dir, { recursive: true });
      gq(scratch, ['init', '-q', '--bare', o]);
      gq(dir, ['init', '-q']);
      gq(dir, ['checkout', '-q', '-b', 'main']);
      gq(dir, ['remote', 'add', 'origin', o]);
      const fx = { dir, o };
      addCommits(fx, [{ who: PJ_ID, msg: 'root', files: { [POLREL]: S8(['user', ENTRY, `${ENTRY}2`]) } }]);
      const r = twRun(fx);
      return (r.code === 1 && sameSet(allowHits(r) || [], [`${s7(fx.sha)} ${POLREL} ${ENTRY}`, `${s7(fx.sha)} ${POLREL} ${ENTRY}2`])) || show(r);
    });
    pjCase('PJ76', 'an entry added by one outgoing commit and removed by the next: a hit at the first', () => {
      const fx = trip('addrm', { base: S8(['user']), commits: [{ policy: S8(['user', ENTRY]) }, { policy: S8(['user']) }] });
      const r = twRun(fx);
      return (r.code === 1 && JSON.stringify(allowHits(r)) === JSON.stringify([wantAt(fx, 0, ENTRY)])) || show(r);
    });
    // The mending commit is compared with a parent that had none (contract 5.5), so each of its entries is a hit,
    // the default list's user included.
    pjCase('PJ77', 'a commit whose policy file does not parse adds nothing; the next commit, which mends it, is a hit for each entry it holds', () => {
      const fx = trip('mend', { base: S8(['user']), commits: [{ policy: '{ not json' }, { policy: S8(['user', ENTRY]) }] });
      const r = twRun(fx);
      return (r.code === 1 && sameSet(allowHits(r) || [], [wantAt(fx, 1, 'user'), wantAt(fx, 1, ENTRY)])) || show(r);
    });
    pjCase('PJ78', 'a merge whose first parent lacks an entry its other parent holds (already on the remote): a hit at the merge', () => {
      const fx = mkFix('t8-merge', []);
      addCommits(fx, [{ who: PJ_ID, msg: 'policy', files: { [POLREL]: S8(['user']) } }]);
      gq(fx.dir, ['push', '-q', 'origin', 'main']);
      gq(fx.dir, ['checkout', '-q', '-b', 'side']);
      addCommits(fx, [{ who: PJ_ID, msg: 'side', files: { [POLREL]: S8(['user', ENTRY]) } }]);
      gq(fx.dir, ['push', '-q', 'origin', 'side']);
      gq(fx.dir, ['checkout', '-q', 'main']);
      addCommits(fx, [{ who: PJ_ID, msg: 'main', files: { 'm.txt': 'm\n' } }]);
      gq(fx.dir, ['merge', '-q', '--no-ff', '-m', 'merge side', 'side']);
      fx.sha = gq(fx.dir, ['rev-parse', 'HEAD']);
      const r = twRun(fx);
      return (r.code === 1 && JSON.stringify(allowHits(r)) === JSON.stringify([`${s7(fx.sha)} ${POLREL} ${ENTRY}`])) || show(r);
    });
    pjCase('PJ79a', 'still a hit: a verdict file of another repoId whose applied lists the entry', () => {
      const fx = tripOne();
      const h = mkHomeX();
      vPut(h, vFile('3'.repeat(40), [], { applied: { t: '2026-12-13T00:00:02Z', literals: [ENTRY], fingerprints: [], identities: [] } }));
      const r = twRun(fx, ['--json'], { home: h });
      return (r.code === 1 && allowHits(r).length === 1) || show(r);
    });
    pjCase('PJ79b', 'still a hit: a verdict file of this repoId whose applied is null', () => {
      const fx = tripOne();
      const h = mkHomeX();
      vPut(h, vFile(rootOf(fx.dir), [], { applied: null }));
      const r = twRun(fx, ['--json'], { home: h });
      return (r.code === 1 && allowHits(r).length === 1) || show(r);
    });
    pjCase('PJ79c', 'the verdicts directory holds a file that is not JSON: the hit stays and the scan does not fail', () => {
      const fx = tripOne();
      const h = mkHomeX();
      vPut(h, 'not json', '0000000-text-20261201-1.json');
      const r = twRun(fx, ['--json'], { home: h });
      return (r.code === 1 && allowHits(r) && allowHits(r).length === 1) || show(r);
    });
    pjCase('PJ79d', 'an address applied by --allow at balanced, then the policy edit committed: the push passes', () => {
      const fx = mkFix('t8-flow', []);
      addCommits(fx, [{ who: PJ_ID, msg: 'policy', files: { [POLREL]: S8(['user']) } }]);
      gq(fx.dir, ['push', '-q', 'origin', 'main']);
      addCommits(fx, [{ who: PJ_ID, msg: 'mail', files: { 'notes.txt': file(`mail ${B.email}`) } }]);
      const j = judged(fx, 'balanced', DEFP());
      const h = hitOf(j, 'email');
      const p = prep({ fx, id: j.id }, { hits: () => [vHit(h)] });
      const before = scanRun(fx, p.h);
      const r = allowRun(fx, p.h, p.v);
      addCommits(fx, [{ who: PJ_ID, msg: 'allow the address' }]);
      const after = scanRun(fx, p.h);
      const pol = JSON.parse(gq(fx.dir, ['show', `HEAD:${POLREL}`]));
      return (h && before.code === 1 && r.code === 0 && lc(pol.privacy.allow).includes(B.email) && after.code === 0) || `before ${before.code}; ${show(r)}; after ${show(after)}`;
    });
    // The git calls the tripwire makes are bounded for the whole range: the number of git processes a scan starts, over
    // a range of N commits that each change the policy, less the same over N commits that change another file, does not
    // grow with N. (The exact bound is not in the contract; this case asks for independence of N and a ceiling of six.)
    let trN = 0;
    const gitCalls = (fx, h) => {
      const tf = path.join(scratch, `pj8-trace-${++trN}.json`);
      const r = scanRun(fx, h, ['--json'], { env: { GIT_TRACE2_EVENT: tf } });
      return { r, n: ((rd(tf) || '').match(/"event":"version"/g) || []).length };
    };
    pjCase('PJ79e', 'the tripwire reads policy state with a bounded number of git calls: the extra calls for 12 policy-changing commits equal those for 3, are at most 6, and every commit is a hit', () => {
      const mk = (name, n, policy) => trip(name, { base: S8(['user']), commits: Array.from({ length: n }, (_, i) => (policy
        ? { policy: S8(['user', ...Array.from({ length: i + 1 }, (_x, k) => `${ENTRY}${k}`)]) } : { files: { [`f${i}.txt`]: `${i}\n` } })) });
      const h = mkHomeX();
      const t3 = gitCalls(mk('calls-t3', 3, true), h);
      const n3 = gitCalls(mk('calls-n3', 3, false), h);
      const t12 = gitCalls(mk('calls-t12', 12, true), h);
      const n12 = gitCalls(mk('calls-n12', 12, false), h);
      const d3 = t3.n - n3.n;
      const d12 = t12.n - n12.n;
      return (allowHits(t3.r).length === 3 && allowHits(t12.r).length === 12 && t3.n > 0 && d12 === d3 && d12 <= 6) || `hits ${allowHits(t3.r).length}/${allowHits(t12.r).length}; calls ${t3.n}-${n3.n}, ${t12.n}-${n12.n}`;
    });

    // ---- the log: the judge line (GL50 to GL54; contract section 7) ----
    const judgeLines = (f) => readL(f).filter((e) => e.hook === 'judge');
    pairCase('GL50a', '--allow that writes two entries and refuses one appends one line: hook judge, applied 2, refused 1, classes by class, and no match, place, path or literal', () => {
      const b = rich();
      const p = prep(b, { home: { never: `${NEVERW}\n` }, hits: () => [vHit(b.em[0]), vHit(b.home), vHit(b.word)] });
      const f = newLog();
      const r = allowRun(b.fx, p.h, p.v, [], { log: f });
      const l = readL(f);
      const jl = judgeLines(f);
      const e = jl[0] || {};
      const raw = rd(f) || '';
      const bad = [B.email, HOMEPATH, NEVERW, 'notes.txt', 'd.txt', 'w.txt', 'policy.json', 'privacy.allow'].filter((s) => raw.includes(s));
      return (r.code === 1 && jl.length === 1 && e.hook === 'judge' && e.applied === 2 && e.refused === 1 && JSON.stringify(e.classes) === JSON.stringify({ email: 1, home: 1 }) &&
        Object.keys(e).sort().join(' ') === 'applied classes hook refused t' && !Number.isNaN(Date.parse(e.t)) && bad.length === 0) || `${show(r)}; log ${JSON.stringify(l)}; holds ${JSON.stringify(bad)}`;
    });
    pairCase('GL50b', '--allow at balanced with three entries written appends one judge line with applied 3, refused 0 and one of each class', () => {
      const b = bal();
      const p = prep(b);
      const f = newLog();
      const r = allowRun(b.fx, p.h, p.v, [], { log: f });
      const e = judgeLines(f)[0] || {};
      return (r.code === 0 && judgeLines(f).length === 1 && e.applied === 3 && e.refused === 0 && JSON.stringify(e.classes) === JSON.stringify({ email: 1, home: 1, host: 1 })) || `${show(r)}; log ${JSON.stringify(readL(f))}`;
    });
    pairCase('GL51', 'a dry run and a run that exits 2 append no line to the log', () => {
      const b = bal();
      const p = prep(b);
      const f = newLog();
      const dry = allowRun(b.fx, p.h, p.v, ['--dry-run'], { log: f });
      const bad = allowRun(b.fx, p.h, p.v, ['HEAD'], { log: f });
      return (dry.code === 0 && headed(dry, 'would write ').length === 3 && bad.code === 2 && readL(f).length === 0) || `dry ${show(dry)}; bad ${show(bad)}; log ${JSON.stringify(readL(f))}`;
    });
    pairCase('GL52', '--denials over a log with a denial, a pass and a judge line: the head line counts one denial and one pass, and the judge line is listed with its applied and refused', () => {
      const b = rich();
      const p = prep(b, { home: { never: `${NEVERW}\n` }, hits: () => [vHit(b.em[0]), vHit(b.home), vHit(b.word)] });
      const f = newLog();
      const old = (m) => new Date(Date.now() - m * 60000).toISOString();
      const base = { hook: 'git-guard', caller: 'main', dialect: 'bash', rule: 20 };
      fs.writeFileSync(f, `${[Object.assign({ t: old(30), test: 'hits', outcome: 'refused', hash: '00000000000000d1' }, base),
        Object.assign({ t: old(20), test: 'paired-identity', outcome: 'passed', hash: '00000000000000d2' }, base)].map((e) => JSON.stringify(e)).join('\n')}\n`);
      const r = allowRun(b.fx, p.h, p.v, [], { log: f });
      const d = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--denials'], { encoding: 'utf8', timeout: 30000, input: 'not read', env: envWith({ HOOK_DENY_LOG: f }) });
      const out = d.stdout || '';
      const tail = out.slice(out.lastIndexOf('judge'));
      return (r.code === 1 && d.status === 0 && out.split('\n')[0].startsWith('git-guard: 1 denials and 1 passes') && out.includes('judge') && /applied\D{0,3}2/.test(tail) && /refused\D{0,3}1/.test(tail)) ||
        `exit ${d.status}: ${out} ${d.stderr}`;
    });
    pairCase('GL52b', '--denials --json prints the judge line as stored', () => {
      const b = bal();
      const p = prep(b);
      const f = newLog();
      allowRun(b.fx, p.h, p.v, [], { log: f });
      const d = spawnSync(NODE, [path.join(HOOKS, 'git-guard.js'), '--denials', '--json'], { encoding: 'utf8', timeout: 30000, input: 'not read', env: envWith({ HOOK_DENY_LOG: f }) });
      const lines = (d.stdout || '').split('\n').filter(Boolean).map((l) => { try { return JSON.parse(l); } catch (_) { return null; } });
      return (d.status === 0 && lines.length === 1 && lines[0] && lines[0].hook === 'judge' && lines[0].applied === 3) || `exit ${d.status}: ${d.stdout} ${d.stderr}`;
    });
    pairCase('GL53a', '--allow-owner appends one judge line: applied 1, refused 0, classes allow 1, and no literal', () => {
      const fx = ao(); aoPol();
      const f = newLog();
      const r = ownerRun(fx, aoHome(), ENTRY, 'ok', [], { log: f });
      const e = judgeLines(f)[0] || {};
      return (r.code === 0 && judgeLines(f).length === 1 && e.applied === 1 && e.refused === 0 && JSON.stringify(e.classes) === JSON.stringify({ allow: 1 }) && !(rd(f) || '').includes(ENTRY)) || `${show(r)}; log ${JSON.stringify(readL(f))}`;
    });
    pairCase('GL53b', '--allow-owner refusing its literal (exit 1) appends one judge line with applied 0 and refused 1', () => {
      const fx = ao(); aoPol();
      const f = newLog();
      const r = ownerRun(fx, aoHome(), `${ENTRY}*`, 'ok', [], { log: f });
      const e = judgeLines(f)[0] || {};
      return (r.code === 1 && judgeLines(f).length === 1 && e.applied === 0 && e.refused === 1 && !(rd(f) || '').includes(ENTRY)) || `${show(r)}; log ${JSON.stringify(readL(f))}`;
    });
    pairCase('GL53c', '--allow-owner that exits 2 (no --words) appends no line', () => {
      const fx = ao(); aoPol();
      const f = newLog();
      const ctl = ownerRun(fx, aoHome(), `${ENTRY}ctl`, 'ok', [], { log: newLog() });
      aoPol();
      const r = ownerRun(fx, aoHome(), ENTRY, null, [], { log: f });
      return (ctl.code === 0 && r.code === 2 && readL(f).length === 0) || `control ${ctl.code}; ${show(r)}; log ${JSON.stringify(readL(f))}`;
    });
    // A writer's place prints the path as the refusal's where printed it (contract 5.2, amended 2026-12-14): a path
    // holding an address is printed with it, and the log never holds a place.
    pjCase('PJ90', 'an added file named after an address: --allow --dry-run prints the path as the where printed it, and the real run\'s judge line holds no path', () => {
      const name = `notes/${C8}`;
      const fx = mkFix('w8-fname', [{ who: PJ_ID, files: { [name]: 'x\n' } }]);
      const j = judged(fx, 'balanced', DEFP());
      const h = j.hits.find((x) => x.class === 'email' && x.path === name && x.line === null);
      if (!h) return `no file-name hit: ${show(j.r)}`;
      const wherePath = h.where.replace(/^[0-9a-f]{7} file /, '');
      const p = prep({ fx, id: j.id }, { hits: () => [vHit(h)] });
      const dry = allowRun(fx, p.h, p.v, ['--dry-run']);
      const f = newLog();
      const r = allowRun(fx, p.h, p.v, [], { log: f });
      const raw = rd(f) || '';
      return (wherePath === name && dry.code === 0 && headed(dry, `would write email ${wherePath}: privacy.allow`).length === 1 && r.code === 0 &&
        judgeLines(f).length === 1 && !raw.includes('notes') && !raw.toLowerCase().includes(C8.toLowerCase())) || `${show(dry)}; ${show(r)}; log ${raw}`;
    });
    // A URL's password userinfo (ADR 0018 section 2, the secret row; PV59): the judge's form has a secret hit and no
    // email hit for it, and --allow of every hit as allow refuses the secret and writes nothing that holds the password.
    pjCase('PJ91', 'a URL with a password: the judge\'s form has one secret hit and no email hit, and --allow refuses it, writing nothing and printing no password', () => {
      const pw = 'Fake' + 'Pass' + 'w0rd';
      const fx = mkFix('w8-urlpw', [{ who: PJ_ID, files: { 'r.txt': file(`clone https://alice:${pw}${AT}git.corp.internal/r.git`) } }]);
      const j = judged(fx, 'broad', DEFP());
      const formOk = j.hits.length === 1 && j.hits[0].class === 'secret' && j.hits[0].match === 'https://...@' && !show(j.r).includes(pw);
      const p = prep({ fx, id: j.id }, { level: 'broad', hits: () => j.hits.map((h) => vHit(h)) });
      const before = stateOf(fx, p.h);
      const r = allowRun(fx, p.h, p.v);
      return (formOk && r.code === 1 && headed(r, 'refused secret r.txt:1: a secret hit has no entry').length === 1 && headed(r, 'wrote ').length === 0 &&
        before === stateOf(fx, p.h) && !show(r).includes(pw) && !stateOf(fx, p.h).includes(pw)) || `form ${JSON.stringify(j.hits)}; ${show(r)}`;
    });
    // ---- ADR 0039 P9 Part 2: what the judge's form gains (A4, Q1 (b)) and one more refusal of --allow (PJ92 to PJ94) ----
    // A4: the judge's form prints `never` (true or false) on every hit; true on a hit of a never-file word, which the judge never
    // judges. Q1 (b): beside it a second yes-or-no mark, for a hit holding this machine's user or computer name, worked out by the
    // test the recorder (--allow) uses to refuse such text below broad, so the escalation message can offer such an item `fix` or
    // `stop` only. THE BRIEF DOES NOT NAME THE MARK'S KEY: OWN below is this file's choice, one line to change.
    const OWN = 'ownName';
    const keysJoined = (h) => Object.keys(h).sort().join(' ');
    // A failure's detail never carries this machine's own name: it is cut out of what a case prints.
    const maskU = (x) => { const u = osUser(); const t = JSON.stringify(x); return u ? t.split(u).join('<user>') : t; };
    pjCase('PJ92a', 'the judge\'s form prints never (a boolean) on every hit: addresses, a path, a host, a never-file word, a key shape and a session link', () => {
      const b = rich();
      const j = judged(b.fx, 'balanced', DEFP(), { never: `${NEVERW}\n` });
      const bad = j.hits.filter((h) => typeof h.never !== 'boolean');
      return (j.hits.length >= 7 && bad.length === 0) || `${j.hits.length} hits; without a boolean never: ${JSON.stringify(bad.map((h) => h.class))}`;
    });
    pjCase('PJ92b', 'the judge\'s form: never is true on the hit of a never-file word and false on every other hit', () => {
      const b = rich();
      const j = judged(b.fx, 'balanced', DEFP(), { never: `${NEVERW}\n` });
      const words = j.hits.filter((h) => h.class === 'word');
      return (words.length >= 1 && j.hits.every((h) => h.never === (h.class === 'word'))) || `never by class ${JSON.stringify(j.hits.map((h) => `${h.class}:${h.never}`))}`;
    });
    pjCase('PJ92c', '--json without --context keeps its four keys on every hit, and the form\'s never and mark are not in it', () => {
      const b = rich();
      const h = mkHomeX({ never: `${NEVERW}\n` });
      const r = scanRun(b.fx, h, ['--json']);
      const o = jsonOf(r);
      return (o && o.hits.length >= 7 && o.hits.every((x) => keysJoined(x) === 'class commit match where')) || show(r);
    });
    pjCase('PJ92d', 'the judge\'s form: never is false on a field\'s hit', () => {
      const b = unl();
      return (b.ident && b.ident.never === false) || `field hit ${JSON.stringify(b.ident)}`;
    });
    needUser('PJ92e', () => pjCase('PJ92e', 'the judge\'s form: never is false on a word hit of this machine\'s user name (it is not a never-file word)', () => {
      const fx = mkFix('w9-userword', [{ who: PJ_ID, files: { 'w.txt': `by ${osUser()} today\n` } }]);
      const h = hitOf(judged(fx, 'balanced', DEFP()), 'word');
      return (h && h.never === false) || `word hit ${maskU(h)}`;
    }));
    // Q1 (b): the mark. A hit holding this machine's user name (an address whose user part is the login, a home path, the bare
    // word) is marked true below broad, where --allow refuses the same text; false at broad, where --allow does not (a never-file
    // line is refused at every level, which is the other mark's, `never`). Names come from the OS at run time, as PJ55h does.
    const userFx = once(() => {
      const u = osUser();
      return mkFix('w9-usermail', [{ who: PJ_ID, files: { 'm.txt': `mail ${u}${AT}corp.internal\n`, 'd.txt': `see C:/${'Us'}${'ers'}/${u}/x\n`, 'w.txt': `by ${u} today\n` } }]);
    });
    const userHit = (level, cls, p) => hitOf(judged(userFx(), level, DEFP()), cls, p);
    needUser('PJ93a', () => pjCase('PJ93a', 'the mark at balanced: true on an email hit whose user part is this machine\'s login', () => {
      const h = userHit('balanced', 'email', 'm.txt');
      return (h && h[OWN] === true) || `email hit ${maskU(h)}`;
    }));
    needUser('PJ93b', () => pjCase('PJ93b', 'the mark at strict: true on the same email hit', () => {
      const h = userHit('strict', 'email', 'm.txt');
      return (h && h[OWN] === true) || `email hit ${maskU(h)}`;
    }));
    needUser('PJ93c', () => pjCase('PJ93c', 'the mark at balanced: true on a home hit whose path holds this machine\'s login', () => {
      const h = userHit('balanced', 'home', 'd.txt');
      return (h && h[OWN] === true) || `home hit ${maskU(h)}`;
    }));
    needUser('PJ93d', () => pjCase('PJ93d', 'the mark at balanced: true on the word hit of this machine\'s login', () => {
      const h = userHit('balanced', 'word', 'w.txt');
      return (h && h[OWN] === true) || `word hit ${maskU(h)}`;
    }));
    pjCase('PJ93e', 'the mark at balanced: a boolean, and false, on every hit that holds no machine name or never-file word (addresses, a path, a host)', () => {
      const b = bal();
      const j = judged(b.fx, 'balanced', DEFP());
      return (j.hits.length === 3 && j.hits.every((h) => h[OWN] === false)) || `marks ${JSON.stringify(j.hits.map((h) => `${h.class}:${h[OWN]}`))}`;
    });
    needUser('PJ93f', () => pjCase('PJ93f', 'the mark at broad: false on the same email hit, where --allow no longer refuses it for the name', () => {
      const h = userHit('broad', 'email', 'm.txt');
      return (h && h[OWN] === false) || `email hit ${maskU(h)}`;
    }));
    // The same test as the recorder's: the mark at a level is true exactly when --allow refuses that hit for the name there.
    for (const [id, level, wantRefused] of [['PJ93g', 'balanced', true], ['PJ93h', 'broad', false]]) {
      needUser(id, () => pjCase(id, `the mark agrees with --allow at ${level}: an email hit holding the login is ${wantRefused ? 'refused, and marked true' : 'written, and marked false'}`, () => {
        const fx = userFx();
        const j = judged(fx, level, DEFP());
        const h = hitOf(j, 'email', 'm.txt');
        if (!h) return `no email hit: ${show(j.r)}`;
        const p = prep({ fx, id: j.id }, { level, hits: () => [vHit(h)] });
        const r = allowRun(fx, p.h, p.v);
        const refused = r.code === 1 && headed(r, 'refused email m.txt:1:').length === 1;
        const written = r.code === 0 && headed(r, 'wrote email m.txt:1:').length === 1;
        return ((wantRefused ? refused : written) && h[OWN] === wantRefused) || `mark ${JSON.stringify(h[OWN])}; ${show(r)}`;
      }));
    }
    // The URL-password review's open item 3 (P9 Part 2 takes it): --allow takes a hit's match from the verdict file, so a verdict
    // edited by hand can hold class email and an address whose user part is a secret shape. It is refused, nothing is written and
    // no output holds the shape. (PJ55e is the shape alone, refused as not an address; here the whole match is one address.)
    const KEYADDR = `${KEY}${AT}corp.internal`;
    refuseCase('PJ94a', 'refused: an email hit whose match is one whole address with a key shape for its user part (the scan makes such a hit; a verdict holds one only when written beside a secret or edited by hand)',
      (b) => refEmail(b, { match: KEYADDR, matchHash: hash16(KEYADDR) }));
    pjCase('PJ94b', 'refused, as PJ94a: the output holds no part of the key shape', () => {
      const b = rich();
      const p = prep(b, { home: { never: `${NEVERW}\n` }, hits: () => [vHit(b.em[1], { match: KEYADDR, matchHash: hash16(KEYADDR) })] });
      const r = allowRun(b.fx, p.h, p.v);
      return (r.code === 1 && headed(r, 'refused email notes.txt:2:').length === 1 && holds(r, [KEY, KEY.slice(0, 8)]).length === 0 && !lc(allowOf(b.fx)).includes(KEYADDR.toLowerCase())) || show(r);
    });

    if (WIN) {
      // --allow runs in the repository the verdict is for (contract 5.2; outside one it has no repoId, exit 2), so the
      // working directory is the fixture's, and what must not be left there is a file named nul.
      pairCase('GL54', 'HOOK_DENY_LOG nul and NUL on Windows: --allow writes its entries, exits 0 and leaves no nul file in the working directory', () => {
        const bad = [];
        for (const v of ['nul', 'NUL']) {
          const b = bal();
          const d = b.fx.dir;
          const p = prep(b);
          const r = spawnSync(NODE, [SCAN_JS, '--allow', p.v], { cwd: d, encoding: 'utf8', timeout: 30000,
            env: envWith({ HOOK_POLICY_FILE: polFile(b.fx), HOME: p.h, USERPROFILE: p.h, HOOK_DENY_LOG: v }) });
          const left = fs.readdirSync(d).filter((n) => /^nul$/i.test(n));
          if (!(r.status === 0 && left.length === 0 && lc(allowOf(b.fx)).includes(B.email))) bad.push(`${v}: exit ${r.status}, left ${JSON.stringify(left)}, ${r.stderr}`);
        }
        return bad.length === 0 || bad.join('; ');
      });
    } else if (selected('GL54')) { skipped++; noteGroup('GL54'); process.stdout.write('SKIP GL54 nul is the null device on Windows only\n'); }

    // ---- rule 20 with the tripwire's hit (GO, continuing the counter) ----
    const tripGo = once(() => trip('go', { base: S8(['user']), commits: [{ policy: S8(['user', ENTRY]) }] }));
    const goPol = (fx, lv) => writePol(fx, polText8(lv, { allow: ['user', ENTRY], identities: [PJ_ID] }));
    const OWNER_CMD = 'node .claude/hooks/privacy-scan.js --allow-owner <literal> --words';
    for (const lv of LEVELS) {
      // Changed in place for broad by P9 Part 2 (A7): the owner is never asked at broad, so the advice names the judge.
      goLazy(`the commit adding a privacy.allow entry outgoing, level ${lv}: refused, and the advice names ${lv === 'broad' ? 'the judge' : '--allow-owner'}`, () => {
        const fx = tripGo();
        goPol(fx, lv);
        const extra = lv === 'broad'
          ? both(says('1 hit', JUDGE_MARK), (d) => !/\bask(ing)? the (user|owner)\b/i.test(d.reason) || `the advice still asks someone: ${d.reason}`)
          : says('1 hit', OWNER_CMD);
        return { command: PUSH, fix: fx, policy: polFile(fx), home: mkHomeX(), expect: 20, extra };
      });
    }
    // A flow: the push is refused, the route is run, the push is allowed. The id is taken here so the counter continues.
    const goFlow = (label, flow) => {
      const id = goId();
      if (!selected(id)) return;
      if (UNREAD_ROOT) { skipped++; noteGroup(id); process.stdout.write(`SKIP ${id} the scratch root holds a blank, ?, # or %\n`); return; }
      let p;
      try { p = flow(); } catch (e) { p = `threw ${e && e.message}`; }
      report(id, label, p === true, p);
    };
    const pushDenied = (r) => { const d = r.code === 0 ? parseDecision(r.stdout) : null; return Boolean(d && d.decision === 'deny'); };
    goFlow('--allow-owner for the entry, then the push that adds it: refused before, allowed after (balanced)', () => {
      const fx = trip('go-owner', { base: S8(['user']), commits: [{ policy: S8(['user', ENTRY]) }] });
      goPol(fx, 'balanced');
      const h = mkHomeX();
      const before = runLogged(fx, PUSH, polFile(fx), h, newLog());
      const o = ownerRun(fx, h, ENTRY, 'ok');
      const after = runLogged(fx, PUSH, polFile(fx), h, newLog());
      return (pushDenied(before) && o.code === 0 && after.code === 0 && after.stdout === '') || `before ${before.stdout}; ${show(o)}; after ${after.stdout}`;
    });
    goFlow('the judge\'s --allow of the allow hit at broad, then the push: refused before, allowed after', () => {
      const fx = trip('go-broad', { base: S8(['user']), commits: [{ policy: S8(['user', ENTRY]) }] });
      const j = judged(fx, 'broad', { allow: ['user', ENTRY], identities: [PJ_ID] });
      const h = hitOf(j, 'allow');
      if (!h) return 'the judge\'s form has no allow hit';
      const p = prep({ fx, id: j.id }, { level: 'broad', privacy: { allow: ['user', ENTRY], identities: [PJ_ID] }, hits: () => [vHit(h)] });
      const before = runLogged(fx, PUSH, polFile(fx), p.h, newLog());
      const r = allowRun(fx, p.h, p.v);
      const after = runLogged(fx, PUSH, polFile(fx), p.h, newLog());
      return (pushDenied(before) && r.code === 0 && after.code === 0 && after.stdout === '') || `before ${before.stdout}; ${show(r)}; after ${after.stdout}`;
    });
    goFlow('the same verdict at balanced: --allow refuses it, and the push is still refused', () => {
      const fx = trip('go-bal', { base: S8(['user']), commits: [{ policy: S8(['user', ENTRY]) }] });
      const j = judged(fx, 'broad', { allow: ['user', ENTRY], identities: [PJ_ID] });
      const h = hitOf(j, 'allow');
      if (!h) return 'the judge\'s form has no allow hit';
      const p = prep({ fx, id: j.id }, { level: 'balanced', privacy: { allow: ['user', ENTRY], identities: [PJ_ID] }, hits: () => [vHit(h)] });
      const r = allowRun(fx, p.h, p.v);
      const after = runLogged(fx, PUSH, polFile(fx), p.h, newLog());
      return (r.code === 1 && pushDenied(after)) || `${show(r)}; after ${after.stdout}`;
    });

    // ADR 0039 P9 Part 2 (A1, A7): the counter continues for rule 20's advice on hits, at each level. An address outgoing is
    // the judge's at every level; a session link is fix-only at every level. Phrase level, as GW27: 'judge.md' for the judge's
    // route, a regex over "ask the user or owner" for a clause that asks, and a count by class when more than three hits.
    const GO_ASK = /\bask(ing)? the (user|owner)\b/i;
    const goNoAsk = (d) => !GO_ASK.test(d.reason) || `the advice still asks someone: ${d.reason}`;
    const goMail = once(() => mkFix('go-p9-mail', [{ who: PJ_ID, files: { 'm.txt': file(`mail ${B.email}`) } }]));
    const goSess = once(() => mkFix('go-p9-session', [{ who: PJ_ID, files: { 's.txt': file(`see ${SESSLINK}`) } }]));
    for (const lv of LEVELS) {
      goLazy(`an address outgoing, level ${lv}: refused, and the advice points at the judge`, () => ({ command: PUSH, fix: goMail(), policy: POL[lv], home: mkHomeX(), expect: 20, extra: says(JUDGE_MARK) }));
    }
    for (const lv of LEVELS) {
      goLazy(`a session link outgoing, level ${lv}: refused, and the advice neither points at the judge nor asks anyone`, () => ({ command: PUSH, fix: goSess(), policy: POL[lv], home: mkHomeX(), expect: 20,
        extra: both(lacks('judge.md'), goNoAsk) }));
    }
    for (const lv of LEVELS) {
      goLazy(`an address outgoing, level ${lv}: the advice asks no one`, () => ({ command: PUSH, fix: goMail(), policy: POL[lv], home: mkHomeX(), expect: 20, extra: goNoAsk }));
    }
    goLazy('five addresses and a key shape outgoing, level balanced: the count by class names the address and the secret', () => {
      const fx = mkFix('go-p9-count', [{ who: PJ_ID, files: { 'a.txt': file(...[1, 2, 3, 4, 5].map((i) => `mail m${i}.${B.email}`)), 'z.txt': file(`token ${KEY}`) } }]);
      return { command: PUSH, fix: fx, policy: POL.balanced, home: mkHomeX(), expect: 20,
        extra: both(says('6 hits'), (d) => (/\b5\s*[x×]?\s*emails?\b|\bemails?\s*[:=x×]?\s*5\b/.test(d.reason) && /\b1\s*[x×]?\s*secrets?\b|\bsecrets?\s*[:=x×]?\s*1\b/.test(d.reason)) || `no count of 5 email and 1 secret: ${d.reason}`) };
    });

    // The scan's own deny log mirrors GL40: nul and NUL are the null device on Windows.
    if (WIN) {
      pjCase('GL47', 'HOOK_DENY_LOG nul and NUL on Windows: the scan with --text on a file with a hit exits 1 and leaves no file in the working directory', () => {
        const d = path.join(logD, 'nul-cwd');
        fs.mkdirSync(d, { recursive: true });
        const f = addrText('nul');
        const bad = [];
        for (const v of ['nul', 'NUL']) {
          const r = spawnSync(NODE, [SCAN_JS, '--text', f], { cwd: d, encoding: 'utf8', timeout: 30000,
            env: envWith({ HOOK_POLICY_FILE: POL.none, HOME: guardHome, USERPROFILE: guardHome, HOOK_DENY_LOG: v }) });
          const left = fs.readdirSync(d);
          if (!(r.status === 1 && left.length === 0)) bad.push(`${v}: exit ${r.status}, left ${JSON.stringify(left)}`);
          for (const n of left) fs.rmSync(path.join(d, n), { force: true, recursive: true });
        }
        return bad.length === 0 || bad.join('; ');
      });
    } else if (selected('GL47')) { skipped++; noteGroup('GL47'); process.stdout.write('SKIP GL47 nul is the null device on Windows only\n'); }
  }
}

// ---------- post-edit ----------
const write = (rel, text) => {
  const f = path.join(scratch, ...rel.split('/'));
  fs.mkdirSync(path.dirname(f), { recursive: true });
  fs.writeFileSync(f, text);
};
const lines = (n, prefix) => Array.from({ length: n }, (_, i) => `${prefix || 'line'} ${i + 1}\n`).join('');

// The post-edit warning for a docs/**/*.md over the 300 threshold without [length:] (ADR 0023).
const overDoc = (rel, n) => `post-edit: ${rel} is ${n} lines, over the 300-line threshold without [length: <reason>] (ADR 0023, .claude/rules/docs.md). Ask what the doc is made of: cut an inventory or a settled deliberation, move rationale or a phase only some runs use one level deep; if it is one procedure read start to finish, or its length is the exact commands and checks a pass needs, put [length: <reason>] in its first 10 lines. Nothing refuses it; the pusher reports it.`;
// A 301-line reference doc whose line 7 (after frontmatter, title and a blank) is mark.
const markedDoc = (mark) => `---\nverified: 2026-10-11\nsource: observed\n---\n# Long\n\n${mark}\n${lines(294)}`;
write('docs/reference/README.md', '# Reference\n\n| `big.md` | `clean.md` | `noverified.md` | `marked.md` | `blankmark.md` | `latemark.md` |\n');
write('docs/reference/big.md', `---\nverified: 2026-10-11\nsource: observed\n---\n${lines(297)}`); // 301 newlines
write('docs/reference/marked.md', markedDoc('[length: the exact commands and checks a pass needs]'));
write('docs/reference/blankmark.md', markedDoc('[length: ]'));
// The marker on line 11, one past the first 10: 4 frontmatter lines, the title, then 5 more.
write('docs/reference/latemark.md', `---\nverified: 2026-10-11\nsource: observed\n---\n# Long\n${lines(5, 'pad')}[length: one procedure read start to finish]\n${lines(290)}`);
write('.claude/skills/long/SKILL.md', lines(501));
write('.claude/skills/long/reference.md', lines(600));
write('.claude/skills/fits/SKILL.md', lines(500));
write('docs/reference/clean.md', '---\nverified: 2026-10-11\nsource: observed\n---\n\n# Clean\n');
write('docs/reference/noverified.md', '---\nsource: observed\n---\n# No verified\n');
write('docs/reference/unlisted.md', '---\nverified: 2026-10-11\n---\n# Unlisted\n');
write('docs/hatchery/reference/README.md', '# Reference\n\n| `hnoverified.md` |\n');
write('docs/hatchery/reference/hnoverified.md', '---\nsource: observed\n---\n# No verified\n');
// 41 lines, synthetic: the post-edit cases read this scratch tree, never the repository's docs/.
write('docs/HANDOFF.md', `# Handoff\n\n${lines(39)}`);
write('docs/findings/README.md', '# Findings\n\n`2026-01-01-nofm.md` `2026-01-02-ok.md` `2026-01-03-gone.md`\n');
write('docs/findings/2026-01-01-nofm.md', '# A finding without frontmatter\n\n## Question\n');
write('docs/findings/2026-01-02-ok.md', '---\ndate: 2026-01-02\nstatus: open\narea: test\n---\n# OK\n');
write('docs/design/README.md', '# Design\n\n- [0009 Something](decisions/0009-something.md)\n');
write('docs/design/decisions/README.md', '# Decision records\n');
write('docs/design/decisions/0009-something.md', '# 0009. Something\n');
write('docs/design/proposals/README.md', '# Proposals\n\n`0009-long.md`\n');
write('docs/design/proposals/0009-long.md', lines(320));
write('src/app.txt', 'not a doc\n');
write('README.md', lines(400));
write('CLAUDE.md', lines(41));
write('src/CLAUDE.md', lines(41));
write('root40/CLAUDE.md', lines(40));

const absOf = (rel) => path.join(scratch, ...rel.split('/'));
const fmtOk = { '.txt': [NODE, '-e', 'process.exit(0)'] };
const fmtBad = { '.txt': [NODE, '-e', 'console.error("bad formatter output");process.exit(3)'] };

// [id, label, file_path (absolute unless noted), expected additionalContext or null, raw stdin override, formatter env,
//  policy file (the Hatchery fixture when omitted), project root (the scratch tree when omitted)]
const P = [
  // The four cases the spec asks for.
  ['P01', '301-line docs/reference file', absOf('docs/reference/big.md'),
    overDoc('docs/reference/big.md', 301)],
  ['P02', '41-line docs/HANDOFF.md', absOf('docs/HANDOFF.md'),
    'post-edit: docs/HANDOFF.md is 41 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).'],
  ['P03', 'findings file without frontmatter', absOf('docs/findings/2026-01-01-nofm.md'),
    'post-edit: docs/findings/2026-01-01-nofm.md lacks finding frontmatter (date, status, area). See the finding skill.'],
  ['P04', 'clean reference file', absOf('docs/reference/clean.md'), null],
  // Extra cases.
  ['PX01', 'reference file without verified:', absOf('docs/reference/noverified.md'),
    'post-edit: docs/reference/noverified.md lacks verified: frontmatter. See .claude/rules/docs.md.'],
  ['PX02', 'reference file missing from its index', absOf('docs/reference/unlisted.md'),
    'post-edit: docs/reference/unlisted.md is not listed in reference/README.md. Add one line.'],
  ['PX02H', 'docs/hatchery/reference file without verified:', absOf('docs/hatchery/reference/hnoverified.md'),
    'post-edit: docs/hatchery/reference/hnoverified.md lacks verified: frontmatter. See .claude/rules/docs.md.'],
  ['PX03', 'finding with full frontmatter', absOf('docs/findings/2026-01-02-ok.md'), null],
  ['PX04', 'ADR listed only in docs/design/README.md', absOf('docs/design/decisions/0009-something.md'), null],
  ['PX05', '320-line proposal (exempt from cap)', absOf('docs/design/proposals/0009-long.md'), null],
  ['PX06', 'relative file_path resolved against cwd', 'docs/reference/big.md',
    overDoc('docs/reference/big.md', 301)],
  ['PX07', '400-line .md outside docs/', absOf('README.md'), null],
  ['PX08', 'non-doc file, empty formatter table', absOf('src/app.txt'), null],
  ['PX09', 'malformed stdin', '(n/a)', null, 'not json'],
  ['PX10', 'formatter that succeeds', absOf('src/app.txt'), null, null, fmtOk],
  ['PX12', '41-line CLAUDE.md (guideline 40, ADR 0016, ADR 0030)', absOf('CLAUDE.md'),
    'WARN CLAUDE.md: 41 lines; guideline 40. Move a rule to the agreement or project file it belongs in, a fact to docs/reference/; silence: edit.capExempt naming CLAUDE.md'],
  ['PX13', '40-line CLAUDE.md at another root', absOf('root40/CLAUDE.md'), null, null, null, null, absOf('root40')],
  ['PX14', '41-line CLAUDE.md below the root', absOf('src/CLAUDE.md'), null],
  // ADR 0023: the 300 threshold and its [length: <reason>] marker; the SKILL.md 500 warning.
  ['PX15', '301-line doc carrying [length: <reason>] on line 7', absOf('docs/reference/marked.md'), null],
  ['PX16', '301-line doc whose marker is [length: ] (no reason, no marker)', absOf('docs/reference/blankmark.md'),
    overDoc('docs/reference/blankmark.md', 301)],
  ['PX17', '301-line doc whose marker is on line 11 (not read)', absOf('docs/reference/latemark.md'),
    overDoc('docs/reference/latemark.md', 301)],
  ['PX18', '501-line .claude/skills/<name>/SKILL.md', absOf('.claude/skills/long/SKILL.md'),
    'post-edit: .claude/skills/long/SKILL.md is 501 lines; Anthropic advises a SKILL.md body under 500 lines, so split content into files the skill names, one level deep (Claude may read only part of a file referenced from a referenced file). Nothing fails.'],
  ['PX19', '500-line SKILL.md', absOf('.claude/skills/fits/SKILL.md'), null],
  ['PX20', '600-line file beside a SKILL.md (not counted)', absOf('.claude/skills/long/reference.md'), null],
  ['PX11', 'formatter that fails', absOf('src/app.txt'),
    `post-edit: formatter ${NODE} failed on src/app.txt: bad formatter output`, null, fmtBad],
  // Path anchors: backtick-quoted repo paths must exist.
  ['PA01', 'doc naming a missing path', absOf('docs/notes/anchors.md'),
    'post-edit: docs/notes/anchors.md names paths that do not exist: `docs/reference/gone.md`, `src/old/`. Fix them, or mark the paragraph [no-check: <reason>] (.claude/rules/docs.md).'],
  ['PA02', 'missing path in a [no-check] paragraph', absOf('docs/notes/nocheck.md'), null],
  ['PA03', 'missing path in a fenced block', absOf('docs/notes/fenced.md'), null],
  ['PA04', 'placeholders, globs, refs, other repos', absOf('docs/notes/placeholders.md'), null],
  // Policy: cap exemptions and formatters come from the edit block.
  ['PC01', 'cap exemption by path', absOf('docs/reference/big.md'), null, null, null,
    scratchPolicy('capexempt', { edit: { capExempt: ['docs/reference/big.md'] } })],
  ['PC02', 'cap exemption by pattern', absOf('docs/reference/big.md'), null, null, null,
    scratchPolicy('capglob', { edit: { capExempt: ['docs/reference/*'] } })],
  ['PC07', 'exempt by pattern, an unmarked 301-line doc needs no marker', absOf('docs/reference/latemark.md'), null, null, null,
    scratchPolicy('capglob', { edit: { capExempt: ['docs/reference/*'] } })],
  ['PC08', 'a SKILL.md over 500 matching edit.capExempt', absOf('.claude/skills/long/SKILL.md'), null, null, null,
    scratchPolicy('capskill', { edit: { capExempt: ['.claude/skills/*'] } })],
  ['PC03', 'formatter from the policy', absOf('src/app.txt'),
    `post-edit: formatter ${NODE} failed on src/app.txt: bad formatter output`, null, null,
    scratchPolicy('formatter', { edit: { formatters: fmtBad } })],
  ['PC04', 'malformed policy: base defaults', absOf('docs/reference/big.md'),
    overDoc('docs/reference/big.md', 301),
    null, null, scratchPolicy('pe-bad', '{ nope')],
  ['PC05', 'task-branches example exempts docs/PLANNING.md', absOf('docs/PLANNING.md'), null, null, null, POLICIES.taskBranches],
  ['PC06', 'docs/PLANNING.md under the Hatchery policy', absOf('docs/PLANNING.md'),
    overDoc('docs/PLANNING.md', 320)],
  // Closed records are exempt from the path check by default; list items scope [no-check:].
  ['PA05', 'a finding naming a gone path (closed record)', absOf('docs/findings/2026-01-03-gone.md'), null],
  ['PA06', 'the same finding with anchorExempt emptied', absOf('docs/findings/2026-01-03-gone.md'),
    'post-edit: docs/findings/2026-01-03-gone.md names paths that do not exist: `docs/reference/gone.md`. Fix them, or mark the paragraph [no-check: <reason>] (.claude/rules/docs.md).',
    null, null, scratchPolicy('anchor-all', { edit: { anchorExempt: [] } })],
  ['PA07', 'an indented fenced block', absOf('docs/notes/indented.md'), null],
  ['PA08', '[no-check:] covers its own list item only', absOf('docs/notes/list.md'),
    'post-edit: docs/notes/list.md names paths that do not exist: `docs/reference/also-gone.md`. Fix them, or mark the paragraph [no-check: <reason>] (.claude/rules/docs.md).'],
  // An elided path (a "..." segment) is not a path; a real missing one in the same board line still warns.
  ['PA09', 'elided paths in a board line next to a missing one', absOf('docs/TASKS.md'),
    'post-edit: docs/TASKS.md names paths that do not exist: `src/gone/Real.kt`. Fix them, or mark the paragraph [no-check: <reason>] (.claude/rules/docs.md).'],
];
write('docs/findings/2026-01-03-gone.md', '---\ndate: 2026-01-03\nstatus: resolved\narea: test\n---\n# Gone\n\nIt lived in `docs/reference/gone.md`.\n');
write('docs/notes/indented.md', '# Indented\n\n- step:\n\n    ```\n    cat `docs/reference/gone.md`\n    ```\n');
write('docs/notes/list.md', '# List\n\n- planned `docs/reference/gone.md` [no-check: not yet]\n- also `docs/reference/also-gone.md`\n- fine `docs/reference/clean.md`\n');
write('docs/notes/README.md', '# Notes\n\n`anchors.md` `nocheck.md` `fenced.md` `placeholders.md` `indented.md` `list.md`\n');
write('docs/notes/anchors.md', '# Anchors\n\nSee `docs/reference/clean.md`, `docs/reference/gone.md`, `src/app.txt` and `src/old/`.\n\nAgain `docs/reference/gone.md`.\n');
write('docs/notes/nocheck.md', '# No check\n\nPlanned: `docs/reference/gone.md`. [no-check: not written yet]\n');
write('docs/notes/fenced.md', '# Fenced\n\n```\nls `docs/reference/gone.md`\n```\n\nFine: `docs/reference/clean.md`.\n');
write('docs/notes/placeholders.md', '# Placeholders\n\n`docs/design/decisions/NNNN-title.md`, `docs/findings/<slug>.md`, `docs/*.md`,\n' +
  '`origin/main`, `../decisions/x.md`, `task/T1`, `docs/reference/clean.md#section`, `docs/reference/clean.md:3`.\n');
write('docs/PLANNING.md', lines(320));
write('docs/TASKS.md', '# Tasks\n\n### T1. A task\n**Owns:** `src/.../routing/Gone.kt`, `docs/.../gone.md`, `src/gone/Real.kt` and `src/app.txt`.\n');

for (const [id, label, filePath, expect, rawOverride, fmt, policy, root] of P) {
  if (!selected(id)) continue;
  const stdin = rawOverride != null ? rawOverride : JSON.stringify({
    hook_event_name: 'PostToolUse', tool_name: 'Write', cwd: root || scratch, tool_input: { file_path: filePath },
  });
  const env = envWith({ HOOK_POLICY_FILE: policy || POLICIES.hatchery, POST_EDIT_FORMATTERS_JSON: fmt ? JSON.stringify(fmt) : undefined });
  const r = run('post-edit', stdin, env);
  let ok = false;
  let detail = '';
  if (r.code !== 0) detail = `exit ${r.code}, expected 0; stderr: ${r.stderr.trim()}`;
  else if (expect === null) { ok = r.stdout === ''; detail = 'expected no stdout'; }
  else {
    const d = parseDecision(r.stdout);
    ok = !!d && d.event === 'PostToolUse' && d.context === expect;
    detail = `expected additionalContext ${JSON.stringify(expect)}`;
  }
  report(id, `${label} -> ${expect === null ? 'no output' : 'message'}`, ok, detail, r.stdout);
  if (ok && !opt.verbose) process.stdout.write(`     exit ${r.code}, stdout: ${r.stdout || '(empty)'}\n`);
}

// ---------- post-edit: formatters through cmd.exe on Windows ----------
// A .cmd shim in a directory whose name has a space runs a script that prints the arguments it
// received (got.cmd, exit 3, so the hook reports them) or records them in a file (ok.cmd, exit 0).
// Each case is [id, label, edited file (relative), formatter argv, expected message or null,
// expected recorded arguments (ok.cmd) or undefined, extra env].
const PW_IDS = ['PW01', 'PW02', 'PW03', 'PW04', 'PW05', 'PW06', 'PW07', 'PW08', 'PW09', 'PW10'];
if (process.platform !== 'win32') {
  if (PW_IDS.some(selected)) { skipped++; noteGroup('PW01'); process.stdout.write('SKIP PW formatters through cmd.exe run on Windows only\n'); }
} else {
  const fdir = path.join(scratch, 'fmt dir');
  const record = path.join(fdir, 'ok-received.json');
  fs.mkdirSync(fdir, { recursive: true });
  fs.writeFileSync(path.join(fdir, 'got.js'), 'console.error("got: " + JSON.stringify(process.argv.slice(2))); process.exit(3);\n');
  fs.writeFileSync(path.join(fdir, 'ok.js'), `require("fs").writeFileSync(${JSON.stringify(record)}, JSON.stringify(process.argv.slice(2)));\n`);
  // %~dp0 as an npm shim uses it: the script sits beside the shim.
  fs.writeFileSync(path.join(fdir, 'got.cmd'), `@"${NODE}" "%~dp0got.js" %*\r\n`);
  fs.writeFileSync(path.join(fdir, 'fmtshim.cmd'), `@"${NODE}" "%~dp0got.js" %*\r\n`);
  fs.writeFileSync(path.join(fdir, 'echo.cmd'), `@"${NODE}" "%~dp0got.js" %*\r\n`);
  fs.writeFileSync(path.join(fdir, 'ok.cmd'), `@"${NODE}" "%~dp0ok.js" %*\r\n`);
  const gotCmd = path.join(fdir, 'got.cmd');
  const okCmd = path.join(fdir, 'ok.cmd');
  const upperBat = path.join(fdir, 'UPPER.BAT');
  fs.writeFileSync(upperBat, `@"${NODE}" "%~dp0got.js" %*\r\n`);
  const odd = 'src/a b&c^d!x!(e).txt';
  write(odd, 'x\n');
  write('src/100%PATH%.txt', 'x\n');
  const got = (rel, argv) => `post-edit: formatter ${argv[0]} failed on ${rel}: got: ${JSON.stringify([...argv.slice(1), absOf(rel)])}`;
  const metaArgs = ['--x=a&b|c', 'c d\\', '^<>()', '!PATH!'];
  // The environment copy is a plain object: set PATH under the spelling Windows gave it (Path).
  const pathKey = Object.keys(process.env).find((k) => k.toUpperCase() === 'PATH') || 'PATH';
  const PW = [
    ['PW01', '.cmd formatter by path, metacharacters in the file name and the arguments', odd, [gotCmd, ...metaArgs],
      got(odd, [gotCmd, ...metaArgs])],
    ['PW02', '.cmd formatter that succeeds: no output, the whole path received', odd, [okCmd], null, [absOf(odd)]],
    ['PW03', 'a bare name found on PATH (fmtshim.cmd, %~dp0 intact)', odd, ['fmtshim', '--check'],
      got(odd, ['fmtshim', '--check']), undefined, { [pathKey]: `${fdir};${process.env.PATH}` }],
    ['PW04', 'a bare name resolving to an .exe (findstr) spawns directly: % in the file name runs', 'src/100%PATH%.txt',
      ['findstr', 'x'], null],
    ['PW05', '% in the file name: refused, not run', 'src/100%PATH%.txt', [okCmd],
      `post-edit: formatter ${okCmd} failed on src/100%PATH%.txt: not run: cmd.exe cannot be passed % safely`, null],
    ['PW06', '" in an argument: refused, not run', odd, [okCmd, '--x="&calc"'],
      `post-edit: formatter ${okCmd} failed on ${odd}: not run: cmd.exe cannot be passed " safely`, null],
    ['PW07', 'an .exe formatter (node) is spawned directly: % in the file name runs', 'src/100%PATH%.txt', fmtBad['.txt'],
      `post-edit: formatter ${NODE} failed on src/100%PATH%.txt: bad formatter output`],
    ['PW08', 'an extension in upper case, .BAT', odd, [upperBat, 'x y'], got(odd, [upperBat, 'x y'])],
    ['PW09', 'a cmd.exe builtin name found on no PATH directory (type) is not run: ENOENT as before', odd, ['type'],
      `post-edit: formatter type failed on ${odd}: spawnSync type ENOENT`, undefined, { [pathKey]: fdir }],
    ['PW10', 'echo.cmd on PATH runs, not the cmd.exe builtin echo', odd, ['echo', 'hi'],
      got(odd, ['echo', 'hi']), undefined, { [pathKey]: `${fdir};${process.env.PATH}` }],
  ];
  for (const [id, label, rel, argv, expect, recorded, extra] of PW) {
    if (!selected(id)) continue;
    try { fs.unlinkSync(record); } catch (_) { /* absent */ }
    const fmt = { [path.extname(rel).toLowerCase()]: argv };
    const stdin = JSON.stringify({ hook_event_name: 'PostToolUse', tool_name: 'Write', cwd: scratch, tool_input: { file_path: absOf(rel) } });
    const r = run('post-edit', stdin, envWith(Object.assign({ HOOK_POLICY_FILE: POLICIES.hatchery, POST_EDIT_FORMATTERS_JSON: JSON.stringify(fmt) }, extra)));
    let ok = false;
    let detail = '';
    if (r.code !== 0) detail = `exit ${r.code}, expected 0; stderr: ${r.stderr.trim()}`;
    else if (expect === null ? r.stdout !== '' : !((d) => d && d.context === expect)(parseDecision(r.stdout))) {
      detail = expect === null ? 'expected no stdout' : `expected additionalContext ${JSON.stringify(expect)}`;
    } else if (recorded !== undefined) {
      const seen = fs.existsSync(record) ? fs.readFileSync(record, 'utf8') : null;
      ok = seen === (recorded === null ? null : JSON.stringify(recorded));
      detail = `expected the formatter to record ${JSON.stringify(recorded)}, it recorded ${seen}`;
    } else ok = true;
    report(id, `${label} -> ${expect === null ? 'no output' : 'message'}`, ok, detail, r.stdout);
  }
}

// ---------- the generated handoff map: shared fixtures (ADR 0030; 0030-handoff-map.md) ----------
// The marker line as the sibling gives it (section 1); HM12 keeps it equal to handoff-map.js's.
const MAP_MARKER = "Streams (generated by node .claude/hooks/handoff-map.js from each stream's Summary: line; edit the stream, not the lines below):";
// A map head: title, a blank, the state line, extra (lines ending in \n), a blank, the marker.
const genMapHead = (extra) => `# Handoff\n\nCoordinator state. Subagents follow their brief, not this file.\n${extra || ''}\n${MAP_MARKER}\n`;
// A map whose block holds the given stream lines, as handoff-map.js writes it.
const genMap = (...streamLines) => genMapHead() + (streamLines.length ? `\n${streamLines.join('\n\n')}\n` : '');
// text padded with lines of filler to exactly n bytes (lines of at most 400 bytes).
const sized = (n, text) => {
  let out = text;
  while (Buffer.byteLength(out) + 400 <= n) out += `${'f'.repeat(399)}\n`;
  const r = n - Buffer.byteLength(out);
  return r > 0 ? `${out}${'f'.repeat(r - 1)}\n` : out;
};
// A stream file whose Summary: is line 4, then extra, padded to size bytes when size is given.
const streamOf = (summary, extra, size) => {
  const t = `# S\n\nUpdated: 2026-12-04 by main session\nSummary: ${summary}\n\n## Now\n- work\n${extra || ''}`;
  return size === undefined ? t : sized(size, t);
};
const REGEN = 'post-edit: docs/HANDOFF.md stream lines regenerated from the streams (handoff-map.js); Read it again before editing it.';
const writeTree = (root, files) => {
  for (const [rel, text] of Object.entries(files)) {
    const f = path.join(root, ...rel.split('/'));
    fs.mkdirSync(path.dirname(f), { recursive: true });
    fs.writeFileSync(f, text);
  }
};
const readMap = (root) => { try { return fs.readFileSync(path.join(root, 'docs', 'HANDOFF.md'), 'utf8'); } catch (_) { return null; } };
const mapIs = (want) => (root) => { const got = readMap(root); return got === want || `docs/HANDOFF.md is ${JSON.stringify(got)}, expected ${JSON.stringify(want)}`; };

// ---------- post-edit: the handoff paths (ADR 0014, ADR 0030) ----------
// Each case builds its own scratch root (ph-<id>) so the P cases above keep their tree. A case is
// [id, label, files { relative path: contents }, edited file, expected messages (joined with \n) or null,
// optionally a check of the tree after the run (true or a reason)].
// Messages are checked as a whole, so a stray extra warning fails the case.
{
  const mapOf = (...imports) => `# Handoff\n\nCoordinator state.\n${imports.join('\n')}\n`;
  const PH = [
    ['PH01', '41-line docs/handoff stream warns with its path and 40',
      { 'docs/HANDOFF.md': mapOf('@handoff/x.md'), 'docs/handoff/x.md': lines(41) }, 'docs/handoff/x.md',
      'post-edit: docs/handoff/x.md is 41 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).'],
    ['PH02', '40-line stream is silent',
      { 'docs/HANDOFF.md': mapOf('@handoff/x.md'), 'docs/handoff/x.md': lines(40) }, 'docs/handoff/x.md', null],
    ['PH03', 'map plus streams totalling 121 warns the total and 120',
      { 'docs/HANDOFF.md': mapOf('@handoff/a.md', '@handoff/b.md', '@handoff/c.md') + lines(34, 'm'), 'docs/handoff/a.md': lines(40), 'docs/handoff/b.md': lines(40), 'docs/handoff/c.md': lines(1) },
      'docs/HANDOFF.md',
      'post-edit: the handoff loads 121 lines in total (docs/HANDOFF.md plus docs/handoff/*.md); guideline 120. Close a stream or trim.'],
    ['PH04', 'map plus streams totalling 120 is silent',
      { 'docs/HANDOFF.md': mapOf('@handoff/a.md', '@handoff/b.md') + lines(35, 'm'), 'docs/handoff/a.md': lines(40), 'docs/handoff/b.md': lines(40) },
      'docs/HANDOFF.md', null],
    ['PH05', 'editing a stream also checks the total',
      { 'docs/HANDOFF.md': mapOf('@handoff/a.md', '@handoff/b.md', '@handoff/c.md') + lines(34, 'm'), 'docs/handoff/a.md': lines(40), 'docs/handoff/b.md': lines(40), 'docs/handoff/c.md': lines(1) },
      'docs/handoff/a.md',
      'post-edit: the handoff loads 121 lines in total (docs/HANDOFF.md plus docs/handoff/*.md); guideline 120. Close a stream or trim.'],
    ['PH06', 'a stream the map does not import warns',
      { 'docs/HANDOFF.md': mapOf('@handoff/y.md'), 'docs/handoff/x.md': lines(3), 'docs/handoff/y.md': lines(3) }, 'docs/handoff/x.md',
      'post-edit: docs/handoff/x.md is not imported by docs/HANDOFF.md. Add the line @handoff/x.md or delete the file.'],
    ['PH07', 'a stream the map imports is silent, with no README in the directory',
      { 'docs/HANDOFF.md': mapOf('@handoff/x.md'), 'docs/handoff/x.md': lines(3) }, 'docs/handoff/x.md', null],
    ['PH08', 'a map line @docs/handoff/x.md warns with the doubled path',
      { 'docs/HANDOFF.md': mapOf('@docs/handoff/x.md'), 'docs/handoff/x.md': lines(3) }, 'docs/HANDOFF.md',
      'post-edit: docs/HANDOFF.md imports @docs/handoff/x.md, which resolves to docs/docs/handoff/x.md and does not exist (an import resolves from the importing file\'s directory).'],
    ['PH09', 'a map line @handoff/x.md is silent',
      { 'docs/HANDOFF.md': mapOf('@handoff/x.md'), 'docs/handoff/x.md': lines(3) }, 'docs/HANDOFF.md', null],
    ['PH10', 'root CLAUDE.md importing an existing @docs/HANDOFF.md is silent',
      { 'CLAUDE.md': '# C\n\n@docs/HANDOFF.md\n', 'docs/HANDOFF.md': mapOf() }, 'CLAUDE.md', null],
    ['PH11', 'root CLAUDE.md importing an absent @docs/GONE.md warns',
      { 'CLAUDE.md': '# C\n\n@docs/GONE.md\n' }, 'CLAUDE.md',
      'FAIL CLAUDE.md: @docs/GONE.md resolves to docs/GONE.md, which does not exist'],
    ['PH12', 'an @ line inside a fenced block warns nothing',
      { 'docs/HANDOFF.md': '# Handoff\n\n```\n@docs/GONE.md\n```\n' }, 'docs/HANDOFF.md', null],
    ['PH13', 'an @ inside a code span warns nothing',
      { 'docs/HANDOFF.md': '# Handoff\n\nWrite `@docs/GONE.md` as @handoff/x.md in the map.\n', 'docs/handoff/x.md': lines(3) }, 'docs/HANDOFF.md', null],
    ['PH17', 'a mid-line @ outside a code span is an import (the loader\'s rule) and warns when absent',
      { 'docs/HANDOFF.md': '# Handoff\n\nSee @handoff/gone.md.\n' }, 'docs/HANDOFF.md',
      'post-edit: docs/HANDOFF.md imports @handoff/gone.md, which resolves to docs/handoff/gone.md and does not exist (an import resolves from the importing file\'s directory).'],
    ['PH14', 'a stream line @../x.md resolves from the stream directory',
      { 'docs/HANDOFF.md': mapOf('@handoff/x.md'), 'docs/handoff/x.md': '# X\n@../HANDOFF.md\n' }, 'docs/handoff/x.md', null],
    ['PH15', 'a map holding only @handoff/x.md.old does not list x.md',
      { 'docs/HANDOFF.md': mapOf('@handoff/x.md.old'), 'docs/handoff/x.md': lines(3), 'docs/handoff/x.md.old': lines(3) }, 'docs/handoff/x.md',
      'post-edit: docs/handoff/x.md is not imported by docs/HANDOFF.md. Add the line @handoff/x.md or delete the file.'],
    ['PH16', 'a map line @handoff/x.md inside a fence does not list x.md',
      { 'docs/HANDOFF.md': '# Handoff\n\n```\n@handoff/x.md\n```\n', 'docs/handoff/x.md': lines(3) }, 'docs/handoff/x.md',
      'post-edit: docs/handoff/x.md is not imported by docs/HANDOFF.md. Add the line @handoff/x.md or delete the file.'],
    // ADR 0030: the generated map (0030-handoff-map.md, sections 1 to 3).
    ['PH18', 'a stream edit in a marker tree regenerates the block and says so',
      { 'docs/HANDOFF.md': genMap(), 'docs/handoff/x.md': streamOf('active; the x work') }, 'docs/handoff/x.md', REGEN,
      mapIs(genMap('- `docs/handoff/x.md`: active; the x work'))],
    ['PH19', 'the block is sorted by name in byte order, a blank line between lines',
      { 'docs/HANDOFF.md': genMap(), 'docs/handoff/b.md': streamOf('idle; b'), 'docs/handoff/a.md': streamOf('blocked; a waits on the fleet'), 'docs/handoff/Z.md': streamOf('active; capital Z') },
      'docs/handoff/a.md', REGEN,
      mapIs(genMap('- `docs/handoff/Z.md`: active; capital Z', '- `docs/handoff/a.md`: blocked; a waits on the fleet', '- `docs/handoff/b.md`: idle; b'))],
    ['PH20', 'a Waiting: line adds the suffix; Waiting: none, None. and an empty one do not',
      { 'docs/HANDOFF.md': genMap(), 'docs/handoff/a.md': streamOf('active; a', 'Waiting: may the freeze start?\n'), 'docs/handoff/b.md': streamOf('active; b', 'Waiting: none\n'),
        'docs/handoff/c.md': streamOf('waiting on owner; c', 'Waiting: None.\n'), 'docs/handoff/d.md': streamOf('active; d', 'Waiting:   \n') },
      'docs/handoff/a.md', REGEN,
      mapIs(genMap('- `docs/handoff/a.md`: active; a [owner question]', '- `docs/handoff/b.md`: active; b', '- `docs/handoff/c.md`: waiting on owner; c', '- `docs/handoff/d.md`: active; d'))],
    ['PH21', 'no Summary: in the first six lines shows ? and warns',
      { 'docs/HANDOFF.md': genMap(), 'docs/handoff/x.md': '# X\n\nUpdated: 2026-12-04 by main session\n\n## Now\n- one\nSummary: active; too late\n' }, 'docs/handoff/x.md',
      `WARN docs/handoff/x.md: no Summary: line in its first 6 lines; the map shows ?. Add: Summary: <state>; <what the stream is for or waits on>\n${REGEN}`,
      mapIs(genMap('- `docs/handoff/x.md`: ?'))],
    ['PH22', 'a fifth state shows ? and warns',
      { 'docs/HANDOFF.md': genMap(), 'docs/handoff/x.md': streamOf('paused; x') }, 'docs/handoff/x.md',
      `WARN docs/handoff/x.md: Summary state "paused" is not one of active, waiting on owner, blocked, idle; the map shows ?\n${REGEN}`,
      mapIs(genMap('- `docs/handoff/x.md`: ?'))],
    ['PH23', 'an @ in the summary (here in a code span) shows ? and warns',
      { 'docs/HANDOFF.md': genMap(), 'docs/handoff/x.md': streamOf('active; see `@handoff/y.md`') }, 'docs/handoff/x.md',
      `WARN docs/handoff/x.md: Summary holds an @, which the map would import; the map shows ?\n${REGEN}`,
      mapIs(genMap('- `docs/handoff/x.md`: ?'))],
    ['PH24', 'a summary of 121 characters warns; the line is still generated',
      { 'docs/HANDOFF.md': genMap(), 'docs/handoff/x.md': streamOf(`active; ${'c'.repeat(113)}`) }, 'docs/handoff/x.md',
      `WARN docs/handoff/x.md: Summary is 121 characters; guideline 120. Say what the stream is for or waits on; the rest belongs in Now.\n${REGEN}`,
      mapIs(genMap(`- \`docs/handoff/x.md\`: active; ${'c'.repeat(113)}`))],
    ['PH25', 'a map without the marker is never written, and its streams get no Summary: warning',
      { 'docs/HANDOFF.md': mapOf('@handoff/x.md'), 'docs/handoff/x.md': streamOf('paused; x') }, 'docs/handoff/x.md', null,
      mapIs(mapOf('@handoff/x.md'))],
    ['PH26', 'a stream of 6,001 bytes warns the trim text',
      { 'docs/HANDOFF.md': genMap('- `docs/handoff/x.md`: active; x'), 'docs/handoff/x.md': streamOf('active; x', '', 6001) }, 'docs/handoff/x.md',
      'WARN docs/handoff/x.md: 6001 bytes; guideline 6000. Trim: done work out (git has it), evidence to a finding, standing facts to docs/reference/, later work to docs/ideas/ (.claude/skills/handoff/size.md).'],
    ['PH26b', 'a stream of 12,001 bytes warns the split text',
      { 'docs/HANDOFF.md': genMap('- `docs/handoff/x.md`: active; x'), 'docs/handoff/x.md': streamOf('active; x', '', 12001) }, 'docs/handoff/x.md',
      'WARN docs/handoff/x.md: 12001 bytes; guideline 6000, split point 12000. Split it by workstream, or move its dated record to docs/reference/ and findings (.claude/skills/handoff/size.md).'],
    ['PH26c', 'a stream of 6,000 bytes is silent',
      { 'docs/HANDOFF.md': genMap('- `docs/handoff/x.md`: active; x'), 'docs/handoff/x.md': streamOf('active; x', '', 6000) }, 'docs/handoff/x.md', null],
    ['PH27', 'a single-file map of 4,800 bytes warns what it loads (the hook speaks from four fifths)',
      { 'docs/HANDOFF.md': sized(4800, '# Handoff\n\n') }, 'docs/HANDOFF.md',
      'WARN docs/HANDOFF.md: loads 4800 bytes; guideline 6000. Close finished streams, shorten Summary: clauses, or trim the single file (.claude/skills/handoff/size.md).'],
    ['PH27b', 'the same at 4,799 bytes is silent',
      { 'docs/HANDOFF.md': sized(4799, '# Handoff\n\n') }, 'docs/HANDOFF.md', null],
    ['PH27c', 'an @ map loading 4,800 bytes with its stream names the migration',
      { 'docs/HANDOFF.md': mapOf('@handoff/x.md'), 'docs/handoff/x.md': sized(4800 - Buffer.byteLength(mapOf('@handoff/x.md')), '# X\n') }, 'docs/handoff/x.md',
      'WARN docs/HANDOFF.md: loads 4800 bytes with the 1 files it imports; guideline 6000. Replace @handoff/ lines by the generated block (.claude/skills/handoff/split.md, Migrate).'],
    ['PH28', 'a marker map listing 30 streams of 40 lines prints no 40 and no total',
      Object.assign({ 'docs/HANDOFF.md': genMap() }, ...Array.from({ length: 30 }, (_, i) => ({ [`docs/handoff/s${String(i).padStart(2, '0')}.md`]: `# S\nSummary: active; stream ${i}\n${lines(38)}` }))),
      'docs/HANDOFF.md', REGEN],
    ['PH29', 'a marker map with 41 hand-written lines warns its 40',
      { 'docs/HANDOFF.md': `${genMapHead(lines(36, 'm'))}\n- \`docs/handoff/x.md\`: active; x\n`, 'docs/handoff/x.md': streamOf('active; x') }, 'docs/HANDOFF.md',
      'post-edit: docs/HANDOFF.md is 41 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).'],
  ];
  for (const [id, label, files, edited, expect, after] of PH) {
    if (!selected(id)) continue;
    const root = path.join(scratch, `ph-${id}`);
    for (const [rel, text] of Object.entries(files)) {
      const f = path.join(root, ...rel.split('/'));
      fs.mkdirSync(path.dirname(f), { recursive: true });
      fs.writeFileSync(f, text);
    }
    const stdin = JSON.stringify({ hook_event_name: 'PostToolUse', tool_name: 'Write', cwd: root, tool_input: { file_path: path.join(root, ...edited.split('/')) } });
    const r = run('post-edit', stdin, envWith({ HOOK_POLICY_FILE: POLICIES.hatchery }));
    let ok = false;
    let detail = '';
    if (r.code !== 0) detail = `exit ${r.code}, expected 0; stderr: ${r.stderr.trim()}`;
    else if (expect === null) { ok = r.stdout === ''; detail = 'expected no stdout'; }
    else {
      const d = parseDecision(r.stdout);
      ok = !!d && d.event === 'PostToolUse' && d.context === expect;
      detail = `expected additionalContext ${JSON.stringify(expect)}`;
    }
    if (ok && after) {
      const v = after(root);
      ok = v === true;
      if (!ok) detail = v;
    }
    report(id, `${label} -> ${expect === null ? 'no output' : 'message'}`, ok, detail, r.stdout);
  }
  // A map the hook cannot write (read-only) stays stale; the hook says so and still exits 0. SKIPs
  // where a read-only file stays writable (running as root).
  if (selected('PH30')) {
    const root = path.join(scratch, 'ph-PH30');
    const map = genMap('- `docs/handoff/a.md`: active; a');
    writeTree(root, { 'docs/HANDOFF.md': map, 'docs/handoff/a.md': streamOf('active; a'), 'docs/handoff/b.md': streamOf('active; b, new') });
    const mapFile = path.join(root, 'docs', 'HANDOFF.md');
    fs.chmodSync(mapFile, 0o444);
    let writable = false;
    try { fs.closeSync(fs.openSync(mapFile, 'r+')); writable = true; } catch (_) { /* read-only, as wanted */ }
    if (writable) {
      skipped++; noteGroup('PH30'); process.stdout.write('SKIP PH30 a read-only file stays writable here (root?)\n');
    } else {
      const stdin = JSON.stringify({ hook_event_name: 'PostToolUse', tool_name: 'Write', cwd: root, tool_input: { file_path: path.join(root, 'docs', 'handoff', 'b.md') } });
      const r = run('post-edit', stdin, envWith({ HOOK_POLICY_FILE: POLICIES.hatchery }));
      const d = parseDecision(r.stdout);
      const want = /^post-edit: handoff-map: cannot write docs\/HANDOFF\.md \(E[A-Z]+\); its stream lines were not regenerated\. Fix that, then run: node \.claude\/hooks\/handoff-map\.js$/;
      const ok = r.code === 0 && !!d && want.test(d.context || '') && readMap(root) === map;
      report('PH30', 'a read-only map: the hook prints why it could not regenerate, exit 0, map unchanged', ok,
        `exit ${r.code}, context ${JSON.stringify(d && d.context)}`, r.stdout);
    }
    fs.chmodSync(mapFile, 0o644);
  }
}

// ---------- handoff-map.js, the map generator (group HM; ADR 0030, 0030-handoff-map.md section 2) ----------
// Each case runs the script as a child process on its own scratch root (hm-<id>), from that root
// unless the case passes the root as an argument. [id, label, files, args, expected exit, expected
// stdout, a check of the tree (true or a reason) or null]. Stdout is compared whole.
{
  const MAP_JS = path.join(HOOKS, 'handoff-map.js');
  const runMap = (root, args, cwd) => spawnSync(NODE, [MAP_JS, ...args], { cwd: cwd || root, encoding: 'utf8', timeout: 30000, env: envWith({}) });
  const two = { 'docs/handoff/a.md': streamOf('active; a', 'Waiting: which host?\n'), 'docs/handoff/b.md': streamOf('idle; b') };
  const twoMap = genMap('- `docs/handoff/a.md`: active; a [owner question]', '- `docs/handoff/b.md`: idle; b');
  const STALE = (f) => `WARN docs/HANDOFF.md: the line for docs/handoff/${f} is not what the stream generates; run: node .claude/hooks/handoff-map.js\n`;
  const untouched = (want) => mapIs(want);
  const crlf = (s) => s.replace(/\n/g, '\r\n');
  // A head quoting the marker line in a fenced block, with hand-written text after the fence.
  const FENCED_HEAD = `# Handoff\n\nThe map ends like this:\n\n\`\`\`\n${MAP_MARKER}\n\n- \`docs/handoff/x.md\`: active; x\n\`\`\`\n\nHand-written text after the fence that must survive.\n\n`;
  const HM = [
    ['HM01', 'write mode rewrites a stale block and prints the count', Object.assign({ 'docs/HANDOFF.md': genMap('- `docs/handoff/a.md`: old') }, two), [], 0,
      'handoff-map: 2 streams, map rewritten\n', mapIs(twoMap)],
    ['HM02', 'a second run prints unchanged', Object.assign({ 'docs/HANDOFF.md': twoMap }, two), [], 0,
      'handoff-map: 2 streams, unchanged\n', mapIs(twoMap)],
    ['HM03', 'no marker: nothing written, the Migrate pointer', Object.assign({ 'docs/HANDOFF.md': '# Handoff\n\n@handoff/a.md\n' }, two), [], 0,
      'handoff-map: docs/HANDOFF.md has no "Streams (generated by" line; nothing written (.claude/skills/handoff/split.md, Migrate)\n', untouched('# Handoff\n\n@handoff/a.md\n')],
    ['HM04', '--check on a stale line: the WARN, 1 stale, exit 0, nothing written',
      Object.assign({ 'docs/HANDOFF.md': genMap('- `docs/handoff/a.md`: active; a [owner question]', '- `docs/handoff/b.md`: active; b') }, two), ['--check'], 0,
      `${STALE('b.md')}handoff-map: 2 streams, 1 stale\n`, untouched(genMap('- `docs/handoff/a.md`: active; a [owner question]', '- `docs/handoff/b.md`: active; b'))],
    ['HM05', '--check: a deleted stream still in the block is stale',
      Object.assign({ 'docs/HANDOFF.md': genMap('- `docs/handoff/a.md`: active; a [owner question]', '- `docs/handoff/b.md`: idle; b', '- `docs/handoff/gone.md`: active; gone') }, two), ['--check'], 0,
      `${STALE('gone.md')}handoff-map: 2 streams, 1 stale\n`, null],
    ['HM06', 'a CRLF map stays CRLF', Object.assign({ 'docs/HANDOFF.md': crlf(genMap()) }, two), [], 0,
      'handoff-map: 2 streams, map rewritten\n', mapIs(crlf(twoMap))],
    // The last stream closed by git rm takes the directory with it: with the marker, zero streams.
    ['HM07', 'marker, no docs/handoff/ (last stream closed): the leftover line goes', { 'docs/HANDOFF.md': genMap('- `docs/handoff/gone.md`: active; gone [owner question]') }, [], 0,
      'handoff-map: 0 streams, map rewritten\n', mapIs(genMap())],
    ['HM07b', '--check, marker, no docs/handoff/: the leftover line is stale', { 'docs/HANDOFF.md': genMap('- `docs/handoff/gone.md`: active; gone [owner question]') }, ['--check'], 0,
      `${STALE('gone.md')}handoff-map: 0 streams, 1 stale\n`, null],
    ['HM07c', 'no marker and no docs/handoff/: nothing to do', { 'docs/HANDOFF.md': '# Handoff\n\n## Now\n' }, [], 0,
      'handoff-map: no docs/handoff/; nothing to do\n', mapIs('# Handoff\n\n## Now\n')],
    ['HM08', 'docs/HANDOFF.md unreadable (a directory): exit 1, the reason on stderr, nothing on stdout but warnings',
      Object.assign({ 'docs/HANDOFF.md/x': 'x\n' }, two), [], 1, '', null],
    ['HM09', '--check: text below the marker that is not a stream line warns once, never stale',
      Object.assign({ 'docs/HANDOFF.md': `${twoMap}\nA note someone typed here.\nAnd another.\n` }, two), ['--check'], 0,
      'WARN docs/HANDOFF.md: text below the marker line is not a stream line; the next run overwrites it\nhandoff-map: 2 streams, 0 stale\n', null],
    ['HM10', 'the root as an argument, run from elsewhere; the stream warnings print before the last line',
      { 'docs/HANDOFF.md': genMap(), 'docs/handoff/x.md': streamOf('paused; x') }, ['<root>'], 0,
      'WARN docs/handoff/x.md: Summary state "paused" is not one of active, waiting on owner, blocked, idle; the map shows ?\nhandoff-map: 1 streams, map rewritten\n',
      mapIs(genMap('- `docs/handoff/x.md`: ?'))],
    ['HM11', 'an unknown flag is a usage error, exit 2', Object.assign({ 'docs/HANDOFF.md': genMap() }, two), ['--chek'], 2, '', mapIs(genMap())],
    ['HM13', '--check without the marker: no generated block, exit 0', Object.assign({ 'docs/HANDOFF.md': '# Handoff\n' }, two), ['--check'], 0,
      'handoff-map: no generated block\n', null],
    ['HM14', 'the marker as the last line without a newline gets one, then the block',
      Object.assign({ 'docs/HANDOFF.md': genMap().slice(0, -1) }, two), [], 0, 'handoff-map: 2 streams, map rewritten\n', mapIs(twoMap)],
    // A marker line inside a fenced block (a quoted example) is not the marker: the text after the
    // fence is the owner's and must survive.
    ['HM15', 'a marker line inside a fenced block above the real one is skipped; the text after the fence survives',
      Object.assign({ 'docs/HANDOFF.md': `${FENCED_HEAD}${MAP_MARKER}\n` }, two), [], 0, 'handoff-map: 2 streams, map rewritten\n',
      mapIs(`${FENCED_HEAD}${MAP_MARKER}\n\n- \`docs/handoff/a.md\`: active; a [owner question]\n\n- \`docs/handoff/b.md\`: idle; b\n`)],
    ['HM16', 'Waiting: the bold and list-item spellings ask; the conventional empties do not; a bare Waiting: over bullets and a Waiting heading warn',
      { 'docs/HANDOFF.md': genMap(),
        'docs/handoff/a.md': streamOf('active; a', '**Waiting:** may we ship?\n'), 'docs/handoff/b.md': streamOf('active; b', '- Waiting: which host?\n'),
        'docs/handoff/c.md': streamOf('active; c', '**Waiting**: the wording\n'),
        'docs/handoff/d.md': streamOf('active; d', 'Waiting: (none)\n- Waiting: n/a.\nWaiting: -\n**Waiting:** Nothing\nWaiting: none yet\nWaiting: NONE.\nWaiting:\n'),
        'docs/handoff/e.md': streamOf('active; e', 'Waiting:\n- may we ship?\n'), 'docs/handoff/f.md': streamOf('active; f', '\n## Waiting\n\nMay we ship?\n'),
        'docs/handoff/g.md': streamOf('active; g', '```\nWaiting: an example in a fence\n```\n') },
      [], 0,
      'WARN docs/handoff/e.md: a bare Waiting: line is followed by indented or bulleted lines, which the map does not read; it shows no [owner question]. Put the question on the Waiting: line itself.\n' +
        'WARN docs/handoff/f.md: a Waiting heading holds what the map does not read; it shows no [owner question]. Put the question on one Waiting: line instead.\n' +
        'handoff-map: 7 streams, map rewritten\n',
      mapIs(genMap('- `docs/handoff/a.md`: active; a [owner question]', '- `docs/handoff/b.md`: active; b [owner question]', '- `docs/handoff/c.md`: active; c [owner question]',
        '- `docs/handoff/d.md`: active; d', '- `docs/handoff/e.md`: active; e', '- `docs/handoff/f.md`: active; f', '- `docs/handoff/g.md`: active; g'))],
    ['HM17', 'Summary: spacing around the separator is normalised, not a missing clause',
      { 'docs/HANDOFF.md': genMap(), 'docs/handoff/a.md': '# A\nSummary:  active; two spaces\n', 'docs/handoff/b.md': '# B\nSummary: blocked;no space\n', 'docs/handoff/c.md': '# C\nSummary: idle;\n' },
      [], 0, 'WARN docs/handoff/c.md: Summary has no clause after "idle; "; the map shows ?. Add: Summary: <state>; <what the stream is for or waits on>\nhandoff-map: 3 streams, map rewritten\n',
      mapIs(genMap('- `docs/handoff/a.md`: active; two spaces', '- `docs/handoff/b.md`: blocked; no space', '- `docs/handoff/c.md`: ?'))],
  ];
  for (const [id, label, files, args, code, expect, after] of HM) {
    if (!selected(id)) continue;
    const root = path.join(scratch, `hm-${id}`);
    writeTree(root, files);
    const elsewhere = args.includes('<root>');
    const r = runMap(root, args.map((a) => (a === '<root>' ? root : a)), elsewhere ? scratch : root);
    let ok = r.status === code && (r.stdout || '') === expect;
    let detail = `exit ${r.status}, expected ${code}; stdout ${JSON.stringify(r.stdout)}, expected ${JSON.stringify(expect)}; stderr ${JSON.stringify(r.stderr)}`;
    if (ok && code === 1) { ok = /^handoff-map: cannot read docs\/HANDOFF\.md \(E[A-Z]+\)\n$/.test(r.stderr || ''); detail = `stderr ${JSON.stringify(r.stderr)}`; }
    if (ok && code === 2) { ok = /^handoff-map: unknown flag --chek\nusage: /.test(r.stderr || ''); detail = `stderr ${JSON.stringify(r.stderr)}`; }
    if (ok && after) { const v = after(root); ok = v === true; if (!ok) detail = v; }
    report(id, `handoff-map.js ${args.join(' ')}: ${label} -> exit ${code}`, ok, detail, r.stdout);
  }
  // The marker policy.js keeps as a fallback and the one the sibling gives are handoff-map.js's.
  if (selected('HM12')) {
    let hm = null;
    try { hm = require(MAP_JS); } catch (e) { hm = { error: e.message }; }
    const pol = fs.readFileSync(path.join(HOOKS, 'policy.js'), 'utf8');
    const ok = !!hm && hm.MARKER === MAP_MARKER && MAP_MARKER.startsWith(hm.MARKER_PREFIX) &&
      pol.includes(`const MAP_MARKER_PREFIX = '${hm.MARKER_PREFIX}';`) &&
      JSON.stringify(hm.STATES) === JSON.stringify(['active', 'waiting on owner', 'blocked', 'idle']) && hm.SUFFIX === ' [owner question]';
    report('HM12', 'the promised constants: the marker line, its prefix (and policy.js\'s copy), the four states, the suffix', ok,
      `handoff-map.js exports ${JSON.stringify(hm && { MARKER: hm.MARKER, MARKER_PREFIX: hm.MARKER_PREFIX, STATES: hm.STATES, SUFFIX: hm.SUFFIX, error: hm.error })}`);
  }
}

// ---------- pusher check 7: policy.js --cap-check (docCap, shared with post-edit) ----------
// One scratch root (cap/) with a list file per case, run from that root as the pusher runs it from
// the repository's. A case is [id, label, listed paths, policy file, expected exit, expected stdout
// (a string, or a function of stdout returning true or a reason)]. Every run ends its stdout with
// the sentinel "cap-check: <N> files, <W> over guideline, <F> FAIL" (N files checked against a
// guideline, W WARN lines, F FAIL lines); a size only warns and exits 0 (ADR 0030), exit 1 is kept
// for a check that cannot run or read. Check 7 treats a run without the sentinel as a FAIL, which is
// how an older policy.js or a crash shows.
const PUSHER_CAP_LINE = 'l=$(mktemp); git -c core.quotePath=false ls-files -- \'docs/*.md\' > "$l"; node .claude/hooks/policy.js --cap-check "$l"; rm -f "$l"';
{
  const root = path.join(scratch, 'cap');
  const files = {
    'docs/reference/big.md': lines(301),
    'docs/reference/small.md': lines(300),
    'docs/design/proposals/0001-long.md': lines(320),
    'docs/HANDOFF.md': lines(41),
    'docs/handoff/x.md': lines(41),
    'docs/handoff/huge.md': lines(301),
    'docs/reference/marked.md': `# Long\n\n[length: one procedure read start to finish]\n${lines(298)}`,
    'docs/reference/blankmark.md': `# Long\n\n[length: ]\n${lines(298)}`,
    'docs/reference/latemark.md': `# Long\n${lines(9, 'pad')}[length: one procedure read start to finish]\n${lines(290)}`,
    'docs/reference/nospace.md': `# Long\n\n[length:x]\n${lines(298)}`,
    'docs/reference/fenced.md': `# Long\n\`\`\`\n[length: one procedure read start to finish]\n\`\`\`\n${lines(297)}`,
    'docs/handoff/marked.md': `# Stream\n[length: one procedure read start to finish]\n${lines(39)}`,
    'docs/handoff/b6001.md': streamOf('active; x', '', 6001),
    'docs/handoff/b12001.md': streamOf('active; x', '', 12001),
  };
  for (const [rel, text] of Object.entries(files)) {
    const f = path.join(root, ...rel.split('/'));
    fs.mkdirSync(path.dirname(f), { recursive: true });
    fs.writeFileSync(f, text);
  }
  const BIG = 'WARN docs/reference/big.md: 301 lines, over 300 without [length: <reason>]. Cut, move or split it, or state the reason (.claude/rules/docs.md).\n';
  const CAP = [
    ['CAP01', 'exempt doc over 300', ['docs/reference/big.md', 'docs/reference/small.md'],
      scratchPolicy('cap-exempt', { edit: { capExempt: ['docs/reference/big.md'] } }), 0, 'cap-check: 1 files, 0 over guideline, 0 FAIL\n'],
    ['CAP02', 'the same doc, not exempt', ['docs/reference/big.md', 'docs/reference/small.md'],
      POLICIES.hatchery, 0, `${BIG}cap-check: 2 files, 1 over guideline, 0 FAIL\n`],
    ['CAP03', 'exempt by pattern, handoff files still warn at 40', ['docs/HANDOFF.md', 'docs/handoff/x.md', 'docs/reference/big.md'],
      scratchPolicy('cap-all', { edit: { capExempt: ['docs/*'] } }), 0,
      'WARN docs/HANDOFF.md: 41 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).\nWARN docs/handoff/x.md: 41 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).\ncap-check: 2 files, 2 over guideline, 0 FAIL\n'],
    ['CAP04', 'proposal over 300, absent policy', ['docs/design/proposals/0001-long.md'], POLICIES.none, 0,
      'cap-check: 0 files, 0 over guideline, 0 FAIL\n'],
    ['CAP05', 'handoff over 300: one WARN, the 40', ['docs/handoff/huge.md'], POLICIES.hatchery, 0,
      'WARN docs/handoff/huge.md: 301 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).\ncap-check: 1 files, 1 over guideline, 0 FAIL\n'],
    ['CAP06', 'malformed policy fails loudly', ['docs/reference/small.md'], scratchPolicy('cap-bad', '{ nope'), 1,
      (out) => /^FAIL policy: .+\ncap-check: 0 files, 0 over guideline, 1 FAIL\n$/.test(out) || 'expected one "FAIL policy: ..." line and the sentinel'],
    ['CAP07', 'unknown policy key fails loudly', ['docs/reference/small.md'],
      scratchPolicy('cap-key', { edit: { capExemt: ['docs/*'] } }), 1,
      (out) => /^FAIL policy: .*unknown key edit\.capExemt\ncap-check: 0 files, 0 over guideline, 1 FAIL\n$/.test(out) || 'expected a "FAIL policy: ... unknown key" line and the sentinel'],
    ['CAP08', 'listed file deleted in the working tree is skipped', ['docs/reference/gone.md', 'docs/reference/big.md'],
      POLICIES.hatchery, 0, `${BIG}cap-check: 1 files, 1 over guideline, 0 FAIL\n`],
    ['CAP12', 'listed path unreadable (a directory)', ['docs/reference'], POLICIES.hatchery, 1,
      (out) => /^FAIL docs\/reference: cannot read \(E[A-Z]+\)\ncap-check: 0 files, 0 over guideline, 1 FAIL\n$/.test(out) || 'expected one "FAIL docs/reference: cannot read" line and the sentinel'],
    // ADR 0023: over 300 warns only without [length: <reason>] in the first 10 lines; a marked doc
    // is checked (counted in N) and prints nothing; the handoff 40 warns, marker or not (ADR 0030).
    ['CAP16', 'marked doc over 300 is checked and passes', ['docs/reference/marked.md', 'docs/reference/small.md'],
      POLICIES.hatchery, 0, 'cap-check: 2 files, 0 over guideline, 0 FAIL\n'],
    ['CAP17', '[length: ] is no marker', ['docs/reference/blankmark.md'], POLICIES.hatchery, 0,
      'WARN docs/reference/blankmark.md: 301 lines, over 300 without [length: <reason>]. Cut, move or split it, or state the reason (.claude/rules/docs.md).\ncap-check: 1 files, 1 over guideline, 0 FAIL\n'],
    ['CAP18', 'the marker on line 11 is not read', ['docs/reference/latemark.md'], POLICIES.hatchery, 0,
      'WARN docs/reference/latemark.md: 301 lines, over 300 without [length: <reason>]. Cut, move or split it, or state the reason (.claude/rules/docs.md).\ncap-check: 1 files, 1 over guideline, 0 FAIL\n'],
    ['CAP21', '[length:x] without a space is a marker', ['docs/reference/nospace.md'], POLICIES.hatchery, 0, 'cap-check: 1 files, 0 over guideline, 0 FAIL\n'],
    ['CAP22', 'a marker inside a code fence in the first 10 lines counts', ['docs/reference/fenced.md'], POLICIES.hatchery, 0, 'cap-check: 1 files, 0 over guideline, 0 FAIL\n'],
    ['CAP19', 'a marked handoff stream still warns its 40', ['docs/handoff/marked.md'], POLICIES.hatchery, 0,
      'WARN docs/handoff/marked.md: 41 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).\ncap-check: 1 files, 1 over guideline, 0 FAIL\n'],
    ['CAP20', 'exempt by pattern, an unmarked doc over 300 is not checked', ['docs/reference/latemark.md', 'docs/reference/big.md'],
      scratchPolicy('cap-ref', { edit: { capExempt: ['docs/reference/*'] } }), 0, 'cap-check: 0 files, 0 over guideline, 0 FAIL\n'],
    // ADR 0030 item 5: sizes guide and never refuse; a handoff over 40 and a doc over 300 together
    // print two WARN lines and exit 0.
    ['CAP26', 'a 41-line handoff and a 301-line doc warn, exit 0', ['docs/HANDOFF.md', 'docs/reference/big.md'], POLICIES.hatchery, 0,
      `WARN docs/HANDOFF.md: 41 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).\n${BIG}cap-check: 2 files, 2 over guideline, 0 FAIL\n`],
    // ADR 0030 item 6: a stream's bytes (0030-handoff-map.md, section 3).
    ['CAP23', 'a stream of 6,001 bytes warns the trim text, exit 0', ['docs/handoff/b6001.md'], POLICIES.hatchery, 0,
      'WARN docs/handoff/b6001.md: 6001 bytes; guideline 6000. Trim: done work out (git has it), evidence to a finding, standing facts to docs/reference/, later work to docs/ideas/ (.claude/skills/handoff/size.md).\ncap-check: 1 files, 1 over guideline, 0 FAIL\n'],
    ['CAP24', 'a stream of 12,001 bytes warns the split text, exit 0, whatever edit.capExempt says', ['docs/handoff/b12001.md'],
      scratchPolicy('cap-all-24', { edit: { capExempt: ['docs/*'] } }), 0,
      'WARN docs/handoff/b12001.md: 12001 bytes; guideline 6000, split point 12000. Split it by workstream, or move its dated record to docs/reference/ and findings (.claude/skills/handoff/size.md).\ncap-check: 1 files, 1 over guideline, 0 FAIL\n'],
  ];
  for (const [id, label, listed, policy, code, expect] of CAP) {
    if (!selected(id)) continue;
    const list = path.join(root, `list-${id}.txt`);
    fs.writeFileSync(list, listed.map((p) => `${p}\n`).join(''));
    const r = spawnSync(NODE, [path.join(HOOKS, 'policy.js'), '--cap-check', list],
      { cwd: root, encoding: 'utf8', timeout: 30000, env: envWith({ HOOK_POLICY_FILE: policy }) });
    const out = r.stdout || '';
    let ok = r.status === code;
    let detail = `exit ${r.status}, expected ${code}; stderr: ${(r.stderr || '').trim()}`;
    if (ok) {
      const v = typeof expect === 'function' ? expect(out) : out === expect || `expected stdout ${JSON.stringify(expect)}`;
      ok = v === true;
      if (!ok) detail = v;
    }
    report(id, `--cap-check: ${label} -> exit ${code}`, ok, detail, out);
  }
  // ADR 0030 item 7: the map's 40 counts its hand-written lines, up to and including the marker.
  if (selected('CAP25')) {
    const root25 = path.join(scratch, 'cap-25');
    const block = Array.from({ length: 26 }, (_, i) => `- \`docs/handoff/s${i}.md\`: active; s${i}`);
    const map = `${genMapHead(lines(3, 'm'))}\n${block.join('\n\n')}\n`; // 8 lines to the marker, 60 in all
    writeTree(root25, { 'docs/HANDOFF.md': map, 'list.txt': 'docs/HANDOFF.md\n' });
    const r = spawnSync(NODE, [path.join(HOOKS, 'policy.js'), '--cap-check', 'list.txt'],
      { cwd: root25, encoding: 'utf8', timeout: 30000, env: envWith({ HOOK_POLICY_FILE: POLICIES.hatchery }) });
    const want = 'cap-check: 1 files, 0 over guideline, 0 FAIL\n';
    const n = (map.match(/\n/g) || []).length;
    report('CAP25', `--cap-check: a marker map of ${n} lines with 8 hand-written prints nothing -> exit 0`, r.status === 0 && r.stdout === want && n === 60,
      `exit ${r.status}, stdout ${JSON.stringify(r.stdout)}, expected ${JSON.stringify(want)}; map lines ${n}`, r.stdout);
  }
  // A marker line quoted in a fenced block is not the marker: the 40 counts to the real one.
  if (selected('CAP27')) {
    const root27 = path.join(scratch, 'cap-27');
    const map = `# Handoff\n\n\`\`\`\n${MAP_MARKER}\n\`\`\`\n${lines(36)}\n${MAP_MARKER}\n`; // 43 lines to the real marker
    writeTree(root27, { 'docs/HANDOFF.md': map, 'list.txt': 'docs/HANDOFF.md\n' });
    const r = spawnSync(NODE, [path.join(HOOKS, 'policy.js'), '--cap-check', 'list.txt'],
      { cwd: root27, encoding: 'utf8', timeout: 30000, env: envWith({ HOOK_POLICY_FILE: POLICIES.hatchery }) });
    const want = 'WARN docs/HANDOFF.md: 43 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).\ncap-check: 1 files, 1 over guideline, 0 FAIL\n';
    report('CAP27', '--cap-check: a marker line inside a fence is skipped; the map\'s 40 counts to the real marker -> exit 0', r.status === 0 && r.stdout === want,
      `exit ${r.status}, stdout ${JSON.stringify(r.stdout)}, expected ${JSON.stringify(want)}`, r.stdout);
  }
  if (selected('CAP09')) {
    const r = spawnSync(NODE, [path.join(HOOKS, 'policy.js'), '--cap-check'], { encoding: 'utf8', env: envWith({ HOOK_POLICY_FILE: POLICIES.hatchery }) });
    report('CAP09', '--cap-check without a list file -> exit 2, usage line, a FAIL line and the sentinel',
      r.status === 2 && /^usage: /.test(r.stderr || '') && r.stdout === 'FAIL usage: --cap-check needs a list file\ncap-check: 0 files, 0 over guideline, 1 FAIL\n',
      `exit ${r.status}, stderr ${JSON.stringify(r.stderr)}`, r.stdout);
  }
  // An older policy.js does not know the flag; an unknown flag stands in for it: it prints the
  // effective policy, exits 0 and never the sentinel, which check 7 must read as a FAIL.
  if (selected('CAP13')) {
    const list = path.join(root, 'list-CAP13.txt');
    fs.writeFileSync(list, 'docs/reference/big.md\n');
    const r = spawnSync(NODE, [path.join(HOOKS, 'policy.js'), '--cap-chek', list],
      { cwd: root, encoding: 'utf8', env: envWith({ HOOK_POLICY_FILE: POLICIES.hatchery }) });
    report('CAP13', 'an unknown flag (an older policy.js) prints no cap-check line', !/^cap-check: /m.test(r.stdout || ''),
      'the sentinel appeared', r.stdout);
  }
  // A non-ASCII file name over the threshold, through the pusher's real line on a scratch git repository:
  // without core.quotePath=false git lists it quoted, as "docs/caf\303\251-big.md", and the file is skipped.
  if (selected('CAP14')) {
    const repo = path.join(scratch, 'capgit');
    fs.mkdirSync(path.join(repo, 'docs'), { recursive: true });
    git(repo, 'init', '-q');
    fs.writeFileSync(path.join(repo, 'docs', 'café-big.md'), lines(301));
    git(repo, 'add', '--', 'docs/café-big.md');
    const line = PUSHER_CAP_LINE.replace('.claude/hooks/policy.js', `"${path.join(HOOKS, 'policy.js').replace(/\\/g, '/')}"`);
    const r = spawnSync('bash', ['-c', line], { cwd: repo, encoding: 'utf8', timeout: 30000, env: envWith({ HOOK_POLICY_FILE: POLICIES.hatchery }) });
    const want = 'WARN docs/café-big.md: 301 lines, over 300 without [length: <reason>]. Cut, move or split it, or state the reason (.claude/rules/docs.md).\ncap-check: 1 files, 1 over guideline, 0 FAIL\n';
    report('CAP14', 'a non-ASCII doc over 300 warns through the pusher line', r.stdout === want,
      `expected ${JSON.stringify(want)}; stderr ${(r.stderr || '').trim()}`, r.stdout);
  }
  // CAP10 and CAP11 run PUSHER_CAP_LINE; this case keeps it equal to the backticked command of
  // .claude/agents/pusher.md that holds --cap-check, so the copy above cannot drift.
  // A project that never took the base's agents has no pusher.md: the case SKIPs there.
  if (selected('CAP15') && !fs.existsSync(path.join(__dirname, '..', 'agents', 'pusher.md'))) {
    skipped++; noteGroup('CAP15'); process.stdout.write('SKIP CAP15 .claude/agents/pusher.md is absent\n');
  } else if (selected('CAP15')) {
    const spans = fs.readFileSync(path.join(__dirname, '..', 'agents', 'pusher.md'), 'utf8').match(/`[^`\n]+`/g) || [];
    const hits = spans.map((x) => x.slice(1, -1)).filter((x) => x.includes('--cap-check'));
    report('CAP15', 'pusher.md check 7 holds exactly the line the harness tests', hits.length === 1 && hits[0] === PUSHER_CAP_LINE,
      `found ${JSON.stringify(hits)}`);
  }
  // The pusher's line must pass the guard, for the pusher and the main session.
  guardCase('CAP10', { command: PUSHER_CAP_LINE, agent: 'pusher' }, 'allow');
  guardCase('CAP11', { command: PUSHER_CAP_LINE }, 'allow');
}

// ---------- usage-gate (0002-hook-specs-usage.md, section 3) ----------
const home = path.join(scratch, 'home');
fs.mkdirSync(path.join(home, '.claude'), { recursive: true });
// One usage file per session (ADR 0011): every U, UX and UO case runs as session SID and writes its
// state to that session's file; UG cases write it for the session_id in their payload.
const SID = 'sess-gate';
const stateDir = path.join(home, '.claude', 'usage-state');
fs.mkdirSync(stateDir, { recursive: true });
const stateFileFor = (sid) => path.join(stateDir, `${sid}.json`);
const stateFile = stateFileFor(SID);
const gateInput = (extra) => JSON.stringify(Object.assign({ hook_event_name: 'PreToolUse', tool_name: 'Agent', tool_input: {}, session_id: SID }, extra));
// The scratch HOME, and no CLAUDE_CONFIG_DIR from the session running the suite, so the account
// label is read from the scratch home (none there unless a case writes one).
const gateEnv = (extra) => envWith(Object.assign({ HOME: home, USERPROFILE: home, CLAUDE_CONFIG_DIR: undefined, CLAUDE_CODE_SESSION_ID: undefined }, extra));
const HOLD_MSG = 'Usage gate: 5h 55%, 7d 10%. 5h at or above 50%: Do not start new subagents. Let in-flight agents finish, run the handoff skill, commit from the main session, then report; what follows per meter: .claude/skills/handoff/hold.md. Lifting this early is the user\'s decision (docs/hatchery/decisions/0006-hook-policy-file.md).';
const STOP_MSG = 'Usage gate: 5h 85%, 7d 10%. 5h at or above 80%: Stop all work, run the handoff skill, commit WIP from the main session, end the turn.';
const HOLD_85 = HOLD_MSG.replace('5h 55%', '5h 85%');
// A HOLD deny names each grant that does not apply, one clause each, before "Lifting". The U and UO
// cases use the legacy file only, with no scope key: a user grant (ADR 0006, The HOLD override).
const withClause = (msg, clause) => msg.replace(' Lifting this early', ` ${clause} Lifting this early`);
const LEGACY = 'usage-gate-override.json';
const OV_EXPIRED = `Expired override files: ${LEGACY}.`;
const OV_MALFORMED = `An override file exists but is malformed (${LEGACY}; see ADR 0006, The HOLD override).`;
const nowSec = Math.floor(Date.now() / 1000);
// The base has no deny line, so the STOP cases run under the Hatchery fixture with deny at 80.
const deny80 = scratchPolicy('deny-80', Object.assign({}, HATCHERY_POLICY, { usage: Object.assign({}, HATCHERY_POLICY.usage, { deny: 80 }) }));
// [id, pct, expected deny reason or null for allow, override file contents or undefined, policy or
// undefined for the Hatchery fixture]
const U = [
  ['U01', 55, HOLD_MSG],
  ['U02', 85, STOP_MSG, undefined, deny80],
  ['U03', 20, null],
  ['U04', 55, null, { until: nowSec + 3600, reason: 'test: user instruction' }],
  ['U05', 55, withClause(HOLD_MSG, OV_EXPIRED), { until: nowSec - 1, reason: 'test: expired, and the deny says so' }],
  ['U06', 85, STOP_MSG, { until: nowSec + 3600, reason: 'test: override does not lift STOP' }, deny80],
  ['U07', 55, withClause(HOLD_MSG, OV_MALFORMED), 'not json'],
  ['U10', 55, withClause(HOLD_MSG, OV_MALFORMED), { reason: 'test: no until, malformed' }],
  ['U08', 85, HOLD_85],
  ['U09', 85, null, { until: nowSec + 3600, reason: 'test: no deny line, the override lifts 85' }],
];
for (const [id, pct, expect, override, policy] of U) {
  if (!selected(id)) continue;
  fs.writeFileSync(stateFile, JSON.stringify({
    updatedAt: Math.floor(Date.now() / 1000),
    five_hour: { used_percentage: pct },
    seven_day: { used_percentage: 10 },
  }));
  const ovPath = path.join(home, '.claude', 'usage-gate-override.json');
  if (override === undefined) fs.rmSync(ovPath, { force: true });
  else fs.writeFileSync(ovPath, typeof override === 'string' ? override : JSON.stringify(override));
  const env = gateEnv({ HOOK_POLICY_FILE: policy || POLICIES.hatchery });
  const r = run('usage-gate', gateInput(), env);
  let ok;
  let detail;
  if (expect === null) { ok = r.code === 0 && r.stdout === ''; detail = 'expected allow (exit 0, no stdout)'; }
  else {
    const d = parseDecision(r.stdout);
    ok = r.code === 0 && !!d && d.decision === 'deny' && d.reason === expect;
    detail = `expected reason ${JSON.stringify(expect)}`;
  }
  const under = policy ? ', deny line at 80' : ', no deny line';
  report(id, `usage ${pct}%${override === undefined ? '' : ', override'}${under} -> ${expect === null ? 'allow' : 'deny'}`, ok, detail, r.stdout);
}

// Staleness, reset windows and the example policies. state null means no file.
// [id, label, state, policy file, expected deny-reason prefix or null for allow, stderr must include]
const fresh = (five, seven, extra) => Object.assign({ updatedAt: nowSec, five_hour: { used_percentage: five }, seven_day: { used_percentage: seven } }, extra);
const staleDeny = scratchPolicy('stale-deny', { usage: { whenStale: 'deny' } });
const UX = [
  ['UX01', 'stale data, whenStale allow', fresh(95, 10, { updatedAt: nowSec - 3 * 3600 }), POLICIES.hatchery, null, '180 min old; allowing'],
  ['UX02', 'stale data, whenStale deny', fresh(10, 10, { updatedAt: nowSec - 3 * 3600 }), staleDeny,
    'Usage gate: usage data is 180 min old, and the policy denies delegation without fresh data. Check usage with /usage'],
  ['UX03', 'no data, whenStale deny', null, staleDeny, 'Usage gate: no usage data'],
  ['UX04', 'no data, whenStale allow', null, POLICIES.hatchery, null, 'no usage data'],
  ['UX05', 'a window past its reset no longer counts', fresh(95, 10, { five_hour: { used_percentage: 95, resets_at: nowSec - 60 } }), POLICIES.hatchery, null],
  ['UX06', 'a window before its reset counts (HOLD: the base has no deny line)', fresh(95, 10, { five_hour: { used_percentage: 95, resets_at: nowSec + 60 } }), POLICIES.hatchery, 'Usage gate: 5h 95%, 7d 10%. 5h at or above 50%'],
  ['UX07', 'single-branch example, 85%', fresh(85, 10), POLICIES.singleBranch, 'Usage gate: 5h 85%, 7d 10%. 5h at or above 80%: Do not start new subagents. Let in-flight agents finish and commit'],
  ['UX08', 'single-branch example, 92%', fresh(92, 10), POLICIES.singleBranch, 'Usage gate: 5h 92%, 7d 10%. 5h at or above 90%: Stop all work; commit what is green'],
  ['UX09', 'single-branch example, 60%', fresh(60, 10), POLICIES.singleBranch, null],
  ['UX10', 'task-branches example, 80%', fresh(10, 80), POLICIES.taskBranches, 'Usage gate: 5h 10%, 7d 80%. 7d at or above 75%: No new implementers'],
  ['UX11', 'malformed policy: base defaults', fresh(55, 10), scratchPolicy('ug-bad', '[]'), HOLD_MSG, 'using the base defaults'],
  ['UX12', 'pre-merge file with updated_at only', { updated_at: nowSec, five_hour: { used_percentage: 95 } }, POLICIES.hatchery, null, 'no usage data'],
  ['UX13', 'per-meter example: 5h judged by its own hold', fresh(65, 10), POLICIES.perMeter, 'Usage gate: 5h 65%, 7d 10%. 5h at or above 60%'],
  ['UX14', 'per-meter example: 7d judged by its own hold', fresh(10, 80), POLICIES.perMeter, 'Usage gate: 5h 10%, 7d 80%. 7d at or above 75%'],
  ['UX15', 'per-meter example: 7d 70 is under its own hold', fresh(10, 70), POLICIES.perMeter, null],
  ['UX16', 'per-meter example: 7d 91 is its own deny', fresh(10, 91), POLICIES.perMeter, 'Usage gate: 5h 10%, 7d 91%. 7d at or above 90%'],
  ['UX17', 'per-meter hold above deny is malformed', fresh(55, 10), scratchPolicy('ug-meter-bad', { usage: { fiveHour: { hold: 90, deny: 80 } } }), HOLD_MSG, 'using the base defaults'],
  ['UX18', 'a string deny is malformed', fresh(55, 10), scratchPolicy('ug-deny-string', { usage: { deny: 'off' } }), HOLD_MSG, 'using the base defaults'],
  ['UX19', 'a string per-meter deny is malformed', fresh(55, 10), scratchPolicy('ug-meter-deny-string', { usage: { sevenDay: { hold: null, deny: 'none' } } }), HOLD_MSG, 'using the base defaults'],
  ['UX20', 'hold 90 with no deny line is valid', fresh(55, 10), scratchPolicy('ug-hold-high', { usage: { hold: 90 } }), null],
  ['UX21', 'per-meter hold above the inherited deny is malformed', fresh(55, 10), scratchPolicy('ug-inherited-deny', { usage: { deny: 80, sevenDay: { hold: 90, deny: null } } }), HOLD_MSG, 'using the base defaults'],
];
fs.rmSync(path.join(home, '.claude', 'usage-gate-override.json'), { force: true });
for (const [id, label, state, policy, expect, stderrHas] of UX) {
  if (!selected(id)) continue;
  if (state === null) fs.rmSync(stateFile, { force: true }); else fs.writeFileSync(stateFile, JSON.stringify(state));
  const r = run('usage-gate', gateInput(), gateEnv({ HOOK_POLICY_FILE: policy }));
  let ok;
  let detail;
  if (expect === null) { ok = r.code === 0 && r.stdout === ''; detail = 'expected allow (exit 0, no stdout)'; }
  else {
    const d = parseDecision(r.stdout);
    ok = r.code === 0 && !!d && d.decision === 'deny' && d.reason.startsWith(expect);
    detail = `expected a reason starting ${JSON.stringify(expect)}`;
  }
  if (ok && stderrHas && !r.stderr.includes(stderrHas)) { ok = false; detail = `stderr lacks ${JSON.stringify(stderrHas)}: ${r.stderr}`; }
  report(id, `${label} -> ${expect === null ? 'allow' : 'deny'}`, ok, detail, r.stdout);
}

// The override per meter and the session variable. [id, label, state, override file contents or
// undefined, policy, extra env, expected deny-reason prefix or null for allow, stderr must include]
const ovFile = path.join(home, '.claude', 'usage-gate-override.json');
const envPolicy = scratchPolicy('ug-env', { usage: { hold: 75, deny: 100, overrideEnv: 'HOOK_TEST_GATE_OVERRIDE' } });
const HOLD_7D70_MALFORMED = withClause(HOLD_MSG.replace('5h 55%, 7d 10%. 5h at', '5h 10%, 7d 70%. 7d at'), OV_MALFORMED);
const meter5Deny = scratchPolicy('ug-5h-deny', { usage: { fiveHour: { hold: null, deny: 80 } } });
const ov = (meters, until) => Object.assign({ until: until || nowSec + 3600, reason: 'test: owner' }, meters === undefined ? {} : { meters });
const UO = [
  ['UO01', 'override with no meters lifts HOLD on both', fresh(60, 70), ov(), POLICIES.hatchery, {}, null, 'lifted on 5h and 7d'],
  ['UO02', 'override on 7d lifts a 7d HOLD', fresh(10, 70), ov(['7d']), POLICIES.hatchery, {}, null, 'lifted on 7d'],
  ['UO03', 'override on 7d keeps a 5h HOLD', fresh(60, 70), ov(['7d']), POLICIES.hatchery, {},
    'Usage gate: 5h 60%, 7d 70%. 5h at or above 50%, 7d at or above 50%: Do not start new subagents. Let in-flight agents finish, run the handoff skill, commit from the main session, then report; what follows per meter: .claude/skills/handoff/hold.md. The override in force lifts only 7d. Lifting this early'],
  ['UO04', 'override on 5h keeps a 7d HOLD', fresh(10, 70), ov(['5h']), POLICIES.hatchery, {}, 'Usage gate: 5h 10%, 7d 70%. 7d at or above 50%'],
  ['UO05', 'an unknown meter name lifts nothing', fresh(10, 70), ov(['7d', 'weekly']), POLICIES.hatchery, {}, 'Usage gate: 5h 10%, 7d 70%. 7d at or above 50%'],
  ['UO06', 'meters not a list lifts nothing', fresh(10, 70), ov('7d'), POLICIES.hatchery, {}, 'Usage gate: 5h 10%, 7d 70%. 7d at or above 50%'],
  ['UO07', 'expired per-meter override lifts nothing', fresh(10, 70), ov(['7d'], nowSec - 1), POLICIES.hatchery, {}, 'Usage gate: 5h 10%, 7d 70%. 7d at or above 50%'],
  ['UO08', 'no deny line (task-branches, was deny 100): the override lifts both meters at 95%', fresh(90, 95), ov(), POLICIES.taskBranches, {}, null, 'lifted on 5h and 7d'],
  ['UO09', 'no deny line (task-branches, was deny 100): no override, 95% 7d is HOLD', fresh(10, 95), undefined, POLICIES.taskBranches, {}, 'Usage gate: 5h 10%, 7d 95%. 7d at or above 75%'],
  ['UO10', 'overrideEnv set to 1 lifts HOLD', fresh(80, 95), undefined, envPolicy, { HOOK_TEST_GATE_OVERRIDE: '1' }, null, 'lifted for this session by HOOK_TEST_GATE_OVERRIDE=1'],
  ['UO23', 'overrideEnv set to 1 with an expired override file: allow', fresh(80, 95), ov(undefined, nowSec - 1), envPolicy, { HOOK_TEST_GATE_OVERRIDE: '1' }, null, 'lifted for this session by HOOK_TEST_GATE_OVERRIDE=1'],
  ['UO11', 'overrideEnv unset: HOLD', fresh(80, 95), undefined, envPolicy, { HOOK_TEST_GATE_OVERRIDE: undefined }, 'Usage gate: 5h 80%, 7d 95%. 5h at or above 75%, 7d at or above 75%'],
  ['UO12', 'overrideEnv does not lift the deny line', fresh(10, 100), undefined, envPolicy, { HOOK_TEST_GATE_OVERRIDE: '1' }, 'Usage gate: 5h 10%, 7d 100%. 7d at or above 100%'],
  ['UO13', 'overrideEnv that is not a variable name is malformed', fresh(55, 10), undefined,
    scratchPolicy('ug-env-bad', { usage: { overrideEnv: 'A B' } }), {}, HOLD_MSG, 'using the base defaults'],
  ['UO14', 'no deny line: 7d at 100 is HOLD', fresh(10, 100), undefined, POLICIES.hatchery, {}, 'Usage gate: 5h 10%, 7d 100%. 7d at or above 50%: Do not start new subagents'],
  ['UO15', 'no deny line: the override on 7d lifts 7d at 100', fresh(10, 100), ov(['7d']), POLICIES.hatchery, {}, null, 'lifted on 7d'],
  ['UO16', 'no deny line: the override on 7d keeps a 5h HOLD at 100', fresh(100, 100), ov(['7d']), POLICIES.hatchery, {},
    'Usage gate: 5h 100%, 7d 100%. 5h at or above 50%, 7d at or above 50%'],
  ['UO17', 'deny on 5h only: 7d at 100 lifted by the override', fresh(10, 100), ov(['7d']), meter5Deny, {}, null, 'lifted on 7d'],
  ['UO18', 'deny on 5h only: 5h at 85 is STOP despite the override', fresh(85, 100), ov(), meter5Deny, {}, 'Usage gate: 5h 85%, 7d 100%. 5h at or above 80%: Stop all work'],
  ['UO19', 'meters null lifts nothing, and the deny says malformed', fresh(10, 70), ov(null), POLICIES.hatchery, {}, HOLD_7D70_MALFORMED],
  ['UO20', 'meters [] lifts nothing, and the deny says malformed', fresh(10, 70), ov([]), POLICIES.hatchery, {}, HOLD_7D70_MALFORMED],
  ['UO21', 'overrideEnv set to "true", not "1": HOLD stays', fresh(80, 95), undefined, envPolicy, { HOOK_TEST_GATE_OVERRIDE: 'true' }, 'Usage gate: 5h 80%, 7d 95%. 5h at or above 75%, 7d at or above 75%'],
  ['UO22', 'expired override: the deny says expired', fresh(10, 70), ov(['7d'], nowSec - 1), POLICIES.hatchery, {},
    withClause(HOLD_MSG.replace('5h 55%, 7d 10%. 5h at', '5h 10%, 7d 70%. 7d at'), OV_EXPIRED)],
];
for (const [id, label, state, override, policy, extraEnv, expect, stderrHas] of UO) {
  if (!selected(id)) continue;
  fs.writeFileSync(stateFile, JSON.stringify(state));
  if (override === undefined) fs.rmSync(ovFile, { force: true }); else fs.writeFileSync(ovFile, JSON.stringify(override));
  const r = run('usage-gate', gateInput(), gateEnv(Object.assign({ HOOK_POLICY_FILE: policy }, extraEnv)));
  let ok;
  let detail;
  if (expect === null) { ok = r.code === 0 && r.stdout === ''; detail = 'expected allow (exit 0, no stdout)'; }
  else {
    const d = parseDecision(r.stdout);
    ok = r.code === 0 && !!d && d.decision === 'deny' && d.reason.startsWith(expect);
    detail = `expected a reason starting ${JSON.stringify(expect)}`;
  }
  if (ok && stderrHas && !r.stderr.includes(stderrHas)) { ok = false; detail = `stderr lacks ${JSON.stringify(stderrHas)}: ${r.stderr}`; }
  report(id, `${label} -> ${expect === null ? 'allow' : 'deny'}`, ok, detail, r.stdout);
}
fs.rmSync(ovFile, { force: true });

// The per-session file and the account label (ADR 0011). A file for another session, no usable
// session_id, and a file labelled with another account than the one logged in are no usage data
// (the stale path); a matching or unknown label is judged, and the deny names the file's email.
// [id, label, state for this session or null, files { relative path under the scratch HOME (CFG/
// for the scratch CLAUDE_CONFIG_DIR): contents }, input overrides, policy or undefined for the
// Hatchery fixture, expected deny-reason prefix or null for allow, stderr must include, use CFG]
{
  const cfgDir = path.join(scratch, 'gate-config');
  const label = (a) => ({ uuid: a.uuid, organizationUuid: a.org, email: a.email });
  const login = (a) => JSON.stringify({ oauthAccount: { accountUuid: a.uuid, organizationUuid: a.org, emailAddress: a.email }, numStartups: 3 });
  const A = { uuid: 'uuid-a', org: 'org-1', email: 'a@example.com' };
  const B = { uuid: 'uuid-b', org: 'org-1', email: 'b@example.com' };
  const A2 = { uuid: 'uuid-a', org: 'org-2', email: 'a@example.com' };
  const withAcct = (a, five) => Object.assign(fresh(five, 10), { account: label(a) });
  const HOLD_A = HOLD_MSG.replace('Usage gate:', 'Usage gate (a@example.com):');
  const OTHER = 'no usage data for this account (this session\'s file is for a@example.com, logged in as b@example.com)';
  const UA = [
    ['U11', 'a file for another session only: no usage data', null, {}, {}, undefined, null,
      'no usage data (the status line has not written any for this session); allowing', 'other'],
    ['U12', 'a file for another session only, whenStale deny', null, {}, {}, staleDeny,
      'Usage gate: no usage data (the status line has not written any for this session), and the policy denies', undefined, 'other'],
    ['U13', 'no session_id in the input: no usage data', fresh(95, 10), {}, { session_id: undefined }, undefined, null,
      'no usage data (no usable session_id in the hook input)'],
    ['U14', 'a session_id that is not a plain name: no usage data', fresh(95, 10), {}, { session_id: `../${SID}` }, undefined, null,
      'no usable session_id'],
    ['U15', 'label matches the login: judged, the deny names the email', withAcct(A, 55), { '.claude.json': login(A) }, {}, undefined, HOLD_A],
    ['U16', 'label differs from the login: stale, allow, the reason on stderr', withAcct(A, 95), { '.claude.json': login(B) }, {}, undefined, null,
      `${OTHER}; allowing`],
    ['U17', 'label differs, whenStale deny: denied as no data', withAcct(A, 10), { '.claude.json': login(B) }, {}, staleDeny,
      `Usage gate: ${OTHER}, and the policy denies delegation without fresh data.`],
    ['U18', 'same account uuid, another organization: stale', withAcct(A, 95), { '.claude.json': login(A2) }, {}, undefined, null,
      'no usage data for this account'],
    ['U19', 'login unknown (no config file): the file is judged', withAcct(A, 55), {}, {}, undefined, HOLD_A],
    ['U20', 'file label unknown, login known: judged, no email', fresh(55, 10), { '.claude.json': login(B) }, {}, undefined, HOLD_MSG],
    ['U21', 'torn .claude.json: login unknown, the file is judged', withAcct(A, 55), { '.claude.json': login(B).slice(0, 30) }, {}, undefined, HOLD_A],
    ['U22', 'CLAUDE_CONFIG_DIR wins over the home directory for the label', withAcct(A, 95),
      { '.claude.json': login(A), 'CFG/.claude.json': login(B) }, {}, undefined, null, `${OTHER}; allowing`, undefined, true],
    ['U23', 'legacy .config.json in the config home wins over .claude.json', withAcct(A, 95),
      { '.claude.json': login(A), '.config.json': login(B) }, {}, undefined, null, `${OTHER}; allowing`],
    ['U24', 'a .config.json without oauthAccount falls through to .claude.json', withAcct(A, 55),
      { '.claude.json': login(A), '.config.json': '{"numStartups":1}' }, {}, undefined, HOLD_A],
  ];
  for (const [id, lbl, state, files, input, policy, expect, stderrHas, otherSession, useCfg] of UA) {
    if (!selected(id)) continue;
    fs.rmSync(stateDir, { recursive: true, force: true });
    fs.mkdirSync(stateDir, { recursive: true });
    fs.rmSync(cfgDir, { recursive: true, force: true });
    fs.mkdirSync(cfgDir, { recursive: true });
    for (const f of ['.claude.json', '.config.json']) fs.rmSync(path.join(home, f), { force: true });
    if (state) fs.writeFileSync(stateFile, JSON.stringify(state));
    if (otherSession) fs.writeFileSync(stateFileFor(otherSession), JSON.stringify(fresh(95, 10)));
    for (const [rel, contents] of Object.entries(files)) {
      fs.writeFileSync(rel.startsWith('CFG/') ? path.join(cfgDir, rel.slice(4)) : path.join(home, rel), contents);
    }
    const r = run('usage-gate', gateInput(input),
      gateEnv({ HOOK_POLICY_FILE: policy || POLICIES.hatchery, CLAUDE_CONFIG_DIR: useCfg ? cfgDir : undefined }));
    let ok;
    let detail;
    if (expect === null) { ok = r.code === 0 && r.stdout === ''; detail = 'expected allow (exit 0, no stdout)'; }
    else {
      const d = parseDecision(r.stdout);
      ok = r.code === 0 && !!d && d.decision === 'deny' && d.reason.startsWith(expect);
      detail = `expected a reason starting ${JSON.stringify(expect)}`;
    }
    if (ok && stderrHas && !r.stderr.includes(stderrHas)) { ok = false; detail = `stderr lacks ${JSON.stringify(stderrHas)}: ${r.stderr}`; }
    report(id, `${lbl} -> ${expect === null ? 'allow' : 'deny'}`, ok, detail, r.stdout);
  }
  for (const f of ['.claude.json', '.config.json']) fs.rmSync(path.join(home, f), { force: true });
  fs.rmSync(cfgDir, { recursive: true, force: true });
}

// The grant directory (ADR 0006, The HOLD override): scope by session, project or user, matched
// against session_id and cwd on stdin. All under the scratch HOME; ~/.claude is never read.
// [id, label, state, grant files { name: contents } (a string is written raw, DIR makes a
// subdirectory holding a user grant), legacy file contents or undefined, payload (an object merged
// into the PreToolUse input, or a raw string), expected exact deny reason or null for allow,
// stderr must include (string or list), policy or undefined for the Hatchery fixture]
const grantDir = path.join(home, '.claude', 'usage-gate-overrides');
const DIR = Symbol('subdirectory');
const PROJ = path.join(scratch, 'proj');
const back = (p) => p.replace(/\//g, '\\');
const g = (extra) => Object.assign({ until: nowSec + 3600, reason: 'test: owner' }, extra);
const at = { session_id: 'abc', cwd: PROJ };
const withClauses = (msg, ...clauses) => withClause(msg, clauses.join(' '));
const C = {
  session: (id) => `An override exists for session ${id}, not this one.`,
  project: (p) => `An override exists for project ${p}, not this one.`,
  expired: (...names) => `Expired override files: ${names.join(', ')}.`,
  malformed: (n) => `An override file exists but is malformed (${n}; see ADR 0006, The HOLD override).`,
};
const HOLD_BOTH = HOLD_MSG.replace('5h 55%, 7d 10%. 5h at or above 50%', '5h 60%, 7d 70%. 5h at or above 50%, 7d at or above 50%');
const isWin = process.platform === 'win32';
const UG = [
  ['UG01', 'session grant for this session lifts HOLD', fresh(55, 10), { 'session-abc.json': g({ session: 'abc' }) }, undefined, at, null,
    'lifted on 5h and 7d by override session-abc.json (session abc)'],
  ['UG02', 'session grant for another session: not this one', fresh(55, 10), { 'session-abc.json': g({ session: 'abc' }) }, undefined,
    { session_id: 'xyz', cwd: PROJ }, withClauses(HOLD_MSG, C.session('abc'))],
  ['UG03', 'project grant, cwd at the path', fresh(55, 10), { 'project-proj.json': g({ project: PROJ }) }, undefined, at, null, `(project ${PROJ})`],
  ['UG04', 'project grant, cwd under the path', fresh(55, 10), { 'project-proj.json': g({ project: PROJ }) }, undefined,
    { session_id: 'pq', cwd: path.join(PROJ, 'sub', 'deeper') }, null],
  ['UG05', 'project grant, cwd beside it with the path as a prefix', fresh(55, 10), { 'project-proj.json': g({ project: PROJ }) }, undefined,
    { session_id: 'pq', cwd: `${PROJ}-other` }, withClauses(HOLD_MSG, C.project(PROJ))],
  ['UG06', 'project written with / and a trailing /, cwd with \\', fresh(55, 10), { 'p.json': g({ project: `${fwd(PROJ)}/` }) }, undefined,
    { session_id: 'pq', cwd: `${back(PROJ)}\\sub` }, null],
  ['UG07', 'project written with \\, cwd with /', fresh(55, 10), { 'p.json': g({ project: back(PROJ) }) }, undefined,
    { session_id: 'pq', cwd: `${fwd(PROJ)}/sub` }, null],
  ['UG08', `project in another case: ${isWin ? 'applies on Windows' : 'out of scope off Windows'}`, fresh(55, 10),
    { 'p.json': g({ project: PROJ }) }, undefined, { session_id: 'pq', cwd: PROJ.toUpperCase() }, isWin ? null : withClauses(HOLD_MSG, C.project(PROJ))],
  ['UG09', 'user grant applies with any session and cwd', fresh(55, 10), { 'user.json': g() }, undefined,
    { session_id: 'xyz', cwd: path.join(scratch, 'elsewhere') }, null, 'by override user.json (user)'],
  ['UG10', 'legacy file beside a directory grant: the legacy user grant lifts', fresh(55, 10), { 'session-other.json': g({ session: 'other' }) }, g(),
    at, null, `by override ${LEGACY} (user)`],
  ['UG11', 'the legacy file is classified last, after a later-named directory file', fresh(55, 10),
    { 'zz-session.json': g({ session: 'other' }) }, g({ until: nowSec - 1 }), at, withClauses(HOLD_MSG, C.session('other'), C.expired(LEGACY))],
  ['UG12', 'both scope keys: malformed', fresh(55, 10), { 'both.json': g({ session: 'abc', project: PROJ }) }, undefined, at,
    withClauses(HOLD_MSG, C.malformed('both.json'))],
  ['UG13', 'a relative project: malformed', fresh(55, 10), { 'rel.json': g({ project: 'rel/proj' }) }, undefined, { session_id: 'pq', cwd: path.join(PROJ, 'rel', 'proj') },
    withClauses(HOLD_MSG, C.malformed('rel.json'))],
  ['UG14', 'an empty session and a numeric project: malformed', fresh(55, 10), { 'a.json': g({ session: '' }), 'b.json': g({ project: 5 }) }, undefined, at,
    withClauses(HOLD_MSG, C.malformed('a.json'), C.malformed('b.json'))],
  ['UG15', 'two files lifting one meter each lift both', fresh(60, 70),
    { 'a-5h.json': g({ meters: ['5h'], session: 'abc' }), 'b-7d.json': g({ meters: ['7d'], project: PROJ }) }, undefined, at, null,
    ['lifted on 5h by override a-5h.json (session abc)', `lifted on 7d by override b-7d.json (project ${PROJ})`]],
  ['UG16', 'one of two meter grants out of scope: the lift in force and the clause', fresh(60, 70),
    { 'a-5h.json': g({ meters: ['5h'], session: 'other' }), 'b-7d.json': g({ meters: ['7d'], session: 'abc' }) }, undefined, at,
    withClauses(HOLD_BOTH, 'The override in force lifts only 7d.', C.session('other'))],
  ['UG17', 'clauses in file-name order across out of scope, expired and malformed', fresh(55, 10),
    { 'a-session.json': g({ session: 'other' }), 'b-expired.json': g({ until: nowSec - 1 }), 'c-malformed.json': 'not json' }, undefined, at,
    withClauses(HOLD_MSG, C.session('other'), C.expired('b-expired.json'), C.malformed('c-malformed.json'))],
  ['UG18', 'each file classified once: malformed before expired, expired before out of scope', fresh(55, 10),
    { 'a.json': g({ until: nowSec - 1, session: 'abc', project: PROJ }), 'b.json': g({ until: nowSec - 1, session: 'other' }) }, undefined, at,
    withClauses(HOLD_MSG, C.malformed('a.json'), C.expired('b.json'))],
  // Without a session_id there is no usage file to judge (ADR 0011): the stale path, before any grant.
  ['UG19', 'stdin without session_id: no usage data, the stale path', fresh(55, 10), { 'session-abc.json': g({ session: 'abc' }) }, undefined,
    { cwd: PROJ }, null, 'no usage data (no usable session_id in the hook input); allowing'],
  ['UG20', 'stdin without cwd: no project grant applies', fresh(55, 10), { 'project-proj.json': g({ project: PROJ }) }, undefined,
    { session_id: 'abc' }, withClauses(HOLD_MSG, C.project(PROJ))],
  ['UG21', 'unparseable stdin: no usage data, the stale path', fresh(55, 10), { 'session-abc.json': g({ session: 'abc' }) }, undefined,
    'not json', null, 'no usage data (no usable session_id in the hook input); allowing'],
  ['UG22', 'unparseable stdin under whenStale deny: denied, no grant consulted', fresh(55, 10), { 'user.json': g() }, undefined, 'not json',
    'Usage gate: no usage data (no usable session_id in the hook input), and the policy denies delegation without fresh data. Check usage with /usage in an interactive session; the status line refreshes the data while a session is open.',
    undefined, staleDeny],
  ['UG23', 'other names and subdirectories in the directory are ignored', fresh(55, 10), { 'notes.txt': 'not json', 'nested.json': DIR }, undefined, at,
    HOLD_MSG],
  ['UG24', 'a session grant does not lift the deny line', fresh(85, 10), { 'session-abc.json': g({ session: 'abc' }) }, undefined, at, STOP_MSG,
    undefined, deny80],
  ['UG25', 'every expired file shares one clause, placed where the first falls', fresh(55, 10),
    { 'a-expired.json': g({ until: nowSec - 1 }), 'b-malformed.json': 'not json', 'c-expired.json': g({ until: nowSec - 1, session: 'abc' }) },
    g({ until: nowSec - 1 }), at, withClauses(HOLD_MSG, C.expired('a-expired.json', 'c-expired.json', LEGACY), C.malformed('b-malformed.json'))],
  ['UG26', 'a reason that is not a string: the lift still notes, with no reason given', fresh(55, 10), { 'user.json': g({ reason: 5 }) }, undefined, at, null,
    ['by override user.json (user) until', ': no reason given']],
];
for (const [id, label, state, files, legacy, payload, expect, stderrHas, policy] of UG) {
  if (!selected(id)) continue;
  // The state goes to the file of the payload's session; a payload without one has no file.
  fs.rmSync(stateDir, { recursive: true, force: true });
  fs.mkdirSync(stateDir, { recursive: true });
  if (typeof payload === 'object' && payload.session_id) fs.writeFileSync(stateFileFor(payload.session_id), JSON.stringify(state));
  fs.rmSync(grantDir, { recursive: true, force: true });
  fs.mkdirSync(grantDir, { recursive: true });
  for (const [name, contents] of Object.entries(files)) {
    if (contents === DIR) {
      fs.mkdirSync(path.join(grantDir, name));
      fs.writeFileSync(path.join(grantDir, name, 'user.json'), JSON.stringify(g()));
    } else fs.writeFileSync(path.join(grantDir, name), typeof contents === 'string' ? contents : JSON.stringify(contents));
  }
  if (legacy === undefined) fs.rmSync(ovFile, { force: true }); else fs.writeFileSync(ovFile, JSON.stringify(legacy));
  const stdin = typeof payload === 'string' ? payload
    : JSON.stringify(Object.assign({ hook_event_name: 'PreToolUse', tool_name: 'Agent', tool_input: {} }, payload));
  const r = run('usage-gate', stdin, gateEnv({ HOOK_POLICY_FILE: policy || POLICIES.hatchery }));
  let ok;
  let detail;
  if (expect === null) { ok = r.code === 0 && r.stdout === ''; detail = 'expected allow (exit 0, no stdout)'; }
  else {
    const d = parseDecision(r.stdout);
    ok = r.code === 0 && !!d && d.decision === 'deny' && d.reason === expect;
    detail = `expected reason ${JSON.stringify(expect)}`;
  }
  for (const want of [].concat(stderrHas || [])) {
    if (ok && !r.stderr.includes(want)) { ok = false; detail = `stderr lacks ${JSON.stringify(want)}: ${r.stderr}`; }
  }
  report(id, `${label} -> ${expect === null ? 'allow' : 'deny'}`, ok, detail, r.stdout);
}
fs.rmSync(grantDir, { recursive: true, force: true });
fs.rmSync(ovFile, { force: true });

// SendMessage and a subagent caller. A send that would resume or message an agent is gated like an
// Agent launch; a report to "main" and a message-less notify start no work and always pass; a
// subagent's call (agent_id, agent_type in the payload) is judged like the main session's.
// [id, label, tool, tool_input, extra payload, five-hour %, override, expected deny reason or null]
{
  const SEND = ' No resuming or messaging agents (SendMessage).';
  const sendHold = HOLD_MSG.replace('Do not start new subagents. Let in-flight agents finish, run the handoff skill, commit from the main session, then report; what follows per meter: .claude/skills/handoff/hold.md.',
    `Do not start new subagents. Let in-flight agents finish, run the handoff skill, commit from the main session, then report; what follows per meter: .claude/skills/handoff/hold.md.${SEND}`);
  const sendStop = STOP_MSG.replace('end the turn.', `end the turn.${SEND}`);
  const lift = { until: nowSec + 3600, reason: 'test: override lifts a send' };
  const SM = [
    ['UM01', 'SendMessage to a subagent name at HOLD', 'SendMessage', { to: 'worker', message: 'continue' }, {}, 55, undefined, sendHold],
    ['UM02', 'SendMessage to "main" at HOLD', 'SendMessage', { to: 'main', message: 'done' }, {}, 55, undefined, null],
    ['UM03', 'SendMessage with no message (notify only) at HOLD', 'SendMessage', { to: 'worker', notify_when_idle: true }, {}, 55, undefined, null],
    ['UM04', 'SendMessage with an empty message at HOLD', 'SendMessage', { to: 'worker', message: '' }, {}, 55, undefined, null],
    ['UM05', 'SendMessage to a subagent below HOLD', 'SendMessage', { to: 'worker', message: 'continue' }, {}, 20, undefined, null],
    ['UM06', 'override lifts the SendMessage deny at HOLD', 'SendMessage', { to: 'worker', message: 'continue' }, {}, 55, lift, null],
    ['UM07', 'SendMessage to a subagent at STOP, even with an override', 'SendMessage', { to: 'worker', message: 'continue' }, {}, 85, lift, sendStop],
    ['UM08', 'SendMessage to "main" at STOP', 'SendMessage', { to: 'main', message: 'done' }, {}, 85, undefined, null],
    ['UM09', 'Agent call from a subagent (agent_id) at HOLD', 'Agent', {}, { agent_id: 'a1b2', agent_type: 'coder' }, 55, undefined, HOLD_MSG],
    ['UM10', 'SendMessage from a subagent (agent_id) at HOLD', 'SendMessage', { to: 'worker', message: 'continue' }, { agent_id: 'a1b2', agent_type: 'coder' }, 55, undefined, sendHold],
    ['UM11', 'Agent call from a subagent with an override', 'Agent', {}, { agent_id: 'a1b2', agent_type: 'coder' }, 55, lift, null],
    ['UM12', 'structured shutdown_request at HOLD', 'SendMessage', { to: 'worker', message: { type: 'shutdown_request' } }, {}, 55, undefined, null],
    ['UM13', 'structured shutdown_response at HOLD', 'SendMessage', { to: 'worker', message: { type: 'shutdown_response', approve: true } }, {}, 55, undefined, null],
    ['UM14', 'structured plan_approval_response at HOLD stays gated', 'SendMessage', { to: 'worker', message: { type: 'plan_approval_response', approve: true } }, {}, 55, undefined, sendHold],
  ];
  for (const [id, label, tool, input, extra, pct, override, expect] of SM) {
    if (!selected(id)) continue;
    fs.writeFileSync(stateFile, JSON.stringify(fresh(pct, 10)));
    if (override === undefined) fs.rmSync(ovFile, { force: true }); else fs.writeFileSync(ovFile, JSON.stringify(override));
    const policy = pct >= 80 ? deny80 : POLICIES.hatchery;
    const r = run('usage-gate', gateInput(Object.assign({ tool_name: tool, tool_input: input }, extra)), gateEnv({ HOOK_POLICY_FILE: policy }));
    let ok;
    let detail;
    if (expect === null) { ok = r.code === 0 && r.stdout === ''; detail = 'expected allow (exit 0, no stdout)'; }
    else {
      const d = parseDecision(r.stdout);
      ok = r.code === 0 && !!d && d.decision === 'deny' && d.reason === expect;
      detail = `expected reason ${JSON.stringify(expect)}`;
    }
    report(id, `${label} -> ${expect === null ? 'allow' : 'deny'}`, ok, detail, r.stdout);
  }
  // The payload's session has no file: the environment's CLAUDE_CODE_SESSION_ID is tried before failing open.
  for (const [id, label, envSid, expect] of [
    ['UM15', 'payload session has no file, the env session id has: HOLD denies', 'sess-env', sendHold],
    ['UM16', 'payload session has no file, the env session id has none: fails open', 'sess-nofile', null],
  ]) {
    if (!selected(id)) continue;
    fs.rmSync(stateDir, { recursive: true, force: true });
    fs.mkdirSync(stateDir, { recursive: true });
    fs.writeFileSync(stateFileFor('sess-env'), JSON.stringify(fresh(55, 10)));
    fs.rmSync(ovFile, { force: true });
    const r = run('usage-gate', gateInput({ tool_name: 'SendMessage', tool_input: { to: 'worker', message: 'go' }, session_id: 'sess-payload' }),
      gateEnv({ HOOK_POLICY_FILE: POLICIES.hatchery, CLAUDE_CODE_SESSION_ID: envSid }));
    let ok;
    if (expect === null) ok = r.code === 0 && r.stdout === '';
    else { const d = parseDecision(r.stdout); ok = r.code === 0 && !!d && d.decision === 'deny' && d.reason === expect; }
    report(id, `${label} -> ${expect === null ? 'allow' : 'deny'}`, ok, 'expected ' + (expect === null ? 'allow' : 'the HOLD deny'), r.stdout);
  }
  fs.rmSync(ovFile, { force: true });
}

// The account pool (ADR 0011, usage.pool): asked only when the gate is about to deny at HOLD. The
// command is [node, stub, fixture, ...flags] with the stub and fixtures in the scratch dir, never a
// program on PATH; the missing-program case names one that does not exist. The session is a@ (file
// label and login) unless the case makes the label unknown. A marker file shows whether the stub ran.
// [id, label, fixture (object, raw string, or null for no stub), stub flags or a whole argv
// (command), pool extra (timeoutSeconds), state five-hour %, label known, policy extra, expected exact
// deny reason or null for allow, marker expected (true/false/undefined for not checked)]
{
  const stub = path.join(scratch, 'pool-stub.js');
  fs.writeFileSync(stub, [
    '// SPDX-License-Identifier: GPL-3.0-or-later',
    '// Test stub for usage.pool: prints the fixture file; --exit N, --sleep MS, --marker FILE.',
    'const fs = require("fs");',
    'const a = process.argv.slice(2);',
    'const opt = (k) => { const i = a.indexOf(k); return i >= 0 ? a[i + 1] : null; };',
    'if (opt("--marker")) fs.writeFileSync(opt("--marker"), "ran");',
    'const out = fs.readFileSync(a[0], "utf8");',
    'const finish = () => { process.stdout.write(out); process.exit(Number(opt("--exit") || 0)); };',
    'if (opt("--sleep")) setTimeout(finish, Number(opt("--sleep"))); else finish();',
    '',
  ].join('\n'));
  const A_EMAIL = 'a@example.com';
  const row = (number, email, p5, p7, extra) => Object.assign({ number, email, active: number === 1, alias: null, disabled: false, usageStatus: 'ok',
    usage: { fiveHour: { pct: p5, resetsAt: '2026-10-16T12:00:00Z' }, sevenDay: { pct: p7, resetsAt: '2026-10-19T06:00:00Z', expectedPct: 40 } },
    usageFetchedAt: '2026-10-16T10:00:00Z', usageAgeSeconds: 120, loginExpiresAt: null, futureField: { x: 1 } }, extra);
  const list = (...rows) => ({ schemaVersion: 1, activeAccountNumber: 1, accounts: rows });
  const HOLD_A = HOLD_MSG.replace('Usage gate:', `Usage gate (${A_EMAIL}):`);
  const room = (email, n, m, p5, p7, unknown) => ` Report to the owner: account ${email} (slot ${n}) had room ${m} min ago: 5h ${p5}%, 7d ${p7}%` +
    `${unknown ? ' (this session\'s account not excluded)' : ''}. The next session is the owner's to start there (cswap switch ${n}, or cswap run ${n}).`;
  const noRoom = (readings, unknown) => ` No other account has room (${readings})${unknown ? ' (this session\'s account not excluded)' : ''}; an override grant is still the lift (ADR 0006).`;
  const MISSING = 'hatchery-no-such-program-0011';
  const UP = [
    ['UP01', 'pool null (the base): the HOLD deny has no pool text', null, [], {}, 55, true, {}, HOLD_A],
    ['UP02', 'room: the other account with the largest margin is named', list(row(1, A_EMAIL, 5, 5), row(2, 'b@example.com', 20, 30), row(3, 'c@example.com', 10, 45, { usageAgeSeconds: 600 })),
      [], {}, 55, true, {}, HOLD_A + room('b@example.com', 2, 2, 20, 30), true],
    ['UP03', 'no room: every other account at or above a hold', list(row(1, A_EMAIL, 5, 5), row(2, 'b@example.com', 60, 10, { usageAgeSeconds: 300 }), row(3, 'c@example.com', 10, 50, { usageAgeSeconds: 600 })),
      [], {}, 55, true, {}, HOLD_A + noRoom('pool readings up to 10 min old')],
    ['UP04', 'disabled and non-ok rows never have room', list(row(2, 'b@example.com', 5, 5, { disabled: true }), row(3, 'c@example.com', 5, 5, { usageStatus: 'token_expired' }),
      row(4, 'd@example.com', 30, 30, { usageAgeSeconds: 60 })), [], {}, 55, true, {}, HOLD_A + room('d@example.com', 4, 1, 30, 30)],
    ['UP05', 'the session\'s email is excluded, every row with it, in any case', list(row(1, A_EMAIL, 5, 5), row(5, 'A@Example.com', 1, 1, { usageAgeSeconds: 9000 }),
      row(2, 'b@example.com', 60, 60)), [], {}, 55, true, {}, HOLD_A + noRoom('pool readings up to 2 min old')],
    ['UP06', 'label unknown: the session\'s account is not excluded, and the text says so', list(row(1, A_EMAIL, 5, 5), row(2, 'b@example.com', 60, 60)),
      [], {}, 55, false, {}, HOLD_MSG + room(A_EMAIL, 1, 2, 5, 5, true)],
    ['UP07', 'label unknown, no room', list(row(2, 'b@example.com', 60, 60)), [], {}, 55, false, {}, HOLD_MSG + noRoom('pool readings up to 2 min old', true)],
    ['UP08', 'only the session\'s rows: no other account, no readings', list(row(1, A_EMAIL, 5, 5)), [], {}, 55, true, {}, HOLD_A + noRoom('no pool readings')],
    ['UP09', 'per-meter holds judge room (7d 70 is under its own hold of 75)', list(row(2, 'b@example.com', 10, 70)), [], {}, 65, true,
      { fiveHour: { hold: 60, deny: null }, sevenDay: { hold: 75, deny: null } },
      HOLD_A.replace('5h 55%, 7d 10%. 5h at or above 50%', '5h 65%, 7d 10%. 5h at or above 60%') + room('b@example.com', 2, 2, 10, 70)],
    ['UP10', 'a missing program: no pool reading', null, { command: [MISSING] }, {}, 55, true, {}, HOLD_A + ` No pool reading (${MISSING} not found).`],
    ['UP11', 'a stub that sleeps past the timeout: no pool reading', list(row(2, 'b@example.com', 5, 5)), ['--sleep', '10000'], { timeoutSeconds: 1 }, 55, true, {},
      HOLD_A + ' No pool reading (no answer within 1 s).'],
    ['UP12', 'a non-zero exit: no pool reading', list(row(2, 'b@example.com', 5, 5)), ['--exit', '3'], {}, 55, true, {}, HOLD_A + ` No pool reading (${NODE} exited 3).`],
    ['UP13', 'bad JSON: no pool reading', 'not json {', [], {}, 55, true, {}, HOLD_A + ' No pool reading (output is not the list --json shape).'],
    ['UP14', 'JSON without accounts[]: no pool reading', { schemaVersion: 1 }, [], {}, 55, true, {}, HOLD_A + ' No pool reading (output is not the list --json shape).'],
    ['UP21', 'a last-good reading within an hour has room, with its own age', list(row(2, 'b@example.com', null, null, { usageStatus: 'unavailable', usage: null,
      usageAgeSeconds: undefined, lastGoodUsage: { fiveHour: { pct: 10 }, sevenDay: { pct: 20 } }, lastGoodAgeSeconds: 1800 })), [], {}, 55, true, {},
      HOLD_A + room('b@example.com', 2, 30, 10, 20)],
    ['UP22', 'a last-good reading older than an hour has none', list(row(2, 'b@example.com', null, null, { usageStatus: 'unavailable', usage: null,
      usageAgeSeconds: undefined, lastGoodUsage: { fiveHour: { pct: 10 }, sevenDay: { pct: 20 } }, lastGoodAgeSeconds: 3700 })), [], {}, 55, true, {},
      HOLD_A + noRoom('no pool readings')],
    ['UP23', 'same email, another known organization: not the session\'s account', list(row(1, A_EMAIL, 5, 5, { organizationUuid: 'org-1' }),
      row(6, A_EMAIL, 10, 10, { organizationUuid: 'org-2' })), [], {}, 55, true, {}, HOLD_A + room(A_EMAIL, 6, 2, 10, 10)],
    ['UP24', 'same email, organization unknown on one side: excluded', list(row(1, A_EMAIL, 5, 5, { organizationUuid: 'org-1' }), row(6, A_EMAIL, 5, 5),
      row(2, 'b@example.com', 60, 60)), [], {}, 55, true, {}, HOLD_A + noRoom('pool readings up to 2 min old')],
    ['UP25', 'a room row whose email is not an address is named by its slot alone', list(row(7, 'not an\naddress', 10, 10)), [], {}, 55, true, {},
      HOLD_A + room('b@example.com', 7, 2, 10, 10).replace('account b@example.com (slot 7)', 'slot 7')],
    ['UP15', 'an allowed launch spawns nothing', list(row(2, 'b@example.com', 5, 5)), [], {}, 20, true, {}, null, false],
    ['UP16', 'a HOLD lifted by a grant spawns nothing', list(row(2, 'b@example.com', 5, 5)), [], {}, 55, true, {}, null, false, true],
    ['UP17', 'a deny line spawns nothing, and its text has no pool part', list(row(2, 'b@example.com', 5, 5)), [], {}, 85, true, { deny: 80 },
      STOP_MSG.replace('Usage gate:', `Usage gate (${A_EMAIL}):`), false],
  ];
  for (const [id, label, fixture, flagsOrCmd, poolExtra, five, known, usageExtra, expect, marker, grant] of UP) {
    if (!selected(id)) continue;
    const markerFile = path.join(scratch, `up-marker-${id}`);
    fs.rmSync(markerFile, { force: true });
    let usage = Object.assign({}, usageExtra);
    if (fixture !== null || !Array.isArray(flagsOrCmd)) {
      let command = flagsOrCmd.command;
      if (!command) {
        const fx = path.join(scratch, `up-fixture-${id}.json`);
        fs.writeFileSync(fx, typeof fixture === 'string' ? fixture : JSON.stringify(fixture));
        command = [NODE, stub, fx, ...flagsOrCmd, '--marker', markerFile];
      }
      usage.pool = Object.assign({ command }, poolExtra);
    }
    const policy = scratchPolicy(`up-${id}`, { usage });
    fs.rmSync(stateDir, { recursive: true, force: true });
    fs.mkdirSync(stateDir, { recursive: true });
    fs.writeFileSync(stateFile, JSON.stringify(Object.assign(fresh(five, 10), known ? { account: { uuid: 'uuid-a', organizationUuid: 'org-1', email: A_EMAIL } } : {})));
    const loginFile = path.join(home, '.claude.json');
    if (known) fs.writeFileSync(loginFile, JSON.stringify({ oauthAccount: { accountUuid: 'uuid-a', organizationUuid: 'org-1', emailAddress: A_EMAIL } }));
    else fs.rmSync(loginFile, { force: true });
    fs.rmSync(grantDir, { recursive: true, force: true });
    if (grant) { fs.mkdirSync(grantDir, { recursive: true }); fs.writeFileSync(path.join(grantDir, 'user.json'), JSON.stringify(g())); }
    const r = run('usage-gate', gateInput(), gateEnv({ HOOK_POLICY_FILE: policy }));
    let ok;
    let detail;
    if (expect === null) { ok = r.code === 0 && r.stdout === ''; detail = `expected allow (exit 0, no stdout); stderr ${r.stderr}`; }
    else {
      const d = parseDecision(r.stdout);
      ok = r.code === 0 && !!d && d.decision === 'deny' && d.reason === expect;
      detail = `expected reason ${JSON.stringify(expect)}; stderr ${r.stderr}`;
    }
    if (ok && marker !== undefined && fs.existsSync(markerFile) !== marker) { ok = false; detail = `the pool stub ${marker ? 'did not run' : 'ran'}`; }
    report(id, `${label} -> ${expect === null ? 'allow' : 'deny'}`, ok, detail, r.stdout);
  }
  fs.rmSync(path.join(home, '.claude.json'), { force: true });
  fs.rmSync(grantDir, { recursive: true, force: true });

  // The key itself: validated like the others, defaults filled in by the loader.
  const { load } = require('./policy');
  const loadUsage = (name, pool) => load(scratchPolicy(`up-load-${name}`, { usage: { pool } }));
  const KEYS = [
    ['UP18', 'pool without timeoutSeconds loads with 15', () => {
      const r = loadUsage('default', { command: ['cswap', 'list', '--json'], $comment: 'x' });
      return (r.error === null && JSON.stringify(r.policy.usage.pool) === '{"command":["cswap","list","--json"],"timeoutSeconds":15}') || `${r.error} ${JSON.stringify(r.policy.usage.pool)}`;
    }],
    ['UP19', 'pool null loads; the base default is null', () => {
      const r = loadUsage('null', null);
      return (r.error === null && r.policy.usage.pool === null && load(POLICIES.none).policy.usage.pool === null) || r.error;
    }],
    ['UP26', 'timeoutSeconds 1 and 60 load (the integer range ends)', () => {
      const r = [1, 60].map((t) => loadUsage(`t${t}`, { command: ['x'], timeoutSeconds: t }));
      return r.every((x) => x.error === null) || r.map((x) => x.error).join('; ');
    }],
    ['UP20', 'malformed pools: empty command, a string command, an empty word, timeoutSeconds 0, 0.5, 61, 600 or a string, an unknown key, an array', () => {
      const bad = [{ command: [] }, { command: 'cswap list' }, { command: ['cswap', ''] }, { command: ['x'], timeoutSeconds: 0 },
        { command: ['x'], timeoutSeconds: 0.5 }, { command: ['x'], timeoutSeconds: 61 }, { command: ['x'], timeoutSeconds: 600 },
        { command: ['x'], timeoutSeconds: '15' }, { command: ['x'], shell: true }, ['cswap'], {}];
      const loaded = bad.map((p, i) => loadUsage(`bad-${i}`, p));
      const accepted = loaded.map((r, i) => (r.error === null ? JSON.stringify(bad[i]) : null)).filter((x) => x);
      return accepted.length === 0 || `accepted: ${accepted.join(', ')}`;
    }],
  ];
  for (const [id, label, check] of KEYS) {
    if (!selected(id)) continue;
    let res;
    try { res = check(); } catch (e) { res = e.message; }
    report(id, label, res === true, res);
  }
}

// ---------- the finish keys, read by nothing (group UF; ADR 0027 item 5) ----------
// Fixture finish-75.json: hold 50, fiveHour.finish 75, sevenDay.hold 97 and a pool stub (the UP
// cases' stub, with a marker file that shows whether it ran; its list has no account, so a HOLD deny
// ends in the no-room text). CLAUDE_PROJECT_DIR is a scratch tree whose .claude/settings.json carries
// the gate's entry alone. The fields a lead's call once carried, agent_id "a1" and agent_type
// "wave-lead", change nothing: the gate gives every caller today's HOLD text, byte for byte.
const ufDir = path.join(scratch, 'uf');
fs.mkdirSync(ufDir, { recursive: true });
const UF_MARKER = path.join(ufDir, 'pool-ran');
const UF_POOL = path.join(ufDir, 'pool-list.json');
fs.writeFileSync(UF_POOL, JSON.stringify({ schemaVersion: 1, accounts: [] }));
const F75_USAGE = { hold: 50, fiveHour: { finish: 75 }, sevenDay: { hold: 97 },
  pool: { command: [NODE, path.join(scratch, 'pool-stub.js'), UF_POOL, '--marker', UF_MARKER] } };
// finish-75.json, or a variant: each usage key given replaces the fixture's, a meter's object merged.
function ufPolicy(name, usageExtra) {
  const usage = Object.assign({}, HATCHERY_POLICY.usage, F75_USAGE);
  for (const [k, val] of Object.entries(usageExtra || {})) {
    const merge = val && typeof val === 'object' && !Array.isArray(val) && (k === 'fiveHour' || k === 'sevenDay');
    usage[k] = merge ? Object.assign({}, usage[k], val) : val;
  }
  const f = path.join(ufDir, `${name}.json`);
  fs.writeFileSync(f, JSON.stringify(Object.assign({}, HATCHERY_POLICY, { usage })));
  return f;
}
const FINISH_75 = ufPolicy('finish-75');
// The scratch tree: its settings.json carries the gate's entry alone.
const ufTree = path.join(ufDir, 'tree');
fs.mkdirSync(path.join(ufTree, '.claude'), { recursive: true });
fs.writeFileSync(path.join(ufTree, '.claude', 'settings.json'), JSON.stringify({ hooks: { PreToolUse: [
  { matcher: 'Agent|Workflow|SendMessage', hooks: [{ type: 'command', command: 'node "${CLAUDE_PROJECT_DIR:-.}/.claude/hooks/usage-gate.js"' }] }] } }));
{
  const LEAD = { agent_id: 'a1', agent_type: 'wave-lead' };
  const AGENT_IN = { tool_name: 'Agent', tool_input: { subagent_type: 'coder', prompt: 'Read the brief and do the work.' } };
  const SEND_IN = { tool_name: 'SendMessage', tool_input: { to: 'w7', message: 'Fix round 1: read the review file and write the response file.' } };
  const POOL_TEXT = ' No other account has room (no pool readings) (this session\'s account not excluded); an override grant is still the lift (ADR 0006).';
  const HOLD_F = HOLD_MSG + POOL_TEXT; // today's HOLD deny at 5h 55, 7d 10 under finish-75.json
  const HOLD_ADVICE = 'Do not start new subagents. Let in-flight agents finish, run the handoff skill, commit from the main session, then report; what follows per meter: .claude/skills/handoff/hold.md.';
  const SEND = ' No resuming or messaging agents (SendMessage).';
  // One gate run. o: { five, seven, state, payload, policy }.
  function ufRun(o) {
    fs.rmSync(stateDir, { recursive: true, force: true });
    fs.mkdirSync(stateDir, { recursive: true });
    fs.writeFileSync(stateFile, JSON.stringify(o.state || fresh(o.five, o.seven === undefined ? 10 : o.seven)));
    fs.rmSync(grantDir, { recursive: true, force: true });
    fs.rmSync(ovFile, { force: true });
    fs.rmSync(UF_MARKER, { force: true });
    const r = run('usage-gate', gateInput(Object.assign({}, AGENT_IN, o.payload)),
      gateEnv({ HOOK_POLICY_FILE: o.policy || FINISH_75, CLAUDE_PROJECT_DIR: ufTree }));
    const d = parseDecision(r.stdout);
    return { code: r.code, stdout: r.stdout, stderr: r.stderr, reason: d && d.decision === 'deny' ? d.reason : null, pool: fs.existsSync(UF_MARKER) };
  }
  const allowedR = (r) => r.code === 0 && r.stdout === '';
  const uf = (id, label, fn) => {
    if (!selected(id)) return;
    const p = [];
    try { fn(p); } catch (e) { p.push(`threw: ${e.message}`); }
    report(id, label, p.length === 0, p.join('; '));
  };
  const same = (p, got, want, what) => { if (JSON.stringify(got) !== JSON.stringify(want)) p.push(`${what}: ${JSON.stringify(got)}, expected ${JSON.stringify(want)}`); };
  const allows = (p, r, stderrHas, what) => {
    if (!allowedR(r)) p.push(`${what}: expected allow, got exit ${r.code}, stdout ${r.stdout}`);
    for (const s of [].concat(stderrHas || [])) if (!r.stderr.includes(s)) p.push(`${what}: stderr lacks ${JSON.stringify(s)}: ${r.stderr}`);
  };

  uf('UF01', 'agent_id "a1" and agent_type "wave-lead" on Agent and SendMessage at 5h 55 and 74 under finish 75: the deny the same call without them gets, pool advice included, no past HOLD on stderr', (p) => {
    for (const [tool, input] of [['Agent', AGENT_IN], ['SendMessage', SEND_IN]]) {
      for (const five of [55, 74]) {
        const what = `${tool} at 5h ${five}`;
        const want = `Usage gate: 5h ${five}%, 7d 10%. 5h at or above 50%: ${HOLD_ADVICE}${tool === 'SendMessage' ? SEND : ''} Lifting this early is the user's decision (docs/hatchery/decisions/0006-hook-policy-file.md).${POOL_TEXT}`;
        const plain = ufRun({ five, payload: input });
        const lead = ufRun({ five, payload: Object.assign({}, input, LEAD) });
        same(p, [plain.reason, plain.pool], [want, true], `${what}, without the fields`);
        same(p, [lead.reason, lead.pool], [want, true], `${what}, with them`);
        if (lead.stderr.includes('past HOLD')) p.push(`${what}: stderr says past HOLD: ${lead.stderr}`);
      }
    }
  });
  uf('UF10', 'malformed: finish 40 under hold 50, finishAgents "any", a shared usage.finish: load() names it, the gate takes the base defaults (a lead gets HOLD at 55, stderr says so), git-guard denies git', (p) => {
    const { load } = require('./policy');
    for (const [name, extra, err] of [['uf10-below', { fiveHour: { finish: 40 } }, 'usage finish is below hold for the 5h meter'],
      ['uf10-any', { finishAgents: 'any' }, 'usage.finishAgents has the wrong type or value ("any")'],
      ['uf10-shared', { finish: 80 }, 'unknown key usage.finish']]) {
      const f = ufPolicy(name, extra);
      const l = load(f);
      same(p, l.error, `${f}: ${err}`, `${name} load`);
      const r = ufRun({ five: 55, payload: LEAD, policy: f });
      same(p, r.reason, HOLD_MSG, `${name} gate`);
      if (!r.stderr.includes(`${err}; using the base defaults.`)) p.push(`${name}: stderr ${r.stderr}`);
      const g = run('git-guard', JSON.stringify({ hook_event_name: 'PreToolUse', tool_name: 'Bash', cwd: repoMain, tool_input: { command: 'git status' } }),
        envWith({ HOOK_POLICY_FILE: f, HOME: guardHome, USERPROFILE: guardHome }));
      const d = parseDecision(g.stdout);
      if (!(g.code === 0 && d && d.decision === 'deny' && d.reason.startsWith(`git-guard: ${PREFIX.policy}`))) p.push(`${name} git-guard: exit ${g.code}, ${g.stdout}`);
    }
  });
  uf('UF14', 'the coordinator (no agent_id) at 5h 55: today\'s HOLD text; at 5h 80 and 20 as without the keys', (p) => {
    same(p, ufRun({ five: 55 }).reason, HOLD_F, 'coordinator 55');
    same(p, ufRun({ five: 80 }).reason, HOLD_F.replace('5h 55%', '5h 80%'), 'coordinator 80');
    allows(p, ufRun({ five: 20 }), [], 'coordinator 20');
  });
  fs.rmSync(grantDir, { recursive: true, force: true });
  fs.rmSync(ovFile, { force: true });
}

// ---------- statusline ----------
// Runs .claude/statusline.js with a scratch HOME. The cache must merge per window and never lose
// numbers to a refresh that carries no rate_limits.
const slHome = path.join(scratch, 'sl-home');
fs.mkdirSync(path.join(slHome, '.claude'), { recursive: true });
// One file per session (ADR 0011): the S cases run as session SL_SID unless they say otherwise.
const SL_SID = 'sess-sl';
const slDir = path.join(slHome, '.claude', 'usage-state');
const slFile = path.join(slDir, `${SL_SID}.json`);
const readSl = () => { try { return fs.readFileSync(slFile, 'utf8'); } catch (_) { return null; } };
function statusline(stdin, policy, extraEnv) {
  const r = spawnSync(NODE, [path.join(HOOKS, '..', 'statusline.js')], {
    input: stdin, encoding: 'utf8', timeout: 30000,
    env: envWith(Object.assign({ HOME: slHome, USERPROFILE: slHome, CLAUDE_CONFIG_DIR: undefined, HOOK_POLICY_FILE: policy || POLICIES.hatchery }, extraEnv)),
  });
  return { code: r.status, stdout: r.stdout || '' };
}
const bare = (extra) => JSON.stringify(Object.assign({ model: { display_name: 'M' }, session_id: SL_SID }, extra));
const rl = (five, seven) => JSON.stringify({ model: { display_name: 'M' }, session_id: SL_SID, rate_limits: Object.assign({},
  five === null ? {} : { five_hour: { used_percentage: five, resets_at: nowSec + 3600 } },
  seven === null ? {} : { seven_day: { used_percentage: seven, resets_at: nowSec + 86400 * 3 } }) });
// [id, label, stdin, policy, check(result, fileBefore, fileAfter) -> true or a failure detail]
const S = [
  ['S01', 'both windows written', rl(55, 20), null, (r, b, a) => {
    const j = JSON.parse(a);
    return (j.five_hour.used_percentage === 55 && j.five_hour.resets_at === nowSec + 3600 && j.seven_day.used_percentage === 20 &&
      typeof j.updatedAt === 'number' && r.stdout.includes('5h 55%') && r.stdout.endsWith(' HOLD')) || `file ${a}, line ${r.stdout}`;
  }],
  ['S02', 'no rate_limits: file untouched, cached numbers shown', bare(), null,
    (r, b, a) => (b === a && r.stdout.includes('5h 55%') && r.stdout.includes('7d 20%')) || `before ${b}, after ${a}, line ${r.stdout}`],
  ['S03', 'one window: the other is kept', rl(null, 30), null, (r, b, a) => {
    const j = JSON.parse(a);
    return (j.five_hour.used_percentage === 55 && j.seven_day.used_percentage === 30) || `file ${a}`;
  }],
  ['S04', 'malformed stdin: prints, writes nothing', 'not json', null,
    (r, b, a) => (r.code === 0 && b === a && r.stdout.startsWith('? |')) || `exit ${r.code}, line ${r.stdout}`],
  ['S05', 'flags follow the policy (single-branch: 85 is HOLD)', rl(85, 10), POLICIES.singleBranch, (r) => r.stdout.endsWith(' HOLD') || r.stdout],
  ['S06', 'flags follow the policy (single-branch: 92 is STOP)', rl(92, 10), POLICIES.singleBranch, (r) => r.stdout.endsWith(' STOP') || r.stdout],
  ['S07', 'flags follow the policy (Hatchery, no deny line: 85 is HOLD, was STOP at deny 80)', rl(85, 10), null, (r) => r.stdout.endsWith(' HOLD') || r.stdout],
  ['S10', 'no deny line: both meters at 100 show HOLD, never STOP', rl(100, 100), null,
    (r) => (r.stdout.endsWith(' HOLD') && !r.stdout.includes('STOP')) || r.stdout],
  ['S11', 'a deny line set: 85 is STOP', rl(85, 10), deny80, (r) => r.stdout.endsWith(' STOP') || r.stdout],
  ['S12', 'workspace.current_dir prints as line 1, meters line unchanged on line 2', JSON.stringify({ model: { display_name: 'M' }, workspace: { current_dir: 'C:/work/repo' }, cwd: 'C:/old' }), null,
    (r) => r.stdout === 'C:/work/repo\n' + statusline(JSON.stringify({ model: { display_name: 'M' } })).stdout || r.stdout],
  ['S15', 'empty current_dir falls back to cwd', JSON.stringify({ model: { display_name: 'M' }, workspace: { current_dir: '' }, cwd: 'C:/old' }), null,
    (r) => r.stdout === 'C:/old\n' + statusline(JSON.stringify({ model: { display_name: 'M' } })).stdout || r.stdout],
  ['S16', 'null workspace and no cwd: the meters line alone', JSON.stringify({ model: { display_name: 'M' }, workspace: null }), null,
    (r) => r.stdout === statusline(JSON.stringify({ model: { display_name: 'M' } })).stdout || r.stdout],
  ['S13', 'only the older cwd field: it is line 1', JSON.stringify({ model: { display_name: 'M' }, cwd: 'C:/old' }), null,
    (r) => (r.stdout.split('\n')[0] === 'C:/old' && r.stdout.split('\n').length === 2 && r.stdout.split('\n')[1].startsWith('M | ctx')) || r.stdout],
  ['S14', 'neither directory field: the meters line alone, no blank first line', JSON.stringify({ model: { display_name: 'M' } }), null,
    (r) => (!r.stdout.includes('\n') && r.stdout.startsWith('M | ctx')) || r.stdout],
  ['S45', 'directory and session_name: line 1 is "dir | name"', JSON.stringify({ model: { display_name: 'M' }, cwd: 'C:/old', session_name: 'my-session' }), null,
    (r) => (r.stdout.split('\n')[0] === 'C:/old | my-session' && r.stdout.split('\n').length === 2 && r.stdout.split('\n')[1].startsWith('M | ctx')) || r.stdout],
  ['S46', 'session_name without a directory: line 1 is the name alone', JSON.stringify({ model: { display_name: 'M' }, session_name: 'my-session' }), null,
    (r) => (r.stdout.split('\n')[0] === 'my-session' && r.stdout.split('\n').length === 2 && r.stdout.split('\n')[1].startsWith('M | ctx')) || r.stdout],
  ['S47', 'empty session_name: the plain directory output', JSON.stringify({ model: { display_name: 'M' }, cwd: 'C:/old', session_name: '' }), null,
    (r) => r.stdout === 'C:/old\n' + statusline(JSON.stringify({ model: { display_name: 'M' } })).stdout || r.stdout],
  ['S48', 'non-string session_name: the plain directory output', JSON.stringify({ model: { display_name: 'M' }, cwd: 'C:/old', session_name: 42 }), null,
    (r) => r.stdout === 'C:/old\n' + statusline(JSON.stringify({ model: { display_name: 'M' } })).stdout || r.stdout],
  ['S49', 'control characters in session_name become a space and keep the two-line layout', JSON.stringify({ model: { display_name: 'M' }, cwd: 'C:/old', session_name: 'a\nb\u001b[31mc' }), null,
    (r) => (r.stdout.split('\n')[0] === 'C:/old | a b [31mc' && r.stdout.split('\n').length === 2 && !r.stdout.includes('\u001b')) || r.stdout],
  ['S50', 'session_name of only control characters counts as no name', JSON.stringify({ model: { display_name: 'M' }, cwd: 'C:/old', session_name: '\n\u001b ' }), null,
    (r) => r.stdout === 'C:/old\n' + statusline(JSON.stringify({ model: { display_name: 'M' } })).stdout || r.stdout],
  ['S57', 'effort.level follows the model name: "Opus 5.5 high | ctx"', JSON.stringify({ model: { display_name: 'Opus 5.5' }, effort: { level: 'high' } }), null,
    (r) => r.stdout.startsWith('Opus 5.5 high | ctx ') || r.stdout],
  ['S58', 'no effort key: the model name alone, the line otherwise the same', JSON.stringify({ model: { display_name: 'Opus 5.5' } }), null,
    (r) => (r.stdout.startsWith('Opus 5.5 | ctx ') &&
      r.stdout === statusline(JSON.stringify({ model: { display_name: 'Opus 5.5' }, effort: { level: 'xhigh' } })).stdout.replace('Opus 5.5 xhigh', 'Opus 5.5')) || r.stdout],
  ['S59', 'effort.level not a plain lowercase word (number, empty, control characters, upper case, null effort): omitted', JSON.stringify({ model: { display_name: 'Opus 5.5' }, effort: { level: 3 } }), null,
    (r) => {
      const bad = [{ level: '' }, { level: 'hi\u001b[31m' }, { level: 'a\nb' }, { level: 'HIGH' }, { level: 'high max' }, null, 'high', {}];
      const outs = [r.stdout, ...bad.map((e) => statusline(JSON.stringify({ model: { display_name: 'Opus 5.5' }, effort: e })).stdout)];
      const wrong = outs.filter((o) => !o.startsWith('Opus 5.5 | ctx ') || o.includes('\n'));
      return !wrong.length || wrong.join(' / ');
    }],
];
fs.rmSync(slFile, { force: true });
for (const [id, label, stdin, policy, check] of S) {
  if (!selected(id)) continue;
  const before = readSl();
  const r = statusline(stdin, policy);
  const after = readSl();
  let res;
  try { res = check(r, before, after); } catch (e) { res = e.message; }
  report(id, label, res === true, res, r.stdout);
}
// Thresholds beside each meter, and "HOLD lifted" when a grant for this session lifts every tripped
// meter. Grants live in the scratch HOME, as the gate's UG cases do.
{
  const slGrants = path.join(slHome, '.claude', 'usage-gate-overrides');
  const withSession = (five, seven, sid) => JSON.stringify(Object.assign(JSON.parse(rl(five, seven)), { session_id: sid }));
  const withDir = (five, seven, dir) => JSON.stringify(Object.assign(JSON.parse(rl(five, seven)), { workspace: { current_dir: dir } }));
  const envPolicy = scratchPolicy('sl-override-env', Object.assign({}, HATCHERY_POLICY, { usage: Object.assign({}, HATCHERY_POLICY.usage, { overrideEnv: 'SL_TEST_OVERRIDE' }) }));
  const proj = path.join(scratch, 'sl-project');
  const SL = [
    ['S17', 'base policy shows (hold 50) beside both meters, no stop part', rl(24, 72), null, {},
      (o) => (o.includes('5h 24% (hold 50) ->') && o.includes('7d 72% (hold 50) ->') && !o.includes('stop')) || o],
    ['S18', 'per-meter policy shows each meter its own hold and stop', rl(24, 72), POLICIES.perMeter, {},
      (o) => (o.includes('5h 24% (hold 60 stop 80) ->') && o.includes('7d 72% (hold 75 stop 90) ->')) || o],
    ['S19', 'HOLD with a grant for this session reads HOLD lifted', withSession(55, 20, 'x'), null, { 'sess.json': { until: nowSec + 3600, session: 'x' } },
      (o) => o.endsWith(' HOLD lifted') || o],
    ['S20', 'HOLD with a grant for another session reads HOLD', withSession(55, 20, 'x'), null, { 'sess.json': { until: nowSec + 3600, session: 'y' } },
      (o) => (o.endsWith(' HOLD') && !o.includes('lifted')) || o],
    ['S21', 'HOLD on 5h with a grant lifting only 7d stays HOLD', withSession(55, 20, 'x'), null, { 'sess.json': { until: nowSec + 3600, session: 'x', meters: ['7d'] } },
      (o) => (o.endsWith(' HOLD') && !o.includes('lifted')) || o],
    ['S22', 'STOP with a grant for this session stays STOP', withSession(85, 10, 'x'), deny80, { 'sess.json': { until: nowSec + 3600, session: 'x' } },
      (o) => (o.endsWith(' STOP') && !o.includes('lifted')) || o],
    ['S23', 'HOLD with a project grant matching workspace.current_dir reads HOLD lifted', withDir(55, 20, path.join(proj, 'sub')), null, { 'proj.json': { until: nowSec + 3600, project: proj } },
      (o) => o.endsWith(' HOLD lifted') || o],
    ['S24', 'HOLD with a project grant for another directory reads HOLD', withDir(55, 20, path.join(scratch, 'elsewhere')), null, { 'proj.json': { until: nowSec + 3600, project: proj } },
      (o) => (o.endsWith(' HOLD') && !o.includes('lifted')) || o],
    ['S25', 'HOLD with usage.overrideEnv set to 1 in the environment reads HOLD lifted', rl(55, 20), envPolicy, {},
      (o) => o.endsWith(' HOLD lifted') || o, { SL_TEST_OVERRIDE: '1' }],
    ['S42', 'no session_id: a session grant does not lift, the line reads HOLD', JSON.stringify(Object.assign(JSON.parse(rl(55, 20)), { session_id: undefined })), null,
      { 'sess.json': { until: nowSec + 3600, session: SL_SID } }, (o) => (o.endsWith(' HOLD') && !o.includes('lifted') && o.includes('5h 55%')) || o],
  ];
  for (const [id, label, stdin, policy, grants, check, extraEnv] of SL) {
    if (!selected(id)) continue;
    fs.rmSync(slGrants, { recursive: true, force: true });
    fs.mkdirSync(slGrants, { recursive: true });
    for (const [name, contents] of Object.entries(grants)) fs.writeFileSync(path.join(slGrants, name), JSON.stringify(contents));
    const r = statusline(stdin, policy, extraEnv);
    const res = check(r.stdout);
    report(id, label, res === true, res, r.stdout);
  }
  fs.rmSync(slGrants, { recursive: true, force: true });
}
// A set finish shows nothing (ADR 0027): the meter reads "(hold 50)" or "(hold 50 stop 90)", never
// " finish <n>", whether finish is above the hold or at it.
if (selected('S56')) {
  const a = statusline(rl(55, 10), FINISH_75).stdout;
  const b = statusline(rl(55, 10), ufPolicy('finish-75-stop-90', { fiveHour: { deny: 90 } })).stdout;
  const d = statusline(rl(55, 10), ufPolicy('finish-at-hold', { fiveHour: { finish: 50 } })).stdout;
  report('S56', 'finish-75.json shows 5h 55% (hold 50) and 7d (hold 97); with a deny of 90 (hold 50 stop 90); with finish at the hold (hold 50); never finish',
    a.includes('| 5h 55% (hold 50) ->') && a.includes('| 7d 10% (hold 97) ->') && b.includes('| 5h 55% (hold 50 stop 90) ->') &&
    d.includes('| 5h 55% (hold 50) ->') && ![a, b, d].some((s) => s.includes('finish')),
    [a, b, d].join(' / '), a);
}
// A cached window past its reset never shows its old number: a 5h window beside a live 7d one is
// omitted (as on an account without a 5-hour limit), and with both past their reset both read n/a.
if (selected('S08')) {
  fs.mkdirSync(slDir, { recursive: true });
  fs.writeFileSync(slFile, JSON.stringify({ updatedAt: nowSec, five_hour: { used_percentage: 90, resets_at: nowSec - 1 }, seven_day: { used_percentage: 5 } }));
  const r = statusline(bare());
  report('S08', 'cached 5h window past its reset, 7d live: 5h omitted, old number not shown',
    !r.stdout.includes('5h ') && !r.stdout.includes('90%') && r.stdout.includes('7d 5%') && !r.stdout.includes('STOP'), r.stdout, r.stdout);
}
if (selected('S51')) {
  fs.mkdirSync(slDir, { recursive: true });
  fs.writeFileSync(slFile, JSON.stringify({ updatedAt: nowSec, five_hour: { used_percentage: 90, resets_at: nowSec - 1 }, seven_day: { used_percentage: 5, resets_at: nowSec - 1 } }));
  const r = statusline(bare());
  report('S51', 'both cached windows past their reset: both read n/a', r.stdout.includes('5h n/a') && r.stdout.includes('7d n/a'), r.stdout, r.stdout);
}
// The 5h segment on accounts without a 5-hour limit: the payload carries seven_day alone. Each case
// starts from no cache file.
{
  const S5 = [
    ['S52', 'payload with only seven_day: the 5h segment is omitted, 7d shown with its thresholds', rl(null, 12),
      (o) => (!o.includes('5h') && /\| 7d 12% \(hold 50\) ->/.test(o)) || o],
    ['S53', 'no rate_limits yet: both meters read n/a', bare(),
      (o) => (o.includes('| 5h n/a (hold 50) | 7d n/a (hold 50)')) || o],
    ['S54', 'both windows in the payload: both shown', rl(24, 12),
      (o) => (o.includes('| 5h 24% (hold 50) ->') && o.includes('| 7d 12% (hold 50) ->')) || o],
    ['S55', 'only seven_day at HOLD: the flag stays on the 7d segment', rl(null, 60),
      (o) => (!o.includes('5h') && / 7d 60% \(hold 50\) ->.* HOLD$/.test(o)) || o],
  ];
  for (const [id, label, stdin, check] of S5) {
    if (!selected(id)) continue;
    fs.rmSync(slFile, { recursive: true, force: true });
    const r = statusline(stdin);
    const res = check(r.stdout);
    report(id, label, res === true, res, r.stdout);
  }
  fs.rmSync(slFile, { recursive: true, force: true });
}
// A rename that fails (the cache path is a directory here) leaves no temporary file behind.
if (selected('S09')) {
  fs.rmSync(slFile, { force: true });
  fs.mkdirSync(slFile, { recursive: true });
  const r = statusline(rl(40, 10));
  const left = fs.readdirSync(path.dirname(slFile)).filter((f) => f.endsWith('.tmp'));
  report('S09', 'failed rename: no .tmp left, line still prints', r.code === 0 && left.length === 0 && r.stdout.includes('5h 40%'),
    `exit ${r.code}, leftovers ${left.join(', ')}`, r.stdout);
  fs.rmSync(slFile, { recursive: true, force: true });
}
// The per-session file and the account label (ADR 0011). Each case gets its own empty scratch home
// (and config dir): setup(h, cfg) writes what it needs, the renders run in order through
// render(stdin, env), and check(ctx) returns true or a failure detail.
{
  // org undefined is org-1, null leaves organizationUuid out.
  const login = (uuid, email, org) => JSON.stringify({ oauthAccount: Object.assign({ accountUuid: uuid },
    org === null ? {} : { organizationUuid: org || 'org-1' }, email === null ? {} : { emailAddress: email }) });
  const stFile = (h, sid) => path.join(h, '.claude', 'usage-state', `${sid}.json`);
  const readJ = (f) => { try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch (_) { return null; } };
  // apiMs given: the payload carries cost.total_api_duration_ms; omitted: no cost at all.
  const pay = (sid, five, seven, apiMs) => JSON.stringify(Object.assign({ model: { display_name: 'M' } }, sid ? { session_id: sid } : {},
    apiMs === undefined ? {} : { cost: { total_cost_usd: 0.1, total_api_duration_ms: apiMs } },
    five === null && seven === null ? {} : { rate_limits: Object.assign({},
      five === null ? {} : { five_hour: { used_percentage: five, resets_at: nowSec + 3600 } },
      seven === null ? {} : { seven_day: { used_percentage: seven, resets_at: nowSec + 86400 * 3 } }) }));
  const ago = (f, days) => { const t = nowSec - days * 86400; fs.utimesSync(f, t, t); };
  const SN = [
    ['S26', 'session_id present: writes usage-state/<id>.json, no label, no account segment', () => {}, (c) => {
      c.render(pay('s1', 55, 20));
      const j = readJ(stFile(c.h, 's1'));
      return (j && j.account === null && j.five_hour.used_percentage === 55 && j.seven_day.used_percentage === 20 && typeof j.updatedAt === 'number' &&
        c.out.startsWith('M | ctx n/a | 5h 55%')) || `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S27', 'session_id absent: writes nothing, shows this payload\'s numbers', () => {}, (c) => {
      c.render(pay(null, 55, 20));
      const dir = path.join(c.h, '.claude', 'usage-state');
      const files = fs.existsSync(dir) ? fs.readdirSync(dir) : [];
      return (files.length === 0 && c.out.includes('5h 55%') && c.out.endsWith(' HOLD')) || `files ${files}, line ${c.out}`;
    }],
    ['S28', 'a session_id that is not a plain name: writes nothing', () => {}, (c) => {
      c.render(pay('../escape', 55, 20));
      const leaked = [path.join(c.h, '.claude', 'escape.json'), path.join(c.h, '.claude', 'usage-state')].filter((f) => fs.existsSync(f));
      return leaked.length === 0 || `written: ${leaked.join(', ')}`;
    }],
    ['S29', 'two sessions side by side keep their own numbers', () => {}, (c) => {
      c.render(pay('s1', 55, 20));
      c.render(pay('s2', 10, 5));
      c.render(pay('s1', null, null));
      const a = readJ(stFile(c.h, 's1'));
      const b = readJ(stFile(c.h, 's2'));
      return (a.five_hour.used_percentage === 55 && b.five_hour.used_percentage === 10 && c.out.includes('5h 55%') && c.out.includes('7d 20%')) ||
        `s1 ${JSON.stringify(a)}, s2 ${JSON.stringify(b)}, line ${c.out}`;
    }],
    ['S30', 'label present: written to the file, account segment after ctx', (h) => fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'owner@example.com')), (c) => {
      c.render(pay('s1', 24, 72));
      const j = readJ(stFile(c.h, 's1'));
      return (j.account && j.account.uuid === 'uuid-a' && j.account.organizationUuid === 'org-1' && j.account.email === 'owner@example.com' &&
        c.out.startsWith('M | ctx n/a | owner | 5h 24% (hold 50) ->')) || `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S31', 'label from CLAUDE_CONFIG_DIR, not the home directory', (h, cfg) => {
      fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'a@example.com'));
      fs.writeFileSync(path.join(cfg, '.claude.json'), login('uuid-b', 'b@example.com'));
    }, (c) => {
      c.render(pay('s1', 24, 72), { CLAUDE_CONFIG_DIR: c.cfg });
      const j = readJ(stFile(c.h, 's1'));
      return (j.account.uuid === 'uuid-b' && c.out.includes('| b |')) || `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S32', 'label from the legacy .config.json, which wins over .claude.json', (h) => {
      fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'a@example.com'));
      fs.writeFileSync(path.join(h, '.config.json'), login('uuid-b', 'b@example.com'));
    }, (c) => {
      c.render(pay('s1', 24, 72));
      const j = readJ(stFile(c.h, 's1'));
      return (j.account.uuid === 'uuid-b' && c.out.includes('| b |')) || `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S33', 'label torn: the cached label is kept, the windows still update', (h) => fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'a@example.com')), (c) => {
      c.render(pay('s1', 24, 72));
      fs.writeFileSync(path.join(c.h, '.claude.json'), login('uuid-b', 'b@example.com').slice(0, 25));
      c.render(pay('s1', 30, 73));
      const j = readJ(stFile(c.h, 's1'));
      return (j.account.uuid === 'uuid-a' && j.five_hour.used_percentage === 30 && c.out.includes('| a |') && c.out.includes('5h 30%')) ||
        `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S34', 'label change with a newer total_api_duration_ms: accepted, every old window dropped', (h) => fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'a@example.com')), (c) => {
      c.render(pay('s1', 55, 20, 1000));
      fs.writeFileSync(path.join(c.h, '.claude.json'), login('uuid-b', 'b@example.com'));
      c.render(pay('s1', 30, null, 2500));
      const j = readJ(stFile(c.h, 's1'));
      return (j.account.uuid === 'uuid-b' && j.five_hour.used_percentage === 30 && !('seven_day' in j) && j.apiMs === 2500 &&
        c.out.includes('| b | 5h 30%') && c.out.includes('7d n/a')) || `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S35', 'label change with the same total_api_duration_ms: refused, nothing written, n/a', (h) => fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'a@example.com')), (c) => {
      c.render(pay('s1', 55, 20, 1000));
      const before = fs.readFileSync(stFile(c.h, 's1'), 'utf8');
      fs.writeFileSync(path.join(c.h, '.claude.json'), login('uuid-b', 'b@example.com'));
      c.render(pay('s1', 55, 20, 1000));
      const after = fs.readFileSync(stFile(c.h, 's1'), 'utf8');
      return (before === after && JSON.parse(after).apiMs === 1000 && c.out.includes('| b | 5h n/a') && c.out.includes('7d n/a') && !c.out.includes('HOLD')) ||
        `before ${before}, after ${after}, line ${c.out}`;
    }],
    ['S40', 'label change with no cost in the payload: accepted', (h) => fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'a@example.com')), (c) => {
      c.render(pay('s1', 55, 20, 1000));
      fs.writeFileSync(path.join(c.h, '.claude.json'), login('uuid-b', 'b@example.com'));
      c.render(pay('s1', 30, null));
      const j = readJ(stFile(c.h, 's1'));
      return (j.account.uuid === 'uuid-b' && j.five_hour.used_percentage === 30 && !('seven_day' in j) && j.apiMs === 1000) ||
        `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S43', 'label change with a smaller total_api_duration_ms (a resumed process): accepted, every old window dropped', (h) => fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'a@example.com')), (c) => {
      c.render(pay('s1', 55, 20, 90000));
      fs.writeFileSync(path.join(c.h, '.claude.json'), login('uuid-b', 'b@example.com'));
      c.render(pay('s1', 30, null, 1200));
      const j = readJ(stFile(c.h, 's1'));
      return (j.account.uuid === 'uuid-b' && j.five_hour.used_percentage === 30 && !('seven_day' in j) && j.apiMs === 1200 &&
        c.out.includes('| b | 5h 30%')) || `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S44', 'label change against a file without apiMs (written by the stage 1 script): accepted', (h) => {
      fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-b', 'b@example.com'));
      fs.mkdirSync(path.join(h, '.claude', 'usage-state'), { recursive: true });
      fs.writeFileSync(stFile(h, 's1'), JSON.stringify({ account: { uuid: 'uuid-a', organizationUuid: 'org-1', email: 'a@example.com' },
        five_hour: { used_percentage: 55 }, seven_day: { used_percentage: 20 }, updatedAt: nowSec }));
    }, (c) => {
      c.render(pay('s1', 30, null, 1000));
      const j = readJ(stFile(c.h, 's1'));
      return (j.account.uuid === 'uuid-b' && j.five_hour.used_percentage === 30 && !('seven_day' in j) && j.apiMs === 1000) ||
        `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S41', 'organization unknown on one side does not differ: a plain merge', (h) => fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'a@example.com')), (c) => {
      c.render(pay('s1', 55, 20, 1000));
      fs.writeFileSync(path.join(c.h, '.claude.json'), login('uuid-a', 'a@example.com', null));
      c.render(pay('s1', 30, null, 1000));
      const j = readJ(stFile(c.h, 's1'));
      return (j.five_hour.used_percentage === 30 && j.seven_day.used_percentage === 20 && c.out.includes('5h 30%') && c.out.includes('7d 20%')) ||
        `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S36', 'no-window render after a label change: nothing written, meters n/a', (h) => fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', 'a@example.com')), (c) => {
      c.render(pay('s1', 55, 20));
      const before = fs.readFileSync(stFile(c.h, 's1'), 'utf8');
      fs.writeFileSync(path.join(c.h, '.claude.json'), login('uuid-b', 'b@example.com'));
      c.render(pay('s1', null, null));
      const after = fs.readFileSync(stFile(c.h, 's1'), 'utf8');
      return (before === after && c.out.includes('| b | 5h n/a') && c.out.includes('7d n/a') && !c.out.includes('HOLD')) ||
        `before ${before}, after ${after}, line ${c.out}`;
    }],
    ['S37', 'label without an email: written, no account segment', (h) => fs.writeFileSync(path.join(h, '.claude.json'), login('uuid-a', null)), (c) => {
      c.render(pay('s1', 24, 72));
      const j = readJ(stFile(c.h, 's1'));
      return (j.account.uuid === 'uuid-a' && j.account.email === null && c.out.startsWith('M | ctx n/a | 5h 24%')) || `file ${JSON.stringify(j)}, line ${c.out}`;
    }],
    ['S38', 'prune: a new session\'s file deletes files older than a day, keeps newer ones', (h) => {
      const dir = path.join(h, '.claude', 'usage-state');
      fs.mkdirSync(dir, { recursive: true });
      for (const n of ['old.json', 'old.json.123.tmp', 'recent.json', 'notes.txt']) fs.writeFileSync(path.join(dir, n), '{}');
      ago(path.join(dir, 'old.json'), 2);
      ago(path.join(dir, 'old.json.123.tmp'), 2);
      ago(path.join(dir, 'notes.txt'), 2);
      ago(path.join(dir, 'recent.json'), 0.5);
    }, (c) => {
      c.render(pay('s1', 24, 72));
      const dir = path.join(c.h, '.claude', 'usage-state');
      const after = fs.readdirSync(dir).sort().join(',');
      // A later file older than a day survives a render of an existing session: prune runs on creation only.
      fs.writeFileSync(path.join(dir, 'later.json'), '{}');
      ago(path.join(dir, 'later.json'), 2);
      c.render(pay('s1', 25, 72));
      const kept = fs.existsSync(path.join(dir, 'later.json'));
      return (after === 'notes.txt,recent.json,s1.json' && kept) || `after ${after}, later kept ${kept}`;
    }],
    ['S39', 'the old single cache file is neither read, written nor deleted', (h) => {
      fs.writeFileSync(path.join(h, '.claude', 'usage-state.json'), JSON.stringify(fresh(95, 95)));
    }, (c) => {
      const old = path.join(c.h, '.claude', 'usage-state.json');
      const before = fs.readFileSync(old, 'utf8');
      c.render(pay('s1', null, null));
      const unread = c.out.includes('5h n/a');
      c.render(pay('s1', 24, 72));
      const after = fs.existsSync(old) ? fs.readFileSync(old, 'utf8') : null;
      return (unread && after === before && c.out.includes('5h 24%')) || `unread ${unread}, old file after ${after}, line ${c.out}`;
    }],
  ];
  for (const [id, label, setup, check] of SN) {
    if (!selected(id)) continue;
    const h = path.join(scratch, `sl-${id}`);
    const cfg = path.join(scratch, `sl-${id}-config`);
    fs.mkdirSync(path.join(h, '.claude'), { recursive: true });
    fs.mkdirSync(cfg, { recursive: true });
    setup(h, cfg);
    const c = { h, cfg, out: '' };
    c.render = (stdin, extraEnv) => {
      const r = spawnSync(NODE, [path.join(HOOKS, '..', 'statusline.js')], {
        input: stdin, encoding: 'utf8', timeout: 30000,
        env: envWith(Object.assign({ HOME: h, USERPROFILE: h, CLAUDE_CONFIG_DIR: undefined, HOOK_POLICY_FILE: POLICIES.hatchery }, extraEnv)),
      });
      c.out = r.status === 0 ? r.stdout || '' : `exit ${r.status}: ${r.stderr}`;
      return c.out;
    };
    let res;
    try { res = check(c); } catch (e) { res = `${e.message}; line ${c.out}`; }
    report(id, label, res === true, res, c.out);
  }
}

// ---------- fitness checks (group F; ADR 0013, ADR 0012's fitness contract) ----------
// One check, deps: in every file deps.paths matches, and in each file of the optional deps.vendored
// list, each literal require call naming a module that is not relative (. or .., or starting ./ ../
// .\ ..\) must name a Node built-in (module.isBuiltin). The distinct other packages (the first path
// segment, or the first two for @scope/name), plus each vendored file (which must exist and carry an
// SPDX identifier, ADR 0012), may number at most deps.budget. The scan reads raw text: a require call
// inside a comment or a string counts too, by design (it errs towards a false block, never a false
// pass). A literal is a quoted or backtick string without an interpolation, after optional spaces,
// comments and extra parentheses, with an optional trailing comma. A skip entry for the check needs
// check, reason (no control characters), date (YYYY-MM-DD) and idea (docs/ideas/YYYY-MM-DD-<slug>.md,
// existing), else the check fails. Lines follow the contract with the case id after the status:
// PASS F1 deps, SKIP F1 deps: ..., FAIL F1 deps: ... F1 runs on this repository (selected by
// --only F1, --only F or --only deps); the other F cases run on scratch trees with the same layout
// and pass when the check gives the line they expect.
const FIT_CONFIG = '.claude/hooks/fitness.json';
const FIT_LIFT = 'lift: skip entry (coordinator, one push, named in the commit message) or ADR amendment (architect)';
const { isBuiltin: fitIsBuiltin } = require('module');
// Spaces, block comments and line comments, as the regex source of one item.
const FIT_GAP = String.raw`(?:\s|/\*[\s\S]*?\*/|//[^\n]*\n)`;
const FIT_REQUIRE = new RegExp(String.raw`\brequire\s*\((?:${FIT_GAP}|\()*` +
  String.raw`(?:'((?:[^'\\\n]|\\.)*)'|"((?:[^"\\\n]|\\.)*)"|` + '`' + String.raw`((?:[^` + '`' + String.raw`\\$]|\\.|\$(?!\{))*)` + '`' + ')' +
  String.raw`${FIT_GAP}*,?${FIT_GAP}*\)`, 'g');
const fitUnescape = (s) => s.replace(/\\(.)/g, '$1');
const fitRelative = (m) => m === '.' || m === '..' || /^\.\.?[/\\]/.test(m);
const fitPackage = (m) => m.split('/').slice(0, m.startsWith('@') ? 2 : 1).join('/');
const FIT_CONTROL = /[\u0000-\u001f\u007f]/;
const fitEscape = (s) => s.replace(/[.+^$(){}|[\]\\]/g, '\\$&');

// Expands one pattern relative to root: / separates segments, * and ? match within one segment.
function fitGlob(root, pattern) {
  let found = [''];
  for (const seg of pattern.split('/')) {
    const next = [];
    for (const rel of found) {
      if (!/[*?]/.test(seg)) { next.push(rel ? `${rel}/${seg}` : seg); continue; }
      const re = new RegExp(`^${fitEscape(seg).replace(/\*/g, '[^/]*').replace(/\?/g, '[^/]')}$`);
      let names = [];
      try { names = fs.readdirSync(path.join(root, rel)).sort(); } catch (_) { /* no such dir: no match */ }
      for (const n of names) if (re.test(n)) next.push(rel ? `${rel}/${n}` : n);
    }
    found = next;
  }
  return found.filter((rel) => { try { return fs.statSync(path.join(root, rel)).isFile(); } catch (_) { return false; } });
}

// Runs the deps check on the tree at root. Returns { status, rest, log }: the contract line is
// `${status} ${rest}`, and log holds the --verbose lines (what was scanned and how it was classed).
function fitnessDeps(root) {
  const log = [];
  const done = (status, rest) => ({ status, rest, log });
  const failed = (detail, key) => done('FAIL', `deps: ${detail}; from ${FIT_CONFIG}${key ? ` ${key}` : ''}; ${FIT_LIFT}`);
  let cfg;
  try {
    cfg = JSON.parse(fs.readFileSync(path.join(root, ...FIT_CONFIG.split('/')), 'utf8').replace(/^﻿/, ''));
  } catch (e) { return failed(`config unreadable (${e.code || e.message})`); }
  if (!cfg || typeof cfg !== 'object' || Array.isArray(cfg)) return failed('config malformed (not an object)');

  // Skip entries first: a malformed one fails the check even when the check would pass.
  const skip = cfg.skip === undefined ? [] : cfg.skip;
  if (!Array.isArray(skip)) return failed('skip entry malformed', 'skip');
  let use = null;
  for (const e of skip) {
    const ours = !e || typeof e !== 'object' || typeof e.check !== 'string' || e.check === 'deps';
    if (!ours) continue;
    let why = null;
    if (!['check', 'reason', 'date', 'idea'].every((k) => typeof e[k] === 'string' && e[k].trim() !== '')) why = 'a field is missing or empty';
    else if (!/^\d{4}-\d{2}-\d{2}$/.test(e.date)) why = 'date is not YYYY-MM-DD';
    else if (FIT_CONTROL.test(e.reason) || FIT_CONTROL.test(e.idea)) why = 'reason or idea holds a control character';
    else if (!/^docs\/ideas\/\d{4}-\d{2}-\d{2}-[^/]+\.md$/.test(e.idea)) why = 'idea is not docs/ideas/YYYY-MM-DD-<slug>.md';
    else {
      let exists = false;
      try { exists = fs.statSync(path.join(root, e.idea)).isFile(); } catch (_) { /* absent */ }
      if (!exists) why = 'idea file does not exist';
    }
    log.push(`skip entry ${JSON.stringify(e)}: ${why || 'well formed'}`);
    if (why) return failed('skip entry malformed', 'skip');
    if (!use) use = e;
  }
  if (use) return done('SKIP', `deps: ${use.reason} (${use.idea})`);

  const d = cfg.deps;
  const strings = (a) => Array.isArray(a) && a.every((s) => typeof s === 'string' && s !== '');
  if (!d || typeof d !== 'object') return failed('config malformed (deps missing)', 'deps');
  if (!Number.isInteger(d.budget) || d.budget < 0) return failed('config malformed (budget is not a whole number)', 'deps.budget');
  if (!strings(d.paths) || d.paths.length === 0 || d.paths.some((p) => p.includes('**'))) {
    return failed('config malformed (paths is not a list of patterns without **)', 'deps.paths');
  }
  if (d.vendored !== undefined && !strings(d.vendored)) return failed('config malformed (vendored is not a list of paths)', 'deps.vendored');
  const vendored = [...new Set(d.vendored || [])];
  log.push(`config ${FIT_CONFIG}: budget ${d.budget}; paths ${d.paths.join(', ')}; vendored ${vendored.length ? vendored.join(', ') : 'none'}`);

  const files = [];
  for (const p of d.paths) {
    const matched = fitGlob(root, p);
    if (matched.length === 0) {
      // A pattern whose literal directory prefix does not exist is skipped (a project that does not take
      // that directory, in a project only); one whose directory exists and matches nothing still fails (ADR 0013, amended 2026-12-14).
      const segs = p.split('/');
      const w = segs.findIndex((x) => /[*?]/.test(x));
      const dir = (w < 0 ? segs.slice(0, -1) : segs.slice(0, w)).join('/');
      let dirExists = true;
      if (dir !== '') { try { dirExists = fs.statSync(path.join(root, ...dir.split('/'))).isDirectory(); } catch (_) { dirExists = false; } }
      if (!dirExists && isProjectTree(root)) { log.push(`pattern ${p}: directory ${dir} does not exist, skipped`); continue; }
      return failed(`${p} matches no file`, 'deps.paths');
    }
    for (const f of matched) if (!files.includes(f)) files.push(f);
  }
  for (const v of vendored) {
    let text = null;
    try { text = fs.readFileSync(path.join(root, v), 'utf8'); } catch (_) { /* reported below */ }
    if (text === null) return failed(`vendored ${v} does not exist`, 'deps.vendored');
    if (!/SPDX-License-Identifier:\s*\S/.test(text)) return failed(`vendored ${v} has no SPDX-License-Identifier`, 'deps.vendored');
    log.push(`${v}: vendored, counted`);
    if (!files.includes(v)) files.push(v);
  }
  const others = new Set();
  const offenders = [];
  for (const f of files) {
    const text = fs.readFileSync(path.join(root, f), 'utf8');
    let n = 0;
    for (const m of text.matchAll(FIT_REQUIRE)) {
      n++;
      const mod = fitUnescape(m[1] !== undefined ? m[1] : m[2] !== undefined ? m[2] : m[3]);
      const line = text.slice(0, m.index).split('\n').length;
      let why;
      if (fitRelative(mod)) why = 'relative path, not counted';
      else if (fitIsBuiltin(mod)) why = 'built-in';
      else { why = `not built-in, counted as ${fitPackage(mod)}`; others.add(fitPackage(mod)); offenders.push(`${f}:${line} requires ${mod}`); }
      log.push(`${f}:${line} ${mod}: ${why}`);
    }
    if (n === 0) log.push(`${f}: no literal require`);
  }
  const count = others.size + vendored.length;
  log.push(`dependencies ${count} (${[...others, ...vendored].join(', ') || 'none'}), budget ${d.budget}`);
  if (count > d.budget) return failed([...offenders, ...vendored.map((v) => `${v} is vendored`)].join(', '), 'deps.budget');
  return done('PASS', 'deps');
}

{
  if (selected('F1') || opt.only === 'deps') {
    const r = fitnessDeps(path.resolve(HOOKS, '..', '..'));
    process.stdout.write(`${r.status} F1 ${r.rest}\n`);
    if (opt.verbose) for (const l of r.log) process.stdout.write(`     ${l}\n`);
    if (r.status === 'FAIL') fail++; else if (r.status === 'SKIP') skipped++; else pass++;
    noteGroup('F1');
  }

  // Scratch trees. The call name is split so that this file does not itself require the fixtures.
  const R = 'req' + 'uire';
  const req = (m) => `${R}('${m}')`;
  const IDEA = 'docs/ideas/2026-01-01-left-pad.md';
  const SKIP_LP = { check: 'deps', reason: 'left-pad until its copy lands', date: '2026-01-01', idea: IDEA };
  const A_JS = `const fs = ${req('fs')};\nconst p = ${req('node:path')};\nconst b = ${req('./b')};\nconst lp = ${req('left-pad')};\n`;
  const CLEAN_JS = `const fs = ${req('fs')};\n`;
  const VENDOR = '// SPDX-License-Identifier: MIT\n// Origin: https://example.invalid/pad.js, 1.0.0, 2026-01-01\n';
  const failLine = (detail, key) => `FAIL deps: ${detail}; from ${FIT_CONFIG} ${key}; ${FIT_LIFT}`;
  const SHAPES_JS = [
    `const a = ${R} ('pkg-a');`,
    `const b = ${R}(\`pkg-b\`);`,
    `const c = ${R}('pkg-c',);`,
    `const d = ${R}(('pkg-d'));`,
    `const e = ${R}(/* why */ 'pkg-e');`,
    `const f = ${R}(\`pkg-\${x}\`);`,
    `const g = ${R}(\n  // reason\n  'pkg-g'\n);`,
  ].join('\n') + '\n';
  const IDEA_FILE = { [IDEA]: '---\ndate: 2026-01-01\nkind: chore\n---\n# Left-pad\n' };
  const HOOKS_ONLY = { budget: 0, paths: ['.claude/hooks/*.js'] };
  // [id, label, deps block, skip list, files { rel: text }, expected line, { bom, logHas: [...] }]
  const F = [
    ['F2', 'a scratch file requires left-pad: fails, with the lift', { budget: 0, paths: ['.claude/hooks/*.js'] }, [],
      { '.claude/hooks/a.js': A_JS }, failLine('.claude/hooks/a.js:4 requires left-pad', 'deps.budget')],
    ['F3', 'the same with a skip entry whose idea file exists: skips, passes', { budget: 0, paths: ['.claude/hooks/*.js'] }, [SKIP_LP],
      { '.claude/hooks/a.js': A_JS, [IDEA]: '---\ndate: 2026-01-01\nkind: chore\n---\n# Left-pad\n' },
      `SKIP deps: ${SKIP_LP.reason} (${IDEA})`],
    ['F4', 'the same skip entry with its idea file absent: fails, skip entry malformed', { budget: 0, paths: ['.claude/hooks/*.js'] }, [SKIP_LP],
      { '.claude/hooks/a.js': A_JS }, failLine('skip entry malformed', 'skip')],
    ['F5', 'a vendored file with its licence counts against a budget of 0: fails', { budget: 0, paths: ['.claude/hooks/*.js'], vendored: ['vendor/pad.js'] }, [],
      { '.claude/hooks/a.js': CLEAN_JS, 'vendor/pad.js': VENDOR }, failLine('vendor/pad.js is vendored', 'deps.budget')],
    ['F6', 'a vendored file without an SPDX identifier fails within budget', { budget: 1, paths: ['.claude/hooks/*.js'], vendored: ['vendor/pad.js'] }, [],
      { '.claude/hooks/a.js': CLEAN_JS, 'vendor/pad.js': '// no licence line\n' }, failLine('vendored vendor/pad.js has no SPDX-License-Identifier', 'deps.vendored')],
    ['F7', 'require shapes: space before the paren, backtick, trailing comma, extra parens, comments', HOOKS_ONLY, [],
      { '.claude/hooks/a.js': SHAPES_JS },
      failLine(['1 requires pkg-a', '2 requires pkg-b', '3 requires pkg-c', '4 requires pkg-d', '5 requires pkg-e', '7 requires pkg-g']
        .map((s) => `.claude/hooks/a.js:${s}`).join(', '), 'deps.budget'), { logHas: ['dependencies 6 '] }],
    ['F8', 'node:test and fs/promises are built-in, node:left-pad is not', HOOKS_ONLY, [],
      { '.claude/hooks/a.js': [req('node:test'), req('fs/promises'), req('node:left-pad')].join(';\n') + ';\n' },
      failLine('.claude/hooks/a.js:3 requires node:left-pad', 'deps.budget')],
    ['F9', 'the relative forms . .. .\\ ..\\ are not counted', HOOKS_ONLY, [],
      { '.claude/hooks/a.js': [req('.'), req('..'), req('.\\\\b'), req('..\\\\c')].join(';\n') + ';\n' }, 'PASS deps',
      { logHas: ['a.js:3 .\\b: relative path', 'a.js:4 ..\\c: relative path', 'dependencies 0 '] }],
    ['F10', 'subpaths count once per package, @scope/name as one', { budget: 2, paths: ['.claude/hooks/*.js'] }, [],
      { '.claude/hooks/a.js': [req('lodash/fp'), req('lodash/get'), req('@scope/pkg/x'), req('@scope/pkg')].join(';\n') + ';\n' }, 'PASS deps',
      { logHas: ['dependencies 2 (lodash, @scope/pkg), budget 2'] }],
    ['F11', 'a vendored path listed twice counts once, and its own requires are scanned', { budget: 1, paths: ['.claude/hooks/*.js'], vendored: ['vendor/pad.js', 'vendor/pad.js'] }, [],
      { '.claude/hooks/a.js': CLEAN_JS, 'vendor/pad.js': `${VENDOR}${req('fs')};\n` }, 'PASS deps',
      { logHas: ['vendor/pad.js:3 fs: built-in', 'dependencies 1 (vendor/pad.js), budget 1'] }],
    ['F12', 'a require in a vendored file counts against the budget', { budget: 1, paths: ['.claude/hooks/*.js'], vendored: ['vendor/pad.js'] }, [],
      { '.claude/hooks/a.js': CLEAN_JS, 'vendor/pad.js': `${VENDOR}${req('left-pad')};\n` },
      failLine('vendor/pad.js:3 requires left-pad, vendor/pad.js is vendored', 'deps.budget')],
    ['F13', 'a skip entry whose date is not YYYY-MM-DD is malformed', HOOKS_ONLY, [Object.assign({}, SKIP_LP, { date: '1 Jan 2026' })],
      Object.assign({ '.claude/hooks/a.js': A_JS }, IDEA_FILE), failLine('skip entry malformed', 'skip')],
    ['F14', 'a skip entry whose idea is an existing file outside docs/ideas is malformed', HOOKS_ONLY, [Object.assign({}, SKIP_LP, { idea: '.claude/hooks/a.js' })],
      { '.claude/hooks/a.js': A_JS }, failLine('skip entry malformed', 'skip')],
    ['F15', 'a skip entry whose reason holds a newline is malformed', HOOKS_ONLY, [Object.assign({}, SKIP_LP, { reason: 'two\nlines' })],
      Object.assign({ '.claude/hooks/a.js': A_JS }, IDEA_FILE), failLine('skip entry malformed', 'skip')],
    ['F16', 'a config with a UTF-8 byte order mark is read', HOOKS_ONLY, [], { '.claude/hooks/a.js': CLEAN_JS }, 'PASS deps', { bom: true }],
  ];
  if (selected('F17')) {
    const tree = (name, files) => {
      const root = path.join(scratch, `fit-F17-${name}`);
      const all = Object.assign({ [FIT_CONFIG]: JSON.stringify({ deps: { budget: 0, paths: ['.claude/hooks/*.js', '.claude/skills/x/*.js'] }, skip: [] }),
        '.claude/hooks/a.js': CLEAN_JS }, files);
      for (const [rel, text] of Object.entries(all)) {
        const f = path.join(root, ...rel.split('/'));
        fs.mkdirSync(path.dirname(f), { recursive: true });
        fs.writeFileSync(f, text);
      }
      spawnSync('git', ['init', '-q', root], { encoding: 'utf8' });
      const r = fitnessDeps(root);
      return `${r.status} ${r.rest}`;
    };
    const BASE_LINE = { 'docs/design/decisions/0001-adopted-from-hatchery.md': '# 0001\n\nHatchery base: 0123456789abcdef0123456789abcdef01234567\n' };
    const projectAbsent = tree('project-absent', BASE_LINE);
    const projectEmpty = tree('project-empty', Object.assign({ '.claude/skills/x/README.md': '# x\n' }, BASE_LINE));
    const baseAbsent = tree('base-absent', {});
    const noMatch = failLine('.claude/skills/x/*.js matches no file', 'deps.paths');
    report('F17', 'a deps.paths pattern whose directory is absent is skipped in a project and fails in the base; one whose directory exists and matches nothing fails in both',
      projectAbsent === 'PASS deps' && projectEmpty === noMatch && baseAbsent === noMatch,
      `project, directory absent: ${JSON.stringify(projectAbsent)}; project, present with no match: ${JSON.stringify(projectEmpty)}; base, directory absent: ${JSON.stringify(baseAbsent)}`);
  }
  for (const [id, label, deps, skip, files, want, extra] of F) {
    if (!selected(id)) continue;
    const x = extra || {};
    const root = path.join(scratch, `fit-${id}`);
    const all = Object.assign({ [FIT_CONFIG]: `${x.bom ? '﻿' : ''}${JSON.stringify({ deps, skip })}` }, files);
    for (const [rel, text] of Object.entries(all)) {
      const f = path.join(root, ...rel.split('/'));
      fs.mkdirSync(path.dirname(f), { recursive: true });
      fs.writeFileSync(f, text);
    }
    const r = fitnessDeps(root);
    const got = `${r.status} ${r.rest}`;
    const missing = (x.logHas || []).filter((s) => !r.log.some((l) => l.includes(s)));
    report(id, label, got === want && missing.length === 0,
      got !== want ? `expected ${JSON.stringify(want)}; got ${JSON.stringify(got)}` : `verbose log lacks ${JSON.stringify(missing)}`);
    if (opt.verbose) for (const l of [`check: ${got}`, ...r.log]) process.stdout.write(`     ${l}\n`);
  }
}

// ---------- the template check (group TP; ADR 0031, 0031-template-edits.md section 2) ----------
// TP1 reads this repository, like F1: in a tree that is Hatchery by the adr skill's test (no
// hatchery remote, no "Hatchery base:" line under docs/design/decisions/) and whose fitness.json
// has the key template, each directory of template.empty tracks its README.md and nothing else, and
// docs/handoff/ tracks nothing (git ls-files, so the index is what is judged). Exempt: an idea file
// a skip entry of the same config names in its idea field (the lift of ADR 0013). A project keeps
// the key it received and skips. A config error fails in the same line and never exits 2. TP2 to
// TP10 run the check on scratch repositories.
const TP_LIFT = 'lift: move it to the base\'s workshop, a skip entry (coordinator, one push, named in the commit message), or, for a base developed in place, remove the template key';
// A project's tree, by the adr skill's test: a hatchery remote or a "Hatchery base:" line. Also read by the
// guards of groups WK and UB (UB17, WK15), which skip on a project's own update skill and fail in the base.
function isProjectTree(root) {
  const remotes = spawnSync('git', ['-C', root, 'remote'], { encoding: 'utf8' });
  let baseLine = false;
  const walk = (d) => {
    let es = [];
    try { es = fs.readdirSync(d, { withFileTypes: true }); } catch (_) { return; }
    for (const e of es) {
      const p = path.join(d, e.name);
      if (e.isDirectory()) walk(p);
      else if (e.isFile() && /^Hatchery base: [0-9a-f]{7,40}/m.test(fs.readFileSync(p, 'utf8'))) baseLine = true;
    }
  };
  walk(path.join(root, 'docs', 'design', 'decisions'));
  return (remotes.stdout || '').split(/\r?\n/).includes('hatchery') || baseLine;
}
function templateCheck(root) {
  const failed = (detail) => ({ status: 'FAIL', rest: `template: ${detail}; from ${FIT_CONFIG} template; ${TP_LIFT}` });
  const g = (...args) => spawnSync('git', ['-C', root, '-c', 'core.quotePath=false', ...args], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
  if (isProjectTree(root)) return { status: 'SKIP', rest: 'template: hatchery remote or base line' };
  let cfg;
  try {
    cfg = JSON.parse(fs.readFileSync(path.join(root, ...FIT_CONFIG.split('/')), 'utf8').replace(/^﻿/, ''));
  } catch (e) { return failed(`config unreadable (${e.code || e.message})`); }
  if (!cfg || typeof cfg !== 'object' || Array.isArray(cfg)) return failed('config malformed (not an object)');
  if (!Object.prototype.hasOwnProperty.call(cfg, 'template')) return { status: 'SKIP', rest: 'template: no template key' };
  const t = cfg.template;
  if (!t || typeof t !== 'object' || Array.isArray(t)) return failed('config malformed (template is not an object)');
  if (!Array.isArray(t.empty) || !t.empty.every((s) => typeof s === 'string' && s !== '')) return failed('config malformed (empty is not a list of strings)');
  const dirs = t.empty.map((d) => d.replace(/\/+$/, ''));
  for (const d of dirs) {
    let isDir = false;
    try { isDir = fs.statSync(path.join(root, ...d.split('/'))).isDirectory(); } catch (_) { /* absent */ }
    if (!isDir) return failed(`config malformed (${d} does not exist)`);
  }
  const exempt = new Set((Array.isArray(cfg.skip) ? cfg.skip : [])
    .map((e) => (e && typeof e === 'object' && typeof e.idea === 'string' ? e.idea : null))
    .filter((p) => p !== null && /^docs\/ideas\/[^/]+$/.test(p)));
  const listed = (d) => {
    const r = g('ls-files', '-z', '--', d);
    if (r.status !== 0) return null;
    return (r.stdout || '').split('\0').filter((p) => p !== '');
  };
  const bad = [];
  for (const d of dirs) {
    const files = listed(d);
    if (files === null) return failed(`git ls-files -- ${d} failed`);
    if (!files.includes(`${d}/README.md`)) bad.push(`${d}/README.md (missing)`);
    for (const p of files) if (p !== `${d}/README.md` && !exempt.has(p)) bad.push(p);
  }
  const handoff = listed('docs/handoff');
  if (handoff === null) return failed('git ls-files -- docs/handoff failed');
  bad.push(...handoff);
  if (bad.length === 0) return { status: 'PASS', rest: 'template' };
  const shown = bad.slice(0, 5).join(', ') + (bad.length > 5 ? ` and ${bad.length - 5} more` : '');
  return failed(`${shown} ${bad.length === 1 ? 'is' : 'are'} development state`);
}

{
  if (selected('TP1')) {
    const r = templateCheck(path.resolve(HOOKS, '..', '..'));
    noteGroup('TP1');
    process.stdout.write(`${r.status} TP1 ${r.rest}\n`);
    if (r.status === 'FAIL') fail++; else if (r.status === 'SKIP') skipped++; else pass++;
  }
  const EMPTY = ['docs/ideas', 'docs/operator', 'docs/findings', 'docs/reference', 'docs/design/proposals', 'docs/design/decisions'];
  const FINDING = 'docs/findings/2026-01-01-x.md';
  const IDEA = 'docs/ideas/2026-01-01-left-pad.md';
  const SKIP = { check: 'deps', reason: 'left-pad until its copy lands', date: '2026-01-01', idea: IDEA };
  const failLine = (detail) => `FAIL template: ${detail}; from ${FIT_CONFIG} template; ${TP_LIFT}`;
  const tg = (dir, ...args) => {
    const r = spawnSync('git', ['-C', dir, '-c', 'user.name=hooks-test', '-c', 'user.email=hooks-test@example.invalid', ...args], { encoding: 'utf8' });
    if (r.status !== 0) { process.stderr.write(`test-hooks: git ${args.join(' ')} failed: ${r.stderr}\n`); process.exit(2); }
  };
  // [id, label, config (null: no fitness.json key template), extra files { rel: text }, remote?, expected line]
  const withKey = (extra) => Object.assign({ deps: { budget: 0, paths: ['.claude/hooks/*.js'] }, skip: [], template: { empty: EMPTY } }, extra || {});
  const TP = [
    ['TP2', 'a scratch tree with one finding fails, the line carries the lift', withKey(), { [FINDING]: '# x\n' }, false,
      failLine(`${FINDING} is development state`)],
    ['TP3', 'the same with a hatchery remote skips', withKey(), { [FINDING]: '# x\n' }, true, 'SKIP template: hatchery remote or base line'],
    ['TP4', 'the same with a base line under docs/design/decisions skips', withKey(),
      { [FINDING]: '# x\n', 'docs/design/decisions/0001-decanted-from-hatchery.md': '# 0001\n\nHatchery base: 0123456789abcdef0123456789abcdef01234567\n' }, false,
      'SKIP template: hatchery remote or base line'],
    ['TP5', 'the same without the template key skips', { deps: { budget: 0, paths: ['.claude/hooks/*.js'] }, skip: [] }, { [FINDING]: '# x\n' }, false,
      'SKIP template: no template key'],
    ['TP6', 'an idea a skip entry names passes', withKey({ skip: [SKIP] }), { [IDEA]: '---\ndate: 2026-01-01\nkind: chore\n---\n# Left-pad\n' }, false,
      'PASS template'],
    ['TP7', 'a file under docs/handoff/ fails', withKey(), { 'docs/handoff/design.md': '# Design\n' }, false,
      failLine('docs/handoff/design.md is development state')],
    ['TP8', 'every directory at its README alone passes', withKey(), {}, false, 'PASS template'],
    ['TP9', 'empty not a list of strings: fails as a config error', withKey({ template: { empty: 'docs/ideas' } }), {}, false,
      failLine('config malformed (empty is not a list of strings)')],
    ['TP10', 'a listed directory that does not exist: fails as a config error', withKey({ template: { empty: [...EMPTY, 'docs/nosuch'] } }), {}, false,
      failLine('config malformed (docs/nosuch does not exist)')],
  ];
  for (const [id, label, cfg, files, remote, want] of TP) {
    if (!selected(id)) continue;
    const root = path.join(scratch, `tp-${id}`);
    const all = Object.assign({ [FIT_CONFIG]: JSON.stringify(cfg) }, ...EMPTY.map((d) => ({ [`${d}/README.md`]: `# ${d}\n` })), files);
    for (const [rel, text] of Object.entries(all)) {
      const f = path.join(root, ...rel.split('/'));
      fs.mkdirSync(path.dirname(f), { recursive: true });
      fs.writeFileSync(f, text);
    }
    tg(root, 'init', '-q');
    tg(root, 'add', '-A');
    if (remote) tg(root, 'remote', 'add', 'hatchery', 'https://example.invalid/hatchery.git');
    const r = templateCheck(root);
    const got = `${r.status} ${r.rest}`;
    report(id, label, got === want, `expected ${JSON.stringify(want)}; got ${JSON.stringify(got)}`);
  }
}

// ---------- the workshop skill's scripts (group WK; ADR 0031, 0031-template-edits.md section 3) ----------
// check.js and post-edit-nested.js run in a scratch workshop: a repository whose first commit
// stands in for the base line, its provenance ADR naming that commit, and an ignored hatchery/
// clone whose post-edit.js is a stub that prints the cwd it was handed.
{
  const WK_IDS = ['WK01', 'WK02', 'WK03', 'WK04', 'WK05', 'WK06', 'WK07', 'WK08', 'WK09', 'WK10', 'WK11'];
  const wkAbsent = absentFile('.claude/skills/workshop/check.js', '.claude/skills/workshop/post-edit-nested.js');
  if (wkAbsent) {
    for (const id of WK_IDS) if (selected(id)) absentCase(id, wkAbsent);
  } else if (WK_IDS.some(selected)) {
    const SKILL = path.join(HOOKS, '..', 'skills', 'workshop');
    const W = path.join(scratch, 'wk-workshop');
    const wg = (dir, ...args) => {
      const r = spawnSync('git', ['-C', dir, '-c', 'user.name=hooks-test', '-c', 'user.email=hooks-test@example.invalid',
        '-c', 'commit.gpgsign=false', '-c', 'core.autocrlf=false', ...args], { encoding: 'utf8' });
      if (r.status !== 0) { process.stderr.write(`test-hooks: git ${args.join(' ')} failed: ${r.stderr}\n`); process.exit(2); }
      return (r.stdout || '').trim();
    };
    const put = (root, files) => {
      for (const [rel, text] of Object.entries(files)) {
        const f = path.join(root, ...rel.split('/'));
        if (text === null) { fs.rmSync(f, { force: true }); continue; }
        fs.mkdirSync(path.dirname(f), { recursive: true });
        fs.writeFileSync(f, text);
      }
    };
    const copy = (rel) => fs.readFileSync(path.join(HOOKS, '..', '..', ...rel.split('/')), 'utf8');
    const COPIED = ['.claude/hooks/ownership.js', '.claude/hooks/ownership.json', '.claude/hooks/policy.js', '.claude/hooks/imports.js',
      '.claude/hooks/queue-list.js', '.claude/skills/workshop/check.js', '.claude/skills/workshop/post-edit-nested.js'];
    fs.mkdirSync(W, { recursive: true });
    wg(W, 'init', '-q');
    put(W, Object.assign({ '.gitignore': '/hatchery/\n', '.claude/x.md': 'base text\n', 'docs/ideas/README.md': '# Ideas\n' },
      ...COPIED.map((rel) => ({ [rel]: copy(rel) }))));
    wg(W, 'add', '-A');
    wg(W, 'commit', '-q', '-m', 'base');
    const B = wg(W, 'rev-parse', 'HEAD');
    const ADR = 'docs/design/decisions/0001-adopted-from-hatchery.md';
    const adr = (rows) => `# 0001. Adopted from Hatchery\n\nHatchery base: ${B}\n\n## Departures\n\n| Path | Reason | Carry-back |\n|---|---|---|\n${rows}\n## Consequences\n\nNone.\n`;
    put(W, { [ADR]: adr('') });
    wg(W, 'add', '-A');
    wg(W, 'commit', '-q', '-m', 'adopt');
    const H = path.join(W, 'hatchery');
    fs.mkdirSync(H, { recursive: true });
    wg(H, 'init', '-q');
    put(H, { '.claude/hooks/post-edit.js': 'let s = ""; process.stdin.on("data", (c) => (s += c)); process.stdin.on("end", () => { const i = JSON.parse(s); process.stdout.write("stub cwd=" + i.cwd + " file=" + i.tool_input.file_path); });\n' });
    const check = () => {
      const r = spawnSync(NODE, [path.join(W, '.claude', 'skills', 'workshop', 'check.js')], { cwd: W, encoding: 'utf8', timeout: 60000 });
      return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
    };
    const nested = (payload, cwd) => {
      const r = spawnSync(NODE, [path.join(SKILL, 'post-edit-nested.js')], { cwd: cwd || W, input: payload, encoding: 'utf8', timeout: 60000 });
      return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
    };
    const pay = (file, cwd) => JSON.stringify({ hook_event_name: 'PostToolUse', tool_name: 'Edit', cwd: cwd || W, tool_input: { file_path: file } });
    const b7 = B.slice(0, 7);
    const ALL_PASS = 'PASS drift\nPASS prefix\nPASS gate\nworkshop-check: 3 lines, 0 FAIL\n';
    if (selected('WK01')) {
      const r = check();
      report('WK01', 'check.js in a clean workshop: drift, prefix and gate pass, exit 0', r.code === 0 && r.out === ALL_PASS, `exit ${r.code}, err ${r.err}`, r.out);
    }
    put(W, { '.claude/x.md': 'edited in the installed copy\n' });
    if (selected('WK02')) {
      const r = check();
      const want = `FAIL drift: .claude/x.md differs from the base line; lift: git checkout ${b7} -- .claude/x.md, or a departure row\nPASS prefix\nPASS gate\nworkshop-check: 3 lines, 1 FAIL\n`;
      report('WK02', 'check.js: an edited installed copy of a base-owned file fails drift with the lift, exit 1', r.code === 1 && r.out === want, `exit ${r.code}, err ${r.err}`, r.out);
    }
    if (selected('WK07')) {
      const r = nested(pay(path.join(W, '.claude', 'x.md')));
      const d = parseDecision(r.out);
      report('WK07', 'post-edit-nested: an edit to the installed copy of a base file names the base\'s file',
        r.code === 0 && !!d && d.context === 'workshop: installed copy; the base\'s file is hatchery/.claude/x.md', `exit ${r.code}`, r.out);
    }
    put(W, { [ADR]: adr('| `.claude/x.md` | the workshop\'s own wording | none: specific to a workshop |\n') });
    if (selected('WK03')) {
      const r = check();
      report('WK03', 'check.js: the same path with a departure row passes drift', r.code === 0 && r.out === ALL_PASS, `exit ${r.code}, err ${r.err}`, r.out);
    }
    if (selected('WK11')) {
      // No row; update.exclude names the directory, which git's :(exclude) pathspec reads as covering it.
      put(W, { [ADR]: adr(''), '.claude/hooks/policy.json': JSON.stringify({ update: { exclude: ['.claude'] } }) });
      const r = check();
      put(W, { [ADR]: adr('| `.claude/x.md` | the workshop\'s own wording | none: specific to a workshop |\n'), '.claude/hooks/policy.json': null });
      report('WK11', 'check.js: an update.exclude naming a directory covers the paths under it', r.code === 0 && r.out === ALL_PASS, `exit ${r.code}, err ${r.err}`, r.out);
    }
    if (selected('WK08')) {
      const a = nested(pay(path.join(W, '.claude', 'x.md')));
      const b = nested(pay(path.join(W, '.claude', 'new.md')));
      const c = nested(pay(path.join(W, 'docs', 'ideas', 'README.md')));
      report('WK08', 'post-edit-nested: a rowed path, a path absent at the base line and a project-owned path print nothing',
        a.code === 0 && a.out === '' && b.code === 0 && b.out === '' && c.code === 0 && c.out === '', `outs ${JSON.stringify([a.out, b.out, c.out])}`);
    }
    put(W, { 'docs/ideas/2026-01-01-x.md': '---\ndate: 2026-01-01\nkind: chore\n---\n# For the base: a defect\n' });
    if (selected('WK04')) {
      const r = check();
      const want = 'PASS drift\nFAIL prefix: 2026-01-01-x.md; lift: retitle it, an idea for the base is an ordinary idea here\nPASS gate\nworkshop-check: 3 lines, 1 FAIL\n';
      report('WK04', 'check.js: an idea titled For the base: fails prefix', r.code === 1 && r.out === want, `exit ${r.code}, err ${r.err}`, r.out);
    }
    put(W, { 'docs/ideas/2026-01-01-x.md': null });
    if (selected('WK06')) {
      const file = path.join(H, '.claude', 'hooks', 'post-edit.js');
      const r = nested(pay(file));
      report('WK06', 'post-edit-nested: an edit under hatchery/ is relayed to the base\'s post-edit.js with cwd set to hatchery/',
        r.code === 0 && r.out === `stub cwd=${H} file=${file}`, `exit ${r.code}, err ${r.err}`, r.out);
    }
    if (selected('WK09')) {
      const r = nested('not json');
      report('WK09', 'post-edit-nested: a payload it cannot parse prints nothing, exit 0', r.code === 0 && r.out === '', `exit ${r.code}`, r.out);
    }
    if (selected('WK10')) {
      const other = path.join(scratch, 'wk-noclone');
      fs.mkdirSync(other, { recursive: true });
      const r = nested(pay(path.join(other, '.claude', 'x.md'), other));
      report('WK10', 'post-edit-nested: no clone at hatchery/ prints nothing, exit 0', r.code === 0 && r.out === '', `exit ${r.code}`, r.out);
    }
    wg(H, 'remote', 'add', 'hatchery', 'https://example.invalid/hatchery.git');
    if (selected('WK05')) {
      const r = check();
      const want = 'PASS drift\nPASS prefix\nFAIL gate: no base checkout at hatchery/\nworkshop-check: 3 lines, 1 FAIL\n';
      report('WK05', 'check.js: a clone at hatchery/ with a hatchery remote fails the gate', r.code === 1 && r.out === want, `exit ${r.code}, err ${r.err}`, r.out);
    }
  }
  // WK12: the three gated skills carry one gate (ADR 0037, item 1; 0037-downstream-contract.md
  // section 1): the first fenced block under "## The gate" is the same bytes in each SKILL.md.
  const wk12Absent = absentFile(skillMd('workshop'), skillMd('pull-from-downstream'), skillMd('push-to-downstream'));
  if (selected('WK12') && wk12Absent) absentCase('WK12', wk12Absent);
  else if (selected('WK12')) {
    const gateOf = (skill) => {
      let text;
      try { text = fs.readFileSync(path.join(HOOKS, '..', 'skills', skill, 'SKILL.md'), 'utf8').replace(/\r\n/g, '\n'); } catch (e) { return null; }
      const m = /^## The gate\n[\s\S]*?^```[^\n]*\n([\s\S]*?)^```/m.exec(text);
      return m && !/^## /m.test(text.slice(m.index + 1, m.index + m[0].length)) ? m[1] : null;
    };
    const gates = ['workshop', 'pull-from-downstream', 'push-to-downstream'].map((s) => [s, gateOf(s)]);
    const ok = gates.every(([, g]) => g !== null && g === gates[0][1]);
    report('WK12', 'the gate of workshop, pull-from-downstream and push-to-downstream is one fenced block, the same bytes in all three',
      ok, `gates ${JSON.stringify(gates)}`);
  }
  // WK13 to WK15: the three skills that read a hatchery-update branch read it through the one reader,
  // update-branch-state.js (ADR 0038), whose order group UB drives: no skill's block judges the
  // branch's state by itself. A text check of the blocks.
  // WK14 reads the handoff skill; WK15 the update skill, whose text a project may keep as its own.
  const blocksOf = (skill) => {
    try {
      const text = fs.readFileSync(path.join(HOOKS, '..', 'skills', skill, 'SKILL.md'), 'utf8').replace(/\r\n/g, '\n');
      return [...text.matchAll(/^ *```[^\n]*\n([\s\S]*?)^ *```/gm)].map((m) => m[1]);
    } catch (e) { return []; }
  };
  const wk13Absent = absentFile(skillMd('push-to-downstream'));
  if (selected('WK13') && wk13Absent) absentCase('WK13', wk13Absent);
  else if (selected('WK13')) {
    const pass = blocksOf('push-to-downstream').find((b) => b.includes('merged; remove:')) || '';
    report('WK13', 'push-to-downstream: the status pass reads hatchery-update through update-branch-state.js and judges no state itself',
      pass.includes('node hatchery/.claude/hooks/update-branch-state.js "$d"') && !pass.includes('merge-base --is-ancestor "$hu"') && !pass.includes('status --porcelain'),
      `block found: ${pass.length > 0}`);
  }
  const wk14Absent = absentFile(skillMd('handoff'));
  if (selected('WK14') && wk14Absent) absentCase('WK14', wk14Absent);
  else if (selected('WK14')) {
    const hand = blocksOf('handoff').find((b) => b.includes('hatchery-update: waiting')) || '';
    report('WK14', 'handoff reads hatchery-update through update-branch-state.js and judges no state itself',
      hand.includes(UPDATE_READER) && !hand.includes('--no-merged'), `handoff block found: ${hand.length > 0}`);
  }
  const wk15Skip = selected('WK15') ? updateSkillSkip() : null;
  if (wk15Skip) skipCase('WK15', wk15Skip);
  else if (selected('WK15')) {
    let upd = '';
    try { upd = fs.readFileSync(path.join(HOOKS, '..', 'skills', 'update-from-hatchery', 'SKILL.md'), 'utf8'); } catch (e) { /* the case fails */ }
    report('WK15', 'update-from-hatchery reads hatchery-update through update-branch-state.js', upd.includes(UPDATE_READER), `update skill read: ${upd.length > 0}`);
  }
}

// ---------- update-branch-state.js: the hatchery-update reader (group UB; ADR 0038) ----------
// One scratch workshop: a base clone at hatchery/ (three commits on main) and one downstream
// checkout per state, each with a bare origin and the base fetched as its hatchery remote, its
// worktree beside it. UB01-UB10 drive the script on each state, including the orders where they
// decide (staged before a dirty worktree; a dirty worktree before a prepared tip and before
// merged; merged before stale); UB11-UB14 its default base, --json, line and usage forms; UB15 runs
// the status pass's block from push-to-downstream/SKILL.md over every checkout and checks each
// printed line, status.tsv row and the count line as written before the reader existed; UB16 runs
// the handoff skill's check in each checkout; UB17 checks where the update skill reads the branch;
// UB18 the checkout-side unread; UB19 the handoff check with no reader (none without the branch,
// waiting with it); UB20 the owner's prune for a worktree whose directory is gone; UB21-UB26 the cut
// point (a commit under the update amended away) and the status pass's unpushed WIP: tip.
{
  const UB_IDS = Array.from({ length: 26 }, (_, i) => `UB${String(i + 1).padStart(2, '0')}`);
  if (UB_IDS.some(selected)) {
    const R = fwd(path.join(scratch, 'ub'));
    const DATE = '2026-01-02T12:00:00+00:00';
    const ENV = Object.assign({}, process.env, { GIT_AUTHOR_DATE: DATE, GIT_COMMITTER_DATE: DATE });
    const ug = (dir, ...args) => {
      const r = spawnSync('git', ['-C', dir, '-c', 'user.name=hooks-test', '-c', 'user.email=hooks-test@example.invalid',
        '-c', 'commit.gpgsign=false', '-c', 'core.autocrlf=false', ...args], { encoding: 'utf8', env: ENV });
      if (r.status !== 0) { process.stderr.write(`test-hooks: git ${args.join(' ')} failed: ${r.stderr}\n`); process.exit(2); }
      return (r.stdout || '').trim();
    };
    const put = (root, files) => {
      for (const [rel, text] of Object.entries(files)) {
        const f = path.join(root, ...rel.split('/'));
        fs.mkdirSync(path.dirname(f), { recursive: true });
        fs.writeFileSync(f, text);
      }
    };
    const SCRIPT_TEXT = fs.readFileSync(path.join(HOOKS, 'update-branch-state.js'), 'utf8');
    const H = `${R}/hatchery`;
    fs.mkdirSync(H, { recursive: true });
    ug(H, 'init', '-q', '-b', 'main');
    const c = [];
    for (let i = 0; i < 3; i++) {
      put(H, { 'base.txt': `base ${i}\n` });
      ug(H, 'add', '-A');
      ug(H, 'commit', '-q', '-m', `base ${i}`);
      c.push(ug(H, 'rev-parse', 'HEAD'));
    }
    put(H, { '.claude/hooks/update-branch-state.js': SCRIPT_TEXT });
    const s7 = (x) => x.slice(0, 7);
    const ADR = 'docs/design/decisions/0001-adopted-from-hatchery.md';
    const adr = (sha) => `# 0001. Adopted from Hatchery\n\nHatchery base: ${sha}\n`;
    const UPD = `Update from Hatchery ${s7(c[1])}..${s7(c[2])}`;
    const P = {};
    // A checkout at base line c[1] with an origin and the base fetched; its branch, if any, from main
    // in a worktree beside it, one commit per [files, subject].
    const mk = (name, commits) => {
      const d = `${R}/${name}`;
      fs.mkdirSync(d, { recursive: true });
      ug(d, 'init', '-q', '-b', 'main');
      put(d, { 'CLAUDE.md': '# P\n\nBranch: main\n', [ADR]: adr(c[1]), '.claude/hooks/ownership.js': '// stub\n',
        '.claude/hooks/update-branch-state.js': SCRIPT_TEXT });
      ug(d, 'add', '-A');
      ug(d, 'commit', '-q', '-m', 'init');
      ug(R, 'clone', '-q', '--bare', d, `${d}.git`);
      ug(d, 'remote', 'add', 'origin', `${d}.git`);
      ug(d, 'fetch', '-q', 'origin');
      ug(d, 'remote', 'add', 'hatchery', H);
      ug(d, 'fetch', '-q', 'hatchery');
      const p = { d, wt: null };
      if (commits) {
        const wt = `${d}-wt`;
        ug(d, 'worktree', 'add', '-q', wt, '-b', 'hatchery-update', 'main');
        for (const [files, subject] of commits) { put(wt, files); ug(wt, 'add', '-A'); ug(wt, 'commit', '-q', '-m', subject); }
        const wl = ug(d, 'worktree', 'list', '--porcelain').split('\n');
        let w = '';
        for (const l of wl) { if (l.startsWith('worktree ')) w = l.slice(9); if (l === 'branch refs/heads/hatchery-update') { p.wt = w; break; } }
      }
      P[name] = p;
      return p;
    };
    const line = (sha) => ({ [ADR]: adr(sha) });
    mk('ub-none', null);
    const staged = mk('ub-staged', []);
    put(staged.wt, line(c[2]));
    ug(staged.wt, 'add', '-A');
    const mf = `${ug(staged.wt, 'rev-parse', '--absolute-git-dir')}/hatchery-update-message.txt`;
    fs.writeFileSync(mf, `${UPD}\n`);
    const STAGED_AT = new Date(2026, 0, 3, 12, 0, 0);
    fs.utimesSync(mf, STAGED_AT, STAGED_AT);
    const dirty = mk('ub-dirty', [[line(c[2]), UPD]]);
    put(dirty.wt, { 'x.txt': 'not committed\n' });
    const failed = mk('ub-failed', [[line(c[2]), UPD]]);
    ug(failed.d, 'merge', '-q', '--ff-only', 'hatchery-update');
    fs.rmSync(failed.wt, { recursive: true, force: true });
    const merged = mk('ub-merged', [[line(c[2]), UPD]]);
    ug(merged.d, 'merge', '-q', '--ff-only', 'hatchery-update');
    mk('ub-prepared', [[line(c[2]), UPD]]);
    mk('ub-stopped', [[{ 'partial.txt': 'half\n' }, `WIP: update from Hatchery ${s7(c[1])}..${s7(c[2])}, stopped at step 4`]]);
    mk('ub-stale', [[line(c[0]), `Update from Hatchery ${s7(c[0])}..${s7(c[0])}`]]);
    mk('ub-ontop', [[line(c[2]), UPD], [{ 'local.txt': 'mine\n' }, 'A tweak of our own']]);
    mk('ub-unread', [[line('d'.repeat(40)), UPD]]);
    // The checkout's own base line moved to a sha the base does not hold, after the branch was cut.
    const unreadCo = mk('ub-unread-co', [[line(c[2]), UPD]]);
    put(unreadCo.d, line('e'.repeat(40)));
    ug(unreadCo.d, 'add', '-A');
    ug(unreadCo.d, 'commit', '-q', '-m', 'a base line of our own');

    const reader = (args, cwd) => {
      const r = spawnSync(NODE, [path.join(HOOKS, 'update-branch-state.js'), ...args], { cwd: cwd || R, encoding: 'utf8', timeout: 60000 });
      return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
    };
    const fields = (name, extra) => {
      const r = reader([P[name].d, ...(extra || ['--base', H]), '--fields']);
      const [state, wt, date, bl, from, step, files] = r.out.split('\n');
      return { code: r.code, err: r.err, raw: r.out, state, wt, date, bl, from, step, files };
    };
    const want = (id, label, name, exp) => {
      if (!selected(id)) return;
      const f = fields(name);
      const bad = Object.entries(exp).filter(([k, v]) => f[k] !== v).map(([k, v]) => `${k} ${JSON.stringify(f[k])} (want ${JSON.stringify(v)})`);
      report(id, `update-branch-state: ${label}`, f.code === 0 && bad.length === 0, `exit ${f.code}, ${bad.join(', ')} ${f.err}`, f.raw);
    };
    want('UB01', 'no branch reads none', 'ub-none', { state: 'none', wt: '', files: '' });
    want('UB02', 'a message file reads staged, before the dirty worktree it leaves; the date is the file\'s',
      'ub-staged', { state: 'staged', wt: staged.wt, date: '2026-01-03' });
    want('UB03', 'an uncommitted file over a prepared tip reads in progress with the file', 'ub-dirty',
      { state: 'in progress', wt: dirty.wt, files: 'x.txt', bl: c[2], from: c[1] });
    want('UB04', 'a worktree git cannot read reads in progress (status failed), before merged', 'ub-failed',
      { state: 'in progress', files: 'status failed' });
    want('UB05', 'a branch merged into the checkout reads merged, not stale', 'ub-merged', { state: 'merged', wt: merged.wt, bl: c[2], from: c[2] });
    want('UB06', 'an Update from Hatchery tip ahead of the checkout\'s base line reads prepared, the tip\'s date and line', 'ub-prepared',
      { state: 'prepared', date: '2026-01-02', bl: c[2], from: c[1], files: '' });
    want('UB07', 'a WIP tip reads stopped with its step', 'ub-stopped', { state: 'stopped', step: '4', date: '2026-01-02' });
    want('UB08', 'an Update from Hatchery tip behind the checkout\'s base line reads stale', 'ub-stale', { state: 'stale', bl: c[0], from: c[1] });
    want('UB09', 'an Update from Hatchery tip whose base line is not a commit of the base reads unread', 'ub-unread', { state: 'unread', bl: 'd'.repeat(40) });
    want('UB10', 'commits by another hand on top read in progress with no file', 'ub-ontop', { state: 'in progress', files: '' });
    if (selected('UB11')) {
      const got = [['ub-merged', 'merged'], ['ub-prepared', 'prepared'], ['ub-stale', 'stale'], ['ub-unread', 'unread']].map(([n, s]) => [n, fields(n, []).state, s]);
      report('UB11', 'update-branch-state: with no --base the checkout\'s own history (the base fetched) reads merged, prepared, stale and unread as with it',
        got.every(([, a, b]) => a === b && a), JSON.stringify(got));
    }
    if (selected('UB12')) {
      const r = reader([P['ub-prepared'].d, '--base', H, '--json']);
      let o = null;
      try { o = JSON.parse(r.out); } catch (e) { o = null; }
      report('UB12', 'update-branch-state --json: one object with the state, worktree, date, tip, lines and no removal for prepared',
        r.code === 0 && !!o && o.state === 'prepared' && o.worktree === P['ub-prepared'].wt && o.date === '2026-01-02' && o.line === c[2] && o.from === c[1]
          && o.tip === ug(P['ub-prepared'].d, 'rev-parse', 'hatchery-update') && o.subject === UPD && o.remove === null && o.files === null,
        `exit ${r.code}, err ${r.err}`, r.out);
    }
    if (selected('UB13')) {
      const p = P['ub-stale'];
      const r = reader([p.d, '--base', H]);
      const top = ug(p.d, 'rev-parse', '--show-toplevel');
      const exp = `hatchery-update: stale; worktree ${p.wt}\nhatchery-update: for the owner: git -C ${top} worktree remove ${p.wt} && git -C ${top} branch -D hatchery-update (its base line ${s7(c[0])} is not ahead of the checkout's ${s7(c[1])})\n`;
      const safe = /^[A-Za-z0-9_./:@%+=,-]+$/.test(top) && /^[A-Za-z0-9_./:@%+=,-]+$/.test(p.wt);
      report('UB13', 'update-branch-state: the line form prints the state, the worktree, and for stale the owner\'s removal with branch -D',
        r.code === 0 && (safe ? r.out === exp : r.out.includes('for the owner:') && r.out.includes('branch -D hatchery-update')), `exit ${r.code}, err ${r.err}`, r.out);
    }
    if (selected('UB14')) {
      const a = reader(['--nosuch']);
      const b = reader([`${R}/not-a-checkout`]);
      const h = reader(['--help']);
      report('UB14', 'update-branch-state: an unknown option or a directory that is no checkout exits 2 with one stderr line; --help exits 0',
        a.code === 2 && /^update-branch-state: unknown option --nosuch/.test(a.err) && b.code === 2 && /is not a git checkout\n$/.test(b.err)
          && h.code === 0 && h.out.startsWith('usage: '), `exits ${a.code} ${b.code} ${h.code}; ${a.err} ${b.err}`);
    }
    // Bash for the skills' blocks: Git Bash on Windows (as group SL finds it), bash elsewhere.
    const bash = process.platform === 'win32'
      ? [process.env.CLAUDE_CODE_GIT_BASH_PATH, 'C:\\Program Files\\Git\\bin\\bash.exe', 'C:\\Program Files (x86)\\Git\\bin\\bash.exe'].find((x) => x && fs.existsSync(x))
      : 'bash';
    const blockOf = (skill, needle) => {
      const text = fs.readFileSync(path.join(HOOKS, '..', 'skills', skill, 'SKILL.md'), 'utf8').replace(/\r\n/g, '\n');
      const b = [...text.matchAll(/^( *)```[^\n]*\n([\s\S]*?)^ *```/gm)].find((m) => m[2].includes(needle));
      return b ? b[2].split('\n').map((l) => l.slice(Math.min(b[1].length, l.length - l.trimStart().length))).join('\n') : '';
    };
    const runBash = (script, cwd) => {
      const r = spawnSync(bash, ['-c', script], { cwd, encoding: 'utf8', timeout: 120000, env: ENV });
      return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
    };
    if (selected('UB15') && absentFile(skillMd('push-to-downstream'))) absentCase('UB15', skillMd('push-to-downstream'));
    else if (selected('UB15')) {
      if (!bash) { skipped++; noteGroup('UB15'); process.stdout.write('SKIP UB15 no bash found\n'); }
      else {
        const SP = `${R}/sp`;
        fs.mkdirSync(SP, { recursive: true });
        const order = ['ub-none', 'ub-staged', 'ub-dirty', 'ub-failed', 'ub-merged', 'ub-prepared', 'ub-stopped', 'ub-stale', 'ub-ontop', 'ub-unread'];
        fs.writeFileSync(`${SP}/downstream-rows.tsv`, order.map((n) => `ok\t../${n}\t${P[n].d}\t${P[n].d}\n`).join(''));
        const block = blockOf('push-to-downstream', 'update-branch-state.js').split('<scratchpad>').join(SP);
        const r = runBash(block, R);
        const q = (s) => spawnSync(bash, ['-c', 'printf %q "$1"', '_', s], { encoding: 'utf8' }).stdout;
        const L = (n) => `push-to-downstream: ${n}:`;
        const T = (n) => ug(P[n].d, 'rev-parse', 'main');
        const exp = [
          `${L('ub-none')} behind ${s7(c[1])}..${s7(c[2])} (1 commits)`,
          `${L('ub-staged')} staged since 2026-01-03`,
          `${L('ub-dirty')} in progress (x.txt)`,
          `${L('ub-failed')} in progress (status failed)`,
          `${L('ub-merged')} merged; remove: git -C ${q(merged.d)} worktree remove ${q(merged.wt)} && git -C ${q(merged.d)} branch -d hatchery-update`,
          `${L('ub-prepared')} prepared since 2026-01-02, at ${s7(c[2])}`,
          `${L('ub-stopped')} stopped at step 4 since 2026-01-02`,
          `${L('ub-stale')} stale`,
          `${L('ub-stale')} remove: git -C ${q(P['ub-stale'].d)} worktree remove ${q(P['ub-stale'].wt)}`,
          `${L('ub-stale')} for the owner: git -C ${q(P['ub-stale'].d)} branch -D hatchery-update (its base line ${s7(c[0])} is not ahead of the checkout's ${s7(c[1])})`,
          `${L('ub-ontop')} in progress (no uncommitted file; commits on top of the update)`,
          `${L('ub-unread')} in progress (no uncommitted file; commits on top of the update)`,
          'push-to-downstream: 0 level, 1 behind, 1 prepared, 6 waiting, 0 not prepared, 0 not read',
        ].join('\n') + '\n';
        let tsv = '';
        try { tsv = fs.readFileSync(`${SP}/push-to-downstream/status.tsv`, 'utf8'); } catch (e) { tsv = '(none)'; }
        const expTsv = `ub-none\t${P['ub-none'].d}\tmain\t${T('ub-none')}\t${P['ub-none'].d}-wt/hatchery-update\t${c[2]}\t${c[1]}\n`
          + `ub-prepared\t${P['ub-prepared'].d}\tmain\t${T('ub-prepared')}\t${P['ub-prepared'].wt}\t${c[2]}\t${c[1]}\n`;
        report('UB15', 'push-to-downstream status pass: every state\'s line, the status.tsv rows and the count line read as before the reader',
          r.code === 0 && r.out === exp && tsv === expTsv,
          `exit ${r.code}, stderr ${r.err.slice(0, 400)}\n     want ${JSON.stringify(exp)}\n     tsv ${JSON.stringify(tsv)}\n     want ${JSON.stringify(expTsv)}`, r.out);
      }
    }
    if (selected('UB16') && absentFile(skillMd('handoff'))) absentCase('UB16', skillMd('handoff'));
    else if (selected('UB16')) {
      if (!bash) { skipped++; noteGroup('UB16'); process.stdout.write('SKIP UB16 no bash found\n'); }
      else {
        const block = blockOf('handoff', 'hatchery-update: waiting');
        const exp = { 'ub-none': 'none', 'ub-staged': 'waiting', 'ub-dirty': 'waiting', 'ub-failed': 'waiting', 'ub-merged': 'none',
          'ub-prepared': 'waiting', 'ub-stopped': 'waiting', 'ub-stale': 'none', 'ub-ontop': 'waiting', 'ub-unread': 'waiting' };
        const got = Object.keys(exp).map((n) => [n, runBash(block, P[n].d).out]);
        const bad = got.filter(([n, out]) => out !== `hatchery-update: ${exp[n]}\n`);
        report('UB16', 'handoff step 1: staged, in progress, prepared, stopped and unread print waiting; none, merged and stale print none',
          block.length > 0 && bad.length === 0, `block found: ${block.length > 0}; wrong: ${JSON.stringify(bad)}`);
      }
    }
    const ub17Skip = selected('UB17') ? updateSkillSkip() : null;
    if (ub17Skip) skipCase('UB17', ub17Skip);
    else if (selected('UB17')) {
      let text = '';
      try { text = fs.readFileSync(path.join(HOOKS, '..', 'skills', 'update-from-hatchery', 'SKILL.md'), 'utf8').replace(/\r\n/g, '\n'); } catch (e) { /* fails */ }
      const at = (needle) => text.indexOf(needle);
      const first = at('git branch --list hatchery-update'), clean = at('`git status --porcelain` is empty'), fetch = at('2. `git remote add hatchery');
      const reread = at('Read `git show <sha>:.claude/skills/update-from-hatchery/SKILL.md`'), run = at('node .claude/hooks/update-branch-state.js');
      const list = at('The incoming list is'), apply = at('3. `the helper --command');
      report('UB17', 'update-from-hatchery: step 1 looks for the branch before the clean-tree check; step 2 runs the reader after the fetch and the re-read, before the apply',
        first >= 0 && clean > first && fetch > clean && reread > fetch && run > reread && list > run && apply > list,
        `offsets: branch ${first}, clean ${clean}, fetch ${fetch}, re-read ${reread}, reader ${run}, list ${list}, apply ${apply}`);
    }
    if (selected('UB18')) {
      const f = fields('ub-unread-co');
      const j = reader([P['ub-unread-co'].d, '--base', H, '--json']);
      let o = null;
      try { o = JSON.parse(j.out); } catch (e) { o = null; }
      report('UB18', 'update-branch-state: an Update from Hatchery tip over a checkout whose own base line is not a commit of the base reads unread (checkout line)',
        f.code === 0 && f.state === 'unread' && f.bl === c[2] && f.from === 'e'.repeat(40) && !!o && o.why === 'checkout line', `exit ${f.code}, ${f.err}`, f.raw + j.out);
    }
    if (selected('UB19') && absentFile(skillMd('handoff'))) absentCase('UB19', skillMd('handoff'));
    else if (selected('UB19')) {
      if (!bash) { skipped++; noteGroup('UB19'); process.stdout.write('SKIP UB19 no bash found\n'); }
      else {
        const d = `${R}/ub-noreader`;
        fs.mkdirSync(d, { recursive: true });
        ug(d, 'init', '-q', '-b', 'main');
        put(d, { 'CLAUDE.md': '# P\n' });
        ug(d, 'add', '-A');
        ug(d, 'commit', '-q', '-m', 'init');
        const block = blockOf('handoff', 'hatchery-update: waiting');
        const a = runBash(block, d);
        ug(d, 'branch', 'hatchery-update');
        const b = runBash(block, d);
        report('UB19', 'handoff step 1 with no reader in the tree: no branch prints none; a branch the reader cannot read prints waiting',
          a.out === 'hatchery-update: none\n' && b.out === 'hatchery-update: waiting\n', `outs ${JSON.stringify([a.out, b.out])}`);
      }
    }
    if (selected('UB20')) {
      const p = P['ub-failed'];
      const r = reader([p.d, '--base', H]);
      const top = ug(p.d, 'rev-parse', '--show-toplevel');
      const exp = `hatchery-update: in progress (status failed); worktree ${p.wt}\nhatchery-update: for the owner: git -C ${top} worktree prune (the worktree ${p.wt} is gone)\n`;
      const safe = /^[A-Za-z0-9_./:@%+=,-]+$/.test(top) && /^[A-Za-z0-9_./:@%+=,-]+$/.test(p.wt);
      report('UB20', 'update-branch-state: a worktree whose directory is gone reads in progress (status failed) and names the owner\'s git worktree prune',
        r.code === 0 && (safe ? r.out === exp : r.out.includes('worktree prune')), `exit ${r.code}, err ${r.err}`, r.out);
    }
    // UB21-UB26, the cut point: a branch cut at a commit the checkout then amended reads stale (why
    // cut point), a second remote's copy of it notwithstanding; an earlier wave's commits under the
    // tip, a cut at origin's tip ahead of the local one, or <Branch>'s own commit seen from a HEAD
    // off it, still read prepared; the status pass prints the stale line's why, and skips an
    // unpushed WIP: tip but not a pushed one.
    if (['UB21', 'UB22', 'UB23', 'UB24', 'UB25', 'UB26'].some(selected)) {
      const wtOf = (d) => {
        let w = '';
        for (const l of ug(d, 'worktree', 'list', '--porcelain').split('\n')) { if (l.startsWith('worktree ')) w = l.slice(9); if (l === 'branch refs/heads/hatchery-update') return w; }
        return null;
      };
      const commit = (dir, files, subject, ...extra) => { put(dir, files); ug(dir, 'add', '-A'); ug(dir, 'commit', '-q', ...extra, '-m', subject); };
      const cut = mk('ub-cut', null);
      commit(cut.d, { 'mine.txt': 'draft\n' }, 'WIP: our own change');
      ug(cut.d, 'worktree', 'add', '-q', `${cut.d}-wt`, '-b', 'hatchery-update', 'main');
      commit(`${cut.d}-wt`, line(c[2]), UPD);
      commit(cut.d, { 'mine.txt': 'reviewed\n' }, 'Our own change, reviewed', '--amend');
      cut.wt = wtOf(cut.d);
      mk('ub-earlier', [[line(c[2]), UPD], [{ 'partial.txt': 'half\n' }, `WIP: update from Hatchery ${s7(c[1])}..${s7(c[2])}, stopped at step 4`],
        [{ 'partial.txt': 'whole\n' }, UPD]]);
      const behind = mk('ub-behind', null);
      const bw = `${behind.d}-wt`;
      ug(behind.d, 'worktree', 'add', '-q', bw, '-b', 'hatchery-update', 'main');
      commit(bw, { 'theirs.txt': 'pushed from another clone\n' }, 'A commit pushed from elsewhere');
      ug(bw, 'push', '-q', 'origin', 'hatchery-update:main');
      ug(behind.d, 'fetch', '-q', 'origin');
      commit(bw, line(c[2]), UPD);
      behind.wt = wtOf(behind.d);
      for (const [name, push] of [['ub-wip', false], ['ub-wip-pushed', true]]) {
        const p = mk(name, null);
        commit(p.d, { 'mine.txt': 'draft\n' }, 'WIP: half a change');
        if (push) ug(p.d, 'push', '-q', 'origin', 'main');
        ug(p.d, 'fetch', '-q', 'origin');
      }
      // UB25: the WIP: commit also on a second remote's tracking ref, then amended; UB26: HEAD a
      // feature branch off origin/main, main's own unpushed commit under the cut.
      const backup = mk('ub-backup', null);
      commit(backup.d, { 'mine.txt': 'draft\n' }, 'WIP: our own change');
      ug(R, 'clone', '-q', '--bare', backup.d, `${backup.d}-backup.git`);
      ug(backup.d, 'remote', 'add', 'backup', `${backup.d}-backup.git`);
      ug(backup.d, 'fetch', '-q', 'backup');
      ug(backup.d, 'worktree', 'add', '-q', `${backup.d}-wt`, '-b', 'hatchery-update', 'main');
      commit(`${backup.d}-wt`, line(c[2]), UPD);
      commit(backup.d, { 'mine.txt': 'reviewed\n' }, 'Our own change, reviewed', '--amend');
      const feature = mk('ub-feature', null);
      commit(feature.d, { 'mine.txt': 'ours\n' }, 'Our own change, not pushed yet');
      ug(feature.d, 'worktree', 'add', '-q', `${feature.d}-wt`, '-b', 'hatchery-update', 'main');
      commit(`${feature.d}-wt`, line(c[2]), UPD);
      ug(feature.d, 'checkout', '-q', '-b', 'feature', 'origin/main');
      if (selected('UB21')) {
        const r = reader([cut.d, '--base', H, '--fields']);
        const j = reader([cut.d, '--base', H, '--json']);
        const t = reader([cut.d, '--base', H]);
        let o = null;
        try { o = JSON.parse(j.out); } catch (e) { o = null; }
        const top = ug(cut.d, 'rev-parse', '--show-toplevel');
        const exp = `hatchery-update: stale; worktree ${cut.wt}\nhatchery-update: for the owner: git -C ${top} worktree remove ${cut.wt} && git -C ${top} branch -D hatchery-update (its cut point is no longer in HEAD)\n`;
        const safe = /^[A-Za-z0-9_./:@%+=,-]+$/.test(top) && /^[A-Za-z0-9_./:@%+=,-]+$/.test(cut.wt);
        const f = r.out.split('\n');
        report('UB21', 'update-branch-state: an Update from Hatchery tip cut at a commit the checkout then amended reads stale, why cut point (--fields line 8, --json, the owner\'s line)',
          r.code === 0 && f[0] === 'stale' && f[3] === c[2] && f[4] === c[1] && f[7] === 'cut point' && !!o && o.state === 'stale' && o.why === 'cut point'
            && t.code === 0 && (safe ? t.out === exp : t.out.includes('(its cut point is no longer in HEAD)')), `exits ${r.code} ${j.code} ${t.code}, ${r.err}`, r.out + j.out + t.out);
      }
      want('UB22', 'earlier waves\' commits (an update\'s, the wave\'s WIP: form) under an Update from Hatchery tip still read prepared', 'ub-earlier',
        { state: 'prepared', bl: c[2], from: c[1] });
      if (selected('UB23')) {
        const f = fields('ub-behind', ['--base', H, '--merged-into', 'main', '--line-at', 'origin/main']);
        report('UB23', 'update-branch-state: a branch cut at origin\'s tip, judged against a local tip behind it, reads prepared: a pushed commit under the update is no rewritten cut point',
          f.code === 0 && f.state === 'prepared' && f.bl === c[2] && f.from === c[1], `exit ${f.code}, state ${f.state}, ${f.err}`, f.raw);
      }
      if (selected('UB24') && absentFile(skillMd('push-to-downstream'))) absentCase('UB24', skillMd('push-to-downstream'));
      else if (selected('UB24')) {
        if (!bash) { skipped++; noteGroup('UB24'); process.stdout.write('SKIP UB24 no bash found\n'); }
        else {
          const SP = `${R}/sp-cut`;
          fs.mkdirSync(SP, { recursive: true });
          const order = ['ub-wip', 'ub-wip-pushed', 'ub-cut', 'ub-behind'];
          fs.writeFileSync(`${SP}/downstream-rows.tsv`, order.map((n) => `ok\t../${n}\t${P[n].d}\t${P[n].d}\n`).join(''));
          const r = runBash(blockOf('push-to-downstream', 'update-branch-state.js').split('<scratchpad>').join(SP), R);
          const q = (s) => spawnSync(bash, ['-c', 'printf %q "$1"', '_', s], { encoding: 'utf8' }).stdout;
          const L = (n) => `push-to-downstream: ${n}:`;
          const exp = [
            `${L('ub-wip')} not prepared: main's tip is an unpushed WIP: commit; its own session`,
            `${L('ub-wip-pushed')} behind ${s7(c[1])}..${s7(c[2])} (1 commits)`,
            `${L('ub-cut')} stale`,
            `${L('ub-cut')} remove: git -C ${q(cut.d)} worktree remove ${q(cut.wt)}`,
            `${L('ub-cut')} for the owner: git -C ${q(cut.d)} branch -D hatchery-update (its cut point is no longer in main)`,
            `${L('ub-behind')} prepared since 2026-01-02, at ${s7(c[2])}`,
            'push-to-downstream: 0 level, 1 behind, 1 prepared, 0 waiting, 1 not prepared, 0 not read',
          ].join('\n') + '\n';
          let tsv = '';
          try { tsv = fs.readFileSync(`${SP}/push-to-downstream/status.tsv`, 'utf8'); } catch (e) { tsv = '(none)'; }
          const T = (n, ref) => ug(P[n].d, 'rev-parse', ref);
          const expTsv = `ub-wip-pushed\t${P['ub-wip-pushed'].d}\tmain\t${T('ub-wip-pushed', 'main')}\t${P['ub-wip-pushed'].d}-wt/hatchery-update\t${c[2]}\t${c[1]}\n`
            + `ub-behind\t${behind.d}\tmain\t${T('ub-behind', 'origin/main')}\t${behind.wt}\t${c[2]}\t${c[1]}\n`;
          report('UB24', 'push-to-downstream status pass: an unpushed WIP: tip is not prepared, a pushed one is behind; a cut-point stale names its why; a cut at origin\'s tip reads prepared',
            r.code === 0 && r.out === exp && tsv === expTsv,
            `exit ${r.code}, stderr ${r.err.slice(0, 400)}\n     want ${JSON.stringify(exp)}\n     tsv ${JSON.stringify(tsv)}\n     want ${JSON.stringify(expTsv)}`, r.out);
        }
      }
      if (selected('UB25')) {
        const f = fields('ub-backup');
        const r = reader([backup.d, '--base', H, '--json']);
        let o = null;
        try { o = JSON.parse(r.out); } catch (e) { o = null; }
        report('UB25', 'update-branch-state: an amended cut point still held by a second remote\'s tracking ref reads stale (cut point): only origin\'s refs count as pushed',
          f.code === 0 && f.state === 'stale' && !!o && o.why === 'cut point', `exit ${f.code}, state ${f.state}, ${f.err}`, f.raw + r.out);
      }
      want('UB26', 'a HEAD on a feature branch off origin/main, <Branch>\'s own unpushed commit under the cut, reads prepared, not stale', 'ub-feature',
        { state: 'prepared', bl: c[2], from: c[1] });
    }
  }
}

// ---------- imports.js: the one @ import parser (group IM; ADR 0016, item 4) ----------
{
  const { parse, resolve } = require('./imports');
  const tokens = (text) => parse(text).map((i) => i.token);
  const IM = [
    ['IM01', 'an @ at line start', '@a.md\n', ['a.md']],
    ['IM02', 'an @ mid-line after whitespace (See @README)', 'See @README for more.\n', ['README']],
    ['IM03', 'an @ in a code span, single or double backtick, is skipped', 'Write `@x.md` or ``a ` @y.md`` here.\n', []],
    ['IM04', 'an @ in a fenced block (``` or ~~~, indented too) is skipped', '```\n@x.md\n```\n~~~~\n@y.md\n~~~~\n  ```sh\n  @z.md\n  ```\n@after.md\n', ['after.md']],
    ['IM05', 'trailing . , ; : ) are stripped', '(see @a.md). @b.md, @c.md; @d.md:\n', ['a.md', 'b.md', 'c.md', 'd.md']],
    ['IM06', 'an @ inside a word (an address) is not an import', 'mail me@example.com or x@y\n', []],
    ['IM07', 'an @ right after a code span is not after whitespace', '`x`@a.md\n', []],
    ['IM10', 'a ``` line whose info string holds a backtick is not a fence', '``` `x`\n@a.md\n', ['a.md']],
    ['IM11', 'a code span crossing a line break is skipped; a blank line ends it', 'Write `foo\n@bar.md` here.\n\n@baz.md\n', ['baz.md']],
  ];
  for (const [id, label, text, want] of IM) {
    if (!selected(id)) continue;
    const got = tokens(text);
    report(id, `parse: ${label}`, JSON.stringify(got) === JSON.stringify(want), `expected ${JSON.stringify(want)}, got ${JSON.stringify(got)}`);
  }
  const root = path.join(scratch, 'imports');
  const put = (rel, text) => { const f = path.join(root, ...rel.split('/')); fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, text); };
  put('docs/HANDOFF.md', '# H\n@handoff/x.md\n');
  put('docs/handoff/x.md', '# X\n@../HANDOFF.md\n');
  for (let k = 0; k <= 5; k++) put(`chain/c${k}.md`, `# c${k}\n@c${k + 1}.md\n`);
  if (selected('IM08')) {
    const r = resolve(root, 'docs/HANDOFF.md');
    const want = [{ file: 'docs/HANDOFF.md', line: 2, token: 'handoff/x.md', target: 'docs/handoff/x.md', outside: false, exists: true, isDir: false, hop: 1 },
      { file: 'docs/handoff/x.md', line: 2, token: '../HANDOFF.md', target: 'docs/HANDOFF.md', outside: false, exists: true, isDir: false, hop: 2 }];
    report('IM08', 'resolve: each import from its own file; a cycle is read once', JSON.stringify(r) === JSON.stringify(want), `got ${JSON.stringify(r)}`);
  }
  if (selected('IM09')) {
    const r = resolve(root, 'chain/c0.md').map((i) => `${i.hop}:${i.target}`);
    const want = ['1:chain/c1.md', '2:chain/c2.md', '3:chain/c3.md', '4:chain/c4.md'];
    report('IM09', 'resolve: four hops; the imports of a hop-4 file are not followed', JSON.stringify(r) === JSON.stringify(want), `got ${JSON.stringify(r)}`);
  }
  if (selected('IM12')) {
    put('dirs/a.md', '@../chain\n');
    const r = resolve(root, 'dirs/a.md');
    report('IM12', 'resolve: a directory target is not a file (exists false, isDir true) and is not followed',
      r.length === 1 && r[0].target === 'chain' && r[0].exists === false && r[0].isDir === true, `got ${JSON.stringify(r)}`);
  }
  if (selected('IM13')) {
    put('out/a.md', '@~/.claude/mine.md @/etc/hosts @C:/x.md @../../up.md\n');
    const r = resolve(root, 'out/a.md').map((i) => [i.target, i.outside, i.exists]);
    const want = [['~/.claude/mine.md', true, null], ['/etc/hosts', true, null], ['C:/x.md', true, null], ['../up.md', true, null]];
    report('IM13', 'resolve: targets outside the root are marked outside, never stat\'ed (exists null) or followed', JSON.stringify(r) === JSON.stringify(want), `got ${JSON.stringify(r)}`);
  }
  if (selected('IM14')) {
    // outside.md sits beside the root: a backslash is a separator on every host, so the token climbs to it.
    fs.writeFileSync(path.join(path.dirname(root), 'outside.md'), '# outside\n@beyond.md\n');
    put('bs.md', String.raw`@.claude\..\..\outside.md` + '\n');
    const r = resolve(root, 'bs.md').map((i) => [i.target, i.outside, i.exists]);
    const want = [['../outside.md', true, null]];
    report('IM14', 'resolve: a backslash is a separator on every host; a token that climbs with it is outside, never stat\'ed or followed', JSON.stringify(r) === JSON.stringify(want), `got ${JSON.stringify(r)}`);
  }
  if (selected('IM15')) {
    put('dev/a.md', '@a:b.md @x/C:y.md @nullable.md @con-notes.md\n');
    const r = resolve(root, 'dev/a.md').map((i) => [i.target, i.outside, i.exists]);
    const want = [['dev/a:b.md', true, null], ['dev/x/C:y.md', true, null], ['dev/nullable.md', false, false], ['dev/con-notes.md', false, false]];
    report('IM15', 'resolve: a target with a colon in any segment is outside on every host; a name only starting with a device name is in the tree', JSON.stringify(r) === JSON.stringify(want), `got ${JSON.stringify(r)}`);
  }
  if (process.platform === 'win32') {
    if (selected('IM16')) {
      put('win/a.md', '@nul.md @x/AUX.Txt @conin$.md @COM¹.txt\n');
      const r = resolve(root, 'win/a.md').map((i) => [i.target, i.outside, i.exists]);
      const want = [['win/nul.md', true, null], ['win/x/AUX.Txt', true, null], ['win/conin$.md', true, null], ['win/COM¹.txt', true, null]];
      report('IM16', 'resolve: on Windows a device-name segment (any extension or case) is outside, never stat\'ed', JSON.stringify(r) === JSON.stringify(want), `got ${JSON.stringify(r)}`);
    }
    if (selected('IM17')) skipCase('IM17', 'a device name is an ordinary file off Windows only');
  } else {
    if (selected('IM16')) skipCase('IM16', 'a device name is outside on Windows only');
    if (selected('IM17')) {
      put('posix/nul.md', '# nul\n');
      put('posix/a.md', '@nul.md @AUX.Txt\n');
      const r = resolve(root, 'posix/a.md').map((i) => [i.target, i.outside, i.exists]);
      const want = [['posix/nul.md', false, true], ['posix/AUX.Txt', false, false]];
      report('IM17', 'resolve: off Windows a device-like name is an ordinary file in the tree', JSON.stringify(r) === JSON.stringify(want), `got ${JSON.stringify(r)}`);
    }
  }
  if (selected('IM18')) {
    put('in/sub/x.md', '# x\n@y.md\n');
    put('in/sub/y.md', '# y\n');
    put('in/a.md', String.raw`@sub\x.md @sub\gone.md` + '\n');
    const r = resolve(root, 'in/a.md').map((i) => [i.target, i.outside, i.exists, i.hop]);
    const want = [['in/sub/x.md', false, true, 1], ['in/sub/gone.md', false, false, 1], ['in/sub/y.md', false, true, 2]];
    report('IM18', 'resolve: a backslash import inside the tree is the forward-slash target, stat\'ed and followed', JSON.stringify(r) === JSON.stringify(want), `got ${JSON.stringify(r)}`);
  }
}

// ---------- policy.js --claude-check and post-edit on the agreement files (group CL; ADR 0016) ----------
// Each case is its own scratch root; [id, label, files { rel: text }, policy, expected exit, expected stdout].
{
  const AG = (s) => `## ${s}\n\nRule text.\n`;
  const FIX = 'FAIL CLAUDE.md: section';
  const CL = [
    ['CL01', 'today\'s shape: CLAUDE.md importing only @docs/HANDOFF.md, no .claude/agreement/', { 'CLAUDE.md': '# T\n\n@docs/HANDOFF.md\n', 'docs/HANDOFF.md': '# H\n' },
      POLICIES.hatchery, 0, 'claude-check: 2 files, 0 FAIL\n'],
    ['CL02', 'a section neither imported nor replaced', { 'CLAUDE.md': '# T\n@.claude/agreement/a.md\n', '.claude/agreement/a.md': AG('a'), '.claude/agreement/b.md': AG('b') },
      POLICIES.hatchery, 1, `${FIX} b neither imported nor replaced\nclaude-check: 2 files, 1 FAIL\n`],
    ['CL03', 'a section imported and replaced', { 'CLAUDE.md': '# T\n@.claude/agreement/a.md\n@.claude/project/a.md\n', '.claude/agreement/a.md': AG('a'), '.claude/project/a.md': 'Replaces `.claude/agreement/a.md`.\n' },
      POLICIES.hatchery, 1, `${FIX} a imported twice\nclaude-check: 3 files, 1 FAIL\n`],
    ['CL04', 'a replacement that itself imports the section it replaces (any hop counts)', { 'CLAUDE.md': '# T\n@.claude/project/a.md\n', '.claude/agreement/a.md': AG('a'), '.claude/project/a.md': 'Replaces it.\n@../agreement/a.md\n' },
      POLICIES.hatchery, 1, `${FIX} a imported twice\nclaude-check: 3 files, 1 FAIL\n`],
    ['CL05', 'a replacement file with no agreement section', { 'CLAUDE.md': '# T\n@.claude/agreement/a.md\n', '.claude/agreement/a.md': AG('a'), '.claude/project/z.md': 'Replaces nothing.\n' },
      POLICIES.hatchery, 1, 'FAIL .claude/project/z.md replaces no agreement section\nclaude-check: 2 files, 1 FAIL\n'],
    ['CL06', '41-line CLAUDE.md warns, exit 0 (ADR 0030)', { 'CLAUDE.md': lines(41) }, POLICIES.hatchery, 0,
      'WARN CLAUDE.md: 41 lines; guideline 40. Move a rule to the agreement or project file it belongs in, a fact to docs/reference/; silence: edit.capExempt naming CLAUDE.md\nclaude-check: 1 files, 0 FAIL\n'],
    ['CL07', 'the same, edit.capExempt naming CLAUDE.md silences it', { 'CLAUDE.md': lines(41) },
      scratchPolicy('cl-lift', { edit: { capExempt: ['CLAUDE.md'] } }), 0, 'claude-check: 1 files, 0 FAIL\n'],
    ['CL08', 'the same, a pattern matching CLAUDE.md does not silence it', { 'CLAUDE.md': lines(41) },
      scratchPolicy('cl-glob', { edit: { capExempt: ['*'] } }), 0,
      'WARN CLAUDE.md: 41 lines; guideline 40. Move a rule to the agreement or project file it belongs in, a fact to docs/reference/; silence: edit.capExempt naming CLAUDE.md\nclaude-check: 1 files, 0 FAIL\n'],
    ['CL09', 'loads 191 lines; the handoff chain does not count', {
      'CLAUDE.md': `@docs/HANDOFF.md\n@.claude/agreement/a.md\n${lines(8)}`, '.claude/agreement/a.md': lines(181), 'docs/HANDOFF.md': `@handoff/s.md\n${lines(39)}`, 'docs/handoff/s.md': lines(40) },
      POLICIES.hatchery, 0, 'WARN CLAUDE.md: loads 191 lines; guideline 190. Move a procedure to a skill, a mechanism to docs/reference/, one pointer each; silence: edit.capExempt naming CLAUDE.md\nclaude-check: 4 files, 0 FAIL\n'],
    ['CL10', 'loads 190 lines is silent', { 'CLAUDE.md': `@.claude/agreement/a.md\n${lines(9)}`, '.claude/agreement/a.md': lines(180) },
      POLICIES.hatchery, 0, 'claude-check: 2 files, 0 FAIL\n'],
    ['CL11', 'unresolved imports: mid-line in CLAUDE.md, at hop 2, and in a stream the map does not import', {
      'CLAUDE.md': '# T\nSee @docs/GONE.md.\n@docs/HANDOFF.md\n', 'docs/HANDOFF.md': '# H\n@handoff/a.md\n', 'docs/handoff/a.md': '@missing.md\n', 'docs/handoff/b.md': '@../nope.md\n' },
      POLICIES.hatchery, 1, 'FAIL CLAUDE.md: @docs/GONE.md resolves to docs/GONE.md, which does not exist\n' +
        'FAIL docs/handoff/a.md: @missing.md resolves to docs/handoff/missing.md, which does not exist\n' +
        'FAIL docs/handoff/b.md: @../nope.md resolves to docs/nope.md, which does not exist\nclaude-check: 4 files, 3 FAIL\n'],
    ['CL15', 'imports outside the root: one info line, not counted toward 190, no FAIL', {
      'CLAUDE.md': `@~/.claude/mine.md\nSee @../other/x.md.\n@.claude/agreement/a.md\n`, '.claude/agreement/a.md': lines(187) },
      POLICIES.hatchery, 0, 'info: 2 imports outside the repository, not counted: ~/.claude/mine.md, ../other/x.md\nclaude-check: 2 files, 0 FAIL\n'],
    ['CL16', 'a directory target is a FAIL (it loads nothing)', { 'CLAUDE.md': '# T\n@docs\n', 'docs/x.md': 'x\n' },
      POLICIES.hatchery, 1, 'FAIL CLAUDE.md: @docs resolves to docs, which is a directory\nclaude-check: 1 files, 1 FAIL\n'],
    ['CL22', 'backslash imports in the tree count as forward-slash ones: the section is imported, its lines count toward 190, a missing one FAILs', {
      'CLAUDE.md': String.raw`@.claude\agreement\a.md` + '\n' + String.raw`See @docs\GONE.md.` + '\n', '.claude/agreement/a.md': lines(189) },
      POLICIES.hatchery, 1, 'FAIL CLAUDE.md: @docs\\GONE.md resolves to docs/GONE.md, which does not exist\n' +
        'WARN CLAUDE.md: loads 191 lines; guideline 190. Move a procedure to a skill, a mechanism to docs/reference/, one pointer each; silence: edit.capExempt naming CLAUDE.md\nclaude-check: 2 files, 1 FAIL\n'],
    // ADR 0030 item 7: structure still fails, a size only warns; the last line counts FAIL lines only.
    ['CL20', 'an unimported section and a 41-line CLAUDE.md: one FAIL, one WARN', { 'CLAUDE.md': `@.claude/agreement/a.md\n${lines(40)}`, '.claude/agreement/a.md': AG('a'), '.claude/agreement/b.md': AG('b') },
      POLICIES.hatchery, 1, `${FIX} b neither imported nor replaced\nWARN CLAUDE.md: 41 lines; guideline 40. Move a rule to the agreement or project file it belongs in, a fact to docs/reference/; silence: edit.capExempt naming CLAUDE.md\nclaude-check: 2 files, 1 FAIL\n`],
    ['CL21', 'the handoff files over 120 lines together warn, exit 0', {
      'CLAUDE.md': '# T\n@docs/HANDOFF.md\n', 'docs/HANDOFF.md': `@handoff/a.md\n@handoff/b.md\n${lines(39)}`, 'docs/handoff/a.md': lines(40), 'docs/handoff/b.md': lines(40) },
      POLICIES.hatchery, 0, 'WARN handoff total: 121 lines; guideline 120. Close a stream or trim, or move to the generated map (.claude/skills/handoff/split.md, Migrate).\nclaude-check: 4 files, 0 FAIL\n'],
    // ADR 0030 items 4, 6 and 7: what the map loads, its stale lines, and no total for a marker map.
    ['CL17', 'an @ map loading 6,001 bytes with its stream warns the migration, 0 FAIL', {
      'CLAUDE.md': '# T\n@docs/HANDOFF.md\n', 'docs/HANDOFF.md': '# H\n@handoff/a.md\n', 'docs/handoff/a.md': sized(6001 - Buffer.byteLength('# H\n@handoff/a.md\n'), '# A\n') },
      POLICIES.hatchery, 0, 'WARN docs/HANDOFF.md: loads 6001 bytes with the 1 files it imports; guideline 6000. Replace @handoff/ lines by the generated block (.claude/skills/handoff/split.md, Migrate).\nclaude-check: 3 files, 0 FAIL\n'],
    ['CL17b', 'a single-file map of 6,000 bytes is silent at push (the hook spoke from 4,800)', {
      'CLAUDE.md': '# T\n@docs/HANDOFF.md\n', 'docs/HANDOFF.md': sized(6000, '# H\n') },
      POLICIES.hatchery, 0, 'claude-check: 2 files, 0 FAIL\n'],
    ['CL17c', 'a single-file map of 6,001 bytes warns the trim', {
      'CLAUDE.md': '# T\n@docs/HANDOFF.md\n', 'docs/HANDOFF.md': sized(6001, '# H\n') },
      POLICIES.hatchery, 0, 'WARN docs/HANDOFF.md: loads 6001 bytes; guideline 6000. Close finished streams, shorten Summary: clauses, or trim the single file (.claude/skills/handoff/size.md).\nclaude-check: 2 files, 0 FAIL\n'],
    ['CL18', 'a stale map line and a malformed summary are WARN lines, 0 FAIL, exit 0', {
      'CLAUDE.md': '# T\n@docs/HANDOFF.md\n', 'docs/HANDOFF.md': genMap('- `docs/handoff/a.md`: active; old words', '- `docs/handoff/b.md`: ?'),
      'docs/handoff/a.md': streamOf('active; a'), 'docs/handoff/b.md': streamOf('paused; b') },
      POLICIES.hatchery, 0, 'WARN docs/HANDOFF.md: the line for docs/handoff/a.md is not what the stream generates; run: node .claude/hooks/handoff-map.js\n' +
        'WARN docs/handoff/b.md: Summary state "paused" is not one of active, waiting on owner, blocked, idle; the map shows ?\nclaude-check: 4 files, 0 FAIL\n'],
    ['CL19', 'a marker map whose streams total over 120 lines prints no total', Object.assign({
      'CLAUDE.md': '# T\n@docs/HANDOFF.md\n', 'docs/HANDOFF.md': genMap('- `docs/handoff/a.md`: active; a', '- `docs/handoff/b.md`: active; b', '- `docs/handoff/c.md`: active; c') },
      ...['a', 'b', 'c'].map((s) => ({ [`docs/handoff/${s}.md`]: streamOf(`active; ${s}`, lines(32)) }))),
      POLICIES.hatchery, 0, 'claude-check: 5 files, 0 FAIL\n'],
    ['CL12', 'a malformed policy fails loudly', { 'CLAUDE.md': '# T\n' }, scratchPolicy('cl-bad', '{ nope'), 1,
      (out) => /^FAIL policy: .+\nclaude-check: 0 files, 1 FAIL\n$/.test(out) || 'expected one "FAIL policy: ..." line and the sentinel'],
  ];
  for (const [id, label, files, policy, code, expect] of CL) {
    if (!selected(id)) continue;
    const root = path.join(scratch, `cl-${id}`);
    for (const [rel, text] of Object.entries(files)) {
      const f = path.join(root, ...rel.split('/'));
      fs.mkdirSync(path.dirname(f), { recursive: true });
      fs.writeFileSync(f, text);
    }
    const r = spawnSync(NODE, [path.join(HOOKS, 'policy.js'), '--claude-check'], { cwd: root, encoding: 'utf8', timeout: 30000, env: envWith({ HOOK_POLICY_FILE: policy }) });
    const out = r.stdout || '';
    let ok = r.status === code;
    let detail = `exit ${r.status}, expected ${code}; stderr: ${(r.stderr || '').trim()}`;
    if (ok) {
      const v = typeof expect === 'function' ? expect(out) : out === expect || `expected stdout ${JSON.stringify(expect)}`;
      ok = v === true;
      if (!ok) detail = v;
    }
    report(id, `--claude-check: ${label} -> exit ${code}`, ok, detail, out);
  }
  // post-edit prints the same FAIL lines on an edit to an agreement or replacement file.
  for (const [id, label, edited, want] of [
    ['CL13', 'post-edit on .claude/agreement/b.md prints the FAIL line', '.claude/agreement/b.md', `${FIX} b neither imported nor replaced`],
    ['CL14', 'post-edit on .claude/project/z.md prints the FAIL line', '.claude/project/z.md', 'FAIL .claude/project/z.md replaces no agreement section']]) {
    if (!selected(id)) continue;
    const root = path.join(scratch, `cl-${id}`);
    for (const [rel, text] of Object.entries({ 'CLAUDE.md': '# T\n@.claude/agreement/a.md\n', '.claude/agreement/a.md': AG('a'), [edited]: 'x\n' })) {
      const f = path.join(root, ...rel.split('/'));
      fs.mkdirSync(path.dirname(f), { recursive: true });
      fs.writeFileSync(f, text);
    }
    const stdin = JSON.stringify({ hook_event_name: 'PostToolUse', tool_name: 'Write', cwd: root, tool_input: { file_path: path.join(root, ...edited.split('/')) } });
    const r = run('post-edit', stdin, envWith({ HOOK_POLICY_FILE: POLICIES.hatchery }));
    const d = parseDecision(r.stdout);
    report(id, label, r.code === 0 && !!d && d.context === want, `expected additionalContext ${JSON.stringify(want)}`, r.stdout);
  }
}

// ---------- ownership.js, the update helper (group O) and the agreement checks (group A; ADR 0016, ADR 0030) ----------
// Lines follow the ADR 0013 contract for O1 and A1, which read this repository (like F1); O2 to O7
// run on scratch repositories whose commits stand in for base commits. The helper reads the map at
// --ref through git and the policy through the scratch tree's own copy of policy.js. O15 and on
// run --fold (ADR 0040, item 2) after a conflicted apply of the helper's own command line.
{
  const ROOT = path.resolve(HOOKS, '..', '..');
  const contract = (id, status, rest) => {
    noteGroup(id);
    process.stdout.write(`${status} ${id} ${rest}\n`);
    if (status === 'FAIL') fail++; else if (status === 'SKIP') skipped++; else pass++;
  };
  const remotes = spawnSync('git', ['-C', ROOT, 'remote'], { encoding: 'utf8' });
  const hasHatcheryRemote = (remotes.stdout || '').split(/\r?\n/).includes('hatchery');
  const helper = (cwd, args, policy) => {
    const r = spawnSync(NODE, [path.join(HOOKS, 'ownership.js'), ...args],
      { cwd, encoding: 'utf8', timeout: 60000, env: envWith({ HOOK_POLICY_FILE: policy || POLICIES.hatchery }) });
    return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
  };
  if (selected('O1')) {
    if (hasHatcheryRemote) contract('O1', 'SKIP', 'ownership: a hatchery remote exists; --check classifies Hatchery\'s own tree');
    else {
      const r = helper(ROOT, ['--check'], path.join(HOOKS, 'policy.json'));
      if (r.code === 0 && r.out === '') contract('O1', 'PASS', 'ownership');
      else contract('O1', 'FAIL', `ownership: ${r.out.trim().split(/\r?\n/).join(', ') || r.err.trim()} matches no list in .claude/hooks/ownership.json; lift: classify it`);
    }
  }
  if (selected('A1')) {
    if (hasHatcheryRemote) contract('A1', 'SKIP', 'agreement: a hatchery remote exists; the guideline is Hatchery\'s');
    else {
      const files = [];
      const walk = (d) => { let es = []; try { es = fs.readdirSync(d, { withFileTypes: true }); } catch (_) { return; } for (const e of es) { const p = path.join(d, e.name); if (e.isDirectory()) walk(p); else if (e.isFile()) files.push(p); } };
      walk(path.join(ROOT, '.claude', 'agreement'));
      const n = files.reduce((t, f) => t + (fs.readFileSync(f, 'utf8').match(/\n/g) || []).length, 0);
      if (n <= 150) contract('A1', 'PASS', 'agreement'); else contract('A1', 'WARN', `agreement: ${n} lines; guideline 150. Move a mechanism to docs/hatchery/reference/ or a procedure to a skill`);
    }
  }
  // A2 (ADR 0030 item 11): the per-meter HOLD and STOP rows live in hold.md; the loaded gating rule
  // and the default deny both point there, so the wait of ADR 0022 does not hang on one pointer.
  if (selected('A2')) {
    if (hasHatcheryRemote) contract('A2', 'SKIP', 'hold: a hatchery remote exists; the check is Hatchery\'s');
    else {
      const HOLD_FILE = '.claude/skills/handoff/hold.md';
      let gating = '';
      try { gating = fs.readFileSync(path.join(ROOT, '.claude', 'agreement', 'usage-gating.md'), 'utf8'); } catch (_) { /* reported below */ }
      const missing = [];
      if (!gating.includes(HOLD_FILE)) missing.push(`.claude/agreement/usage-gating.md does not name ${HOLD_FILE}`);
      if (!fs.existsSync(path.join(ROOT, ...HOLD_FILE.split('/')))) missing.push(`${HOLD_FILE} does not exist`);
      if (!require('./policy').DEFAULTS.usage.holdAdvice.includes(HOLD_FILE)) missing.push(`the default usage.holdAdvice does not name ${HOLD_FILE}`);
      if (missing.length === 0) contract('A2', 'PASS', 'hold');
      else contract('A2', 'FAIL', `hold: ${missing.join('; ')}; lift: ADR 0030 item 11`);
    }
  }
  // A3 (ADR 0030 item 10): a file in .claude/rules/ without paths: loads in every session, so every
  // .claude/rules/*.md opens with frontmatter holding a paths: key.
  if (selected('A3')) {
    if (hasHatcheryRemote) contract('A3', 'SKIP', 'rules: a hatchery remote exists; the check is Hatchery\'s');
    else {
      const dir = path.join(ROOT, '.claude', 'rules');
      let names = [];
      try { names = fs.readdirSync(dir).filter((n) => n.endsWith('.md')).sort(); } catch (_) { /* no rules directory: nothing loads */ }
      const bad = names.filter((n) => {
        const m = /^---\r?\n([\s\S]*?)\r?\n---\r?\n/.exec(fs.readFileSync(path.join(dir, n), 'utf8'));
        return !m || !/^paths:/m.test(m[1]);
      });
      if (bad.length === 0) contract('A3', 'PASS', 'rules');
      else contract('A3', 'FAIL', `rules: ${bad.map((n) => '.claude/rules/' + n).join(', ')} has no paths: frontmatter and loads in every session; lift: add paths:, or move it to docs/hatchery/reference/`);
    }
  }

  // Scratch repositories. og runs git there and returns stdout; a failure stops the harness (exit 2).
  const og = (dir, ...args) => {
    const r = spawnSync('git', ['-C', dir, '-c', 'user.name=hooks-test', '-c', 'user.email=hooks-test@example.invalid',
      '-c', 'commit.gpgsign=false', ...args], { encoding: 'utf8' });
    if (r.status !== 0) { process.stderr.write(`test-hooks: git ${args.join(' ')} failed: ${r.stderr}\n`); process.exit(2); }
    return (r.stdout || '').trim();
  };
  const O_MAP = {
    baseOwned: ['.claude', 'LICENSE', 'LICENSES', 'docs/hatchery'],
    baseExcluded: ['.claude/hooks/policy.json', '.claude/settings.local.json'],
    mixed: ['.claude/settings.json', '.claude/hooks/fitness.json'],
    projectOwned: ['CLAUDE.md', 'README.md', '.claude/project', 'docs/README.md', 'docs/HANDOFF.md', 'docs/design'],
  };
  const HOOK_FILES = { '.claude/hooks/policy.js': fs.readFileSync(path.join(HOOKS, 'policy.js'), 'utf8'),
    '.claude/hooks/imports.js': fs.readFileSync(path.join(HOOKS, 'imports.js'), 'utf8') };
  const putIn = (dir, files) => {
    for (const [rel, text] of Object.entries(files)) {
      const f = path.join(dir, ...rel.split('/'));
      if (text === null) { fs.rmSync(f, { force: true }); continue; }
      fs.mkdirSync(path.dirname(f), { recursive: true });
      fs.writeFileSync(f, text);
    }
  };
  const commit = (dir, files, msg) => { putIn(dir, files); og(dir, 'add', '-A'); og(dir, 'commit', '-q', '--allow-empty', '-m', msg); return og(dir, 'rev-parse', 'HEAD'); };
  const newRepo = (name, map) => {
    const dir = path.join(scratch, `own-${name}`);
    fs.mkdirSync(dir, { recursive: true });
    og(dir, 'init', '-q');
    og(dir, 'config', 'core.autocrlf', 'false');
    og(dir, 'checkout', '-q', '-b', 'main');
    const base = commit(dir, Object.assign({ '.claude/hooks/ownership.json': typeof map === 'string' ? map : JSON.stringify(map || O_MAP) }, HOOK_FILES), 'base 0');
    return { dir, base };
  };
  const bash = (dir, line) => spawnSync('bash', ['-c', line], { cwd: dir, encoding: 'utf8', timeout: 60000 });
  const unmerged = (dir) => og(dir, 'status', '--porcelain').split('\n').filter((l) => /^(U.|.U|AA|DD) /.test(l));
  const lineRe = /^git diff -M --binary ([0-9a-f]{40}) ([0-9a-f]{40}) -- (.*) \| git apply --3way\n$/;
  const BASH_LINE = 'ownership: run the printed line(s) in the Bash tool, not PowerShell (PowerShell re-encodes the patch in the pipe)\n';
  // A base commit with one change in the set, and HEAD (branch proj) at its parent, so FROM..sha
  // is not empty. Returns { dir, base, next }.
  const changedRepo = (name, files) => {
    const { dir, base } = newRepo(name);
    const next = commit(dir, files || { '.claude/x.md': 'x\n' }, 'base 1');
    og(dir, 'checkout', '-q', '-b', 'proj', base);
    return { dir, base, next };
  };
  // The printed command's diff, with --name-only and without the apply: the paths it would carry.
  const carried = (dir, line) => {
    const r = bash(dir, line.trim().replace('git diff -M --binary', 'git diff --name-only -M').replace(/ \| git apply --3way$/, ''));
    return r.status === 0 ? r.stdout.split('\n').filter((l) => l !== '') : [`(exit ${r.status}: ${r.stderr.trim()})`];
  };

  // O2: shell-inert. Outside single quotes no * ? [ $ or backtick; every word after -- up to | is
  // single-quoted; every quoted word holding a wildcard is pathspec magic (starts with ":(").
  let o2 = null;
  if (selected('O2') || selected('O9') || selected('O10')) {
    const { dir, base, next } = changedRepo('O2');
    const r = helper(dir, ['--command', '--ref', next, '--exclude', 'LICENSES'], scratchPolicy('o2', { update: { exclude: ['docs/legacy/*'] } }));
    o2 = r;
    const problems = [];
    const m = lineRe.exec(r.out);
    if (r.code !== 0 || !m) problems.push(`exit ${r.code}, not one command line; stderr ${r.err.trim()}`);
    else {
      const words = [];
      let unquoted = '';
      for (const w of m[3].match(/'(?:[^']|'\\'')*'|\S+/g)) {
        if (!w.startsWith('\'')) { unquoted += w; problems.push(`unquoted pathspec ${w}`); continue; }
        words.push(w.slice(1, -1));
      }
      const outside = r.out.replace(/'[^']*'/g, '');
      if (/[*?[$`]/.test(outside + unquoted)) problems.push('a shell-active character outside single quotes');
      for (const w of words) if (/[*?[]/.test(w) && !w.startsWith(':(')) problems.push(`wildcard pathspec without magic: ${w}`);
      for (const want of [':(exclude)docs/legacy/*', ':(exclude)LICENSES', ':(exclude).claude/hooks/policy.json', '.claude', 'docs/hatchery']) {
        if (!words.includes(want)) problems.push(`no pathspec ${want}`);
      }
      if (m[1] !== base || m[2] !== next) problems.push('FROM and sha are not the literal shas');
    }
    if (selected('O2')) report('O2', 'ownership --command is shell-inert, with update.exclude and --exclude as plain :(exclude) pathspecs', problems.length === 0, problems.join('; '), r.out);
  }
  // O9: the printed command passes git-guard for a subagent and the main session.
  if (o2 && o2.out) {
    guardCase('O9a', { command: o2.out.trim(), agent: 'coder' }, 'allow');
    guardCase('O9b', { command: o2.out.trim() }, 'allow');
  }
  // O10: stdout is the bare command (one line, no comment line); the Bash-only note is on stderr.
  if (o2 && selected('O10')) {
    const rows = o2.out.split('\n').filter((l) => l !== '');
    report('O10', '--command: stdout is one bare line, no comment; stderr says to run it in the Bash tool, not PowerShell',
      rows.length === 1 && !rows[0].startsWith('#') && o2.err === BASH_LINE, `stdout ${JSON.stringify(o2.out)}; stderr ${JSON.stringify(o2.err)}`);
  }

  // O3: a commit adding a path and its map entry together: the command at that commit carries it,
  // the command at its parent does not.
  if (selected('O3')) {
    const { dir, base } = newRepo('O3');
    const next = commit(dir, { '.claude/x.md': 'x\n' }, 'base 1');
    const third = commit(dir, { 'tools/x.sh': 'echo x\n', '.claude/hooks/ownership.json': JSON.stringify(Object.assign({}, O_MAP, { baseOwned: [...O_MAP.baseOwned, 'tools'] })) }, 'base 2');
    og(dir, 'checkout', '-q', '--detach', base);
    const at = helper(dir, ['--command', '--ref', third]);
    const before = helper(dir, ['--command', '--ref', next]);
    report('O3', 'a path added with its map entry is in the command at that commit, not at its parent',
      at.code === 0 && at.out.includes(' \'tools\' ') && before.code === 0 && lineRe.test(before.out) && !before.out.includes('\'tools\''),
      `at ${JSON.stringify(at.out || at.err)}; parent ${JSON.stringify(before.out || before.err)}`);
  }

  // O7: --command and --per-path with a base line naming HEAD: nothing to apply, nothing on stdout,
  // exit 0 (an empty patch would make git apply exit 128).
  if (selected('O7')) {
    const { dir, base } = newRepo('O7');
    putIn(dir, { 'docs/design/decisions/0001-decanted-from-hatchery.md': `# 0001\n\nHatchery base: ${base}\n` });
    const want = `ownership: nothing to apply: ${base}..${base} touches no path in the set\n`;
    const rc = helper(dir, ['--command', '--ref', 'HEAD']);
    const rp = helper(dir, ['--per-path', '--ref', 'HEAD']);
    report('O7', 'a base line at HEAD: --command and --per-path print nothing, say nothing to apply, exit 0',
      [rc, rp].every((r) => r.code === 0 && r.out === '' && r.err === want), `command ${JSON.stringify(rc)}; per-path ${JSON.stringify(rp)}`);
  }

  // O11: ? and [ in a pattern are literal, as in the policy matcher: x[1].md is excluded, x1.md not.
  if (selected('O11')) {
    const { dir, next } = changedRepo('O11', { 'docs/hatchery/x[1].md': 'a\n', 'docs/hatchery/x1.md': 'b\n', 'docs/hatchery/qa.md': 'c\n' });
    const r = helper(dir, ['--command', '--ref', next, '--exclude', 'docs/hatchery/x[1].md', '--exclude', 'docs/hatchery/q?.md']);
    const paths = r.out ? carried(dir, r.out) : [];
    report('O11', '? and [ in an exclude are escaped as [?] and [[] and match only themselves',
      r.out.includes('\':(exclude)docs/hatchery/x[[]1].md\'') && r.out.includes('\':(exclude)docs/hatchery/q[?].md\'') &&
      JSON.stringify(paths) === JSON.stringify(['docs/hatchery/qa.md', 'docs/hatchery/x1.md']),
      `carried ${JSON.stringify(paths)}; stderr ${r.err.trim()}`, r.out);
  }

  // O12: an exclude pattern holding a space and a quote is quoted so that git reads it whole, and
  // the line passes the guard for the tester.
  let o12 = null;
  if (selected('O12')) {
    const { dir, next } = changedRepo('O12', { 'docs/hatchery/it\'s here/a.md': 'a\n', 'docs/hatchery/keep.md': 'k\n' });
    o12 = helper(dir, ['--command', '--ref', next, '--exclude', 'docs/hatchery/it\'s here/*']);
    const paths = o12.out ? carried(dir, o12.out) : [];
    report('O12', 'an exclude with a space and a quote excludes its file and nothing else',
      o12.out.includes('\':(exclude)docs/hatchery/it\'\\\'\'s here/*\'') && JSON.stringify(paths) === JSON.stringify(['docs/hatchery/keep.md']),
      `carried ${JSON.stringify(paths)}; stderr ${o12.err.trim()}`, o12.out);
  }
  if (o12 && o12.out) guardCase('O12a', { command: o12.out.trim(), agent: 'tester' }, 'allow');

  // O13 and O14: git-guard and post-edit with imports.js gone and a malformed ownership.json beside
  // them: the guard still allows git status, post-edit still exits 0 and keeps its other messages.
  if (selected('O13') || selected('O14')) {
    const min = path.join(scratch, 'hooks-min');
    fs.mkdirSync(min, { recursive: true });
    for (const f of ['git-guard.js', 'policy.js', 'shell-parse.js', 'post-edit.js']) fs.copyFileSync(path.join(HOOKS, f), path.join(min, f));
    fs.writeFileSync(path.join(min, 'ownership.json'), '{ nope');
    const runMin = (hook, stdin) => {
      const r = spawnSync(NODE, [path.join(min, `${hook}.js`)], { input: stdin, encoding: 'utf8', timeout: 30000, env: envWith({ HOOK_POLICY_FILE: POLICIES.hatchery }) });
      return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
    };
    if (selected('O13')) {
      const r = runMin('git-guard', JSON.stringify({ hook_event_name: 'PreToolUse', tool_name: 'Bash', cwd: repoMain, tool_input: { command: 'git status' } }));
      report('O13', 'git-guard allows git status with imports.js deleted and ownership.json malformed', r.code === 0 && r.out === '', `exit ${r.code}; stderr ${r.err.trim()}`, r.out);
    }
    if (selected('O14')) {
      const root = path.join(scratch, 'pe-min');
      putIn(root, { 'CLAUDE.md': lines(41), 'docs/HANDOFF.md': `@handoff/gone.md\n${lines(40)}` });
      const pe = (rel) => runMin('post-edit', JSON.stringify({ hook_event_name: 'PostToolUse', tool_name: 'Write', cwd: root, tool_input: { file_path: path.join(root, ...rel.split('/')) } }));
      const a = pe('CLAUDE.md');
      const b = pe('docs/HANDOFF.md');
      const d = parseDecision(b.out);
      report('O14', 'post-edit exits 0 with imports.js deleted; the import checks drop, the handoff 40 still warns',
        a.code === 0 && a.out === '' && b.code === 0 && !!d && d.context === 'post-edit: docs/HANDOFF.md is 41 lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).',
        `CLAUDE.md: exit ${a.code} ${JSON.stringify(a.out)}; HANDOFF: exit ${b.code} ${JSON.stringify(b.out)}`);
    }
  }

  // O4: a malformed map at <sha>, a policy with an unknown key, and a commit without a map: no
  // command, one line naming the fix, exit 1.
  if (selected('O4')) {
    const problems = [];
    const a = newRepo('O4a', JSON.stringify(Object.assign({}, O_MAP, { mixed: '.claude/settings.json' })));
    const ra = helper(a.dir, ['--command', '--ref', a.base]);
    if (!(ra.code === 1 && ra.out === '' && new RegExp(`^ownership: ownership\\.json at ${a.base} malformed: mixed is not an array\\n$`).test(ra.err))) problems.push(`malformed map: exit ${ra.code}, ${JSON.stringify(ra.out + ra.err)}`);
    for (const [name, map, reason] of [['O4k', Object.assign({ basOwned: [] }, O_MAP), 'unknown key basOwned'],
      ['O4w', Object.assign({}, O_MAP, { baseOwned: ['.claude', 'docs/*'] }), 'baseOwned entry "docs/*" is not a literal repository-relative path']]) {
      const x = newRepo(name, JSON.stringify(map));
      const rx = helper(x.dir, ['--command', '--ref', x.base]);
      if (!(rx.code === 1 && rx.out === '' && rx.err === `ownership: ownership.json at ${x.base} malformed: ${reason}\n`)) problems.push(`${reason}: exit ${rx.code}, ${JSON.stringify(rx.out + rx.err)}`);
    }
    const b = newRepo('O4b');
    const rb = helper(b.dir, ['--per-path', '--ref', b.base], scratchPolicy('o4', { update: { exclud: [] } }));
    if (!(rb.code === 1 && rb.out === '' && /^ownership: \.claude\/hooks\/policy\.json malformed: .*unknown key update\.exclud; .*the Edit tool/.test(rb.err))) problems.push(`unknown key: exit ${rb.code}, ${JSON.stringify(rb.out + rb.err)}`);
    const pre = commit(b.dir, { '.claude/hooks/ownership.json': null }, 'no map');
    const rc = helper(b.dir, ['--report', '--ref', pre]);
    if (!(rc.code === 1 && rc.out === '' && rc.err === `ownership: ${pre} predates the map; update from a newer base\n`)) problems.push(`no map: exit ${rc.code}, ${JSON.stringify(rc.out + rc.err)}`);
    report('O4', 'a malformed map, an unknown policy key, a commit before the map: no command, the fix named, exit 1', problems.length === 0, problems.join('; '));
  }

  // O5: after a conflicted apply, git checkout <sha> -- <path> and git checkout HEAD -- <path> each
  // clear the unmerged entry.
  if (selected('O5')) {
    const { dir, base } = newRepo('O5');
    commit(dir, { '.claude/f.txt': 'a\nb\nc\n' }, 'base f');
    const b0 = og(dir, 'rev-parse', 'HEAD');
    const b1 = commit(dir, { '.claude/f.txt': 'a\nB\nc\n' }, 'base edit');
    og(dir, 'checkout', '-q', '-b', 'proj', b0);
    commit(dir, { '.claude/f.txt': 'a\nP\nc\n' }, 'project edit');
    const line = helper(dir, ['--command', '--ref', b1]).out;
    const problems = [];
    for (const [ref, want] of [[b1, 'a\nB\nc\n'], ['HEAD', 'a\nP\nc\n']]) {
      const ap = bash(dir, line);
      if (ap.status !== 1 || unmerged(dir).length === 0) { problems.push(`apply did not conflict (exit ${ap.status}, ${ap.stderr.trim()})`); break; }
      og(dir, 'checkout', ref, '--', '.claude/f.txt');
      const left = unmerged(dir);
      const text = fs.readFileSync(path.join(dir, '.claude', 'f.txt'), 'utf8');
      if (left.length) problems.push(`git checkout ${ref === 'HEAD' ? 'HEAD' : '<sha>'} -- <path> left ${JSON.stringify(left)}`);
      if (text !== want) problems.push(`after checkout ${ref} the file holds ${JSON.stringify(text)}`);
      og(dir, 'checkout', 'HEAD', '--', '.claude/f.txt');
    }
    void base;
    // A base rename the project edited on the same line: D <old>, UU <new>. Without a departure
    // row, git checkout <sha> -- <new> leaves R <old> -> <new> staged, no U, with the base's text.
    // With a row the path is folded (ADR 0040; O16).
    const body = Array.from({ length: 12 }, (_, i) => `line ${i + 1}\n`).join('');
    for (const [name, fix, want] of [['O5base', 'git checkout <sha> -- .claude/new.md', 'line 2, base\n']]) {
      const x = newRepo(name);
      const r0 = commit(x.dir, { '.claude/old.md': body }, 'base old');
      const r1 = commit(x.dir, { '.claude/old.md': null, '.claude/new.md': body.replace('line 2\n', 'line 2, base\n') }, 'base rename');
      og(x.dir, 'checkout', '-q', '-b', 'proj', r0);
      commit(x.dir, { '.claude/old.md': body.replace('line 2\n', 'line 2, project\n') }, 'project edit');
      const ap = bash(x.dir, helper(x.dir, ['--command', '--ref', r1]).out);
      const st = og(x.dir, 'status', '--porcelain');
      if (ap.status !== 1 || !/^D  \.claude\/old\.md$/m.test(st) || !/^UU \.claude\/new\.md$/m.test(st)) { problems.push(`${name}: apply gave exit ${ap.status}, status ${JSON.stringify(st)}`); continue; }
      const fx = bash(x.dir, fix.replace('<sha>', r1));
      const after = og(x.dir, 'status', '--porcelain');
      const text = fs.readFileSync(path.join(x.dir, '.claude', 'new.md'), 'utf8');
      if (fx.status !== 0 || after !== 'R  .claude/old.md -> .claude/new.md' || !text.includes(want)) {
        problems.push(`${name}: after "${fix}" exit ${fx.status}, status ${JSON.stringify(after)}, new.md ${text.includes(want) ? 'right' : 'wrong'}`);
      }
    }
    report('O5', 'a conflict is cleared by git checkout <sha> -- <path> or git checkout HEAD -- <path>; a renamed-and-edited file without a row by git checkout <sha> -- <new>', problems.length === 0, problems.join('; '));
  }

  // O6: --per-path on a base rename: one line carries both paths, and running it leaves the renamed
  // file with the project's edit and no stranded copy.
  if (selected('O6')) {
    const { dir } = newRepo('O6');
    const body = Array.from({ length: 20 }, (_, i) => `line ${i + 1}\n`);
    const b0 = commit(dir, { 'docs/hatchery/old.md': body.join('') }, 'base old');
    const moved = body.slice(); moved[1] = 'line 2, base\n';
    const b1 = commit(dir, { 'docs/hatchery/old.md': null, 'docs/hatchery/new.md': moved.join('') }, 'base rename');
    og(dir, 'checkout', '-q', '-b', 'proj', b0);
    const mine = body.slice(); mine[17] = 'line 18, project\n';
    commit(dir, { 'docs/hatchery/old.md': mine.join('') }, 'project edit');
    const r = helper(dir, ['--per-path', '--ref', b1]);
    const rows = r.out.split('\n').filter((l) => l !== '');
    const cmds = rows.filter((l) => !l.startsWith('#'));
    const problems = [];
    if (!(rows.length === 2 && rows[0] === '# R docs/hatchery/old.md -> docs/hatchery/new.md' && cmds.length === 1 &&
      cmds[0].includes(' -- \'docs/hatchery/old.md\' \'docs/hatchery/new.md\' | git apply --3way'))) problems.push(`output ${JSON.stringify(r.out || r.err)}`);
    else {
      const ap = bash(dir, cmds[0]);
      const now = (() => { try { return fs.readFileSync(path.join(dir, 'docs', 'hatchery', 'new.md'), 'utf8'); } catch (_) { return null; } })();
      if (ap.status !== 0) problems.push(`apply exit ${ap.status}: ${ap.stderr.trim()}`);
      if (fs.existsSync(path.join(dir, 'docs', 'hatchery', 'old.md'))) problems.push('old.md stranded');
      if (!now || !now.includes('line 2, base\n') || !now.includes('line 18, project\n')) problems.push(`new.md is ${JSON.stringify(now)}`);
    }
    report('O6', '--per-path carries both paths of a rename; the apply keeps the project\'s edit and strands nothing', problems.length === 0, problems.join('; '), r.out);
  }

  // O8: --report on a fixture with one entry per section.
  if (selected('O8')) {
    const { dir } = newRepo('O8');
    const b0 = commit(dir, { '.claude/agreement/a.md': AG0('a'), '.claude/agreement/b.md': AG0('b'), '.claude/hooks/policy.json': '{}\n' }, 'base sections');
    const b1 = commit(dir, { '.claude/agreement/a.md': `${AG0('a')}More.\n`, '.claude/agreement/c.md': AG0('c'), 'tools/new.sh': 'x\n',
      '.claude/hooks/policy.json': '{ "$comment": "base" }\n', 'LICENSE': 'base licence\n', '.claude/skills/x.md': 'base x\n' }, 'base changes');
    og(dir, 'checkout', '-q', '-b', 'proj', b0);
    commit(dir, { 'CLAUDE.md': '# P\n@.claude/project/a.md\n@.claude/agreement/b.md\n', '.claude/project/a.md': 'Replaces `.claude/agreement/a.md`.\n',
      '.claude/skills/x.md': 'project x\n' }, 'project');
    const r = helper(dir, ['--report', '--ref', b1, '--exclude', 'LICENSE']);
    const want = 'unclassified:\n  tools/new.sh\nexcluded:\n  .claude/hooks/policy.json\n  LICENSE\nreplaced sections:\n' +
      `  a: .claude/agreement/a.md changed in ${b0.slice(0, 7)}..${b1.slice(0, 7)}\nunimported:\n  .claude/agreement/c.md\ncollisions:\n  .claude/skills/x.md\n`;
    report('O8', '--report: unclassified, excluded (map and --exclude), replaced sections, unimported, collisions', r.code === 0 && r.out === want,
      `exit ${r.code}; expected ${JSON.stringify(want)}; stderr ${r.err.trim()}`, r.out);
  }

  // O15 and on: --fold <path> (ADR 0040, item 2), after a conflicted apply of the helper's own line.
  // conflicted: a scratch repository whose base commit edits each file of `edits` from `start`, HEAD
  // (branch proj) at the base's parent with `mine`; the apply has run. Returns { dir, next }.
  const conflicted = (name, start, edits, mine) => {
    const { dir } = newRepo(name);
    const b0 = commit(dir, start, 'base start');
    const next = commit(dir, edits, 'base edit');
    og(dir, 'checkout', '-q', '-b', 'proj', b0);
    commit(dir, mine, 'project edit');
    const ap = bash(dir, helper(dir, ['--command', '--ref', next]).out);
    return { dir, next, apply: ap.status };
  };
  const temps = (dir) => { try { return fs.readdirSync(dir).filter((n) => n.startsWith('.merge_file_')); } catch (_) { return []; } };
  const body30 = Array.from({ length: 30 }, (_, i) => `line ${i + 1}\n`);
  const edit = (rows, at) => { const out = rows.slice(); for (const [i, v] of Object.entries(at)) out[i - 1] = v; return out.join(''); };

  // O15: a clean base hunk is taken, two conflict hunks keep HEAD's side (one of them empty: the
  // project deleted the line the base edited); the count line, each hunk's header and three sides;
  // <L> and <k> checked against the written file; the path staged, no marker, no temporary file.
  if (selected('O15')) {
    const F = '.claude/f.txt';
    const baseRows = edit(body30, { 3: 'line 3, base\n', 15: 'line 15, base\n', 25: 'line 25, base\n' });
    const mineRows = body30.slice(); mineRows[14] = 'line 15, project\n'; mineRows.splice(24, 1);
    const x = conflicted('O15', { [F]: body30.join('') }, { [F]: baseRows }, { [F]: mineRows.join('') });
    const problems = [];
    if (x.apply !== 1 || unmerged(x.dir).length !== 1) problems.push(`apply did not conflict (exit ${x.apply})`);
    const r = helper(x.dir, ['--fold', F]);
    const written = fs.readFileSync(path.join(x.dir, ...F.split('/')), 'utf8');
    const wantFile = edit(body30, { 3: 'line 3, base\n', 15: 'line 15, project\n', 25: '' });
    const hunk1 = '<<<<<<< HEAD\nline 15, project\n||||||| base\nline 15\n=======\nline 15, base\n>>>>>>> incoming\n';
    const hunk2 = '<<<<<<< HEAD\n||||||| base\nline 25\n=======\nline 25, base\n>>>>>>> incoming\n';
    const wantOut = `fold: ${F}: 2 hunks kept at HEAD\n` +
      `fold: ${F}: hunk 1 of 2 at line 15, 1 lines\n${hunk1}` +
      `fold: ${F}: hunk 2 of 2 at line 25, 0 lines\n${hunk2}`;
    if (r.code !== 0 || r.out !== wantOut || r.err !== '') problems.push(`exit ${r.code}, stdout ${JSON.stringify(r.out)}, stderr ${JSON.stringify(r.err)}`);
    if (written !== wantFile) problems.push(`the file holds ${JSON.stringify(written)}`);
    // <L> and <k> against the file just written: HEAD's side of each hunk sits there.
    const fileRows = written.split('\n');
    for (const m of r.out.matchAll(/^fold: \S+: hunk \d+ of \d+ at line (\d+), (\d+) lines\n<<<<<<< HEAD\n([\s\S]*?)\|\|\|\|\|\|\| base\n/gm)) {
      const L = Number(m[1]); const k = Number(m[2]); const side = m[3];
      const there = fileRows.slice(L - 1, L - 1 + k).map((l) => `${l}\n`).join('');
      if (there !== side || side.split('\n').length - 1 !== k) problems.push(`hunk at line ${L}, ${k} lines: the file holds ${JSON.stringify(there)}, HEAD's side ${JSON.stringify(side)}`);
    }
    const st = og(x.dir, 'status', '--porcelain');
    if (st !== `M  ${F}`) problems.push(`status ${JSON.stringify(st)}`);
    if (/^(<{7}|\|{7}|={7}|>{7})/m.test(written)) problems.push('a marker is left in the file');
    if (temps(x.dir).length) problems.push(`left ${temps(x.dir).join(', ')}`);
    report('O15', '--fold: the clean base hunk taken, each conflict hunk at HEAD\'s side, listed with its line, length and three sides; staged, no temporary file',
      problems.length === 0, problems.join('; '), r.out);
  }

  // O16: a base rename the project edited (D <old>, UU <new>): --fold <new> folds under the new path
  // from the stages git already holds there, and R <old> -> <new> is staged.
  if (selected('O16')) {
    const body = Array.from({ length: 12 }, (_, i) => `line ${i + 1}\n`);
    const { dir } = newRepo('O16');
    const r0 = commit(dir, { '.claude/old.md': body.join('') }, 'base old');
    const r1 = commit(dir, { '.claude/old.md': null, '.claude/new.md': edit(body, { 2: 'line 2, base\n', 8: 'line 8, base\n' }) }, 'base rename');
    og(dir, 'checkout', '-q', '-b', 'proj', r0);
    commit(dir, { '.claude/old.md': edit(body, { 2: 'line 2, project\n', 12: 'line 12, project\n' }) }, 'project edit');
    const ap = bash(dir, helper(dir, ['--command', '--ref', r1]).out);
    const st = og(dir, 'status', '--porcelain');
    const problems = [];
    if (ap.status !== 1 || !/^D  \.claude\/old\.md$/m.test(st) || !/^UU \.claude\/new\.md$/m.test(st)) problems.push(`apply gave exit ${ap.status}, status ${JSON.stringify(st)}`);
    else {
      const r = helper(dir, ['--fold', '.claude/new.md']);
      const after = og(dir, 'status', '--porcelain');
      const text = fs.readFileSync(path.join(dir, '.claude', 'new.md'), 'utf8');
      const want = edit(body, { 2: 'line 2, project\n', 8: 'line 8, base\n', 12: 'line 12, project\n' });
      if (r.code !== 0 || !r.out.startsWith('fold: .claude/new.md: 1 hunks kept at HEAD\nfold: .claude/new.md: hunk 1 of 1 at line 2, 1 lines\n')) problems.push(`exit ${r.code}, stdout ${JSON.stringify(r.out)}, stderr ${JSON.stringify(r.err)}`);
      if (after !== 'R  .claude/old.md -> .claude/new.md') problems.push(`status after ${JSON.stringify(after)}`);
      if (text !== want) problems.push(`new.md holds ${JSON.stringify(text)}`);
      if (temps(dir).length) problems.push(`left ${temps(dir).join(', ')}`);
    }
    report('O16', '--fold on a base rename the project edited: folded under the new path, R <old> -> <new> staged', problems.length === 0, problems.join('; '));
  }

  // O17: exit 1, one ownership: line, nothing written: a path not unmerged, an AA entry and a binary
  // file. The file's bytes and git status are as before the run; no temporary file is left.
  if (selected('O17')) {
    const problems = [];
    const refused = (dir, rel, why) => {
      const file = path.join(dir, ...rel.split('/'));
      const before = fs.readFileSync(file);
      const st = og(dir, 'status', '--porcelain');
      const r = helper(dir, ['--fold', rel]);
      if (r.code !== 1 || r.out !== '' || !/^ownership: [^\n]+\n$/.test(r.err)) problems.push(`${why}: exit ${r.code}, stdout ${JSON.stringify(r.out)}, stderr ${JSON.stringify(r.err)}`);
      if (!fs.readFileSync(file).equals(before)) problems.push(`${why}: the file was written`);
      if (og(dir, 'status', '--porcelain') !== st) problems.push(`${why}: git status moved`);
      if (temps(dir).length) problems.push(`${why}: left ${temps(dir).join(', ')}`);
      return r.err;
    };
    // Not unmerged: a tracked file with no stages.
    const c = newRepo('O17c');
    commit(c.dir, { '.claude/x.md': 'x\n' }, 'project start');
    const errC = refused(c.dir, '.claude/x.md', 'not unmerged');
    if (!/is not an unmerged three-way entry \(stages none\)/.test(errC)) problems.push(`not unmerged: ${JSON.stringify(errC)}`);
    // AA: the base adds a file the project already added, with other text (stages 2 and 3 only).
    const a = newRepo('O17a');
    const an = commit(a.dir, { '.claude/skills/x.md': 'base x\n' }, 'base adds');
    og(a.dir, 'checkout', '-q', '-b', 'proj', a.base);
    commit(a.dir, { '.claude/skills/x.md': 'project x\n' }, 'project adds');
    bash(a.dir, helper(a.dir, ['--command', '--ref', an]).out);
    if (!/^AA \.claude\/skills\/x\.md$/m.test(og(a.dir, 'status', '--porcelain'))) problems.push(`AA: the apply gave ${JSON.stringify(og(a.dir, 'status', '--porcelain'))}`);
    else {
      const errA = refused(a.dir, '.claude/skills/x.md', 'AA');
      if (!/is not an unmerged three-way entry \(stages 2, 3\)/.test(errA)) problems.push(`AA: ${JSON.stringify(errA)}`);
    }
    // A binary file conflict.
    const b = conflicted('O17b', { '.claude/b.bin': 'bin\0x\n' }, { '.claude/b.bin': 'bin\0y\n' }, { '.claude/b.bin': 'bin\0z\n' });
    if (unmerged(b.dir).length !== 1) problems.push(`binary: the apply gave ${JSON.stringify(og(b.dir, 'status', '--porcelain'))}`);
    else {
      const errB = refused(b.dir, '.claude/b.bin', 'binary');
      if (!/will not merge \.claude\/b\.bin as text/.test(errB) || errB.includes('.merge_file_')) problems.push(`binary: ${JSON.stringify(errB)}`);
    }
    // A link on the way: the conflicted file's directory replaced by a junction (a directory link on
    // POSIX) to a directory outside the work tree, and the file itself replaced by a link to a file
    // outside, where this platform lets the harness make one (Windows needs a privilege for it).
    const twoHunk = (tag) => ({ start: { [`.claude/sub/${tag}`]: 'a\nb\nc\n' }, edit: { [`.claude/sub/${tag}`]: 'a\nB\nc\n' }, mine: { [`.claude/sub/${tag}`]: 'a\nP\nc\n' } });
    const j = twoHunk('g.txt');
    const jx = conflicted('O17j', j.start, j.edit, j.mine);
    const away = path.join(scratch, 'own-O17j-away');
    if (unmerged(jx.dir).length !== 1) problems.push(`junction: the apply gave ${JSON.stringify(og(jx.dir, 'status', '--porcelain'))}`);
    else {
      fs.renameSync(path.join(jx.dir, '.claude', 'sub'), away);
      fs.symlinkSync(away, path.join(jx.dir, '.claude', 'sub'), 'junction');
      const errJ = refused(jx.dir, '.claude/sub/g.txt', 'junction');
      if (!/is not a file inside the work tree, or a directory on its way is a link|is a link/.test(errJ)) problems.push(`junction: ${JSON.stringify(errJ)}`);
    }
    const l = twoHunk('h.txt');
    const lx = conflicted('O17l', l.start, l.edit, l.mine);
    const awayFile = path.join(scratch, 'own-O17l-away.txt');
    const linkAt = path.join(lx.dir, '.claude', 'sub', 'h.txt');
    if (unmerged(lx.dir).length !== 1) problems.push(`file link: the apply gave ${JSON.stringify(og(lx.dir, 'status', '--porcelain'))}`);
    else {
      fs.copyFileSync(linkAt, awayFile);
      fs.rmSync(linkAt);
      let made = true;
      try { fs.symlinkSync(awayFile, linkAt, 'file'); } catch (e) { made = false; fs.copyFileSync(awayFile, linkAt); }
      if (made) {
        const errL = refused(lx.dir, '.claude/sub/h.txt', 'file link');
        if (!/\.claude\/sub\/h\.txt is a link/.test(errL)) problems.push(`file link: ${JSON.stringify(errL)}`);
      }
    }
    report('O17', '--fold refuses a path not unmerged, an AA entry, a binary file, and a path through a link: exit 1, one ownership: line, nothing written, no temporary file', problems.length === 0, problems.join('; '));
  }

  // O18: --fold takes one path and no --ref or --exclude: a usage error, exit 2.
  if (selected('O18')) {
    const { dir } = newRepo('O18');
    const runs = [['--fold'], ['--fold', '.claude/x', '--ref', 'HEAD'], ['--fold', '.claude/x', '--exclude', 'x'], ['--fold', 'a', '--fold', 'b'], ['--fold', '.claude/x', '--check']]
      .map((args) => [args, helper(dir, args)]);
    const bad = runs.filter(([, r]) => !(r.code === 2 && r.out === '' && /^ownership: /.test(r.err) && r.err.includes('--fold <path>')));
    report('O18', '--fold without a path, with --ref or --exclude, or beside another flag: usage error, exit 2', bad.length === 0,
      bad.map(([args, r]) => `${args.join(' ')}: exit ${r.code}, ${JSON.stringify(r.out + r.err)}`).join('; '));
  }

  // O19: why the fold is not the end (ADR 0040, Context): the base adds a declaration in the same
  // hunk as a line the project changed, and a clean hunk uses it. Folded, the file passes node
  // --check and fails when run.
  if (selected('O19')) {
    const S = '.claude/hooks/x.js';
    const fill = Array.from({ length: 8 }, (_, i) => `// filler ${i + 1}\n`).join('');
    const start = `'use strict';\nconst a = 1; // start\n${fill}console.log(a);\n`;
    const x = conflicted('O19', { [S]: start },
      { [S]: `'use strict';\nconst a = 1; // base\nconst b = 2;\n${fill}console.log(a + b);\n` },
      { [S]: `'use strict';\nconst a = 1; // project\n${fill}console.log(a);\n` });
    const r = helper(x.dir, ['--fold', S]);
    const file = path.join(x.dir, ...S.split('/'));
    const chk = spawnSync(NODE, ['--check', file], { encoding: 'utf8', timeout: 30000 });
    const run1 = spawnSync(NODE, [file], { encoding: 'utf8', timeout: 30000 });
    const text = fs.readFileSync(file, 'utf8');
    report('O19', 'a use whose declaration sits in a kept hunk: the folded file passes node --check and fails when run',
      x.apply === 1 && r.code === 0 && /^fold: \S+: 1 hunks kept at HEAD\n/.test(r.out) && text.includes('console.log(a + b);') && !text.includes('const b') &&
      chk.status === 0 && run1.status !== 0 && /ReferenceError: b is not defined/.test(run1.stderr || ''),
      `apply ${x.apply}; fold exit ${r.code}; node --check exit ${chk.status}; run exit ${run1.status}, ${JSON.stringify((run1.stderr || '').split('\n').find((l) => /Error/.test(l)) || '')}`, r.out);
  }

  // O20: a block the base moved below the others and edited, whose line the project also edited.
  // git's default (myers) diff pairs HEAD's whole block with the new code the base put where the
  // block was, so HEAD's side drops that code and the block lands twice; the fold diffs with
  // histogram, so its one kept hunk is the block's own line, the incoming side the base's edit of it
  // (here the block is the longer run; a short block moved past a longer one still mispairs).
  // The control merges the same three stages with myers and finds the mispairing, so the case
  // still discriminates.
  if (selected('O20')) {
    const F = '.claude/moved.js';
    const fn = (name, n, at, tag) => `function ${name}() {\n` +
      Array.from({ length: n }, (_, i) => `  step('${name}', ${i + 1}${i + 1 === at ? `, '${tag}'` : ''});\n`).join('') + '}\n\n';
    const others = ['beta', 'gamma', 'delta', 'epsilon', 'zeta'];
    const rest = others.map((n) => fn(n, 3)).join('');
    const x = conflicted('O20', { [F]: fn('alpha', 16) + rest },
      { [F]: fn('eta', 3) + others.map((n, i) => fn(n, 3) + fn(`added${i + 1}`, 2)).join('') + fn('alpha', 16, 12, 'base') },
      { [F]: fn('alpha', 16, 12, 'project') + rest });
    const problems = [];
    if (x.apply !== 1 || unmerged(x.dir).length !== 1) problems.push(`apply did not conflict (exit ${x.apply})`);
    // The control, before the fold settles the stages: myers on the same blobs.
    const sides = ['2', '1', '3'].map((n) => {
      const f = path.join(x.dir, '.git', `o20-stage-${n}`);
      fs.writeFileSync(f, spawnSync('git', ['-C', x.dir, 'show', `:${n}:${F}`]).stdout || '');
      return f;
    });
    const my = spawnSync('git', ['merge-file', '-p', '--diff3', '--diff-algorithm=myers', '-L', 'HEAD', '-L', 'base', '-L', 'incoming', ...sides], { encoding: 'utf8' });
    if (!/^<<<<<<< HEAD\nfunction alpha\(\) \{\n[^]*?^=======\nfunction eta\(\) \{\n/m.test(my.stdout || '')) problems.push(`control: myers did not pair the block with the new code (exit ${my.status})`);
    const r = helper(x.dir, ['--fold', F]);
    const hunk = "<<<<<<< HEAD\n  step('alpha', 12, 'project');\n||||||| base\n  step('alpha', 12);\n=======\n  step('alpha', 12, 'base');\n>>>>>>> incoming\n";
    if (r.code !== 0 || !r.out.startsWith(`fold: ${F}: 1 hunks kept at HEAD\nfold: ${F}: hunk 1 of 1 at line `) || !r.out.endsWith(`, 1 lines\n${hunk}`)) {
      problems.push(`exit ${r.code}, stdout ${JSON.stringify(r.out)}, stderr ${JSON.stringify(r.err)}`);
    }
    const written = fs.readFileSync(path.join(x.dir, ...F.split('/')), 'utf8');
    const blocks = (written.match(/^function alpha\(\) \{$/gm) || []).length;
    if (blocks !== 1 || !written.includes('function eta() {') || !written.includes("step('alpha', 12, 'project');")) {
      problems.push(`the file holds ${blocks} alpha blocks, eta ${written.includes('function eta() {') ? 'present' : 'missing'}`);
    }
    report('O20', '--fold on a block the base moved and edited: the kept hunk pairs the block\'s own line (histogram), where myers pairs it with unrelated new code',
      problems.length === 0, problems.join('; '), r.out);
  }
}
function AG0(s) { return `## ${s}\n\nRule text.\n`; }

// ---------- queue-list.js and the post-edit marker switch (group Q; ADR 0017, 0017-queue-list.md section 5) ----------
// The script runs as a child process from a scratch root (its working directory is the root); the
// hook cases run post-edit on the same trees. Each case checks exit code, stdout and stderr whole.
{
  const QL = path.join(HOOKS, 'queue-list.js');
  const putQ = (root, files) => {
    for (const [rel, text] of Object.entries(files)) {
      const f = path.join(root, ...rel.split('/'));
      fs.mkdirSync(path.dirname(f), { recursive: true });
      fs.writeFileSync(f, text);
    }
  };
  const ql = (root, args) => {
    const r = spawnSync(NODE, [QL, ...args], { cwd: root, encoding: 'utf8', timeout: 30000 });
    return { code: r.status, out: r.stdout || '', err: r.stderr || '' };
  };
  const qcase = (id, label, problems, out) => report(id, label, problems.length === 0, problems.join('; '), out);
  // expect { code, out, err }: each compared whole when present.
  const expectRun = (r, want, tag) => {
    const p = [];
    for (const k of ['code', 'out', 'err']) {
      if (k in want && r[k] !== want[k]) p.push(`${tag ? `${tag}: ` : ''}${k} ${JSON.stringify(r[k])}, expected ${JSON.stringify(want[k])}`);
    }
    return p;
  };
  const fm = (keys) => `---\n${keys}\n---\n`;
  const MK = (dir) => `Listed on demand: node .claude/hooks/queue-list.js ${dir}`;
  const FINDINGS = {
    'docs/findings/README.md': `# Findings\n\nFormat rules.\n\n${MK('findings')}\n`,
    'docs/findings/2026-01-01-open.md': `${fm('date: 2026-01-01\nstatus: open\narea: t')}# Open one\n`,
    'docs/findings/2026-01-02-resolved.md': `${fm('date: 2026-01-02\nstatus: resolved (ADR 0011, 2026-10-14)\narea: t')}# Resolved one\n`,
    'docs/findings/2026-01-03-superseded.md': `${fm('date: 2026-01-03\nstatus: superseded\narea: t')}\n# Superseded one\n`,
    'docs/findings/2026-01-05-done.md': `${fm('date: 2026-01-05\nstatus: done\narea: t')}# Done one\n`,
    // Byte order puts N (0x4e) before d (0x64), where a locale sort would not.
    'docs/findings/2026-01-05-Nofm.md': '# No frontmatter\n\n## Question\n',
    'docs/findings/notes.txt': 'not a finding\n',
    'docs/findings/sub/2026-01-09-deeper.md': '# Deeper, not read\n',
  };
  const IDEAS = {
    'docs/ideas/README.md': `# Ideas\n\n${MK('ideas')}\n`,
    'docs/ideas/2026-02-01-plan.md': `${fm('date: 2026-02-01\nkind: feature')}\n# Plan one\n\nBody.\n\nPlan: build it in one pass.\n`,
    'docs/ideas/2026-02-02-question.md': `${fm('date: 2026-02-02\nkind: question')}\n# Question one\n\nQuestion: which shape?\nAnswer:\n\n`,
    'docs/ideas/2026-02-03-answered.md': `${fm('date: 2026-02-03\nkind: question')}\n# Answered one\n\nQuestion: which shape?\nAnswer:\nThe first.\n`,
    'docs/ideas/2026-02-04-waits.md': `${fm('date: 2026-02-04\nkind: chore\nrelated: [2026-02-01-plan.md]')}\n# Waits one\n\nWaits: a second contributor.\n`,
    'docs/ideas/2026-02-05-untriaged.md': `${fm('date: 2026-02-05\nkind: bug')}\n# Untriaged one\n\n\`\`\`\nPlan: inside a fence, not a block\n\`\`\`\n`,
    'docs/ideas/2026-02-06-kind-idea.md': `${fm('date: 2026-02-06\nkind: idea')}\n# Kind idea\n`,
    'docs/ideas/2026-02-07-foreign.md': `${fm('date: 2026-02-07\nstatus: new\nkind: feature')}\n# Foreign\n\nPlan: x\n`,
    'docs/ideas/2026-02-08-empty.md': '',
  };
  const OPERATOR = {
    'docs/operator/README.md': '# Steps only the owner can take\n\nNo marker here.\n',
    'docs/operator/2026-03-01-h1.md': '\n# Run the thing\n\nMore.\n',
    'docs/operator/2026-03-02-first-line.md': '\n**Install the key.** It waits on the owner.\n\nMore.\n',
    'docs/operator/2026-03-03-empty.md': '',
    'docs/operator/2026-03-04-fenced.md': '\n**Back up the tree.** Outside the working tree.\n\n```\n# check it took\ncp -r . ../backup\n```\n\n1. Backup, outside the working tree.\n2. Verify.\n',
    'docs/operator/2026-03-05-plain.md': '\nJust words, no bold.\n\n# Later heading\n',
    'docs/operator/2026-03-06-blank-bold.md': '\n**  **\n\n# Heading after blank bold\n',
  };
  const qRoot = path.join(scratch, 'queue');
  putQ(qRoot, Object.assign({}, FINDINGS, IDEAS, OPERATOR));
  const cleanRoot = path.join(scratch, 'queue-clean');
  putQ(cleanRoot, {
    'docs/findings/2026-01-01-open.md': FINDINGS['docs/findings/2026-01-01-open.md'],
    'docs/ideas/2026-02-01-plan.md': IDEAS['docs/ideas/2026-02-01-plan.md'],
    'docs/operator/2026-03-01-h1.md': OPERATOR['docs/operator/2026-03-01-h1.md'],
  });
  const emptyRoot = path.join(scratch, 'queue-none');
  fs.mkdirSync(emptyRoot, { recursive: true });

  const F_ERR = 'queue-list: 2026-01-05-Nofm.md: status missing; allowed: open, resolved, superseded\n' +
    'queue-list: 2026-01-05-done.md: status is "done"; allowed: open, resolved, superseded\n';
  const F_ROWS = {
    open: '2026-01-01-open.md\topen\tOpen one\n',
    resolved: '2026-01-02-resolved.md\tresolved\tResolved one\n',
    superseded: '2026-01-03-superseded.md\tsuperseded\tSuperseded one\n',
    nofm: '2026-01-05-Nofm.md\t?\tNo frontmatter\n',
    done: '2026-01-05-done.md\t?\tDone one\n',
  };
  const I_ERR = 'queue-list: 2026-02-06-kind-idea.md: kind is "idea"; allowed: bug, feature, question, chore\n' +
    'queue-list: 2026-02-07-foreign.md: frontmatter is "status"; allowed: date, kind, related\n' +
    'queue-list: 2026-02-08-empty.md: title missing; allowed: a # heading or a first line\n' +
    'queue-list: 2026-02-08-empty.md: kind missing; allowed: bug, feature, question, chore\n';
  // The ideas columns after block (ADR 0026): rest, offered, recurrences, news, uses; none of the
  // fixtures above carries an entry, a rest or an offer.
  const NONE = 'false\tfalse\t0\t0\t0';
  const I_UNTRIAGED = `2026-02-05-untriaged.md\tbug\tuntriaged\t${NONE}\tUntriaged one\n`;
  const O_ERR = 'queue-list: 2026-03-03-empty.md: title missing; allowed: a # heading or a first line\n';

  if (selected('Q01')) {
    const r = ql(qRoot, ['findings']);
    qcase('Q01', 'findings text: three columns, byte order, resolved (...) reads resolved, ? rows, one stderr line per problem',
      expectRun(r, { code: 0, out: Object.values(F_ROWS).join(''), err: F_ERR }), r.out);
  }
  if (selected('Q02')) {
    const a = ql(qRoot, ['findings', '--status', 'open']);
    const b = ql(qRoot, ['--status', 'resolved (ADR 0011, 2026-10-14)', 'findings']);
    qcase('Q02', '--status open (column) and --status "resolved (ADR 0011, 2026-10-14)" (whole value) keep their file; stderr unchanged',
      [...expectRun(a, { code: 0, out: F_ROWS.open, err: F_ERR }, 'open'), ...expectRun(b, { code: 0, out: F_ROWS.resolved, err: F_ERR }, 'whole')], a.out + b.out);
  }
  if (selected('Q03')) {
    const r = ql(qRoot, ['findings', '--json']);
    const p = expectRun(r, { code: 0, err: F_ERR });
    const want = [['2026-01-01-open.md', 'open', 'Open one'], ['2026-01-02-resolved.md', 'resolved', 'Resolved one'],
      ['2026-01-03-superseded.md', 'superseded', 'Superseded one'], ['2026-01-05-Nofm.md', '?', 'No frontmatter'], ['2026-01-05-done.md', '?', 'Done one']]
      .map(([file, status, title]) => ({ file, status, title }));
    let got = null;
    try { got = JSON.parse(r.out); } catch (e) { p.push(`stdout is not JSON: ${e.message}`); }
    if (got !== null && JSON.stringify(got) !== JSON.stringify(want)) p.push(`array ${JSON.stringify(got)}, expected ${JSON.stringify(want)}`);
    qcase('Q03', 'findings --json: an array of { file, status, title } in file order, ? as "?"', p, r.out);
  }
  if (selected('Q04')) {
    const r = ql(qRoot, ['ideas']);
    const out = `2026-02-01-plan.md\tfeature\tplan\t${NONE}\tPlan one\n` +
      `2026-02-02-question.md\tquestion\tquestion\t${NONE}\tQuestion one\n` +
      `2026-02-03-answered.md\tquestion\tanswered\t${NONE}\tAnswered one\n` +
      `2026-02-04-waits.md\tchore\twaits\t${NONE}\tWaits one\n` +
      I_UNTRIAGED +
      `2026-02-06-kind-idea.md\t?\tuntriaged\t${NONE}\tKind idea\n` +
      `2026-02-07-foreign.md\tfeature\t?\t${NONE}\tForeign\n` +
      `2026-02-08-empty.md\t?\tuntriaged\t${NONE}\t?\n`;
    qcase('Q04', 'ideas text: plan, question, answered, waits, untriaged (a fenced Plan: is no block); kind: idea is ?; a foreign key makes block ?; empty file ? in title and kind',
      expectRun(r, { code: 0, out, err: I_ERR }), r.out);
  }
  if (selected('Q05')) {
    const r = ql(qRoot, ['ideas', '--untriaged']);
    qcase('Q05', 'ideas --untriaged: the untriaged file only, never a file with a ?; stderr unchanged', expectRun(r, { code: 0, out: I_UNTRIAGED, err: I_ERR }), r.out);
  }
  if (selected('Q06')) {
    const p = [];
    for (const mode of ['findings', 'ideas', 'operator']) {
      const bad = ql(qRoot, [mode, '--check']);
      if (bad.code !== 1 || bad.out === '') p.push(`${mode} with problems: exit ${bad.code}, stdout ${JSON.stringify(bad.out)}`);
      const good = ql(cleanRoot, [mode, '--check']);
      if (good.code !== 0 || good.out === '' || good.err !== '') p.push(`${mode} clean: exit ${good.code}, stdout ${JSON.stringify(good.out)}, stderr ${JSON.stringify(good.err)}`);
    }
    const hidden = ql(qRoot, ['findings', '--status', 'open', '--check']);
    p.push(...expectRun(hidden, { code: 1, out: F_ROWS.open }, 'a filter hides the ? rows'));
    qcase('Q06', '--check: exit 1 on each directory with a problem (a filter notwithstanding), 0 on a clean copy; stdout printed in both', p);
  }
  if (selected('Q07')) {
    const r = ql(qRoot, ['operator']);
    const out = '2026-03-01-h1.md\tRun the thing\n2026-03-02-first-line.md\tInstall the key.\n2026-03-03-empty.md\t?\n' +
      '2026-03-04-fenced.md\tBack up the tree.\n2026-03-05-plain.md\tLater heading\n' +
      '2026-03-06-blank-bold.md\tHeading after blank bold\n';
    const lateRoot = path.join(scratch, 'queue-late-heading');
    putQ(lateRoot, { 'docs/ideas/2026-02-09-late.md': `${fm('date: 2026-02-09\nkind: bug')}\n\nIntro words.\n\n# Late heading\n` });
    const late = ql(lateRoot, ['ideas']);
    qcase('Q07', 'operator: the first bold line unbolded (past a fenced # comment and a list); no bold line keeps the H1 or first-line title; ? for the empty file; an idea heading after a blank line still lists',
      [...expectRun(r, { code: 0, out, err: O_ERR }, 'operator'),
        ...expectRun(late, { code: 0, out: `2026-02-09-late.md\tbug\tuntriaged\t${NONE}\tLate heading\n`, err: '' }, 'idea')], r.out + late.out);
  }
  if (selected('Q08')) {
    const r = ql(qRoot, ['findings', '--markdown']);
    const out = '| File | Status | Title |\n|---|---|---|\n' +
      '| `2026-01-01-open.md` | open | Open one |\n| `2026-01-02-resolved.md` | resolved | Resolved one |\n' +
      '| `2026-01-03-superseded.md` | superseded | Superseded one |\n| `2026-01-05-Nofm.md` | ? | No frontmatter |\n' +
      '| `2026-01-05-done.md` | ? | Done one |\n';
    const m = ql(qRoot, ['ideas', '--markdown', '--untriaged']);
    const mOut = '| File | Kind | Block | Rest | Offered | Recurrences | News | Uses | Title |\n|---|---|---|---|---|---|---|---|---|\n' +
      '| `2026-02-05-untriaged.md` | bug | untriaged | false | false | 0 | 0 | 0 | Untriaged one |\n';
    qcase('Q08', '--markdown: a header row and one | `<file>` | row per file; ideas carry the ADR 0026 columns before the title',
      [...expectRun(r, { code: 0, out, err: F_ERR }, 'findings'), ...expectRun(m, { code: 0, out: mOut, err: I_ERR }, 'ideas')], r.out + m.out);
  }
  if (selected('Q09')) {
    const p = [];
    for (const args of [[], ['tasks'], ['--untriaged', 'findings'], ['--status', 'open', 'ideas'], ['findings', '--json', '--markdown'],
      ['findings', '--status'], ['findings', '--bogus'], ['findings', 'ideas']]) {
      const r = ql(qRoot, args);
      if (r.code !== 2 || r.out !== '' || !/^queue-list: usage: [^\n]*\n$/.test(r.err)) p.push(`[${args.join(' ')}]: exit ${r.code}, stdout ${JSON.stringify(r.out)}, stderr ${JSON.stringify(r.err)}`);
    }
    p.push(...expectRun(ql(emptyRoot, ['findings']), { code: 2, out: '', err: 'queue-list: docs/findings/ does not exist\n' }, 'absent directory'));
    qcase('Q09', 'usage errors exit 2 with nothing on stdout and one queue-list: usage: line; an absent directory exits 2', p);
  }

  // Hook cases: post-edit on the trees above, under the Hatchery policy fixture.
  const peQ = (root, rel, script) => {
    const stdin = JSON.stringify({ hook_event_name: 'PostToolUse', tool_name: 'Write', cwd: root, tool_input: { file_path: path.join(root, ...rel.split('/')) } });
    const env = envWith({ HOOK_POLICY_FILE: POLICIES.hatchery });
    let x;
    if (script) {
      const r = spawnSync(NODE, [script], { input: stdin, encoding: 'utf8', timeout: 30000, env });
      x = { code: r.status, stdout: r.stdout || '' };
    } else x = run('post-edit', stdin, env);
    const d = x.stdout === '' ? null : parseDecision(x.stdout);
    return { code: x.code, out: x.stdout, ctx: d && d.event === 'PostToolUse' ? d.context : (x.stdout === '' ? null : `unparsed: ${x.stdout}`) };
  };
  const expectHook = (root, rel, want, script) => {
    const r = peQ(root, rel, script);
    return r.code === 0 && r.ctx === want ? [] : [`${rel}: exit ${r.code}, context ${JSON.stringify(r.ctx)}, expected ${JSON.stringify(want)}`];
  };
  const wouldList = (rel, what, dir) => `post-edit: ${rel} would list as ? (${what}). See docs/${dir}/README.md.`;
  const malformed = (dir) => `post-edit: docs/${dir}/README.md carries a Listed on demand: line that is not "Listed on demand: node .claude/hooks/queue-list.js ${dir}"; the directory counts as indexed.`;

  if (selected('Q10')) {
    const nofm = 'docs/findings/2026-01-05-Nofm.md';
    qcase('Q10', 'hook, valid marker: no index warning; the ? warning for a bad field (after the frontmatter warning); a clean file gets nothing', [
      ...expectHook(qRoot, 'docs/findings/2026-01-05-done.md', wouldList('docs/findings/2026-01-05-done.md', 'status is "done"; allowed: open, resolved, superseded', 'findings')),
      ...expectHook(qRoot, nofm, `post-edit: ${nofm} lacks finding frontmatter (date, status, area). See the finding skill.\n${wouldList(nofm, 'status missing; allowed: open, resolved, superseded', 'findings')}`),
      ...expectHook(qRoot, 'docs/ideas/2026-02-07-foreign.md', wouldList('docs/ideas/2026-02-07-foreign.md', 'frontmatter is "status"; allowed: date, kind, related', 'ideas')),
      ...expectHook(qRoot, 'docs/findings/2026-01-01-open.md', null),
      ...expectHook(qRoot, 'docs/ideas/2026-02-05-untriaged.md', null),
      ...expectHook(qRoot, 'docs/findings/README.md', null),
    ]);
  }
  if (selected('Q11')) {
    qcase('Q11', 'hook, no marker: the index warning as today, no ? warning', [
      ...expectHook(qRoot, 'docs/operator/2026-03-01-h1.md', 'post-edit: docs/operator/2026-03-01-h1.md is not listed in operator/README.md. Add one line.'),
      ...expectHook(qRoot, 'docs/operator/2026-03-03-empty.md', 'post-edit: docs/operator/2026-03-03-empty.md is not listed in operator/README.md. Add one line.'),
    ]);
  }
  if (selected('Q12')) {
    const root = path.join(scratch, 'queue-badmarker');
    putQ(root, {
      'docs/ideas/README.md': `# Ideas\n\n${MK('findings')}\n`,
      'docs/ideas/2026-02-01-x.md': IDEAS['docs/ideas/2026-02-07-foreign.md'],
      'docs/findings/README.md': '# Findings\r\n\r\nListed on demand: node queue-list.js findings\r\n',
      'docs/findings/2026-01-01-x.md': FINDINGS['docs/findings/2026-01-05-done.md'],
      'docs/operator/README.md': `# Operator\r\n\r\n${MK('operator')} \t\r\n`,
      'docs/operator/sub/README.md': '# Deeper\n\nListed on demand: anything\n',
    });
    qcase('Q12', 'hook: a wrong-directory marker and a malformed line each warn on the README edit; files under them get the index warning; a CRLF marker with trailing blanks is valid; a deeper README is not read', [
      ...expectHook(root, 'docs/ideas/README.md', malformed('ideas')),
      ...expectHook(root, 'docs/ideas/2026-02-01-x.md', 'post-edit: docs/ideas/2026-02-01-x.md is not listed in ideas/README.md. Add one line.'),
      ...expectHook(root, 'docs/findings/README.md', malformed('findings')),
      ...expectHook(root, 'docs/findings/2026-01-01-x.md', 'post-edit: docs/findings/2026-01-01-x.md is not listed in findings/README.md. Add one line.'),
      ...expectHook(root, 'docs/operator/README.md', null),
      ...expectHook(root, 'docs/operator/sub/README.md', null),
    ]);
  }
  if (selected('Q13')) {
    // A scratch copy of the hooks whose queue-list.js throws on load.
    const dir = path.join(scratch, 'hooks-q13');
    fs.mkdirSync(dir, { recursive: true });
    for (const f of ['post-edit.js', 'policy.js', 'imports.js']) fs.copyFileSync(path.join(HOOKS, f), path.join(dir, f));
    fs.writeFileSync(path.join(dir, 'queue-list.js'), "'use strict';\nthrow new Error('broken on purpose');\n");
    const rel = 'docs/findings/2026-01-05-done.md';
    qcase('Q13', 'hook, valid marker, queue-list.js unloadable: the did-not-load line, no index warning', [
      ...expectHook(qRoot, rel, `post-edit: queue-list.js did not load; ${rel} was not checked.`, path.join(dir, 'post-edit.js')),
      ...expectHook(qRoot, 'docs/operator/2026-03-01-h1.md', 'post-edit: docs/operator/2026-03-01-h1.md is not listed in operator/README.md. Add one line.', path.join(dir, 'post-edit.js')),
    ]);
  }
  // ---------- the entry fields and placement warnings (ADR 0026, 0026-brainstorm-contract.md section 2) ----------
  // Q14's files are clean (no warning); Q15 to Q17 each carry one misplaced entry, line numbers as in
  // the file (frontmatter included). Both roots carry the marker, for the hook case Q18.
  const ENTRY_ROOT = path.join(scratch, 'queue-entries');
  const PLACE_ROOT = path.join(scratch, 'queue-placement');
  const REST = 'Waits: at rest — "not now" (the owner, 2026-02-09)';
  const OFFER_Q = 'Question: offered 2026-02-10 and not answered: record, record at rest, fold into a named file, or no?';
  const SOURCE = 'Source: coordinator (claude-opus-5-5), a triage; offered 2026-02-10, not yet answered by the owner; not sanity-checked.';
  putQ(ENTRY_ROOT, {
    'docs/ideas/README.md': `# Ideas\n\n${MK('ideas')}\n`,
    'docs/ideas/2026-02-09-rest.md': `${fm('date: 2026-02-09\nkind: feature')}\n# Rest one\n\n${REST}\n`,
    'docs/ideas/2026-02-10-offer.md': `${fm('date: 2026-02-10\nkind: feature')}\n# Offer one\n\n${SOURCE}\n\n${OFFER_Q}\nAnswer:\n`,
    'docs/ideas/2026-02-11-offer-answered.md': `${fm('date: 2026-02-11\nkind: feature')}\n# Offer answered\n\n${SOURCE}\n\n${OFFER_Q}\nAnswer: record.\n`,
    'docs/ideas/2026-02-12-entries.md': `${fm('date: 2026-02-12\nkind: feature')}\n# Entries one\n\nBody.\n\n` +
      'Came up again: 2026-02-12, the owner, a spark.\nCame up again: 2026-02-13, a report (claude-opus-5-5), a wave close.\n' +
      'New: 2026-02-14, coordinator (claude-opus-5-5): a narrower scope.\nUse: 2026-02-15, coordinator (claude-opus-5-5): the listing.\n\n' +
      'Plan: build it in one pass.\n',
    'docs/ideas/2026-02-13-fenced.md': `${fm('date: 2026-02-13\nkind: chore')}\n# Fenced one\n\n\`\`\`\nCame up again: x\nNew: x\nUse: x\n\`\`\`\n`,
  });
  const W1 = 'entry below the block (move it above; a line under a blank Answer: reads as the answer)';
  const W2 = 'entry not followed by a blank line or another entry (one physical line; a wrapped line that starts with a block word opens a block)';
  const PLACE = {
    q15: '2026-02-20-below-answer.md', // line 11: a New: under a blank Answer:
    q16: '2026-02-21-wrapped.md', // line 10: a New: wrapping onto a Plan: line, no block before it
    q17: '2026-02-22-rest-wrapped.md', // line 10: under Waits: at rest, a Use: wrapping onto a Plan: line
  };
  putQ(PLACE_ROOT, {
    'docs/ideas/README.md': `# Ideas\n\n${MK('ideas')}\n`,
    [`docs/ideas/${PLACE.q15}`]: `${fm('date: 2026-02-20\nkind: question')}\n# Below answer\n\nQuestion: which shape?\nAnswer:\n\nNew: 2026-02-21, coordinator (claude-opus-5-5): a later angle.\n`,
    [`docs/ideas/${PLACE.q16}`]: `${fm('date: 2026-02-21\nkind: feature')}\n# Wrapped\n\nBody.\n\nNew: 2026-02-22, coordinator (claude-opus-5-5): a scope that runs long and wraps\nPlan: onto a second line that reads as a block.\n`,
    [`docs/ideas/${PLACE.q17}`]: `${fm('date: 2026-02-22\nkind: feature')}\n# Rest wrapped\n\n${REST}\n\nUse: 2026-02-23, coordinator (claude-opus-5-5): a use that runs long and wraps\nPlan: onto a line that reads as a block.\n`,
  });
  const PLACE_WARN = {
    q15: [[11, W1]],
    q16: [[10, W2]],
    q17: [[10, W1], [10, W2]],
  };
  const placeErr = (k) => PLACE_WARN[k].map(([n, t]) => `queue-list: ${PLACE[k]}: line ${n}: ${t}\n`).join('');
  const jsonRows = (r, p) => { try { return JSON.parse(r.out); } catch (e) { p.push(`stdout is not JSON: ${e.message}`); return []; } };
  // Compares the named fields of the row for file; a missing row is a problem.
  const expectRow = (rows, file, want, p) => {
    const row = rows.find((x) => x.file === file);
    if (!row) { p.push(`${file}: no row`); return; }
    for (const [k, v] of Object.entries(want)) if (row[k] !== v) p.push(`${file}: ${k} ${JSON.stringify(row[k])}, expected ${JSON.stringify(v)}`);
  };
  // The ADR 0026 run on the placement root: each case checks its file's row and its own stderr lines.
  const placeCase = (k, want) => {
    const r = ql(PLACE_ROOT, ['ideas', '--json']);
    const p = expectRun(r, { code: 0 });
    expectRow(jsonRows(r, p), PLACE[k], want, p);
    const mine = r.err.split('\n').filter((l) => l.includes(`: ${PLACE[k]}: `)).map((l) => `${l}\n`).join('');
    if (mine !== placeErr(k)) p.push(`stderr for ${PLACE[k]} ${JSON.stringify(mine)}, expected ${JSON.stringify(placeErr(k))}`);
    return { r, p };
  };

  if (selected('Q14')) {
    const r = ql(ENTRY_ROOT, ['ideas', '--json']);
    const p = expectRun(r, { code: 0, err: '' });
    const rows = jsonRows(r, p);
    const fields = ['file', 'kind', 'block', 'rest', 'offered', 'recurrences', 'news', 'uses', 'title'];
    if (rows.length > 0 && JSON.stringify(Object.keys(rows[0])) !== JSON.stringify(fields)) p.push(`fields ${JSON.stringify(Object.keys(rows[0]))}, expected ${JSON.stringify(fields)}`);
    expectRow(rows, '2026-02-09-rest.md', { block: 'waits', rest: true, offered: false }, p);
    expectRow(rows, '2026-02-10-offer.md', { block: 'question', offered: true, rest: false }, p);
    expectRow(rows, '2026-02-11-offer-answered.md', { block: 'answered', offered: true }, p);
    expectRow(rows, '2026-02-12-entries.md', { block: 'plan', recurrences: 2, news: 1, uses: 1 }, p);
    expectRow(rows, '2026-02-13-fenced.md', { block: 'untriaged', recurrences: 0, news: 0, uses: 0 }, p);
    const old = ql(qRoot, ['ideas', '--json']);
    const oldRows = jsonRows(old, p);
    expectRow(oldRows, '2026-02-04-waits.md', { block: 'waits', rest: false }, p);
    expectRow(oldRows, '2026-02-02-question.md', { block: 'question', offered: false }, p);
    expectRow(oldRows, '2026-02-07-foreign.md', { block: '?', rest: false, offered: false }, p);
    p.push(...expectRun(ql(ENTRY_ROOT, ['ideas', '--check']), { code: 0, err: '' }, 'clean --check'));
    p.push(...expectRun(ql(qRoot, ['ideas', '--check']), { code: 1, err: I_ERR }, 'problem --check'));
    qcase('Q14', 'ideas --json: rest, offered and the entry counts; a trigger Waits: and a plain Question: read false; fenced entries count 0; clean files warn nothing; --check as before', p, r.out);
  }
  if (selected('Q15')) {
    const { r, p } = placeCase('q15', { block: 'answered', news: 1 });
    p.push(...expectRun(ql(PLACE_ROOT, ['ideas', '--check']), { code: 0 }, '--check'));
    // A filter hides rows, never warnings: --untriaged keeps no row here, every warning still prints.
    p.push(...expectRun(ql(PLACE_ROOT, ['ideas', '--untriaged']), { code: 0, out: '', err: placeErr('q15') + placeErr('q16') + placeErr('q17') }, '--untriaged'));
    // A problem and a warning in one file (its own root, so the --check above stays 0): exit 1 from
    // the problem alone, the problem line before the warning.
    const mixedRoot = path.join(scratch, 'queue-mixed');
    const mixed = '2026-02-23-mixed.md';
    putQ(mixedRoot, { [`docs/ideas/${mixed}`]: `${fm('date: 2026-02-23\nkind: idea')}\n# Mixed\n\nPlan: x\n\nNew: 2026-02-24, coordinator (claude-opus-5-5): below the block.\n` });
    p.push(...expectRun(ql(mixedRoot, ['ideas', '--check']), { code: 1,
      err: `queue-list: ${mixed}: kind is "idea"; allowed: bug, feature, question, chore\nqueue-list: ${mixed}: line 10: ${W1}\n` }, 'problem and warning'));
    qcase('Q15', 'a New: below a blank Answer: warns W1 with its line; block still answered; --check exit unchanged (0, no problem in the tree); warnings print under --untriaged; beside a problem, the problem line first and --check 1', p, r.out);
  }
  if (selected('Q16')) {
    const { r, p } = placeCase('q16', { block: 'plan', news: 1 });
    qcase('Q16', 'a New: wrapping onto a Plan: line, no block before it: W2 only; block plan', p, r.out);
  }
  if (selected('Q17')) {
    const { r, p } = placeCase('q17', { block: 'plan', rest: false, uses: 1 });
    qcase('Q17', 'under Waits: at rest, a Use: wrapping onto a Plan: line: W1 and W2; block plan, rest false', p, r.out);
  }
  if (selected('Q18')) {
    const hookLine = (k) => PLACE_WARN[k].map(([n, t]) => `post-edit: docs/ideas/${PLACE[k]} line ${n}: ${t}. See the brainstorm skill.`).join('\n');
    qcase('Q18', 'hook, valid marker: the post-edit line per placement warning of the Q15 to Q17 files; the clean Q14 file prints none', [
      ...expectHook(PLACE_ROOT, `docs/ideas/${PLACE.q15}`, hookLine('q15')),
      ...expectHook(PLACE_ROOT, `docs/ideas/${PLACE.q16}`, hookLine('q16')),
      ...expectHook(PLACE_ROOT, `docs/ideas/${PLACE.q17}`, hookLine('q17')),
      ...expectHook(ENTRY_ROOT, 'docs/ideas/2026-02-12-entries.md', null),
    ]);
  }

  // Q19 to Q22 were Q14 to Q17 before ADR 0026, whose contract names Q14 to Q18; same cases, new ids.
  if (selected('Q19')) {
    // A directory cannot be made unreadable portably, so the wrapper stubs fs.readFileSync for one file.
    const root = path.join(scratch, 'queue-unreadable');
    putQ(root, {
      'docs/findings/2026-01-01-open.md': FINDINGS['docs/findings/2026-01-01-open.md'],
      'docs/findings/2026-01-02-locked.md': FINDINGS['docs/findings/2026-01-02-resolved.md'],
    });
    const wrap = path.join(scratch, 'q14-wrap.js');
    fs.writeFileSync(wrap, "'use strict';\nconst fs = require('fs');\nconst real = fs.readFileSync;\n" +
      "fs.readFileSync = function (p, ...a) {\n  if (String(p).endsWith('locked.md')) { const e = new Error('denied'); e.code = 'EACCES'; throw e; }\n  return real.call(this, p, ...a);\n};\n" +
      "process.argv.splice(1, 1, process.argv[2]);\nprocess.argv.splice(2, 1);\nrequire('module')._load(process.argv[1], null, true);\n");
    const s = spawnSync(NODE, [wrap, QL, 'findings'], { cwd: root, encoding: 'utf8', timeout: 30000 });
    qcase('Q19', 'an unreadable file: the others still listed, one unreadable line on stderr, exit 2, no stack trace',
      expectRun({ code: s.status, out: s.stdout || '', err: s.stderr || '' }, { code: 2, out: '2026-01-01-open.md\topen\tOpen one\n', err: 'queue-list: 2026-01-02-locked.md: unreadable (EACCES)\n' }), s.stdout);
  }
  if (selected('Q20')) {
    const root = path.join(scratch, 'queue-crlf');
    putQ(root, {
      'docs/findings/README.md': '# Findings\r\n\r\n' + MK('findings') + '\r\n',
      'docs/findings/2026-01-05-done.md': FINDINGS['docs/findings/2026-01-05-done.md'],
    });
    const rel = 'docs/findings/2026-01-05-done.md';
    qcase('Q20', 'hook, CRLF marker README: the marker is valid, the ? warning shows and no index warning',
      expectHook(root, rel, wouldList(rel, 'status is "done"; allowed: open, resolved, superseded', 'findings')));
  }
  if (selected('Q21')) {
    // A scratch copy of the hooks with no queue-list.js at all.
    const dir = path.join(scratch, 'hooks-q21');
    fs.mkdirSync(dir, { recursive: true });
    for (const f of ['post-edit.js', 'policy.js', 'imports.js']) fs.copyFileSync(path.join(HOOKS, f), path.join(dir, f));
    const rel = 'docs/findings/2026-01-05-done.md';
    qcase('Q21', 'hook, valid marker, queue-list.js deleted: the did-not-load line, no index warning',
      expectHook(qRoot, rel, "post-edit: queue-list.js did not load; " + rel + " was not checked.", path.join(dir, 'post-edit.js')));
  }
  if (selected('Q22')) {
    const root = path.join(scratch, 'queue-answer');
    putQ(root, {
      'docs/ideas/2026-02-01-same-line.md': fm('date: 2026-02-01\nkind: question') + '\n# Same line\n\nQuestion: which? Answer: the first.\n',
      'docs/ideas/2026-02-02-no-answer.md': fm('date: 2026-02-02\nkind: question') + '\n# No answer\n\nQuestion: which shape?\n',
    });
    const r = ql(root, ['ideas']);
    qcase('Q22', 'ideas: Answer: text on the Question: line is no answer, and a Question: with no Answer: line, both read question',
      expectRun(r, { code: 0, out: `2026-02-01-same-line.md\tquestion\tquestion\t${NONE}\tSame line\n2026-02-02-no-answer.md\tquestion\tquestion\t${NONE}\tNo answer\n`, err: '' }), r.out);
  }
}

// ---------- the carry-back fitness check (group CB; ADR 0019, item 8) ----------
// CB1 reads this repository, like F1, O1 and A1, in the ADR 0013 line form: every author and
// committer of `git log main` is in privacy.identities of this repository's policy.json (name and
// address compared as the privacy scan's identity class does) or lifted by privacy.allow (the
// scan's lift key of "name <email>"). Hatchery only: skipped in a project's tree (a hatchery remote or
// a base line, as the template check reads it), since a project's history carries its own identities. A failure names the first such commit, never
// the identity, so the line can be quoted in a report.
if (selected('CB1')) {
  const ROOT = path.resolve(HOOKS, '..', '..');
  const contract = (id, status, rest) => {
    noteGroup(id);
    process.stdout.write(`${status} ${id} ${rest}\n`);
    if (status === 'FAIL') fail++; else if (status === 'SKIP') skipped++; else pass++;
  };
  if (isProjectTree(ROOT)) contract('CB1', 'SKIP', 'identities: hatchery remote or base line');
  else {
    const loaded = require('./policy').load(path.join(HOOKS, 'policy.json'));
    const log = spawnSync('git', ['-C', ROOT, 'log', 'main', '--format=%H%x00%an%x00%ae%x00%cn%x00%ce'],
      { encoding: 'utf8', maxBuffer: 256 * 1024 * 1024 });
    if (loaded.error) contract('CB1', 'FAIL', `identities: .claude/hooks/policy.json does not load (${loaded.error}); lift: fix the policy`);
    else if (log.status !== 0) contract('CB1', 'FAIL', `identities: git log main failed (${(log.stderr || '').trim().split(/\r?\n/)[0] || `exit ${log.status}`})`);
    else {
      const privacy = loaded.policy.privacy || {};
      const key = (s) => s.replace(/\.+$/, '').toLowerCase(); // privacy-scan.js liftKey
      const ids = (privacy.identities || []).map((i) => `${i.name.trim()}\u0000${i.email.trim().toLowerCase()}`);
      const allow = new Set((privacy.allow || []).map(key));
      const ok = (name, email) => ids.includes(`${name.trim()}\u0000${email.trim().toLowerCase()}`) || allow.has(key(`${name} <${email}>`));
      const bad = log.stdout.split('\n').filter(Boolean).map((l) => l.split('\u0000'))
        .filter(([, an, ae, cn, ce]) => !ok(an, ae) || !ok(cn, ce));
      if (bad.length === 0) contract('CB1', 'PASS', 'identities');
      else {
        contract('CB1', 'FAIL', `identities: ${bad.length} commits with an identity outside privacy.identities; lift: privacy.identities (owner) or ADR amendment (architect)`);
        process.stdout.write(`     first: ${bad[0][0]}\n`);
      }
    }
  }
}
// CB1 in a scratch tree with a base line and no hatchery remote: the hooks directory is copied in, a
// base line is written, and the child run of CB1 reads SKIP (the env guard stops it running this case).
if (selected('CB1b') && !process.env.CB1_SCRATCH_CHILD) {
  const dir = fs.mkdtempSync(path.join(scratch, 'cb1-'));
  spawnSync('git', ['-C', dir, 'init', '-q'], { encoding: 'utf8' });
  fs.cpSync(HOOKS, path.join(dir, '.claude', 'hooks'), { recursive: true });
  fs.mkdirSync(path.join(dir, 'docs', 'design', 'decisions'), { recursive: true });
  fs.writeFileSync(path.join(dir, 'docs', 'design', 'decisions', '0001-adopted-from-hatchery.md'),
    '# 0001\n\nHatchery base: 0123456789abcdef0123456789abcdef01234567\n');
  const ran = spawnSync(process.execPath, [path.join(dir, '.claude', 'hooks', 'test-hooks.js'), '--only', 'CB1'],
    { encoding: 'utf8', timeout: 300000, cwd: scratch, env: Object.assign({}, process.env, { CB1_SCRATCH_CHILD: '1' }) });
  const out = (ran.stdout || '').replace(/\r\n/g, '\n');
  report('CB1b', 'a base line and no hatchery remote skips the identity check',
    /^SKIP CB1 identities: hatchery remote or base line$/m.test(out),
    `exit ${ran.status}, stdout ${out.slice(0, 500)}, stderr ${(ran.stderr || '').slice(0, 200)}`);
}

// ---------- the hooks-path fitness line HP1 (group HP; ADR 0039 contract, section 8 item 10) ----------
// HP1 reads this tree in the ADR 0013 line form, like A1 and CB1: the policy's git.hooksPath (null is the off
// switch) against the clone's core.hooksPath, the value git uses. Equal, or the policy names none: PASS. Unset
// or another directory: a WARN line, counted as a pass, never a fail; it names the policy's value, that a
// terminal push from this clone runs no scan and test 2(c) is withheld, and that setting the path is the
// owner's choice per clone; it never prints the clone's own value. Not a work tree, or a policy that does not
// load: SKIP. It writes nothing. The cases below run this harness, copied into a scratch tree, with
// `--only HP1` (as group SK does), under a scratch home and global config. HP2 to HP9 are numbered clear of
// HP1, since a copy run with `--only HP1` would otherwise select them. The WARN line's wording is not
// promised; phrases are marked (phrase).
// HP1 itself: hooksPathCheck(root) gives [status, text] for the tree at root. The policy is root's own
// .claude/hooks/policy.json, loaded as CB1 loads it (never HOOK_POLICY_FILE); the clone's value is the one
// git uses (`git config --type=path --get core.hooksPath`, every scope); both are resolved against the top
// level and compared as spelled (slashes one way, case folded on Windows), or as one directory by stat's
// device and inode where both exist. Reads only; the text never holds the clone's value or a path of it.
function hooksPathCheck(root) {
  const loaded = require('./policy').load(path.join(root, '.claude', 'hooks', 'policy.json'));
  if (loaded.error) return ['SKIP', 'hooks-path: .claude/hooks/policy.json does not load'];
  const want = loaded.policy.git && loaded.policy.git.hooksPath;
  if (want === null || want === undefined) return ['PASS', 'hooks-path'];
  const gitAt = (args) => spawnSync('git', ['-C', root, ...args], { encoding: 'utf8', timeout: 20000, windowsHide: true });
  const top = gitAt(['rev-parse', '--show-toplevel']);
  const t = top.status === 0 ? (top.stdout || '').replace(/\r?\n$/, '') : '';
  if (t === '') return ['SKIP', 'hooks-path: not a git work tree'];
  const got = gitAt(['config', '--type=path', '--get', 'core.hooksPath']);
  const tail = `; the policy's git.hooksPath is ${want}. A terminal push from this clone runs no privacy scan, and git-guard ` +
    'withholds test 2(c) (add, commit, commit-tree or tag beside a push); setting it is the owner\'s choice, per clone (ADR 0039)';
  if (got.status === 1 && (got.stdout || '') === '') return ['WARN', `hooks-path: core.hooksPath is unset in this clone${tail}`];
  if (got.status !== 0) return ['SKIP', 'hooks-path: git config could not be read'];
  const value = (got.stdout || '').replace(/\r?\n$/, '');
  const norm = (p) => { const r = path.resolve(t, p).replace(/\\/g, '/').replace(/\/+$/, ''); return process.platform === 'win32' ? r.toLowerCase() : r; };
  const id = (p) => { try { const s = fs.statSync(path.resolve(t, p), { bigint: true }); return s.isDirectory() && s.ino !== 0n ? `${s.dev}:${s.ino}` : null; } catch (_) { return null; } };
  if (value !== '' && (norm(value) === norm(want) || (id(value) !== null && id(value) === id(want)))) return ['PASS', 'hooks-path'];
  return ['WARN', `hooks-path: core.hooksPath names another directory in this clone${tail}`];
}
{
  if (selected('HP1')) {
    const [status, rest] = hooksPathCheck(path.resolve(HOOKS, '..', '..'));
    noteGroup('HP1');
    process.stdout.write(`${status} HP1 ${rest}\n`);
    if (status === 'FAIL') fail++; else if (status === 'SKIP') skipped++; else pass++;
  }
  const HP_POLICY_VALUE = '.claude/hooks/git';
  const hpTree = (name, o) => {
    const x = Object.assign({ repo: true, policy: JSON.stringify({ git: { hooksPath: HP_POLICY_VALUE } }), local: undefined, global: '' }, o || {});
    const root = path.join(scratch, `hp1-${name}`);
    fs.mkdirSync(path.join(root, '.claude'), { recursive: true });
    fs.cpSync(HOOKS, path.join(root, '.claude', 'hooks'), { recursive: true });
    fs.copyFileSync(path.join(HOOKS, '..', 'statusline.js'), path.join(root, '.claude', 'statusline.js'));
    fs.writeFileSync(path.join(root, '.claude', 'hooks', 'policy.json'), x.policy);
    const home = path.join(scratch, `hp1-home-${name}`);
    fs.mkdirSync(home, { recursive: true });
    const globalFile = path.join(home, 'global.gitconfig');
    fs.writeFileSync(globalFile, x.global);
    const env = envWith({ HOME: home, USERPROFILE: home, XDG_CONFIG_HOME: home, GIT_CONFIG_GLOBAL: globalFile, GIT_CONFIG_NOSYSTEM: '1',
      GIT_CEILING_DIRECTORIES: scratch, HOOK_POLICY_FILE: x.hookPolicyFile, GIT_DIR: undefined, GIT_WORK_TREE: undefined });
    if (x.repo) {
      spawnSync('git', ['init', '-q', root], { encoding: 'utf8', env });
      if (x.local !== undefined) spawnSync('git', ['-C', root, 'config', 'core.hooksPath', x.local === 'abs' ? fwd(path.join(root, '.claude', 'hooks', 'git')) : x.local], { encoding: 'utf8', env });
    }
    return { root, env, home, globalFile };
  };
  const hpChild = (t) => {
    const r = spawnSync(NODE, [path.join(t.root, '.claude', 'hooks', 'test-hooks.js'), '--only', 'HP1'], { encoding: 'utf8', timeout: 300000, env: t.env, cwd: scratch });
    const out = (r.stdout || '').replace(/\r\n/g, '\n');
    const lines = out.split('\n');
    const at = lines.findIndex((l) => /^(PASS|WARN|SKIP|FAIL) HP1 /.test(l));
    // The HP1 report: its first line and the indented lines after it.
    let text = '';
    if (at >= 0) { text = lines[at]; for (let i = at + 1; i < lines.length && /^\s+\S/.test(lines[i]); i++) text += `\n${lines[i]}`; }
    const totals = (/^(\d+) passed, (\d+) failed(?:, (\d+) skipped)?/m.exec(out) || []).slice(1).map((v) => Number(v || 0));
    return { code: r.status, out, first: at >= 0 ? lines[at] : '', text, totals };
  };
  const hpReport = (id, label, check) => { if (selected(id)) { const p = check(); report(id, label, p === true, p); } };
  const noClonePath = (t, c) => ![t.root, fwd(t.root), path.basename(t.root)].some((p) => c.text.includes(p)) || `the report holds a path of the clone: ${c.text}`;

  hpReport('HP2', 'HP1 on this tree: one PASS, WARN or SKIP line (never FAIL), exit 0, no path of this clone in it', () => {
    const r = spawnSync(NODE, [__filename, '--only', 'HP1'], { encoding: 'utf8', timeout: 300000, cwd: scratch });
    const out = (r.stdout || '').replace(/\r\n/g, '\n');
    const lines = out.split('\n').filter((l) => /^(PASS|WARN|SKIP|FAIL) HP1 /.test(l));
    const root = path.resolve(HOOKS, '..', '..');
    return (r.status === 0 && lines.length === 1 && /^(PASS|WARN|SKIP) HP1 hooks-path/.test(lines[0]) && !out.includes(root) && !out.includes(fwd(root)) && /^groups: .*\bHP\b/m.test(out)) ||
      `exit ${r.status}, stdout ${out.slice(0, 500)}, stderr ${(r.stderr || '').slice(0, 200)}`;
  });
  hpReport('HP3a', 'the policy names no hooks path (null): PASS HP1 hooks-path, even where the clone has none', () => {
    const t = hpTree('null-unset', { policy: JSON.stringify({ git: { hooksPath: null } }) });
    const c = hpChild(t);
    return (c.code === 0 && c.first === 'PASS HP1 hooks-path') || `exit ${c.code}: ${c.out.slice(0, 400)}`;
  });
  hpReport('HP3b', 'the policy names none (null) and the clone sets another directory: still PASS', () => {
    const t = hpTree('null-set', { policy: JSON.stringify({ git: { hooksPath: null } }), local: 'elsewhere/hooks' });
    const c = hpChild(t);
    return (c.code === 0 && c.first === 'PASS HP1 hooks-path') || `exit ${c.code}: ${c.out.slice(0, 400)}`;
  });
  hpReport('HP4a', 'the policy names a path and core.hooksPath is unset: WARN naming "core.hooksPath is unset in this clone", then the policy\'s value, 2(c) withheld, the owner\'s choice (phrase)', () => {
    const t = hpTree('unset', {});
    const c = hpChild(t);
    return (c.code === 0 && c.first.startsWith('WARN HP1 hooks-path: core.hooksPath is unset in this clone') && c.text.includes(HP_POLICY_VALUE) && /2\(c\)/.test(c.text) &&
      /owner/i.test(c.text) && /scan/i.test(c.text) && noClonePath(t, c) === true) || `exit ${c.code}: ${c.text || c.out.slice(0, 400)}`;
  });
  hpReport('HP4b', 'WARN is counted as a pass: the child run reports 1 passed, 0 failed and exits 0', () => {
    const c = hpChild(hpTree('unset-count', {}));
    return (c.code === 0 && /^WARN HP1 /.test(c.first) && c.totals[0] === 1 && c.totals[1] === 0 && c.totals[2] === 0) || `exit ${c.code}, totals ${JSON.stringify(c.totals)}: ${c.out.slice(0, 400)}`;
  });
  hpReport('HP5a', 'the clone sets the policy\'s value: PASS HP1 hooks-path', () => {
    const c = hpChild(hpTree('equal', { local: HP_POLICY_VALUE }));
    return (c.code === 0 && c.first === 'PASS HP1 hooks-path') || `exit ${c.code}: ${c.out.slice(0, 400)}`;
  });
  hpReport('HP5b', 'the clone sets the same directory by an absolute path: PASS (both resolved against the top level)', () => {
    const c = hpChild(hpTree('equal-abs', { local: 'abs' }));
    return (c.code === 0 && c.first === 'PASS HP1 hooks-path') || `exit ${c.code}: ${c.text || c.out.slice(0, 400)}`;
  });
  hpReport('HP6', 'the clone sets another directory: WARN naming "names another directory" and the policy\'s value; the report holds no path of the clone and not the clone\'s own value (phrase)', () => {
    const t = hpTree('other', { local: 'zz-other-hooks/dir' });
    const c = hpChild(t);
    return (c.code === 0 && c.first.startsWith('WARN HP1 hooks-path:') && /names another directory/.test(c.text) && c.text.includes(HP_POLICY_VALUE) && !c.text.includes('zz-other-hooks') &&
      noClonePath(t, c) === true) || `exit ${c.code}: ${c.text || c.out.slice(0, 400)}`;
  });
  hpReport('HP7', 'core.hooksPath set in the global scope only, to the policy\'s value: the value git uses is read, PASS', () => {
    const c = hpChild(hpTree('global', { global: `[core]\n\thooksPath = ${HP_POLICY_VALUE}\n` }));
    return (c.code === 0 && c.first === 'PASS HP1 hooks-path') || `exit ${c.code}: ${c.text || c.out.slice(0, 400)}`;
  });
  hpReport('HP8a', 'not a work tree: SKIP HP1 hooks-path with the reason, exit 0, counted as skipped', () => {
    const c = hpChild(hpTree('no-repo', { repo: false }));
    return (c.code === 0 && /^SKIP HP1 hooks-path: \S/.test(c.first) && c.totals[0] === 0 && c.totals[1] === 0 && c.totals[2] === 1) || `exit ${c.code}, totals ${JSON.stringify(c.totals)}: ${c.out.slice(0, 400)}`;
  });
  hpReport('HP8b', 'a policy that does not load: SKIP HP1 hooks-path with the reason, exit 0', () => {
    const c = hpChild(hpTree('bad-policy', { policy: '{not json', local: HP_POLICY_VALUE }));
    return (c.code === 0 && /^SKIP HP1 hooks-path: \S/.test(c.first)) || `exit ${c.code}: ${c.out.slice(0, 400)}`;
  });
  hpReport('HP9a', 'HP1 reads the tree\'s own policy, never HOOK_POLICY_FILE: a variable naming a policy with another path changes nothing', () => {
    const other = scratchPolicy('hp1-other', { git: { hooksPath: 'somewhere/else' } });
    const c = hpChild(hpTree('env-policy', { local: HP_POLICY_VALUE, hookPolicyFile: other }));
    return (c.code === 0 && c.first === 'PASS HP1 hooks-path') || `exit ${c.code}: ${c.text || c.out.slice(0, 400)}`;
  });
  hpReport('HP9b', 'HP1 writes nothing: the clone\'s config and the global config are byte for byte what they were, drift or not', () => {
    for (const [name, o] of [['bytes-unset', {}], ['bytes-other', { local: 'zz-other' }], ['bytes-equal', { local: HP_POLICY_VALUE, global: '[user]\n\tname = hp\n' }]]) {
      const t = hpTree(name, o);
      const read = () => [path.join(t.root, '.git', 'config'), t.globalFile].map((f) => fs.readFileSync(f));
      const before = read();
      const c = hpChild(t);
      if (!/^(PASS|WARN) HP1 /.test(c.first)) return `${name}: HP1 printed no PASS or WARN line: ${c.out.slice(0, 200)}`;
      const after = read();
      if (!before.every((b, i) => b.equals(after[i]))) return `${name}: a config file changed`;
    }
    return true;
  });
}

// ---------- policy files themselves ----------
// The repository's own policy.json (whatever the project chose) and the examples must load; the
// Hatchery fixture must equal the loader's defaults, since an absent file means those.
{
  const { load, DEFAULTS } = require('./policy');
  const files = [['LIVE01', 'this repository\'s policy.json loads (or is absent)', path.join(HOOKS, 'policy.json')],
    ['LIVE02', 'policy.examples/task-branches.json loads', POLICIES.taskBranches],
    ['LIVE03', 'policy.examples/single-branch.json loads', POLICIES.singleBranch],
    ['LIVE04', 'policy.examples/per-meter.json loads', POLICIES.perMeter]];
  for (const [id, label, file] of files) {
    if (!selected(id)) continue;
    const r = load(file);
    report(id, label, r.error === null, r.error);
  }
  if (selected('LIVE04')) {
    const merged = load(POLICIES.hatchery).policy;
    const strip = (p) => JSON.stringify(Object.assign({}, p, { usage: Object.assign({}, p.usage, { holdAdvice: '', denyAdvice: '' }) }));
    report('LIVE04', 'the Hatchery fixture equals the loader defaults', strip(merged) === strip(DEFAULTS), `fixture ${strip(merged)} vs defaults ${strip(DEFAULTS)}`);
  }
  // The debug CLI prints git.integrate: null keys when absent (they take git.commit's), the example's values when set.
  for (const [id, file, want] of [['LIVE05', POLICIES.none, { subagents: null, protectedBranches: null }],
    ['LIVE06', POLICIES.taskBranches, { subagents: 'any', protectedBranches: [] }]]) {
    if (!selected(id)) continue;
    const r = spawnSync(NODE, [path.join(HOOKS, 'policy.js'), file], { encoding: 'utf8', timeout: 30000 });
    let got = null;
    try { got = JSON.parse(r.stdout.slice(r.stdout.indexOf('\n') + 1)).git.integrate; } catch (_) { /* not printed */ }
    report(id, `policy.js prints git.integrate for ${id === 'LIVE05' ? 'an absent file' : 'policy.examples/task-branches.json'}`,
      r.status === 0 && JSON.stringify(got) === JSON.stringify(want), `exit ${r.status}, integrate ${JSON.stringify(got)}, want ${JSON.stringify(want)}`, r.stdout);
  }

  // git.refusals (ADR 0039, P2; 0039-outcomes-contract.md section 10): the level, broad, balanced or
  // strict, balanced when absent; any other value, or a non-string, is a malformed policy.
  for (const lv of ['broad', 'balanced', 'strict']) {
    const id = `LV0${["broad","balanced","strict"].indexOf(lv)+1}`;
    if (!selected(id)) continue;
    const r = load(scratchPolicy(`lv-${lv}`, { git: { refusals: lv } }));
    report(id, `policy.js loads git.refusals "${lv}" and reads it back`, r.error === null && r.policy.git.refusals === lv, `error ${r.error}, got ${JSON.stringify(r.policy.git.refusals)}`);
  }
  if (selected('LV04')) {
    const r = load(POLICIES.none);
    report('LV04', 'an absent file reads git.refusals as "balanced"', r.error === null && DEFAULTS.git.refusals === 'balanced' && r.policy.git.refusals === 'balanced',
      `DEFAULTS ${JSON.stringify(DEFAULTS.git.refusals)}, loaded ${JSON.stringify(r.policy.git.refusals)}`);
  }
  if (selected('LV05')) {
    const r = load(POLICIES.hatchery);
    report('LV05', 'a file that gives no git.refusals reads it as "balanced"', r.error === null && r.policy.git.refusals === 'balanced', `error ${r.error}, got ${JSON.stringify(r.policy.git.refusals)}`);
  }
  for (const [id, label, v] of [['LV06', 'an unknown string', 'lenient'], ['LV07', 'a wrong-case level', 'Strict'], ['LV08', 'a boolean', true],
    ['LV09', 'null', null], ['LV10', 'a number', 1], ['LV11', 'an empty string', '']]) {
    if (!selected(id)) continue;
    const r = load(scratchPolicy(id.toLowerCase(), { git: { refusals: v } }));
    report(id, `policy.js refuses git.refusals as ${label}, naming the key`, typeof r.error === 'string' && r.error.includes('git.refusals has the wrong type or value'), `error ${JSON.stringify(r.error)}`);
  }
  // policy.schema.json records the key as policy.js --schema prints it, default "balanced" (PS1 compares
  // every key; this one pins the new key's entry by name).
  if (selected('LV12')) {
    let detail = '';
    let ok = false;
    try {
      const rec = JSON.parse(fs.readFileSync(path.join(HOOKS, 'policy.schema.json'), 'utf8')).keys['git.refusals'];
      const cur = require('./policy').schemaKeys()['git.refusals'];
      ok = !!rec && !!cur && rec.default === 'balanced' && cur.default === 'balanced' && rec.type === cur.type;
      detail = `recorded ${JSON.stringify(rec)}, --schema ${JSON.stringify(cur)}`;
    } catch (e) { detail = e.message; }
    report('LV12', 'policy.schema.json records git.refusals with default "balanced", as --schema prints it', ok, detail);
  }
  // The printer shows the level, whether defaulted or given.
  for (const [id, file, want] of [['LV13', POLICIES.none, 'balanced'], ['LV14', scratchPolicy('lv-print', { git: { refusals: 'strict' } }), 'strict']]) {
    if (!selected(id)) continue;
    const r = spawnSync(NODE, [path.join(HOOKS, 'policy.js'), file], { encoding: 'utf8', timeout: 30000 });
    let got = null;
    try { got = JSON.parse(r.stdout.slice(r.stdout.indexOf('\n') + 1)).git.refusals; } catch (_) { /* not printed */ }
    report(id, `policy.js prints git.refusals ${want}`, r.status === 0 && got === want, `exit ${r.status}, refusals ${JSON.stringify(got)}, want ${JSON.stringify(want)}`, r.stdout);
  }
  // loadSection's carve-out reads git.refusals only from a git object: a git value that is not one
  // (a number, an array, null) is no level and no error, the privacy section still read; a level there is given back.
  if (selected('LV15')) {
    const { loadSection } = require('./policy');
    const bad = [];
    for (const g of [5, [], null, 'strict']) {
      const r = loadSection(scratchPolicy(`lv-git-${JSON.stringify(g).replace(/\W/g, '') || 'x'}`, { git: g, privacy: { allow: ['example'] } }), 'privacy');
      if (r.error !== null || r.refusals !== undefined || !r.section || JSON.stringify(r.section.allow) !== '["example"]') bad.push(`git ${JSON.stringify(g)}: ${JSON.stringify(r)}`);
    }
    const ok = loadSection(scratchPolicy('lv-git-obj', { git: { refusals: 'broad' }, privacy: { allow: ['example'] } }), 'privacy');
    if (ok.error !== null || ok.refusals !== 'broad') bad.push(`git { refusals: "broad" }: ${JSON.stringify(ok)}`);
    report('LV15', 'loadSection: a git value that is not an object reads as no level and no error; git.refusals in a git object is given back', bad.length === 0, bad.join('; '));
  }
}

// ---------- the policy-schema compatibility check (group PS; ADR 0013, ADR 0025 item 12, 0025-lead-contract.md section 2) ----------
// PS1 reads this repository's .claude/hooks/policy.schema.json against `policy.js --schema` and
// prints the ADR 0013 line form, PASS PS1 schema or FAIL PS1 schema: <problems>; <lift>, after
// checking the comparison itself on altered copies of the schema (a self-test failure is a FAIL).
// PS2 loads every file in policy.examples/ and the fixture pre-0025.json (every key of the schema as
// it stood before ADR 0025, none at its base value) and reads each value back; PS3 runs the gate
// under that fixture, a lead's payload against the same payload without agent_id.
{
  const { load, schemaKeys } = require('./policy');
  const LIFT = 'a promised key (ADR 0013); lift: an ADR with a Migration table, then regenerate policy.schema.json in that commit';
  // recorded and current are { "<dotted key>": { type, default } }; one problem per key.
  const schemaProblems = (recorded, current) => {
    const out = [];
    for (const k of Object.keys(recorded)) {
      const c = current[k];
      if (!c) out.push(`${k} removed`);
      else if (c.type !== recorded[k].type) out.push(`${k} retyped`);
      else if (c.type !== 'text' && JSON.stringify(c.default) !== JSON.stringify(recorded[k].default)) out.push(`${k} default changed`);
    }
    for (const k of Object.keys(current)) if (!Object.prototype.hasOwnProperty.call(recorded, k)) out.push(`${k} not recorded`);
    return out;
  };
  const psLine = (problems) => (problems.length ? `FAIL PS1 schema: ${problems.join(', ')}; ${LIFT}` : 'PASS PS1 schema');
  if (selected('PS1')) {
    let got;
    try {
      const r = spawnSync(NODE, [path.join(HOOKS, 'policy.js'), '--schema'], { encoding: 'utf8', timeout: 30000 });
      if (r.status !== 0) throw new Error(`policy.js --schema exited ${r.status} (${(r.stderr || '').trim()})`);
      const current = JSON.parse(r.stdout);
      // Each altered value is derived from the current one, so no change to a base value or a type can
      // make an alteration equal the schema it tests.
      const alt = (fn) => { const c = JSON.parse(JSON.stringify(current)); fn(c); return c; };
      const hold = current['usage.hold'];
      const otherType = hold.type === 'seconds' ? 'percent' : 'seconds';
      const otherHold = hold.default === 1 ? 2 : 1;
      const textKey = Object.keys(current).find((k) => current[k].type === 'text'); // a text default is not compared
      const selfTest = [
        [alt((c) => { c['usage.gone'] = { type: 'percent', default: 1 }; }), `FAIL PS1 schema: usage.gone removed; ${LIFT}`],
        [alt((c) => { c['usage.hold'].type = otherType; }), `FAIL PS1 schema: usage.hold retyped; ${LIFT}`],
        [alt((c) => { c['usage.hold'].default = otherHold; }), `FAIL PS1 schema: usage.hold default changed; ${LIFT}`],
        ...(textKey ? [[alt((c) => { c[textKey].default = `${c[textKey].default} (reworded)`; }), 'PASS PS1 schema']] : []),
        [alt((c) => { delete c['usage.finishAgents']; }), `FAIL PS1 schema: usage.finishAgents not recorded; ${LIFT}`],
      ];
      const wrong = selfTest.map(([rec, want]) => [psLine(schemaProblems(rec, current)), want]).find(([g, w]) => g !== w);
      if (wrong) throw new Error(`the check's self-test gave ${JSON.stringify(wrong[0])}, expected ${JSON.stringify(wrong[1])}`);
      let file;
      try { file = JSON.parse(fs.readFileSync(path.join(HOOKS, 'policy.schema.json'), 'utf8')); } catch (e) { throw new Error(`.claude/hooks/policy.schema.json does not read (${e.code || e.message})`); }
      if (!file || typeof file.keys !== 'object' || file.keys === null || Array.isArray(file.keys)) throw new Error('.claude/hooks/policy.schema.json has no "keys" object');
      got = psLine(schemaProblems(file.keys, current));
    } catch (e) { got = `FAIL PS1 schema: ${e.message}`; }
    process.stdout.write(`${got}\n`);
    if (got.startsWith('PASS')) pass++; else fail++;
    noteGroup('PS1');
  }

  // Every key of the schema before ADR 0025, none at its base value (the gate's fiveHour hold of 52
  // puts 55 at HOLD, 97 at its deny line; the pool runs node and exits 3, never a program on PATH).
  const PRE_0025 = {
    git: {
      commit: { subagents: ['runner', 'tester'], protectedBranches: ['main'] },
      integrate: { subagents: 'any', protectedBranches: [] },
      push: { subagents: ['pusher', 'runner'], branches: ['main', 'task/*'], mainSession: false, forceWithLease: ['task/*'] },
      branchDelete: { branches: ['task/*'], requireMergedPr: true },
      hooksPath: '.githooks',
    },
    usage: {
      hold: 40, deny: 98, fiveHour: { hold: 52, deny: 97 }, sevenDay: { hold: 45, deny: 96 },
      staleSeconds: 3600, whenStale: 'deny', overrideEnv: 'PS_TEST_OVERRIDE',
      pool: { command: [NODE, '-e', 'process.exit(3)'], timeoutSeconds: 20 },
      holdAdvice: 'Hold: finish what runs, then report.', denyAdvice: 'Stop: commit and end the turn.',
    },
    edit: { capExempt: ['docs/legacy/*'], anchorExempt: ['docs/history/*'], formatters: { '.js': ['prettier', '--write'] } },
    update: { exclude: ['README.md'] },
    privacy: { allow: ['user', 'example'], identities: [{ name: 'Example Owner', email: 'owner@example.invalid' }] },
  };
  const ADDED_0025 = ['usage.fiveHour.finish', 'usage.sevenDay.finish', 'usage.finishAgents'];
  // Keys added after ADR 0025: not in the schema the fixture stands for, so not in want either.
  const ADDED_SINCE = ['git.refusals'];
  const preFile = path.join(scratch, 'pre-0025.json');
  fs.writeFileSync(preFile, JSON.stringify(PRE_0025));
  // The leaves a file gives ("$" keys aside), dotted; a pool, an identity list or formatters are one leaf each.
  const leaves = (o, at, out) => {
    for (const k of Object.keys(o)) {
      if (k.startsWith('$')) continue;
      const where = at ? `${at}.${k}` : k;
      if (o[k] && typeof o[k] === 'object' && !Array.isArray(o[k]) && !['usage.pool', 'edit.formatters'].includes(where)) leaves(o[k], where, out);
      else out[where] = o[k];
    }
    return out;
  };
  const leafOf = (obj, key) => key.split('.').reduce((v, k) => (v && typeof v === 'object' ? v[k] : undefined), obj);
  // A value read back: equal, but for the pool's timeoutSeconds, which the loader fills in.
  const backAs = (key, given, loaded) => (key === 'usage.pool' && given && given.timeoutSeconds === undefined
    ? JSON.stringify(given.command) === JSON.stringify(loaded && loaded.command) : JSON.stringify(given) === JSON.stringify(loaded));
  if (selected('PS2')) {
    const p = [];
    const keys = schemaKeys();
    const want = Object.keys(keys).filter((k) => !ADDED_0025.includes(k) && !ADDED_SINCE.includes(k)).sort();
    const given = leaves(PRE_0025, '', {});
    if (JSON.stringify(Object.keys(given).sort()) !== JSON.stringify(want)) p.push(`pre-0025.json gives ${Object.keys(given).sort().join(' ')}, the schema before ADR 0025 has ${want.join(' ')}`);
    for (const k of Object.keys(given)) if (JSON.stringify(given[k]) === JSON.stringify(keys[k] && keys[k].default)) p.push(`pre-0025.json: ${k} is its base value`);
    const exDir = path.join(HOOKS, 'policy.examples');
    const files = fs.readdirSync(exDir).filter((n) => n.endsWith('.json')).sort().map((n) => [`policy.examples/${n}`, path.join(exDir, n)]);
    for (const [name, file] of [...files, ['pre-0025.json', preFile]]) {
      const r = load(file);
      if (r.error) { p.push(`${name}: ${r.error}`); continue; }
      const raw = JSON.parse(fs.readFileSync(file, 'utf8'));
      for (const [k, v] of Object.entries(leaves(raw, '', {}))) if (!backAs(k, v, leafOf(r.policy, k))) p.push(`${name}: ${k} read back as ${JSON.stringify(leafOf(r.policy, k))}`);
    }
    report('PS2', `every file in policy.examples/ and pre-0025.json (every pre-0025 key, none at its base value) loads with no error and reads each value back`, p.length === 0, p.join('; '));
  }
  if (selected('PS3')) {
    const p = [];
    fs.rmSync(grantDir, { recursive: true, force: true });
    fs.rmSync(ovFile, { force: true });
    const outcomes = [];
    for (const five of [45, 55, 99]) {
      fs.rmSync(stateDir, { recursive: true, force: true });
      fs.mkdirSync(stateDir, { recursive: true });
      fs.writeFileSync(stateFile, JSON.stringify(fresh(five, 10)));
      const env = gateEnv({ HOOK_POLICY_FILE: preFile, CLAUDE_PROJECT_DIR: ufTree, PS_TEST_OVERRIDE: undefined });
      const base = { tool_name: 'Agent', tool_input: { subagent_type: 'coder', prompt: 'x' } };
      const asLead = run('usage-gate', gateInput(Object.assign({ agent_id: 'a1', agent_type: 'wave-lead' }, base)), env);
      const asOther = run('usage-gate', gateInput(Object.assign({ agent_type: 'wave-lead' }, base)), env);
      const show = (r) => JSON.stringify([r.code, r.stdout, r.stderr]);
      if (show(asLead) !== show(asOther)) p.push(`5h ${five}: lead ${show(asLead)}, without agent_id ${show(asOther)}`);
      const d = parseDecision(asLead.stdout);
      outcomes.push(!d ? 'allow' : d.reason.includes('Hold: finish what runs') ? 'hold' : d.reason.includes('Stop: commit') ? 'deny line' : 'other');
    }
    if (outcomes.join(',') !== 'allow,hold,deny line') p.push(`outcomes ${outcomes.join(',')}, expected allow,hold,deny line`);
    report('PS3', 'under pre-0025.json the gate answers a lead as the same payload without agent_id, at 5h 45, 55 and 99 (allow, HOLD, the deny line)', p.length === 0, p.join('; '));
  }
}

// ---------- settings.json: every command finds its script from any directory (groups H, HS, SL) ----------
// Claude Code runs a command hook and the status line in the session's current directory, which
// follows `cd`; a command such as `node .claude/hooks/git-guard.js` then fails with MODULE_NOT_FOUND
// from a subfolder, and git-guard's onFailure "block" stops every later shell call (seen downstream on
// 2026-10-14). So every command names its script through ${CLAUDE_PROJECT_DIR}, the directory the
// session started in, in either form Claude Code knows (https://code.claude.com/docs/en/hooks):
// exec form ("command" and "args": no shell, the placeholder substituted into each as plain text) or
// shell form (the string run by Git Bash on Windows, by PowerShell when Git Bash is absent or the
// hook's "shell" is "powershell", by sh -c elsewhere, with CLAUDE_PROJECT_DIR in the environment).
// These cases read the repository's own .claude/settings.json and .claude/statusline.js and run each
// command the way Claude Code does, from a subfolder that has no .claude/: against this checkout
// (H01..) and against a copy of the hooks under a project path with a space in it (HS..). H00 is the
// control: the relative form from the same subfolder does not find its script. H99: the base's three
// hooks are all named. A repository without a readable .claude/settings.json skips the group.
{
  const ROOT = path.resolve(HOOKS, '..', '..');
  let settings = null;
  try { settings = JSON.parse(fs.readFileSync(path.join(ROOT, '.claude', 'settings.json'), 'utf8')); } catch (_) { /* absent or unreadable */ }
  if (settings === null) {
    if (selected('H')) { skipped++; noteGroup('H00'); process.stdout.write('SKIP H .claude/settings.json is absent or not JSON\n'); }
  } else {
    const sub = path.join(scratch, 'elsewhere', 'out', 'sub');
    fs.mkdirSync(sub, { recursive: true });
    const hHome = path.join(scratch, 'hook-home');
    fs.mkdirSync(path.join(hHome, '.claude'), { recursive: true });
    const spaced = path.join(scratch, 'project dir');
    fs.mkdirSync(path.join(spaced, '.claude'), { recursive: true });
    fs.cpSync(HOOKS, path.join(spaced, '.claude', 'hooks'), { recursive: true });
    // The shells a command string can run in, the one Claude Code picks by default first. Git Bash gets
    // the directory with forward slashes; under PowerShell Claude Code rewrites ${CLAUDE_PROJECT_DIR} to
    // ${env:CLAUDE_PROJECT_DIR}.
    const shells = [];
    if (process.platform === 'win32') {
      const bash = [process.env.CLAUDE_CODE_GIT_BASH_PATH, 'C:\\Program Files\\Git\\bin\\bash.exe', 'C:\\Program Files (x86)\\Git\\bin\\bash.exe']
        .find((p) => p && fs.existsSync(p));
      if (bash) shells.push({ name: 'Git Bash', exe: bash, argv: (c) => ['-c', c], dir: (d) => d.replace(/\\/g, '/'), cmd: (c) => c });
      shells.push({ name: 'PowerShell', exe: 'powershell.exe', argv: (c) => ['-NoProfile', '-NonInteractive', '-Command', c], dir: (d) => d,
        cmd: (c) => c.split('${CLAUDE_PROJECT_DIR}').join('${env:CLAUDE_PROJECT_DIR}') });
    } else {
      shells.push({ name: 'sh', exe: '/bin/sh', argv: (c) => ['-c', c], dir: (d) => d, cmd: (c) => c });
    }
    const shellFor = (h) => (h.shell === 'powershell' && shells.find((s) => s.name === 'PowerShell')) || shells[0];
    const hooks = [];
    for (const [event, groups] of Object.entries(settings.hooks || {})) {
      for (const g of groups) for (const h of g.hooks || []) if (h.type === 'command') hooks.push({ event, matcher: g.matcher || '', h });
    }
    const inputFor = (event, matcher, projectDir) => {
      const tool = matcher.split('|')[0] || 'Bash';
      if (event === 'PostToolUse') {
        return { hook_event_name: event, tool_name: tool, cwd: sub, tool_input: { file_path: path.join(sub, 'note.txt') } };
      }
      if (tool === 'Bash' || tool === 'PowerShell') {
        return { hook_event_name: event, tool_name: tool, cwd: repoTask, tool_input: { command: 'git status' } };
      }
      return { hook_event_name: event, tool_name: tool, cwd: projectDir, tool_input: {} };
    };
    const subst = (s, projectDir) => String(s).split('${CLAUDE_PROJECT_DIR}').join(projectDir);
    // One hook command as Claude Code runs it, from cwd: exec form spawned with the placeholder
    // substituted, shell form through its shell with CLAUDE_PROJECT_DIR in the environment.
    function runHook(h, stdin, projectDir, cwd) {
      const exec = Array.isArray(h.args);
      const shell = exec ? null : shellFor(h);
      const env = envWith({ HOME: hHome, USERPROFILE: hHome, CLAUDE_PROJECT_DIR: shell ? shell.dir(projectDir) : projectDir,
        GIT_GUARD_MERGED: 'task/T1', HOOK_POLICY_FILE: undefined, POST_EDIT_FORMATTERS_JSON: undefined });
      const r = exec
        ? spawnSync(subst(h.command, projectDir), h.args.map((a) => subst(a, projectDir)), { input: stdin, encoding: 'utf8', timeout: 30000, cwd, env })
        : spawnSync(shell.exe, shell.argv(shell.cmd(h.command)), { input: stdin, encoding: 'utf8', timeout: 30000, cwd, env });
      return { code: r.status, stdout: r.stdout || '', stderr: r.stderr || (r.error ? String(r.error) : ''), form: exec ? 'exec form' : shell.name };
    }
    const missing = (r) => /MODULE_NOT_FOUND|Cannot find module/.test(r.stderr);
    const PLACEHOLDER = /\$\{?CLAUDE_PROJECT_DIR\b/;
    if (selected('H00')) {
      const r = runHook({ command: NODE, args: ['.claude/hooks/git-guard.js'] }, JSON.stringify(inputFor('PreToolUse', 'Bash', ROOT)), ROOT, sub);
      report('H00', 'control: the relative form `node .claude/hooks/git-guard.js` from a subfolder -> MODULE_NOT_FOUND', r.code !== 0 && missing(r),
        `exit ${r.code}, stderr ${r.stderr.trim().slice(0, 200)}`);
    }
    let n = 0;
    for (const { event, matcher, h } of hooks) {
      n++;
      const words = [h.command, ...(Array.isArray(h.args) ? h.args : [])];
      const script = words.join(' ').replace(/["']/g, '').replace(/^.*[\\/]/, '');
      for (const [prefix, projectDir, where] of [['H', ROOT, 'this checkout'], ['HS', spaced, 'a project path with a space']]) {
        const id = `${prefix}${String(n).padStart(2, '0')}`;
        if (!selected(id)) continue;
        const r = runHook(h, JSON.stringify(inputFor(event, matcher, projectDir)), projectDir, sub);
        const placeholder = words.some((w) => PLACEHOLDER.test(String(w)));
        const ok = r.code === 0 && !missing(r) && r.stdout === '' && placeholder;
        report(id, `settings.json ${event} ${matcher} ${script} (${r.form}) run from a subfolder (${where}) finds its script and allows`, ok,
          (placeholder ? '' : 'the command does not name its script through ${CLAUDE_PROJECT_DIR}; ') +
            `exit ${r.code}, stderr ${r.stderr.trim().slice(0, 300)}`, r.stdout);
      }
    }
    if (selected('H99')) {
      const named = hooks.map(({ h }) => [h.command, ...(Array.isArray(h.args) ? h.args : [])].join(' ').replace(/\\/g, '/'));
      const absent = ['usage-gate.js', 'git-guard.js', 'post-edit.js'].filter((s) => !named.some((c) => c.includes(`.claude/hooks/${s}`)));
      report('H99', 'settings.json runs the base\'s three hooks (usage-gate, git-guard, post-edit)', absent.length === 0, `not named: ${absent.join(', ')}`);
    }

    // The status line. Its settings have no exec form (type, command, padding, refreshInterval), so the
    // command runs through a shell in the session's current directory, with CLAUDE_PROJECT_DIR in its
    // environment. SL00 is the control (the relative command from a subfolder writes nothing); SL01..
    // run settings.json's command from a subfolder, with a captured stdin, through each shell present,
    // here and under a path with a space: the line is printed and the session file under usage-state/
    // written (ADR 0011). A settings.json without a command status line skips SL01...
    const slCommand = settings.statusLine && settings.statusLine.type === 'command' ? settings.statusLine.command || '' : '';
    if (fs.existsSync(path.join(ROOT, '.claude', 'statusline.js'))) {
      fs.copyFileSync(path.join(ROOT, '.claude', 'statusline.js'), path.join(spaced, '.claude', 'statusline.js'));
    }
    let slRuns = 0;
    function runStatusLine(command, shell, projectDir) {
      const home = path.join(scratch, `sl-shell-home-${++slRuns}`);
      fs.mkdirSync(path.join(home, '.claude'), { recursive: true });
      const r = spawnSync(shell.exe, shell.argv(shell.cmd(command)), { input: rl(22, 33), encoding: 'utf8', timeout: 60000, cwd: sub,
        env: envWith({ HOME: home, USERPROFILE: home, HOOK_POLICY_FILE: POLICIES.hatchery, CLAUDE_PROJECT_DIR: shell.dir(projectDir) }) });
      let file = null;
      try { file = JSON.parse(fs.readFileSync(path.join(home, '.claude', 'usage-state', `${SL_SID}.json`), 'utf8')); } catch (_) { /* not written */ }
      return { code: r.status, stdout: (r.stdout || '').trim(), stderr: r.stderr || (r.error ? String(r.error) : ''), file };
    }
    if (selected('SL00')) {
      const r = runStatusLine('node .claude/statusline.js', shells[0], ROOT);
      report('SL00', `control: the relative status line \`node .claude/statusline.js\` from a subfolder (${shells[0].name}) writes nothing`,
        r.file === null && r.stdout === '', `exit ${r.code}, file ${JSON.stringify(r.file)}, line ${r.stdout}`);
    }
    if (slCommand === '') {
      if (selected('SL01')) { skipped++; noteGroup('SL01'); process.stdout.write('SKIP SL01 settings.json has no command status line\n'); }
    } else {
      let k = 0;
      for (const shell of shells) {
        for (const [projectDir, where] of [[ROOT, 'this checkout'], [spaced, 'a project path with a space']]) {
          const id = `SL${String(++k).padStart(2, '0')}`;
          if (!selected(id)) continue;
          const r = runStatusLine(slCommand, shell, projectDir);
          const named = slCommand.includes('${CLAUDE_PROJECT_DIR}');
          const ok = named && r.code === 0 && r.stdout.includes('5h 22%') && !!r.file && r.file.five_hour.used_percentage === 22;
          report(id, `settings.json status line from a subfolder through ${shell.name} (${where}) prints and writes usage-state/<session_id>.json`, ok,
            (named ? '' : 'the command does not name its script as "${CLAUDE_PROJECT_DIR}/...", the form both shells read; ') +
              `exit ${r.code}, file ${JSON.stringify(r.file)}, stderr ${r.stderr.trim().slice(0, 300)}`, r.stdout);
        }
      }
    }
  }
}

// ---------- the skips of groups WK, UB and F1 in a tree that lacks the skills (group SK) ----------
// Each case runs this harness, copied, in a scratch tree: hooks and statusline.js only, with a base line
// (a project) or without (read as the base), and optionally an old update skill that lacks the reader step.
{
  const SK_IDS = ['SK01', 'SK02', 'SK03', 'SK04', 'SK05', 'SK06', 'SK07'];
  if (SK_IDS.some(selected)) {
    const OLD_UPDATE = '# update-from-hatchery\n\nAn older text, written before the reader existed.\n';
    const tree = (name, { project, update }) => {
      const root = path.join(scratch, `sk-${name}`);
      fs.mkdirSync(path.join(root, '.claude'), { recursive: true });
      spawnSync('git', ['init', '-q', root], { encoding: 'utf8' }); // so no enclosing repository's remotes are read
      fs.cpSync(HOOKS, path.join(root, '.claude', 'hooks'), { recursive: true });
      fs.copyFileSync(path.join(HOOKS, '..', 'statusline.js'), path.join(root, '.claude', 'statusline.js'));
      if (project) {
        fs.mkdirSync(path.join(root, 'docs', 'design', 'decisions'), { recursive: true });
        fs.writeFileSync(path.join(root, 'docs', 'design', 'decisions', '0001-adopted-from-hatchery.md'),
          '# 0001. Adopted from Hatchery\n\nHatchery base: 0123456789abcdef0123456789abcdef01234567\n');
      }
      if (update) {
        fs.mkdirSync(path.join(root, '.claude', 'skills', 'update-from-hatchery'), { recursive: true });
        fs.writeFileSync(path.join(root, '.claude', 'skills', 'update-from-hatchery', 'SKILL.md'), OLD_UPDATE);
      }
      return root;
    };
    const child = (root, only) => {
      const r = spawnSync(NODE, [path.join(root, '.claude', 'hooks', 'test-hooks.js'), '--only', only], { encoding: 'utf8', timeout: 300000 });
      return { code: r.status, out: (r.stdout || '').replace(/\r\n/g, '\n') };
    };
    const lines = (out, word) => out.split('\n').filter((l) => l.startsWith(`${word} `)).map((l) => l.split(' ')[1]);
    const totals = (out) => (/^(\d+) passed, (\d+) failed(?:, (\d+) skipped)?/m.exec(out) || []).slice(1).map((x) => Number(x || 0));
    const bare = { project: true };
    const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
    if (selected('SK01')) {
      const r = child(tree('wk', bare), 'WK');
      const want = Array.from({ length: 15 }, (_, i) => `WK${String(i + 1).padStart(2, '0')}`);
      report('SK01', 'a tree without the skills: WK01 to WK15 all SKIP, none fails, exit 0',
        r.code === 0 && same(lines(r.out, 'SKIP'), want) && same(totals(r.out), [0, 0, 15]), `exit ${r.code}`, r.out);
    }
    if (selected('SK02')) {
      const r = child(tree('ub', { project: true, update: true }), 'UB1');
      report('SK02', 'a project without the skills and with its own update skill lacking the reader step: UB15, UB16, UB17 and UB19 SKIP (UB17 naming the reader), the cases that read no skill pass, exit 0',
        r.code === 0 && same(lines(r.out, 'SKIP'), ['UB15', 'UB16', 'UB17', 'UB19']) && lines(r.out, 'FAIL').length === 0 && lines(r.out, 'PASS').length === 6
          && /^SKIP UB17 \.claude\/skills\/update-from-hatchery\/SKILL\.md lacks node \.claude\/hooks\/update-branch-state\.js/m.test(r.out), `exit ${r.code}`, r.out);
    }
    if (selected('SK03')) {
      const r = child(tree('wk15p', { project: true, update: true }), 'WK15');
      report('SK03', 'a project with its own update skill lacking the reader step: WK15 SKIPs naming the file', r.code === 0
        && /^SKIP WK15 \.claude\/skills\/update-from-hatchery\/SKILL\.md lacks node \.claude\/hooks\/update-branch-state\.js/m.test(r.out), `exit ${r.code}`, r.out);
    }
    if (selected('SK04')) {
      const r = child(tree('ub17b', { update: true }), 'UB17');
      report('SK04', 'the base (no hatchery remote, no base line) with an update skill lacking the reader step: UB17 FAILs', r.code === 1
        && same(lines(r.out, 'FAIL'), ['UB17']), `exit ${r.code}`, r.out);
    }
    if (selected('SK05')) {
      const r = child(tree('wk15b', { update: true }), 'WK15');
      report('SK05', 'the base with an update skill lacking the reader step: WK15 FAILs', r.code === 1 && same(lines(r.out, 'FAIL'), ['WK15']), `exit ${r.code}`, r.out);
    }
    if (selected('SK07')) {
      const t = tree('base', {});
      const a = child(t, 'WK01');
      const b = child(t, 'UB15');
      report('SK07', 'the base without the skills: WK01 and UB15 FAIL, naming the absent file',
        a.code === 1 && same(lines(a.out, 'FAIL'), ['WK01']) && b.code === 1 && same(lines(b.out, 'FAIL'), ['UB15'])
          && /workshop\/check\.js is absent/.test(a.out) && /push-to-downstream\/SKILL\.md is absent/.test(b.out), `exits ${a.code} ${b.code}`, a.out + b.out);
    }
    if (selected('SK06')) {
      const r = child(tree('deps', bare), 'deps');
      report('SK06', 'a tree without .claude/skills/workshop/: F1 passes', r.code === 0 && /^PASS F1 deps$/m.test(r.out), `exit ${r.code}`, r.out);
    }
  }
}

// ---------- the harness's own command line ----------
if (selected('CLI01')) {
  const r = spawnSync(NODE, [__filename, '--only', 'nosuch'], { encoding: 'utf8', timeout: 60000 });
  report('CLI01', '--only that selects no case -> exit 2, usage line', r.status === 2 && r.stderr === 'test-hooks: --only nosuch selects no case\n',
    `exit ${r.status}, stderr ${JSON.stringify(r.stderr)}`, r.stdout);
}

if (opt.keep) process.stdout.write(`scratch tree kept at ${scratch}\n`);
else fs.rmSync(scratch, { recursive: true, force: true });

if (opt.only && pass + fail + skipped === 0) {
  process.stderr.write(`test-hooks: --only ${opt.only} selects no case\n`);
  process.exit(2);
}

process.stdout.write(`\ngroups: ${[...groups].join(' ')}\n${pass} passed, ${fail} failed, ${skipped ? `${skipped} skipped, ` : ''}${pass + fail + skipped} total\n`);
process.exit(fail > 0 ? 1 : 0);
