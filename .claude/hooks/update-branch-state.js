#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// Reads a checkout's hatchery-update branch, the update the base's workshop prepares in a worktree
// of a downstream project, and prints its state: the one reader the push-to-downstream status
// pass, the update-from-hatchery skill (step 2) and the handoff skill (step 1) share (ADR 0038;
// the states and their order: docs/hatchery/decisions/0037-downstream-contract.md, section 6, as
// ADR 0038 changes it). Read-only: it runs git commands that change nothing.
//
//   node .claude/hooks/update-branch-state.js [<dir>] [--merged-into <ref>] [--line-at <ref>] [--base <repo>] [--json | --fields]
//
// <dir> is the checkout (default .). --merged-into is the ref the branch is judged merged into
// (default HEAD); --line-at the ref the checkout's base line is read at (default: --merged-into);
// --base a repository holding the base's history (default <dir>, whose hatchery remote holds it
// after a fetch). Run it in the project's own checkout, not in the branch's worktree.
//
// States, the first that applies:
//   none         no branch hatchery-update
//   staged       its worktree's git directory holds hatchery-update-message.txt
//   in progress  its worktree holds uncommitted changes, or git status fails there
//   merged       the branch is an ancestor of --merged-into
//   stale        tip an "Update from Hatchery" commit over a commit that is neither an update's nor
//                the wave's WIP form, held by neither --merged-into, origin's remote-tracking refs
//                nor another local branch: its cut point was amended or reworded since; why "cut point"
//   prepared     tip an "Update from Hatchery" commit; its base line is ahead of the checkout's
//   stopped      tip a "WIP: update from Hatchery A..B, stopped at step N" commit
//   stale        tip an "Update from Hatchery" commit; the checkout's base line is at or past its
//   unread       tip an "Update from Hatchery" commit; its base line, or the checkout's, is not a
//                commit in --base
//   in progress  anything else: commits on top of the update
//
// Output: one state line, "hatchery-update: <state ...>; worktree <path>" (or "no worktree"), and
// for merged and stale a second line "hatchery-update: for the owner: <command> (<why>)", the
// removal; for a worktree whose directory is gone (in progress, status failed) that line is the
// owner's `git worktree prune`. --json:
// one object (state, why, worktree, date, tip, subject, line, from, step, files, remove). --fields:
// eight lines, for a shell to read in order: state, worktree, date, line, from, step, files, why (an
// absent value is an empty line; files is the space-joined list the status pass prints, or
// "status failed"; why was added last, so a reader of the first seven reads as before). Exit 0
// with a state; 2 on a usage error, or when <dir>, --base or a ref cannot be read. Node built-ins
// only (ADR 0013); nothing here is a promised surface (ADR 0038).
'use strict';
const fs = require('fs');
const path = require('path');
const { spawnSync } = require('child_process');

const BRANCH = 'hatchery-update';
const MESSAGE = 'hatchery-update-message.txt';
const LINE = '^Hatchery base: [0-9a-f]{7,40}';
const WIP = /^WIP: update from Hatchery [0-9a-f]+[.][.][0-9a-f]+, stopped at step ([0-9]+)/;
const UPDATE = 'Update from Hatchery';
const USAGE = 'node .claude/hooks/update-branch-state.js [<dir>] [--merged-into <ref>] [--line-at <ref>] [--base <repo>] [--json | --fields]';

function fail(msg) {
  process.stderr.write(`update-branch-state: ${msg}\n`);
  process.exit(2);
}

function parseArgs(argv) {
  const o = { dir: null, mergedInto: 'HEAD', lineAt: null, base: null, mode: 'line' };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    const val = () => { if (i + 1 >= argv.length) fail(`${a} needs a value; usage: ${USAGE}`); return argv[++i]; };
    if (a === '--help' || a === '-h') { process.stdout.write(`usage: ${USAGE}\n`); process.exit(0); }
    else if (a === '--merged-into') o.mergedInto = val();
    else if (a === '--line-at') o.lineAt = val();
    else if (a === '--base') o.base = val();
    else if (a === '--json') o.mode = o.mode === 'line' ? 'json' : fail(`--json and --fields exclude each other; usage: ${USAGE}`);
    else if (a === '--fields') o.mode = o.mode === 'line' ? 'fields' : fail(`--json and --fields exclude each other; usage: ${USAGE}`);
    else if (a.startsWith('-')) fail(`unknown option ${a}; usage: ${USAGE}`);
    else if (o.dir === null) o.dir = a;
    else fail(`one checkout only; usage: ${USAGE}`);
  }
  o.dir = o.dir || '.';
  o.lineAt = o.lineAt || o.mergedInto;
  o.base = o.base || o.dir;
  return o;
}

