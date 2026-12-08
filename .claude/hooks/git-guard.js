#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// PreToolUse hook for the Bash and PowerShell tools ("onFailure": "block" in .claude/settings.json).
// Denies destructive git commands and hook bypasses for every caller, and limits who commits,
// pushes and deletes branches by the project's policy (.claude/hooks/policy.json, read through
// policy.js). The main session (no agent_type) is limited only where the policy says so. Rule 20
// reads what every push sends through privacy-scan.js (ADR 0018), required inside that rule only.
// Spec: docs/hatchery/decisions/0002-hook-specs.md section 1; policy: ADR 0006; rules 19 and 20 and
// the deny log: ADR 0035 and its sibling 0035-guard-tests.md.
// Test harness: node .claude/hooks/test-hooks.js
// Deny log: node .claude/hooks/git-guard.js --denials [--json] [--days <n>] (30 by default) prints a
// count per rule and test (a privacy-scan CLI line under privacy-scan <mode> <test>, ADR 0036 item 7),
// then the lines; --denials --prune <days> drops older lines. With an
// argument the script is that CLI and reads no stdin.
//
// Allow: exit 0, no stdout. Deny: exit 0 with permissionDecision "deny" JSON, then one line appended
// to <home>/.claude/git-guard-denials.jsonl (or the file HOOK_DENY_LOG names): the rule, the test, the
// subcommand and a hash of the line, never its text; a failed write is dropped.
// Its own failure (unparseable input, an exception, a missing module): exit 2 with the reason on
// stderr, which blocks with or without onFailure. A malformed policy file denies every git command.
'use strict';

function fail(e) {
  const msg = e && e.message ? e.message : String(e);
  process.stderr.write(`git-guard: internal error (${msg}); command not run. Fix the hook or ask the user to run it.\n`);
  process.exit(2);
}
process.on('uncaughtException', fail);

const fs = require('fs');
const path = require('path');
const { spawnSync } = require('child_process');
const { parse, SUBST } = require('./shell-parse');
const { load, loadSection, matches, integrateLimits, DEFAULTS } = require('./policy');

// git options that come before the subcommand and take a separate value (git.c handle_options;
// --super-prefix is gone from git since 2.42 and kept here as harmless).
const GLOBAL_OPTS_WITH_VALUE = new Set([
  '-C', '-c', '--git-dir', '--work-tree', '--namespace', '--config-env', '--super-prefix',
  '--attr-source', '--shallow-file',
]);
// git options that come before the subcommand and take no value. git matches global options
// exactly, so any other word starting with - before the subcommand is one this guard does not
// know: it is read both ways, as a flag and as taking the next word, and every reading is judged,
// so an option a newer git adds cannot hide the subcommand (globalReadings).
const GLOBAL_FLAGS = new Set([
  '-p', '--paginate', '-P', '--no-pager', '--no-lazy-fetch', '--no-replace-objects', '--bare',
  '--literal-pathspecs', '--no-literal-pathspecs', '--glob-pathspecs', '--noglob-pathspecs',
  '--icase-pathspecs', '--no-optional-locks', '--no-advice', '--exec-path', '--html-path', '--man-path',
  '--info-path', '-h', '--help', '-v', '--version',
]);
// More readings than this of one git word's options (they grow like Fibonacci numbers with the
// count of unknown options in a row) fail closed: the git word is read as one the guard cannot see.
const MAX_READINGS = 64;
// Per subcommand, the options that take a value: short letters, and long names taking the next
// word. Their values are dropped from args, so a message such as -m "-n" is not read as a flag.
const VALUE_OPTS = {
  commit: ['mFCct', ['--message', '--file', '--author', '--date', '--template', '--reuse-message',
    '--reedit-message', '--fixup', '--squash', '--cleanup', '--trailer', '--pathspec-from-file']],
  push: ['o', ['--push-option', '--repo', '--receive-pack', '--exec']],
  'send-pack': ['', ['--receive-pack', '--exec']],
  branch: ['u', ['--set-upstream-to', '--contains', '--no-contains', '--points-at', '--format', '--sort']],
  checkout: ['bB', ['--orphan']],
  switch: ['cC', ['--orphan', '--create', '--force-create']],
  restore: ['s', ['--source']],
  clean: ['e', ['--exclude']],
  stash: ['m', ['--message']],
  merge: ['msXF', ['--message', '--strategy', '--strategy-option', '--file']],
  rebase: ['xsX', ['--exec', '--onto', '--strategy', '--strategy-option']],
  worktree: ['bB', ['--reason']],
  config: ['f', ['--file', '--blob', '--type', '--default', '--comment']],
  replay: ['', ['--onto', '--advance', '--revert', '--ref', '--ref-action']],
};
// Per subcommand, the long flags the rules look for. git accepts any unambiguous prefix of a long
// option, from one letter after the dashes (--h for --hard, --m for push --mirror), so every prefix
// reads as every option it starts; an ambiguous one is an error in git, so over-matching costs nothing.
const GUARDED_LONG = {
  push: ['--force', '--force-with-lease', '--force-if-includes', '--delete', '--mirror', '--prune',
    '--no-verify', '--all', '--branches', '--tags', '--follow-tags', '--dry-run'],
  'send-pack': ['--force', '--mirror', '--all'],
  reset: ['--hard', '--merge', '--soft', '--mixed', '--keep'],
  clean: ['--dry-run', '--force'],
  checkout: ['--force'],
  switch: ['--force', '--discard-changes'],
  restore: ['--staged', '--worktree'],
  branch: ['--delete', '--force', '--move', '--copy'],
  rebase: ['--interactive', '--no-verify', '--abort', '--quit'],
  commit: ['--no-verify'],
  merge: ['--no-verify', '--abort', '--quit'],
  pull: ['--no-verify'],
  am: ['--no-verify', '--abort', '--quit'],
  'cherry-pick': ['--abort', '--quit'],
  revert: ['--abort', '--quit'],
  worktree: ['--force'],
  config: ['--unset', '--unset-all', '--remove-section', '--get', '--get-all', '--list'],
};
// Subcommands that create commits (rule 4), and those whose arguments must be visible (rule 19).
// Of them, the three that integrate another branch are judged by git.integrate (integrateLimits).
// replay writes commits and is judged by git.commit; the refs it moves are rule 12's.
const COMMIT_SUBS = new Set(['commit', 'merge', 'pull', 'cherry-pick', 'revert', 'am', 'rebase', 'replay']);
const INTEGRATE_SUBS = new Set(['pull', 'merge', 'rebase']);
const DESTRUCTIVE = new Set(['push', 'send-pack', 'reset', 'checkout', 'switch', 'restore', 'clean', 'branch',
  'worktree', 'stash', 'config', 'reflog', ...COMMIT_SUBS]);
// Words that run their arguments (or stdin) as a script. When one appears, quoted text in the same
// command line is read as commands too.
const RUNNERS = new Set(['sh', 'bash', 'zsh', 'dash', 'ksh', 'fish', 'pwsh', 'powershell', 'cmd', 'wsl',
  'eval', 'iex', 'invoke-expression', 'invoke-command', 'start-process', 'saps', 'xargs', 'source', '.']);
// Commands that run their arguments as another command; a runner after one of them still runs.
const WRAPPERS = new Set(['sudo', 'command', 'exec', 'time', 'nohup', 'env', 'nice', 'timeout', 'xargs',
  'start-process', 'saps', 'start', 'call', '!']);
// Words that may precede a command without making it an argument.
const PREFIX_WORDS = new Set(['sudo', 'command', 'exec', 'time', 'nohup', 'env', 'nice', '!', 'then', 'do',
  'else', 'if', 'elif', 'while', 'until']);
const NOTE = ' git-guard reads the command line, not what runs: it counted this git word as a command because' +
  ' it is unquoted or sits in text handed to a shell. If nothing here runs git, tell the user it is a false positive.';

const isGit = (w) => /(^|[\/\\])git(\.exe)?$/i.test(w);
const isEnvAssign = (w) => /^[A-Za-z_][A-Za-z0-9_]*=/.test(w);
const base = (w) => w.replace(/^.*[\/\\]/, '').replace(/\.exe$/i, '').toLowerCase();
// A git word that is a path (/usr/bin/git, <dir>/git) is read as git only when the word after it is
// an option or a git subcommand; otherwise it is a file name (cat <dir>/git, ls "$R/.claude/hooks/git"
// "$X"). Where it stands does not matter, so timeout 10 /usr/bin/git push -f is still git. A bare git
// word keeps counting anywhere, so unquoted text that names it is still read as a command.
const GIT_SUBCOMMANDS = new Set(('add am annotate apply archive bisect blame branch bugreport bundle cat-file check-attr ' +
  'check-ignore check-mailmap check-ref-format checkout checkout-index cherry cherry-pick citool clean clone column commit ' +
  'commit-graph commit-tree config count-objects credential describe diagnose diff diff-files diff-index diff-tree difftool ' +
  'fast-export fast-import fetch fetch-pack filter-branch filter-repo fmt-merge-msg for-each-ref for-each-repo format-patch ' +
  'fsck gc get-tar-commit-id grep gui hash-object help hook index-pack init instaweb interpret-trailers lfs log ls-files ' +
  'ls-remote ls-tree mailinfo mailsplit maintenance merge merge-base merge-file merge-index merge-tree mergetool mktag mktree ' +
  'multi-pack-index mv name-rev notes p4 pack-objects pack-redundant pack-refs patch-id prune prune-packed pull push ' +
  'range-diff read-tree rebase receive-pack reflog refs remote repack replace replay request-pull rerere reset restore ' +
  'rev-list rev-parse revert rm scalar send-email send-pack shortlog show show-branch show-index show-ref sparse-checkout ' +
  'stash status stripspace submodule svn switch symbolic-ref tag unpack-file unpack-objects update-index update-ref ' +
  'update-server-info upload-archive upload-pack var verify-commit verify-pack verify-tag version whatchanged worktree ' +
  'write-tree').split(' '));
const pathGitRuns = (next) => next !== undefined && (next.startsWith('-') || GIT_SUBCOMMANDS.has(next));
const isRunner = (w) => RUNNERS.has(base(w)) || /scriptblock\]::create/i.test(w);
// A word that makes text into a script or runs it: [scriptblock]::Create, and a method ending
// .AddScript, .InvokeScript, .NewScriptBlock or .ExpandString (which runs the $(...) in its text).
// A runner wherever it stands in its command (ADR 0035, sibling 2).
const SCRIPT_MAKER = (w) => /scriptblock\]::create$|\.(addscript|invokescript|newscriptblock|expandstring)$/i.test(w);
// A command that runs text: a runner as its command word or after a wrapper (sudo bash -c, xargs sh
// -c, Start-Process powershell), a script-block maker anywhere in it, PowerShell's dot operator, or
// an env with a split string (envRuns), since what it runs (env -S 'sh -e') can read other text. As
// a plain argument a runner is only a word.
function runsText(c) {
  if (c.dot || c.words.some(SCRIPT_MAKER) || envRuns(c).length > 0) return true;
  let k = 0;
  while (k < c.words.length && isEnvAssign(c.words[k])) k++;
  if (k >= c.words.length) return false;
  if (isRunner(c.words[k])) return true;
  return WRAPPERS.has(base(c.words[k])) && c.words.slice(k + 1).some(isRunner);
}
const has = (args, ...flags) => args.some((a) => flags.includes(a));
const positionals = (args) => args.filter((a) => !a.startsWith('-'));
const refName = (r) => r.replace(/^refs\/heads\//, '');

// Normalises a subcommand's arguments: short clusters become single flags (-nm x is -n -m),
// abbreviated long options become the options they start, and option values are dropped (kept
// in values, keyed by option, the last one; every lists them all, so -x a -x b keeps both). opaque
// is true when a kept argument holds an expansion.
function normalize(sub, rest, opq) {
  const [shortV, longV] = VALUE_OPTS[sub] || ['', []];
  const known = (GUARDED_LONG[sub] || []).concat(longV);
  const args = [];
  const values = {};
  const every = {};
  const keep = (o, v) => { values[o] = v; (every[o] = every[o] || []).push(v); };
  let opaque = false;
  for (let k = 0; k < rest.length; k++) {
    const a = rest[k];
    if (a === '--') {
      args.push(...rest.slice(k));
      opaque = opaque || opq.slice(k).some(Boolean);
      break;
    }
    if (/^-[A-Za-z0-9]/.test(a)) {
      // A short cluster: letters until a value-taking one, whose value is the rest or the next word.
      let c = 1;
      for (; c < a.length && /[A-Za-z0-9]/.test(a[c]); c++) {
        args.push(`-${a[c]}`);
        if (shortV.includes(a[c])) {
          if (c === a.length - 1) { keep(`-${a[c]}`, rest[k + 1]); k++; } else keep(`-${a[c]}`, a.slice(c + 1));
          c = a.length + 1;
          break;
        }
      }
      if (c === a.length) continue;
      if (c < a.length) { args.push(a); opaque = opaque || opq[k]; }
      continue;
    }
    if (a.startsWith('--') && a.length > 2) {
      const at = k;
      const eq = a.indexOf('=');
      const name = eq < 0 ? a : a.slice(0, eq);
      const tail = eq < 0 ? '' : a.slice(eq);
      const full = known.includes(name) ? [name] : known.filter((o) => o.startsWith(name));
      const names = full.length > 0 ? full : [name];
      for (const f of names) args.push(f + tail);
      const takesValue = names.some((f) => longV.includes(f));
      if (takesValue) { keep(names[0], eq < 0 ? rest[k + 1] : tail.slice(1)); if (eq < 0) k++; }
      // An expansion in --name=value counts only when the option itself is hidden.
      if (opq[at] && !(eq > 0 && /^--[A-Za-z0-9-]+$/.test(name))) opaque = true;
      continue;
    }
    args.push(a);
    opaque = opaque || opq[k];
  }
  return { args, values, every, opaque };
}

// Resolves a cd or -C target against dir; Git Bash /c/... becomes C:/... on Windows.
function resolveDir(dir, rel) {
  if (!rel || rel.includes(SUBST)) return dir;
  const p = rel.replace(/^~(?=$|[\/\\])/, process.env.HOME || process.env.USERPROFILE || '~');
  return path.resolve(dir, process.platform === 'win32' ? p.replace(/^\/([a-zA-Z])(\/|$)/, '$1:/') : p);
}

// True when a pathspec covers the whole tree: ".", "./.", "*", ":/", ":(top)", "sub/..", "..".
function isWholeTree(p) {
  const q = p.replace(/\\/g, '/').replace(/^:(\/|\([^)]*\))/, '');
  const stack = [];
  for (const seg of q.split('/')) {
    if (seg === '' || seg === '.') continue;
    if (seg === '..') { if (stack.length === 0) return true; stack.pop(); } else stack.push(seg);
  }
  return stack.length === 0 || (stack.length === 1 && stack[0] === '*');
}

