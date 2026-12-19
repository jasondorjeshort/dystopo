#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// PreToolUse hook for the Bash and PowerShell tools ("onFailure": "block" in .claude/settings.json).
// Denies destructive git commands and hook bypasses for every caller, and limits who commits,
// pushes and deletes branches by the project's policy (.claude/hooks/policy.json, read through
// policy.js), and keeps subagents from changing where a remote leads (rule 21). The main session
// (no agent_type) is limited only where the policy says so. Rule 20
// reads what every push sends through privacy-scan.js (ADR 0018), required inside that rule only.
// Spec: docs/hatchery/decisions/0002-hook-specs.md section 1; policy: ADR 0006; rules 19 and 20 and
// the deny log: ADR 0035 and its sibling 0035-guard-tests.md.
// Test harness: node .claude/hooks/test-hooks.js
// Deny log: node .claude/hooks/git-guard.js --denials [--json] [--days <n>] (30 by default) prints a
// count per outcome, rule and test (a privacy-scan CLI line under privacy-scan <mode> <test>, ADR 0036
// item 7; a line with no outcome counts as refused; a judge line of the scan's --allow or --allow-owner
// neither, counted under judge with its applied and refused), then the lines; --denials --prune <days> drops
// older lines. node .claude/hooks/git-guard.js --explain '<command>' [--agent <type>] [--cwd <dir>]
// [--dialect bash|powershell] prints the decision as JSON and writes no log line (ADR 0039 item 7).
// With an argument the script is one of these CLIs and reads no stdin.
//
// Allow: exit 0, no stdout, and one pass line (outcome "passed") appended to the log below for each
// ADR 0039 test that accepted part of the line (notePass). Deny: exit 0 with permissionDecision "deny" JSON, then one line appended
// to <home>/.claude/git-guard-denials.jsonl (or the file HOOK_DENY_LOG names): the outcome, the rule,
// the test, the subcommand, the payload's session and tool use ids and a hash of the line, never its
// text; a failed write is dropped.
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
  // No rule reads these two's arguments; their rows let test 2(c) of ADR 0039 read a message or a key
  // from an expansion as an option's dropped value (valueOpaque), as commit's row does.
  tag: ['mFu', ['--message', '--file', '--local-user']],
  'commit-tree': ['mFp', []],
  remote: ['tm', ['--track', '--master']],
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
// is true when a kept argument holds an expansion, or a dropped value is one the shell may split
// (sp, the parser's split marks: -m $M with M='x -n' is -m x -n, so the value can carry arguments);
// valueOpaque when a dropped value holds an expansion (rule 19 does not read a quoted one; tests 2(d)
// and 2(e) of ADR 0039 do, as every word of the invocation must be visible).
function normalize(sub, rest, opq, sp = []) {
  const [shortV, longV] = VALUE_OPTS[sub] || ['', []];
  const known = (GUARDED_LONG[sub] || []).concat(longV);
  const args = [];
  const values = {};
  const every = {};
  const keep = (o, v) => { values[o] = v; (every[o] = every[o] || []).push(v); };
  let opaque = false;
  let valueOpaque = false;
  let splitValue = false; // a dropped value the shell may split (rule 19's own advice)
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
          if (c === a.length - 1) { keep(`-${a[c]}`, rest[k + 1]); valueOpaque = valueOpaque || Boolean(opq[k + 1]); splitValue = splitValue || Boolean(sp[k + 1]); k++; } else { keep(`-${a[c]}`, a.slice(c + 1)); valueOpaque = valueOpaque || Boolean(opq[k]); splitValue = splitValue || Boolean(sp[k]); }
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
      if (takesValue) { keep(names[0], eq < 0 ? rest[k + 1] : tail.slice(1)); valueOpaque = valueOpaque || Boolean(eq < 0 ? opq[k + 1] : opq[at]); if (eq < 0) { splitValue = splitValue || Boolean(sp[k + 1]); k++; } }
      // An expansion in --name=value counts only when the option itself is hidden, or the shell may split it.
      if (opq[at] && !(eq > 0 && /^--[A-Za-z0-9-]+$/.test(name))) opaque = true;
      if (opq[at] && sp[at] && eq > 0) splitValue = true;
      continue;
    }
    args.push(a);
    opaque = opaque || opq[k];
  }
  return { args, values, every, opaque: opaque || splitValue, valueOpaque, splitValue };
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