// git -C <dir> <args>: { code, out } with out's trailing newlines removed, as $(...) would.
function git(dir, ...args) {
  const r = spawnSync('git', ['-C', dir, ...args], { encoding: 'utf8', windowsHide: true });
  if (r.error) fail(`git could not be run: ${r.error.message}`);
  return { code: r.status, out: (r.stdout || '').replace(/\n+$/, '') };
}

const commitIn = (repo, ref) => (ref ? (git(repo, 'rev-parse', '-q', '--verify', `${ref}^{commit}`).out || '') : '') || '';
const isAncestor = (repo, a, b) => !!a && !!b && git(repo, 'merge-base', '--is-ancestor', a, b).code === 0;

// Whether the branch's cut point has gone: a commit under the tip that <into> does not hold, nor
// origin's remote-tracking refs (a pushed commit is never rewritten, and the status pass cuts at
// origin's tip when the local one is behind it; origin's only, the range the update's review reads;
// a deleted remote branch hides its commits here until the owner prunes), nor any local branch
// but this one (so a HEAD off <Branch> does not read <Branch>'s own commit as gone), whose subject
// is neither an update's nor the wave's WIP form. Such a commit is one the checkout amended or
// reworded after the cut. Every update's commit is taken for a wave's, so a project's own update
// commit amended away under the cut is not seen; the status pass refuses a cut at an unpushed one.
function cutGone(dir, tip, into) {
  const r = git(dir, 'log', '--format=%s', tip, '--not', into, '--remotes=origin', `--exclude=${BRANCH}`, '--branches');
  if (r.code !== 0) fail(`git log ${tip} --not ${into} --remotes=origin --branches failed in ${dir}`);
  return r.out.split('\n').some((l) => l !== '' && !l.startsWith(UPDATE) && !WIP.test(l));
}

// The base line a tree holds at <ref>: the third word of the first matching line under
// docs/design/decisions/, as the status pass's bl() reads it.
function lineAt(dir, ref) {
  const r = git(dir, 'grep', '-hE', LINE, ref, '--', 'docs/design/decisions/');
  if (r.code !== 0 || !r.out) return '';
  return r.out.split('\n')[0].split(' ')[2] || '';
}