// The ways the options after the git word at i can be read: [{ j, globals, dir, hidden, split }], j
// the index of the subcommand (w.length when there is none). One reading unless an option is
// unknown (neither table, no =), which forks: a flag, and an option taking the next word. split is
// true when a word read as an option's value is an expansion, which the shell may split into
// several words, the subcommand among them. null past MAX_READINGS; the walk stops there.
function globalReadings(w, o, i, dir) {
  const out = [];
  const full = () => out.length > MAX_READINGS;
  const walk = (j, globals, d, hidden, split) => {
    while (!full() && j < w.length && w[j].startsWith('-')) {
      if (GLOBAL_OPTS_WITH_VALUE.has(w[j])) {
        globals.push([w[j], w[j + 1] || '']);
        if (w[j] === '-C') d = resolveDir(d, w[j + 1]);
        if ((w[j] === '-c' || w[j] === '--config-env') && o[j + 1]) hidden = true;
        if (o[j + 1]) split = true;
        j += 2;
        continue;
      }
      const eq = w[j].indexOf('=');
      if (eq < 0 && !GLOBAL_FLAGS.has(w[j]) && j + 1 < w.length) {
        // The unknown option takes a value.
        walk(j + 2, globals.concat([[w[j], w[j + 1]]]), d, hidden, split || !!o[j + 1]);
        if (full()) return;
      }
      globals.push(eq > 0 ? [w[j].slice(0, eq), w[j].slice(eq + 1)] : [w[j], null]);
      if (w[j].startsWith('--config-env') && o[j]) hidden = true;
      j++;
    }
    if (!full()) out.push({ j, globals, dir: d, hidden, split });
  };
  walk(i + 1, [], dir, false, false);
  return full() ? null : out;
}

// The git invocations in one simple command: { sub, args, values, every, opaque, globals, dir, first,
// text, seq, at, writes }. A git word whose options read more than one way gives one invocation per
// reading; seq (the command's place in the line) and at (the index of its git word) key the readings
// of one word together (rule 20 counts words). writes: the command redirects its output to a file or
// pipes it into a command that runs text (rule 20's read-only test).
function invocations(cmd, dir) {
  const w = cmd.words;
  const o = cmd.opaque || w.map(() => false);
  const out = [];
  const writes = Boolean(cmd.writes || (cmd.pipeInto && runsText(cmd.pipeInto)));
  const seq = cmd.seq;
  for (let i = 0; i < w.length; i++) {
    if (!isGit(w[i]) || (/[\/\\]/.test(w[i]) && !pathGitRuns(w[i + 1]))) continue;
    const lead = w.slice(0, i);
    const viaXargs = lead.some((x) => base(x) === 'xargs'); // xargs appends arguments the reader never sees
    const first = !cmd.fromData && lead.every((x) => isEnvAssign(x) || PREFIX_WORDS.has(x));
    const readings = globalReadings(w, o, i, dir);
    if (readings === null) {
      out.push({ sub: SUBST, args: [], values: {}, every: {}, opaque: true, globals: [], dir, text: cmd.text, seq, at: i, first, capped: true });
      continue;
    }
    for (const { j, globals, dir: d, hidden, split } of readings) {
      if (j >= w.length) {
        // No subcommand in sight: xargs may append one, and an option's value that is an expansion
        // may split into one (git -C $V --hard).
        if (viaXargs || split) out.push({ sub: SUBST, args: [], values: {}, every: {}, opaque: true, globals, dir: d, text: cmd.text, seq, at: i, first: viaXargs ? false : first });
        continue;
      }
      const n = normalize(w[j], w.slice(j + 1), o.slice(j + 1));
      // Variables prefixed to this command (rule 20 passes the repository and config ones to its git).
      const leadEnv = {};
      lead.forEach((x, k) => { const m = /^([A-Za-z_][A-Za-z0-9_]*)=(.*)$/s.exec(x); if (m) leadEnv[m[1].toUpperCase()] = o[k] ? SUBST : m[2]; });
      out.push({
        sub: o[j] ? SUBST : w[j], args: n.args, values: n.values, every: n.every, opaque: n.opaque || hidden || viaXargs,
        globals, dir: d, text: cmd.text, seq, at: i, leadEnv, first, writes,
      });
    }
  }
  return out;
}

// Current branch of the repository at dir, or null when unreadable ("HEAD" when detached).
const branchCache = new Map();
function currentBranch(dir) {
  if (!branchCache.has(dir)) {
    const r = spawnSync('git', ['-C', dir, 'rev-parse', '--abbrev-ref', 'HEAD'], { encoding: 'utf8', timeout: 5000 });
    branchCache.set(dir, !r.error && r.status === 0 ? r.stdout.trim() || null : null);
  }
  return branchCache.get(dir);
}

const isPush = (sub) => sub === 'push' || sub === 'send-pack';
// The branches a push updates: { refs, all, unknown }. No refspec pushes the current branch.
function pushTargets(inv) {
  const words = [];
  let all = false;
  for (const a of inv.args) {
    if (has([a], '--all', '--branches', '--tags', '--mirror', '--follow-tags')) all = true;
    else if (!a.startsWith('-')) words.push(a);
  }
  const refs = [];
  let unknown = false;
  const here = () => {
    const b = currentBranch(inv.dir);
    if (!b || b === 'HEAD') unknown = true; else refs.push(b);
  };
  if (words.length <= 1) here();
  for (const s of words.slice(1)) {
    const spec = s.replace(/^\+/, '');
    const dst = spec.includes(':') ? spec.slice(spec.indexOf(':') + 1) : spec;
    if (dst === '') continue; // a deletion, rule 2
    if (dst === 'HEAD') here(); else refs.push(refName(dst));
  }
  return { refs, all, unknown };
}
const within = (t, patterns) => !t.all && !t.unknown && t.refs.length > 0 && t.refs.every((r) => matches(patterns, r));

// Remote branches a push deletes (--delete arguments or :ref).
function pushDeletions(inv) {
  const del = has(inv.args, '--delete', '-d');
  return positionals(inv.args).slice(1)
    .filter((w) => del || (w.startsWith(':') && w.length > 1))
    .map((w) => refName(w.replace(/^:/, '')));
}

// True when GitHub shows a merged pull request from this branch. Fails closed (false) when gh is
// missing, offline or not logged in. Test seam: GIT_GUARD_MERGED, comma-separated branch names,
// replaces the gh call (test-hooks.js sets it; unset in normal use).
const mergedCache = new Map();
function mergedOnGitHub(branch, dir) {
  if (process.env.GIT_GUARD_MERGED !== undefined) return process.env.GIT_GUARD_MERGED.split(',').map((x) => x.trim()).includes(branch);
  if (!mergedCache.has(branch)) {
    let merged = false;
    try {
      const r = spawnSync('gh', ['pr', 'list', '--head', branch, '--state', 'merged', '--json', 'number', '--limit', '1'],
        { cwd: dir, encoding: 'utf8', timeout: 20000 });
      if (!r.error && r.status === 0) { const l = JSON.parse(r.stdout || '[]'); merged = Array.isArray(l) && l.length > 0; }
    } catch (_) { merged = false; }
    mergedCache.set(branch, merged);
  }
  return mergedCache.get(branch);
}

// Rules 2 and 9: deletion is allowed only when every branch matches git.branchDelete.branches
// and, when the policy asks, GitHub shows its pull request merged. Returns false (allow) or a deny.
function deletable(names, dir, { policy }) {
  const d = policy.git.branchDelete;
  if (d.branches.length === 0) return true;
  if (names.length > 0 && names.every((b) => matches(d.branches, b) && (!d.requireMergedPr || mergedOnGitHub(b, dir)))) return false;
  return `Only branches matching ${d.branches.join(', ')} are deleted` +
    `${d.requireMergedPr ? ', and only after GitHub shows their pull request merged; a failed or pending merge keeps the branch' : ''}.`;
}

// Rule 20 (ADR 0018). Environment variables a push's own repository and config come from, passed
// to the scan's git.
const REPO_ENV = /^(GIT_DIR|GIT_WORK_TREE|GIT_CONFIG_COUNT|GIT_CONFIG_KEY_\d+|GIT_CONFIG_VALUE_\d+)$/;
// Other variables that move where git finds a repository's parts. The scan's git is not given them,
// so a push line that sets one is judged by privacyFor: the guard's own repository keeps its section,
// another repository is refused.
const REPO_LOCATE = /^GIT_(COMMON_DIR|OBJECT_DIRECTORY|ALTERNATE_OBJECT_DIRECTORIES|INDEX_FILE|NAMESPACE|CEILING_DIRECTORIES|DISCOVERY_ACROSS_FILESYSTEM)$/i;

// The repository and config a push invocation acts on, as the scan's context { dir, pre, env, key,
// locates }, or { error } (a reason that reads after "cannot "). pre carries its --git-dir,
// --work-tree, -c and --config-env; env the REPO_ENV variables (and those a --config-env names)
// exported earlier in the line (inv.shellEnv) or prefixed to it (inv.leadEnv); locates is true when
// those set a REPO_LOCATE variable.
function gitContext(inv) {
  if (inv.envUnresolved) return { error: 'follow how the line sets GIT_DIR, GIT_WORK_TREE or another repository variable' };
  const pre = [];
  const named = new Set();
  for (const [o, v] of inv.globals) {
    if (!['--git-dir', '--work-tree', '-c', '--config-env'].includes(o)) continue;
    if (!v || v.includes(SUBST)) return { error: `see the value of ${o}` };
    if (o === '-c') pre.push('-c', v); else pre.push(`${o}=${v}`);
    if (o === '--config-env' && v.includes('=')) named.add(v.slice(v.indexOf('=') + 1).toUpperCase());
  }
  const extra = {};
  let locates = false;
  for (const [k, v] of Object.entries(Object.assign({}, inv.shellEnv || {}, inv.leadEnv || {}))) {
    if (REPO_LOCATE.test(k)) locates = true;
    if (!REPO_ENV.test(k) && !named.has(k)) continue;
    if (v.includes(SUBST)) return { error: `see the value of ${k}` };
    extra[k] = v;
  }
  const env = Object.keys(extra).length ? Object.assign({}, process.env, extra) : undefined;
  return { dir: inv.dir, pre, env, key: JSON.stringify([inv.dir, pre, extra]), locates };
}

