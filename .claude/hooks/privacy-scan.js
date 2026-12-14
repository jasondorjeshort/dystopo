#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// The privacy scan (ADR 0018; contract: docs/hatchery/decisions/0018-privacy-scan.md, sections 1 to 3).
// One reader for everything a push sends, with three callers: git-guard's rule 20 requires this
// module, pusher check 5 runs the CLI, and .claude/hooks/git/pre-push runs it for every push made
// outside Claude Code. It reads every commit in `git rev-list <refs> --not <held>`, never the net
// diff: author and committer, the message, the lines each commit adds against every parent, the
// names of the files it adds, and each annotated tag among the refs (message and tagger). <held>
// is what the remotes themselves confirm (git ls-remote, or git's pre-push input), never a local
// remote-tracking ref: the target and, when configured, hatchery. No other remote counts.
//
// Usage:
//   node .claude/hooks/privacy-scan.js [--remote <name> | --no-remote] [--json [--context <n>] | --list] [<ref> ...]
//   node .claude/hooks/privacy-scan.js --pre-push <remote-name> <remote-url>   (stdin: git's lines)
//   node .claude/hooks/privacy-scan.js --text <file> [--json [--context <n>]]
//   node .claude/hooks/privacy-scan.js --message <file> [--json [--context <n>]]
// --message is for a commit message file (ADR 0036 item 5): the file is one message, so its trailer
// block and a downstream line's name token pass as in a pushed commit; a tracked file, or text for gh,
// takes --text. It takes no other mode, ref or remote option.
// Refs default to HEAD; the remote to the one git would pick for a plain push (it must be a
// configured remote; a URL or path is "no remote"). The repository is the current directory.
// --pre-push scans each local sha git sends and excludes each remote sha that is not all zeros and
// what ls-remote lists at <remote-url> (when that cannot be asked, git's shas alone, with a
// notice); the other forms ask the target's push URLs, and a target that cannot be asked is exit
// 2. --list prints the commits the scan would read, one sha per line, oldest first, and scans
// nothing (exit 0, or 2 with the cannot line). stdout: one "HIT <class> <where>: <match>" line per
// hit, then "privacy-scan: <n> hits in <c> commits" or "privacy-scan: clean, <c> commits" ("<c>
// lines" with --text or --message). Notices go to stderr, prefixed "privacy-scan:". Exit 0 clean, 1 hits, 2
// cannot compute ("privacy-scan: cannot <reason>" on stderr and no last line). --json prints one object instead of the lines:
// { "commits", "hits": [{ "class", "where", "match", "commit": <sha40> | null }], "error" }.
// --context <n> (0 to 10, with --json only; ADR 0039, contract section 5.1) is the judge's form: the
// object gains "repoId" (the root commit of HEAD with the earliest committer date, the smallest sha
// among equals, 40 hex digits or 64 in a SHA-256 repository; null in a shallow clone, with no commit,
// outside a repository) and each hit gains its place ("path", "line", "field"), "person" (a field's
// hit), "matchHash" (16 hex of the SHA-256 of the whole match; null for a secret), "judged" (the first
// verdict file by name in ~/.claude/git-guard-verdicts/ holding a hit with the same key: repoId,
// class, field or else path, matchHash; a verdict file that cannot be read gives one notice by its
// name and marks nothing, and a verdicts directory that cannot be read one notice, nothing marked),
// "withheld" and "context" ({ line, before, after } for an email, host, home or word hit in a line;
// up to <n> added lines of the same file and commit, or of a --text file, each side; none for a
// message line; 240 characters each, secret shapes cut to eight). Without --context the object is
// as above and no verdict file is read. A message line's path is <message>, a --text file's its path
// from the top level when it lies in the repository, else <text>.
// What a context never holds (contract 5.1): a source is the added lines of one path over the whole
// range, one commit's or tag's message, a --text file or the --message file. It is secret by name
// (SECRET_FILE: a path's, or a --text file's own name; a message has none) or when any line of it the
// scan read holds a secret shape, lifted or not. A hit that would have a context in a secret source
// has "withheld": "secret" and "context" null; every other hit has "withheld" null.
// In a push, the address of a commit's own author or committer field passes anywhere in that same
// commit's message, whole (no email hit, and inside the address no word, host or home hit but a word a
// never file holds), when the identities file passed the field (below) or, at every level and in every
// push mode, the field is a listed identity's (its trimmed name and lower-cased email one
// privacy.identities entry's pair; the identities file is not opened for it, and it adds no paired
// count and no pass line) (ADR 0039, contract section 3); not in an added line, a file's name, another
// commit's message, a tag's message, or under --text and --message.
// Policy: privacy.allow and privacy.identities through policy.js (HOOK_POLICY_FILE as the hooks);
// a policy that does not load is exit 2. The owner's files, <home>/.claude/ with home being HOME,
// else USERPROFILE, one literal per line, "#" comments, absent is empty, unreadable is exit 2:
// privacy-never.txt (more literals for the word class) and privacy-allow.txt (literals that lift
// word, host and home hits without entering the tracked policy). A word a never file holds is lifted
// by neither allow list (ADR 0036 item 4). A third owner's file, privacy-identities.txt (ADR 0039,
// contract section 3), is read in the push modes alone (the default form, --pre-push, rule 20's
// scan) when the level the privacy section comes with (git.refusals: the CLI's own policy, rule
// 20's pushed repository; no key reads balanced) is balanced or broad, never at strict and never for
// --text, --message or --list. Each line is "<prefix> <Name> <email>"; a field (author, committer,
// tagger) passes both identity and email when, for every URL the push lands at (--pre-push's URL
// argument; else `git remote get-url --push --all <remote>`, untrimmed; none for no named remote, and
// in rule 20 for send-pack and a push line that is not plain), a line whose prefix that URL's
// remoteKey text equals, or extends with "/" when the prefix does not end in .git, holds its name and
// email.
// Malformed lines are skipped and named by number in a notice; with a field still a hit and a good
// line, a notice gives the push's URLs as text. Unreadable is exit 2, absent is no lines.
// A fourth, privacy-fingerprints.txt (contract section 5.6), is read in every mode and at every level
// with the others, in the identities file's way (malformed lines named by number, unreadable exit 2).
// Each line is "<repoId> <class> <path> <matchHash>", one blank between, the id 40 or 64 hex digits,
// the class host, home or word;
// it lifts a hit of that key after both allow lists, a word line at broad only, never a word a never
// file holds, and nothing where the repository has no repoId.
// This clone's never file (ADR 0031 section 4): privacy-never.txt in `git rev-parse --git-common-dir`
// of the repository scanned, same format, more word literals after the owner's; absent (or --text
// outside any repository) is empty, unreadable is exit 2. Its literals alone are lifted on the name
// token of a full-grammar Carry-back:, Carry-back declined: or Base-idea: line of a commit message,
// any line, the subject included; the machine's literals never are.
// Attribution (ADR 0020, superseding ADR 0018 item 10): a `Claude-Session:` line in a commit
// message's trailer block passes when its value is one claude.ai link (the link stays a session hit
// everywhere else); GitHub's web-flow committer passes as committer, never as author or tagger, and
// its noreply address passes in text like the Anthropic one.
// Deny log (ADR 0036 item 7): run as a CLI, a run of the default form, --pre-push, --text or
// --message that exits 1 or 2 appends one line to git-guard's deny log (HOOK_DENY_LOG, else
// <home>/.claude/git-guard-denials.jsonl): t, hook, mode, test and with hits a count per class;
// never a match, a where, a path, a remote or a reason. The module's callers append nothing.
// Module: scanPush, scanText, scanMessage, pushSources, pushRemote, gitRead, context (git-guard uses them);
// listPush, shown, remoteKey, identityLines and fingerprintLines (debug: node -e "console.log(require(
// './.claude/hooks/privacy-scan.js').remoteKey('<url>'))", or identityLines('<text>'), fingerprintLines
// ('<text>')). A hit inside the module also carries its place, its whole match and its line's context,
// which only the judge's form prints; rule 20 reads class, where, match and person.
// Node built-ins only (ADR 0013). Harness: groups PV and PJ in test-hooks.js.
'use strict';
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawnSync } = require('child_process');

const TIMEOUT = 20000;
const MAX_BUFFER = 512 * 1024 * 1024;
const SUBST = '\u0000'; // shell-parse's mark for a value the guard's reader cannot see
const MATCH_CAP = 80;
const BASE_REMOTE = 'hatchery'; // the published base: its commits are never outgoing
const POLICY_PATH = '.claude/hooks/policy.json'; // declares privacy.identities: their addresses pass in its added lines
const ZEROS = /^0+$/;

// A failure to work out or read what a push sends. Its message reads after "cannot ".
class ScanError extends Error {}
const cannot = (reason) => new ScanError(reason);

// The repository and config a scan reads: { dir, pre, env, key }. pre holds global options
// (--git-dir, --work-tree, -c, --config-env) and env the environment for git (undefined: this
// process's own); key identifies the pair for the cache. git-guard builds its own from a command.
const context = (dir, pre, env) => ({ dir, pre: pre || [], env, key: JSON.stringify([dir, pre || [], env ? 'env' : null]) });

// One read-only git command: { ok, out, err }. A timeout or spawn failure is not ok. o.input:
// text for its stdin; o.env: variables added to the context's environment.
function gitRead(g, args, o) {
  const x = o || {};
  const env = x.env ? Object.assign({}, g.env || process.env, x.env) : g.env;
  const r = spawnSync('git', ['-C', g.dir, ...g.pre, ...args],
    { encoding: 'utf8', timeout: TIMEOUT, maxBuffer: MAX_BUFFER, windowsHide: true, env, input: x.input });
  const err = r.error ? r.error.message : ((r.stderr || '').trim().split('\n')[0] || `exit ${r.status}`);
  return { ok: !r.error && r.status === 0, out: r.stdout || '', err };
}
const configAll = (g, key) => {
  const r = gitRead(g, ['config', '--get-all', key]);
  return r.ok ? r.out.split('\n').map((l) => l.trim()).filter(Boolean) : [];
};
// A key's value as git reads it (git config --get): the last value set across git's files, or ''.
const configGet = (g, key) => {
  const r = gitRead(g, ['config', '--get', key]);
  return r.ok ? r.out.trim() : '';
};
function listRefs(g, pattern) {
  const r = gitRead(g, ['for-each-ref', '--format=%(refname)', pattern]);
  if (!r.ok) throw cannot(`list the refs ${pattern} (${r.err})`);
  return r.out.split('\n').map((l) => l.trim()).filter(Boolean);
}
function remotes(g) {
  const r = gitRead(g, ['remote']);
  if (!r.ok) throw cannot(`list the remotes (${r.err})`);
  return r.out.split('\n').map((l) => l.trim()).filter(Boolean);
}
const isUrl = (r) => /[:/\\]/.test(r) || r === '.' || r === '..';

// The remote a push goes to, as git picks it: the command line's repository (words[0]), --repo,
// branch.<current>.pushRemote, remote.pushDefault, branch.<current>.remote, origin, each key by its last
// value (git config --get, as git reads it). null for a URL or a path; a name that is not a configured
// remote throws.
function pushRemote(g, words, repo) {
  let r = (words && words[0]) || repo;
  if (!r) {
    const b = gitRead(g, ['symbolic-ref', '-q', '--short', 'HEAD']);
    const br = b.ok ? b.out.trim() : '';
    r = (br && configGet(g, `branch.${br}.pushRemote`)) || configGet(g, 'remote.pushDefault') ||
      (br && configGet(g, `branch.${br}.remote`)) || 'origin';
  }
  if (r.includes(SUBST)) throw cannot('see the remote (its value is an expansion)');
  if (isUrl(r)) return null;
  if (!remotes(g).includes(r)) throw cannot(`find the remote ${r} (not a configured remote)`);
  return r;
}