// A -c or --config-env value (or the text after --config-env=) whose key, the text before its first =,
// holds an expansion, starts with @ (PowerShell splatting) or is empty: the guard cannot see which key it
// sets (rule 21). An @ inside a written key (http.https://u@host/.extraHeader) is text.
const keyHidden = (v) => { const k = v.includes('=') ? v.slice(0, v.indexOf('=')) : v; return k === '' || k.includes(SUBST) || /[$`{}]/.test(k) || k.startsWith('@'); };

// The ways the options after the git word at i can be read: [{ j, globals, dir, hidden, hiddenKey, split,
// splits }], j the index of the subcommand (w.length when there is none). One reading unless an option is
// unknown (neither table, no =), which forks: a flag, and an option taking the next word. split is
// true when a word read as an option's value is an expansion, which the shell may split into
// several words, the subcommand among them; splits when an option or its value is one the shell does
// split (sp, the parser's split marks: unquoted), so the word read as the subcommand may be an
// argument of another (git -C $D status, D='. push'). hidden: a -c or --config-env value is an
// expansion; hiddenKey: one whose key is (keyHidden). null past MAX_READINGS; the walk stops there.
function globalReadings(w, o, i, dir, sp = []) {
  const out = [];
  const full = () => out.length > MAX_READINGS;
  const walk = (j, globals, d, hidden, hiddenKey, split, splits) => {
    while (!full() && j < w.length && w[j].startsWith('-')) {
      if (sp[j]) splits = true;
      if (GLOBAL_OPTS_WITH_VALUE.has(w[j])) {
        globals.push([w[j], w[j + 1] || '']);
        if (w[j] === '-C') d = resolveDir(d, w[j + 1]);
        if ((w[j] === '-c' || w[j] === '--config-env') && o[j + 1]) { hidden = true; hiddenKey = hiddenKey || keyHidden(w[j + 1] || ''); }
        if (o[j + 1]) split = true;
        if (sp[j + 1]) splits = true;
        j += 2;
        continue;
      }
      const eq = w[j].indexOf('=');
      if (eq < 0 && !GLOBAL_FLAGS.has(w[j]) && j + 1 < w.length) {
        // The unknown option takes a value.
        walk(j + 2, globals.concat([[w[j], w[j + 1]]]), d, hidden, hiddenKey, split || !!o[j + 1], splits || !!sp[j + 1]);
        if (full()) return;
      }
      globals.push(eq > 0 ? [w[j].slice(0, eq), w[j].slice(eq + 1)] : [w[j], null]);
      if (w[j].startsWith('--config-env') && o[j]) { hidden = true; hiddenKey = hiddenKey || eq < 0 || keyHidden(w[j].slice(eq + 1)); }
      j++;
    }
    if (!full()) out.push({ j, globals, dir: d, hidden, hiddenKey, split, splits });
  };
  walk(i + 1, [], dir, false, false, false, false);
  return full() ? null : out;
}

// The git invocations in one simple command: { sub, args, values, every, opaque, globals, dir, first,
// text, seq, at, writes, cmd, j, rawArgs, rawOpaque, valueOpaque, hiddenConfig, hiddenConfigKey, viaXargs }
// (cmd: the parsed command; j: the subcommand's index in its words; rawArgs and rawOpaque: the words after
// it as written, and their opacity; hiddenConfig: a -c or --config-env value is an expansion;
// hiddenConfigKey: its key is, read by rule 21; rawArgs to hiddenConfig, and viaXargs, are read by tests
// 2(d) and 2(e) of ADR 0039). A git word whose options read more than one way gives one invocation per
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
    const sp = cmd.split || [];
    const readings = globalReadings(w, o, i, dir, sp);
    if (readings === null) {
      out.push({ sub: SUBST, args: [], values: {}, every: {}, opaque: true, globals: [], dir, text: cmd.text, seq, at: i, first, capped: true, cmd });
      continue;
    }
    for (const { j, globals, dir: d, hidden, hiddenKey, split, splits } of readings) {
      if (j >= w.length) {
        // No subcommand in sight: xargs may append one, and an option's value that is an expansion
        // may split into one (git -C $V --hard).
        if (viaXargs || split) out.push({ sub: SUBST, args: [], values: {}, every: {}, opaque: true, globals, dir: d, text: cmd.text, seq, at: i, first: viaXargs ? false : first, cmd });
        continue;
      }
      // An option or value the shell splits may hold the subcommand, the written one then an argument:
      // a reading of its own whose subcommand cannot be seen (rule 19), beside the written one.
      if (splits) out.push({ sub: SUBST, args: [], values: {}, every: {}, opaque: true, globals, dir: d, text: cmd.text, seq, at: i, first, cmd, splitSub: true });
      const n = normalize(w[j], w.slice(j + 1), o.slice(j + 1), sp.slice(j + 1));
      // Variables prefixed to this command (rule 20 passes the repository and config ones to its git).
      const leadEnv = {};
      lead.forEach((x, k) => { const m = /^([A-Za-z_][A-Za-z0-9_]*)=(.*)$/s.exec(x); if (m) leadEnv[m[1].toUpperCase()] = o[k] ? SUBST : m[2]; });
      out.push({
        sub: o[j] ? SUBST : w[j], args: n.args, values: n.values, every: n.every, opaque: n.opaque || hidden || viaXargs,
        globals, dir: d, text: cmd.text, seq, at: i, leadEnv, first, writes,
        cmd, j, rawArgs: w.slice(j + 1), rawOpaque: o.slice(j + 1), valueOpaque: n.valueOpaque, splitValue: n.splitValue, hiddenConfig: hidden,
        hiddenConfigKey: hiddenKey, viaXargs,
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
// The privacy section a push is scanned with, and the level beside it: { privacy, refusals, from }
// or { error }. The repository is its git common dir (with the push's own --git-dir, --work-tree
// and environment), never its work tree, compared by dirId, so a worktree of this guard's own
// repository however its gitdir is spelled, or its commits pushed through another work tree, is
// this repository and takes the loaded policy's section, a line that sets a REPO_LOCATE variable
// included. Every other push fails closed unless its own policy can be established: when either
// common dir has no identity, their paths are compared instead (normPath), equal paths being this
// repository and different ones an error (the push cannot be shown to be this repository's); so is
// a push in another repository whose line sets a REPO_LOCATE variable (the scan's git would not see
// it) or whose work tree is not its own (a plain rev-parse at that top-level must name the
// top-level itself and the same common dir: not a --work-tree subdirectory or parent, nor a
// repository without a work tree). That repository's top-level holding .claude/hooks/policy.json:
// scanned under that file's privacy section alone (from: that file), as a session started there
// loads it: the base defaults with the keys that section sets (loadSection reads the section and
// git.refusals, the file's other keys unread), so nothing of the guard's allow or identities
// reaches that push. refusals is that file's git.refusals (ADR 0039), the one git key read there,
// balanced when it sets none; the loaded policy's own level otherwise. That section or that level
// malformed, or the file unreadable, is an error naming it; no file there keeps the guard's own
// section (the row's limit).
const NOT_OWN_TOP = 'confirm the pushed repository\'s own top-level (a --work-tree, or a work tree, that is not its own); ' +
  'push it with git -C <its top-level> and no --work-tree';
function privacyFor(scan, g, policy) {
  const own = { privacy: policy.privacy, refusals: policy.git.refusals, from: null };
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
  return {
    privacy: Object.assign({}, DEFAULTS.privacy, theirs.section || {}),
    refusals: theirs.refusals === undefined ? DEFAULTS.git.refusals : theirs.refusals,
    from: file,
  };
}

// The push's scan context and the pushed repository's section and level: { g, pr } or { error }.
function pushedPolicy(scan, inv, policy) {
  const g = gitContext(inv);
  if (g.error) return g;
  const pr = privacyFor(scan, g, policy);
  return pr.error ? pr : { g, pr };
}
// A plain line (test 2(g), ADR 0039 section 3, "A plain line"): rule 20 hands the scan a push's URLs
// only when the whole line is one closed form, so the place is read from the config files git reads
// and the session's environment, never from the line:
//   [cd <dir> &&] [git <globals> fetch <words> &&] git <globals> push <words>
// Every other line is not plain, whatever it holds. Three parts, each asked on its own:
// 1. the text (ctx.line, in ctx.dialect): only ASCII letters, digits, blanks and _ - . / : =, an & only
//    as one of a pair &&, and in PowerShell \; one && for each command part 2 lists but the last; in
//    PowerShell no word that starts with one - (not two) and holds a . (Windows PowerShell splits it);
// 2. the commands (ctx.cmds, commandsOf's list): at most one directory change in 2(d) part 3's form
//    (cdForm), at most one fetch test 2(b) accepted for this push (fetchPassed), and the push, in that
//    order and nothing else; each on the line itself at the top level, unredirected, after no call or
//    dot operator, every word visible, followed by && unless it is the push, which ends the line; and
//    no redirection without a command word;
// 3. the git commands' own words, the push's and the fetch's: the command word is exactly git or
//    git.exe, opening its command; one reading, and one git word in the command; no global option but
//    -C, --git-dir, --work-tree (each value passing the path test of 2(d) part 3 as a path git
//    resolves) and --no-pager; the push has no option that is, or abbreviates, --receive-pack or
//    --exec (as RUNS_OR_WRITES compares).
// It follows no variable and lists no name or key.
const PLAIN_GLOBALS = new Set(['-C', '--git-dir', '--work-tree', '--no-pager']);
const PLAIN_PATHS = new Set(['-C', '--git-dir', '--work-tree']);
const PLAIN_OPTS = ['--receive-pack', '--exec'];
const PLAIN_TEXT = { bash: /^[A-Za-z0-9 _\-./:=&]*$/, powershell: /^[A-Za-z0-9 _\-./:=&\\]*$/ };
function plainGit(inv, ctx, dialect) {
  const cmd = inv.cmd;
  if (!cmd || inv.at !== 0 || !['git', 'git.exe'].includes(cmd.words[0])) return false;
  if (inv.opaque || inv.sub === SUBST || (ctx.invsByCmd.get(cmd) || []).length !== 1) return false;
  return inv.globals.every(([o, v]) => PLAIN_GLOBALS.has(o) && (!PLAIN_PATHS.has(o) || pathOk(v, 'git', dialect)));
}
function plainPush(inv, ctx, fetchPassed) {
  const dialect = ctx.dialect === 'powershell' ? 'powershell' : 'bash';
  const text = ctx.line;
  // Part 1, the text.
  if (typeof text !== 'string' || !PLAIN_TEXT[dialect].test(text)) return false;
  if (text.includes('&&&') || text.split('&&').some((t) => t.includes('&'))) return false;
  if (dialect === 'powershell' && text.split(' ').some((w) => /^-(?!-)/.test(w) && w.includes('.'))) return false;
  const ands = text.split('&&').length - 1;
  // Part 2, the commands.
  const list = ctx.cmds;
  if (list.bareRedirect || list.length < 1 || list.length > 3 || ands !== list.length - 1) return false;
  for (const [k, { cmd }] of list.entries()) {
    if (cmd.fromData || cmd.nested || cmd.redirected || cmd.call || cmd.dot) return false;
    if ((cmd.opaque || []).some(Boolean) || (cmd.unsure || []).some(Boolean)) return false;
    if (k < list.length - 1 ? cmd.after !== '&&' : cmd.after !== undefined) return false;
  }
  if (list[list.length - 1].cmd !== inv.cmd) return false;
  const before = list.slice(0, -1).map(({ cmd }) => cmd);
  if (before.length > 0 && cdForm(before[0])) before.shift();
  if (before.length > 1) return false;
  if (before.length === 1) {
    // The fetch: one git word, a fetch, meeting part 3, and the one test 2(b) accepted for this push.
    const f = ctx.invsByCmd.get(before[0]) || [];
    if (!fetchPassed || f.length !== 1 || f[0].sub !== 'fetch' || !plainGit(f[0], ctx, dialect)) return false;
    if (!ctx.acceptedFetches(inv).includes(f[0])) return false;
  }
  // Part 3, the push's own words.
  if (!plainGit(inv, ctx, dialect)) return false;
  return !inv.args.some((a) => { const nm = a.split('=')[0]; return nm.length > 2 && nm.startsWith('--') && PLAIN_OPTS.some((o) => o.startsWith(nm)); });
}

// What the scan finds in what this push sends: { hits, pairing, paired, from, refusals, notPlain } or
// { error }; from is the pushed repository's policy file when the scan ran under that file's privacy
// section alone (privacyFor), else null; refusals is the pushed repository's level, which the scan is
// handed with the mark that the push pairs nothing (a send-pack, or notPlain: a push whose line is not
// plain; test 2(g), ADR 0039 section 3). scan is the required module; known, when given, is
// pushedPolicy's answer for this inv.
function privacyCheck(scan, inv, policy, known, notPlain) {
  const k = known || pushedPolicy(scan, inv, policy);
  if (k.error) return k;
  const { g, pr } = k;
  const p = {
    words: positionals(inv.args), repo: inv.values['--repo'], del: has(inv.args, '--delete', '-d'),
    all: has(inv.args, '--all', '--branches'), tags: has(inv.args, '--tags'), followTags: has(inv.args, '--follow-tags'),
  };
  let src;
  try { src = scan.pushSources(g, p); } catch (e) {
    if (e instanceof scan.ScanError) return { error: e.message };
    throw e;
  }
  const sendPack = inv.sub === 'send-pack';
  return Object.assign({}, scan.scanPush(g, src.refs, src.remote, pr.privacy, undefined, pr.refusals, sendPack || Boolean(notPlain)),
    { from: pr.from, refusals: pr.refusals, notPlain: Boolean(notPlain) && !sendPack });
}
// Rule 20's sentence when a hit's class is allow (ADR 0039, contract 5.5 and section 8 item 8): the
// tripwire's route at strict and balanced, the owner's. At broad the hit is the judge's (hitsAdvice).
const ALLOW_SENTENCE = 'An allow hit is a privacy.allow entry an outgoing commit adds with no recorded ruling; after asking ' +
  'the user, the main session runs node .claude/hooks/privacy-scan.js --allow-owner <literal> --words "<the owner\'s words>" ' +
  'in that repository for each such entry, and the push is run again.';
// Rule 20's addition to the hit advice when the scan ran under the pushed repository's own section.
const aloneNote = (file) => `Scanned under ${file}'s privacy section alone, as a session in that repository scans, ` +
  `not this repository's: a lift for these commits goes in ${file}; node .claude/hooks/privacy-scan.js run inside ` +
  'that repository reads the same section.' + (judgeInstalled() ? ' The judge\'s form and --allow are run there too.' : '');

// Rule 20's advice on hits (ADR 0039 contract, section 6; P9 part 2, A1 and A7), by group, from the hits
// present and the pushed repository's level:
//   fix: secret, session, transcript, a hit that holds a never-file word (the scan's never mark),
//     this machine's user or host name at strict, and at broad a field's hit (an author, committer or
//     tagger is never the judge's, at any level: the owner's re-answer of 2026-12-14);
//   judge: email, host and home outside a field; at broad also this machine's name and an allow hit;
//   owner (the coordinator asks, ADR 0039 item 6's second path): this machine's name at balanced; below
//     broad a field's hit beside others, and an allow hit.
// A hit is a field's when the scan set its person. The level is the pushed repository's (s.refusals).
const JUDGE_MD = '.claude/skills/commit/judge.md';
// Whether this tree holds the judge: judge.md under the guard's own .claude/, never the pushed repository's. A project
// whose update.exclude names .claude/skills/commit/ takes the guard without it, and the judged group's sentence then
// names no judge (the 2026-12-16 fit reviews). Only the advice text reads it; what is refused does not change.
const judgeInstalled = () => fs.existsSync(path.resolve(__dirname, '..', 'skills', 'commit', 'judge.md'));
const FIX_CLASSES = new Set(['secret', 'session', 'transcript']);
function hitGroup(h, lv) {
  if (FIX_CLASSES.has(h.class) || h.never === true) return 'fix';
  if (h.class === 'word') return lv === 'strict' ? 'fix' : lv === 'broad' ? 'judge' : 'owner';
  if (h.person !== undefined) return lv === 'broad' ? 'fix' : 'owner';
  if (h.class === 'allow') return lv === 'broad' ? 'judge' : 'owner';
  return 'judge';
}
// How a group names its hits: by class, a field's as such, a word by what it is.
function hitLabel(h) {
  if (h.person !== undefined) return h.never === true ? 'author, committer or tagger holding a never-file word' : 'author, committer or tagger';
  if (h.class === 'word') return h.never === true ? 'a never-file word' : 'this machine\'s user or host name';
  if (h.never === true) return `${h.class} holding a never-file word`;
  return h.class;
}
const labelsOf = (hs) => [...new Set(hs.map(hitLabel))].join(', ');
const SECRET_FIRST = 'A secret hit is fixed first: nothing here is judged, and no one is asked about it, until the push ' +
  'is refused again without it.';
const PLAIN_FORM = 'git push <remote> <branch> on a line of its own with nothing quoted, at most after one cd <dir> && and ' +
  'one git fetch <remote> && in that order; no other command, variable, redirection, pipe, comment, quote or expansion on ' +
  'the line, and no git option before push but -C, --git-dir, --work-tree or --no-pager';
function hitsAdvice(s) {
  const lv = s.refusals || 'balanced';
  const by = { fix: [], judge: [], owner: [] };
  for (const h of s.hits) by[hitGroup(h, lv)].push(h);
  const parts = [];
  if (s.hits.some((h) => h.class === 'secret')) parts.push(SECRET_FIRST);
  parts.push('Fix: write ~, <repo>, a role or a placeholder, or delete it, and fold the edit into the unpushed commit ' +
    '(amend, or reset --soft and one new commit).');
  // A field's hit at broad is fixed, but the owner's own entry or line still passes it: it takes its own sentence.
  const fieldFix = by.fix.filter((h) => h.person !== undefined && h.never !== true);
  const neverLifted = by.fix.filter((h) => !fieldFix.includes(h));
  if (neverLifted.length > 0) parts.push(`Fixed only, never lifted: ${labelsOf(neverLifted)}.`);
  // A field holding a never-file word: no list passes it and no text edit fixes it (the P9 part 2 review, 2-2).
  if (neverLifted.some((h) => h.person !== undefined)) {
    parts.push('An author, committer or tagger holding a never-file word is re-authored (commit skill), and its ' +
      'Signed-off-by line with it.');
  }
  if (fieldFix.length > 0) parts.push(FIELD_FIX);
  if (by.judge.length > 0 && !judgeInstalled()) {
    // No judge here: the hits it would take are fixed, or below broad the owner's ruling lifts them.
    parts.push(`Judged classes (${labelsOf(by.judge)}), and no judge is installed in this tree: report this refusal ` +
      'unchanged; the text is fixed' + (lv === 'broad' ? '.' : ', or the owner rules on it (node .claude/hooks/privacy-scan.js ' +
      '--allow-owner, from the main session after asking).'));
  } else if (by.judge.length > 0) {
    let t = `Judged (${labelsOf(by.judge)}): report this refusal unchanged; if the text is yours and plainly personal, ` +
      `fix it, otherwise the coordinator has it judged (commit skill, ${JUDGE_MD}).`;
    if (lv === 'strict') t += ' At strict the judge only drafts: the owner rules on each item before anything is applied.';
    if (lv === 'broad') {
      t += ' At broad no one is asked: what the judge does not pass is fixed.';
      if (by.judge.some((h) => h.class === 'allow')) {
        t += ' An allow hit is a privacy.allow entry an outgoing commit adds with no recorded ruling; the judge rules on it, ' +
          'and privacy-scan.js --allow records a pass in the verdict file.';
      }
    }
    parts.push(t);
  }
  if (by.owner.length > 0) {
    if (by.owner.some((h) => h.class === 'word' && h.person === undefined)) {
      parts.push('This machine\'s user or host name is the owner\'s: ask the user, then an entry in ' +
        '~/.claude/privacy-allow.txt (the owner\'s own value), from the main session.');
    }
    if (by.owner.some((h) => h.person !== undefined)) {
      parts.push('An author, committer or tagger hit is the owner\'s: ask the user whether that identity may publish here. ' +
        'On yes, the main session adds it to privacy.identities in .claude/hooks/policy.json' +
        (lv !== 'strict' && s.pairing && s.pairing.urls
          ? `, or writes a line <prefix> <Name> <email> in ${IDS_FILE} for this remote alone (this push lands at ` +
            `${s.pairing.urls.join(', ')}; the prefix is that text or a parent of it)`
          : '') +
        ', and the push is run again; on no, the commits are re-authored first.');
    }
    if (by.owner.some((h) => h.class === 'allow')) parts.push(ALLOW_SENTENCE);
  }
  parts.push('No agent edits privacy.allow or the owner\'s files by hand, and nothing in a brief lifts this. ADR 0018.');
  return parts.join(' ');
}
// Rule 20's sentence when every hit is an author, committer or tagger field (ADR 0036 item 6, sibling
// section 6): up to three distinct identities, each as its commit holds it. A hit is a field's when the
// scan's personHits set its person, never by its where (a file name can end in " author"). By the
// pushed repository's level (ADR 0039 section 8 item 7): at strict today's sentence, which does not
// name the identities file; at balanced the sentence that offers a line of
// ~/.claude/privacy-identities.txt for this push's places (s.pairing.urls), or says the push has none
// the scan reads, and names malformed lines by number. At broad no one is asked and no judge is
// launched (the owner's re-answer of 2026-12-14: a field is never the judge's): the field is fixed by
// re-signing, or waits for the owner's own entry or line (FIELD_FIX); with no place, a line of that
// file pairs it only from a plain line.
const IDS_FILE = '~/.claude/privacy-identities.txt';
const FIELD_FIX = 'At broad an author, committer or tagger that no privacy.identities entry and no line of ' +
  `${IDS_FILE} holds is fixed, with no judge and no one asked: a commit made in this clone is re-signed with the ` +
  'listed identity (commit skill) only when the pushed repository\'s privacy.identities holds exactly one entry, and ' +
  'the closing report names each re-signed commit by its short sha; otherwise the push waits for the owner\'s own entry ' +
  'in privacy.identities or line in that file, and the report says so.';
const lineNums = (ns) => (ns.length > 10 ? `${ns.slice(0, 10).join(', ')} and ${ns.length - 10} more` : ns.join(', '));
function fieldsOnly(hits, s) {
  const ids = [...new Set(hits.map((h) => h.person))].slice(0, 3);
  if (s && s.refusals !== 'strict' && (s.pairing || s.refusals === 'broad')) {
    const urls = s.pairing ? s.pairing.urls : null;
    const bad = (s.pairing && s.pairing.malformed) || [];
    const malformed = bad.length > 0
      ? `Line${bad.length === 1 ? '' : 's'} ${lineNums(bad)} of ${IDS_FILE} ${bad.length === 1 ? 'is' : 'are'} malformed and ` +
        'skipped. '
      : '';
    const head = `Every hit is an author, committer or tagger of what this push sends (${ids.join('; ')}); neither the pushed ` +
      `repository's privacy.identities nor a line of ${IDS_FILE} lists them for this push. `;
    if (s.refusals === 'broad') {
      const where = urls
        ? `This push lands at ${urls.join(', ')}. `
        : s.notPlain
          ? 'This push\'s line is not plain, so the scan reads no place for it and no line of that file can pair it; a ' +
            `line pairs it only on a push from a plain line with the remote's name (${PLAIN_FORM}). `
          : 'This push has no place the scan reads (a URL or path on the line, send-pack, or a push URL that is not read as ' +
            `one place), so no line of that file can pair it; a line pairs it only on a push from a plain line with the ` +
            `remote's name (${PLAIN_FORM}). `;
      return `${head}${where}${malformed}${FIELD_FIX} No agent, brief or hook grant edits either list. ADR 0018.`;
    }
    // Not plain: says so and gives the form, naming no value from the line (the reason quotes the line already).
    const where = urls
      ? `This push lands at ${urls.join(', ')}. `
      : s.notPlain
        ? 'This push\'s line is not plain, so the scan reads no place for it and no line of that file can pair it. An ' +
          `identity that file pairs is pushed from a plain line: ${PLAIN_FORM}. `
        : 'This push has no place the scan reads (a URL or path on the line, send-pack, or a push URL that is not read as ' +
          'one place), so no line of that file can pair it. ';
    const yes = urls
      ? `On yes, either: for this remote alone, the main session writes the line <prefix> <Name> <email> in ${IDS_FILE}, the ` +
        `prefix being ${urls.length === 1 ? 'that text' : 'each of those texts, one line each,'} or a parent of it, and the push ` +
        'is run again; or, for every remote of the repository, the main session adds it to privacy.identities in ' +
        '.claude/hooks/policy.json, commits that edit, and the push is run again'
      : 'On yes, the main session adds it to privacy.identities in .claude/hooks/policy.json, commits that edit, and the push ' +
        'is run again';
    return `${head}${where}${malformed}Ask the user ` +
      `whether this identity may publish here. ${yes}; no agent, brief or hook grant edits either list. On no, the commits ` +
      'are re-authored first. ADR 0018.';
  }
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
// Test 2(b) asked and failed (ADR 0039 contract, section 8 item 9): the part that failed, in place of
// "fetch is not a read-only command", and what to drop or change. The log line does not change.
const FETCH_PART = {
  1: { why: 'the fetch names a refspec or URL with ":", or an option or variable that can write a branch or run a program, ' +
    'or its output goes to a file or into a command',
    fix: 'Drop that word, redirection or pipe from the fetch, or run the push on a line of its own.' },
  2: { why: 'this repository\'s fetch config can write outside refs/remotes/ and refs/tags/, or could not be read',
    fix: 'Run the push on a line of its own.' },
  3: { why: 'a fetch beside a push is read-only only when the push sends the current branch or branches it names, and no tags; ' +
    'this one sends more, or could not be read so (a send-pack never is)',
    fix: 'Run the push on a line of its own, or push the current branch or existing branches it names, with no tags.' },
};
// Test 2(c) asked and failed (ADR 0039 contract, section 2(c); P10): the part that failed, in place of
// "<sub> is not a read-only command", and what to do. No sentence names a command that sets the hooks path:
// that is the owner's choice per clone. The log line adds fact hook-active and factWhy.
const HOOK_PART = {
  arguments: { why: 'add, commit, commit-tree and tag pass beside a push only when every word but an option\'s value can be seen, ' +
    'and this one holds a word that cannot', fix: 'Write that word out, or run the push on a line of its own.' },
  option: { why: 'add, commit, commit-tree and tag pass beside a push only with no option or variable that can run a program or ' +
    'write a file, and no redirection or pipe; this one has one', fix: 'Drop that option, variable, redirection or pipe, or run the push on a line of its own.' },
  'push-option': { why: 'the push itself carries an option or variable that can run a program or write a file, or a redirection or ' +
    'pipe, so its pre-push hook cannot stand in for the scan', fix: 'Drop that from the push, or run the push on a line of its own.' },
  'push-program': { why: 'the push names --receive-pack or --exec, a program that runs before its pre-push hook',
    fix: 'Drop that option from the push, or run the push on a line of its own.' },
  'push-send-pack': { why: 'a send-pack runs no pre-push hook', fix: 'Push with git push, or run the push on a line of its own.' },
  'push-env': { why: 'the push passes this test only as a bare git push, and here a variable, a word before git or a command ' +
    'that sets the environment can change the config git reads or the policy its pre-push hook\'s scan reads',
    fix: 'Drop the variable, wrapper or environment change, or run the push on a line of its own.' },
  cd: { why: 'a directory change on the line goes where the guard does not follow (cd or pushd with no directory, -, ~, or ' +
    'popd), so it cannot tell which clone the push runs in', fix: 'Change to an absolute directory, or run the push on a line of its own.' },
  shape: { why: 'the line holds a command or form this test does not read (it reads only git, a directory change joined by && ' +
    'to the push, and true, :, echo or printf, joined by && or ;), so it cannot tell what runs before the push',
    fix: 'Run the push on a line of its own.' },
  'hook-file': { why: 'a word on the line names this clone\'s hooks path, so the hook the guard read may change before the push ' +
    'runs it', fix: 'Drop that word, or run the push on a line of its own.' },
  state: { why: 'this clone\'s hooks path does not hold the scan\'s pre-push hook, so nothing would scan what this line commits',
    fix: 'Run the push on a line of its own.' },
  probe: { why: 'git, or the pre-push file on this clone\'s hooks path, could not be read here, so the guard cannot tell that a hook ' +
    'would scan what this line commits', fix: 'Run the push on a line of its own.' },
};
const clipTo = (t, n) => (t.length > n ? `${t.slice(0, n)}...` : t);
// part: the part of test 2(b) that failed (1 to 3), or of test 2(c) (a HOOK_PART key), when the test was
// asked at the pushed repository's level; else the sentence is the one the line gets without the test.
const sharedLine = (c, part) => {
  const p = FETCH_PART[part] || HOOK_PART[part];
  return `The push shares its line with \`${clipTo(c.text, 80)}\`, which can change what the push sends ` +
    `(${p ? p.why : SHARED_WHY[c.why](c)}); the scan reads only commits that exist when it runs. ` +
    `${p ? p.fix : 'Run the push on a line of its own.'}`;
};
// Who is asked (ADR 0039 contract, section 6). At broad no advice of the guard says to ask: the broad
// question promises "you are never asked" (the owner, 2026-12-11). The level is the guard's own
// (git.refusals of the policy it loaded), in the as-if and held readings too; a malformed policy has none.
const atBroad = (ctx) => Boolean(ctx) && ctx.policy.git.refusals === 'broad';
// The floor's two forms: <what>. No agent lifts this; [ask the owner, who runs it from a terminal, or] <fix>.
const floor = (what, fix, ctx) => `${what}. No agent lifts this; ${atBroad(ctx) ? '' : 'ask the owner, who runs it from a terminal, or '}${fix}.`;
// A rule's own advice with its asking clause, dropped at broad (A8): asked ends the sentence at strict and
// balanced, and the sentence ends without it at broad.
const orAsk = (ctx, text, asked) => `${text}${atBroad(ctx) ? '.' : asked}`;
// Rule 20's error path has a prefix of its own; a hit and a shared line keep the rule's.
const SCAN_ERROR = 'cannot scan the outgoing commits';
const scanFailed = (reason, ctx) => `The scan could not read what this push sends (${reason}); no push leaves without it. ` +
  'Run node .claude/hooks/privacy-scan.js by hand and read its cannot line; ' +
  `${orAsk(ctx, 'fix the repository state (a commit on the branch, a configured remote, a readable never, allow or identities file)', ' or ask the user.')} ADR 0018.`;

// Read-only for rule 20 (sibling 3.3): a closed list of subcommands, and a closed test of what makes
// one of them run a program or write a file. A new git command is not read-only until listed here.
const READ_ONLY = new Set(['status', 'log', 'show', 'diff', 'diff-tree', 'rev-parse', 'rev-list', 'ls-remote', 'ls-files',
  'ls-tree', 'cat-file', 'describe', 'merge-base', 'for-each-ref', 'show-ref', 'name-rev', 'blame', 'shortlog',
  'count-objects', 'version', 'var']);
const RUNS_OR_WRITES = ['--output', '--ext-diff', '--upload-pack', '--exec'];
// Test 2(b) of ADR 0039 (sibling, section 2): fetch options that write a local branch or the branch's
// upstream, run a program, or fetch submodules. One that is, abbreviates or extends one of these
// keeps the refusal (--recurse-submodules-default included).
// --stdin reads refspecs the line does not show.
const FETCH_WRITES = ['--update-head-ok', '--refmap', '--upload-pack', '--recurse-submodules', '--set-upstream', '--stdin'];
// Part 1 of test 2(b), the fetch's own words. True when its words alone can make a fetch write more
// than refs/remotes/*, tags and FETCH_HEAD, or run a program: an argument holding ":" (a refspec a:b
// or +a:b, a URL), -u alone or in any short word (normalize splits -pu and -up into flags; a word it
// keeps whole, such as -o=u, is read as it stands), or a FETCH_WRITES option in any abbreviation.
// What a fetch with no refspec writes is its repository's (fetchRepoWrites, part 2).
function fetchWrites(inv) {
  if (inv.args.some((a) => a.includes(':'))) return true;
  if (inv.args.some((a) => /^-[^-]/.test(a) && a.includes('u'))) return true;
  return inv.args.some((a) => {
    const nm = a.split('=')[0];
    return nm.length > 2 && nm.startsWith('--') && FETCH_WRITES.some((f) => f.startsWith(nm) || nm.startsWith(f));
  });
}
// The read-only list's option, variable, redirection and pipe tests (rule 20; test 2(e) of ADR 0039
// asks them of a config read): true when the invocation's output goes to a file (> .git/refs/heads/main)
// or into a command that runs text (| sh), it has a -c, --config-env or --exec-path global option, a
// GIT_* or PAGER variable is prefixed or exported earlier on the line, or an option is, or abbreviates,
// one that runs a program or writes a file.
function runsOrWrites(inv) {
  if (inv.writes) return true;
  if (inv.globals.some(([o]) => ['-c', '--config-env', '--exec-path'].includes(o))) return true;
  if (Object.keys(Object.assign({}, inv.shellEnv || {}, inv.leadEnv || {})).some((k) => /^(GIT_|PAGER$)/i.test(k))) return true;
  return inv.args.some((a) => { const nm = a.split('=')[0]; return nm.length > 2 && nm.startsWith('--') && RUNS_OR_WRITES.some((f) => f.startsWith(nm)); });
}
// null when the invocation is read-only, else why not: 'arguments', 'subcommand' or 'option'.
// fetchOk: test 2(b) runs, so a fetch that fetchWrites clears is read-only too (balanced and broad).
function notReadOnly(inv, fetchOk) {
  if (inv.sub === SUBST || inv.opaque) return 'arguments';
  const fetch = Boolean(fetchOk) && inv.sub === 'fetch';
  if (!READ_ONLY.has(inv.sub) && !fetch) return 'subcommand';
  if (runsOrWrites(inv)) return 'option';
  // ls-remote runs a program when told to (-u, alone, bundled or glued) or when its address names a
  // transport helper (ext::).
  if (inv.sub === 'ls-remote' && (has(inv.args, '-u') || inv.args.some((a) => a.includes('::')))) return 'option';
  // A fetch that can write a local ref or run a program is not read-only, as without the test.
  if (fetch && fetchWrites(inv)) return 'subcommand';
  return null;
}
// Test 2(c) of ADR 0039 (contract, section 2(c)): the subcommands that may stand beside a push whose clone's
// hooks path holds the scan's pre-push, read as notReadOnly reads the list (every word seen but an option's
// dropped value, and the list's option, variable, redirection and pipe tests).
const HOOK_SUBS = new Set(['add', 'commit', 'commit-tree', 'tag']);
const hookWordsWhy = (inv) => {
  if (inv.sub === SUBST || inv.opaque) return 'arguments';
  return runsOrWrites(inv) ? 'option' : null;
};
// Commands that write a file from what is piped into them: a push piped into one fails 2(c)'s pipe test.
const PIPE_WRITERS = new Set(['tee', 'tee-object', 'out-file', 'set-content', 'sc', 'add-content', 'ac', 'sponge', 'dd']);
// Commands that set, unset or load variables for what runs after them (Bash and PowerShell), any name.
const ENV_SETTERS = new Set(['export', 'set', 'declare', 'typeset', 'unset', 'readonly', 'local', 'source', '.',
  'set-item', 'si', 'new-item', 'ni']);
// True when a command on the line can change the environment of a later command: an ENV_SETTERS word,
// a statement of assignments alone (HOME=/x; ...), a PowerShell $env: assignment or dot-source, or a
// word that names an env: item or [Environment]::SetEnvironmentVariable.
function setsEnv(c) {
  const w = c.words || [];
  if (w.length === 0) return false;
  if (ENV_SETTERS.has(w[0].toLowerCase()) || w.every(isEnvAssign) || /^\$\{?env:/i.test(w[0]) || c.dot) return true;
  return w.some((x) => /^env:/i.test(x) || /setenvironmentvariable/i.test(x));
}
// The push's own words under test 2(c): null when they pass, else which part: 'send-pack' (it runs no
// hook), 'program' (an option that is or abbreviates --receive-pack or --exec, whose program runs before
// the hook), 'option' (the list's option, variable, redirection and pipe tests, and a pipe into a command
// that writes a file) or 'env' (anything that can change the config git reads, the hooks path it finds or
// the policy the hook's scan reads: a variable of any name prefixed to the push, any word before its git
// word (env, sudo, nohup, command, exec, time and the like), a push in held text, or a command anywhere
// on the line that sets the environment (setsEnv)). The push passes only as a bare git push word.
function hookPushWhy(inv, ctx) {
  if (inv.sub !== 'push') return 'send-pack';
  if (inv.args.some((a) => abbreviates(a, PLAIN_OPTS))) return 'program';
  if (runsOrWrites(inv)) return 'option';
  for (let p = inv.cmd && inv.cmd.pipeInto; p; p = p.pipeInto) {
    if (p.writes || ((p.words || []).length > 0 && PIPE_WRITERS.has(base(p.words[0])))) return 'option';
  }
  if (!inv.cmd || inv.at !== 0 || inv.cmd.fromData || Object.keys(inv.leadEnv || {}).length > 0) return 'env';
  return ctx.cmds.some(({ cmd }) => setsEnv(cmd)) ? 'env' : null;
}
// A directory change on the line whose target the guard does not follow: cd or pushd with no directory,
// with - or a word starting ~, and any popd. resolveDir reads these as staying put, so test 2(c) could
// read the state of a clone the push does not run in; it refuses them instead.
const DIR_BACK = new Set(['popd', 'pop-location']);
function unsureDirChange(cmds) {
  return cmds.some(({ cmd }) => {
    const w = cmd.words || [];
    if (w.length === 0) return false;
    const head = w[0].toLowerCase();
    if (DIR_BACK.has(head)) return true;
    if (!DIR_CHANGES.bash.includes(head) && !DIR_CHANGES.powershell.includes(head)) return false;
    const args = w.slice(1).filter((x) => !/^--?[A-Za-z]/.test(x));
    return args.length === 0 || args.some((x) => x === '-' || x.startsWith('~'));
  });
}
// Test 2(c)'s shape of the line (contract, section 2(c), part 1): the test reads a line only in one known
// shape, and anything else refuses, so no list of what can change the push's environment or directory is
// needed. null when the line holds that shape, else the part: 'cd' (a directory change the guard does not
// follow, unsureDirChange's) or 'shape'. The shape:
// - the line's own commands (none from held text, none in a parenthesis, brace group, script block or a
//   substitution but one in a git word's own words), each ended by &&, ; or a newline, or by the end of the
//   text; no ||, &, call or dot operator, no redirection with no command word, and in Bash only the $ forms
//   shapeDollars passes, anywhere in the line's text; one pipe, from the push into tail,
//   head or cat with no file argument (in Bash), or into Select-Object -First or -Last <n> (in PowerShell);
// - each command in a substitution of a git word's own words (shapeNested): cat, echo, printf without -v
//   (in PowerShell echo or Write-Output with no option), or a git word the read-only list accepts, with no
//   redirection out, no call or dot operator; one in a substitution inside it is read by the same rule.
//   Any other refuses: such a command runs before the push, and a cd, rm or write there is not read;
// - each command: git opening its command (the push may carry more, which hookPushWhy reads); a directory
//   change in 2(d) part 3's form (cdForm) before the push, joined by && to every command up to the push,
//   so the push runs only where it moved; or true, :, echo or printf with every word seen, no redirection
//   and no -v (in PowerShell echo, Write-Output or Write-Host with no option). Any other command refuses.
const SHAPE_SINKS = new Set(['tail', 'head', 'cat']);
const SHAPE_NESTED = { bash: new Set(['cat', 'echo', 'printf']), powershell: new Set(['cat', 'echo', 'write-output']) };
const SHAPE_QUIET = { bash: new Set(['true', ':', 'echo', 'printf']), powershell: new Set(['echo', 'write-output', 'write-host']) };
const SHAPE_JOINS = new Set(['&&', ';', '\n']);
const SHAPE_COUNTS = new Set(['-n', '-c', '--lines', '--bytes']);
const seen = (c) => !(c.opaque || []).some(Boolean) && !(c.unsure || []).some(Boolean) && !c.words.some((w) => w.includes(SUBST));
function shapeSink(c, dialect) {
  if (!c || c.nested || c.fromData || c.call || c.dot || c.redirected || !seen(c)) return false;
  if (c.after !== undefined && !SHAPE_JOINS.has(c.after)) return false;
  const a = c.words.slice(1);
  // PowerShell: cat is Get-Content, and head and tail are not its own; Select-Object keeps the first or last lines.
  if (dialect === 'powershell') return c.words[0].toLowerCase() === 'select-object' && a.length === 2 && /^-(first|last)$/i.test(a[0]) && /^\d+$/.test(a[1]);
  if (!SHAPE_SINKS.has(c.words[0])) return false;
  if (c.words[0].toLowerCase() === 'cat') return a.every((w) => /^-./.test(w));
  return a.every((w, k) => /^-./.test(w) || (/^\d+$/.test(w) && k > 0 && SHAPE_COUNTS.has(a[k - 1])));
}
// Bash runs code inside a word's expansion, in the shell itself and unlisted by the parser: arithmetic that
// assigns ($[HOME=1], a substring offset ${x:HOME=3}, a subscript ${x[HOME=4]}), an assignment (${x:=...}),
// a prompt expansion (${x@P}, which runs substitutions), a ${ ...; } substitution. Bash also builds such a
// form from other text before expanding it: a backslash-newline is removed ($\<newline>[HOME=1]), and brace
// expansion leaves a $ as the end of an alternative ({$,}[HOME=1]). So test 2(c) reads the line's raw text,
// quoted or not (a single-quoted or quoted-heredoc text holding another form refuses too), refuses any
// backslash-newline (any CRs between them included: Git Bash continues a line so), and passes a $ only by the character after it (DOLLAR_NEXT): a name start or a digit
// ($NAME, $1), a special parameter's (@*#?$!-; the second $ of $$ is skipped), ' ($'...'), ( not followed by
// a second ( ($( ), whose commands shapeNested reads; backticks hold no $), or { when PLAIN_BRACE matches
// (${NAME}, ${1}). Any other next character refuses: [, ", (( , a blank, the end, \, , or }.
const PLAIN_BRACE = /^\$\{(?:[A-Za-z_][A-Za-z0-9_]*|[0-9]+|[@*#?$!-])\}/;
const DOLLAR_NEXT = /^[A-Za-z_0-9@*#?$!\-']$/;
function shapeDollars(text) {
  if (/\\\r*\n/.test(text)) return false;
  for (let i = text.indexOf('$'); i >= 0; i = text.indexOf('$', i + 1)) {
    const n = text[i + 1] || '';
    if (n === '$') { i++; continue; }
    if (DOLLAR_NEXT.test(n)) continue;
    if (n === '(' && text[i + 2] !== '(') continue;
    if (n === '{' && PLAIN_BRACE.test(text.slice(i))) continue;
    return false;
  }
  return true;
}
// A command in a substitution of a git word's own words: true when it is on the short list above.
function shapeNested(c, ctx, dialect) {
  if (!c.inSubst || c.fromData || c.call || c.dot || c.writes) return false;
  const invs = ctx.invsByCmd.get(c) || [];
  if (invs.length > 0) return invs.every((i) => i.at === 0 && notReadOnly(i) === null);
  const head = dialect === 'powershell' ? c.words[0].toLowerCase() : c.words[0];
  if (!SHAPE_NESTED[dialect].has(head)) return false;
  if (dialect === 'powershell') return !c.words.slice(1).some((w) => /^-/.test(w));
  return !(head === 'printf' && c.words.slice(1).some((w) => /^-v/.test(w)));
}
// Commands lexed from the substitutions in c's words (the parser lists them just before c).
const subCount = (c, dialect) => (c.subs || []).reduce((n, texts) => n + (texts || []).reduce((m, t) => m + parse(t, dialect).commands.length, 0), 0);
function hookShapeWhy(inv, ctx) {
  const list = ctx.cmds;
  const dialect = ctx.dialect === 'powershell' ? 'powershell' : 'bash';
  if (list.bareRedirect || (dialect === 'bash' && !shapeDollars(String(ctx.line || '')))) return 'shape';
  const top = list.map(({ cmd }) => cmd).filter((c) => !c.nested && !c.fromData);
  const pushAt = top.indexOf(inv.cmd);
  if (pushAt < 0 || list.some(({ cmd }) => cmd.fromData)) return 'shape';
  const sink = inv.cmd.after === '|' ? inv.cmd.pipeInto : null;
  if (inv.cmd.after === '|' && !(top[pushAt + 1] === sink && shapeSink(sink, dialect))) return 'shape';
  let pending = 0;
  for (const { cmd } of list) {
    if (cmd.nested) { if (!shapeNested(cmd, ctx, dialect)) return 'shape'; pending++; continue; }
    if (cmd === sink) { if (pending > 0) return 'shape'; continue; }
    const invs = ctx.invsByCmd.get(cmd) || [];
    if (pending !== (invs.length > 0 ? subCount(cmd, dialect) : 0)) return 'shape';
    pending = 0;
    if (cmd.call || cmd.dot) return 'shape';
    if (cmd !== inv.cmd && cmd.after !== undefined && !SHAPE_JOINS.has(cmd.after)) return 'shape';
    if (cmd === inv.cmd) continue;
    if (invs.length > 0) {
      if (!invs.every((i) => i.at === 0)) return 'shape';
      continue;
    }
    const head = cmd.words[0].toLowerCase();
    if (DIR_BACK.has(head) || DIR_CHANGES.bash.includes(head) || DIR_CHANGES.powershell.includes(head)) {
      if (!cdForm(cmd)) return unsureDirChange([{ cmd }]) ? 'cd' : 'shape';
      const k = top.indexOf(cmd);
      if (k > pushAt || top.slice(k, pushAt).some((c) => c.after !== '&&')) return 'shape';
      continue;
    }
    const quiet = SHAPE_QUIET[dialect].has(dialect === 'powershell' ? head : cmd.words[0]) && !cmd.redirected && seen(cmd) &&
      !cmd.words.slice(1).some((w) => (dialect === 'powershell' ? /^-/.test(w) : head === 'printf' && /^-v/.test(w)));
    if (!quiet) return 'shape';
  }
  return pending > 0 ? 'shape' : null;
}
// True when a word on the line, or a redirection's target, names a path in the hooks directory hooksDir
// (the directory itself or anything under it), resolved against its command's directory: rm, : >, tee,
// Remove-Item or Tee-Object aimed at the hook file the guard read. A word that holds an expansion is not
// read; nor is a parent of the directory.
const REDIRECT_TARGET = /(?:\d|&|\*)?>{1,2}\|?\s*(?:"([^"]*)"|'([^']*)'|([^\s;&|()<>]+))/g;
function namesHookPath(cmds, hooksDir) {
  const home = normPath(hooksDir);
  const inside = (p) => { const n = normPath(p); return n === home || n.startsWith(`${home}/`); };
  for (const { cmd, dir } of cmds) {
    const words = (cmd.words || []).slice();
    for (const m of (cmd.text || '').matchAll(REDIRECT_TARGET)) words.push(m[1] !== undefined ? m[1] : m[2] !== undefined ? m[2] : m[3]);
    for (const w of words) {
      if (typeof w !== 'string' || w === '' || w.includes(SUBST)) continue;
      for (const part of [w, ...w.split('=').slice(1)]) {
        if (part === '') continue;
        let p = part.replace(/\\/g, '/').replace(/^~(?=$|\/)/, process.env.HOME || process.env.USERPROFILE || '~');
        if (process.platform === 'win32') p = p.replace(/^\/([a-zA-Z])(\/|$)/, '$1:/');
        if (inside(path.resolve(dir || '.', p))) return true;
      }
    }
  }
  return false;
}
// Test 2(c), the pushed repository's state, read in the push's scan context g: null when git would run the
// scan's pre-push hook, else 'state' (no hooks path set; no regular file pre-push in it, resolved against
// the top level; off Windows, not executable by this user; its text lacks privacy-scan.js or --pre-push)
// or 'probe' (git failing or timing out, no top level, the file unreadable, over 64 KB or holding a NUL
// byte). { why, dir }: dir is the hooks directory when the value was read (for namesHookPath). The value
// is never logged or printed.
function hookState(g) {
  const hp = configGet(g, ['--type=path', '--get', 'core.hooksPath']);
  if (hp === null) return { why: 'probe' };
  if (!hp.set || hp.value === '') return { why: 'state' };
  const top = gitProbe(g, ['rev-parse', '--show-toplevel']);
  const t = top.status === 0 ? top.out.replace(/\r?\n$/, '') : '';
  if (t === '') return { why: 'probe' };
  const dir = path.resolve(t, hp.value);
  const f = path.join(dir, 'pre-push');
  const out = (why) => ({ why, dir });
  let st;
  try { st = fs.statSync(f); } catch (e) { return out(e && (e.code === 'ENOENT' || e.code === 'ENOTDIR') ? 'state' : 'probe'); }
  if (!st.isFile()) return out('state');
  if (st.size > CFG_MAX) return out('probe');
  if (process.platform !== 'win32') {
    try { fs.accessSync(f, fs.constants.X_OK); } catch (_) { return out('state'); }
  }
  let buf;
  try { buf = fs.readFileSync(f); } catch (_) { return out('probe'); }
  if (buf.length > CFG_MAX || buf.includes(0)) return out('probe');
  const text = buf.toString('latin1');
  return out(text.includes('privacy-scan.js') && text.includes('--pre-push') ? null : 'state');
}
// Parts 2 and 3 of test 2(b) (ADR 0039; contract, section 2(b)). Each git they run is read-only and
// has a timeout; a failure, a timeout or an answer they do not expect fails the part, and the line is
// then refused as without the test.
const PROBE_TIMEOUT = 20000;
// One read-only git in the context g ({ dir, pre, env }, as gitContext builds it): { status, out },
// status null on a timeout or a spawn failure.
function gitProbe(g, args) {
  const r = spawnSync('git', ['-C', g.dir, ...g.pre, ...args],
    { encoding: 'utf8', timeout: PROBE_TIMEOUT, windowsHide: true, env: g.env, maxBuffer: 16 * 1024 * 1024 });
  return { status: r.error ? null : r.status, out: r.stdout || '' };
}
// A git config read (--get, the value git uses: the last one set): { set: false } when unset (exit 1,
// no output), { set: true, value }, or null when git fails otherwise.
function configGet(g, args) {
  const r = gitProbe(g, ['config', ...args]);
  if (r.status === 1 && r.out === '') return { set: false };
  return r.status === 0 ? { set: true, value: r.out.replace(/\r?\n$/, '') } : null;
}
// Part 2, the fetch's repository: true when it maps no fetch outside refs/remotes/ and refs/tags/,
// read in the fetch's resolved directory with its own --git-dir and --work-tree (gitContext). Every
// remote is read, whichever the fetch names. Fails (true) outside a repository, on an entry in the
// common dir's branches/ or remotes/ (git's older remote files, which git config does not show;
// absent or empty passes), on a remote.*.fetch value that is neither negative (^) nor, less one
// leading +, mapped to refs/remotes/ or refs/tags/ (an unqualified destination is refs/heads/), and
// on any git failure or unreadable directory.
function fetchRepoWrites(inv) {
  const g = gitContext(inv);
  if (g.error) return true;
  const cd = gitProbe(g, ['rev-parse', '--path-format=absolute', '--git-common-dir']);
  const common = cd.status === 0 ? cd.out.trim() : '';
  if (common === '') return true;
  for (const d of ['branches', 'remotes']) {
    let entries;
    try { entries = fs.readdirSync(path.join(common, d)); } catch (e) {
      if (e.code === 'ENOENT') continue;
      return true;
    }
    if (entries.length > 0) return true;
  }
  const r = gitProbe(g, ['config', '--null', '--get-regexp', '^remote\\..*\\.fetch$']);
  if (r.status === 1 && r.out === '') return false;
  if (r.status !== 0) return true;
  // Each entry ends in NUL and holds the key, a newline and the value (no newline: a key with no value).
  const entries = r.out.split('\0');
  if (entries.pop() !== '') return true;
  return !entries.every((e) => {
    const nl = e.indexOf('\n');
    if (nl < 0) return false;
    const v = e.slice(nl + 1);
    if (v.startsWith('^')) return true;
    const s = v.startsWith('+') ? v.slice(1) : v;
    if (!s.includes(':')) return false;
    const dst = s.slice(s.indexOf(':') + 1);
    return dst.startsWith('refs/remotes/') || dst.startsWith('refs/tags/');
  });
}
// The long option a word is or abbreviates, among list (git takes any unambiguous prefix).
const abbreviates = (a, list) => { const nm = a.split('=')[0]; return nm.length > 2 && nm.startsWith('--') && list.some((f) => f.startsWith(nm)); };
// Part 3, the push: true when every ref it sends is HEAD or a local branch the line names, and it
// sends no tag. g is the push's scan context (pushedPolicy); scan the required privacy-scan module
// (its pushRemote picks a bare push's remote). Reads only config and rev-parse, never the network
// (pushSources asks the remote under push.default matching, which this refuses first).
function pushSendsBranches(scan, inv, g) {
  if (inv.sub !== 'push') return false; // send-pack reads its arguments otherwise: not read here
  // The words after the options; after -- every word is one (normalize keeps -- and what follows).
  const words = [];
  let rest = false;
  for (const a of inv.args) {
    if (rest) { words.push(a); continue; }
    if (a === '--') { rest = true; continue; }
    if (!a.startsWith('-')) { words.push(a); continue; }
    if (abbreviates(a, SENDS_MORE)) return false;
    // --recurse-submodules takes the next word as its value when it has no =, which moves the repository.
    if (abbreviates(a, ['--recurse-submodules']) && !a.includes('=')) return false;
  }
  if (words.some((w) => w.includes(SUBST))) return false;
  const ft = configGet(g, ['--type=bool', '--get', 'push.followTags']);
  if (!ft || (ft.set && ft.value !== 'false')) return false;
  const specs = words.slice(1);
  if (specs.length === 0) {
    // No refspec: its one source is HEAD, when nothing in config makes it more.
    let remote;
    try { remote = scan.pushRemote(g, words, inv.values['--repo']); } catch (_) { return false; }
    if (remote !== null) {
      const push = configGet(g, ['--get', `remote.${remote}.push`]);
      if (!push || push.set) return false;
      const mirror = configGet(g, ['--type=bool', '--get', `remote.${remote}.mirror`]);
      if (!mirror || (mirror.set && mirror.value !== 'false')) return false;
    }
    const def = configGet(g, ['--get', 'push.default']);
    return Boolean(def) && (!def.set || ['simple', 'current', 'upstream'].includes(def.value.toLowerCase()));
  }
  for (const w of specs) {
    if (w === 'tag') return false; // tag <name>
    const spec = w.startsWith('+') ? w.slice(1) : w;
    if (spec === ':') return false; // matching
    const at = spec.indexOf(':');
    const src = at < 0 ? spec : spec.slice(0, at);
    if (src.includes('*') || src.startsWith('-')) return false;
    if (src === '') { if (at < 0) return false; continue; } // :old deletes and sends nothing
    // --verify: without it a work-tree path prints as written.
    const r = gitProbe(g, ['rev-parse', '--verify', '--symbolic-full-name', src]);
    if (r.status !== 0) return false;
    const lines = r.out.replace(/\r?\n$/, '').split(/\r?\n/);
    if (lines.length !== 1 || !(lines[0] === 'HEAD' || lines[0].startsWith('refs/heads/'))) return false;
  }
  return true;
}
// Parts 2 and 3 for a push whose company test 2(b) changes: every fetch part 1 accepted has a clean
// repository, and the push sends only branches. g: the push's scan context. 0 when both hold, else the
// part that failed (2 or 3), for the advice (sharedLine).
function fetchTestFailed(scan, push, g, ctx) {
  for (const f of ctx.acceptedFetches(push)) {
    const k = JSON.stringify([f.dir, f.globals, f.leadEnv || {}, f.shellEnv || {}]);
    if (!ctx.fetchRepos.has(k)) ctx.fetchRepos.set(k, fetchRepoWrites(f));
    if (ctx.fetchRepos.get(k)) return 2;
  }
  return pushSendsBranches(scan, push, g) ? 0 : 3;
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
// Rules 14 and 15, the config clause (ADR 0039 contract, 2(f), its last paragraph): a config invocation's
// words read as git reads them, from the words as written (rawArgs): options, each with its value (the word
// after -f or -t, or after --file, --blob, --type, --default or --comment in any abbreviation without =), up
// to the first word that is not an option (a lone - included) or to --; from there every word is
// positional, whatever it starts with (git config k --get sets k to --get). { opts, pos }.
const configWords = (inv) => configOptions(inv.rawArgs || inv.args);
// The same reading of a list of words: the section subcommands read their options after the subcommand
// word, before the names (git 2.56.1: rename-section --local zz alias renames, zz --local alias fails).
function configOptions(w) {
  const opts = [];
  let k = 0;
  for (; k < w.length; k++) {
    const a = w[k];
    if (a === '--') { k++; break; }
    if (!a.startsWith('-') || a === '-') break;
    opts.push(a);
    if (a.startsWith('--')) {
      if (!a.includes('=') && a.length > 2 && CONFIG_VALUED.some((f) => f.startsWith(a))) k++;
      continue;
    }
    for (let c = 1; c < a.length; c++) {
      if (!CONFIG_VALUED_SHORT.includes(a[c])) continue;
      if (c === a.length - 1) k++;
      break;
    }
  }
  return { opts, pos: w.slice(k) };
}
// For git config: { unset } or { value } for the first positional key matching re, or null when none is
// written. A key is written unless it is the last word: the next word is its value (set and unset as the
// first positional are the subcommands; --unset and --unset-all in any abbreviation unset).
function configWrite(inv, re) {
  const { opts, pos } = configWords(inv);
  let rest = pos;
  let unset = opts.some((a) => abbreviates(a, ['--unset', '--unset-all']));
  if (rest[0] === 'unset') { unset = true; rest = rest.slice(1); } else if (rest[0] === 'set') rest = rest.slice(1);
  const k = rest.findIndex((a) => re.test(a));
  if (k < 0) return null;
  if (unset) return { unset: true };
  if (rest[k].includes('=')) return { value: rest[k].slice(rest[k].indexOf('=') + 1) };
  return k + 1 < rest.length ? { value: rest[k + 1] } : null;
}
// The sections a config invocation renames or removes (--rename-section, --remove-section in any
// abbreviation, or rename-section, remove-section as the first positional, whose options, -- included, are
// read before the names as configOptions reads them), each as its section's name less any subsection,
// lower-cased: { names, renamed } (renamed: the section of every name after the first of a rename, so the new
// name whatever else stands there).
function sectionsChanged(inv) {
  const { opts, pos } = configWords(inv);
  const sec = (s) => (typeof s === 'string' ? /^[^.\s"]*/.exec(s)[0].toLowerCase() : '');
  let words = null;
  let rename = false;
  if (opts.some((a) => abbreviates(a, ['--rename-section', '--remove-section']))) {
    words = pos;
    rename = opts.some((a) => abbreviates(a, ['--rename-section']));
  } else if (pos[0] === 'rename-section' || pos[0] === 'remove-section') {
    words = configOptions(pos.slice(1)).pos;
    rename = pos[0] === 'rename-section';
  }
  if (words === null) return { names: [], renamed: [] };
  return { names: words.map(sec), renamed: rename ? words.slice(1).map(sec) : [] };
}
// Sections whose rename or removal makes or drops a hooks path, an include or a hook (rule 14).
const HOOK_SECTIONS = ['core', 'include', 'includeif', 'hook'];
// git replace -l / --list with at most one pattern only lists replace refs (rule 12 allows it).
function listsReplaceRefs(args, opaque) {
  const rest = args.filter((a) => a !== '-l' && a !== '--list');
  return !opaque && args.length - rest.length === 1 && rest.length <= 1 && positionals(rest).length === rest.length;
}
// Rule 21: config that changes where a remote's URL leads or which remote a branch or push goes to,
// and the sections that hold it.
const REMOTE_URL_KEY = /^(remote\..+\.(url|pushurl)|url\..+\.(insteadof|pushinsteadof)|branch\..+\.(remote|pushremote)|remote\.pushdefault)(=|$)/i;
const REMOTE_SECTIONS = ['remote', 'url', 'branch'];
// A git config invocation's one action, from its words as git reads them (configWords): 'read' for get or
// list as the first positional, or a read option (--get, --get-all, --get-regexp, --get-urlmatch, --list in
// any abbreviation, -l in a short cluster); 'edit' for edit, --edit in any abbreviation or -e in a short
// cluster; else null. A read option after the first positional is a value: git config k --get sets k.
function configAction(inv) {
  const { opts, pos } = configWords(inv);
  if (pos[0] === 'get' || pos[0] === 'list') return 'read';
  if (pos[0] === 'edit') return 'edit';
  let edit = false;
  for (const a of opts) {
    if (a.startsWith('--')) {
      if (abbreviates(a, ['--get', '--get-all', '--get-regexp', '--get-urlmatch', '--list'])) return 'read';
      if (abbreviates(a, ['--edit'])) edit = true;
      continue;
    }
    for (let c = 1; c < a.length; c++) {
      if (a[c] === 'l') return 'read';
      if (a[c] === 'e') edit = true;
      if (CONFIG_VALUED_SHORT.includes(a[c])) break;
    }
  }
  return edit ? 'edit' : null;
}
// git remote subcommands that leave every URL as it is (add is judged by its name).
const REMOTE_KEEPS = new Set([undefined, 'show', 'get-url', 'prune', 'update', 'set-head', 'set-branches']);
// True when the repository at dir already has a remote of this name; false when that cannot be
// read (git remote add then refuses a name that exists by itself).
function remoteExists(dir, name) {
  const r = spawnSync('git', ['-C', dir, 'remote'], { encoding: 'utf8', timeout: 5000 });
  return !r.error && r.status === 0 && r.stdout.split(/\r?\n/).includes(name);
}
const HOOKS_KEY = /^core\.hookspath(=|$)/i;
const INCLUDE_KEY = /^include(if\..*)?\.path(=|$)|^include\./i;
const ALIAS_KEY = /^alias\./i;
const ALIAS_WHAT = 'An alias can wrap any command, so agents do not define one';
// Test 2(f) asked and failed (rules 14 and 15): the floor's form, with a note on the cause and the fix by why.
const CFG_WHY = {
  words: { note: '', fix: 'name the file by an absolute path or the null device, written out on the line' },
  line: { note: '', fix: 'run one git command under the variable, and no push' },
  state: { note: ' (the file, or the scope it stands in for, sets a hooks path, an include, a hook or an alias)', fix: 'run the command without that setting' },
  probe: { note: ' (the file or git could not answer the check here)', fix: 'name a readable file and run it from the repository\'s directory' },
};
const cfgFileAdvice = (what, why, ctx) => floor(`${what}${CFG_WHY[why].note}`, CFG_WHY[why].fix, ctx);

// ---------- Tests 2(d) and 2(e) of ADR 0039 (contract, sections 2(d) and 2(e)) ----------
// Both are asked at balanced and broad, the level being the guard's own (git.refusals of the policy it
// loaded), only when the rule would otherwise refuse, and never in test (d)'s as-if or held readings of a
// command word that is an expansion (ctx.hypothetical): there the rules refuse as at strict.
const factsAsked = (ctx) => !ctx.hypothetical && ['balanced', 'broad'].includes(ctx.policy.git.refusals);
// How many ways one git word's options read (globalReadings): the invocations of its command at its index.
const readingsOf = (inv, ctx) => (ctx.invsByCmd.get(inv.cmd) || []).filter((i) => i.at === inv.at).length;

// Test 2(d): discarding commands over work at stake (rules 5 to 9, 16, 17). The invariant: the command,
// run now, discards nothing (no tracked change, no untracked file git does not ignore, no commit that no
// branch, remote-tracking ref or tag still holds afterwards), and the check read the state the command
// acts on (the same directory, repository and config, nothing run between).
// The commands a directory change is followed in (part 3), by dialect: Bash's chdir is no builtin, and
// sl and Set-Location are PowerShell's, so in Bash those would leave the directory where it was.
const DIR_CHANGES = { bash: ['cd', 'pushd'], powershell: ['cd', 'chdir', 'pushd', 'set-location', 'sl'] };
// The path test (part 3). kind 'cd': a directory change's word, which the shell reads (relative only as
// ., .., ./... or ../..., in PowerShell also .\ or ..\: Bash looks a bare name up in CDPATH; a .. segment
// is read by name); kind 'git': a -C value or a worktree's path, which git resolves (any relative path,
// bare names included, and no .. segment, absolute or relative: git walks the file system, where .. after
// a link is not the directory the name says). Both: no *, ? or [ and no leading ~ or - (the shell may
// expand it, and the parser does not say whether it was quoted). Absolute on Windows is a drive letter, :
// and a slash of either kind, and in Bash also /<letter> or /<letter>/...; every other rooted form there
// refuses (Git Bash mounts /tmp where no drive path says, PowerShell reads /c/x on the current drive, C:x
// is relative to that drive's own directory). Elsewhere absolute is a leading /.
const absolutePath = (p, dialect) => (process.platform === 'win32'
  ? /^[A-Za-z]:[\\/]/.test(p) || (dialect === 'bash' && /^\/[A-Za-z](\/|$)/.test(p)) : p.startsWith('/'));
function pathOk(p, kind, dialect) {
  if (typeof p !== 'string' || p === '' || p.includes(SUBST) || /[*?[]/.test(p) || /^[~-]/.test(p)) return false;
  const win = process.platform === 'win32';
  const absolute = absolutePath(p, dialect);
  if (!absolute && win && /^([\\/]|[A-Za-z]:)/.test(p)) return false;
  if (kind === 'git') return !p.split(win ? /[\\/]/ : /\//).includes('..');
  if (absolute) return true;
  return p === '.' || p === '..' || /^\.\.?\//.test(p) || (dialect === 'powershell' && /^\.\.?\\/.test(p));
}
// A directory change in part 3's form: cd, pushd (and in PowerShell chdir, Set-Location, sl) opening its
// command with exactly one more word, no redirection, at the top level of the line (in no parenthesis,
// brace group, script block or substitution), followed by &&, ; or a newline, its word passing the path
// test. Where it stands against the line's git words is lineWhy's.
function cdForm(cmd) {
  if (cmd.fromData || cmd.nested || cmd.call || cmd.dot || cmd.redirected || cmd.writes || cmd.words.length !== 2) return false;
  const d = cmd.dialect === 'powershell' ? 'powershell' : 'bash';
  if ((cmd.opaque || []).some(Boolean) || (cmd.unsure || []).some(Boolean)) return false;
  if (!DIR_CHANGES[d].includes(d === 'powershell' ? cmd.words[0].toLowerCase() : cmd.words[0])) return false;
  return ['&&', ';', '\n'].includes(cmd.after) && pathOk(cmd.words[1], 'cd', d);
}
// Part 2, the line: null when every other command the line runs (commandsOf) is a git word that opens its
// command and that rule 20's read-only test passes as it stands (notReadOnly, without test 2(b)), or a
// directory change in part 3's form that stands before every git word; else 'line'. The invocation itself
// stands at the top level too. Order is not read otherwise, as for rule 20. A redirection with no command
// word (> new.txt;) is a command of its own here, which the parser does not list (bareRedirect).
function lineWhy(inv, ctx) {
  if (inv.cmd.nested || ctx.cmds.bareRedirect) return 'line';
  const firstGit = ctx.cmds.findIndex(({ cmd }) => cmd.words.some(isGit));
  for (let k = 0; k < ctx.cmds.length; k++) {
    const { cmd } = ctx.cmds[k];
    if (cmd === inv.cmd) continue;
    if (cdForm(cmd)) { if (k < firstGit) continue; return 'line'; }
    if (cmd.fromData || cmd.nested || cmd.call || cmd.dot || !isGit(cmd.words[0])) return 'line';
    const invs = ctx.invsByCmd.get(cmd) || [];
    if (invs.length === 0 || !invs.every((i) => i.at === 0 && notReadOnly(i) === null)) return 'line';
  }
  return null;
}
// Part 4's probes: git -C <dir> with the hook's own environment, no shell and a timeout (gitProbe).
const here = (dir, pre) => ({ dir, pre: pre || [], env: undefined });
// The tree at dir is clean: the status prints nothing (untracked files and submodules shown whatever
// config says), and every index entry is plain (ls-files -v: h is assume-unchanged, S skip-worktree, which
// the status does not print; mode 160000 is a submodule, whose own branches no status shows). ls-files
// reads the whole tree (:/), so a probe run in a subdirectory still sees an entry at the top. null, or
// 'state' or 'probe'.
function treeWhy(dir) {
  const s = gitProbe(here(dir, ['--no-optional-locks']), ['status', '--porcelain', '--untracked-files=normal', '--ignore-submodules=none']);
  if (s.status !== 0) return 'probe';
  if (s.out !== '') return 'state';
  const l = gitProbe(here(dir), ['ls-files', '-v', '--stage', '--', ':/']);
  if (l.status !== 0) return 'probe';
  for (const line of l.out.split(/\r?\n/)) {
    if (line === '') continue;
    const m = /^(\S) (\d{6}) /.exec(line);
    if (!m) return 'probe';
    if (m[1] !== 'H' || m[2] === '160000') return 'state';
  }
  return null;
}
// The commit rev names ({ commit }), or why not: 'state' when no such ref (exit 1, nothing printed),
// 'probe' on any other answer.
function commitOf(dir, rev) {
  const r = gitProbe(here(dir), ['rev-parse', '--verify', '--quiet', `${rev}^{commit}`]);
  const t = r.out.trim();
  if (r.status === 0 && /^[0-9a-f]{40}([0-9a-f]{24})?$/.test(t)) return { commit: t };
  return { why: r.status === 1 && t === '' ? 'state' : 'probe' };
}
// The commit is held: a ref under refs/heads/, refs/remotes/ or refs/tags/ that is not symbolic and not set
// aside contains it (refs/stash holds nothing: stash pop drops the entry; a symbolic ref dangles when its
// target goes). A set-aside ref that is itself symbolic refuses. null, or 'state' or 'probe'.
const HOLDERS = /^refs\/(heads|remotes|tags)\//;
function heldWhy(dir, commit, aside) {
  const r = gitProbe(here(dir), ['for-each-ref', '--format=%(refname)%00%(symref)', '--contains', commit]);
  if (r.status !== 0) return 'probe';
  let held = false;
  for (const line of r.out.split(/\r?\n/)) {
    if (line === '') continue;
    const f = line.split('\0');
    if (f.length !== 2) return 'probe';
    if (aside.includes(f[0])) { if (f[1] !== '') return 'state'; continue; }
    if (HOLDERS.test(f[0]) && f[1] === '') held = true;
  }
  return held ? null : 'state';
}
// reset (rule 5): its words, when they are only these, move no branch, so no commit is at stake.
const RESET_PLAIN = new Set(['--hard', '--merge', '-q', '--quiet', 'HEAD']);
// clean (rule 6): its words as written are -f or --force (at least one; any abbreviation), -d, -x, -X,
// -e or --exclude with a pattern, -- and pathspecs, and nothing else; no pattern or pathspec holds *, ? or
// [ or starts with ~ (the dry run is only as good as its words: -q silences it, -i asks).
function cleanWords(words) {
  const plain = (p) => typeof p === 'string' && !/[*?[]/.test(p) && !p.startsWith('~');
  let force = 0;
  let rest = false;
  for (let k = 0; k < words.length; k++) {
    const a = words[k];
    if (rest || !a.startsWith('-')) { if (!plain(a)) return false; continue; }
    if (a === '--') { rest = true; continue; }
    if (a.startsWith('--')) {
      const eq = a.indexOf('=');
      const nm = eq < 0 ? a : a.slice(0, eq);
      if (eq < 0 && nm.length > 2 && '--force'.startsWith(nm)) { force++; continue; }
      if (nm.length > 2 && '--exclude'.startsWith(nm)) { if (!plain(eq < 0 ? words[++k] : a.slice(eq + 1))) return false; continue; }
      return false;
    }
    for (let c = 1; c < a.length; c++) {
      if (a[c] === 'f') { force++; continue; }
      if ('dxX'.includes(a[c])) continue;
      if (a[c] !== 'e') return false;
      if (!plain(c < a.length - 1 ? a.slice(c + 1) : words[++k])) return false;
      break;
    }
  }
  return force > 0;
}
// worktree remove --force (rule 17): its words after remove are -f or --force (any number; any
// abbreviation) and one path that passes the path test. The path, or null.
function worktreePath(words, dialect) {
  if (words[0] !== 'remove') return null;
  const paths = [];
  for (const a of words.slice(1)) {
    if (/^-f+$/.test(a) || (a.length > 2 && '--force'.startsWith(a))) continue;
    if (a.startsWith('-')) return null;
    paths.push(a);
  }
  return paths.length === 1 && pathOk(paths[0], 'git', dialect) ? paths[0] : null;
}
// The worktree a path names (git reads the word as the end of a worktree's path first): the blocks of
// worktree list --porcelain whose path is the directory the word resolves to against dir (dirId, else
// normPath) or ends with the word after a /, slashes one way and case folded on Windows. null (one linked
// worktree is named, not locked, its tree is clean, and a detached HEAD of it is held: heldWhy, nothing set
// aside), or 'state' or 'probe'.
function worktreeWhy(dir, word) {
  const r = gitProbe(here(dir), ['worktree', 'list', '--porcelain']);
  if (r.status !== 0) return 'probe';
  const blocks = [];
  for (const b of r.out.split(/\r?\n\r?\n/)) {
    const lines = b.split(/\r?\n/).filter((l) => l !== '');
    if (lines.length === 0) continue;
    if (!lines[0].startsWith('worktree ')) return 'probe';
    const head = lines.find((l) => l.startsWith('HEAD '));
    blocks.push({ path: lines[0].slice('worktree '.length), locked: lines.some((l) => l === 'locked' || l.startsWith('locked ')),
      detached: lines.includes('detached'), head: head ? head.slice('HEAD '.length) : null });
  }
  if (blocks.length === 0) return 'probe';
  const fold = (p) => { const q = p.replace(/\\/g, '/').replace(/\/+$/, ''); return process.platform === 'win32' ? q.toLowerCase() : q; };
  const target = resolveDir(dir, word);
  const tid = dirId(target);
  const named = blocks.filter((b) => {
    const id = dirId(b.path);
    if (tid !== null && id !== null ? id === tid : samePath(b.path, target)) return true;
    return fold(b.path).endsWith(`/${fold(word)}`);
  });
  if (named.length !== 1 || named[0] === blocks[0] || named[0].locked) return 'state';
  const t = treeWhy(named[0].path);
  if (t || !named[0].detached) return t;
  // A detached HEAD: its commit goes with the worktree unless a branch, remote-tracking ref or tag holds it.
  if (!/^[0-9a-f]{40}([0-9a-f]{24})?$/.test(named[0].head || '')) return 'probe';
  return heldWhy(dir, named[0].head, []);
}
// branch -D (rule 9): its words are -D, -d, --delete, -f, --force, -q, --quiet (clusters and
// abbreviations of these) and one name or more. The names, or null.
function branchNames(words) {
  const names = [];
  for (const a of words) {
    if (/^-[Ddfq]+$/.test(a)) continue;
    if (a.startsWith('--')) { if (a.length > 2 && ['--delete', '--force', '--quiet'].some((f) => f.startsWith(a))) continue; return null; }
    if (a.startsWith('-')) return null;
    names.push(a);
  }
  return names.length > 0 ? names : null;
}
// A word Git Bash may hand a native program rewritten (MSYS path conversion; observed with Git for
// Windows 2.56.1, MSYS_NO_PATHCONV not relied on): /keep reaches git as C:/Program Files/Git/keep, /x as
// X:/, -e/keep as -eC:/..., --exclude=/keep and ab"/x likewise, !/x and @{/x} after their leading
// punctuation, ./a:/b and a/b:/c as Windows path lists. A superset of what was seen: a / at the start or
// after leading punctuation only; a word opening with one - that holds a /; a / right after =, ", , or ;;
// or a : or ; followed by / anywhere but at the start, after a drive letter, or as :// (after the last =).
function msysRewrites(w) {
  if (typeof w !== 'string' || !w.includes('/')) return false;
  if (/^[^A-Za-z0-9\\:.\-\u0080-\uffff]*\//.test(w) || /^-(?!-)/.test(w) || /[=",;]\//.test(w)) return true;
  const seg = w.slice(w.lastIndexOf('=') + 1);
  for (const m of seg.matchAll(/;\/|:\/(?!\/)/g)) {
    if (m.index === 0 || (m.index === 1 && /^[A-Za-z]:/.test(seg))) continue;
    return true;
  }
  return false;
}
// The invocation's words (its git word on) hold one the shell may hand git otherwise than the parser read
// it (tests 2(d) part 1, 2(e) part 3): in Bash, a $'...' or $"..." word (the parser's unsure), and on
// Windows one MSYS rewrites (msysRewrites; keep: the indexes of words the path test already read as
// MSYS does); in PowerShell, an empty word, one holding ", or one holding a blank and ending in \, which
// Windows PowerShell 5.1 drops or splices into its neighbours (observed).
function unsureWords(inv, keep) {
  const cmd = inv.cmd;
  const ps = cmd.dialect === 'powershell';
  const win = process.platform === 'win32';
  for (let k = inv.at; k < cmd.words.length; k++) {
    const w = cmd.words[k];
    if (ps) { if (w === '' || w.includes('"') || (/\s/.test(w) && w.endsWith('\\'))) return true; continue; }
    if ((cmd.unsure || [])[k]) return true;
    if (win && !(keep && keep.has(k)) && msysRewrites(w)) return true;
  }
  return false;
}
// null when test 2(d) accepts the invocation, else why not: 'words' (part 1, a -C value that fails the
// path test, or words outside the command's row), 'line' (part 2, or a directory change outside part 3's
// form), 'state' (a probe answered and something is at stake; 'moves' for a reset that may move the branch
// whose commit no other ref holds, logged as state) or 'probe' (a probe could not run, or gave output the
// test cannot read).
function discardWhy(inv, ctx) {
  const cmd = inv.cmd;
  // Part 1, the invocation's own words: on the line itself (held text refuses), its git word opening its
  // command (no NAME=value, prefix word or wrapper before it), one reading, no global option but -C, every
  // word visible (an option's value included, which normalize drops: valueOpaque), no output to a file.
  if (!cmd || cmd.fromData || cmd.call || cmd.dot || inv.at !== 0 || inv.sub === SUBST || !inv.rawArgs) return 'words';
  if (readingsOf(inv, ctx) !== 1 || (cmd.opaque || []).some(Boolean) || inv.opaque || inv.valueOpaque || cmd.writes) return 'words';
  const dialect = cmd.dialect === 'powershell' ? 'powershell' : 'bash';
  if (inv.globals.some(([o, v]) => o !== '-C' || !pathOk(v, 'git', dialect))) return 'words';
  // The command's row: the words it may hold.
  const w = inv.rawArgs;
  if (inv.sub === 'clean' && !cleanWords(w)) return 'words';
  const wtPath = inv.sub === 'worktree' ? worktreePath(w, dialect) : null;
  if (inv.sub === 'worktree' && wtPath === null) return 'words';
  const names = inv.sub === 'branch' ? branchNames(w) : null;
  if (inv.sub === 'branch' && names === null) return 'words';
  // Words the shell may hand git otherwise: the -C values and the worktree's path passed the path test,
  // which reads /c/... as MSYS rewrites it, so they are kept from the MSYS test.
  const keep = new Set();
  cmd.words.forEach((x, k) => { if (k > inv.at && k < inv.j && cmd.words[k - 1] === '-C') keep.add(k); });
  if (wtPath !== null) keep.add(inv.j + 1 + w.lastIndexOf(wtPath));
  if (unsureWords(inv, keep)) return 'words';
  // Parts 2 and 3: the line, and where it runs.
  const line = lineWhy(inv, ctx);
  if (line) return line;
  // Part 4, the state, read in the invocation's directory (the hook's cwd, moved by the line's directory
  // changes, then by its -C values).
  const dir = inv.dir;
  if (inv.sub === 'clean') {
    const r = gitProbe(here(dir), ['clean', '-n', ...w]);
    if (r.status !== 0) return 'probe';
    return r.out === '' ? null : 'state';
  }
  if (inv.sub === 'worktree') return worktreeWhy(dir, wtPath);
  if (inv.sub === 'branch') {
    const aside = names.map((b) => `refs/heads/${b}`);
    for (const ref of aside) {
      const c = commitOf(dir, ref);
      if (c.why) return c.why;
      const h = heldWhy(dir, c.commit, aside);
      if (h) return h;
    }
    return null;
  }
  const t = treeWhy(dir);
  if (t || inv.sub !== 'reset' || inv.args.every((a) => RESET_PLAIN.has(a))) return t;
  // A reset that may move the branch: HEAD's commit is held, the current branch set aside (exit 1 of
  // symbolic-ref is a detached HEAD, and nothing is set aside).
  const c = commitOf(dir, 'HEAD');
  if (c.why) return c.why;
  const b = gitProbe(here(dir), ['symbolic-ref', '-q', 'HEAD']);
  let aside = [];
  if (b.status === 0 && b.out.trim().startsWith('refs/')) aside = [b.out.trim()];
  else if (!(b.status === 1 && b.out === '')) return 'probe';
  // 'moves': state, whose advice says another ref must hold the commits (discarding logs it as state).
  const h = heldWhy(dir, c.commit, aside);
  return h === 'state' ? 'moves' : h;
}
// Test 2(d) asked and failed (rules 5 to 9, 16 and 17, at balanced and broad): the advice by the line's why,
// in place of the rule's own, with no ask (ADR 0039 contract, section 8 item 9). state is what is at stake,
// by rule; moves is a reset that may move the branch over a clean tree.
const STATE_FIX = {
  5: 'There is work here the reset would discard: commit or stash it first',
  6: 'There are files here it would delete: list them with git clean -n, then delete the named files',
  7: 'There are edits here it would discard: commit or stash them first',
  8: 'There are edits here it would discard: commit or stash them first',
  9: 'The branch holds commits no other ref holds, or does not exist: push or merge the branch first, or use git branch -d',
  16: 'There are edits here it would discard: commit or stash them first',
  17: 'The worktree holds work it would delete (or is locked, or the path names no one linked worktree): commit or stash in that worktree, then remove it without --force',
};
const discardAdvice = (n, why) => ({
  words: 'The check that lets it run reads the command in its plain forms only: write it with the words the rule\'s row ' +
    'of the hook specs lists, and a -C value or a worktree\'s path as an absolute path with no .. segment.',
  line: 'The check reads the state the command acts on only when nothing else on the line comes between: run it on a ' +
    'line of its own, after cd <absolute path> && or with -C.',
  state: `${STATE_FIX[n]}.`,
  moves: 'A reset that moves the branch leaves its commits behind: another ref must hold its commits (a new branch or a ' +
    'tag on them) before it runs.',
  probe: 'Git could not answer the check here: run it from the repository\'s directory.',
}[why]);
// A rule of 5 to 9, 16, 17 that would refuse: true (refuse as the rule does) when the test is not asked,
// false when it accepts the command (and a pass line is noted, one per git word whichever rules accept it:
// checkout -f -- . is rule 7's), else the refusal with the advice by why (discardAdvice) and test and why
// for the log line.
function discarding(n, inv, ctx) {
  if (!factsAsked(ctx)) return true;
  const key = wordKey(inv);
  if (!ctx.discards.has(key)) ctx.discards.set(key, discardWhy(inv, ctx));
  const why = ctx.discards.get(key);
  const test = n === 9 ? 'reachable' : 'clean-tree';
  if (why === null) {
    if (!ctx.discardPassed.has(key)) { ctx.discardPassed.add(key); notePass(ctx, n, test, inv.sub); }
    return false;
  }
  return { advice: discardAdvice(n, why), log: { test, why: why === 'moves' ? 'state' : why } };
}

// Test 2(e): config reads (rule 19's opaque-argument refusal of config). Git takes a read form as the
// command's one action and fails on a second, so no word the guard cannot see can make it write.
const CONFIG_READS = ['--get', '--get-all', '--get-regexp', '--get-urlmatch', '--list', '-l'];
const CONFIG_WRITES = ['--add', '--unset', '--unset-all', '--replace-all', '--rename-section', '--remove-section', '--edit'];
const CONFIG_WRITE_SUBS = ['set', 'unset', 'rename-section', 'remove-section', 'edit'];
// The options of git config that take a value (git config -h, 2.56): a word after one, without =, is its value.
const CONFIG_VALUED = ['--file', '--blob', '--type', '--default', '--comment'];
const CONFIG_VALUED_SHORT = 'ft';
function configRead(inv, ctx) {
  if (!factsAsked(ctx) || inv.sub !== 'config' || !inv.cmd || !inv.rawArgs) return false;
  // Part 3: the expansion is among the words after config (not a -c or --config-env value, xargs, an
  // unseen subcommand, or a global option's value), one reading, and the read-only list's option,
  // variable, redirection and pipe tests.
  if (inv.hiddenConfig || inv.viaXargs || readingsOf(inv, ctx) !== 1) return false;
  // Held text whose expansions the outer line made, or that a joining runner (eval) parses again as code:
  // the expansion can be a command of its own (commandsOf's outer). Words the shell may hand git otherwise.
  if (inv.cmd.outer || unsureWords(inv)) return false;
  if ((inv.cmd.opaque || []).slice(inv.at, inv.j + 1).some(Boolean) || runsOrWrites(inv)) return false;
  const w = inv.rawArgs;
  const o = inv.rawOpaque;
  // Part 2: no write form among its visible words, in any abbreviation.
  for (let k = 0; k < w.length; k++) {
    if (o[k]) continue;
    const a = w[k];
    if (k === 0 && CONFIG_WRITE_SUBS.includes(a)) return false;
    if (a.startsWith('--')) {
      const nm = a.split('=')[0];
      if (nm.length > 2 && CONFIG_WRITES.some((f) => f.startsWith(nm))) return false;
    } else if (/^-[A-Za-z0-9]/.test(a)) {
      for (const ch of a.slice(1)) { if (ch === 'e') return false; if (CONFIG_VALUED_SHORT.includes(ch)) break; }
    }
  }
  // Part 1: a read form git takes as the action: get or list as the first word, or a read option that
  // is no option's value, with every word before it visible and an option or an option's value (git
  // stops reading options at the first other word, -- and a lone - among them: config k --get sets k).
  if (!o[0] && (w[0] === 'get' || w[0] === 'list')) return true;
  for (let k = 0; k < w.length; k++) {
    if (o[k] || !w[k].startsWith('-') || w[k] === '--' || w[k] === '-') return false;
    const a = w[k];
    if (CONFIG_READS.includes(a)) return true;
    if (/^-[A-Za-z0-9]/.test(a)) {
      for (let c = 1; c < a.length; c++) {
        if (a[c] === 'l') return true;
        if (CONFIG_VALUED_SHORT.includes(a[c])) { if (c === a.length - 1 && o[++k]) return false; break; }
      }
    } else if (a.startsWith('--') && !a.includes('=') && a.length > 2 && CONFIG_VALUED.some((f) => f.startsWith(a)) && o[++k]) return false;
  }
  return false;
}

// Test 2(f): test config files (rule 14's variable clause; rule 15 for an alias in the file). The invariant:
// every git command on the line runs the hooks and aliases it would run without the variable, and no push
// runs under it. The file stands in for a whole scope of config, so what it holds and what it stands in for
// both count, and the file git reads is the one the guard read. Asked once per line (configFileTest), at
// balanced and broad by the guard's own level and never in the as-if or held readings (factsAsked).
// The names rule 14's variable clause reads: GIT_CONFIG_PARAMETERS refuses at every level, the other four
// are the test's. A word names one when it holds the name as a token, in any case; a word with a blank only
// when it starts with the name and = (after $env: in PowerShell), so a message that mentions one is no name.
const CFG_VAR_TOKEN = /(^|[^A-Za-z0-9_])(GIT_CONFIG(?:_GLOBAL|_SYSTEM|_NOSYSTEM|_PARAMETERS)?)(?=[^A-Za-z0-9_]|$)/gi;
const CFG_VAR_LEAD = /^(?:\$env:)?(GIT_CONFIG(?:_GLOBAL|_SYSTEM|_NOSYSTEM|_PARAMETERS)?)=/i;
const CFG_FOUR = /^GIT_CONFIG(_GLOBAL|_SYSTEM|_NOSYSTEM)?$/i;
// GIT_CONFIG_COUNT and GIT_CONFIG_KEY_n, named the same way (rule 14's key clause; decide).
const KEY_VAR_TOKEN = /(^|[^A-Za-z0-9_])(GIT_CONFIG_COUNT|GIT_CONFIG_KEY_\d+)(?=[^A-Za-z0-9_]|$)/i;
const KEY_VAR_LEAD = /^(?:\$env:)?(GIT_CONFIG_COUNT|GIT_CONFIG_KEY_\d+)=/i;
const cfgVarsOf = (w) => {
  if (/\s/.test(w)) { const m = CFG_VAR_LEAD.exec(w); return m ? [m[1].toUpperCase()] : []; }
  return [...w.matchAll(CFG_VAR_TOKEN)].map((m) => m[2].toUpperCase());
};
// The scope each variable stands in for (part 4); GIT_CONFIG stands in for none. GIT_CONFIG_NOSYSTEM, with
// any visible value that is not empty, is read as GIT_CONFIG_SYSTEM set to the null device.
const CFG_SCOPE = { GIT_CONFIG_GLOBAL: '--global', GIT_CONFIG_SYSTEM: '--system', GIT_CONFIG_NOSYSTEM: '--system' };
const nullDevice = (v) => v === '/dev/null' || (process.platform === 'win32' && /^nul$/i.test(v));
// A value that names a device or a per-process view rather than a file, on every platform: under /proc/ or
// under /dev/ other than /dev/null itself (/proc/self/cwd/t.cfg is the reading process's own directory, so
// absolute to the path test and relative to each process), and a Windows \\.\ or \\?\ device-namespace path.
function devicePath(v) {
  const p = v.replace(/\\/g, '/');
  if (/^\/\/[.?]\//.test(p)) return true;
  const n = path.posix.normalize(p.replace(/\/+/g, '/'));
  return n !== '/dev/null' && /^\/(proc|dev)(\/|$)/.test(n);
}
// Part 3: a file of at most 64 KB with no NUL byte, whose bytes, ASCII case folded, hold none of the tokens
// (rule 14's) and no [alias (rule 15's). No config syntax is read.
const CFG_MAX = 64 * 1024;
const CFG_TOKENS = ['hookspath', '[include', '[hook'];
// Part 4: what a scope sets that a file in its place would drop (read without --includes: an include line is listed).
const CFG_STANDS_IN = '^(core\\.hookspath$|hook\\.|include\\.|includeif\\.)';
const STATEMENT_END = ['&&', ';', '\n'];
// An assignment statement in part 1's form, standing on the line itself at the top level and followed by &&,
// ; or a newline: Bash `export NAME=value ...` holding nothing else, or PowerShell `$env:NAME = 'value'` (the
// value one whole single-quoted string, cmd.wholeQuoted: unquoted, PowerShell runs it as a command; double-quoted,
// it expands escapes the parser does not read). four: every name it sets is one of the four (part 2's line form).
function cfgStatement(cmd, four) {
  if (cmd.fromData || cmd.nested || cmd.call || cmd.dot || cmd.redirected || !STATEMENT_END.includes(cmd.after)) return false;
  const w = cmd.words;
  if (cmd.dialect === 'powershell') {
    const m = /^\$env:([A-Za-z_][A-Za-z0-9_]*)$/i.exec(w[0]);
    return w.length === 3 && !!m && w[1] === '=' && (cmd.wholeQuoted || [])[2] === 'single' && (!four || CFG_FOUR.test(m[1]));
  }
  return w[0] === 'export' && w.length > 1 && w.slice(1).every((x) => isEnvAssign(x) && (!four || CFG_FOUR.test(x.slice(0, x.indexOf('=')))));
}
// The assignment word k of cmd, when it is one in a followed form (part 1): { name, value, opaque, unsure,
// cmd }, or null. Bash: one of the NAME=value words that open a command whose next word is a git word (a git
// invocation starts there), or a word of an export statement; PowerShell: a $env: statement.
function cfgAssignment(cmd, k, ctx) {
  if (cmd.fromData || cmd.nested || cmd.call || cmd.dot) return null;
  const w = cmd.words;
  const o = cmd.opaque || [];
  if (cmd.dialect === 'powershell') {
    if (k !== 0 || !cfgStatement(cmd)) return null;
    return { name: w[0].slice(5).toUpperCase(), value: w[2], opaque: Boolean(o[2]), unsure: false, cmd };
  }
  const m = /^([A-Za-z_][A-Za-z0-9_]*)=(.*)$/s.exec(w[k]);
  if (!m) return null;
  const one = { name: m[1].toUpperCase(), value: m[2], opaque: Boolean(o[k]), unsure: Boolean((cmd.unsure || [])[k]), cmd };
  if (w[0] === 'export') return k > 0 && cfgStatement(cmd) ? one : null;
  let g = 0;
  while (g < w.length && isEnvAssign(w[g])) g++;
  if (k >= g || g >= w.length || !isGit(w[g])) return null;
  return (ctx.invsByCmd.get(cmd) || []).some((i) => i.at === g) ? one : null;
}
// Part 2 when a value names a file: null when every command the line runs is an assignment statement in part
// 1's form that sets only the four variables, a directory change in test 2(d)'s form standing before every git
// word, or a git word opening its command at the top level after NAME=value words only (in PowerShell, none); no
// output goes to a file and no redirection stands without a command word; and the line holds exactly one git
// word (a read-only one runs hooks too: git status runs post-index-change, from a file an earlier word rewrote).
// Else 'line'.
function cfgLineWhy(ctx) {
  if (ctx.cmds.bareRedirect) return 'line';
  const firstGit = ctx.cmds.findIndex(({ cmd }) => cmd.words.some(isGit));
  const gitWords = new Set();
  for (let k = 0; k < ctx.cmds.length; k++) {
    const { cmd } = ctx.cmds[k];
    if (cmd.writes) return 'line';
    if (cfgStatement(cmd, true)) continue;
    if (cdForm(cmd)) { if (k < firstGit) continue; return 'line'; }
    if (cmd.fromData || cmd.nested || cmd.call || cmd.dot) return 'line';
    let g = 0;
    while (g < cmd.words.length && isEnvAssign(cmd.words[g])) g++;
    if (g >= cmd.words.length || !isGit(cmd.words[g]) || (g > 0 && cmd.dialect === 'powershell')) return 'line';
    const invs = ctx.invsByCmd.get(cmd) || [];
    if (invs.length === 0 || !invs.every((i) => i.at === g)) return 'line';
    for (const i of invs) gitWords.add(wordKey(i));
  }
  return gitWords.size > 1 ? 'line' : null;
}
// Part 3 for one file, the path as written (Git Bash /c/... read as the drive): null, 'alias', 'state' or
// 'probe' (missing, not a regular file, unreadable, over 64 KB, or holding a NUL byte: no token is looked for).
function cfgFileState(f) {
  let buf;
  try {
    const st = fs.statSync(f);
    if (!st.isFile() || st.size > CFG_MAX) return 'probe';
    buf = fs.readFileSync(f);
  } catch (_) { return 'probe'; }
  if (buf.length > CFG_MAX || buf.includes(0)) return 'probe';
  const t = buf.toString('latin1').replace(/[A-Z]/g, (c) => c.toLowerCase());
  if (CFG_TOKENS.some((x) => t.includes(x))) return 'state';
  return t.includes('[alias') ? 'alias' : null;
}
// The test, parts 1 to 4 in order, the first that fails naming the why: { why, alias } (why null: rule 14's
// variable clause is lifted; alias: a file read holds [alias, which rule 15 refuses).
function configFileWhy(ctx) {
  // Part 1, the variable and its value: every naming word is an assignment of that name in a followed form;
  // its value visible (not a word the shell may hand git otherwise), with no control character (a newline),
  // and the null device or an absolute path that passes 2(d)'s path test; NOSYSTEM any non-empty value.
  const files = new Set();
  const scopes = new Set();
  for (const { cmd, k, names } of ctx.cfgNamed) {
    const a = cfgAssignment(cmd, k, ctx);
    if (!a || names.some((n) => n !== a.name)) return { why: 'words' };
    const v = a.value;
    if (a.opaque || a.unsure || v === '' || v.includes(SUBST) || /[\u0000-\u001f\u007f]/.test(v)) return { why: 'words' };
    // PowerShell's other quote characters (U+2018 to U+201F) end or join its strings where the parser reads
    // none, and a backtick is its escape.
    if (cmd.dialect === 'powershell' && /[\u2018-\u201f`]/.test(v)) return { why: 'words' };
    if (CFG_SCOPE[a.name]) scopes.add(CFG_SCOPE[a.name]);
    if (a.name === 'GIT_CONFIG_NOSYSTEM' || nullDevice(v)) continue;
    const d = cmd.dialect === 'powershell' ? 'powershell' : 'bash';
    // An unquoted ~ after : is Bash's in an assignment too; Git Bash rewrites a value that looks like a path
    // list (msysRewrites), read after its /c/ is read as the drive.
    if (devicePath(v) || !absolutePath(v, d) || !pathOk(v, 'git', d) || v.includes(':~')) return { why: 'words' };
    const f = process.platform === 'win32' && d === 'bash' ? v.replace(/^\/([a-zA-Z])(\/|$)/, '$1:/') : v;
    if (process.platform === 'win32' && d === 'bash' && msysRewrites(f)) return { why: 'words' };
    files.add(f);
  }
  // Part 2, the line: no push or send-pack in any reading, held text included (a git word whose subcommand
  // cannot be seen is rule 19's); and, when a value names a file, the line's closed form (cfgLineWhy).
  if (ctx.invs.some((i) => isPush(i.sub))) return { why: 'line' };
  if (files.size > 0 && cfgLineWhy(ctx)) return { why: 'line' };
  // Part 3, the file.
  let alias = false;
  for (const f of files) {
    const r = cfgFileState(f);
    if (r === 'state' || r === 'probe') return { why: r };
    if (r === 'alias') alias = true;
  }
  // Part 4, what the file stands in for: the scope read with the hook's own environment, never the line's.
  // Exit 1 with no output passes; exit 0 or any output is state; anything else probe.
  for (const s of scopes) {
    const r = gitProbe(here(ctx.cwd), ['config', s, '--name-only', '--get-regexp', CFG_STANDS_IN]);
    if (r.status === 1 && r.out === '') continue;
    return { why: r.status === 0 || r.out !== '' ? 'state' : 'probe' };
  }
  return { why: null, alias };
}
const configFileTest = (ctx) => {
  if (!ctx.cfgFile) ctx.cfgFile = configFileWhy(ctx);
  return ctx.cfgFile;
};

// Ordered rules. test(inv, ctx) returns false to pass, true to deny with the rule's advice, a string
// to deny with that advice instead, or { advice, prefix, log } (prefix replaces the rule's; log adds
// fields to the deny log's line). advice is a function of ctx (adviceOf): the floor's form and the
// asking clause go by the guard's level. ctx: { agent, policy, envConfig, cfgNamed, company, passes, ... } (company(push):
// what else on the line can change what that push sends, for rule 20, or null; passes: where
// notePass records a test that accepted part of the line, or undefined).
const adviceOf = (rule, ctx) => (typeof rule.advice === 'function' ? rule.advice(ctx) : rule.advice);
const FORCE_FIX = 'integrate the remote changes and push normally';
const REF_FIX = 'leave the ref and report it';
const RULES = [
  {
    n: 1, prefix: 'force push',
    advice: (ctx) => floor('The project does not force-push', FORCE_FIX, ctx),
    test: (inv, ctx) => {
      if (!isPush(inv.sub)) return false;
      if (inv.args.some(isPlainForce)) return true;
      if (!inv.args.some(isLease)) return false;
      const ok = ctx.policy.git.push.forceWithLease;
      if (ok.length === 0 || inv.sub !== 'push') return true;
      return within(pushTargets(inv), ok) ? false : floor(`--force-with-lease is allowed only onto branches matching ${ok.join(', ')}`, FORCE_FIX, ctx);
    },
  },
  {
    n: 2, prefix: 'remote branch deletion',
    advice: (ctx) => floor('Deleting or mirroring remote refs is not an agent\'s step', REF_FIX, ctx),
    test: (inv, ctx) => {
      if (!isPush(inv.sub)) return false;
      if (has(inv.args, '--mirror', '--prune')) return true;
      const dels = pushDeletions(inv);
      if (dels.length === 0 && !has(inv.args, '--delete', '-d')) return false;
      const d = deletable(dels, inv.dir, ctx);
      return typeof d === 'string' ? floor(d.replace(/\.$/, ''), REF_FIX, ctx) : d;
    },
  },
  {
    n: 3, prefix: 'push not permitted for this caller',
    test: (inv, ctx) => {
      const { agent, policy } = ctx;
      if (!isPush(inv.sub)) return false;
      const p = policy.git.push;
      if (agent === null) {
        return p.mainSession ? false : `Under .claude/hooks/policy.json the main session does not push; ${atBroad(ctx) ? `the subagents that push are: ${listOf(p.subagents)}.` : 'ask the user.'}`;
      }
      if (!mayAct(p.subagents, agent)) return `Under .claude/hooks/policy.json the subagents that push are: ${listOf(p.subagents)}. Leave the work committed and report.`;
      if (p.branches.includes('*') || within(pushTargets(inv), p.branches)) return false;
      return `Subagents push only branches matching ${p.branches.join(', ')}; tags and other branches go through the main session.`;
    },
  },
  {
    // The main session and other agents fetch, pull and push by a remote's name, so a subagent does
    // not change where a name leads. The main session is not limited, as for rules 3 and 4 (it runs
    // decant's remote rename). Tried right after rule 3, so a push that repoints its remote is told
    // this before rule 20 reads it.
    n: 21, prefix: 'remote URL change',
    // A Route (ADR 0039 contract, section 1): the advice names the main session; at broad it asks no one (A8).
    advice: (ctx) => 'Where a remote leads is shared: the main session and other agents fetch, pull and push by its name. ' +
      'Subagents do not change it (git remote set-url, rename, remove, add over an existing name; remote.<name>.url ' +
      'or pushurl, url.<base>.insteadOf, branch.<name>.remote or pushRemote, remote.pushDefault, in config or -c; ' +
      `git config --edit). ${atBroad(ctx) ? 'The change is the main session\'s: report what you need.' : 'The change is the main session\'s, on the owner\'s word: report what you need, or ask the user.'}`,
    test: (inv, ctx) => {
      if (ctx.agent === null) return false;
      if (configKeys(inv, ctx).some((k) => REMOTE_URL_KEY.test(k))) return true;
      if (inv.hiddenConfigKey) return 'The guard cannot see which key a -c or --config-env sets here, and one can change where a remote leads. Write the key out.';
      const pos = positionals(inv.args);
      if (inv.sub === 'remote') {
        if (['set-url', 'rename', 'remove', 'rm'].includes(pos[0])) return true;
        if (pos[0] === 'add') return inv.opaque || pos[1] === undefined || remoteExists(inv.dir, pos[1]);
        return inv.opaque && !REMOTE_KEEPS.has(pos[0]);
      }
      if (inv.sub !== 'config') return false;
      // The words as git reads them (configWords), as rules 14 and 15 read them.
      const action = configAction(inv);
      if (action === 'read') return false;
      // An editor (core.editor, GIT_EDITOR) can be a script: what it writes is not seen.
      if (action === 'edit') return true;
      if (sectionsChanged(inv).names.some((s) => REMOTE_SECTIONS.includes(s))) return true;
      return configWrite(inv, REMOTE_URL_KEY) !== null;
    },
  },
  {
    // Tried right after rules 3 and 21, so a caller who may not push is told that first. The scan is
    // required here, not at the top, so no other rule or command depends on it; any throw is this
    // rule's deny.
    n: 20, prefix: 'personal data in the outgoing commits',
    test: (inv, ctx) => {
      // An opaque push is rule 19's: it is denied there, with the reason that fits.
      if (!isPush(inv.sub) || inv.opaque) return false;
      // The shared line: refused only when something else on it can change what the push sends.
      // A push that sends no commit is not put to the test (rule 2 still decides who deletes).
      let c = sendsNothing(inv) ? null : ctx.company(inv);
      // Test 2(b) of ADR 0039: runs only when the company refuses and reading fetch as read-only
      // changes that answer. The pushed repository's level decides (privacyFor, as for the scan's
      // section); strict runs no test, and a level that cannot be read keeps the refusal. Part 1 is
      // the loose reading (notReadOnly); parts 2 and 3 run after the level is read. Any part failing
      // leaves the company as the strict reading sees it, so the refusal and its log line are the
      // ones the line gets without the test, and the scan does not run. The advice names the part
      // that failed (part); when part 1 fails the level is read for that alone, and a level that
      // cannot be read, or strict, keeps the sentence the line gets without the test.
      let known;
      let fetchPassed = false;
      let part = 0;
      // Test 2(c) (ADR 0039 P10): asked when the company holds a word of HOOK_SUBS and nothing else that
      // refuses but fetches test 2(b)'s part 1 accepts. hookSub: the pass line's sub when it held.
      let hookSub = null;
      let fact = null;
      const hc = c ? ctx.hookCompany(inv) : null;
      if (hc && !hc.other && (hc.words || hc.accepted.length > 0)) {
        let scan;
        try {
          scan = require('./privacy-scan');
          known = pushedPolicy(scan, inv, ctx.policy);
          if (known.error) known = undefined;
        } catch (_) { known = undefined; }
        // Strict, or a level that cannot be read: the refusal the line gets without the test, with no fact.
        if (known && known.pr.refusals !== 'strict') {
          // Parts in order, the first that fails deciding: the line's shape (hookShapeWhy, its directory
          // changes included), the company's words, the push's words, test 2(b)'s parts 2 and 3 for any fetch
          // beside them, then the pushed
          // repository's state and, once its hooks path is known, any word naming a path in it.
          let shapeWhy;
          try { shapeWhy = hookShapeWhy(inv, ctx); } catch (_) { shapeWhy = 'shape'; }
          const pushWhy = shapeWhy ? null : hookPushWhy(inv, ctx);
          const fetches = ctx.acceptedFetches(inv);
          let failed = 0;
          try {
            failed = shapeWhy || hc.words || pushWhy ? 0 : fetches.length > 0 ? fetchTestFailed(scan, inv, known.g, ctx) : 0;
          } catch (_) { failed = 2; }
          // A refusal of 2(c) names a word of the four (the one that failed, else the first), never a fetch
          // that 2(b)'s part 1 accepted: as for 2(b), the advice names the company that still refuses.
          const hookWord = hc.words ? hc.words.inv : hc.accepted[0];
          const named = { text: hookWord.text, why: notReadOnly(hookWord), sub: hookWord.sub };
          if (shapeWhy) {
            fact = 'words';
            part = shapeWhy;
            c = named;
          } else if (hc.words) {
            fact = 'words';
            part = hc.words.why;
            c = named;
          } else if (pushWhy) {
            fact = 'words';
            part = `push-${pushWhy}`;
            c = named;
          } else if (failed > 0) {
            // Test 2(b)'s failure decides, as without test 2(c): its sentence, no fact.
            part = failed;
            c = { text: fetches[0].text, why: 'subcommand', sub: 'fetch' };
          } else {
            let st;
            try { st = hookState(known.g); } catch (_) { st = { why: 'probe' }; }
            let state = st.why;
            if (!state) {
              try { if (namesHookPath(ctx.cmds, st.dir)) state = 'hook-file'; } catch (_) { state = 'probe'; }
            }
            if (state === 'hook-file') { fact = 'words'; part = state; c = named; } else if (state) { fact = state; part = state; c = named; } else {
              c = null;
              fetchPassed = fetches.length > 0;
              hookSub = hc.accepted[0].sub;
            }
          }
        }
      } else if (c) {
        const loose = ctx.company(inv, true);
        const changes = !loose || loose.at !== c.at;
        // Part 1 failed: the company is a fetch that only its own words keep from read-only (fetchWrites, or
        // the list's option, variable, redirection and pipe tests).
        const part1 = !changes && c.why === 'subcommand' && c.sub === 'fetch' && ['subcommand', 'option'].includes(loose.why);
        if (changes || part1) {
          let failed = -1;
          try {
            const scan = require('./privacy-scan');
            known = pushedPolicy(scan, inv, ctx.policy);
            if (known.error) known = undefined; // the level cannot be read: the refusal stands
            else if (known.pr.refusals !== 'strict') failed = part1 ? 1 : fetchTestFailed(scan, inv, known.g, ctx);
          } catch (_) { known = undefined; failed = -1; }
          if (failed === 0) { c = loose; fetchPassed = !loose; } else if (failed > 0) part = failed;
        }
      }
      if (c) {
        return { advice: sharedLine(c, part),
          log: Object.assign({ test: 'shared', why: c.why }, c.sub ? { sub: c.sub } : {}, fact ? { fact: 'hook-active', factWhy: fact } : {}) };
      }
      let s;
      try {
        s = privacyCheck(require('./privacy-scan'), inv, ctx.policy, known, !plainPush(inv, ctx, fetchPassed));
      } catch (e) {
        return { prefix: SCAN_ERROR, advice: scanFailed(`the scan failed: ${String(e && e.message ? e.message : e).split('\n')[0]}`, ctx), log: { test: 'error' } };
      }
      if (s.error) return { prefix: SCAN_ERROR, advice: scanFailed(`cannot ${s.error}`, ctx), log: { test: 'error' } };
      if (s.hits.length === 0) {
        // The push is allowed by this rule. Rule 20 never runs in the hypothetical readings
        // (asIfRefusal and heldCommandRefusal skip it), and the hook writes ctx.passes only when the
        // whole line is allowed, so this pass line is the real invocation's. Keyed by the push's
        // word, so a push read in both dialects (held text) writes one line.
        if (fetchPassed) notePass(ctx, 20, 'fetch-readonly', 'fetch', wordKey(inv));
        // Test 2(c): one line per push, with the sub of the first company word the test accepted.
        if (hookSub) notePass(ctx, 20, 'hook-active', hookSub, wordKey(inv));
        // Test 2(g) (ADR 0039 section 3): a line of the identities file passed a field of this push.
        if (s.paired > 0) notePass(ctx, 20, 'paired-identity', 'push', wordKey(inv));
        return false;
      }
      const n = s.hits.length;
      const shown = s.hits.slice(0, 3).map((h) => `${h.where} (${h.class}: ${h.match})`).join('; ');
      const classes = {};
      for (const h of s.hits) classes[h.class] = (classes[h.class] || 0) + 1;
      // More hits than the three listed: the count by class (ADR 0039 P9 part 2, A1), so a secret beyond
      // the first three still shows.
      const byClass = n > 3 ? `; by class: ${Object.entries(classes).map(([k, v]) => `${v} ${k}`).join(', ')}` : '';
      const listed = `${n} hit${n === 1 ? '' : 's'}${n > 3 ? ', the first three' : ''}: ${shown}${byClass}.`;
      // Every hit in an author, committer or tagger field: the identity question in place of the text
      // fix (ADR 0036 item 6). The list of hits stays ahead of it, so the refusal still shows each one.
      // A field that holds a never-file word is fixed, never listed or judged: such a refusal takes the
      // groups (hitsAdvice), where it is fix-only, not the fields-only question (the P9 part 2 review, 1-8).
      if (s.hits.every((h) => h.person !== undefined) && !s.hits.some((h) => h.never === true)) {
        return { advice: `${listed} ${fieldsOnly(s.hits, s)}${s.from ? ` ${aloneNote(s.from)}` : ''}`, log: { test: 'hits', classes } };
      }
      return { advice: `${listed} ${hitsAdvice(s)}${s.from ? ` ${aloneNote(s.from)}` : ''}`, log: { test: 'hits', classes } };
    },
  },
  {
    n: 4, prefix: 'commit not permitted for this caller',
    test: (inv, { agent, policy }) => {
      if (!COMMIT_SUBS.has(inv.sub) || agent === null || has(inv.args, '--abort', '--quit')) return false;
      // pull, merge and rebase are judged by git.integrate, each key it leaves null by git.commit's;
      // the wording is the base's until the project sets the deciding key apart. A refused integration
      // has a label of its own (ADR 0039 contract, section 8 item 9; A9).
      const g = policy.git;
      const integrating = INTEGRATE_SUBS.has(inv.sub);
      const integration = (advice) => ({ prefix: 'integration not permitted for this caller', advice });
      const limits = integrateLimits(g);
      const c = integrating ? limits : g.commit;
      const whoApart = g.integrate.subagents !== null;
      if (!mayAct(c.subagents, agent)) {
        if (integrating && whoApart) {
          return integration(`Under .claude/hooks/policy.json the subagents that pull, merge or rebase (git.integrate) are: ${listOf(c.subagents)}. Leave the integration to the main session and report.`);
        }
        const advice = `Under .claude/hooks/policy.json the subagents that make commits (${whoApart ? 'commit, cherry-pick, revert, am, replay' : 'commit, merge, pull, cherry-pick, revert, am, rebase, replay'}) are: ${listOf(c.subagents)}. Describe the change in your report so it can be committed.`;
        return integrating ? integration(advice) : advice;
      }
      if (c.protectedBranches.length === 0) return false;
      const b = currentBranch(inv.dir);
      if (b === null || !matches(c.protectedBranches, b)) return false;
      if (integrating && g.integrate.protectedBranches !== null) return integration(`Subagents do not pull, merge or rebase on ${b} (git.integrate); work on your own branch.`);
      if (integrating) return integration(`Subagents do not make commits on ${b}; work on your own branch.`);
      // A commit on a branch the agent may integrate: a merge or rebase in progress there ends with its own --continue.
      const integrable = mayAct(limits.subagents, agent) && !matches(limits.protectedBranches, b);
      return `Subagents do not make commits on ${b}; work on your own branch.${integrable ? ' A merge or rebase in progress here is concluded with git merge --continue or git rebase --continue.' : ''}`;
    },
  },
  // Rules 5 to 9, 16 and 17: their own advice shows at strict only. At balanced and broad test 2(d) is asked,
  // and a refusal has its advice by why (discardAdvice), which asks no one; rule 9 under a git.branchDelete
  // list has deletable's sentence, which never asked.
  {
    n: 5, prefix: 'destructive reset',
    advice: 'Use git reset --soft or --mixed, or git stash, so the work stays recoverable; ask the user if a hard reset is needed.',
    test: (inv, ctx) => inv.sub === 'reset' && has(inv.args, '--hard', '--merge') && discarding(5, inv, ctx),
  },
  {
    n: 6, prefix: 'git clean deletes untracked files',
    advice: 'List what would go with a dry run, then delete named files or ask the user.',
    test: (inv, ctx) => inv.sub === 'clean' && !has(inv.args, '-n', '--dry-run') && discarding(6, inv, ctx),
  },
  {
    n: 7, prefix: 'whole-tree checkout discards edits',
    advice: 'Name the files to discard explicitly, or ask the user.',
    test: (inv, ctx) => {
      if (inv.sub !== 'checkout') return false;
      const dd = inv.args.indexOf('--');
      return (dd >= 0 ? inv.args.slice(dd + 1) : inv.args.slice(-1)).some(isWholeTree) && discarding(7, inv, ctx);
    },
  },
  {
    n: 8, prefix: 'whole-tree restore discards edits',
    advice: 'Name the files to restore explicitly, or use git restore --staged to unstage only.',
    test: (inv, ctx) => {
      const { sub, args } = inv;
      if (sub !== 'restore') return false;
      const dd = args.indexOf('--');
      if (!(dd >= 0 ? args.slice(dd + 1) : positionals(args)).some(isWholeTree)) return false;
      return !(has(args, '--staged', '-S') && !has(args, '--worktree', '-W')) && discarding(8, inv, ctx);
    },
  },
  {
    n: 9, prefix: 'forced branch delete',
    advice: 'Use git branch -d, which refuses to delete unmerged work, or ask the user.',
    test: (inv, ctx) => {
      if (inv.sub !== 'branch') return false;
      const forced = has(inv.args, '-D') || (has(inv.args, '--delete', '-d') && has(inv.args, '--force', '-f'));
      if (!forced) return false;
      // A git.branchDelete list decides alone, at every level: the owner's statement of which branches go.
      if (ctx.policy.git.branchDelete.branches.length > 0) return deletable(positionals(inv.args), inv.dir, ctx);
      return discarding(9, inv, ctx);
    },
  },
  {
    n: 10, prefix: 'interactive rebase is unsupported here',
    advice: (ctx) => orAsk(ctx, 'Interactive commands cannot run in this environment; use a non-interactive rebase', ' or ask the user.'),
    test: ({ sub, args }) => sub === 'rebase' && args.some((a) => a === '-i' || a === '--interactive' || a.startsWith('--interactive=')),
  },
  {
    n: 11, prefix: 'stash drop/clear is unrecoverable',
    advice: (ctx) => orAsk(ctx, 'Use git stash pop or git stash apply', ', or ask the user before discarding a stash.'),
    test: ({ sub, args }) => sub === 'stash' && ['drop', 'clear'].includes(positionals(args)[0]),
  },
  {
    n: 12, prefix: 'history rewrite',
    advice: (ctx) => floor('History rewrites and ref surgery remove the recovery the other refusals rest on', 'make a new commit or a new branch', ctx),
    test: ({ sub, args, values, opaque }) => ['filter-branch', 'filter-repo', 'update-ref'].includes(sub) ||
      (sub === 'replace' && !listsReplaceRefs(args, opaque)) ||
      // replay moves the branches its range, --advance, --revert or --contained name, not the current
      // one, so rule 4's branch test cannot see them; --ref-action=print only prints update-ref lines.
      (sub === 'replay' && values['--ref-action'] !== 'print') ||
      (sub === 'reflog' && ['expire', 'delete'].includes(positionals(args)[0])),
  },
  {
    n: 13, prefix: 'hooks bypass',
    advice: (ctx) => floor('A git hook is never skipped (no --no-verify, no commit -n)', 'fix what the hook reports', ctx),
    test: ({ sub, args }) => (has(args, '--no-verify') &&
      ['commit', 'push', 'merge', 'pull', 'rebase', 'am', 'cherry-pick', 'revert'].includes(sub)) ||
      (sub === 'commit' && has(args, '-n')),
  },
  {
    n: 14, prefix: 'hooks path override',
    test: (inv, ctx) => {
      const want = ctx.policy.git.hooksPath;
      const what = 'Config that can redirect the git hooks (core.hooksPath, include files, hook sections, GIT_CONFIG, ' +
        'GIT_CONFIG_GLOBAL, GIT_CONFIG_SYSTEM, GIT_CONFIG_NOSYSTEM, GIT_CONFIG_PARAMETERS) is not changed here' +
        `${want ? `; core.hooksPath stays ${want}` : ''}`;
      // The clauses test 2(f) does not lift: the floor's form. A part of 2(f) that fails: the fix by its why.
      const advice = floor(what, 'run the command without that setting', ctx);
      // -c, --config-env and GIT_CONFIG_KEY_n: a hooks path or include key, or a key that cannot be seen.
      if (configKeys(inv, ctx).some((k) => HOOKS_KEY.test(k) || INCLUDE_KEY.test(k))) return advice;
      if (ctx.envConfig.some((e) => e.opaque)) return advice;
      // The config clause (every level): a key written by the words as git reads them (configWrite), and a
      // section renamed or removed that makes or drops a hooks path, an include or a hook.
      if (inv.sub === 'config') {
        const inc = configWrite(inv, INCLUDE_KEY);
        if (inc && !inc.unset) return advice;
        const c = configWrite(inv, HOOKS_KEY);
        if (c && (c.unset || !want || typeof c.value !== 'string' || c.value.replace(/\\/g, '/').replace(/\/$/, '') !== want)) return advice;
        if (sectionsChanged(inv).names.some((s) => HOOK_SECTIONS.includes(s))) return advice;
      }
      // The variable clause: a line that names GIT_CONFIG, _GLOBAL, _SYSTEM, _NOSYSTEM or _PARAMETERS.
      // Test 2(f) lifts it for the four at balanced and broad; one pass line for the line, with the first
      // git word's subcommand.
      if (ctx.cfgNamed.length === 0) return false;
      if (ctx.cfgNamed.some((x) => x.names.includes('GIT_CONFIG_PARAMETERS')) || !factsAsked(ctx)) return advice;
      const t = configFileTest(ctx);
      if (t.why) return { advice: cfgFileAdvice(what, t.why, ctx), log: { test: 'config-file', why: t.why } };
      notePass(ctx, 14, 'config-file', ctx.invs[0].sub, 'line');
      return false;
    },
  },
  {
    n: 15, prefix: 'git alias definition',
    advice: (ctx) => floor(ALIAS_WHAT, 'run the git command itself', ctx),
    test: (inv, ctx) => {
      if (configKeys(inv, ctx).some((k) => ALIAS_KEY.test(k))) return true;
      if (inv.sub === 'config') {
        const c = configWrite(inv, ALIAS_KEY);
        if (c && !c.unset) return true;
        // A section renamed to alias defines aliases; removing or renaming one away defines none.
        if (sectionsChanged(inv).renamed.includes('alias')) return true;
      }
      // Test 2(f): a file rule 14's test read holds [alias (rule 14 lifted its clause, leaving this to here).
      if (ctx.cfgNamed.length === 0 || !factsAsked(ctx)) return false;
      const t = configFileTest(ctx);
      return t.why === null && t.alias ? { advice: cfgFileAdvice(ALIAS_WHAT, 'state', ctx), log: { test: 'config-file', why: 'state' } } : false;
    },
  },
  {
    n: 16, prefix: 'forced checkout discards edits',
    advice: 'Commit or stash the edits first, or ask the user.',
    test: (inv, ctx) => ((inv.sub === 'checkout' && has(inv.args, '-f', '--force')) ||
      (inv.sub === 'switch' && has(inv.args, '-f', '--force', '--discard-changes'))) && discarding(16, inv, ctx),
  },
  {
    n: 17, prefix: 'forced worktree removal',
    advice: 'Remove a clean worktree without --force, or ask the user; a forced removal deletes uncommitted work.',
    test: (inv, ctx) => inv.sub === 'worktree' && positionals(inv.args)[0] === 'remove' && has(inv.args, '-f', '--force') && discarding(17, inv, ctx),
  },
  {
    n: 18, prefix: 'forced branch reset',
    test: (inv, ctx) => {
      const { policy } = ctx;
      let target;
      if (inv.sub === 'checkout') target = inv.values['-B'];
      else if (inv.sub === 'switch') target = inv.values['-C'] || inv.values['--force-create'];
      else if (inv.sub === 'branch' && has(inv.args, '-f', '--force') &&
        !has(inv.args, '-d', '-D', '--delete', '-m', '-M', '--move', '-c', '-C', '--copy')) target = positionals(inv.args)[0];
      if (!target) return false;
      const prot = policy.git.commit.protectedBranches;
      if (!matches(prot, target) && target !== currentBranch(inv.dir)) return false;
      return orAsk(ctx, `Resetting ${target} to another commit drops the commits on it; create a new branch instead`, ', or ask the user.');
    },
  },
  {
    n: 19, prefix: 'unexpanded argument',
    test: (inv, ctx) => {
      // A command word that is an expansion, refused by one of the tests of ADR 0035 (commandWord).
      if (inv.cw) {
        const log = { test: inv.cw.test };
        if (inv.cw.as !== undefined) log.as = inv.cw.as;
        if (inv.cw.held) log.held = true;
        return { advice: commandWordAdvice(inv.cw, ctx), log };
      }
      // Each advice in the floor's form: its own first sentence, then its own way on.
      if (inv.tooDeep) return { advice: floor('Shells nest deeper here (sh -c, eval, rebase --exec) than the guard reads, three levels, so it cannot see what runs inside', 'run the inner command on a line of its own', ctx), log: { test: 'depth' } };
      if (inv.capped) return { advice: floor('The git word has more global options git-guard does not know, before the subcommand, than it reads both ways (as a flag and as taking the next word), so it cannot tell which word is the subcommand', 'drop the options git does not have (it rejects one: unknown option, exit 129), and write a value-taking one as --option=value', ctx), log: { test: 'readings' } };
      if (inv.splitSub) return { advice: floor('An unquoted expansion among git\'s global options is split into words by the shell, and one of them can be the subcommand, the written one then only its argument', 'quote it ("$D"), or write the value out', ctx), log: { test: 'split' } };
      if (inv.sub === SUBST) return { advice: floor('The command runs git with a subcommand or arguments the guard cannot see (a variable, a substitution, or xargs input)', 'run git by name with its arguments written out', ctx), log: { test: 'subcommand' } };
      if (!DESTRUCTIVE.has(inv.sub) || !inv.opaque) return false;
      // Test 2(e) of ADR 0039: a config read whose one action git takes from words the line shows.
      if (configRead(inv, ctx)) { notePass(ctx, 19, 'config-read', 'config', wordKey(inv)); return false; }
      if (inv.splitValue) return { advice: floor(`An option's value is an unquoted expansion, which the shell splits into words git reads as more options and arguments, and git ${inv.sub} can discard work or bypass hooks`, 'quote it ("$M"), or write the value out', ctx), log: { test: 'split' } };
      return { advice: floor(`The guard cannot see what a variable, substitution or brace expansion becomes, and git ${inv.sub} can discard work or bypass hooks`, 'run it with the values written out', ctx), log: { test: 'argument' } };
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
  // An expansion in the string is split at its blanks with the rest, as the shell splits an unquoted one.
  return { words, opaque: words.map((_, i) => i > 0 && opaque), split: words.map((_, i) => i > 0 && opaque), text: c.text, stdin: [], fromData: true };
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
function envRun(w, o, e, sps = []) {
  let args = w.slice(e + 1);
  let opq = o.slice(e + 1);
  // The shell's split marks of the words from the line; a split string's words are env's, which no shell splits.
  let spl = Array.from({ length: args.length }, (_, k) => Boolean(sps[e + 1 + k]));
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
    spl = sp.words.map(() => false).concat(spl.slice(next));
    j = 0;
  }
  if (args[j] === '-') j++;
  for (; j < args.length && isEnvAssign(args[j]); j++) if (opq[j]) return [{ unknown: true }];
  if (!split) return [];
  if (j >= args.length) return [];
  if (opq[j]) return [{ unknown: true }];
  return [{ words: args.slice(j), opaque: opq.slice(j), split: spl.slice(j) }];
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
    out.push(...envRun(w, o, e, c.split));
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
// Aliases defined on the line. A Bash alias (alias NAME=VALUE, BASH_ALIASES[NAME]=VALUE) or a PowerShell
// one (Set-Alias, sal, New-Alias, nal, a module qualifier allowed; Set-Item, si, New-Item or ni on
// alias:NAME; $alias:NAME = VALUE) defined anywhere in the line, at any level of held text and in any order,
// is expanded where a command of the same dialect names it: in Bash in command position, past NAME=value
// words, prefix words that are no alias themselves, and coproc with its name; in PowerShell any word of the
// command (an assignment, return and the like put a command anywhere, and every unquoted git word is read
// as one anyway). The command is read again with the alias's value in that word's place, as a line of its
// own one level down, so `alias g=git` then `g push -f` is read as `git push -f`, and `alias g='git push'`
// then `g -f` too. A Bash value that ends in a blank has the next word expanded as well; an alias is not
// expanded again inside its own expansion, as Bash does. A command word that is an expansion is read as if
// it were alias (Bash: its NAME=VALUE words) or Set-Alias (PowerShell: its arguments, when they read so).
// A PowerShell function defined from a string (Set-Item or New-Item on function:NAME, $function:NAME =)
// has the string read as a command line, one level down. Over-reads by design: a definition reaches
// commands before it and outside its own shell, and `alias g=git; g ...` on one Bash line counts although
// Bash expands only on a later line. A definition the guard cannot read (an expansion in its name or
// value, an option it does not know, any other write to BASH_ALIASES, source of a pipe or process
// substitution, Import-Alias, another item cmdlet that writes to the alias: or function: drive, a drive
// variable written another way), or an expansion past the depth limit, is a command marked aliasUnknown,
// which rule 19 refuses on a line that names git.
const SET_ALIAS_PS = new Set(['set-alias', 'sal', 'new-alias', 'nal']);
const SET_ITEM_PS = new Set(['set-item', 'si', 'new-item', 'ni']);
// The other cmdlets that can write an item of the alias: or function: drive (copy, move, rename, content): unread.
const ITEM_WRITERS_PS = new Set(['copy-item', 'cpi', 'copy', 'cp', 'move-item', 'mi', 'move', 'mv', 'rename-item', 'rni', 'ren',
  'set-content', 'sc', 'add-content', 'ac', 'set-itemproperty', 'sp', 'new-itemproperty', 'import-alias', 'ipal']);
const DECLARES = new Set(['declare', 'typeset', 'local', 'export', 'readonly']);
// The parameters each PowerShell form takes, 1 when it takes a value, 0 for a switch.
const SET_ALIAS_ARGS = { name: 1, value: 1, description: 1, option: 1, scope: 1, force: 0, passthru: 0, whatif: 0, confirm: 0 };
const SET_ITEM_ARGS = { path: 1, literalpath: 1, name: 1, itemtype: 1, value: 1, credential: 1, filter: 1, include: 1, exclude: 1,
  force: 0, passthru: 0, whatif: 0, confirm: 0 };
// A PowerShell command's arguments from word from, its parameters matched by unambiguous prefix as PowerShell
// matches them: { named, pos }, or null when a word is an expansion or a parameter is not in table.
function psArgs(w, o, from, table) {
  const named = {};
  const pos = [];
  for (let a = from; a < w.length; a++) {
    if (o[a]) return null;
    const m = /^-([A-Za-z]+)(?::(.*))?$/s.exec(w[a]);
    if (!m) { pos.push(w[a]); continue; }
    const p = m[1].toLowerCase();
    const hits = Object.keys(table).filter((k) => k.startsWith(p));
    const name = hits.includes(p) ? p : hits.length === 1 ? hits[0] : null;
    if (name === null) return null;
    if (m[2] !== undefined) named[name] = m[2];
    else if (table[name]) { if (a + 1 >= w.length || o[a + 1]) return null; named[name] = w[++a]; }
  }
  return { named, pos };
}
// A PowerShell cmdlet name without its module qualifier (Microsoft.PowerShell.Utility\Set-Alias), lower-cased.
const psHead = (x) => String(x || '').replace(/^[A-Za-z0-9_.]+\\/, '').toLowerCase();
const DRIVES = /^(alias|function):/i;
// Set-Alias's arguments read from word 1: [name, value], or null when they do not read so.
function setAliasArgs(w, o) {
  const r = psArgs(w, o, 1, SET_ALIAS_ARGS);
  if (!r) return null;
  const name = r.named.name !== undefined ? r.named.name : r.pos.shift();
  const value = r.named.value !== undefined ? r.named.value : r.pos.shift();
  return !name || !value || r.pos.length > 0 || /[*?[]/.test(name) ? null : [name, value];
}
// The definitions cmd makes, added to defs ({ bash, powershell }: Maps, PowerShell's names lower-cased):
// { ok, defines, texts }. ok false: it holds a definition the guard cannot read; defines: it defines one
// (its own words are not read as uses); texts: PowerShell function bodies written as strings.
function aliasDefs(cmd, defs) {
  const w = cmd.words;
  const o = cmd.opaque || [];
  const out = { ok: true, defines: false, texts: [] };
  const fail = () => Object.assign(out, { ok: false });
  if (cmd.dialect === 'powershell') {
    // A drive variable written: $alias:g = 'git', $function:g = '...', or with the value attached.
    // ${alias:g} reaches the reader in pieces, a command whose first word names the drive: unread.
    if (DRIVES.test(w[0] || '')) return fail();
    for (let k = 0; k < w.length; k++) {
      const m = /^\$(alias|function):([^=]+?)(?:([-+*/%?]*=)(.*))?$/is.exec(w[k]);
      if (!m) continue;
      const attached = m[3] !== undefined;
      if (!attached && !/^[-+*/%?]*=$/.test(w[k + 1] || '')) continue; // a read
      const value = attached ? m[4] : w[k + 2];
      const only = attached ? w.length === k + 1 : w.length === k + 3 && !o[k + 2];
      if (k !== 0 || !only || (attached ? m[3] : w[k + 1]) !== '=' || !value || (attached && value.includes('$'))) return fail();
      out.defines = true;
      if (m[1].toLowerCase() === 'alias') defs.powershell.set(m[2].toLowerCase(), value);
      else out.texts.push(value);
    }
    const head = psHead(w[0]);
    if (o[0]) {
      // A command word that is an expansion: read as Set-Alias when its arguments read so. An assignment
      // ($env:X = 'v', $x += 1) runs no command there.
      if (/^[-+*/%?]*=$/.test(w[1] || '') || w[0].includes('=')) return out;
      if (w.slice(1).some((x) => DRIVES.test(x))) return fail();
      const r = setAliasArgs(w, o);
      if (r && /^[\w.-]+$/.test(r[0])) defs.powershell.set(r[0].toLowerCase(), r[1]);
      return out;
    }
    if (SET_ALIAS_PS.has(head)) {
      const r = setAliasArgs(w, o);
      if (!r) return fail();
      defs.powershell.set(r[0].toLowerCase(), r[1]);
      out.defines = true;
      return out;
    }
    if (head === 'import-alias' || head === 'ipal') return fail();
    if (!SET_ITEM_PS.has(head) && !ITEM_WRITERS_PS.has(head)) return out;
    if (!w.some((x, k) => k > 0 && /^(alias|function):\S*$/i.test(x))) return out;
    if (!SET_ITEM_PS.has(head)) return fail();
    const r = psArgs(w, o, 1, SET_ITEM_ARGS);
    if (!r) return fail();
    const where = r.named.path !== undefined ? r.named.path : r.named.literalpath !== undefined ? r.named.literalpath : r.pos.shift();
    const m = /^(alias|function):[\\/]?(.*)$/is.exec(where || '');
    if (!m) return fail();
    const name = m[2] || r.named.name;
    const value = r.named.value !== undefined ? r.named.value : r.pos.shift();
    out.defines = true;
    if (m[1].toLowerCase() === 'function') {
      // Set-Item function:g { ... }: the script block is commands already, read where it stands.
      if (!name || r.pos.length > 0) return fail();
      if (value) out.texts.push(value);
      return out;
    }
    if (!name || !value || r.pos.length > 0 || /[*?[]/.test(name)) return fail();
    defs.powershell.set(name.toLowerCase(), value);
    return out;
  }
  let k = 0;
  let prefixed = false;
  for (; k < w.length; k++) {
    if (/^BASH_ALIASES/.test(w[k])) {
      const m = /^BASH_ALIASES\[([^\]]+)\]=(.*)$/s.exec(w[k]);
      if (!m || o[k]) return fail();
      defs.bash.set(m[1], m[2]);
      out.defines = true;
      continue;
    }
    if (isEnvAssign(w[k]) || PREFIX_WORDS.has(w[k]) || w[k] === 'builtin') { prefixed = prefixed || !isEnvAssign(w[k]); continue; }
    if (prefixed && w[k].startsWith('-') && !o[k]) continue; // command -p, command --, builtin --
    break;
  }
  // Any other write to BASH_ALIASES (read, printf -v, declare -n r=BASH_ALIASES, an array assignment).
  if (w.slice(k).some((x) => /(^|=)BASH_ALIASES\b/.test(x))) return fail();
  if (k >= w.length) return out;
  if (o[k]) {
    // A command word that is an expansion: read as alias (x=alias; $x g=git).
    for (let a = k + 1; a < w.length; a++) {
      const eq = w[a].indexOf('=');
      if (!o[a] && eq > 0 && /^[\w.@%+:,-]+$/.test(w[a].slice(0, eq)) && !w[a].startsWith('-')) defs.bash.set(w[a].slice(0, eq), w[a].slice(eq + 1));
    }
    return out;
  }
  // source or . of a pipe, a process substitution or stdin reads text the reader does not see.
  if (w[k] === 'source' || w[k] === '.') {
    const f = w[k + 1];
    if (f === undefined || o[k + 1] || f === '-' || /^\/dev\/(stdin|fd\/)/.test(f)) return fail();
    return out;
  }
  if (DECLARES.has(w[k]) && w.slice(k + 1).some((x) => /BASH_ALIASES/.test(x))) return fail();
  if (w[k] !== 'alias') return out;
  out.defines = true;
  let opts = true;
  for (let a = k + 1; a < w.length; a++) {
    if (o[a]) return fail();
    if (opts && w[a] === '--') { opts = false; continue; }
    if (opts && w[a].startsWith('-')) continue;
    opts = false;
    const eq = w[a].indexOf('=');
    if (eq > 0) defs.bash.set(w[a].slice(0, eq), w[a].slice(eq + 1));
  }
  return out;
}
const aliasKey = (dialect, name) => `${dialect === 'powershell' ? 'ps' : 'bash'}\0${name}`;
// The command line cmd becomes when it names an alias in defs (not one of skip, the aliases being
// expanded): its words as written, the alias's value in that word's place. { text, name, skip } or null
// when no alias stands there; { text: null } when the command's words as written are not known.
function aliasExpansion(cmd, defs, skip) {
  const ps = cmd.dialect === 'powershell';
  const table = ps ? defs.powershell : defs.bash;
  if (table.size === 0) return null;
  const w = cmd.words;
  const o = cmd.opaque || [];
  const named = (k) => !o[k] && table.has(ps ? w[k].toLowerCase() : w[k]) && !skip.has(aliasKey(cmd.dialect, ps ? w[k].toLowerCase() : w[k]));
  let k = -1;
  let attached = null; // PowerShell $x=g: the assignment written onto the name
  if (ps) {
    for (let j = 0; j < w.length && k < 0; j++) {
      if (named(j)) { k = j; break; }
      const m = o[j] && /^((?:\[[^\]]*\])*\$[\w:]+(?:[-+*/%]|\?\?)?=)([^=$]+)$/.exec(w[j]);
      if (m && table.has(m[2].toLowerCase()) && !skip.has(aliasKey('powershell', m[2].toLowerCase()))) { k = j; attached = m; }
    }
  } else {
    let coproc = false;
    for (let j = 0; j < w.length; j++) {
      if (named(j)) { k = j; break; }
      if (isEnvAssign(w[j]) || PREFIX_WORDS.has(w[j])) { coproc = false; continue; }
      if (w[j] === 'coproc') { coproc = true; continue; }
      if (coproc) { coproc = false; continue; } // coproc NAME { ...; }
      break;
    }
  }
  if (k < 0) return null;
  const name = attached ? attached[2].toLowerCase() : ps ? w[k].toLowerCase() : w[k];
  const raw = cmd.raw || [];
  if (raw.length !== w.length || raw.some((x) => typeof x !== 'string')) return { text: null, name, skip };
  const now = new Set(skip).add(aliasKey(cmd.dialect, name));
  let rest = raw.slice(k + 1);
  let value = table.get(name);
  if (ps) {
    value = /^[A-Za-z0-9_.\\/:~-]+$/.test(value) ? value : `& '${value.replace(/'/g, "''")}'`;
    if (attached) value = `${attached[1]} ${value}`;
  } else {
    // A value that ends in a blank: the next word is read for an alias too (alias s='sudo ').
    while (/[ \t]$/.test(value) && rest.length > 0 && table.has(rest[0]) && !now.has(aliasKey('bash', rest[0]))) {
      now.add(aliasKey('bash', rest[0]));
      value += table.get(rest[0]);
      rest = rest.slice(1);
    }
  }
  return { text: [...raw.slice(0, k), value, ...rest].join(' '), name, skip: now };
}
// Adds to list (commandsOf's) every command an alias on the line runs, the commands of a PowerShell function
// defined from a string, and a command marked aliasUnknown for each definition the guard cannot read.
// state: { defs, skip } of the line an expansion came from.
function expandAliases(list, levels, state) {
  const defs = state ? state.defs : { bash: new Map(), powershell: new Map() };
  const skip = state ? state.skip : new Set();
  const extra = [];
  const unknown = (cmd, dir) => extra.push({ cmd: { words: [SUBST], opaque: [true], text: cmd.text, stdin: [], fromData: true, aliasUnknown: true,
    level: cmd.level || 0, seq: `${cmd.seq}\0alias` }, dir });
  // Text read one level below cmd: its commands join the list, fromData (past the levels, unknown).
  const readBelow = (cmd, dir, text, dialect, tag, sk) => {
    const left = levels - (cmd.level || 0) - 1;
    if (text === null || left < 0) { unknown(cmd, dir); return; }
    for (const { cmd: c, dir: d } of commandsOf(text, dialect, dir, left, false, { defs, skip: sk })) {
      c.level = (c.level || 0) + (cmd.level || 0) + 1;
      c.fromData = true;
      c.seq = `${cmd.seq}\0${tag}\0${c.seq}`;
      if (cmd.hidden) c.hidden = true;
      if (cmd.outer) c.outer = true;
      extra.push({ cmd: c, dir: d });
    }
  };
  const defining = new Set();
  const bodies = [];
  for (const { cmd, dir } of list) {
    const r = aliasDefs(cmd, defs);
    if (!r.ok) unknown(cmd, dir);
    if (r.defines) defining.add(cmd);
    for (const t of r.texts) bodies.push({ cmd, dir, t });
  }
  for (const { cmd, dir, t } of bodies) readBelow(cmd, dir, t, 'powershell', 'function', skip);
  for (const { cmd, dir } of list) {
    if (defining.has(cmd)) continue;
    const x = aliasExpansion(cmd, defs, skip);
    if (x) readBelow(cmd, dir, x.text, cmd.dialect, 'alias', x.skip);
  }
  list.push(...extra);
  return list;
}
// aliases: the { defs, skip } of the line an alias expansion came from (expandAliases).
function commandsOf(command, dialect, cwd, levels = 3, held = false, aliases = null) {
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
  // outer (test 2(e), ADR 0039): the held text may hold code the line it came from made. Decided for each
  // data string by where it stands (the parser's dataOf), never by its text: it is not one whole word,
  // single-quoted, of a command that is no joining runner (bash -c 'text'), or it came from such text.
  // eval's text is parsed again as code, its expansions included, so it is always outer.
  const literal = (p, i) => {
    const d = (p.dataOf || [])[i];
    return Boolean(d && d.lit && joinedText(d.cmd) === null && !(d.cmd.opaque || [])[d.k]);
  };
  const queue = (p, hidden, level, id, outer) => {
    // The id each data string is read under, so env -S text that is one of them keys the same command.
    const dataId = new Map();
    const runs = runner(p.commands);
    if (runs) {
      p.data.forEach((text, i) => {
        const n = ++texts;
        if (!dataId.has(text)) dataId.set(text, n);
        pending.push({ text, dialects: ['bash', 'powershell'], hidden, id: n, outer: outer || !literal(p, i) });
      });
    }
    // A runner that joins its arguments runs them as one line (eval "git reset" --hard): read joined,
    // unless its one argument is a whole quoted word, read above as this text (outer: its command joins).
    for (const c of p.commands) {
      const text = joinedText(c);
      if (text === null) continue;
      const own = runs && p.data.some((t, i) => t === text && (p.dataOf || [])[i] && p.dataOf[i].cmd === c);
      if (!own) pending.push({ text, dialects: ['bash', 'powershell'], hidden, subst: true, id: ++texts, outer: true });
    }
    const started = p.commands.map(startProcessCommand).filter(Boolean);
    for (const c of started) { c.level = level; if (id !== undefined) c.seq = `${id}\0started\0${c.text}`; if (outer) c.outer = true; }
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
        const e = { words: r.words, opaque: r.opaque, split: r.split, text, stdin: [], fromData: true, hidden, dialect: 'bash', level, seq: `${dataId.get(text) || ++texts}\0${text}` };
        if (outer) e.outer = true;
        cmds.push(e);
        const both = ['bash', 'powershell'];
        if (runsText(e)) for (const t of r.words.slice(1)) pending.push({ text: t, dialects: both, hidden, subst: true, id: ++texts, outer: true });
        const joined = joinedText(e);
        if (joined !== null) pending.push({ text: joined, dialects: both, hidden, subst: true, id: ++texts, outer: true });
        for (const t of rebaseExecs(e)) pending.push({ text: t, dialects: ['bash'], hidden: true, id: ++texts, outer: true });
        envCommands(e, nest + 1);
      }
    };
    for (const c of p.commands.concat(started)) {
      for (const text of rebaseExecs(c)) pending.push({ text, dialects: ['bash'], hidden: true, id: ++texts, outer: true });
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
          cmds.push(Object.assign(c, { fromData: true, hidden: t.hidden, dialect: d, level: depth + 1, seq: `${t.id}\0${c.text}` }, t.outer ? { outer: true } : {}));
        }
        queue(p, t.hidden, depth + 1, t.id, t.outer);
      }
    }
  }
  // Fails closed: what the limit leaves unread could run anything.
  if (pending.length > 0) cmds.push({ words: [SUBST], opaque: [true], text: pending[0].text, stdin: [], fromData: true, tooDeep: true, level: levels + 1 });
  cmds.forEach((c, k) => { if (c.seq === undefined) c.seq = `#${k}`; });
  let dir = cwd;
  const list = cmds.map((c) => {
    const at = dir;
    // A Bash substitution is a subshell: its directory change moves nothing (PowerShell's $( ) shares scope).
    if (c.inSubst && c.dialect !== 'powershell') return { cmd: c, dir: at };
    if (!c.fromData && ['cd', 'set-location', 'sl', 'chdir', 'pushd'].includes(c.words[0].toLowerCase())) dir = resolveDir(dir, c.words[1]);
    return { cmd: c, dir: at };
  });
  // A redirection with no command word on the line itself (test 2(d), part 2; held text refuses anyway).
  if (top.bareRedirect) list.bareRedirect = true;
  // The words of the line's own commands that are one whole quoted string (the parser's dataOf; test 2(f),
  // part 1: a PowerShell $env: statement's value).
  for (const dd of top.dataOf || []) if (dd) (dd.cmd.wholeQuoted = dd.cmd.wholeQuoted || [])[dd.k] = dd.lit ? 'single' : 'double';
  return expandAliases(list, levels, aliases);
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
        return { asIf: { words: ['git', ...w.slice(k + 1)], opaque: [false, ...o.slice(k + 1)], split: [false, ...(cmd.split || []).slice(k + 1)], text: cmd.text, stdin: [], fromData: true }, count: !alt };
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
    asIf: { words: ['git', ...w.slice(k + 1)], opaque: [false, ...o.slice(k + 1)], split: [false, ...(cmd.split || []).slice(k + 1)], text: cmd.text, stdin: [], fromData: true },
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
  alias: () => 'an alias defined on the line can stand for any command, and the guard cannot read this definition or what it expands to',
  'as-if': (cw) => (cw.held ? `read as a shell, its own text would be refused (${cw.prefix})`
    : `read as git, what follows would be refused (${cw.prefix})`),
};
const commandWordAdvice = (cw, ctx) => floor(`The command word is an expansion on a line that names git, and ${CW_WHY[cw.test](cw)}`,
  'write git by name with its arguments spelled out (another program: name it, or give a path that ends in its file name)', ctx);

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
// The first rule but those in skip that refuses r, as { as, prefix }: the prefix the refusal gives (rule 4's for an
// integration), else the rule's. null when none refuses.
function firstRefusal(r, ctx, skip) {
  for (const ru of RULES) {
    if (skip.includes(ru.n)) continue;
    const t = ru.test(r, ctx);
    if (t) return { as: ru.n, prefix: (typeof t === 'object' && t.prefix) || ru.prefix };
  }
  return null;
}
function asIfRefusal(asIf, dir, shellEnv, ctx, line, levels) {
  for (const r of invocations(asIf, dir)) {
    if (r.sub === SUBST) continue;
    r.shellEnv = shellEnv;
    const hit = firstRefusal(r, ctx, [19, 20]);
    if (hit) return hit;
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
  if (cmd.aliasUnknown) return { as: 19, prefix: `unexpanded argument: ${CW_WHY.alias()}` };
  for (const r of invocations(cmd, dir)) {
    r.shellEnv = shellEnv;
    const hit = firstRefusal(r, ctx, [20]);
    if (hit) return hit;
    if (isPush(r.sub)) return { as: 20, prefix: 'a push the scan cannot read through it' };
  }
  const cw = commandWord(cmd, line);
  if (cw && cw.deny) return { as: 19, prefix: `unexpanded argument: ${CW_WHY[cw.deny]({})}` };
  if (cw && cw.asIf) return asIfRefusal(cw.asIf, dir, shellEnv, ctx, line, levels);
  return null;
}

// The deny log's key for a line: a hash of its text, so repeats can be counted without the text.
const lineHash = (t) => require('crypto').createHash('sha256').update(t).digest('hex').slice(0, 16);

// Tests 2(b) to 2(g) of ADR 0039 (sibling, section 2) accept a command by a fact and record it here:
// notePass(ctx, rule, test, sub) adds a pass line's own fields to ctx.passes, which the hook appends
// to the log with outcome "passed" when the line is allowed (none is written for a refused line, and
// --explain writes none). Callers: rule 20, test 2(b) (fetch-readonly), test 2(c) (hook-active) and test 2(g), the scan's
// (paired-identity, one per push whose fields a line of the identities file passed); rules 5 to 9, 16 and 17, test
// 2(d) (clean-tree, reachable; discarding); rule 19, test 2(e) (config-read); rule 14, test 2(f) (config-file,
// once per line). An unknown test name throws, which blocks the command (exit 2). key, when given, names what
// passed (a push's wordKey, or 'line'): a second
// note of the same rule, test and key adds nothing.
const PASS_TESTS = new Set(['fetch-readonly', 'hook-active', 'clean-tree', 'reachable', 'config-read', 'config-file', 'paired-identity']);
function notePass(ctx, rule, test, sub, key) {
  if (!PASS_TESTS.has(test)) throw new Error(`unknown pass test ${test}`);
  if (key !== undefined) {
    const k = `${rule}\0${test}\0${key}`;
    ctx.passKeys = ctx.passKeys || new Set();
    if (ctx.passKeys.has(k)) return;
    ctx.passKeys.add(k);
  }
  const p = { rule, test };
  if (sub !== undefined && sub !== SUBST) p.sub = GIT_SUBCOMMANDS.has(sub) ? sub : 'other';
  if (ctx.passes) ctx.passes.push(p);
}

// The verdict for one command line: null (allow) or { reason, log } (log: the deny log's fields
// for this deny, beyond the ones main adds). passes, when given, collects the pass lines' fields
// (notePass) of the tests that accepted a part of the line.
function decide(command, dialect, agent, cwd, loaded, passes) {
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
    // An alias definition the guard cannot read, or an expansion past the depth limit (expandAliases): the same gate.
    if (cmd.aliasUnknown) { if (mentionsGit) items.push({ inv: opaqueInv(dir, cmd.text, { cw: { test: 'alias' }, seq: cmd.seq }) }); continue; }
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
      reason: `git-guard: policy file is malformed (${loaded.error}): \`${clip((first.inv || first).text)}\`. ${floor('Every git command is denied until it is fixed', 'fix the file with the Edit tool', null)} A key from a newer base is one cause: remove it with the Edit tool (git, this checkout included, is denied until the policy loads), run the update, which brings the new policy.js, then put the key back.`,
      log: { rule: 'policy', test: 'malformed', hash: lineHash(command) },
    };
  }
  // Config by environment. envConfig: the GIT_CONFIG_KEY_n keys, each { name, value, opaque } (opaque: the key
  // cannot be seen; rule 14 refuses). A word that names GIT_CONFIG_COUNT or GIT_CONFIG_KEY_n (by token, as
  // cfgVarsOf names the four) is read only as a Bash NAME=value word among those that open its command, or an
  // export's; any other spelling (Set-Item env:, ${env:...}, a .NET call, $env:, env NAME=value, unset, a word
  // that only mentions it) is a key that cannot be seen. cfgNamed: every word that names one of rule 14's
  // variables, with its command and index, for test 2(f)'s part 1.
  const envConfig = [];
  const cfgNamed = [];
  for (const { cmd } of cmds) {
    const o = cmd.opaque || [];
    cmd.words.forEach((w, k) => {
      const names = cfgVarsOf(w);
      if (names.length > 0) cfgNamed.push({ cmd, k, names });
      if (!(/\s/.test(w) ? KEY_VAR_LEAD.test(w) : KEY_VAR_TOKEN.test(w))) return;
      const m = /^(GIT_CONFIG_COUNT|GIT_CONFIG_KEY_\d+)=(.*)$/is.exec(w);
      const lead = cmd.words.slice(0, k).every(isEnvAssign) || (cmd.words[0] === 'export' && k > 0);
      if (cmd.dialect === 'powershell' || !m || !lead) envConfig.push({ name: 'GIT_CONFIG_KEY', value: '', opaque: true });
      else if (/^GIT_CONFIG_KEY_/i.test(m[1])) envConfig.push({ name: m[1], value: m[2], opaque: Boolean(o[k]) });
    });
  }
  // Rule 20's company for a push: the first other git word any reading of which is not read-only, or
  // a command word that is an expansion rule 20 counts. Order on the line is not read. fetchOk: read
  // with test 2(b) (notReadOnly). at: the item's place, so two readings can be told apart.
  const company = (push, fetchOk) => {
    for (const [at, x] of items.entries()) {
      if (x.inv) {
        if (wordKey(x.inv) === wordKey(push)) continue;
        const why = x.inv.cw ? 'expansion' : notReadOnly(x.inv, fetchOk);
        if (why) return { text: x.inv.text, why, sub: why === 'subcommand' ? x.inv.sub : undefined, at };
      } else if (x.counted || (x.asIf && x.count)) return { text: x.text, why: 'expansion', at };
    }
    return null;
  };
  // The fetches test 2(b)'s part 1 accepts beside push: other git words read-only only with the test.
  const acceptedFetches = (push) => items.filter((x) => x.inv && !x.inv.cw && x.inv.sub === 'fetch' && wordKey(x.inv) !== wordKey(push) &&
    notReadOnly(x.inv, true) === null && notReadOnly(x.inv) !== null).map((x) => x.inv);
  // Test 2(c)'s reading of the company of push, over every reading of every other git word: other, true
  // when a word is neither read-only, nor of HOOK_SUBS, nor a fetch test 2(b)'s part 1 accepts (or a
  // command word is an expansion rule 20 counts); words, the first word of HOOK_SUBS whose own words fail
  // ({ inv, why }); accepted, the words of HOOK_SUBS that pass, in source order.
  const hookCompany = (push) => {
    const out = { other: false, words: null, accepted: [] };
    for (const x of items) {
      if (x.inv) {
        if (wordKey(x.inv) === wordKey(push) || (!x.inv.cw && notReadOnly(x.inv) === null)) continue;
        if (x.inv.cw) out.other = true;
        else if (HOOK_SUBS.has(x.inv.sub)) {
          const why = hookWordsWhy(x.inv);
          if (!why) out.accepted.push(x.inv);
          else if (!out.words) out.words = { inv: x.inv, why };
        } else if (!(x.inv.sub === 'fetch' && notReadOnly(x.inv, true) === null)) out.other = true;
      } else if (x.counted || (x.asIf && x.count)) out.other = true;
    }
    return out;
  };
  // Tests 2(d) and 2(e): the line's commands, each command's invocations, 2(d)'s answer per git word
  // (discards) and the words it passed (discardPassed, so one word writes one pass line).
  const invsByCmd = new Map();
  for (const x of items) if (x.inv && x.inv.cmd) invsByCmd.set(x.inv.cmd, (invsByCmd.get(x.inv.cmd) || []).concat([x.inv]));
  const ctx = {
    agent, policy: loaded.policy, envConfig, company, acceptedFetches, hookCompany, fetchRepos: new Map(), passes,
    cmds, invsByCmd, discards: new Map(), discardPassed: new Set(), cfgNamed, cwd,
    // A plain line, part 1: the whole command text and the dialect it is read in (plainPush).
    line: command, dialect,
  };
  // Test (d)'s as-if and held readings ask no ADR 0039 fact test (factsAsked): the rules refuse as at strict.
  const hypothetical = Object.assign({}, ctx, { hypothetical: true });
  // Test (d), the as-if reading (asIfRefusal).
  const invs = [];
  for (const x of items) {
    if (x.inv) { invs.push(x.inv); continue; }
    if (!x.asIf) continue;
    const refused = asIfRefusal(x.asIf, x.dir, x.shellEnv, hypothetical, command, x.levels);
    if (refused) {
      const inv = opaqueInv(x.dir, x.text, { cw: Object.assign({ test: 'as-if' }, refused), seq: x.seq });
      if (envUnresolved) inv.envUnresolved = true;
      invs.push(inv);
      // Keep its place in the company: a refused expansion is still an expansion.
      x.inv = inv;
    }
  }
  if (invs.length === 0) return null;
  // Every git word of the line, in source order (test 2(f): its push test and the pass line's subcommand).
  ctx.invs = invs;
  for (const rule of RULES) {
    for (const inv of invs) {
      const r = rule.test(inv, ctx);
      if (!r) continue;
      const o = typeof r === 'object' ? r : { advice: typeof r === 'string' ? r : adviceOf(rule, ctx) };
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
// (HOME, then USERPROFILE), or the file HOOK_DENY_LOG names; null when there is neither. On Windows
// a HOOK_DENY_LOG of nul or /dev/null is the null device: Git Bash hands /dev/null to a native program
// as nul, and Node opens a relative nul as a file of that name in the working directory.
function denyLogFile() {
  const named = process.env.HOOK_DENY_LOG;
  if (named) return process.platform === 'win32' && /^(nul|\/dev\/null)$/i.test(named) ? require('os').devNull : named;
  const home = process.env.HOME || process.env.USERPROFILE;
  return home ? path.join(home, '.claude', 'git-guard-denials.jsonl') : null;
}
// One log line: the time and hook, the fields of this outcome, then the payload's caller, dialect
// and, when it carries them, its session_id and tool_use_id (ADR 0039 item 7).
function logEntry(fields, outcome, meta) {
  const e = Object.assign({ t: new Date().toISOString(), hook: 'git-guard' }, fields, { outcome, caller: meta.caller, dialect: meta.dialect });
  if (meta.session) e.session = meta.session;
  if (meta.toolUseId) e.toolUseId = meta.toolUseId;
  return e;
}
// Appends one line. Called after the decision is on stdout; a failed write is dropped by the caller.
function appendLine(entry) {
  const file = denyLogFile();
  if (!file) return;
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.appendFileSync(file, `${JSON.stringify(entry)}\n`);
}

// node .claude/hooks/git-guard.js --denials [--json] [--days <n>] | --denials --prune <days>
const DENIALS_USAGE = 'usage: node .claude/hooks/git-guard.js --denials [--json] [--days <n>]\n' +
  '       node .claude/hooks/git-guard.js --denials --prune <days>\n' +
  '       node .claude/hooks/git-guard.js --explain \'<command>\' [--agent <type>] [--cwd <dir>] [--dialect bash|powershell]\n';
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
  // The scan's own lines (ADR 0036 item 7) carry a mode in place of a rule. A line with no outcome
  // (the scan's, or the guard's written before ADR 0039) is a refusal.
  const outcomeOf = (o) => (o.outcome === 'passed' ? 'passed' : 'refused');
  // A shared-line refusal where test 2(c) was asked and a part failed is counted under its own key, by
  // factWhy (ADR 0039 P10), so the main record's trigger (factWhy state) can be read.
  const keyOf = (o) => (o.hook === 'privacy-scan' ? `privacy-scan ${o.mode} ${o.test}`
    : `${o.hook || 'git-guard'} rule ${o.rule}${o.test ? ` ${o.test}` : ''}${o.fact ? ` fact ${o.fact} ${o.factWhy}` : ''}`);
  // A judge line (ADR 0039, contract section 7: --allow and --allow-owner) is neither a denial nor a
  // pass: it is left out of the head line's counts and listed under judge with its applied and refused.
  const isJudge = (o) => o.hook === 'judge';
  const judged = recent.filter((p) => isJudge(p.o));
  const counted = recent.filter((p) => !isJudge(p.o));
  const counts = new Map();
  for (const p of counted) { const k = `${outcomeOf(p.o)}  ${keyOf(p.o)}`; counts.set(k, (counts.get(k) || 0) + 1); }
  const passed = counted.filter((p) => outcomeOf(p.o) === 'passed').length;
  const out = [`git-guard: ${counted.length - passed} denials${passed ? ` and ${passed} passes` : ''} in the last ${days} days (${file})${unreadable ? `, ${unreadable} unreadable lines skipped` : ''}`];
  for (const [k, n] of [...counts.entries()].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1))) out.push(`${String(n).padStart(6)}  ${k}`);
  if (judged.length > 0) out.push(`${String(judged.length).padStart(6)}  judge`);
  for (const { o } of recent) {
    if (isJudge(o)) {
      const cls = o.classes && typeof o.classes === 'object' ? Object.entries(o.classes).map(([c, n]) => `${c} ${n}`).join(', ') : '';
      out.push(`${o.t}  judge  applied ${o.applied}, refused ${o.refused}${cls ? ` (classes ${cls})` : ''}`);
      continue;
    }
    const extra = ['as', 'held', 'why', 'sub'].filter((f) => o[f] !== undefined).map((f) => `${f} ${o[f]}`);
    if (o.classes) extra.push(`classes ${Object.entries(o.classes).map(([c, n]) => `${c} ${n}`).join(', ')}`);
    const who = [o.caller, o.dialect].filter((x) => x !== undefined).join(' ');
    out.push(`${o.t}  ${outcomeOf(o)}  ${keyOf(o)}${extra.length ? ` (${extra.join('; ')})` : ''}  ${who}${o.hash !== undefined ? `  line ${o.hash}` : ''}`);
  }
  process.stdout.write(`${out.join('\n')}\n`);
}

// node .claude/hooks/git-guard.js --explain '<command>' [--agent <type>] [--cwd <dir>] [--dialect
// bash|powershell] (ADR 0039 item 7): the hook's decision for that command, as the named agent (the
// main session without --agent) in that directory (the current one without --cwd), under the policy
// the hook would load. Prints { decision: "allow" } or { decision: "deny", rule, test, ..., reason },
// with passed: the pass lines' fields when a test accepted part of the line; exits 0 either way. Both
// carry level: the git.refusals of the policy loaded (balanced where it sets no key), null where the
// policy is malformed and the guard applies none; an update probes for it to learn that the guard in
// place reads the level. It runs only the read-only git (and gh) the rules run, never the command,
// and writes no log line.
function explainCli(args) {
  const usage = (why) => { process.stderr.write(`git-guard: ${why}\n${DENIALS_USAGE}`); process.exit(2); };
  const command = args[1];
  if (typeof command !== 'string') usage('--explain needs a command');
  let agent = null;
  let cwd = process.cwd();
  let dialect = 'bash';
  for (let i = 2; i < args.length; i++) {
    const v = args[i + 1];
    if (args[i] === '--agent' && v !== undefined) agent = v === '' ? null : v;
    else if (args[i] === '--cwd' && v !== undefined) cwd = path.resolve(v);
    else if (args[i] === '--dialect' && (v === 'bash' || v === 'powershell')) dialect = v;
    else if (args[i] === '--dialect') usage('--dialect takes bash or powershell');
    else if (args[i] === '--agent' || args[i] === '--cwd') usage(`${args[i]} needs a value`);
    else usage(`unknown argument ${args[i]}`);
    i++;
  }
  const passes = [];
  let verdict;
  const loaded = load();
  try { verdict = decide(command, dialect, agent, cwd, loaded, passes); } catch (e) {
    process.stderr.write(`git-guard --explain: internal error (${e && e.message ? e.message : String(e)}); the hook would block this command.\n`);
    process.exit(1);
  }
  const out = verdict ? Object.assign({ decision: 'deny' }, verdict.log, { reason: verdict.reason }) : { decision: 'allow' };
  delete out.hash;
  out.level = loaded.error ? null : loaded.policy.git.refusals;
  if (!verdict && passes.length) out.passed = passes;
  process.stdout.write(`${JSON.stringify(out, null, 2)}\n`);
}

// Required as a module (the harness's unknown-name case for notePass), it exports notePass and runs
// neither the hook nor a CLI, but its top level has installed the uncaughtException handler (fail):
// the requiring process then exits 2 with the internal-error line on any uncaught exception, which
// that case relies on. Run as the hook or a CLI, require.main is this module.
if (require.main !== module) {
  module.exports = { notePass };
} else if (process.argv.length > 2) {
  // With an argument the script is a CLI and reads no stdin; its failures are its own, not the hook's.
  process.removeListener('uncaughtException', fail);
  const args = process.argv.slice(2);
  const which = args[0] === '--explain' ? '--explain' : '--denials';
  try { if (which === '--explain') explainCli(args); else denialsCli(args); } catch (e) {
    process.stderr.write(`git-guard ${which}: ${e && e.message ? e.message : String(e)}\n`);
    process.exit(1);
  }
  process.exit(0);
} else {
  hookMain();
}

// The hook: reads the payload on stdin, writes the decision, then the log lines.
function hookMain() {
  let raw = '';
  process.stdin.setEncoding('utf8');
  process.stdin.on('data', (c) => (raw += c));
  process.stdin.on('end', () => {
    let verdict;
    const lines = [];
    try {
      const input = JSON.parse(raw);
      const command = input && input.tool_input && input.tool_input.command;
      if (typeof command !== 'string') process.exit(0);
      const agent = typeof input.agent_type === 'string' && input.agent_type !== '' ? input.agent_type : null;
      const cwd = typeof input.cwd === 'string' && input.cwd ? input.cwd : process.cwd();
      const dialect = input.tool_name === 'PowerShell' ? 'powershell' : 'bash';
      const id = (v) => (typeof v === 'string' && v !== '' ? v : undefined);
      const meta = { caller: agent || 'main', dialect, session: id(input.session_id), toolUseId: id(input.tool_use_id) };
      const passes = [];
      verdict = decide(command, dialect, agent, cwd, load(), passes);
      if (verdict) lines.push(logEntry(verdict.log, 'refused', meta));
      else for (const p of passes) lines.push(logEntry(Object.assign({}, p, { hash: lineHash(command) }), 'passed', meta));
    } catch (e) {
      fail(e);
    }
    if (verdict) {
      process.stdout.write(JSON.stringify({
        hookSpecificOutput: { hookEventName: 'PreToolUse', permissionDecision: 'deny', permissionDecisionReason: verdict.reason },
      }));
    }
    // The log never changes the decision: a failed write is dropped.
    for (const entry of lines) { try { appendLine(entry); } catch (_) { /* dropped */ } }
    process.exit(0);
  });
}