// A directory's identity, "dev:ino" from stat, or null (unreadable, not a directory, or a file
// system that reports no inode). Every spelling of one directory (a drive path and its UNC share, a
// symlink, a short name, another case) has the same one, so directories are compared by it, never
// by path.
function dirId(p) {
  try {
    const s = fs.statSync(p, { bigint: true });
    return s.isDirectory() && s.ino !== 0n ? `${s.dev}:${s.ino}` : null;
  } catch (_) { return null; }
}
// One rev-parse answer for the repository at g, or null (not a repository, or no work tree).
function revParse(scan, g, ...args) {
  const r = scan.gitRead(g, ['rev-parse', ...args]);
  const t = r.ok ? r.out.trim() : '';
  return t === '' ? null : t;
}
const commonDir = (scan, g) => revParse(scan, g, '--path-format=absolute', '--git-common-dir');
// Two paths name one directory by spelling: resolved, slashes one way, case folded on Windows. Used
// only where dirId has no answer.
const normPath = (p) => { const r = path.resolve(p).replace(/\\/g, '/').replace(/\/+$/, ''); return process.platform === 'win32' ? r.toLowerCase() : r; };
const samePath = (a, b) => normPath(a) === normPath(b);
// A context for dir alone: no global options, and none of git's repository variables.
function plainContext(dir) {
  const env = Object.assign({}, process.env);
  for (const k of Object.keys(env)) if (/^GIT_(DIR|WORK_TREE)$/i.test(k) || REPO_LOCATE.test(k)) delete env[k];
  return { dir, pre: [], env };
}
// The privacy section a push is scanned with: { privacy, from } or { error }. The repository is its
// git common dir (with the push's own --git-dir, --work-tree and environment), never its work tree,
// compared by dirId, so a worktree of this guard's own repository however its gitdir is spelled, or
// its commits pushed through another work tree, is this repository and takes the loaded policy's
// section, a line that sets a REPO_LOCATE variable included. Every other push fails closed unless its
// own policy can be established: when either common dir has no identity, their paths are compared
// instead (normPath), equal paths being this repository and different ones an error (the push cannot
// be shown to be this repository's); so is a push in another repository whose line sets a
// REPO_LOCATE variable (the scan's git would not see it) or whose work tree is not its own (a plain
// rev-parse at that top-level must name the top-level itself and the same common dir: not a
// --work-tree subdirectory or parent, nor a repository without a work tree). That repository's
// top-level holding .claude/hooks/policy.json: scanned under that file's privacy section alone
// (from: that file), as a session started there loads it: the base defaults with the keys that
// section sets (loadSection reads the section only, its other keys unread), so nothing of the
// guard's allow or identities reaches that push. That section malformed or the file unreadable is an
// error naming it; no file there keeps the guard's own section (the row's limit).
const NOT_OWN_TOP = 'confirm the pushed repository\'s own top-level (a --work-tree, or a work tree, that is not its own); ' +
  'push it with git -C <its top-level> and no --work-tree';
function privacyFor(scan, g, policy) {
  const own = { privacy: policy.privacy, from: null };
  const pushed = commonDir(scan, g);
  const mine = commonDir(scan, plainContext(path.resolve(__dirname, '..', '..')));
  const pushedId = pushed === null ? null : dirId(pushed);
  const mineId = mine === null ? null : dirId(mine);
  if (pushedId === null || mineId === null) {
    // No inode to compare (or unreadable): the paths decide, and only an equal pair is this repository.
    if (pushed !== null && mine !== null && samePath(pushed, mine)) return own;
    return { error: 'identify the pushed repository (its git common dir, or this repository\'s, has no readable identity and the paths differ), so its own policy cannot be established' };
  }
  if (pushedId === mineId) return own;
  if (g.locates) {
    return { error: 'establish the pushed repository\'s own policy: the line sets a repository-locating variable (GIT_INDEX_FILE, ' +
      'GIT_COMMON_DIR and the like) on a push of another repository; push it with git -C <its top-level> and none of them' };
  }
  const top = revParse(scan, g, '--show-toplevel');
  const topId = top === null ? null : dirId(top);
  if (topId === null) return { error: NOT_OWN_TOP };
  const plainTop = revParse(scan, plainContext(top), '--show-toplevel');
  if (plainTop === null || dirId(plainTop) !== topId) return { error: NOT_OWN_TOP };
  const plain = commonDir(scan, plainContext(top));
  if (plain === null || dirId(plain) !== pushedId) return { error: NOT_OWN_TOP };
  const file = path.join(top, '.claude', 'hooks', 'policy.json');
  const theirs = loadSection(file, 'privacy');
  if (theirs.error) return { error: `load the pushed repository's own policy (${theirs.error})` };
  if (theirs.source === null) return own;
  return { privacy: Object.assign({}, DEFAULTS.privacy, theirs.section || {}), from: file };
}

// What the scan finds in what this push sends: { hits, from } or { error }; from is the pushed
// repository's policy file when the scan ran under that file's privacy section alone (privacyFor),
// else null. scan is the required module.
function privacyCheck(scan, inv, policy) {
  const g = gitContext(inv);
  if (g.error) return g;
  const pr = privacyFor(scan, g, policy);
  if (pr.error) return pr;
  const p = {
    words: positionals(inv.args), repo: inv.values['--repo'], del: has(inv.args, '--delete', '-d'),
    all: has(inv.args, '--all', '--branches'), tags: has(inv.args, '--tags'), followTags: has(inv.args, '--follow-tags'),
  };
  let src;
  try { src = scan.pushSources(g, p); } catch (e) {
    if (e instanceof scan.ScanError) return { error: e.message };
    throw e;
  }
  return Object.assign(scan.scanPush(g, src.refs, src.remote, pr.privacy), { from: pr.from });
}
// Rule 20's addition to the hit advice when the scan ran under the pushed repository's own section.
const aloneNote = (file) => `Scanned under ${file}'s privacy section alone, as a session in that repository scans, ` +
  `not this repository's: a lift for these commits goes in ${file}; node .claude/hooks/privacy-scan.js run inside ` +
  'that repository reads the same section.';
// Rule 20's sentence when every hit is an author, committer or tagger field (ADR 0036 item 6, sibling
// section 6): up to three distinct identities, each as its commit holds it. A hit is a field's when the
// scan's personHits set its person, never by its where (a file name can end in " author").
function fieldsOnly(hits) {
  const ids = [...new Set(hits.map((h) => h.person))].slice(0, 3);
  return `Every hit is an author, committer or tagger of what this push sends (${ids.join('; ')}), not listed in the ` +
    'pushed repository\'s privacy.identities; nothing in the files or messages is flagged. Ask the user whether this ' +
    'identity may publish here. On yes, the main session adds it to privacy.identities in .claude/hooks/policy.json, ' +
    'commits that edit, and the push is run again; no agent, brief or hook grant edits the list. On no, the commits ' +
    'are re-authored first. ADR 0018.';
}
// The shared-line refusal (ADR 0035, sibling 3): c is the company that can change what the push sends.
const SHARED_WHY = {
  subcommand: (c) => `${c.sub} is not a read-only command`,
  option: () => 'an option or variable on it can run a program or write a file',
  arguments: () => 'its arguments cannot be seen',
  expansion: () => 'its command word is an expansion',
};
const clipTo = (t, n) => (t.length > n ? `${t.slice(0, n)}...` : t);
const sharedLine = (c) => `The push shares its line with \`${clipTo(c.text, 80)}\`, which can change what the push sends ` +
  `(${SHARED_WHY[c.why](c)}); the scan reads only commits that exist when it runs. Run the push on a line of its own.`;
// Rule 20's error path has a prefix of its own; a hit and a shared line keep the rule's.
const SCAN_ERROR = 'cannot scan the outgoing commits';
const scanFailed = (reason) => `The scan could not read what this push sends (${reason}); no push leaves without it. ` +
  'Run node .claude/hooks/privacy-scan.js by hand and read its cannot line; fix the repository state (a commit on the ' +
  'branch, a configured remote, a readable never or allow file) or ask the user. ADR 0018.';

// Read-only for rule 20 (sibling 3.3): a closed list of subcommands, and a closed test of what makes
// one of them run a program or write a file. A new git command is not read-only until listed here.
const READ_ONLY = new Set(['status', 'log', 'show', 'diff', 'diff-tree', 'rev-parse', 'rev-list', 'ls-remote', 'ls-files',
  'ls-tree', 'cat-file', 'describe', 'merge-base', 'for-each-ref', 'show-ref', 'name-rev', 'blame', 'shortlog',
  'count-objects', 'version', 'var']);
const RUNS_OR_WRITES = ['--output', '--ext-diff', '--upload-pack', '--exec'];
// null when the invocation is read-only, else why not: 'arguments', 'subcommand' or 'option'.
function notReadOnly(inv) {
  if (inv.sub === SUBST || inv.opaque) return 'arguments';
  if (!READ_ONLY.has(inv.sub)) return 'subcommand';
  // Its output goes to a file (> .git/refs/heads/main) or into a command that runs text (| sh).
  if (inv.writes) return 'option';
  if (inv.globals.some(([o]) => ['-c', '--config-env', '--exec-path'].includes(o))) return 'option';
  if (Object.keys(Object.assign({}, inv.shellEnv || {}, inv.leadEnv || {})).some((k) => /^(GIT_|PAGER$)/i.test(k))) return 'option';
  // An option that is, or abbreviates, one that runs a program or writes a file.
  if (inv.args.some((a) => { const nm = a.split('=')[0]; return nm.length > 2 && nm.startsWith('--') && RUNS_OR_WRITES.some((f) => f.startsWith(nm)); })) return 'option';
  // ls-remote runs a program when told to (-u, alone, bundled or glued) or when its address names a
  // transport helper (ext::).
  if (inv.sub === 'ls-remote' && (has(inv.args, '-u') || inv.args.some((a) => a.includes('::')))) return 'option';
  return null;
}
// One git word in one command is one command, however many ways its options read.
const wordKey = (i) => `${i.seq}\0${i.at === undefined ? i.sub : i.at}`;
// A push that sends no commit (sibling 3.4): a deletion, and nothing that sends tags or every branch,
// in any abbreviation git accepts.
const SENDS_MORE = ['--tags', '--follow-tags', '--all', '--branches', '--mirror'];
function sendsNothing(inv) {
  if (inv.sub !== 'push') return false;
  if (inv.args.some((a) => { const nm = a.split('=')[0]; return nm.length > 2 && nm.startsWith('--') && SENDS_MORE.some((f) => f.startsWith(nm)); })) return false;
  const refspecs = positionals(inv.args).slice(1);
  return has(inv.args, '--delete', '-d') || (refspecs.length > 0 && refspecs.every((a) => a.startsWith(':') && a.length > 1));
}

const isLease = (a) => a.startsWith('--force-with-lease') || a.startsWith('--force-if-includes');
const isPlainForce = (a) => a === '--force' || a.startsWith('--force=') || a === '-f' || (a.startsWith('+') && a.length > 1);
const listOf = (who) => (who === 'any' ? 'any subagent' : who === 'none' ? 'none' : who.join(', '));
const mayAct = (who, agent) => who === 'any' || (Array.isArray(who) && who.includes(agent));

// Config keys an invocation sets through -c, --config-env, or GIT_CONFIG_KEY_n in the command line.
function configKeys(inv, ctx) {
  const keys = [];
  for (const [o, v] of inv.globals) if ((o === '-c' || o === '--config-env') && v) keys.push(v);
  for (const e of ctx.envConfig) if (/^GIT_CONFIG_KEY_\d+$/i.test(e.name)) keys.push(e.value);
  return keys;
}
// For git config: { unset, value } of the first positional key matching re, or null.
function configWrite(inv, re) {
  const pos = positionals(inv.args);
  if (pos[0] === 'unset') return re.test(pos[1] || '') ? { unset: true } : null;
  if (pos[0] === 'set') pos.shift();
  const k = pos.findIndex((a) => re.test(a));
  if (k < 0) return null;
  const unset = has(inv.args, '--unset', '--unset-all', '--remove-section');
  return { unset, value: pos[k].includes('=') ? pos[k].slice(pos[k].indexOf('=') + 1) : pos[k + 1] };
}
// git replace -l / --list with at most one pattern only lists replace refs (rule 12 allows it).
function listsReplaceRefs(args, opaque) {
  const rest = args.filter((a) => a !== '-l' && a !== '--list');
  return !opaque && args.length - rest.length === 1 && rest.length <= 1 && positionals(rest).length === rest.length;
}
const HOOKS_KEY = /^core\.hookspath(=|$)/i;
const INCLUDE_KEY = /^include(if\..*)?\.path(=|$)|^include\./i;
const ALIAS_KEY = /^alias\./i;
// Environment variables that point git at other config, so other hooks or aliases.
const CONFIG_ENV = /^GIT_CONFIG(_GLOBAL|_SYSTEM|_PARAMETERS)?$/i;