function localDate(d) {
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

// A word as a POSIX shell reads it: bare when it holds only safe characters, else single-quoted.
const shq = (s) => (/^[A-Za-z0-9_./:@%+=,-]+$/.test(s) ? s : `'${s.replace(/'/g, `'\\''`)}'`);

function read(o) {
  if (git(o.dir, 'rev-parse', '--git-dir').code !== 0) fail(`${o.dir} is not a git checkout`);
  if (git(o.base, 'rev-parse', '--git-dir').code !== 0) fail(`${o.base} is not a git repository (--base)`);
  const s = { state: 'none', why: null, worktree: null, date: null, tip: null, subject: null, line: null, from: null, step: null, files: null, remove: null };
  const hu = git(o.dir, 'rev-parse', '-q', '--verify', `refs/heads/${BRANCH}`);
  if (hu.code !== 0 || !hu.out) return s;
  s.tip = hu.out;
  const into = commitIn(o.dir, o.mergedInto);
  if (!into) fail(`${o.mergedInto} is not a commit in ${o.dir} (--merged-into)`);
  if (!commitIn(o.dir, o.lineAt)) fail(`${o.lineAt} is not a commit in ${o.dir} (--line-at)`);

  // The worktree that has the branch checked out, as `git worktree list --porcelain` prints it.
  let wt = '';
  const wl = git(o.dir, 'worktree', 'list', '--porcelain');
  let w = '';
  for (const l of wl.out.split('\n')) {
    if (l.startsWith('worktree ')) w = l.slice(9);
    if (l === `branch refs/heads/${BRANCH}` && !wt) wt = w;
  }
  s.worktree = wt || null;

  let dirty = '';
  let mf = '';
  if (wt) {
    const st = git(wt, 'status', '--porcelain');
    if (st.code !== 0) dirty = 'status failed';
    else if (st.out) { s.files = st.out.split('\n').map((l) => l.slice(3)); dirty = s.files.join(' '); }
    const gd = git(wt, 'rev-parse', '--absolute-git-dir');
    if (gd.code === 0 && gd.out) mf = `${gd.out}/${MESSAGE}`;
  }
  const tl = git(o.dir, 'log', '-1', '--format=%cs %s', s.tip).out;
  const tipDate = tl.slice(0, 10);
  s.subject = tl.slice(11);
  s.line = lineAt(o.dir, s.tip) || null;
  s.from = lineAt(o.dir, o.lineAt) || null;
  const bs = commitIn(o.base, s.line);
  const fs_ = commitIn(o.base, s.from);
  const isUpdate = s.subject.startsWith(UPDATE);
  const wip = WIP.exec(s.subject);
  s.date = tipDate;

  let mstat = null;
  if (mf) { try { mstat = fs.statSync(mf); } catch (e) { mstat = null; } }
  if (mstat && mstat.isFile()) { s.state = 'staged'; s.date = localDate(mstat.mtime); }
  else if (dirty) { s.state = 'in progress'; s.why = dirty === 'status failed' ? 'status failed' : 'files'; }
  else if (isAncestor(o.dir, s.tip, into)) s.state = 'merged';
  else if (isUpdate && cutGone(o.dir, s.tip, into)) { s.state = 'stale'; s.why = 'cut point'; }
  else if (isUpdate && bs && bs !== fs_ && isAncestor(o.base, fs_, bs)) s.state = 'prepared';
  else if (wip) { s.state = 'stopped'; s.step = wip[1]; }
  else if (isUpdate && bs && isAncestor(o.base, bs, fs_)) s.state = 'stale';
  else if (isUpdate && (!bs || !fs_)) { s.state = 'unread'; s.why = bs ? 'checkout line' : 'branch line'; }
  else { s.state = 'in progress'; s.why = 'commits on top'; }

  // A worktree whose directory is gone (git keeps its entry, so status fails there): the owner prunes it.
  const gone = s.state === 'in progress' && s.why === 'status failed' && !fs.existsSync(wt);
  if (s.state === 'merged' || s.state === 'stale' || gone) {
    const top = git(o.dir, 'rev-parse', '--show-toplevel').out || path.resolve(o.dir);
    const g = `git -C ${shq(top)}`;
    const rm = wt ? `${g} worktree remove ${shq(wt)} && ` : '';
    if (gone) s.remove = `${g} worktree prune`;
    else s.remove = s.state === 'merged' ? `${rm}${g} branch -d ${BRANCH}` : `${rm}${g} branch -D ${BRANCH}`;
  }
  s.dirty = dirty;
  return s;
}

const short = (x) => (x ? x.slice(0, 7) : 'none');

function words(s, o) {
  switch (s.state) {
    case 'none': return 'none';
    case 'staged': return `staged since ${s.date}`;
    case 'merged': return 'merged';
    case 'prepared': return `prepared since ${s.date}, at ${short(s.line)}`;
    case 'stopped': return `stopped at step ${s.step} since ${s.date}`;
    case 'stale': return 'stale';
    case 'unread': return s.why === 'branch line'
      ? `unread (its base line ${short(s.line)} is not a commit in ${o.base})`
      : `unread (the checkout's base line ${short(s.from)} at ${o.lineAt} is not a commit in ${o.base})`;
    default: return `in progress (${s.dirty || 'no uncommitted file; commits on top of the update'})`;
  }
}

function main() {
  const o = parseArgs(process.argv.slice(2));
  const s = read(o);
  if (o.mode === 'fields') {
    process.stdout.write([s.state, s.worktree, s.date, s.line, s.from, s.step, s.dirty, s.why].map((v) => v || '').join('\n') + '\n');
    return;
  }
  if (o.mode === 'json') {
    const { dirty, ...out } = s;
    process.stdout.write(JSON.stringify(out) + '\n');
    return;
  }
  let text = `hatchery-update: ${words(s, o)}`;
  if (s.state !== 'none') text += s.worktree ? `; worktree ${s.worktree}` : '; no worktree';
  text += '\n';
  if (s.remove) {
    const why = s.state === 'merged' ? `merged into ${o.mergedInto}`
      : s.why === 'cut point' ? `its cut point is no longer in ${o.mergedInto}`
      : s.state === 'stale' ? `its base line ${short(s.line)} is not ahead of the checkout's ${short(s.from)}`
        : `the worktree ${s.worktree} is gone`;
    text += `hatchery-update: for the owner: ${s.remove} (${why})\n`;
  }
  process.stdout.write(text);
}

main();