// What a push sends: { refs, remote }. p: { words (positionals, the repository first), repo
// (--repo), del, all (--all or --branches), tags, followTags }. refs are each refspec's source
// (HEAD as itself; a glob as every ref it matches, a bare glob under refs/heads/; a deletion
// sends nothing); with no refspec, every ref for a mirror remote, else remote.<r>.push, else
// push.default (matching: each local branch the remote has, by ls-remote; nothing: none; current, simple,
// upstream or unset: HEAD); every local branch for --all; every tag for --tags or --follow-tags.
function pushSources(g, p) {
  const words = p.words || [];
  const remote = pushRemote(g, words, p.repo);
  let specs = words.slice(1);
  const refs = new Set();
  const bare = !p.del && specs.length === 0 && !p.all && !p.tags;
  if (bare && remote && (configAll(g, `remote.${remote}.mirror`)[0] || '').toLowerCase() === 'true') {
    for (const r of listRefs(g, 'refs')) refs.add(r);
    return { refs: [...refs], remote };
  }
  if (bare) {
    specs = remote ? configAll(g, `remote.${remote}.push`) : [];
    if (specs.length === 0) {
      const mode = (configAll(g, 'push.default')[0] || 'simple').toLowerCase();
      if (mode === 'matching') {
        // The branches the remote has, asked of it (ls-remote), never its local tracking refs.
        const theirs = remote ? remoteHeads(g, remote) : null;
        for (const r of listRefs(g, 'refs/heads')) {
          if (!theirs || theirs.has(r.replace(/^refs\/heads\//, ''))) refs.add(r);
        }
      } else if (mode !== 'nothing') refs.add('HEAD');
    }
  }
  if (!p.del) {
    for (let i = 0; i < specs.length; i++) {
      let s = specs[i];
      // "tag <name>" is the refspec refs/tags/<name>.
      if (s === 'tag' && specs[i + 1] !== undefined) s = `refs/tags/${specs[++i]}`;
      if (s.includes(SUBST)) throw cannot('see a refspec (its value is an expansion)');
      const spec = s.replace(/^\+/, '');
      const src = spec.includes(':') ? spec.slice(0, spec.indexOf(':')) : spec;
      if (src === '') continue;
      if (src.includes('*')) for (const r of listRefs(g, src.startsWith('refs/') ? src : `refs/heads/${src}`)) refs.add(r);
      else refs.add(src);
    }
  }
  if (p.all) for (const r of listRefs(g, 'refs/heads')) refs.add(r);
  if (p.tags || p.followTags) for (const r of listRefs(g, 'refs/tags')) refs.add(r);
  return { refs: [...refs], remote };
}

// ---------- classes (section 2) ----------
const EMAIL = /(?<![\w.+-])[\w.+-]+@[\w-]+(?:\.[\w-]+)+/g;
// A domain that names no one (ADR 0036 item 1): the example domains and their subdomains, and the
// reserved top-level names.
const PLACEHOLDER_DOMAIN = /(?:^|\.)example\.(?:com|net|org)$|\.(?:invalid|example|test|localhost)$/;
const NOREPLY_USER = /^no-?reply$/;
// A domain that begins with two numeric labels (an IP literal, a version): no address.
const NUMERIC_START = /^\d+\.\d+(?:\.|$)/;
// The top-level label of an address's domain must be this (topLabel reads it).
const TOP_LABEL = /^(?:[a-z]{2,}|xn--[a-z0-9-]+)$/i;
// The top-level label of a domain: its last label, or the one before it when the last is all digits
// (an address followed by a dot and a number); cut at its first _ or -, unless it starts xn--, where
// only the trailing hyphens go. So an address followed by _, - or -- and a word stays an address.
function topLabel(domain) {
  const labels = domain.split('.');
  let label = labels[labels.length - 1];
  if (/^\d+$/.test(label) && labels.length > 2) label = labels[labels.length - 2];
  return /^xn--/i.test(label) ? label.split('_')[0].replace(/-+$/, '') : label.split(/[_-]/)[0];
}
// Names an operating system, an image or a CI service creates, naming no person (ADR 0036 item 4,
// its sibling section 3). Changed only by a record.
const GENERIC = new Set(['root', 'admin', 'administrator', 'user', 'username', 'guest', 'test', 'dev', 'developer', 'build',
  'ci', 'runner', 'runneradmin', 'agent', 'deploy', 'ubuntu', 'debian', 'vagrant', 'docker', 'node', 'ec2-user', 'codespace',
  'vscode', 'localhost', 'shared', 'you', 'me', 'pi', 'azureuser', 'opc', 'centos', 'fedora', 'alpine', 'cloud-user']);
// In a slug spelling the segment ends at the first hyphen, so a listed name is read from the
// segment's start up to a hyphen (the two listed names that hold one included).
const GENERIC_SLUG = new RegExp(`^(?:${[...GENERIC].map((n) => n.replace(/-/g, '\\-')).join('|')})-`, 'i');
const GITHUB_NOREPLY = /@users\.noreply\.github\.com$/;
const URL_USERS = new Set(['git', 'x-access-token', 'oauth2']);
const URL_SCHEME = /(?:https?|ssh|git):\/\/$/i;
const USERS = '[Uu][Ss][Ee][Rr][Ss]';
const HOME_DRIVE = new RegExp(String.raw`[A-Za-z]:[\\/]+${USERS}[\\/]+([A-Za-z0-9._-]+)`, 'g');
// Root spellings where a path starts; /<d>/Users/ is the Git Bash drive spelling.
const HOME_ROOT = new RegExp(String.raw`(?:^|(?<=[\s"'\x60(=:[+/\\,>]))\/(?:home|Users|(?:cygdrive\/|mnt\/)?[A-Za-z]\/Users)\/([A-Za-z0-9._-]+)`, 'g');
// A WSL distribution's home seen from Windows: \\wsl$\<distro>\home\<seg> (or wsl.localhost, either slash).
const HOME_WSL = new RegExp(String.raw`[\\/]{2}wsl(?:\$|\.localhost)[\\/]+[^\\/\s"'\x60]+[\\/]+home[\\/]+([A-Za-z0-9._-]+)`, 'gi');
// The project-folder slug Claude Code writes for a path (every separator a hyphen).
const HOME_SLUG = new RegExp(String.raw`(?:^|(?<=[\s"'\x60(=:/\\,>]))(?:[A-Za-z]--${USERS}|-home|-Users)-([A-Za-z0-9._]+)-`, 'g');
const PROFILE = /^(?:public|default user|default|all users|\.\.\.)(?![A-Za-z0-9._])/i;
const PROFILE_SLUG = /^(?:public|default-user|default|all-users|\.\.\.)-/i;
// The host class (ADR 0036 item 2) reads tokens: maximal runs of letters, digits, _ and -.
const TOKEN = /[A-Za-z0-9_-]+/g;
const MARKER_HINT = /desktop|laptop|win/i;
const GENERATED = { desktop: 7, laptop: 8, win: 11 };
const LOGIN_CHAR = /[A-Za-z0-9._-]/;
const TRAILER = /^Claude-Session:/i;
// The attribution trailer that passes: the key and one claude.ai link, nothing else on the line.
const SESSION_TRAILER = /^Claude-Session:[ 	]*https:\/\/claude\.ai\/[^\s"'`<>]+[ 	]*$/i;
// A line of a trailer block: "<token>: <value>", or a continuation that starts with white space.
const TRAILER_LINE = /^(?:[A-Za-z0-9][A-Za-z0-9-]*:[ 	]|[ 	]+\S)/;
// GitHub's committer on a web merge or edit: a service, not a person.
const GITHUB_WEB = { name: 'GitHub', email: 'noreply@github.com' };
const URL_RE = /\bhttps?:\/\/(?:[^\s/@"'`<>]*@)?([A-Za-z0-9.-]+)(?::\d+)?(\/[^\s"'`<>()[\]{}|\\^]*)?/gi;
// Full key shapes only, each bounded by non-key characters on both sides.
const KEY_EDGE_L = '(?<![A-Za-z0-9_-])';
const KEY_EDGE_R = '(?![A-Za-z0-9_-])';
const SECRETS = [
  /-----BEGIN [A-Z ]*PRIVATE KEY-----/g,
  new RegExp(`${KEY_EDGE_L}AKIA[A-Z0-9]{16}${KEY_EDGE_R}`, 'g'),
  new RegExp(`${KEY_EDGE_L}ghp_[A-Za-z0-9]{36}${KEY_EDGE_R}`, 'g'),
  new RegExp(`${KEY_EDGE_L}github_pat_[A-Za-z0-9_]{82}${KEY_EDGE_R}`, 'g'),
  new RegExp(`${KEY_EDGE_L}sk-ant-[A-Za-z0-9_-]{80,}${KEY_EDGE_R}`, 'g'),
];
const SECRET_FILE = (p) => { const b = p.split('/').pop(); return b === '.env' || /\.(pem|key)$/i.test(b); };
const USER_LIFTS = new Set(['word', 'host', 'home']);
const escapeRe = (s) => s.replace(/[\\^$.*+?()[\]{}|/]/g, '\\$&');
const clip = (s) => (s.length > MATCH_CAP ? `${s.slice(0, MATCH_CAP - 3)}...` : s);
// A secret is shown by its first eight characters only, so a refusal does not repeat the key.
const veil = (s) => (s.length > 8 ? `${s.slice(0, 8)}...` : s);
const liftKey = (s) => s.replace(/\.+$/, '').toLowerCase();

// A literal file: one per line, "#" comments, a leading byte-order mark dropped. [] when absent;
// throws "read <shown> (<code>)" when unreadable.
function literalFile(file, shownAs) {
  let text;
  try { text = fs.readFileSync(file, 'utf8'); } catch (e) {
    if (e.code === 'ENOENT') return [];
    throw cannot(`read ${shownAs} (${e.code || e.message})`);
  }
  return text.replace(/^\uFEFF/, '').split(/\r?\n/).map((l) => l.trim()).filter((t) => t !== '' && !t.startsWith('#'));
}
// The owner's literal files under <home>/.claude/.
function ownerList(name) {
  const home = process.env.HOME || process.env.USERPROFILE;
  if (!home) return [];
  return literalFile(path.join(home, '.claude', name), `~/.claude/${name}`);
}

// ---------- the identities file (ADR 0039, contract section 3) ----------
// ~/.claude/privacy-identities.txt pairs an author, committer or tagger with the places a push lands.
// Read in the push modes at balanced and broad only; absent is no lines, unreadable is a scan error.
const IDENTITIES_FILE = 'privacy-identities.txt';
const IDENTITIES_SHOWN = `~/.claude/${IDENTITIES_FILE}`;
const CONTROL = /[\x00-\x08\x0a-\x1f\x7f]/; // a control character other than a tab
// A place's text with its tail dropped: every trailing /, and nothing else (a .git is kept).
const dropTail = (t) => t.replace(/\/+$/, '');
// A segment that is ., .. or .git alone: the first two move the place, the third is the inside of the
// repository above it.
const badSegment = (p) => p.split('/').some((s) => s === '.' || s === '..' || s === '.git');
const HOST = /^[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?$/;

// The place a push to url lands, as text, or null when the URL is not read as one place (section 3,
// "The place a push lands"): the scheme form (https, http, ssh, git, in lower case), the short ssh
// form, a directory (on Windows a share, // or \\, alone: a single leading / or \ is unread), and on
// Windows a drive path. The URL is read as given, nothing trimmed; any :: (a remote helper's address)
// is unread. The host is lower-cased and a written port kept; the path keeps its case; only trailing
// / are dropped, so a .git stays.
function remoteKey(url) {
  if (typeof url !== 'string' || url === '') return null;
  const win = process.platform === 'win32';
  const firstColon = url.indexOf(':');
  const firstSlash = url.indexOf('/');
  let shape = null;
  if (/^(?:https?|ssh|git):\/\//.test(url)) shape = 'scheme';
  else if (!url.includes('://') && firstColon >= 0 && (firstSlash < 0 || firstColon < firstSlash) && !(win && /^[A-Za-z]:/.test(url))) shape = 'short';
  else if (win ? /^(?:\/\/|\\\\)/.test(url) : url.startsWith('/')) shape = 'dir';
  else if (win && /^[A-Za-z]:[/\\]/.test(url)) shape = 'drive';
  if (shape === null) return null;
  if (/[\s?#%]/.test(url) || CONTROL.test(url) || url.includes('::')) return null;
  if ((shape === 'scheme' || shape === 'short') && url.includes('\\')) return null;
  let text;
  if (shape === 'dir' || shape === 'drive') {
    let p = win ? url.replace(/\\/g, '/') : url;
    if (shape === 'drive') p = p[0].toLowerCase() + p.slice(1);
    if (badSegment(p)) return null;
    text = p;
  } else {
    let authority;
    let rest;
    if (shape === 'scheme') {
      const start = url.indexOf('://') + 3;
      const slash = url.indexOf('/', start);
      authority = slash < 0 ? url.slice(start) : url.slice(start, slash);
      rest = slash < 0 ? '' : url.slice(slash + 1);
    } else {
      authority = url.slice(0, firstColon);
      rest = url.slice(firstColon + 1);
    }
    const ats = authority.split('@').length - 1;
    if (ats > 1) return null;
    if (ats === 1) authority = authority.slice(authority.indexOf('@') + 1);
    let host = authority;
    let port = '';
    if (shape === 'scheme' && authority.includes(':')) {
      host = authority.slice(0, authority.indexOf(':'));
      port = authority.slice(authority.indexOf(':'));
      if (!/^:\d+$/.test(port)) return null;
    }
    host = host.toLowerCase();
    if (!HOST.test(host)) return null;
    if (badSegment(rest)) return null;
    text = `${host}${port}/${rest}`;
  }
  text = dropTail(text);
  return text === '' ? null : text;
}

// A line's prefix as read, or null when it is malformed: / for each \, no *, ://, ::, @, ?, # or %, no
// ., .. or .git segment, not empty once its trailing / are dropped (a .git is kept); the text before
// its first / lower-cased unless it starts with / (the whole prefix when it holds none).
function readPrefix(raw) {
  const p = raw.replace(/\\/g, '/');
  if (/[*@?#%]/.test(p) || p.includes('://') || p.includes('::') || badSegment(p)) return null;
  const t = dropTail(p);
  if (t === '') return null;
  if (t.startsWith('/')) return t;
  const slash = t.indexOf('/');
  return slash < 0 ? t.toLowerCase() : t.slice(0, slash).toLowerCase() + t.slice(slash);
}

// The file's text as lines: { lines: [{ n, prefix, name, email }], malformed: [<n>] }. A leading
// byte-order mark is dropped; lines end in LF or CRLF and are numbered from 1, skipped ones counted.
// An empty line, and one whose first character is #, are skipped. Every other line is
// <prefix> <Name> <email>, split at runs of spaces and tabs: the prefix first, the email last, the
// name everything between, trimmed. Each prefix as read (readPrefix), each email lower-cased.
function identityLines(text) {
  const lines = [];
  const malformed = [];
  String(text).replace(/^﻿/, '').split(/\r?\n/).forEach((raw, i) => {
    const n = i + 1;
    const l = raw.trim();
    if (l === '' || l.startsWith('#')) return;
    const m = /^([^ \t]+)[ \t]+([\s\S]*?)[ \t]+([^ \t]+)$/.exec(l);
    const email = m ? m[3] : '';
    const prefix = m ? readPrefix(m[1]) : null;
    if (CONTROL.test(raw) || !m || m[2].trim() === '' || email.split('@').length !== 2 || /[<>]/.test(email) || prefix === null) {
      malformed.push(n);
      return;
    }
    lines.push({ n, prefix, name: m[2].trim(), email: email.toLowerCase() });
  });
  return { lines, malformed };
}

// The owner's identities file, read: identityLines' answer; no lines when there is no home or the
// file is absent. Unreadable throws "read ~/.claude/privacy-identities.txt (<code>)".
function identitiesFile() {
  const home = process.env.HOME || process.env.USERPROFILE;
  if (!home) return { lines: [], malformed: [] };
  let text;
  try { text = fs.readFileSync(path.join(home, '.claude', IDENTITIES_FILE), 'utf8'); } catch (e) {
    if (e.code === 'ENOENT') return { lines: [], malformed: [] };
    throw cannot(`read ${IDENTITIES_SHOWN} (${e.code || e.message})`);
  }
  return identityLines(text);
}
// Line numbers for a message: the first ten, and a count of the rest.
const lineNumbers = (ns) => (ns.length > 10 ? `${ns.slice(0, 10).join(', ')} and ${ns.length - 10} more` : ns.join(', '));

// ---------- a hit's place and key, the fingerprints file, the verdict files (ADR 0039, contract section 5) ----------
// The place of a message line (a commit's, a tag's, --message's) and of a --text file outside the
// repository. A tracked file whose path is exactly one of these has no key.
const MESSAGE_PLACE = '<message>';
const TEXT_PLACE = '<text>';
const sentinel = (p) => p === MESSAGE_PLACE || p === TEXT_PLACE;
// The first 16 hex digits of the SHA-256 of the whole match, UTF-8 (before the scan clips it).
const matchHash = (s) => crypto.createHash('sha256').update(String(s), 'utf8').digest('hex').slice(0, 16);
const FINGERPRINTS_FILE = 'privacy-fingerprints.txt';
const FINGERPRINTS_SHOWN = `~/.claude/${FINGERPRINTS_FILE}`;
const FP_CLASSES = new Set(['host', 'home', 'word']);
// <repoId> <class> <path> <matchHash>, one blank between the four; the path is everything between.
// The id is 40 hex digits, or 64 in a SHA-256 repository (contract 5.6, amended 2026-12-13), and no other count.
const FP_LINE = /^([0-9a-fA-F]{40}|[0-9a-fA-F]{64}) (host|home|word) (.+) ([0-9a-fA-F]{16})$/;
// The fingerprints file's text as lines: { lines: [{ n, repoId, cls, path, hash }], malformed: [<n>] },
// read as the identities file is (a byte-order mark dropped, LF or CRLF, lines numbered from 1, a
// line trimmed, an empty line and a # line skipped). A line holding a control character other than a
// tab, or of any other form, is malformed. The id and the hash are lower-cased.
function fingerprintLines(text) {
  const lines = [];
  const malformed = [];
  String(text).replace(/^\uFEFF/, '').split(/\r?\n/).forEach((raw, i) => {
    const n = i + 1;
    const l = raw.trim();
    if (l === '' || l.startsWith('#')) return;
    const m = FP_LINE.exec(l);
    if (!m || CONTROL.test(raw)) { malformed.push(n); return; }
    lines.push({ n, repoId: m[1].toLowerCase(), cls: m[2], path: m[3], hash: m[4].toLowerCase() });
  });
  return { lines, malformed };
}
// The owner's fingerprints file: fingerprintLines' answer; no lines with no home or the file absent.
// Unreadable throws "read ~/.claude/privacy-fingerprints.txt (<code>)".
function fingerprintsFile() {
  const home = process.env.HOME || process.env.USERPROFILE;
  if (!home) return { lines: [], malformed: [] };
  let text;
  try { text = fs.readFileSync(path.join(home, '.claude', FINGERPRINTS_FILE), 'utf8'); } catch (e) {
    if (e.code === 'ENOENT') return { lines: [], malformed: [] };
    throw cannot(`read ${FINGERPRINTS_SHOWN} (${e.code || e.message})`);
  }
  return fingerprintLines(text);
}
const fpKey = (id, cls, p, hash) => `${id} ${cls} ${hash} ${p}`;

// The repository's id (contract section 5): of the root commits of HEAD, the one with the earliest
// committer date, and among equals the smallest sha; null in a shallow repository, with no commit,
// outside a repository, or when either git command fails. Found once per repository for the run,
// and only when something needs it.
const repoIds = new Map();
function repoIdOf(g) {
  if (!g) return null;
  if (!repoIds.has(g.key)) {
    let id = null;
    const s = gitRead(g, ['rev-parse', '--is-shallow-repository']);
    if (s.ok && s.out.trim() === 'false') {
      const r = gitRead(g, ['rev-list', '--max-parents=0', '--timestamp', 'HEAD', '--']);
      if (r.ok) {
        const roots = [];
        for (const l of r.out.split('\n')) {
          const m = /^(\d+) ([0-9a-f]{40}|[0-9a-f]{64})$/i.exec(l.trim());
          if (m) roots.push([Number(m[1]), m[2].toLowerCase()]);
        }
        roots.sort((a, b) => a[0] - b[0] || (a[1] < b[1] ? -1 : a[1] > b[1] ? 1 : 0));
        if (roots.length > 0) id = roots[0][1];
      }
    }
    repoIds.set(g.key, id);
  }
  return repoIds.get(g.key);
}

// A place's path, resolved once: a --text file's is found (git rev-parse --show-toplevel) only when
// something needs it. Sets pl.keyless with it.
function placePath(pl) {
  if (typeof pl.path === 'function') {
    const r = pl.path();
    pl.path = r.path;
    pl.keyless = r.keyless;
  }
  return pl.path === undefined ? null : pl.path;
}
// The --text file's place, as a function run at most once: its path from the top level of the
// repository the scan runs in, with /, when the file lies inside it; else <text>.
function textPlace(file, g) {
  let v;
  const real = (p) => { try { return fs.realpathSync.native(p); } catch (_) { return path.resolve(p); } };
  return () => {
    if (v === undefined) {
      v = { path: TEXT_PLACE, keyless: false };
      const top = g ? gitRead(g, ['rev-parse', '--show-toplevel']) : null;
      if (top && top.ok && top.out.trim() !== '') {
        const rel = path.relative(real(top.out.trim()), real(path.resolve(g.dir, file)));
        if (rel !== '' && rel !== '..' && !rel.startsWith(`..${path.sep}`) && !path.isAbsolute(rel)) {
          const p = rel.split(path.sep).join('/');
          v = { path: p, keyless: sentinel(p) };
        }
      }
    }
    return v;
  };
}
// The key's place part: the field when set, else the path; null for a hit with no key.
function keyPlace(pl) {
  if (!pl) return null;
  if (pl.field) return pl.field;
  const p = placePath(pl);
  return p === null || pl.keyless ? null : p;
}
// A fingerprint line lifts a host, home or word hit whose key equals it: a word line at broad only,
// never a word a never file holds (the caller's noLift), nothing without a repoId.
function fingerprinted(c, cls, pl, whole) {
  if (!FP_CLASSES.has(cls) || c.fp.size === 0 || !c.fpClasses.has(cls)) return false;
  if (cls === 'word' && c.level !== 'broad') return false;
  if (pl.field) return false;
  const p = keyPlace(pl);
  if (p === null) return false;
  const id = repoIdOf(c.g);
  if (!id) return false;
  return c.fp.has(fpKey(id, cls, p, matchHash(whole)));
}

// The verdict files: every .json file of ~/.claude/git-guard-verdicts/, by name, each read, parsed and
// its shape checked (contract 4.4 and 5.2): { files: [{ name, v }], bad: [<name>], error } where error
// is the directory's own read failure (a code) or null. A directory that is absent holds none.
const VERDICTS_DIR = 'git-guard-verdicts';
const VERDICTS_SHOWN = `~/.claude/${VERDICTS_DIR}/`;
const VERDICT_HIT_KEYS = ['class', 'path', 'line', 'field', 'person', 'match', 'matchHash', 'verdict', 'ownerRuling'];
const strOrNull = (x) => x === null || typeof x === 'string';
function verdictShape(o) {
  if (o === null || typeof o !== 'object' || Array.isArray(o)) return false;
  if (typeof o.repoId !== 'string' || !/^(?:[0-9a-f]{40}|[0-9a-f]{64})$/i.test(o.repoId) || !Array.isArray(o.hits)) return false;
  return o.hits.every((h) => h !== null && typeof h === 'object' && !Array.isArray(h) &&
    VERDICT_HIT_KEYS.every((k) => Object.prototype.hasOwnProperty.call(h, k)) &&
    typeof h.class === 'string' && strOrNull(h.path) && strOrNull(h.field) && strOrNull(h.matchHash));
}
function verdictFiles() {
  const home = process.env.HOME || process.env.USERPROFILE;
  const out = { files: [], bad: [], error: null };
  if (!home) return out;
  const dir = path.join(home, '.claude', VERDICTS_DIR);
  let names;
  try { names = fs.readdirSync(dir); } catch (e) {
    if (e.code !== 'ENOENT') out.error = e.code || e.message;
    return out;
  }
  for (const name of names.filter((n) => n.endsWith('.json')).sort()) {
    let v;
    try { v = JSON.parse(fs.readFileSync(path.join(dir, name), 'utf8')); } catch (_) { out.bad.push(name); continue; }
    if (verdictShape(v)) out.files.push({ name, v }); else out.bad.push(name);
  }
  return out;
}

// A line's prefix matches a URL's text when the text equals it, or, for a prefix that does not end in
// .git, starts with it and a /. A prefix that ends in .git names one repository: that text alone.
const prefixMatches = (prefix, u) => u === prefix || (!prefix.endsWith('.git') && u.startsWith(`${prefix}/`));
// Test 2(g): true when the push has at least one URL, every URL is read (pairing.urls is not null),
// and for every URL some line whose prefix matches it holds this name, exact after a trim, and this
// email, compared case-insensitively.
function pairedField(c, name, email) {
  const p = c.pairing;
  if (!p || !p.urls) return false;
  const n = name.trim();
  const e = email.trim().toLowerCase();
  return p.urls.every((u) => p.lines.some((l) => prefixMatches(l.prefix, u) && l.name === n && l.email === e));
}
// This clone's never file: privacy-never.txt in the git common dir of the repository g names, so a
// linked worktree reads its main checkout's file. [] with no g, and for text outside any repository
// or without git (git's message read in the C locale).
function cloneList(g, text) {
  if (!g) return [];
  const r = gitRead(g, ['rev-parse', '--path-format=absolute', '--git-common-dir'], { env: { LC_ALL: 'C', LANGUAGE: '' } });
  if (!r.ok) {
    if (text && /not a git repository|\bENOENT\b/i.test(r.err)) return [];
    throw cannot(`find the git common dir (${r.err})`);
  }
  const file = `${r.out.trim()}/privacy-never.txt`;
  return literalFile(file, file);
}

// Everything a scan needs from the policy and the machine: { allow, userAllow, identities, words,
// notices, said, idFile, pairing, paired }. allow (privacy.allow) lifts a hit of any class; userAllow
// (privacy-allow.txt) lifts word, host and home hits. Both hold lift keys (lower-cased, trailing dots
// dropped). words: [{ re, clone }], clone true for a literal only this clone's never file holds. g:
// the repository scanned (cloneList; text: g is the --text cwd). readIds: a push scan at balanced or
// broad, which opens the identities file with the other owner files (idFile: identityLines' answer,
// else null); pairing is set by scanPush once the push's URLs are known. level: the git.refusals the
// scan's privacy section comes with (undefined reads balanced), for the fingerprints file's word lines.
// fp: the fingerprints file's keys (fpKey), read in every mode and at every level; fpClasses the
// classes its lines name. g is kept for the repository's id, found only when a line is compared.
const CLONE_LINE = 'a privacy-never.txt line of this clone';
const malformedNotice = (shown, m, form) => `${shown}: line${m.length === 1 ? '' : 's'} ${lineNumbers(m)} ${m.length === 1 ? 'is' : 'are'} malformed and skipped (${form})`;
function scanSetup(privacy, g, text, readIds, level) {
  const notices = [];
  const allow = new Set((privacy.allow || []).map(liftKey));
  const userAllow = new Set(ownerList('privacy-allow.txt').map(liftKey));
  const idFile = readIds ? identitiesFile() : null;
  if (idFile && idFile.malformed.length > 0) {
    notices.push(malformedNotice(IDENTITIES_SHOWN, idFile.malformed, 'each line is <prefix> <Name> <email>; the prefix as the scan writes a place, the email bare'));
  }
  const fpFile = fingerprintsFile();
  if (fpFile.malformed.length > 0) {
    notices.push(malformedNotice(FINGERPRINTS_SHOWN, fpFile.malformed, 'each line is <repoId> <class> <path> <matchHash>, one blank between; the class host, home or word'));
  }
  const fp = new Set(fpFile.lines.map((l) => fpKey(l.repoId, l.cls, l.path, l.hash)));
  const fpClasses = new Set(fpFile.lines.map((l) => l.cls));
  const identities = (privacy.identities || []).map((i) => ({ name: i.name.trim(), email: i.email.trim().toLowerCase() }));
  if (identities.length === 0) notices.push('privacy.identities is empty: the identity class is off');
  // [source, literal, read from the machine]. A machine literal on the generic list is not scanned
  // for and is not recorded as seen, so a never-file line holding it still is (ADR 0036 item 4); a
  // never-file line on the list is not skipped for being short. A word a never file holds is
  // lifted by neither allow list (never: true), so the never-file line always wins.
  const literals = [];
  try { literals.push(['the OS user name', os.userInfo().username, true]); } catch (e) {
    notices.push(`the OS user name cannot be read (${e.message}); the word class runs without it`);
  }
  literals.push(['the host name', os.hostname(), true]);
  for (const t of ownerList('privacy-never.txt')) literals.push(['a privacy-never.txt line', t, false]);
  for (const t of cloneList(g, text)) literals.push([CLONE_LINE, t, false]);
  const seen = new Map(); // lower-cased literal -> its word, or null when skipped
  const words = [];
  for (const [from, lit, machine] of literals) {
    const low = (lit || '').toLowerCase();
    if (low === '') continue;
    if (machine && GENERIC.has(low)) {
      notices.push(`${from} is a generic name and is not scanned for; to scan for it, add it to ~/.claude/privacy-never.txt`);
      continue;
    }
    if (seen.has(low)) {
      if (!machine && seen.get(low)) seen.get(low).never = true;
      continue;
    }
    seen.set(low, null);
    if (lit.length < 3 && !(!machine && GENERIC.has(low))) { notices.push(`${from} is shorter than 3 characters and is skipped`); continue; }
    const w = { re: new RegExp(`(?<!\\w)${escapeRe(lit)}(?!\\w)`, 'giu'), clone: from === CLONE_LINE, never: !machine };
    seen.set(low, w);
    words.push(w);
  }
  return { allow, userAllow, identities, words, notices, said: new Set(), idFile, pairing: null, paired: 0,
    fp, fpClasses, level: level === undefined ? 'balanced' : level, g };
}

// An address the email class passes. own: an author, committer or tagger field, or an added line
// of the policy file that declares the identities, where an identity's own address passes; in any
// other content only a listed GitHub noreply address does.
function emailOk(addr, before, c, own) {
  const e = addr.toLowerCase();
  const at = e.indexOf('@');
  const listed = c.identities.some((i) => i.email === e);
  return (listed && (own || GITHUB_NOREPLY.test(e))) || e === 'noreply@anthropic.com' || e.endsWith('@noreply.anthropic.com') ||
    e === GITHUB_WEB.email || NOREPLY_USER.test(e.slice(0, at)) ||
    PLACEHOLDER_DOMAIN.test(e.slice(at + 1)) || URL_USERS.has(e.slice(0, at)) || URL_SCHEME.test(before);
}
function isTranscript(text) {
  const t = text.trim();
  if (!t.startsWith('{') || !t.endsWith('}')) return false;
  try {
    const o = JSON.parse(t);
    const own = (k) => Object.prototype.hasOwnProperty.call(o, k);
    return o !== null && typeof o === 'object' && !Array.isArray(o) && own('sessionId') && own('parentUuid');
  } catch (_) { return false; }
}

// Adds a hit unless a lift applies. key is what the lifts compare (the match; for home the user
// segment; for host the whole token, ADR 0036 item 3). The user allow list lifts word, host and home
// only; an entry it holds for another class's hit is ignored, with one notice per class. person: the
// author, committer or tagger as its commit holds it, kept for rule 20's fields sentence (never in
// the CLI's output). noLift: a word a never file holds, which no allow list or fingerprint lifts (ADR
// 0036 item 4). place: { path, line, field, keyless, ctx } (contract section 5, "A hit's place and
// key"), path a string, null, or a function a --text scan resolves once (placePath); ctx { text, list,
// i, src } for a line's context, list null for a message line, src the source's shared secret mark
// { secret } (a secret-named file, or a secret-shaped hit, marks it) or null. After both allow lists, a fingerprint line
// lifts a host, home or word hit whose key equals it (fingerprinted). The hit keeps its place and its
// whole match (whole) inside the module; the judge's form alone prints them.
function push(out, c, cls, where, commit, match, key, person, noLift, place) {
  const k = liftKey(key === undefined ? match : key);
  if (!noLift && c.allow.has(k)) return;
  if (!noLift && c.userAllow.has(k)) {
    if (USER_LIFTS.has(cls)) return;
    if (!c.said.has(cls)) {
      c.said.add(cls);
      c.notices.push(`privacy-allow.txt lifts only word, host and home hits; its entry is ignored for a ${cls} hit`);
    }
  }
  const pl = place || { path: null, line: null, field: null, keyless: false, ctx: null };
  if (!noLift && fingerprinted(c, cls, pl, match)) return;
  const hit = { class: cls, where, match: clip(match), commit };
  if (person !== undefined) hit.person = person;
  hit.place = pl;
  hit.whole = match;
  out.push(hit);
}

// The addresses in a line as [{ addr, before }] (ADR 0036 item 1, its sibling section 1). A \n, \r
// or \t escape in source text is not part of the user part after it (a string literal "\nname@host"
// holds the address name@host, and "\n@x.md" holds none). A leading run of +, - and . is not part of
// it either (a patch line's +; a diff marker before a decorator leaves no address). No address when
// the domain begins with two numeric labels (<login>@<ip>, <package>@<version>), or when its last
// label, cut at its first _ and without trailing hyphens, is not two or more letters or xn--.
function addresses(text) {
  const out = [];
  for (const m of text.matchAll(EMAIL)) {
    let addr = m[0];
    let at = m.index;
    if (at > 0 && text[at - 1] === '\\' && /^[nrt]/.test(addr)) { addr = addr.slice(1); at++; }
    const lead = /^[+.-]*/.exec(addr)[0].length;
    addr = addr.slice(lead);
    at += lead;
    if (addr.startsWith('@')) continue;
    const domain = addr.slice(addr.lastIndexOf('@') + 1);
    if (NUMERIC_START.test(domain)) continue;
    if (!TOP_LABEL.test(topLabel(domain))) continue;
    out.push({ addr, before: text.slice(0, at) });
  }
  return out;
}

// The host hits of a line as [{ token, index }] (ADR 0036 item 2, its sibling section 2), index the
// token's position in the line. A token holding a hyphen is read by its parts; a marker is a part
// equal to desktop, laptop or win in any case.
function hostTokens(text) {
  const out = [];
  if (!MARKER_HINT.test(text)) return out;
  for (const m of text.matchAll(TOKEN)) {
    const token = m[0];
    if (!token.includes('-')) continue;
    const parts = token.split('-');
    const low = parts.map((p) => p.toLowerCase());
    const marker = (k) => Object.prototype.hasOwnProperty.call(GENERATED, low[k]);
    const repeated = (p) => p.length > 0 && p.split('').every((ch) => ch === p[0]);
    // Placeholder: a two-part token whose part other than the marker is one character, repeated or not.
    if (parts.length === 2 && ((marker(0) && repeated(parts[1])) || (marker(1) && repeated(parts[0])))) continue;
    // (g) Generated, wherever it sits in the token: a marker part (the text after its last _) and the
    // part right after it (cut at its first _), letters and digits only, of the marker's length,
    // holding a digit or no lower-case letter; that part one character repeated is a placeholder.
    let generated = false;
    for (let k = 0; k + 1 < parts.length && !generated; k++) {
      const mk = low[k].split('_').pop();
      if (!Object.prototype.hasOwnProperty.call(GENERATED, mk)) continue;
      const rest = parts[k + 1].split('_')[0];
      generated = rest.length === GENERATED[mk] && /^[A-Za-z0-9]+$/.test(rest) && !repeated(rest) && (/\d/.test(rest) || !/[a-z]/.test(rest));
    }
    if (generated) { out.push({ token, index: m.index }); continue; }
    // (n) Named: exactly two parts, desktop and a part holding an upper-case letter.
    if (parts.length === 2 && ((low[0] === 'desktop' && /[A-Z]/.test(parts[1])) || (low[1] === 'desktop' && /[A-Z]/.test(parts[0])))) {
      out.push({ token, index: m.index });
      continue;
    }
    // (l) After a login: desktop as a part, the token directly after an @ with a login character before it.
    const a = m.index;
    if (low.includes('desktop') && a >= 2 && text[a - 1] === '@' && LOGIN_CHAR.test(text[a - 2])) out.push({ token, index: a });
  }
  return out;
}

// The hits in one line of text, appended to out. opts.transcript: run the transcript class.
// opts.policyLine: an added line of POLICY_PATH, where a listed identity's address passes.
// opts.trailer: a line of a commit message's trailer block, where SESSION_TRAILER is no session hit.
// opts.exempt: [start, end) of a downstream line's name token (downstreamToken), where a clone literal passes.
// opts.paired: a commit message line's set of that commit's own field addresses that pass (paired by
// test 2(g) or listed), lower-cased; an address in it adds no email hit, and it passes whole: a word,
// host or home match wholly inside its span (the address as the email class reads it) adds no hit,
// unless it is a word a never file holds (contract section 3, "The same address in the commit's
// message"). A match that crosses a span's edge is a hit. Only computePush's message call hands it.
// opts.path, opts.line, opts.keyless: the place of each hit (push); opts.list and opts.index: the
// lines the context is read from and this line's index in them (none for a message line); opts.fileName:
// the text is an added file's name, whose hits have no context. opts.source: the mark { secret } of the
// source the line belongs to (contract 5.1, "What a context never holds"), set here when a secret shape
// matches the line, before any lift; the judge's form reads it.
function lineHits(text, where, commit, c, out, opts) {
  const place = () => ({ path: opts.path === undefined ? null : opts.path, line: opts.line === undefined ? null : opts.line, field: null,
    keyless: opts.keyless === true, ctx: opts.fileName === true ? null : { text, list: opts.list || null, i: opts.index, src: opts.source || null } });
  const add = (cls, match, key, noLift) => push(out, c, cls, where, commit, match, key, undefined, noLift, place());
  const spans = [];
  for (const { addr, before } of addresses(text)) {
    if (opts.paired && opts.paired.has(addr.toLowerCase())) { spans.push([before.length, before.length + addr.length]); continue; }
    if (!emailOk(addr, before, c, opts.policyLine === true)) add('email', addr);
  }
  const inSpan = (at, len) => spans.some(([s, e]) => at >= s && at + len <= e);
  const ends = new Set();
  for (const re of [HOME_DRIVE, HOME_ROOT, HOME_WSL]) {
    for (const m of text.matchAll(re)) {
      const end = m.index + m[0].length;
      if (ends.has(end)) continue; // a drive spelling read again from its root part
      ends.add(end);
      if (PROFILE.test(text.slice(end - m[1].length)) || GENERIC.has(m[1].toLowerCase()) || inSpan(m.index, m[0].length)) continue;
      add('home', m[0], m[1]);
    }
  }
  for (const m of text.matchAll(HOME_SLUG)) {
    const seg = text.slice(m.index + m[0].length - m[1].length - 1);
    if (PROFILE_SLUG.test(seg) || GENERIC_SLUG.test(seg) || inSpan(m.index, m[0].length)) continue;
    add('home', m[0], m[1]);
  }
  for (const { token, index } of hostTokens(text)) if (!inSpan(index, token.length)) add('host', token);
  const ex = opts.exempt;
  for (const w of c.words) {
    for (const m of text.matchAll(w.re)) {
      if (w.clone && ex && m.index >= ex[0] && m.index + m[0].length <= ex[1]) continue;
      if (!w.never && inSpan(m.index, m[0].length)) continue;
      add('word', m[0], undefined, w.never);
    }
  }
  const sessionOk = opts.trailer === true && SESSION_TRAILER.test(text);
  if (TRAILER.test(text) && !sessionOk) add('session', text.trim());
  for (const m of sessionOk ? [] : text.matchAll(URL_RE)) {
    const host = m[1].toLowerCase().replace(/\.$/, '');
    const segs = (m[2] || '').split(/[?#]/)[0].split('/').filter(Boolean);
    if ((host === 'claude.ai' || host.endsWith('.claude.ai')) && segs.length > 0) add('session', m[0]);
  }
  if (opts.transcript && isTranscript(text)) add('transcript', text.trim());
  for (const re of SECRETS) {
    for (const m of text.matchAll(re)) {
      if (opts.source) opts.source.secret = true; // by shape, whether or not a lift takes the hit away
      add('secret', veil(m[0]), m[0]);
    }
  }
}

// An author, committer or tagger: the email class on the name and the email (an identity's own
// address passes here), and the identity class. field: author, committer or tagger (the hit's place);
// a committer's GitHub web-flow identity passes. Returns true when the field's address passes in its
// own commit's message (contract section 3, "The same address in the commit's message"): test 2(g)
// passed the field (paired, counted in c.paired), or, at every level and in every push mode, its
// trimmed name and lower-cased email are one privacy.identities entry's pair (listed, not counted).
function personHits(name, email, field, where, commit, c, out) {
  // Test 2(g) first: a field a line of the identities file pairs with this push adds no hit.
  if (pairedField(c, name, email)) { c.paired++; return true; }
  const person = `${name} <${email}>`;
  const place = () => ({ path: null, line: null, field, keyless: false, ctx: null });
  for (const t of [name, email]) {
    for (const { addr, before } of addresses(t)) if (!emailOk(addr, before, c, true)) push(out, c, 'email', where, commit, addr, undefined, person, false, place());
  }
  if (c.identities.length === 0) return false;
  const n = name.trim();
  const e = email.trim().toLowerCase();
  if (field === 'committer' && n === GITHUB_WEB.name && e === GITHUB_WEB.email) return false;
  if (c.identities.some((i) => i.name === n && i.email === e)) return true;
  push(out, c, 'identity', where, commit, person, undefined, person, false, place());
  return false;
}

// A path as git writes it in a diff header: C-quoted when it holds a quote, a backslash or a
// control character (core.quotePath=false leaves other bytes alone).
function unquotePath(p) {
  if (!p.startsWith('"')) return p;
  const esc = { n: '\n', t: '\t', '"': '"', '\\': '\\' };
  return p.slice(1, -1).replace(/\\(.)/g, (_, ch) => esc[ch] || ch);
}
// The path of a `diff --git a/P b/P` (no renames, so both sides are P) or `diff --cc P` line.
function diffPath(l) {
  if (!l.startsWith('diff --git ')) return unquotePath(l.replace(/^diff --(?:cc|combined) /, ''));
  const rest = l.slice('diff --git '.length);
  const q = /^"a\/((?:[^"\\]|\\.)*)" "b\/((?:[^"\\]|\\.)*)"$/.exec(rest);
  if (q) return unquotePath(`"${q[2]}"`);
  return rest.slice(rest.length - (rest.length - 5) / 2);
}

// The lines ADRs 0019 and 0028 promise to downstream projects, each naming a downstream project's repository in group 1
// (ADR 0031 section 4), anchored and in full; the decline's reason after the name stays scanned.
const DOWNSTREAM_LINES = [
  ['Carry-back: ', /^Carry-back: (\S+) carry-back\/\S+ at [0-9a-f]{40}$/],
  ['Carry-back declined: ', /^Carry-back declined: (\S+) carry-back\/\S+ at [0-9a-f]{40}: /],
  ['Base-idea: ', /^Base-idea: (\S+) docs\/ideas\/\S+$/],
];
// The name token of a downstream line as [start, end), or null.
function downstreamToken(l) {
  for (const [pre, re] of DOWNSTREAM_LINES) { const m = re.exec(l); if (m) return [pre.length, pre.length + m[1].length]; }
  return null;
}

// The indices of a message's trailer block: its last paragraph when that is not the first (the
// subject's) and every line of it is a trailer line. [] when there is none.
function trailerBlock(message) {
  let start = message.length;
  while (start > 0 && message[start - 1].trim() !== '') start--;
  if (start === message.length || start === 0) return [];
  let first = 0;
  while (first < message.length && message[first].trim() === '') first++;
  if (start <= first) return [];
  const block = message.slice(start);
  if (!block.every((l) => TRAILER_LINE.test(l)) || !/^\S/.test(block[0])) return [];
  return block.map((_, i) => start + i);
}

// The one `git log -p` over the range, as [{ sha, an, ae, cn, ce, message, lines, files }]. Each
// commit opens with a NUL-C line (no message can hold a NUL) and its message closes with a NUL-E
// line; the patch follows. Patch header lines are read only between a diff line and its first
// hunk, so content that begins "++ " is content. In a merge's combined diff a line counts when
// every parent column is "+": the lines the merge adds against every parent. n is the line number
// in the new file.
const OPEN = '\0C';
const CLOSE = '\0E';
function parseLog(out) {
  const commits = [];
  const ls = out.split('\n');
  let cur = null;
  let file = null;
  let header = false;
  let cols = 1;
  let n = 0;
  for (let k = 0; k < ls.length; k++) {
    const l = ls[k].replace(/\r$/, '');
    if (l === OPEN) {
      const [sha, an, ae, cn, ce] = ls.slice(k + 1, k + 6).map((x) => x.replace(/\r$/, ''));
      let e = k + 6;
      while (e < ls.length && ls[e].replace(/\r$/, '') !== CLOSE) e++;
      const message = ls.slice(k + 6, e).map((x) => x.replace(/\r$/, ''));
      while (message.length && message[message.length - 1] === '') message.pop();
      cur = { sha: sha.trim(), an, ae, cn, ce, message, lines: [], files: [] };
      commits.push(cur);
      file = null;
      header = false;
      k = e;
      continue;
    }
    if (cur === null) continue;
    if (/^diff --(git|cc|combined) /.test(l)) { file = diffPath(l); header = true; continue; }
    const h = /^(@@+) (?:-\S+ )+\+(\d+)(?:,\d+)? @@+/.exec(l);
    if (h) { header = false; cols = h[1].length - 1; n = Number(h[2]); continue; }
    if (file === null) continue;
    if (header) {
      if (l.startsWith('new file mode ')) cur.files.push(file);
      else if (l.startsWith('+++ ') && l !== '+++ /dev/null') file = unquotePath(l.slice(4).replace(/\t$/, '')).replace(/^b\//, ''); // a path with a space ends in a tab
      continue;
    }
    const pre = l.slice(0, cols);
    if (pre.length < cols || pre.includes('-') || pre.startsWith('\\')) continue;
    if (/^\++$/.test(pre)) cur.lines.push({ file, n, text: l.slice(cols) });
    n++;
  }
  return commits;
}

// A URL as a message may show it: no userinfo, up to the last @ before the host (a token or a
// password, which may itself hold an @, can sit there).
const shown = (u) => u.replace(/(\/\/)[^/\s]*@/g, '$1');

// The refs a remote has, asked of the remote itself, never read from a local remote-tracking ref (a
// remote replaced by an empty repository leaves its old tracking refs behind): [[sha, refname]]
// as `git ls-remote <where>` lists them, tag objects and their peeled commits alike. where: a
// remote name or a URL. Asked once per (repository, where) for the life of the process, so
// pushSources and the range share one answer. Throws when the remote cannot be asked; nothing
// may prompt for a credential (the guard has no terminal).
const asked = new Map();
const ASK_ENV = { GIT_TERMINAL_PROMPT: '0', GCM_INTERACTIVE: 'never' };
function lsRemote(g, where) {
  const key = JSON.stringify([g.key, where]);
  if (!asked.has(key)) {
    let v;
    if (where === '' || where.startsWith('-')) v = { error: `ask ${JSON.stringify(shown(where))} for its refs (not a repository)` };
    else {
      const r = gitRead(g, ['ls-remote', where], { env: ASK_ENV });
      if (!r.ok) v = { error: `ask ${shown(where)} for its refs (git ls-remote: ${shown(r.err)})` };
      else {
        v = { refs: [] };
        for (const l of r.out.split('\n')) {
          const m = /^([0-9a-f]{40}(?:[0-9a-f]{24})?)\t(\S+)/i.exec(l.replace(/\r$/, ''));
          if (m) v.refs.push([m[1].toLowerCase(), m[2]]);
        }
      }
    }
    asked.set(key, v);
  }
  const v = asked.get(key);
  if (v.error) throw cannot(v.error);
  return v.refs;
}

// A remote's tips: { all, counted }, sets of shas. all bounds the range; counted (HEAD, branches
// and tags, not peeled lines or a host's extra refs such as refs/pull/*) is what the "not here"
// notice counts, so a forge's pull-request refs do not make it noisy.
const COUNTED = /^(?:HEAD|refs\/heads\/.+|refs\/tags\/[^^]+)$/;
function tipsOf(list) {
  const all = new Set();
  const counted = new Set();
  for (const [sha, name] of list) {
    all.add(sha);
    if (COUNTED.test(name)) counted.add(sha);
  }
  return { all, counted };
}

// A named remote's push URLs (pushInsteadOf applied): where a push to it lands. Throws on none.
function pushUrls(g, remote) {
  const r = gitRead(g, ['remote', 'get-url', '--push', '--all', remote]);
  const urls = r.ok ? r.out.split('\n').map((l) => l.trim()).filter(Boolean) : [];
  if (urls.length === 0) throw cannot(`read the push URL of the remote ${remote} (${r.ok ? 'none set' : shown(r.err)})`);
  return urls;
}

// What a named remote holds where a push to it lands. With more than one push URL a push goes to
// each, so only the shas every one of them holds bound the range.
function remoteHolds(g, remote) {
  let all = null;
  const counted = new Set();
  for (const u of pushUrls(g, remote)) {
    const t = tipsOf(lsRemote(g, u));
    all = all === null ? t.all : new Set([...all].filter((s) => t.all.has(s)));
    for (const s of t.counted) counted.add(s);
  }
  return { all, counted };
}

// The branch names a named remote has at its push URLs (any of them: a push to each matches there).
function remoteHeads(g, remote) {
  const heads = new Set();
  for (const u of pushUrls(g, remote)) {
    for (const [, name] of lsRemote(g, u)) if (name.startsWith('refs/heads/')) heads.add(name.slice('refs/heads/'.length));
  }
  return heads;
}

// The shas among these that this repository has, with their types: Map sha -> type. One
// cat-file --batch-check for the lot.
function present(g, shas) {
  const out = new Map();
  if (shas.size === 0) return out;
  const r = gitRead(g, ['cat-file', '--batch-check=%(objectname) %(objecttype)'], { input: `${[...shas].join('\n')}\n` });
  if (!r.ok) throw cannot(`look up the remote's commits here (git cat-file: ${r.err})`);
  for (const l of r.out.split('\n')) {
    const [sha, type] = l.trim().split(' ');
    if (sha && type && type !== 'missing') out.set(sha.toLowerCase(), type);
  }
  return out;
}

// The range a push of refs to remote sends: { held, not }. held: every sha a remote confirmed
// holding (it also tells which annotated tags are published); not: the --not list for git's
// stdin, the commits among held that this repository has (a sha it does not have cannot bound
// the range; git would refuse it). pre: { shas, url, name } for a pre-push (git's remote shas, the
// URL it pushes to, the remote as git named it), else undefined. The range excludes only what a
// remote confirms it holds: for a pre-push, git's remote shas and what ls-remote of git's URL
// lists (a URL that cannot be asked leaves git's shas alone, with a notice); otherwise what
// ls-remote lists at the target's push URLs (a target that cannot be asked is an error); and what
// ls-remote lists at the hatchery remote, when one is configured and is not the target (one that
// cannot be asked adds nothing, with a notice). Every fallback only widens the range. A remote
// whose tips are missing here gets a notice: fetching it would bound the range. Throws ScanError.
function pushRange(g, refs, remote, pre, notices) {
  for (const r of [...refs, ...(pre ? [...pre.shas, pre.url] : [])]) if (r.includes(SUBST)) throw cannot('see a ref (its value is an expansion)');
  const held = new Set();
  const sources = [];
  const hold = (label, t) => { for (const s of t.all) held.add(s); sources.push([label, t]); };
  const widen = (what, e) => {
    if (!(e instanceof ScanError)) throw e;
    notices.push(`${what}: cannot ${e.message}`);
  };
  if (pre) {
    const own = pre.shas.map((s) => s.toLowerCase());
    const t = { all: new Set(own), counted: new Set(own) };
    try {
      const r = tipsOf(lsRemote(g, pre.url));
      for (const s of r.all) t.all.add(s);
      for (const s of r.counted) t.counted.add(s);
    } catch (e) { widen(`${shown(pre.name)} is bounded only by git's remote shas this time`, e); }
    hold(shown(pre.name), t);
  } else if (remote) hold(remote, remoteHolds(g, remote));
  else notices.push('no remote: the range is bounded only by the hatchery remote');
  if (remote !== BASE_REMOTE && remotes(g).includes(BASE_REMOTE)) {
    try { hold(BASE_REMOTE, tipsOf(lsRemote(g, BASE_REMOTE))); } catch (e) { widen(`the ${BASE_REMOTE} remote bounds nothing this time`, e); }
  }
  const have = present(g, held);
  for (const [label, t] of sources) {
    const n = [...t.counted].filter((s) => !have.has(s)).length;
    if (n > 0) notices.push(`${n} tips of ${label} are not here; fetch it to bound the range`);
  }
  // Negatives go on stdin: a remote with many refs would pass the command-line limit.
  const not = [...have].filter(([, type]) => type === 'commit').map(([sha]) => `^${sha}\n`).join('');
  return { held, not };
}

// The commits a push of refs to remote sends, oldest first, as the scan reads them (one range
// code): { shas, notices, error }. The --list form; pusher check 6 reads it.
function listPush(g, refs, remote, pre) {
  const notices = [];
  try {
    if (refs.length === 0) return { shas: [], notices, error: null };
    const { not } = pushRange(g, refs, remote, pre, notices);
    const r = gitRead(g, ['rev-list', '--reverse', '--stdin', ...refs, '--'], { input: not });
    if (!r.ok) throw cannot(`list the outgoing commits (git rev-list ${refs.join(' ')}: ${r.err})`);
    return { shas: r.out.split('\n').map((l) => l.trim()).filter(Boolean), notices, error: null };
  } catch (e) {
    if (!(e instanceof ScanError)) throw e;
    return { shas: [], notices: [], error: e.message };
  }
}

// Reads and scans what refs send to remote: { commits, hits }. pre: as pushRange. Throws ScanError.
function computePush(g, refs, remote, pre, c) {
  const hits = [];
  if (refs.length === 0) return { commits: 0, hits };
  const { held, not } = pushRange(g, refs, remote, pre, c.notices);
  const log = gitRead(g, ['-c', 'core.quotePath=false', 'log', '--reverse', '-p', '--cc', '-U0', '--root', '--no-color',
    '--no-show-signature', '--no-use-mailmap', '--no-ext-diff', '--no-textconv', '--no-renames', '--no-relative',
    '--src-prefix=a/', '--dst-prefix=b/', '--format=%x00C%n%H%n%an%n%ae%n%cn%n%ce%n%B%n%x00E', '--stdin', ...refs, '--'], { input: not });
  if (!log.ok) throw cannot(`read the outgoing commits (git log ${refs.join(' ')}: ${log.err})`);
  const commits = parseLog(log.out);
  // The mark of each path's added lines (contract 5.1): one source for the whole range, secret by name
  // (SECRET_FILE) or by a shape in any of its lines, whichever commit added them.
  const sources = new Map();
  const sourceOf = (p) => { if (!sources.has(p)) sources.set(p, { secret: SECRET_FILE(p) }); return sources.get(p); };
  for (const k of commits) {
    const s7 = k.sha.slice(0, 7);
    // The addresses of this commit's own fields that pass, paired or listed, for its message alone
    // (contract section 3): never kept in c, which outlives the commit.
    const own = new Set();
    if (personHits(k.an, k.ae, 'author', `${s7} author`, k.sha, c, hits)) own.add(k.ae.trim().toLowerCase());
    if (personHits(k.cn, k.ce, 'committer', `${s7} committer`, k.sha, c, hits)) own.add(k.ce.trim().toLowerCase());
    const trailers = new Set(trailerBlock(k.message));
    const msg = { secret: false }; // one commit's message is one source; it has no name
    k.message.forEach((l, i) => lineHits(l, `${s7} message`, k.sha, c, hits,
      { transcript: true, trailer: trailers.has(i), exempt: downstreamToken(l), paired: own.size > 0 ? own : undefined, path: MESSAGE_PLACE, line: i + 1, source: msg }));
    // Each file's added lines in file order, for the context of a hit (the nearest added lines).
    const byFile = new Map();
    for (const a of k.lines) { if (!byFile.has(a.file)) byFile.set(a.file, []); byFile.get(a.file).push(a); }
    const at = new Map();
    for (const list of byFile.values()) {
      list.sort((x, y) => x.n - y.n);
      const texts = list.map((x) => x.text);
      list.forEach((x, i) => at.set(x, { list: texts, index: i }));
    }
    for (const a of k.lines) {
      const cx = at.get(a);
      lineHits(a.text, `${s7} ${a.file}:${a.n}`, k.sha, c, hits,
        { transcript: true, policyLine: a.file === POLICY_PATH, path: a.file, line: a.n, keyless: sentinel(a.file), list: cx.list, index: cx.index, source: sourceOf(a.file) });
    }
    for (const p of k.files) {
      sourceOf(p);
      const where = `${s7} file ${p}`;
      lineHits(p, where, k.sha, c, hits, { transcript: false, path: p, line: null, keyless: sentinel(p), fileName: true });
      if (SECRET_FILE(p)) push(hits, c, 'secret', where, k.sha, p, undefined, undefined, false, { path: p, line: null, field: null, keyless: sentinel(p), ctx: null });
    }
  }
  // Annotated tags among the refs, by name or by the tag object's sha (pre-push sends shas); a tag
  // object a remote confirmed holding is already published.
  const tags = gitRead(g, ['for-each-ref',
    '--format=%(refname)%00%(objectname)%00%(objecttype)%00%(taggername)%00%(taggeremail)%00%(contents)%01', 'refs/tags']);
  if (!tags.ok) throw cannot(`read the tags (${tags.err})`);
  const sent = new Set(refs);
  for (const rec of tags.out.split('\x01')) {
    const [ref, obj, type, tagger, taggerEmail, body] = rec.replace(/^\n+/, '').split('\0');
    if (!ref || type !== 'tag' || held.has((obj || '').toLowerCase())) continue;
    const name = ref.replace(/^refs\/tags\//, '');
    if (![ref, name, `tags/${name}`, obj].some((x) => sent.has(x))) continue;
    personHits(tagger || '', (taggerEmail || '').replace(/^<|>$/g, ''), 'tagger', `tag ${name} tagger`, null, c, hits);
    const msg = { secret: false }; // one tag's message is one source
    (body || '').split('\n').forEach((l, i) => lineHits(l.replace(/\r$/, ''), `tag ${name} message`, null, c, hits,
      { transcript: true, path: MESSAGE_PLACE, line: i + 1, source: msg }));
  }
  return { commits: commits.length, hits };
}

// The URLs a push lands at, for test 2(g) (contract section 3, "The URLs of a push"): git's URL
// alone for a pre-push; else every line of `git remote get-url --push --all <remote>` in g, split
// at LF or CRLF, an empty line dropped and no line trimmed (git keeps a quoted blank, and remoteKey
// then reads the URL as unread); none for a push with no named remote, one that pairs nothing (a
// send-pack, a line that is not plain), or a remote whose command fails or prints nothing.
function pairingUrls(g, remote, pre, pairsNothing) {
  if (pre) return [pre.url];
  if (!remote || pairsNothing) return [];
  const r = gitRead(g, ['remote', 'get-url', '--push', '--all', remote]);
  return r.ok ? r.out.split(/\r?\n/).filter((l) => l !== '') : [];
}

// The scan of what a push of refs to remote sends, cached per (repository, refs, remote, pre,
// level, pairs-nothing) for the life of the process: { commits, hits, notices, error, pairing, paired }.
// error is a reason (it reads after "cannot ") or null; on an error commits is 0 and hits is empty.
// pre: { shas, url } from git's pre-push input; without it the remote is asked (computePush).
// level: the git.refusals the scan's privacy section comes with (undefined reads balanced); at
// balanced and broad the identities file is read and test 2(g) runs, at strict neither.
// pairsNothing: rule 20's mark (the CLI never sets it) for a git send-pack and for a push whose line
// is not plain (contract section 3, "A plain line"): the push has no URL, so no line pairs a field.
// pairing: null at strict, else { urls, malformed }: urls the push's URLs as text (remoteKey) when it
// has at least one and every one is read, else null; malformed the file's malformed line numbers.
// paired: the fields a line passed, each field of each commit or tag once.
const cache = new Map();
function scanPush(g, refs, remote, privacy, pre, level, pairsNothing) {
  const lv = level === undefined ? 'balanced' : level;
  const readIds = lv !== 'strict';
  const key = JSON.stringify([g.key, refs, remote, pre || null, lv, Boolean(pairsNothing)]);
  if (!cache.has(key)) {
    let r;
    try {
      const c = scanSetup(privacy, g, false, readIds, lv);
      if (readIds) {
        const texts = pairingUrls(g, remote, pre, pairsNothing).map(remoteKey);
        c.pairing = { urls: texts.length > 0 && texts.every((t) => t !== null) ? texts : null, lines: c.idFile.lines };
      }
      r = Object.assign(computePush(g, refs, remote, pre, c), { notices: c.notices, error: null });
      if (readIds) {
        // A field still a hit, and a line that is not malformed: say why no line paired it.
        if (c.idFile.lines.length > 0 && r.hits.some((h) => h.person !== undefined)) {
          c.notices.push(c.pairing.urls
            ? `no line of ${IDENTITIES_SHOWN} pairs an author, committer or tagger hit with every place this push lands (${c.pairing.urls.join(', ')})`
            : `no line of ${IDENTITIES_SHOWN} can pair an author, committer or tagger hit: this push has no place the scan reads ` +
              '(a URL or path on the line, send-pack, --no-remote, or a push URL that is not read as one place)');
        }
        r.pairing = { urls: c.pairing.urls, malformed: c.idFile.malformed.slice() };
      } else r.pairing = null;
      r.paired = c.paired;
    } catch (e) {
      if (!(e instanceof ScanError)) throw e;
      r = { commits: 0, hits: [], notices: [], error: e.message, pairing: readIds ? { urls: null, malformed: [] } : null, paired: 0 };
    }
    cache.set(key, r);
  }
  return cache.get(key);
}

// The --text scan: each line of text as an added line under <file>:<n>. { lines, hits, notices, error }.
// g: the repository whose never file applies (the CLI's cwd); none without it. level: as scanPush's,
// for the fingerprints file's word lines (the CLI hands its policy's git.refusals). A hit's place is
// the file's path from the top level of g when the file lies inside it, else <text> (textPlace).
function scanText(text, file, privacy, g, level) {
  let c;
  try { c = scanSetup(privacy, g, true, false, level); } catch (e) {
    if (!(e instanceof ScanError)) throw e;
    return { lines: 0, hits: [], notices: [], error: e.message };
  }
  const all = textLines(text);
  const hits = [];
  const where = textPlace(file, g);
  const source = { secret: SECRET_FILE(path.basename(file)) }; // the file's own name, wherever it lies
  all.forEach((l, i) => lineHits(l, `${file}:${i + 1}`, null, c, hits, { transcript: true, path: where, line: i + 1, list: all, index: i, source }));
  return { lines: all.length, hits, notices: c.notices, error: null };
}
// A file's lines as --text reads them: a byte-order mark and a final empty line dropped, \r stripped.
function textLines(text) {
  const all = text.replace(/^\uFEFF/, '').split('\n');
  if (all.length && all[all.length - 1] === '') all.pop();
  return all.map((l) => l.replace(/\r$/, ''));
}

// The --message scan (ADR 0036 item 5): the file as one commit message, each line scanned as --text
// scans it, except that a line of the trailer block (looked for with trailing empty lines not
// counted, as parseLog drops them) is given trailer, and a downstream line's name token is exempt.
// Same result shape as scanText; level as scanText's. A hit's place is <message>, as in a push.
function scanMessage(text, file, privacy, g, level) {
  let c;
  try { c = scanSetup(privacy, g, true, false, level); } catch (e) {
    if (!(e instanceof ScanError)) throw e;
    return { lines: 0, hits: [], notices: [], error: e.message };
  }
  const all = textLines(text);
  const body = all.slice();
  while (body.length && body[body.length - 1].trim() === '') body.pop();
  const trailers = new Set(trailerBlock(body));
  const hits = [];
  const source = { secret: false }; // the file's name is not read
  all.forEach((l, i) => lineHits(l, `${file}:${i + 1}`, null, c, hits,
    { transcript: true, trailer: trailers.has(i), exempt: downstreamToken(l), path: MESSAGE_PLACE, line: i + 1, source }));
  return { lines: all.length, hits, notices: c.notices, error: null };
}

module.exports = { scanPush, scanText, scanMessage, listPush, pushSources, pushRemote, gitRead, context, shown, ScanError, remoteKey, identityLines, fingerprintLines };

// ---------- CLI ----------
const USAGE = 'usage: node .claude/hooks/privacy-scan.js [--remote <name> | --no-remote] [--json [--context <n>] | --list] [<ref> ...] | ' +
  '--pre-push <remote-name> <remote-url> | --text <file> [--json [--context <n>]] | --message <file> [--json [--context <n>]] ' +
  '(--message for a commit message file; a tracked file, or text for gh, takes --text)';

// --context <n>: a whole number from 0 to 10, with --json, and not with --list or --pre-push.
function parseArgs(argv) {
  const o = { json: false, list: false, remote: undefined, noRemote: false, prePush: null, text: null, message: null, refs: [], context: null };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === '--json') o.json = true;
    else if (a === '--list') o.list = true;
    else if (a === '--no-remote') o.noRemote = true;
    else if (a === '--remote' && argv[i + 1] !== undefined) o.remote = argv[++i];
    else if (a === '--pre-push' && argv[i + 1] !== undefined && argv[i + 2] !== undefined) o.prePush = [argv[++i], argv[++i]];
    else if (a === '--text' && argv[i + 1] !== undefined) o.text = argv[++i];
    else if (a === '--message' && argv[i + 1] !== undefined) o.message = argv[++i];
    else if (a === '--context' && argv[i + 1] !== undefined) {
      const v = argv[++i];
      if (!/^\d{1,2}$/.test(v) || Number(v) > 10) return null;
      o.context = Number(v);
    } else if (a.startsWith('-')) return null;
    else o.refs.push(a);
  }
  const modes = [o.prePush !== null, o.text !== null, o.message !== null, o.remote !== undefined || o.noRemote || o.refs.length > 0];
  if (modes.filter(Boolean).length > 1 || (o.remote !== undefined && o.noRemote) || (o.prePush && o.json)) return null;
  if (o.list && (o.prePush || o.text !== null || o.message !== null || o.json)) return null;
  if (o.context !== null && (!o.json || o.list || o.prePush)) return null;
  return o;
}

// The scan's line in the deny log (ADR 0036 item 7). The file as git-guard's denyLogFile resolves
// it, kept here so the guard's own log never depends on this module loading.
// On Windows a HOOK_DENY_LOG of nul or /dev/null, in any case, is the null device, as the guard maps
// it: Node opens a relative nul as a file of that name in the working directory.
function denyLogFile() {
  const named = process.env.HOOK_DENY_LOG;
  if (named) return process.platform === 'win32' && /^(nul|\/dev\/null)$/i.test(named) ? os.devNull : named;
  const home = process.env.HOME || process.env.USERPROFILE;
  return home ? path.join(home, '.claude', 'git-guard-denials.jsonl') : null;
}
// Appends one line for a run that ended in hits or an error: no match, where, path, remote or reason.
// A failed write is dropped: it changes no output and no exit code.
function logRun(mode, r) {
  try {
    const file = denyLogFile();
    if (!file) return;
    const entry = { t: new Date().toISOString(), hook: 'privacy-scan', mode, test: r.error ? 'error' : 'hits' };
    if (!r.error) {
      entry.classes = {};
      for (const h of r.hits) entry.classes[h.class] = (entry.classes[h.class] || 0) + 1;
    }
    if (file !== os.devNull) fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.appendFileSync(file, `${JSON.stringify(entry)}\n`);
  } catch (_) { /* dropped */ }
}

// ---------- the judge's form (--json --context <n>; ADR 0039, contract section 5.1) ----------
const CONTEXT_CLASSES = new Set(['email', 'host', 'home', 'word']);
const CONTEXT_CAP = 240;
// Every secret shape in a text shown by its first eight characters, as a secret hit's match is.
const veilAll = (t) => SECRETS.reduce((s, re) => s.replace(re, (m) => veil(m)), t);
// The hit's own line: the 240 characters that hold the match's first occurrence, the match centred
// where the line allows.
function ownWindow(t, m) {
  if (t.length <= CONTEXT_CAP) return t;
  const at = m ? t.indexOf(m) : -1;
  if (at < 0) return t.slice(0, CONTEXT_CAP);
  const len = Math.min(m.length, CONTEXT_CAP);
  const start = Math.max(0, Math.min(at - Math.floor((CONTEXT_CAP - len) / 2), t.length - CONTEXT_CAP));
  return t.slice(start, start + CONTEXT_CAP);
}
// "secret" when the hit would have a context and stands in a secret source (contract 5.1, "What a
// context never holds"): its source's mark, set while the whole range was read; else null.
function withheldOf(h) {
  const x = h.place && h.place.ctx;
  return CONTEXT_CLASSES.has(h.class) && x && x.src && x.src.secret ? 'secret' : null;
}
// A hit's context: for an email, host, home or word hit in a line, { line, before, after }, before
// and after being up to n lines of its list on each side (none for a message line); else null, and
// null for a withheld hit, of which no line is printed. The eight-character cut of a shape is a
// second guard: a source that holds a shape is withheld whole.
function contextOf(h, n) {
  const x = h.place && h.place.ctx;
  if (!CONTEXT_CLASSES.has(h.class) || !x || withheldOf(h) !== null) return null;
  const cut = (t) => veilAll(t).slice(0, CONTEXT_CAP);
  const list = x.list || null;
  return {
    line: ownWindow(veilAll(x.text), h.whole),
    before: list ? list.slice(Math.max(0, x.i - n), x.i).map(cut) : [],
    after: list ? list.slice(x.i + 1, x.i + 1 + n).map(cut) : [],
  };
}
// The judge's form of a result's hits: each hit with its place, person, matchHash, judged, withheld
// and context. id: the repository's id (or null); v: verdictFiles()' answer.
function judgeHits(hits, n, id, v) {
  return hits.map((h) => {
    const pl = h.place || { path: null, line: null, field: null };
    const field = pl.field || null;
    const p = field ? null : placePath(pl);
    const hash = h.class === 'secret' ? null : matchHash(h.whole);
    let judged = null;
    const kp = keyPlace(pl);
    if (id && hash !== null && kp !== null) {
      for (const f of v.files) {
        if (f.v.repoId.toLowerCase() !== id) continue;
        if (f.v.hits.some((x) => x.class === h.class && (field ? x.field === field : (x.field === null && x.path === p)) &&
          typeof x.matchHash === 'string' && x.matchHash.toLowerCase() === hash)) { judged = f.name; break; }
      }
    }
    return {
      class: h.class, where: h.where, match: h.match, commit: h.commit || null,
      path: p, line: field ? null : (pl.line === undefined ? null : pl.line), field,
      person: h.person !== undefined ? h.person : null,
      matchHash: hash, judged, withheld: withheldOf(h), context: contextOf(h, n),
    };
  });
}
// The judge's form for a result: { hits, repoId, notices } (the notices for the verdict files that
// could not be read). g: the repository the CLI runs in.
function judgeForm(r, n, g) {
  if (r.error) return { hits: [], repoId: null, notices: [] };
  const id = repoIdOf(g);
  const v = verdictFiles();
  const notices = [];
  if (v.error) notices.push(`${VERDICTS_SHOWN} cannot be read (${v.error}); no hit is marked judged`);
  for (const b of v.bad) notices.push(`${VERDICTS_SHOWN}${b} cannot be read as a verdict file; it marks no hit judged`);
  return { hits: judgeHits(r.hits, n, id, v), repoId: id, notices };
}

// Prints a result and returns the exit code. r: { count, unit, hits, notices, error }. mode: the
// run's mode for the deny log (push, pre-push, text, message), written after the output on exit 1
// or 2; undefined for arguments that could not be read. form: the judge's form (judgeForm), printed
// in place of --json's hits, with repoId; undefined without --context.
function emit(r, json, mode, form) {
  for (const n of r.notices) process.stderr.write(`privacy-scan: ${n}\n`);
  if (form) for (const n of form.notices) process.stderr.write(`privacy-scan: ${n}\n`);
  const code = r.error ? 2 : r.hits.length ? 1 : 0;
  if (json && form) {
    process.stdout.write(`${JSON.stringify({ commits: r.error ? 0 : r.count, hits: form.hits, error: r.error || null, repoId: form.repoId })}\n`);
  } else if (json) {
    const hits = r.hits.map((h) => ({ class: h.class, where: h.where, match: h.match, commit: h.commit || null }));
    process.stdout.write(`${JSON.stringify({ commits: r.error ? 0 : r.count, hits: r.error ? [] : hits, error: r.error || null })}\n`);
  } else if (!r.error) {
    const lines = r.hits.map((h) => `HIT ${h.class} ${h.where}: ${h.match}\n`).join('');
    const last = r.hits.length ? `privacy-scan: ${r.hits.length} hits in ${r.count} ${r.unit}` : `privacy-scan: clean, ${r.count} ${r.unit}`;
    process.stdout.write(`${lines}${last}\n`);
  }
  if (r.error) process.stderr.write(`privacy-scan: cannot ${r.error}\n`);
  if (mode !== undefined && code !== 0) logRun(mode, r);
  return code;
}

function main() {
  const o = parseArgs(process.argv.slice(2));
  if (!o) return emit({ notices: [], hits: [], error: `read the arguments (${USAGE})` }, process.argv.includes('--json'));
  if (o.list) {
    // The outgoing commits, one sha per line, oldest first; the range needs no policy.
    const g = context(process.cwd());
    let r;
    try {
      const remote = o.noRemote ? null : pushRemote(g, o.remote !== undefined ? [o.remote] : []);
      r = listPush(g, o.refs.length ? o.refs : ['HEAD'], remote);
    } catch (e) {
      if (!(e instanceof ScanError)) throw e;
      r = { shas: [], notices: [], error: e.message };
    }
    for (const n of r.notices) process.stderr.write(`privacy-scan: ${n}\n`);
    if (r.error) { process.stderr.write(`privacy-scan: cannot ${r.error}\n`); return 2; }
    process.stdout.write(r.shas.map((s) => `${s}\n`).join(''));
    return 0;
  }
  const mode = o.prePush ? 'pre-push' : o.text !== null ? 'text' : o.message !== null ? 'message' : 'push';
  const loaded = require('./policy').load();
  // An exit 2 under --context still prints the judge's form's keys: no hits and repoId null.
  const failed = o.context !== null ? { hits: [], repoId: null, notices: [] } : undefined;
  if (loaded.error) return emit({ notices: [], hits: [], error: `load the policy (${loaded.error})` }, o.json, mode, failed);
  const privacy = loaded.policy.privacy;
  const level = loaded.policy.git.refusals;
  const file = o.text !== null ? o.text : o.message;
  if (file !== null) {
    let text;
    try { text = fs.readFileSync(file, 'utf8'); } catch (e) {
      return emit({ notices: [], hits: [], error: `read ${file} (${e.code || e.message})` }, o.json, mode, failed);
    }
    const tg = context(process.cwd());
    const r = (o.text !== null ? scanText : scanMessage)(text, file, privacy, tg, level);
    return emit({ count: r.lines, unit: 'lines', hits: r.hits, notices: r.notices, error: r.error }, o.json, mode,
      o.context !== null ? judgeForm(r, o.context, tg) : undefined);
  }
  const g = context(process.cwd());
  let refs;
  let remote;
  let pre;
  try {
    if (o.prePush) {
      // git's lines: <local ref> <local sha> <remote ref> <remote sha>. The local sha is what goes
      // out (a deletion's is all zeros and sends nothing); a remote sha is what the remote holds
      // at that ref, and so is everything ls-remote lists at the URL git pushes to.
      refs = [];
      pre = { shas: [], url: o.prePush[1], name: o.prePush[0] };
      for (const l of fs.readFileSync(0, 'utf8').split('\n')) {
        const w = l.trim().split(/\s+/);
        if (w.length < 4) continue;
        if (!/^[0-9a-f]{7,}$/i.test(w[1]) || !/^[0-9a-f]{7,}$/i.test(w[3])) throw cannot(`read the pre-push line ${JSON.stringify(l.trim().slice(0, 100))}`);
        if (ZEROS.test(w[1])) continue;
        if (!refs.includes(w[1])) refs.push(w[1]);
        if (!ZEROS.test(w[3]) && !pre.shas.includes(w[3])) pre.shas.push(w[3]);
      }
      remote = pushRemote(g, [o.prePush[0]]);
    } else {
      refs = o.refs.length ? o.refs : ['HEAD'];
      remote = o.noRemote ? null : pushRemote(g, o.remote !== undefined ? [o.remote] : []);
    }
  } catch (e) {
    if (!(e instanceof ScanError)) throw e;
    return emit({ notices: [], hits: [], error: e.message }, o.json, mode, failed);
  }
  const r = scanPush(g, refs, remote, privacy, pre, level);
  return emit({ count: r.commits, unit: 'commits', hits: r.hits, notices: r.notices, error: r.error }, o.json, mode,
    o.context !== null ? judgeForm(r, o.context, g) : undefined);
}

if (require.main === module) {
  // A crash is "cannot compute" (exit 2), never "hits" (exit 1) and never a pass.
  const crash = (e) => {
    process.stderr.write(`privacy-scan: cannot run (${e && e.message ? e.message : String(e)})\n`);
    process.exit(2);
  };
  process.on('uncaughtException', crash);
  try { process.exitCode = main(); } catch (e) { crash(e); }
}