// Ordered rules. test(inv, ctx) returns false to pass, true to deny with the rule's advice, a string
// to deny with that advice instead, or { advice, prefix, log } (prefix replaces the rule's; log adds
// fields to the deny log's line). ctx: { agent, policy, envConfig, company } (company(push): what
// else on the line can change what that push sends, for rule 20, or null).
const RULES = [
  {
    n: 1, prefix: 'force push',
    advice: 'The project does not force-push; integrate the remote changes and push normally, or ask the user.',
    test: (inv, { policy }) => {
      if (!isPush(inv.sub)) return false;
      if (inv.args.some(isPlainForce)) return true;
      if (!inv.args.some(isLease)) return false;
      const ok = policy.git.push.forceWithLease;
      if (ok.length === 0 || inv.sub !== 'push') return true;
      return within(pushTargets(inv), ok) ? false : `--force-with-lease is allowed only onto branches matching ${ok.join(', ')}; ask the user for anything else.`;
    },
  },
  {
    n: 2, prefix: 'remote branch deletion',
    advice: 'Deleting or mirroring remote refs is for the user; ask the user to do it.',
    test: (inv, ctx) => {
      if (!isPush(inv.sub)) return false;
      if (has(inv.args, '--mirror', '--prune')) return true;
      const dels = pushDeletions(inv);
      if (dels.length === 0 && !has(inv.args, '--delete', '-d')) return false;
      return deletable(dels, inv.dir, ctx);
    },
  },
  {
    n: 3, prefix: 'push not permitted for this caller',
    test: (inv, { agent, policy }) => {
      if (!isPush(inv.sub)) return false;
      const p = policy.git.push;
      if (agent === null) return p.mainSession ? false : 'Under .claude/hooks/policy.json the main session does not push; ask the user.';
      if (!mayAct(p.subagents, agent)) return `Under .claude/hooks/policy.json the subagents that push are: ${listOf(p.subagents)}. Leave the work committed and report.`;
      if (p.branches.includes('*') || within(pushTargets(inv), p.branches)) return false;
      return `Subagents push only branches matching ${p.branches.join(', ')}; tags and other branches go through the main session.`;
    },
  },
  {
    // Tried right after rule 3, so a caller who may not push is told that first. The scan is
    // required here, not at the top, so no other rule or command depends on it; any throw is this
    // rule's deny.
    n: 20, prefix: 'personal data in the outgoing commits',
    test: (inv, ctx) => {
      // An opaque push is rule 19's: it is denied there, with the reason that fits.
      if (!isPush(inv.sub) || inv.opaque) return false;
      // The shared line: refused only when something else on it can change what the push sends.
      // A push that sends no commit is not put to the test (rule 2 still decides who deletes).
      const c = sendsNothing(inv) ? null : ctx.company(inv);
      if (c) return { advice: sharedLine(c), log: Object.assign({ test: 'shared', why: c.why }, c.sub ? { sub: c.sub } : {}) };
      let s;
      try {
        s = privacyCheck(require('./privacy-scan'), inv, ctx.policy);
      } catch (e) {
        return { prefix: SCAN_ERROR, advice: scanFailed(`the scan failed: ${String(e && e.message ? e.message : e).split('\n')[0]}`), log: { test: 'error' } };
      }
      if (s.error) return { prefix: SCAN_ERROR, advice: scanFailed(`cannot ${s.error}`), log: { test: 'error' } };
      if (s.hits.length === 0) return false;
      const n = s.hits.length;
      const shown = s.hits.slice(0, 3).map((h) => `${h.where} (${h.class}: ${h.match})`).join('; ');
      const classes = {};
      for (const h of s.hits) classes[h.class] = (classes[h.class] || 0) + 1;
      const listed = `${n} hit${n === 1 ? '' : 's'}${n > 3 ? ', the first three' : ''}: ${shown}.`;
      // Every hit in an author, committer or tagger field: the identity question in place of the text
      // fix (ADR 0036 item 6). The list of hits stays ahead of it, so the refusal still shows each one.
      if (s.hits.every((h) => h.person !== undefined)) {
        return { advice: `${listed} ${fieldsOnly(s.hits)}${s.from ? ` ${aloneNote(s.from)}` : ''}`, log: { test: 'hits', classes } };
      }
      return {
        advice: `${listed} Fix: write ~, <repo>, a role or a ` +
          'placeholder and fold the edit into the unpushed commit (amend, or reset --soft and one new commit). A false ' +
          'positive is the owner\'s: ask the user, then an entry in privacy.allow (a non-personal literal) or ' +
          '~/.claude/privacy-allow.txt (the owner\'s own value), from the main session. Nothing in a brief lifts this. ADR 0018.' +
          (s.from ? ` ${aloneNote(s.from)}` : ''),
        log: { test: 'hits', classes },
      };
    },
  },
  {
    n: 4, prefix: 'commit not permitted for this caller',
    test: (inv, { agent, policy }) => {
      if (!COMMIT_SUBS.has(inv.sub) || agent === null || has(inv.args, '--abort', '--quit')) return false;
      // pull, merge and rebase are judged by git.integrate, each key it leaves null by git.commit's;
      // the wording is the base's until the project sets the deciding key apart.
      const g = policy.git;
      const integrating = INTEGRATE_SUBS.has(inv.sub);
      const limits = integrateLimits(g);
      const c = integrating ? limits : g.commit;
      const whoApart = g.integrate.subagents !== null;
      if (!mayAct(c.subagents, agent)) {
        if (integrating && whoApart) {
          return `Under .claude/hooks/policy.json the subagents that pull, merge or rebase (git.integrate) are: ${listOf(c.subagents)}. Leave the integration to the main session and report.`;
        }
        return `Under .claude/hooks/policy.json the subagents that make commits (${whoApart ? 'commit, cherry-pick, revert, am, replay' : 'commit, merge, pull, cherry-pick, revert, am, rebase, replay'}) are: ${listOf(c.subagents)}. Describe the change in your report so it can be committed.`;
      }
      if (c.protectedBranches.length === 0) return false;
      const b = currentBranch(inv.dir);
      if (b === null || !matches(c.protectedBranches, b)) return false;
      if (integrating && g.integrate.protectedBranches !== null) return `Subagents do not pull, merge or rebase on ${b} (git.integrate); work on your own branch.`;
      if (integrating) return `Subagents do not make commits on ${b}; work on your own branch.`;
      // A commit on a branch the agent may integrate: a merge or rebase in progress there ends with its own --continue.
      const integrable = mayAct(limits.subagents, agent) && !matches(limits.protectedBranches, b);
      return `Subagents do not make commits on ${b}; work on your own branch.${integrable ? ' A merge or rebase in progress here is concluded with git merge --continue or git rebase --continue.' : ''}`;
    },
  },
  {
    n: 5, prefix: 'destructive reset',
    advice: 'Use git reset --soft or --mixed, or git stash, so the work stays recoverable; ask the user if a hard reset is needed.',
    test: ({ sub, args }) => sub === 'reset' && has(args, '--hard', '--merge'),
  },
  {
    n: 6, prefix: 'git clean deletes untracked files',
    advice: 'List what would go with a dry run, then delete named files or ask the user.',
    test: ({ sub, args }) => sub === 'clean' && !has(args, '-n', '--dry-run'),
  },
  {
    n: 7, prefix: 'whole-tree checkout discards edits',
    advice: 'Name the files to discard explicitly, or ask the user.',
    test: ({ sub, args }) => {
      if (sub !== 'checkout') return false;
      const dd = args.indexOf('--');
      return (dd >= 0 ? args.slice(dd + 1) : args.slice(-1)).some(isWholeTree);
    },
  },
  {
    n: 8, prefix: 'whole-tree restore discards edits',
    advice: 'Name the files to restore explicitly, or use git restore --staged to unstage only.',
    test: ({ sub, args }) => {
      if (sub !== 'restore') return false;
      const dd = args.indexOf('--');
      if (!(dd >= 0 ? args.slice(dd + 1) : positionals(args)).some(isWholeTree)) return false;
      return !(has(args, '--staged', '-S') && !has(args, '--worktree', '-W'));
    },
  },
  {
    n: 9, prefix: 'forced branch delete',
    advice: 'Use git branch -d, which refuses to delete unmerged work, or ask the user.',
    test: (inv, ctx) => {
      if (inv.sub !== 'branch') return false;
      const forced = has(inv.args, '-D') || (has(inv.args, '--delete', '-d') && has(inv.args, '--force', '-f'));
      return forced ? deletable(positionals(inv.args), inv.dir, ctx) : false;
    },
  },
  {
    n: 10, prefix: 'interactive rebase is unsupported here',
    advice: 'Interactive commands cannot run in this environment; use a non-interactive rebase or ask the user.',
    test: ({ sub, args }) => sub === 'rebase' && args.some((a) => a === '-i' || a === '--interactive' || a.startsWith('--interactive=')),
  },
  {
    n: 11, prefix: 'stash drop/clear is unrecoverable',
    advice: 'Use git stash pop or git stash apply, or ask the user before discarding a stash.',
    test: ({ sub, args }) => sub === 'stash' && ['drop', 'clear'].includes(positionals(args)[0]),
  },
  {
    n: 12, prefix: 'history rewrite',
    advice: 'History rewrites and ref surgery are for the user; ask first.',
    test: ({ sub, args, values, opaque }) => ['filter-branch', 'filter-repo', 'update-ref'].includes(sub) ||
      (sub === 'replace' && !listsReplaceRefs(args, opaque)) ||
      // replay moves the branches its range, --advance, --revert or --contained name, not the current
      // one, so rule 4's branch test cannot see them; --ref-action=print only prints update-ref lines.
      (sub === 'replay' && values['--ref-action'] !== 'print') ||
      (sub === 'reflog' && ['expire', 'delete'].includes(positionals(args)[0])),
  },
  {
    n: 13, prefix: 'hooks bypass',
    advice: 'Never --no-verify. If a git hook fires, fix what it reports.',
    test: ({ sub, args }) => (has(args, '--no-verify') &&
      ['commit', 'push', 'merge', 'pull', 'rebase', 'am', 'cherry-pick', 'revert'].includes(sub)) ||
      (sub === 'commit' && has(args, '-n')),
  },
  {
    n: 14, prefix: 'hooks path override',
    test: (inv, ctx) => {
      const want = ctx.policy.git.hooksPath;
      const advice = 'Config that can redirect the git hooks (core.hooksPath, include files, GIT_CONFIG_GLOBAL, ' +
        `GIT_CONFIG_SYSTEM, GIT_CONFIG_PARAMETERS) is not changed here${want ? `; core.hooksPath stays ${want}` : ''}.`;
      if (ctx.envConfig.some((e) => CONFIG_ENV.test(e.name))) return advice;
      if (configKeys(inv, ctx).some((k) => HOOKS_KEY.test(k) || INCLUDE_KEY.test(k))) return advice;
      if (inv.sub !== 'config') return false;
      const inc = configWrite(inv, INCLUDE_KEY);
      if (inc && !inc.unset && inc.value !== undefined) return advice;
      const c = configWrite(inv, HOOKS_KEY);
      if (!c || (!c.unset && c.value === undefined)) return false; // a read
      if (!c.unset && want && c.value.replace(/\\/g, '/').replace(/\/$/, '') === want) return false;
      return advice;
    },
  },
  {
    n: 15, prefix: 'git alias definition',
    advice: 'An alias can wrap any command, so agents do not define one; run the git command itself.',
    test: (inv, ctx) => {
      if (configKeys(inv, ctx).some((k) => ALIAS_KEY.test(k))) return true;
      if (inv.sub !== 'config') return false;
      const c = configWrite(inv, ALIAS_KEY);
      return !!c && !c.unset && c.value !== undefined;
    },
  },
  {
    n: 16, prefix: 'forced checkout discards edits',
    advice: 'Commit or stash the edits first, or ask the user.',
    test: ({ sub, args }) => (sub === 'checkout' && has(args, '-f', '--force')) ||
      (sub === 'switch' && has(args, '-f', '--force', '--discard-changes')),
  },
  {
    n: 17, prefix: 'forced worktree removal',
    advice: 'Remove a clean worktree without --force, or ask the user; a forced removal deletes uncommitted work.',
    test: ({ sub, args }) => sub === 'worktree' && positionals(args)[0] === 'remove' && has(args, '-f', '--force'),
  },
  {
    n: 18, prefix: 'forced branch reset',
    test: (inv, { policy }) => {
      let target;
      if (inv.sub === 'checkout') target = inv.values['-B'];
      else if (inv.sub === 'switch') target = inv.values['-C'] || inv.values['--force-create'];
      else if (inv.sub === 'branch' && has(inv.args, '-f', '--force') &&
        !has(inv.args, '-d', '-D', '--delete', '-m', '-M', '--move', '-c', '-C', '--copy')) target = positionals(inv.args)[0];
      if (!target) return false;
      const prot = policy.git.commit.protectedBranches;
      if (!matches(prot, target) && target !== currentBranch(inv.dir)) return false;
      return `Resetting ${target} to another commit drops the commits on it; create a new branch instead, or ask the user.`;
    },
  },
  {
    n: 19, prefix: 'unexpanded argument',
    test: (inv) => {
      // A command word that is an expansion, refused by one of the tests of ADR 0035 (commandWord).
      if (inv.cw) {
        const log = { test: inv.cw.test };
        if (inv.cw.as !== undefined) log.as = inv.cw.as;
        if (inv.cw.held) log.held = true;
        return { advice: commandWordAdvice(inv.cw), log };
      }
      if (inv.tooDeep) return { advice: 'Shells nest deeper here (sh -c, eval, rebase --exec) than the guard reads, three levels, so it cannot see what runs inside. Run the inner command on a line of its own.', log: { test: 'depth' } };
      if (inv.capped) return { advice: 'The git word has more global options git-guard does not know, before the subcommand, than it reads both ways (as a flag and as taking the next word), so it cannot tell which word is the subcommand. git rejects a global option it does not have (unknown option, exit 129): drop those options, write a value-taking one as --option=value, or ask the user.', log: { test: 'readings' } };
      if (inv.sub === SUBST) return { advice: 'The command runs git with a subcommand or arguments the guard cannot see (a variable, a substitution, or xargs input). Run git by name with its arguments written out.', log: { test: 'subcommand' } };
      if (!DESTRUCTIVE.has(inv.sub) || !inv.opaque) return false;
      return { advice: `The guard cannot see what a variable, substitution or brace expansion becomes, and git ${inv.sub} can discard work or bypass hooks. Run it with the values written out.`, log: { test: 'argument' } };
    },
  },
];

// The words of an -ArgumentList string as the started process gets them: whitespace and commas
// separate, double quotes group and are dropped ('rebase -x "git push -f" main' is four words).
const argWords = (s) => (s.match(/(?:"[^"]*"?|[^\s,"]+)+/g) || []).map((w) => w.replace(/"/g, ''));

// Start-Process git -ArgumentList "push --force" (or "push","--force") as the git command it runs.
function startProcessCommand(c) {
  if (!['start-process', 'saps', 'start'].includes(base(c.words[0]))) return null;
  let file = null;
  let argList = null;
  let opaque = false;
  for (let k = 1; k < c.words.length; k++) {
    const w = c.words[k];
    if (/^-(f|filepath)$/i.test(w)) { file = c.words[++k]; continue; }
    if (/^-arg/i.test(w)) { argList = c.words[k + 1] || ''; opaque = !!(c.opaque && c.opaque[k + 1]); k++; continue; }
    if (!w.startsWith('-') && file === null) file = w;
  }
  if (!file || !isGit(file)) return null;
  const words = ['git', ...argWords(argList || '')];
  return { words, opaque: words.map((_, i) => i > 0 && opaque), text: c.text, stdin: [], fromData: true };
}

// The commands a git rebase in c hands to sh after each commit it replays (--exec, -x, repeats kept).
const rebaseExecs = (c) => invocations(c, '.').filter((i) => i.sub === 'rebase')
  .flatMap((i) => [...(i.every['-x'] || []), ...(i.every['--exec'] || [])]).filter((t) => typeof t === 'string');

// env -S <text>, -S<text> (also at the end of a short cluster) and --split-string[=]<text> (any prefix
// from --s, as getopt takes it). GNU env splits the text and puts its words in its own argument list
// where the option stood, then goes on reading options there; the first word that is not an option
// (after a lone - and NAME=value words) is the command, and every word after it, the split ones and
// those that followed the -S value on the line, is that command's argument. So env -S 'git reset'
// --hard runs git reset --hard. -u, -C and -a take a value, the rest of their cluster or the next word
// (-uS unsets S); so do --unset, --chdir and --argv0 without =.
const SPLIT_LONG = /^--s(p(l(i(t(-(s(t(r(i(n(g)?)?)?)?)?)?)?)?)?)?)?(=|$)/;
const VALUE_LONG = /^--(u(n(s(e(t)?)?)?)?|c(h(d(i(r)?)?)?)?|a(r(g(v(0)?)?)?)?)$/;
const KEYWORDS = new Set(['then', 'do', 'else', 'if', 'elif', 'while', 'until', '!']);
// The words env makes of a split string, as GNU env does (coreutils env.c): whitespace, and \_ outside
// double quotes, separate words; '...' keeps every character but \\ and \'; "..." keeps whitespace;
// \" \# \$ \' \\ are the character, \f \n \r \t \v control characters, \_ a space inside "..."; \c
// outside "..." and a # that starts a word end the text; ${NAME} is env's own expansion, unknown here
// (SUBST, the word opaque). ; | > & and the like are plain words: env runs no shell.
// Text env would refuse (an open quote, a bad escape) is read as far as it goes; reading it only errs
// toward a deny. { words, opaque }.
function splitString(s) {
  const words = [];
  const opaque = [];
  let cur = '';
  let started = false;
  let op = false;
  let sq = false;
  let dq = false;
  const end = () => { if (started) { words.push(cur); opaque.push(op); } cur = ''; started = false; op = false; };
  const add = (ch) => { cur += ch; started = true; };
  const CTL = { f: '\f', n: '\n', r: '\r', t: '\t', v: '\v' };
  for (let i = 0; i < s.length; i++) {
    const ch = s[i];
    if (sq) {
      if (ch === '\'') sq = false;
      else if (ch === '\\' && (s[i + 1] === '\\' || s[i + 1] === '\'')) add(s[++i]);
      else add(ch);
      continue;
    }
    if (ch === SUBST) { add(ch); op = true; continue; }
    if (/[ \t\n\v\f\r]/.test(ch)) { if (dq) add(ch); else end(); continue; }
    if (ch === '\'' && !dq) { sq = true; started = true; continue; }
    if (ch === '"') { dq = !dq; started = true; continue; }
    if (ch === '#' && !dq && !started) break;
    if (ch === '$') {
      const m = /^\$\{[A-Za-z_][A-Za-z0-9_]*\}/.exec(s.slice(i));
      if (m) { add(SUBST); op = true; i += m[0].length - 1; continue; }
      add(ch);
      continue;
    }
    if (ch === '\\') {
      const n = s[++i];
      if (n === undefined) break;
      if (n === '_') { if (dq) add(' '); else end(); continue; }
      if (n === 'c' && !dq) break;
      add(CTL[n] || n);
      continue;
    }
    add(ch);
  }
  end();
  return { words, opaque };
}
// What the env word at e of w runs when its options hold a split string: [] (no split string, or no
// command), [{ words, opaque }], [{ capped: true }] or [{ unknown: true }]. o: the words' opacity.
// What env runs cannot be known, so the reading fails closed (unknown, which rule 19 refuses on a line
// that names git), when an expansion or substitution stands anywhere before env's command word: an
// option, an option's value (an unquoted one is split first and can carry -S; the parser does not
// record quoting, so -C "$D" is refused too), a -S text, a word a split text makes there (env's own
// ${NAME} included), a NAME=value word (split the same way), or the command word of a split string.
// One among the command's arguments is only an opaque word; one after -- is the command word, left to
// ADR 0035's tests. More than ENV_STEPS words read (a long run of options) fails closed too: capped.
const ENV_STEPS = 256;
function envRun(w, o, e) {
  let args = w.slice(e + 1);
  let opq = o.slice(e + 1);
  let split = false;
  let j = 0;
  for (let steps = 0; j < args.length; steps++) {
    if (steps >= ENV_STEPS) return [{ capped: true }];
    const a = args[j];
    if (a === '--') { j++; break; }
    if (opq[j] && !isEnvAssign(a)) return [{ unknown: true }];
    if (!a.startsWith('-') || a === '-') break;
    let val = null; // [text, opaque]
    let next = j + 1;
    if (SPLIT_LONG.test(a)) {
      if (a.includes('=')) val = [a.slice(a.indexOf('=') + 1), opq[j]];
      else { val = [args[j + 1], opq[j + 1]]; next = j + 2; }
    } else if (VALUE_LONG.test(a)) next = j + 2;
    else if (!a.startsWith('--')) {
      for (let i = 1; i < a.length; i++) {
        if ('uCa'.includes(a[i])) { if (i === a.length - 1) next = j + 2; break; }
        if (a[i] === 'S') {
          if (i === a.length - 1) { val = [args[j + 1], opq[j + 1]]; next = j + 2; } else val = [a.slice(i + 1), opq[j]];
          break;
        }
      }
    }
    if (next === j + 2 && opq[j + 1]) return [{ unknown: true }]; // the option's value, or its -S text
    if (val === null) { j = next; continue; }
    if (typeof val[0] !== 'string') return []; // -S with no text: env refuses
    if (val[1]) return [{ unknown: true }];
    const sp = splitString(val[0]);
    split = true;
    args = sp.words.concat(args.slice(next));
    opq = sp.opaque.concat(opq.slice(next));
    j = 0;
  }
  if (args[j] === '-') j++;
  for (; j < args.length && isEnvAssign(args[j]); j++) if (opq[j]) return [{ unknown: true }];
  if (!split) return [];
  if (j >= args.length) return [];
  if (opq[j]) return [{ unknown: true }];
  return [{ words: args.slice(j), opaque: opq.slice(j) }];
}
// What every env in c runs from a split string (envRun): an env that runs as a command, the command
// word after NAME=value words and keywords, or a word after a wrapper (sudo env -S, nice env -S).
function envRuns(c) {
  const w = c.words;
  const o = c.opaque || w.map(() => false);
  let k = 0;
  while (k < w.length && (isEnvAssign(w[k]) || KEYWORDS.has(w[k]))) k++;
  if (k >= w.length || !WRAPPERS.has(base(w[k]))) return [];
  const out = [];
  for (let e = k; e < w.length; e++) {
    if (o[e] || base(w[e]) !== 'env') continue;
    out.push(...envRun(w, o, e));
  }
  return out;
}
// A word as a shell line would hold it: quoted unless plain; SUBST shown as ${...}.
const shellWord = (x) => {
  const t = x.split(SUBST).join('${...}');
  return /^[A-Za-z0-9_@%+=:,./-]+$/.test(t) ? t : `'${t.replace(/'/g, '\'\\\'\'')}'`;
};

// Every command the line runs, with the directory each runs in. Quoted text and heredoc bodies
// are read as commands too when a runner word appears (sh -c, eval, | bash, powershell -Command,
// [scriptblock]::Create), and the command of every git rebase --exec or -x and of every env -S always. Text still
// unread past the depth limit becomes one command marked tooDeep, which decide denies (rule 19).
// levels: how many levels of held text below this one are read (three for a tool call's line).
// held: the text is an argument of a command word that is an expansion, read as a shell would
// (heldRefusal): its commands are data, and a substitution the outer line made in it is opaque.
// Every command carries level, its depth below this text, and seq, which keys one command of the line
// (rule 20 counts git words): its place in the line, or for held text, the text it came from and its
// own text, so the two dialects' readings of one held command are one command.
// The line a runner that joins its arguments (JOINS: eval, cmd, iex, Invoke-Expression) runs: its
// dequoted arguments joined by spaces, after cmd's /x and iex's -Command options; null for any other
// command. A substitution's SUBST in it stays opaque (subst, in commandsOf).
function joinedText(c) {
  const w = c.words;
  let k = 0;
  while (k < w.length && (isEnvAssign(w[k]) || PREFIX_WORDS.has(w[k]))) k++;
  if (k < w.length && WRAPPERS.has(base(w[k]))) k = w.findIndex((x, j) => j > k && JOINS.has(base(x)));
  if (k < 0 || k >= w.length || !JOINS.has(base(w[k]))) return null;
  let a = k + 1;
  while (a < w.length && /^(\/[a-z?]|-command)$/i.test(w[a])) a++;
  return a < w.length ? w.slice(a).join(' ') : null;
}
function commandsOf(command, dialect, cwd, levels = 3, held = false) {
  const top = parse(command, dialect);
  for (const c of top.commands) {
    c.dialect = dialect;
    c.level = 0;
    if (held) { c.fromData = true; c.opaque = c.words.map((w, k) => c.opaque[k] || w.includes(SUBST)); }
  }
  const cmds = top.commands.slice();
  const runner = (list) => list.some(runsText);
  // Text to read as a command line, three levels deep: { text, dialects, hidden }. Data is read in
  // both dialects; a rebase command in Bash, as git runs it with sh. hidden: the text is a word of a
  // line already read, so a SUBST in it is an expansion of that line and opaque. A Start-Process
  // command is reassembled here, so the rebase command of one is read too.
  let pending = [];
  let texts = 0; // ids of held texts
  const queue = (p, hidden, level, id) => {
    // The id each data string is read under, so env -S text that is one of them keys the same command.
    const dataId = new Map();
    if (runner(p.commands)) {
      for (const text of p.data) {
        const n = ++texts;
        if (!dataId.has(text)) dataId.set(text, n);
        pending.push({ text, dialects: ['bash', 'powershell'], hidden, id: n });
      }
    }
    // A runner that joins its arguments runs them as one line (eval "git reset" --hard): read joined.
    for (const c of p.commands) {
      const text = joinedText(c);
      if (text !== null && !p.data.includes(text)) pending.push({ text, dialects: ['bash', 'powershell'], hidden, subst: true, id: ++texts });
    }
    const started = p.commands.map(startProcessCommand).filter(Boolean);
    for (const c of started) { c.level = level; if (id !== undefined) c.seq = `${id}\0started\0${c.text}`; }
    cmds.push(...started);
    // What an env in c runs from a split string (envRuns): one command, the words env makes and those
    // after the -S value, judged as it stands, as a Start-Process command is; never a shell line. It
    // keeps this text's hidden (env runs it, not git) and level. One whose text is one of the data
    // strings here takes that string's id, so a git command in both counts once (rule 20's shared
    // line). What it runs in turn is read as a parsed command's would be: its words as data when it
    // runs text, a joining runner's line, a rebase command, and an env -S in it, as many times as the
    // levels (past them, it fails closed).
    const envCommands = (c, nest) => {
      for (const r of envRuns(c)) {
        // Too many options or readings to follow (envRun's cap), or env -S nested past the levels: refused.
        if (r.unknown) {
          cmds.push({ words: [SUBST], opaque: [true], text: c.text, stdin: [], fromData: true, envUnknown: true, level, seq: `${++texts}\0env\0${c.text}` });
          continue;
        }
        const text = r.capped ? c.text : r.words.map(shellWord).join(' ');
        if (r.capped || nest >= levels) {
          cmds.push({ words: [SUBST], opaque: [true], text, stdin: [], fromData: true, tooDeep: true, level: levels + 1 });
          continue;
        }
        const e = { words: r.words, opaque: r.opaque, text, stdin: [], fromData: true, hidden, dialect: 'bash', level, seq: `${dataId.get(text) || ++texts}\0${text}` };
        cmds.push(e);
        const both = ['bash', 'powershell'];
        if (runsText(e)) for (const t of r.words.slice(1)) pending.push({ text: t, dialects: both, hidden, subst: true, id: ++texts });
        const joined = joinedText(e);
        if (joined !== null) pending.push({ text: joined, dialects: both, hidden, subst: true, id: ++texts });
        for (const t of rebaseExecs(e)) pending.push({ text: t, dialects: ['bash'], hidden: true, id: ++texts });
        envCommands(e, nest + 1);
      }
    };
    for (const c of p.commands.concat(started)) {
      for (const text of rebaseExecs(c)) pending.push({ text, dialects: ['bash'], hidden: true, id: ++texts });
      envCommands(c, 0);
    }
  };
  queue(top, false, 0);
  for (let depth = 0; depth < levels && pending.length > 0; depth++) {
    const now = pending;
    pending = [];
    for (const t of now) {
      for (const d of t.dialects) {
        const p = parse(t.text, d);
        for (const c of p.commands) {
          if (t.hidden || t.subst) c.opaque = c.words.map((w, k) => c.opaque[k] || w.includes(SUBST));
          cmds.push(Object.assign(c, { fromData: true, hidden: t.hidden, dialect: d, level: depth + 1, seq: `${t.id}\0${c.text}` }));
        }
        queue(p, t.hidden, depth + 1, t.id);
      }
    }
  }
  // Fails closed: what the limit leaves unread could run anything.
  if (pending.length > 0) cmds.push({ words: [SUBST], opaque: [true], text: pending[0].text, stdin: [], fromData: true, tooDeep: true, level: levels + 1 });
  cmds.forEach((c, k) => { if (c.seq === undefined) c.seq = `#${k}`; });
  let dir = cwd;
  return cmds.map((c) => {
    const at = dir;
    if (!c.fromData && ['cd', 'set-location', 'sl', 'chdir', 'pushd'].includes(c.words[0].toLowerCase())) dir = resolveDir(dir, c.words[1]);
    return { cmd: c, dir: at };
  });
}

// Rule 19 on a command word that is an expansion, in a line that names git (ADR 0035, sibling 1).
// commandWord finds the command word past assignments, prefix words and wrappers with their
// options, then asks the tests in order: (a) hidden, git hands the text to a shell; (b) the value
// test, the line sets the variable from written-out text that names git, or a called group looks
// git up or names it; (c) alone, the line's own command is the expansion and nothing else; (d) the
// as-if reading (asIfRefusal), where every rule but 19 and 20 is put to the command read with git
// in the word's place, and then its arguments read as a shell. Every test can only refuse; nothing
// here lifts a deny another rule gives.
const SKIPPED = new Set([...PREFIX_WORDS, ...WRAPPERS, 'coproc', 'stdbuf']);
// Runners that join their arguments into the command line they run: their command word takes (d).
const JOINS = new Set(['eval', 'cmd', 'iex', 'invoke-expression']);
// The name of the variable a word starts with ($G, ${G}, $env:G, $g.x), or null.
const varOf = (w) => { const m = /^\$\{?(?:env:|global:|script:|local:)?([A-Za-z_][A-Za-z0-9_]*)/i.exec(w); return m ? m[1] : null; };
const reEsc = (s) => s.replace(/[\\^$.*+?()[\]{}|/]/g, '\\$&');
// A lookup of git: its output is git's path, so it counts as text that names git.
const LOOKUP = /(?:\bwhich|\bcommand\s+-v|\btype\s+-P|\bwhere(?:\.exe)?|\bget-command|\bgcm)\s+[^;)|]*\bgit\b/i;
// Holds git or git.exe as a word of its own, alone or as a path's last segment.
const namesGit = (text) => text.split(/[\s,;"'(){}[\]=@$]+/).some((t) => isGit(t));
// Command text that writes git: a command in it has git as an argument, not as its command word
// (echo git, Write-Output git, printf %s /usr/bin/git), read in both dialects. Its output names git,
// so it counts as a lookup does; git's own output does not (git rev-parse --show-toplevel).
const writesGit = (text) => ['bash', 'powershell'].some((d) => parse(text, d).commands.some((c) => c.words.slice(1).some(isGit)));
// Test (b): the line sets the variable name, by assignment or copy, from written-out text that names
// git. Copies are followed through at most eight names, each once.
function setToGit(name, command, seen) {
  if (!name) return false;
  const met = seen || new Set();
  if (met.has(name) || met.size >= 8) return false;
  met.add(name);
  const n = reEsc(name);
  const copies = (text) => (text.match(/\$\{?[A-Za-z_][A-Za-z0-9_]*/g) || []).some((v) => setToGit(varOf(v), command, met));
  // Bash: N=value, N+=value (export, declare, local before it or not), for N in list. The value with
  // $(...) and backtick substitutions taken out: a command's output is not text.
  const bash = [
    new RegExp(`(?:^|[\\s;&|({])${n}\\+?=(\\$\\([^)]*\\)[^\\s;&|)]*|"[^"]*"|'[^']*'|[^\\s;&|)]*)`, 'g'),
    new RegExp(`\\bfor\\s+${n}\\s+in\\s+([^;\\n]*)`, 'g'),
  ];
  for (const re of bash) {
    for (const m of command.matchAll(re)) {
      if (LOOKUP.test(m[1])) return true;
      const text = m[1].replace(/\$\([^)]*\)/g, ' ').replace(/`[^`]*`/g, ' ');
      if (namesGit(text) || copies(text)) return true;
    }
  }
  // PowerShell: $N = value, $N += value, with a scope, a multiple assignment ($N, $M = values: each
  // name may hold any value), foreach ($N in list). The quoted strings of the value are its text.
  const ps = [
    new RegExp(`\\$(?:env:|global:|script:)?${n}(?:\\s*,\\s*\\$[A-Za-z_:][A-Za-z0-9_:]*)*\\s*\\+?=(?!=)([^;\\n]*)`, 'gi'),
    new RegExp(`\\bforeach\\s*\\(\\s*\\$${n}\\s+in\\s+([^)\\n]*)`, 'gi'),
  ];
  for (const re of ps) {
    for (const m of command.matchAll(re)) {
      if (LOOKUP.test(m[1])) return true;
      const value = m[1].replace(/\$\([^)]*\)/g, ' ');
      if ((value.match(/"[^"]*"|'[^']*'/g) || []).some((q) => namesGit(q))) return true;
      if (copies(value)) return true;
    }
  }
  return false;
}
// Test (b) for a called group or a substitution: its text looks git up, writes git, quotes text
// that names git, or names a variable the value test refuses (& (gcm git), & ($g + ".exe"),
// $(command -v git), $(echo git), & (Write-Output git)).
const groupNamesGit = (g, command) => LOOKUP.test(g) || writesGit(g) ||
  (g.match(/"[^"]*"|'[^']*'/g) || []).some((q) => namesGit(q)) ||
  (g.match(/\$\{?[A-Za-z_][A-Za-z0-9_]*/g) || []).some((v) => setToGit(varOf(v), command));
// A wrapper's option: starts with -, is /x (one letter), a number or a duration, or NAME=value.
const optionLike = (x) => /^(-|\/[a-z?]$|\d+(\.\d+)?[smhd]?$)/i.test(x) || isEnvAssign(x);
// Not judged, exactly as before ADR 0035: a path whose last segment is a literal file name other
// than git, or is git with nothing after it that reads as git ("$R/.claude/hooks/git" "$X").
function exemptPath(word, next) {
  if (!/[/\\]/.test(word)) return false;
  const last = word.split(/[/\\]/).pop();
  if (isGit(last)) return !pathGitRuns(next);
  return Boolean(last) && !/[$\0{}]/.test(last);
}
// What one command says about an expansion in command position: null (no such word, or not judged),
// { count } (not refused, but rule 20 counts it), { deny: <test> }, or { asIf, count } (test (d) is
// still to ask; count is false for a word reached only by a wrapper option's second reading).
function commandWord(cmd, command) {
  const w = cmd.words;
  const o = cmd.opaque || [];
  const ps = cmd.dialect === 'powershell';
  let k = 0;
  let called = !ps || cmd.call === true;
  let wrapped = false;
  let alt = false; // reached only by reading a wrapper option as taking the next word as its value
  let joins = false; // the word is the command word of a runner that joins its arguments
  // Test (b) on word j: a variable the line sets from git text, or a substitution that looks git up.
  const named = (j) => (setToGit(varOf(w[j]), command) ? 'value'
    : ((cmd.subs && cmd.subs[j]) || []).some((t) => groupNamesGit(t, command)) ? 'group' : null);
  while (k < w.length && (isEnvAssign(w[k]) || PREFIX_WORDS.has(w[k]))) { if (WRAPPERS.has(w[k])) wrapped = true; k++; }
  if (ps && w[k] === '.') { k++; called = true; }
  if (!ps && w[k] === 'function') k += 2;
  if (k >= w.length) return null;
  if (!o[k]) {
    // A literal word: a wrapper or a runner is stepped over with its options; anything else ends it.
    const wraps = SKIPPED.has(base(w[k])) || (wrapped && w[k].startsWith('-'));
    if (!wraps && !isRunner(w[k])) return null;
    joins = JOINS.has(base(w[k]));
    if (!(wrapped && w[k].startsWith('-'))) k++;
    while (k < w.length) {
      if (!o[k] && (optionLike(w[k]) || SKIPPED.has(base(w[k])))) { k++; continue; }
      // A wrapper option may take the next word as its value (sudo -u x $G): read both ways; as the
      // command, the literal is nothing to judge.
      if (!o[k] && w[k - 1].startsWith('-') && !w[k - 1].includes('=')) { alt = true; k++; continue; }
      break;
    }
    if (k >= w.length || !o[k]) return null;
    if (!wraps) {
      // A runner's command word: the value test, since its quoted text is read as commands; and
      // after a runner that joins its arguments (eval $G reset --hard), the as-if reading too.
      if (exemptPath(w[k], w[k + 1])) return null;
      const t = named(k);
      if (t) return { deny: t };
      if (joins && k < w.length - 1) {
        return { asIf: { words: ['git', ...w.slice(k + 1)], opaque: [false, ...o.slice(k + 1)], text: cmd.text, stdin: [], fromData: true }, count: !alt };
      }
      return alt ? null : { count: true };
    }
    called = true;
  }
  if (!called) {
    // PowerShell, no call operator. At the start of a statement the expansion is printed, or its
    // method is called: not judged. After a parenthesis inside a statement it is an argument of
    // whatever the statement runs: the value test only. The command that opens a statement keyword's
    // own parenthesis (its condition or loop header) is not judged; a group nested inside it is.
    if (!cmd.mid || cmd.kw) return null;
    const head = String(cmd.head || '');
    if (exemptPath(w[k], w[k + 1])) return null;
    const t = named(k);
    if (t) return { deny: t };
    return isRunner(head) || SKIPPED.has(base(head)) ? { count: true } : null;
  }
  if (w[k + 1] === '=' || /^\$[A-Za-z_:]+=/.test(w[k])) return null; // a PowerShell assignment
  if (exemptPath(w[k], w[k + 1])) return null;
  if (cmd.hidden) return { deny: 'hidden' };
  const isGroup = typeof cmd.group === 'string' && w[k].includes(SUBST);
  if (isGroup && groupNamesGit(cmd.group, command)) return { deny: 'group' };
  if (!isGroup) { const t = named(k); if (t) return { deny: t }; }
  if (!alt && !isGroup && !cmd.fromData && k === w.length - 1) return { deny: 'alone' };
  return {
    asIf: { words: ['git', ...w.slice(k + 1)], opaque: [false, ...o.slice(k + 1)], text: cmd.text, stdin: [], fromData: true },
    count: !alt,
  };
}
// The refusal of a command word (sibling 1.5).
const CW_WHY = {
  hidden: () => 'git hands this text to a shell',
  value: () => 'the line sets it from text that names git',
  group: () => 'its parenthesised group or substitution looks git up or names it',
  alone: () => 'nothing follows it to show what it runs',
  env: () => 'env reads it as an option or splits it into the command it runs, so what runs cannot be seen',
  'as-if': (cw) => (cw.held ? `read as a shell, its own text would be refused (${cw.prefix})`
    : `read as git, what follows would be refused (${cw.prefix})`),
};
const commandWordAdvice = (cw) => `The command word is an expansion on a line that names git, and ${CW_WHY[cw.test](cw)}. ` +
  'If it runs git, write git by name with its arguments spelled out; if it runs another program, name the program, ' +
  'or give a path that ends in its file name; or ask the user.';

// Variables exported for the rest of the line, into env (names upper-cased; an expansion in a
// value recorded as SUBST); vars holds Bash shell variables not yet exported. Bash: `export N=v`,
// `export N` after `N=v`, `declare -x` / `typeset -x`, `unset N`, and `N=v` on its own (which also
// updates an exported N). PowerShell: `$env:N = v`, `Set-Item [-Path] env:N [-Value] v` (or si),
// `Remove-Item [-Path] env:N` (or ri, del, rm). Returns the indices of the words it resolved, so
// decide can tell a GIT_DIR word it followed from one it did not (`set -a`, `read`, .NET calls).
// Rule 20 reads the result; no other rule does.
const ALLEXPORT = '\0allexport';
function noteExports(cmd, env, vars) {
  const w = cmd.words;
  const o = cmd.opaque || [];
  const used = new Set();
  if (cmd.fromData || w.length === 0) return used;
  const head = w[0].toLowerCase();
  const set = (n, v, op) => { env[n.toUpperCase()] = op ? SUBST : v; };
  if (head === 'set' && w.slice(1).some((x) => /^-[a-z]*a/.test(x) || x === 'allexport')) vars[ALLEXPORT] = true;
  if (head === 'export' || ((head === 'declare' || head === 'typeset') && w.slice(1).some((x) => /^-[a-z]*x/.test(x)))) {
    for (let k = 1; k < w.length; k++) {
      const m = /^([A-Za-z_][A-Za-z0-9_]*)(?:=(.*))?$/s.exec(w[k]);
      if (!m) continue;
      if (m[2] !== undefined) { set(m[1], m[2], o[k]); used.add(k); }
      else if (vars[m[1].toUpperCase()] !== undefined) { env[m[1].toUpperCase()] = vars[m[1].toUpperCase()]; used.add(k); }
    }
    return used;
  }
  if (head === 'unset') {
    w.slice(1).forEach((x, k) => { delete env[x.toUpperCase()]; delete vars[x.toUpperCase()]; used.add(k + 1); });
    return used;
  }
  if (w.every(isEnvAssign)) {
    w.forEach((x, k) => {
      const n = x.slice(0, x.indexOf('=')).toUpperCase();
      vars[n] = o[k] ? SUBST : x.slice(x.indexOf('=') + 1);
      if (n in env) env[n] = vars[n];
      if (!vars[ALLEXPORT]) used.add(k); // under set -a it is exported too: not followed
    });
    return used;
  }
  const ps = /^\$env:([A-Za-z_][A-Za-z0-9_]*)(?:=(.*))?$/is.exec(w[0]);
  if (ps) {
    if (ps[2] !== undefined) { set(ps[1], ps[2], o[0]); used.add(0); }
    else if (w[1] === '=' && w[2] !== undefined) { set(ps[1], w[2], o[2]); used.add(0); }
    return used;
  }
  const isSet = head === 'set-item' || head === 'si';
  if (!isSet && !['remove-item', 'ri', 'del', 'rm'].includes(head)) return used;
  let target = null;
  let targetK = -1;
  let value = null;
  let vop = false;
  const pos = [];
  for (let k = 1; k < w.length; k++) {
    if (/^-(path|literalpath)$/i.test(w[k])) { target = w[++k]; targetK = k; continue; }
    if (/^-value$/i.test(w[k])) { value = w[++k]; vop = !!o[k]; continue; }
    if (!w[k].startsWith('-')) pos.push([w[k], !!o[k], k]);
  }
  if (target === null && pos.length) [target, , targetK] = pos.shift();
  if (isSet && value === null && pos.length) [value, vop] = pos.shift();
  const m = /^env:\\?([A-Za-z_][A-Za-z0-9_]*)$/i.exec(target || '');
  if (!m) return used;
  if (isSet) { if (value !== null) { set(m[1], value, vop); used.add(targetK); } } else { delete env[m[1].toUpperCase()]; used.add(targetK); }
  return used;
}

// A word that names GIT_DIR, GIT_WORK_TREE or a REPO_LOCATE variable as a token (no whitespace in
// it, so a commit message that mentions one is not counted). One set some way the reader does not
// follow (set -a, read, [Environment]::SetEnvironmentVariable) makes rule 20 refuse the push.
const REPO_ENV_WORD = /(^|[^A-Za-z0-9_])(GIT_DIR|GIT_WORK_TREE|GIT_COMMON_DIR|GIT_OBJECT_DIRECTORY|GIT_ALTERNATE_OBJECT_DIRECTORIES|GIT_INDEX_FILE|GIT_NAMESPACE|GIT_CEILING_DIRECTORIES|GIT_DISCOVERY_ACROSS_FILESYSTEM)([^A-Za-z0-9_]|$)/i;

// Test (d): the command read with git in the expansion's place, by the same invocations and every
// rule but 19 and 20, with the caller's context and the line's exported variables. Refused when a
// rule refuses a reading or a reading's subcommand is in DESTRUCTIVE; a reading whose subcommand
// cannot be seen refuses nothing. Then the same command read as a shell (heldRefusal). levels: the
// levels of held text still readable below this command. { as, prefix, held? } or null.
function asIfRefusal(asIf, dir, shellEnv, ctx, line, levels) {
  for (const r of invocations(asIf, dir)) {
    if (r.sub === SUBST) continue;
    r.shellEnv = shellEnv;
    const rule = RULES.find((ru) => ru.n !== 19 && ru.n !== 20 && ru.test(r, ctx));
    if (rule) return { as: rule.n, prefix: rule.prefix };
    if (DESTRUCTIVE.has(r.sub)) return { as: 'destructive', prefix: `git ${r.sub} can discard work or bypass hooks` };
  }
  return heldRefusal(asIf.words.slice(1), dir, shellEnv, ctx, line, levels);
}
// Test (d), read as a shell: the expansion may be one ($SHELL -c '...', & $env:ComSpec /c "..."), so
// each of its arguments is read as a command line, in both dialects, exactly as a literal bash -c's
// text is read: every rule but 20 (rule 19 included, for an unseen subcommand or argument and for a
// command word that is an expansion, with the argument as part of its line), the same depth limit
// (a level of its own; past the last one, refused), and a push refused, since rule 20 cannot scan
// through a shell it cannot see. { as, prefix, held } or null.
const HELD_DEEP = 'shells nest deeper than the guard reads';
function heldRefusal(args, dir, shellEnv, ctx, line, levels) {
  for (const a of args) {
    if (!/git|[$`]/i.test(a)) continue; // nothing in it could be refused
    if (levels <= 0) return { as: 19, prefix: HELD_DEEP, held: true };
    for (const d of ['bash', 'powershell']) {
      for (const { cmd, dir: at } of commandsOf(a, d, dir, levels - 1, true)) {
        const r = heldCommandRefusal(cmd, at, shellEnv, ctx, `${line}\n${a}`, levels - 1 - cmd.level);
        if (r) return Object.assign(r, { held: true });
      }
    }
  }
  return null;
}
function heldCommandRefusal(cmd, dir, shellEnv, ctx, line, levels) {
  if (cmd.tooDeep) return { as: 19, prefix: HELD_DEEP };
  if (cmd.envUnknown) return { as: 19, prefix: `unexpanded argument: ${CW_WHY.env()}` };
  for (const r of invocations(cmd, dir)) {
    r.shellEnv = shellEnv;
    const rule = RULES.find((ru) => ru.n !== 20 && ru.test(r, ctx));
    if (rule) return { as: rule.n, prefix: rule.prefix };
    if (isPush(r.sub)) return { as: 20, prefix: 'a push the scan cannot read through it' };
  }
  const cw = commandWord(cmd, line);
  if (cw && cw.deny) return { as: 19, prefix: `unexpanded argument: ${CW_WHY[cw.deny]({})}` };
  if (cw && cw.asIf) return asIfRefusal(cw.asIf, dir, shellEnv, ctx, line, levels);
  return null;
}

// The deny log's key for a line: a hash of its text, so repeats can be counted without the text.
const lineHash = (t) => require('crypto').createHash('sha256').update(t).digest('hex').slice(0, 16);

// The verdict for one command line: null (allow) or { reason, log } (log: the deny log's fields
// for this deny, beyond the ones main adds).
function decide(command, dialect, agent, cwd, loaded) {
  const cmds = commandsOf(command, dialect, cwd);
  const mentionsGit = /(^|[^A-Za-z0-9_-])git(\.exe)?([^A-Za-z0-9_-]|$)/i.test(command);
  // In source order: { inv } for a git invocation (or a rule 19 refusal), { asIf, dir, text, count,
  // shellEnv } for a command word test (d) is still to read, { counted, text } for one rule 20 counts.
  const items = [];
  const shellEnv = {};
  const shellVars = {};
  let envUnresolved = false;
  const opaqueInv = (dir, text, extra) => Object.assign({ sub: SUBST, args: [], values: {}, every: {}, opaque: true, globals: [], dir, text, first: false }, extra);
  for (const { cmd, dir } of cmds) {
    const used = noteExports(cmd, shellEnv, shellVars);
    const firstGit = cmd.words.findIndex(isGit);
    cmd.words.forEach((w, k) => {
      if (/\s/.test(w) || !REPO_ENV_WORD.test(w) || used.has(k)) return;
      if (firstGit > k && cmd.words.slice(0, firstGit).every((x) => isEnvAssign(x) || PREFIX_WORDS.has(x))) return; // a prefix, in leadEnv
      envUnresolved = true;
    });
    for (const inv of invocations(cmd, dir)) items.push({ inv: Object.assign(inv, { shellEnv: Object.assign({}, shellEnv) }) });
    if (cmd.tooDeep) { items.push({ inv: opaqueInv(dir, cmd.text, { tooDeep: true, seq: cmd.seq }) }); continue; }
    // An expansion env reads as an option or a split string (envRun): refused by rule 19's gate alone.
    if (cmd.envUnknown) { if (mentionsGit) items.push({ inv: opaqueInv(dir, cmd.text, { cw: { test: 'env' }, seq: cmd.seq }) }); continue; }
    // Rule 19's gate: an expansion in command position is judged only on a line that names git.
    const cw = mentionsGit ? commandWord(cmd, command) : null;
    if (!cw) continue;
    if (cw.deny) items.push({ inv: opaqueInv(dir, cmd.text, { cw: { test: cw.deny }, seq: cmd.seq }) });
    else if (cw.asIf) items.push({ asIf: cw.asIf, dir, text: cmd.text, seq: cmd.seq, levels: 3 - cmd.level, count: cw.count, shellEnv: Object.assign({}, shellEnv) });
    else if (cw.count) items.push({ counted: true, text: cmd.text });
  }
  const invsSeen = items.filter((x) => x.inv).map((x) => x.inv);
  if (envUnresolved) for (const inv of invsSeen) inv.envUnresolved = true;
  if (invsSeen.length === 0 && !items.some((x) => x.asIf)) return null;
  const clip = (t) => (t.length > 200 ? `${t.slice(0, 200)}...` : t);
  if (loaded.error) {
    const first = items.find((x) => x.inv || x.asIf);
    return {
      reason: `git-guard: policy file is malformed (${loaded.error}): \`${clip((first.inv || first).text)}\`. Every git command is denied until it is fixed; ask the user. A key from a newer base is one cause: remove it with the Edit tool (git, this checkout included, is denied until the policy loads), run the update, which brings the new policy.js, then put the key back.`,
      log: { rule: 'policy', test: 'malformed', hash: lineHash(command) },
    };
  }
  // Config by environment (GIT_CONFIG_KEY_n=..., GIT_CONFIG_GLOBAL=..., $env:GIT_CONFIG_... = ...).
  const envConfig = [];
  for (const { cmd } of cmds) {
    cmd.words.forEach((w, k) => {
      const m = /^(?:\$env:)?(GIT_CONFIG(?:_KEY_\d+|_PARAMETERS|_GLOBAL|_SYSTEM)?)(?:=(.*))?$/i.exec(w);
      if (m) envConfig.push({ name: m[1], value: m[2] !== undefined ? m[2] : (cmd.words[k + 1] === '=' ? cmd.words[k + 2] || '' : '') });
    });
  }
  // Rule 20's company for a push: the first other git word any reading of which is not read-only, or
  // a command word that is an expansion rule 20 counts. Order on the line is not read.
  const company = (push) => {
    for (const x of items) {
      if (x.inv) {
        if (wordKey(x.inv) === wordKey(push)) continue;
        const why = x.inv.cw ? 'expansion' : notReadOnly(x.inv);
        if (why) return { text: x.inv.text, why, sub: why === 'subcommand' ? x.inv.sub : undefined };
      } else if (x.counted || (x.asIf && x.count)) return { text: x.text, why: 'expansion' };
    }
    return null;
  };
  const ctx = { agent, policy: loaded.policy, envConfig, company };
  // Test (d), the as-if reading (asIfRefusal).
  const invs = [];
  for (const x of items) {
    if (x.inv) { invs.push(x.inv); continue; }
    if (!x.asIf) continue;
    const refused = asIfRefusal(x.asIf, x.dir, x.shellEnv, ctx, command, x.levels);
    if (refused) {
      const inv = opaqueInv(x.dir, x.text, { cw: Object.assign({ test: 'as-if' }, refused), seq: x.seq });
      if (envUnresolved) inv.envUnresolved = true;
      invs.push(inv);
      // Keep its place in the company: a refused expansion is still an expansion.
      x.inv = inv;
    }
  }
  if (invs.length === 0) return null;
  for (const rule of RULES) {
    for (const inv of invs) {
      const r = rule.test(inv, ctx);
      if (!r) continue;
      const o = typeof r === 'object' ? r : { advice: typeof r === 'string' ? r : rule.advice };
      // The log: the subcommand judged (for a shared line, the company's, in o.log) and the line's hash.
      const sub = inv.sub !== SUBST && !(o.log && o.log.test === 'shared') ? { sub: inv.sub } : {};
      const log = Object.assign({ rule: rule.n }, sub, o.log || {}, { hash: lineHash(command) });
      // A word in the subcommand's place can be a path or an address: only a known subcommand is kept.
      if (log.sub !== undefined && !GIT_SUBCOMMANDS.has(log.sub)) log.sub = 'other';
      return {
        reason: `git-guard: ${o.prefix || rule.prefix}: \`${clip(inv.text)}\`. ${o.advice}${inv.first ? '' : NOTE}`,
        log,
      };
    }
  }
  return null;
}

// ---------- the deny log (ADR 0035 item 5; a diagnostic, not a promised surface) ----------
// <home>/.claude/git-guard-denials.jsonl, the home read as privacy-scan.js's ownerList reads it
// (HOME, then USERPROFILE), or the file HOOK_DENY_LOG names; null when there is neither.
function denyLogFile() {
  if (process.env.HOOK_DENY_LOG) return process.env.HOOK_DENY_LOG;
  const home = process.env.HOME || process.env.USERPROFILE;
  return home ? path.join(home, '.claude', 'git-guard-denials.jsonl') : null;
}
// Appends one line. Called after the decision is on stdout; a failed write is dropped by the caller.
function appendDenial(entry) {
  const file = denyLogFile();
  if (!file) return;
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.appendFileSync(file, `${JSON.stringify(entry)}\n`);
}

// node .claude/hooks/git-guard.js --denials [--json] [--days <n>] | --denials --prune <days>
const DENIALS_USAGE = 'usage: node .claude/hooks/git-guard.js --denials [--json] [--days <n>]\n' +
  '       node .claude/hooks/git-guard.js --denials --prune <days>\n';
function denialsCli(args) {
  const usage = (why) => { process.stderr.write(`git-guard: ${why}\n${DENIALS_USAGE}`); process.exit(2); };
  if (args[0] !== '--denials') usage(`unknown argument ${args[0]}`);
  let json = false;
  let days = 30;
  let prune = null;
  const number = (v, flag) => { const x = Number(v); if (v === undefined || !Number.isFinite(x) || x < 0) usage(`${flag} needs a number of days`); return x; };
  for (let i = 1; i < args.length; i++) {
    if (args[i] === '--json') json = true;
    else if (args[i] === '--days') days = number(args[++i], '--days');
    else if (args[i] === '--prune') prune = number(args[++i], '--prune');
    else usage(`unknown argument ${args[i]}`);
  }
  // The CLI's own failures: exit 1 in its own words, never the hook's "command not run".
  const cliFail = (why) => { process.stderr.write(`git-guard --denials: ${why}\n`); process.exit(1); };
  let file = denyLogFile();
  if (!file) cliFail('no deny log: neither HOOK_DENY_LOG nor HOME nor USERPROFILE is set');
  let text;
  try { text = fs.readFileSync(file, 'utf8'); } catch (e) {
    if (e.code !== 'ENOENT') cliFail(`cannot read ${file} (${e.code || e.message})`);
    if (prune !== null) { process.stdout.write(`git-guard: no deny log at ${file}; nothing to prune\n`); return; }
    text = '';
  }
  const lines = text.split('\n').filter((l) => l.trim() !== '');
  const parsed = lines.map((l) => { try { const o = JSON.parse(l); return o && typeof o === 'object' && typeof o.t === 'string' ? { line: l, o, at: Date.parse(o.t) } : null; } catch (_) { return null; } });
  const dated = (p) => p !== null && !Number.isNaN(p.at);
  const unreadable = parsed.filter((p) => !dated(p)).length;
  const now = Date.now();
  if (prune !== null) {
    // Drops only dated lines older than the cutoff; a line it cannot read is kept. A symbolic link
    // is followed: the file it names is rewritten and the link stays.
    const cutoff = now - prune * 86400000;
    const kept = lines.filter((l, k) => !dated(parsed[k]) || parsed[k].at >= cutoff);
    try {
      file = fs.realpathSync(file);
      const tmp = `${file}.${process.pid}.tmp`;
      fs.writeFileSync(tmp, kept.map((l) => `${l}\n`).join(''));
      fs.renameSync(tmp, file);
    } catch (e) { cliFail(`cannot rewrite ${file} (${e.code || e.message})`); }
    process.stdout.write(`git-guard: kept ${kept.length} lines of ${lines.length} in ${file}; dropped ${lines.length - kept.length} older than ${prune} days${unreadable ? `; kept ${unreadable} unreadable` : ''}\n`);
    return;
  }
  const cutoff = now - days * 86400000;
  const recent = parsed.filter((p) => dated(p) && p.at >= cutoff).sort((a, b) => a.at - b.at);
  if (json) { for (const p of recent) process.stdout.write(`${p.line}\n`); return; }
  // The scan's own lines (ADR 0036 item 7) carry a mode in place of a rule.
  const keyOf = (o) => (o.hook === 'privacy-scan' ? `privacy-scan ${o.mode} ${o.test}` : `${o.hook || 'git-guard'} rule ${o.rule}${o.test ? ` ${o.test}` : ''}`);
  const counts = new Map();
  for (const p of recent) counts.set(keyOf(p.o), (counts.get(keyOf(p.o)) || 0) + 1);
  const out = [`git-guard: ${recent.length} denials in the last ${days} days (${file})${unreadable ? `, ${unreadable} unreadable lines skipped` : ''}`];
  for (const [k, n] of [...counts.entries()].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1))) out.push(`${String(n).padStart(6)}  ${k}`);
  for (const { o } of recent) {
    const extra = ['as', 'held', 'why', 'sub'].filter((f) => o[f] !== undefined).map((f) => `${f} ${o[f]}`);
    if (o.classes) extra.push(`classes ${Object.entries(o.classes).map(([c, n]) => `${c} ${n}`).join(', ')}`);
    const who = [o.caller, o.dialect].filter((x) => x !== undefined).join(' ');
    out.push(`${o.t}  ${keyOf(o)}${extra.length ? ` (${extra.join('; ')})` : ''}  ${who}${o.hash !== undefined ? `  line ${o.hash}` : ''}`);
  }
  process.stdout.write(`${out.join('\n')}\n`);
}

if (process.argv.length > 2) {
  // With an argument the script is a CLI and reads no stdin; its failures are its own, not the hook's.
  process.removeListener('uncaughtException', fail);
  try { denialsCli(process.argv.slice(2)); } catch (e) {
    process.stderr.write(`git-guard --denials: ${e && e.message ? e.message : String(e)}\n`);
    process.exit(1);
  }
  process.exit(0);
}

let raw = '';
process.stdin.setEncoding('utf8');
process.stdin.on('data', (c) => (raw += c));
process.stdin.on('end', () => {
  let verdict;
  let entry;
  try {
    const input = JSON.parse(raw);
    const command = input && input.tool_input && input.tool_input.command;
    if (typeof command !== 'string') process.exit(0);
    const agent = typeof input.agent_type === 'string' && input.agent_type !== '' ? input.agent_type : null;
    const cwd = typeof input.cwd === 'string' && input.cwd ? input.cwd : process.cwd();
    const dialect = input.tool_name === 'PowerShell' ? 'powershell' : 'bash';
    verdict = decide(command, dialect, agent, cwd, load());
    if (verdict) entry = Object.assign({ t: new Date().toISOString(), hook: 'git-guard' }, verdict.log, { caller: agent || 'main', dialect });
  } catch (e) {
    fail(e);
  }
  if (verdict) {
    process.stdout.write(JSON.stringify({
      hookSpecificOutput: { hookEventName: 'PreToolUse', permissionDecision: 'deny', permissionDecisionReason: verdict.reason },
    }));
    // The log never changes the decision: a failed write is dropped.
    try { appendDenial(entry); } catch (_) { /* dropped */ }
  }
  process.exit(0);
});
