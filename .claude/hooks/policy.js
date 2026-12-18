#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// Loads .claude/hooks/policy.json, the one file that holds a project's choices for the hooks
// (who commits, integrates and pushes, which branches may be deleted, usage thresholds, docs cap exemptions,
// formatters, update excludes, the privacy scan's lifts and identities, the guard's refusal level), and
// the helpers the usage gate and the status line share (thresholds, grants, the account label). The
// scripts hold mechanism only, so update-from-hatchery can patch them without touching a project's
// policy. Schema and fail modes: docs/hatchery/decisions/0006-hook-policy-file.md.
//
// load() returns { policy, error, source }:
//   - file absent: policy = DEFAULTS (Hatchery's own behaviour), error = null.
//   - file present and valid: each key given replaces the default for that key.
//   - file unreadable, not JSON, an unknown key, or a value of the wrong type: policy = DEFAULTS,
//     error = a one-line description. Each hook decides what an error means (git-guard denies
//     every git command; the usage gate falls back to DEFAULTS and says so on stderr; post-edit
//     and the status line fall back to DEFAULTS silently; ADR 0006, Fail modes).
// Keys starting with "$" (for example "$comment") are ignored at any level.
// loadSection(file, key) checks one section the same way, without the defaults and the file's other
// keys unread but git.refusals (git-guard rule 20 reads another repository's privacy section and
// level with it).
//
// Debug: node .claude/hooks/policy.js [file]  prints the effective policy, or the error and exit 1.
// CLAUDE.md check: node .claude/hooks/policy.js --claude-check  checks CLAUDE.md in the current
// directory and the files it loads (ADR 0016; docs/hatchery/decisions/0016-update-procedure.md,
// Checks, superseded in part by ADR 0030): structure, each a FAIL: every .claude/agreement/<s>.md imported or replaced once, every
// .claude/project/<s>.md replacing a section, and every @ import from CLAUDE.md and the handoff
// files resolving (a directory target included); sizes, each a WARN that changes no exit code (ADR
// 0030): CLAUDE.md over CLAUDE_MD_CAP lines or loading over CLAUDE_LOADED_CAP (the handoff
// chain excepted), the handoff files over HANDOFF_TOTAL_CAP lines together (not for a map with the
// generated block's marker line), and docs/HANDOFF.md loading over HANDOFF_BYTES with what it
// imports; for a map with the marker, the stale and malformed lines of handoff-map.js --check, as
// WARN (ADR 0030, item 4; check() in handoff-map.js, a guarded require). Exit 1 on any
// FAIL, a malformed policy included; imports outside the root are listed in one "info: <n> imports
// outside the repository, not counted: ..." line, never failed. The WARN lines print after the FAIL
// lines and before the last stdout line, which is always "claude-check: <n> files, <m> FAIL" (m
// counts FAIL lines only). post-edit.js prints the same lines; the parser is imports.js.
// Size check: node .claude/hooks/policy.js --cap-check <listfile>  reads a newline list of
// repo-relative docs paths (relative to the current directory) and prints one WARN per guideline
// a file is over (ADR 0030: sizes guide, they never refuse): "WARN <path>: <n> lines;
// guideline 40. ..." for a handoff file (the map's lines counted up to its marker line), "WARN
// <path>: <n> bytes; guideline 6000. ..." for a docs/handoff/*.md over HANDOFF_BYTES (with the split
// point named over twice it), "WARN <path>: <n> lines, over 300 without [length:
// <reason>]. ..." for any other doc over the threshold that lacks the marker (hasLengthMarker; ADR
// 0023), a marked one printing nothing. A FAIL is kept for what stops the check itself: a malformed
// policy or an unreadable list or file (a listed file absent from the working tree is skipped).
// Exit 1 only on a FAIL, 2 on a usage error, else 0. The last stdout line is always "cap-check: <N>
// files, <W> over guideline, <F> FAIL" (N files checked against a guideline, W WARN lines, F FAIL
// lines), on every exit: a run without it is a failed run (an older policy.js that does not know
// the flag, a crash). Pusher check 7 runs it; post-edit.js uses docCap.
// Schema: node .claude/hooks/policy.js --schema  prints one JSON object, keys sorted, "<dotted key>":
// { "type": <name in TYPES>, "default": <base value> } per leaf of SCHEMA. policy.schema.json beside
// this file records it ({ "$comment", "keys" }) and is regenerated in any commit that changes the
// schema; harness group PS fails a recorded key removed, retyped or with its default changed
// (ADR 0013, ADR 0025 item 12; docs/hatchery/decisions/0025-lead-contract.md section 2).
// Test seam: HOOK_POLICY_FILE names another file (test-hooks.js sets it; unset in normal use).
'use strict';
const fs = require('fs');
const os = require('os');
const path = require('path');

const DEFAULTS = {
  git: {
    commit: { subagents: ['runner'], protectedBranches: [] },
    // Rule 4's limits for pull, merge and rebase, which integrate a branch rather than write a new
    // commit; each key null takes git.commit's value, so a project that sets nothing here judges
    // them as commits, the base's behaviour. integrateLimits() below resolves them.
    integrate: { subagents: null, protectedBranches: null },
    push: { subagents: ['pusher'], branches: ['*'], mainSession: true, forceWithLease: [] },
    branchDelete: { branches: [], requireMergedPr: false },
    hooksPath: null,
    // How the guard weighs a refusal (ADR 0039; 0039-outcomes-contract.md section 10): "broad",
    // "balanced" or "strict", written once at setup by decant, adopt-hatchery or update-from-hatchery.
    refusals: 'balanced',
  },
  usage: {
    hold: 50,
    // null: no deny line, only HOLD, which the override file can lift up to and past a saturated
    // meter. A project that forbids overage sets a percent here as a ceiling no override lifts.
    deny: null,
    // Per-meter overrides; null inherits hold/deny, so a meter has no deny line when both are null. A project whose session meter strands
    // in-flight agents sooner than the weekly one runs down sets them apart (policy.examples/per-meter.json).
    // finish and finishAgents (ADR 0025) are read by nothing since ADR 0027: no caller passes HOLD by
    // them. Still validated: null is the meter's own hold, a value below that hold is malformed, there
    // is no shared usage.finish, and finishAgents may be empty, never "any". Leave finish null.
    fiveHour: { hold: null, deny: null, finish: null },
    sevenDay: { hold: null, deny: null, finish: null },
    finishAgents: ['wave-lead'],
    staleSeconds: 7200,
    whenStale: 'allow',
    // Name of an environment variable that, set to "1" when the session starts, lifts HOLD on both
    // meters for that whole session (never the deny line); null for none. For a project that
    // relaunches in-flight work past HOLD from a session started for that purpose.
    overrideEnv: null,
    // The account pool (ADR 0011): null, or { command: argv, timeoutSeconds } run only when the
    // gate is about to deny at HOLD, its stdout read as the `cswap list --json` contract, to name
    // another account with room. timeoutSeconds defaults to 15 when the object omits it.
    pool: null,
    holdAdvice: 'Do not start new subagents. Let in-flight agents finish, run the handoff skill, commit from the main session, then report; what follows per meter: .claude/skills/handoff/hold.md.',
    denyAdvice: 'Stop all work, run the handoff skill, commit WIP from the main session, end the turn.',
  },
  edit: {
    capExempt: [],
    anchorExempt: ['docs/design/proposals/*', 'docs/design/decisions/*', 'docs/findings/*', 'docs/hatchery/*'],
    formatters: {},
  },
  // Base-owned paths an update from Hatchery never brings (ADR 0016): files the project removed or
  // replaced for good. ownership.js turns each into an exclude pathspec.
  update: { exclude: [] },
  // The privacy scan (ADR 0018): allow holds literals (case-insensitive, never patterns) that lift
  // a hit of any class; identities the { name, email } pairs commits may carry, the first being
  // the repository identity. An empty list switches the identity class off.
  privacy: { allow: ['user'], identities: [] },
  // Dystopo departure (T190, ADR 0038's table): the machine-wide emulator cap, read by tools/android-emu.ps1
  // and emulator-lock.js / emulator-stop.js. max: live emulators at once; lockDir: one folder for the whole
  // machine (a leading ~ is the home folder), never inside a checkout. T231: privateLimitGB, freeFloorGB and bootCostGB
  // are tools/android-emu-guard.ps1's limit and floor and the boot's admission by RAM (android-emulator.md).
  emulators: { max: 2, lockDir: '~/.dystopo/emulators', privateLimitGB: 8, freeFloorGB: 4, bootCostGB: 5 },
};

const isStrings = (v) => Array.isArray(v) && v.every((s) => typeof s === 'string' && s !== '');
// Type checks for leaf values; each returns true when the value is acceptable.
const TYPES = {
  who: (v) => v === 'any' || v === 'none' || isStrings(v),
  whoOrNull: (v) => v === null || TYPES.who(v),
  patterns: isStrings,
  patternsOrNull: (v) => v === null || isStrings(v),
  bool: (v) => typeof v === 'boolean',
  pathOrNull: (v) => v === null || (typeof v === 'string' && v !== ''),
  envNameOrNull: (v) => v === null || (typeof v === 'string' && /^[A-Za-z_][A-Za-z0-9_]*$/.test(v)),
  percent: (v) => typeof v === 'number' && v >= 0 && v <= 100,
  percentOrNull: (v) => v === null || TYPES.percent(v),
  seconds: (v) => Number.isInteger(v) && v > 0,
  gigabytes: (v) => typeof v === 'number' && Number.isFinite(v) && v > 0,
  stale: (v) => v === 'allow' || v === 'deny',
  // git.refusals: exactly one of the three level names, lower case (ADR 0039).
  level: (v) => v === 'broad' || v === 'balanced' || v === 'strict',
  text: (v) => typeof v === 'string' && v !== '',
  // null, or an object with a non-empty argv "command" and an optional "timeoutSeconds", an integer
  // from 1 to 60 (under Claude Code's own hook timeout, so a hung command ends in a deny); any
  // other key (other than "$..." comments) is wrong.
  pool: (v) => v === null || (typeof v === 'object' && !Array.isArray(v) &&
    Object.keys(v).every((k) => k.startsWith('$') || k === 'command' || k === 'timeoutSeconds') &&
    isStrings(v.command) && v.command.length > 0 &&
    (v.timeoutSeconds === undefined || (TYPES.seconds(v.timeoutSeconds) && v.timeoutSeconds <= 60))),
  // Literal strings for privacy.allow: a "*" or "/" means a pattern or a path, which it never is.
  literals: (v) => isStrings(v) && v.every((s) => !s.includes('*') && !s.includes('/')),
  // privacy.identities: a list of { name: non-empty string, email: a string with one "@" }.
  identities: (v) => Array.isArray(v) && v.every((i) => i !== null && typeof i === 'object' && !Array.isArray(i) &&
    Object.keys(i).every((k) => k.startsWith('$') || k === 'name' || k === 'email') &&
    typeof i.name === 'string' && i.name.trim() !== '' && typeof i.email === 'string' && i.email.split('@').length === 2),
  count: (v) => Number.isInteger(v) && v >= 1,
  formatters: (v) => v !== null && typeof v === 'object' && !Array.isArray(v) &&
    Object.keys(v).every((k) => /^\.[A-Za-z0-9]+$/.test(k) && isStrings(v[k]) && v[k].length > 0),
  // usage.finishAgents: agent names, [] allowed; never "any" or "none".
  agents: isStrings,
};
const SCHEMA = {
  git: {
    commit: { subagents: 'who', protectedBranches: 'patterns' },
    integrate: { subagents: 'whoOrNull', protectedBranches: 'patternsOrNull' },
    push: { subagents: 'who', branches: 'patterns', mainSession: 'bool', forceWithLease: 'patterns' },
    branchDelete: { branches: 'patterns', requireMergedPr: 'bool' },
    hooksPath: 'pathOrNull',
    refusals: 'level',
  },
  usage: {
    hold: 'percent', deny: 'percentOrNull',
    fiveHour: { hold: 'percentOrNull', deny: 'percentOrNull', finish: 'percentOrNull' },
    sevenDay: { hold: 'percentOrNull', deny: 'percentOrNull', finish: 'percentOrNull' },
    finishAgents: 'agents',
    staleSeconds: 'seconds', whenStale: 'stale', overrideEnv: 'envNameOrNull', pool: 'pool', holdAdvice: 'text', denyAdvice: 'text',
  },
  edit: { capExempt: 'patterns', anchorExempt: 'patterns', formatters: 'formatters' },
  update: { exclude: 'patterns' },
  privacy: { allow: 'literals', identities: 'identities' },
  emulators: { max: 'count', lockDir: 'text', privateLimitGB: 'gigabytes', freeFloorGB: 'gigabytes', bootCostGB: 'gigabytes' },
};

// Walks value against schema, merging over defaults. Throws on the first problem.
function merge(schema, value, defaults, where) {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) throw new Error(`${where || 'top level'} must be an object`);
  const out = {};
  for (const k of Object.keys(schema)) out[k] = defaults[k];
  for (const k of Object.keys(value)) {
    if (k.startsWith('$')) continue;
    const at = where ? `${where}.${k}` : k;
    if (!(k in schema)) throw new Error(`unknown key ${at}`);
    if (typeof schema[k] === 'string') {
      if (!TYPES[schema[k]](value[k])) throw new Error(`${at} has the wrong type or value (${JSON.stringify(value[k])})`);
      out[k] = value[k];
    } else {
      out[k] = merge(schema[k], value[k], defaults[k], at);
    }
  }
  return out;
}

function policyFile() {
  return process.env.HOOK_POLICY_FILE || path.join(__dirname, 'policy.json');
}

function load(file) {
  const source = file || policyFile();
  let text;
  try { text = fs.readFileSync(source, 'utf8'); } catch (e) {
    if (e && e.code === 'ENOENT') return { policy: DEFAULTS, error: null, source: null };
    return { policy: DEFAULTS, error: `cannot read ${source}: ${e.message}`, source };
  }
  try {
    const policy = merge(SCHEMA, JSON.parse(text.charCodeAt(0) === 0xfeff ? text.slice(1) : text), DEFAULTS, '');
    for (const [label, t] of meterThresholds(policy.usage)) {
      if (t.deny !== null && t.hold > t.deny) throw new Error(`usage hold is above deny for the ${label} meter`);
      if (t.finish < t.hold) throw new Error(`usage finish is below hold for the ${label} meter`);
    }
    // The pool's defaults filled in, "$" keys dropped, so callers see { command, timeoutSeconds }.
    const pool = policy.usage.pool;
    if (pool) {
      policy.usage = Object.assign({}, policy.usage, {
        pool: { command: pool.command.slice(), timeoutSeconds: pool.timeoutSeconds === undefined ? 15 : pool.timeoutSeconds },
      });
    }
    return { policy, error: null, source };
  } catch (e) {
    return { policy: DEFAULTS, error: `${source}: ${e.message}`, source };
  }
}

// What one object section of a policy file sets (key: a top-level SCHEMA key such as "privacy"),
// checked as load() checks it but never filled from the defaults, the file's other keys never read:
// { section, refusals, error, source }. section is null when the file is absent (source null too) or
// does not have the key, else the keys it gives (a key it leaves out is undefined); error as load()
// words it. git-guard reads another repository's privacy section with it (rule 20), so a key that
// repository's newer base added elsewhere does not refuse the push, while an unknown key or a wrong
// value inside the section still does.
// The one carve-out (ADR 0039, contract section 10): git.refusals is read beside the section, checked
// as load() checks it (a value other than the three levels is an error naming the file), and given
// as refusals, undefined when the file does not set it. No other key under git is read, so a git
// key a newer base added there refuses nothing.
function loadSection(file, key) {
  if (!SCHEMA[key] || typeof SCHEMA[key] !== 'object') throw new Error(`loadSection: ${key} is not a policy section`);
  let text;
  try { text = fs.readFileSync(file, 'utf8'); } catch (e) {
    if (e && e.code === 'ENOENT') return { section: null, error: null, source: null };
    return { section: null, error: `cannot read ${file}: ${e.message}`, source: file };
  }
  try {
    const raw = JSON.parse(text.charCodeAt(0) === 0xfeff ? text.slice(1) : text);
    if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) throw new Error('top level must be an object');
    const git = raw.git !== null && typeof raw.git === 'object' && !Array.isArray(raw.git) ? raw.git : {};
    const refusals = git.refusals;
    if (refusals !== undefined && !TYPES[SCHEMA.git.refusals](refusals)) {
      throw new Error(`git.refusals has the wrong type or value (${JSON.stringify(refusals)})`);
    }
    if (raw[key] === undefined) return { section: null, refusals, error: null, source: file };
    const given = merge(SCHEMA[key], raw[key], {}, key);
    for (const k of Object.keys(given)) if (given[k] === undefined) delete given[k];
    return { section: given, refusals, error: null, source: file };
  } catch (e) {
    return { section: null, refusals: undefined, error: `${file}: ${e.message}`, source: file };
  }
}

// The effective [label, {hold, deny, finish}] pair per meter: the per-meter value where set, else
// the shared one; deny is null when the meter has no deny line; finish is the meter's own (there is
// no shared one), null resolved to the meter's hold, and load() checks it; no caller reads it since
// ADR 0027. Keys match the windows the status line caches.
function meterThresholds(usage) {
  const pick = (m) => {
    const hold = m.hold === null ? usage.hold : m.hold;
    return { hold, deny: m.deny === null ? usage.deny : m.deny, finish: m.finish === null || m.finish === undefined ? hold : m.finish };
  };
  return [['5h', pick(usage.fiveHour)], ['7d', pick(usage.sevenDay)]];
}

// The --schema object: per leaf of SCHEMA its dotted key, type name and base value, keys sorted.
function schemaKeys() {
  const out = {};
  const walk = (sch, def, prefix) => {
    for (const k of Object.keys(sch)) {
      const at = prefix ? `${prefix}.${k}` : k;
      if (typeof sch[k] === 'string') out[at] = { type: sch[k], default: def[k] };
      else walk(sch[k], def[k], at);
    }
  };
  walk(SCHEMA, DEFAULTS, '');
  return Object.fromEntries(Object.keys(out).sort().map((k) => [k, out[k]]));
}

// The effective { subagents, protectedBranches } for pull, merge and rebase (git-guard's rule 4):
// git.integrate's value where set, else git.commit's.
function integrateLimits(git) {
  const i = git.integrate;
  return {
    subagents: i.subagents === null ? git.commit.subagents : i.subagents,
    protectedBranches: i.protectedBranches === null ? git.commit.protectedBranches : i.protectedBranches,
  };
}

// Judges readings { '5h': percent|null, '7d': percent|null } against the policy. Returns
// { level, hits }: level 2 when any meter is at or above its deny line (a meter without one never
// is), 1 when any is at or above its hold line, else 0; hits lists the meters that tripped at that
// level, as { label, pct, threshold }. The worse meter wins, each judged by its own thresholds.
function usageVerdict(usage, readings) {
  const out = { level: 0, hits: [] };
  for (const key of ['deny', 'hold']) {
    const level = key === 'deny' ? 2 : 1;
    const hits = [];
    for (const [label, t] of meterThresholds(usage)) {
      const pct = readings[label];
      if (typeof pct === 'number' && t[key] !== null && pct >= t[key]) hits.push({ label, pct, threshold: t[key] });
    }
    if (hits.length) return { level, hits };
  }
  return out;
}

// A HOLD override grant (ADR 0006, The HOLD override), classified for one hook call. grant is the
// parsed file (null when unreadable or not JSON), now is epoch seconds, ctx is { sessionId, cwd }
// from the PreToolUse payload, each a non-empty string or null. Returns { status, meters, scope }:
// status is checked in order "malformed", "expired", "out" (out of scope), else "applies"; meters
// is the list it lifts ("5h", "7d"; both when "meters" is absent); scope is { kind: "user" },
// { kind: "session", value } or { kind: "project", value }, value as written in the grant.
// Malformed: not an object, no numeric "until", an unknown meter name or a "meters" that is not a
// non-empty list (a typo lifts nothing rather than something the user did not ask for), both scope
// keys, a scope value that is not a non-empty string, or a "project" that is not absolute.
const METERS = ['5h', '7d'];
// Paths are compared with every "\" made "/", one trailing "/" dropped, and on Windows lower-cased.
// Symlinks and junctions are not resolved.
function normScopePath(p) {
  let s = p.replace(/\\/g, '/');
  if (s.endsWith('/')) s = s.slice(0, -1);
  return process.platform === 'win32' ? s.toLowerCase() : s;
}
function classifyGrant(grant, now, ctx) {
  const malformed = { status: 'malformed', meters: [], scope: null };
  if (!grant || typeof grant !== 'object' || Array.isArray(grant) || typeof grant.until !== 'number') return malformed;
  let meters = METERS.slice();
  if (grant.meters !== undefined) {
    if (!Array.isArray(grant.meters) || grant.meters.length === 0 || !grant.meters.every((m) => METERS.includes(m))) return malformed;
    meters = METERS.filter((m) => grant.meters.includes(m));
  }
  const has = (k) => Object.prototype.hasOwnProperty.call(grant, k);
  if (has('session') && has('project')) return malformed;
  let scope = { kind: 'user' };
  for (const kind of ['session', 'project']) {
    if (!has(kind)) continue;
    const value = grant[kind];
    if (typeof value !== 'string' || value === '') return malformed;
    // Judged by the host's own rules after the separator swap: off Windows, path.posix.isAbsolute
    // rejects a drive path such as C:/a/b, so a Windows project grant read there is malformed and
    // lifts nothing (fails closed).
    if (kind === 'project' && !path.isAbsolute(value.replace(/\\/g, '/'))) return malformed;
    scope = { kind, value };
  }
  if (grant.until <= now) return { status: 'expired', meters, scope };
  let inScope = true;
  if (scope.kind === 'session') inScope = !!ctx.sessionId && ctx.sessionId === scope.value;
  if (scope.kind === 'project') {
    const p = normScopePath(scope.value);
    const c = ctx.cwd ? normScopePath(ctx.cwd) : null;
    inScope = c !== null && (c === p || c.startsWith(`${p}/`));
  }
  return { status: inScope ? 'applies' : 'out', meters, scope };
}

// Override grants, written only on the owner's word and never written or deleted by a hook: every
// *.json file directly in ~/.claude/usage-gate-overrides/, then the legacy single file. Resolved at
// call time from the home directory, so a test's scratch HOME applies.
function readJson(file) {
  try { return JSON.parse(fs.readFileSync(file, 'utf8')); } catch (_) { return null; }
}
// [{ name, grant }] in file-name order, the legacy file last. Other names and subdirectories are
// ignored; an absent directory is no grants. An unreadable file has grant null (malformed).
function readGrants() {
  const dir = path.join(os.homedir(), '.claude', 'usage-gate-overrides');
  const legacy = path.join(os.homedir(), '.claude', 'usage-gate-override.json');
  const out = [];
  let names = [];
  try { names = fs.readdirSync(dir).filter((n) => n.endsWith('.json')).sort(); } catch (_) { /* no directory */ }
  for (const name of names) {
    const file = path.join(dir, name);
    let isFile = false;
    try { isFile = fs.statSync(file).isFile(); } catch (_) { /* vanished or a broken link */ }
    if (isFile) out.push({ name, grant: readJson(file) });
  }
  if (fs.existsSync(legacy)) out.push({ name: path.basename(legacy), grant: readJson(legacy) });
  return out;
}

// Classifies each grant from readGrants for this call. Returns { grants, applying, lifted }: grants
// with a .c (classifyGrant result) added, those whose status is "applies", and the meters ("5h",
// "7d") the applying grants lift between them.
function judgeGrants(grants, now, ctx) {
  const judged = grants.map((g) => Object.assign(g, { c: classifyGrant(g.grant, now, ctx) }));
  const applying = judged.filter((g) => g.c.status === 'applies');
  const lifted = METERS.filter((m) => applying.some((g) => g.c.meters.includes(m)));
  return { grants: judged, applying, lifted };
}

// True when the lifted meters cover every meter a HOLD verdict tripped (never for STOP: the caller
// asks only at level 1).
function holdCovered(lifted, verdict) {
  const labels = verdict.hits.map((h) => h.label);
  return lifted.length > 0 && labels.every((l) => lifted.includes(l));
}

// Would the gate let a launch through at this HOLD verdict: usage.overrideEnv names a variable in env
// set to "1", or the grants that apply lift every tripped meter. Level 2 is never lifted. Reads the
// grant files; throws only if they cannot be classified, so a caller that must not fail wraps it.
function holdLifted(usage, verdict, ctx, now, env) {
  if (verdict.level !== 1) return false;
  if (usage.overrideEnv && (env || process.env)[usage.overrideEnv] === '1') return true;
  return holdCovered(judgeGrants(readGrants(), now, ctx).lifted, verdict);
}

// The logged-in account, as a label for the per-session usage cache (ADR 0011): display and
// consistency only, never a key. The config home is CLAUDE_CONFIG_DIR when set, else the home
// directory; .config.json there (legacy), then .claude.json there, the first that parses with an
// oauthAccount carrying a non-empty accountUuid. Returns { uuid, organizationUuid, email } (the
// last two a non-empty string or null), or null. Never throws: a torn or absent file is null.
function readAccount() {
  try {
    const dir = typeof process.env.CLAUDE_CONFIG_DIR === 'string' && process.env.CLAUDE_CONFIG_DIR !== ''
      ? process.env.CLAUDE_CONFIG_DIR : os.homedir();
    for (const name of ['.config.json', '.claude.json']) {
      let j = null;
      try {
        const text = fs.readFileSync(path.join(dir, name), 'utf8');
        j = JSON.parse(text.charCodeAt(0) === 0xfeff ? text.slice(1) : text);
      } catch (_) { continue; }
      const o = j && typeof j === 'object' && j.oauthAccount && typeof j.oauthAccount === 'object' ? j.oauthAccount : null;
      const a = o ? accountLabel({ uuid: o.accountUuid, organizationUuid: o.organizationUuid, email: o.emailAddress }) : null;
      if (a) return a;
    }
  } catch (_) { /* never throw */ }
  return null;
}
// A label as stored in a usage file, normalised: an object with a non-empty string uuid, else null.
function accountLabel(a) {
  if (!a || typeof a !== 'object' || typeof a.uuid !== 'string' || a.uuid === '') return null;
  const str = (v) => (typeof v === 'string' && v !== '' ? v : null);
  return { uuid: a.uuid, organizationUuid: str(a.organizationUuid), email: str(a.email) };
}
// True when both labels are known and name different accounts: the uuids (known on both sides,
// since a label has one) differ, or both organizationUuids are known and differ. A field unknown on
// either side does not differ (ADR 0011).
function accountsDiffer(a, b) {
  const x = accountLabel(a);
  const y = accountLabel(b);
  if (!x || !y) return false;
  return x.uuid !== y.uuid || (x.organizationUuid !== null && y.organizationUuid !== null && x.organizationUuid !== y.organizationUuid);
}

// True when name matches one of the patterns; "*" matches any run of characters, "/" included.
function matches(patterns, name) {
  return patterns.some((p) => new RegExp(`^${p.split('*').map((s) => s.replace(/[.+?^${}()|[\]\\]/g, '\\$&')).join('.*')}$`).test(name));
}

// Doc size guidelines (ADR 0002, ADR 0014, ADR 0023, ADR 0030, .claude/rules/docs.md): crossing one
// prints a WARN and refuses nothing. docCap(edit, rel) is the guideline for one docs/ path, rel from
// the root with forward slashes: HANDOFF_CAP (40) for docs/HANDOFF.md and docs/handoff/*.md whatever
// edit.capExempt says; null (none) under docs/design/proposals/ or matching edit.capExempt; else
// DOCS_CAP, the 300-line threshold, over which a doc warns unless it carries the [length: <reason>]
// marker (hasLengthMarker). The post-edit hook and pusher check 7 both read it, so they agree.
const DOCS_CAP = 300;
const HANDOFF_CAP = 40;
// docs/HANDOFF.md plus every docs/handoff/*.md together; a WARN from --claude-check and the hook,
// not counted for a map with the marker line, whose streams do not load (ADR 0030, item 7).
const HANDOFF_TOTAL_CAP = 120;
// Bytes, as wc -c counts them (ADR 0030, item 6; 0030-handoff-map.md, section 3): a stream warns
// over HANDOFF_BYTES and gets the split text over twice it; what docs/HANDOFF.md loads warns over
// it at push and from four fifths of it at an edit of a handoff file. Silenced by nothing, like
// the handoff 40.
const HANDOFF_BYTES = 6000;
const STREAM_PATH = /^docs\/handoff\/[^/]+\.md$/;
// The marker line's start (0030-handoff-map.md, section 1): the first line outside a fenced block
// that starts with it. handoff-map.js's markerIndex() finds it and this file uses that; the copy of
// the prefix and the loop below, on imports.js's fence rule, hold when the script does not load.
// Read lazily, so the guard, which needs only load(), never depends on either.
const MAP_MARKER_PREFIX = 'Streams (generated by node .claude/hooks/handoff-map.js';
// The rows of the map (CR dropped, a BOM dropped) and the 0-based index of its marker line, or -1.
function markerAt(text) {
  const t = String(text);
  const rows = (t.charCodeAt(0) === 0xfeff ? t.slice(1) : t).replace(/\r/g, '').split('\n');
  try {
    const i = require('./handoff-map').markerIndex(t);
    if (Number.isInteger(i)) return { rows, i };
  } catch (_) { /* the loop below */ }
  let fenceOf = () => null;
  try { fenceOf = require('./imports').fenceOf; } catch (_) { /* no fences known */ }
  let fence = null;
  const i = rows.findIndex((l) => {
    const f = fenceOf(l);
    if (fence !== null) {
      if (f && f.ch === fence.ch && f.len >= fence.len && f.rest.trim() === '') fence = null;
      return false;
    }
    if (f) { fence = { ch: f.ch, len: f.len }; return false; }
    return l.startsWith(MAP_MARKER_PREFIX);
  });
  return { rows, i };
}
const hasMapMarker = (text) => markerAt(text).i >= 0;
// The lines of docs/HANDOFF.md its 40 counts (as wc -l): up to and including the marker line when
// the map has one, else all of them. The generated block is watched by the loaded bytes instead.
function handoffLines(text) {
  const { rows, i } = markerAt(text);
  if (i < 0) return lineCount(text);
  return i + 1 < rows.length ? i + 1 : i; // a marker on the last line without a newline is not counted by wc -l
}
// The WARN for a stream of n bytes at rel, or null.
function streamBytesWarn(rel, n) {
  if (n > 2 * HANDOFF_BYTES) return `WARN ${rel}: ${n} bytes; guideline ${HANDOFF_BYTES}, split point ${2 * HANDOFF_BYTES}. Split it by workstream, or move its dated record to docs/reference/ and findings (.claude/skills/handoff/size.md).`;
  if (n > HANDOFF_BYTES) return `WARN ${rel}: ${n} bytes; guideline ${HANDOFF_BYTES}. Trim: done work out (git has it), evidence to a finding, standing facts to docs/reference/, later work to docs/ideas/ (.claude/skills/handoff/size.md).`;
  return null;
}
// What docs/HANDOFF.md loads: { bytes, k }, bytes its own plus those of every file inside the root
// its @ lines reach at any hop (imports.js; each counted once), k the count of those files; null
// when the map cannot be read.
function handoffLoaded(root) {
  const { resolve, absOf } = require('./imports');
  let bytes;
  try { bytes = fs.statSync(absOf(root, 'docs/HANDOFF.md')).size; } catch (_) { return null; }
  const seen = new Set();
  for (const i of resolve(root, 'docs/HANDOFF.md')) {
    if (i.outside || !i.exists || i.target === 'docs/HANDOFF.md' || seen.has(i.target)) continue;
    seen.add(i.target);
    try { bytes += fs.statSync(absOf(root, i.target)).size; } catch (_) { /* vanished */ }
  }
  return { bytes, k: seen.size };
}
// The loaded-bytes WARN for handoffLoaded's result, or null: over HANDOFF_BYTES at push, from
// `from` bytes when given (the hook passes HANDOFF_EARLY).
const HANDOFF_EARLY = HANDOFF_BYTES * 4 / 5;
function loadedWarn(l, from) {
  if (!l || (from === undefined ? l.bytes <= HANDOFF_BYTES : l.bytes < from)) return null;
  return l.k > 0
    ? `WARN docs/HANDOFF.md: loads ${l.bytes} bytes with the ${l.k} files it imports; guideline ${HANDOFF_BYTES}. Replace @handoff/ lines by the generated block (.claude/skills/handoff/split.md, Migrate).`
    : `WARN docs/HANDOFF.md: loads ${l.bytes} bytes; guideline ${HANDOFF_BYTES}. Close finished streams, shorten Summary: clauses, or trim the single file (.claude/skills/handoff/size.md).`;
}
function docCap(edit, rel) {
  if (rel === 'docs/HANDOFF.md' || /^docs\/handoff\/[^/]+\.md$/.test(rel)) return HANDOFF_CAP;
  if (rel.startsWith('docs/design/proposals/') || matches(edit.capExempt, rel)) return null;
  return DOCS_CAP;
}
const lineCount = (text) => (text.match(/\n/g) || []).length; // same as wc -l
// The length marker (ADR 0023, item 2): the literal "[length:", a reason with at least one
// non-blank character, then "]", anywhere in the first LENGTH_MARKER_LINES lines. "[length: ]" is
// no marker. The reason is not judged here; the reviewer judges it.
const LENGTH_MARKER_LINES = 10;
const hasLengthMarker = (text) => /\[length:[^\]\n]*[^\]\s][^\]\n]*\]/
  .test(text.replace(/\r/g, '').split('\n').slice(0, LENGTH_MARKER_LINES).join('\n'));
// Whether a doc of n lines at rel is over its guideline: always over the handoff 40; over the
// threshold only without the marker. text is read only in the second case.
function overLimit(cap, n, text) {
  if (cap === null || n <= cap) return false;
  return cap === HANDOFF_CAP || !hasLengthMarker(text);
}

// The project CLAUDE.md size guidelines (ADR 0016, ADR 0030: a WARN, never a FAIL): the file itself,
// and what it loads at every hop (itself and each file reached once, docs/HANDOFF.md and its chain
// excepted, which have the 120 of ADR 0014). Silenced together, and only, by edit.capExempt holding
// the exact string CLAUDE.md; a pattern never silences them.
const CLAUDE_MD_CAP = 40;
const CLAUDE_LOADED_CAP = 190;
const claudeCapsLifted = (edit) => edit.capExempt.includes('CLAUDE.md');

// The --cap-check mode: returns { lines, warns, files, code } so the CLI below only prints. lines are
// the FAIL lines (the check could not run or read), warns the WARN lines (a size over its guideline,
// ADR 0030), and code is 1 only when lines is not empty. A policy that does not load is a FAIL here,
// never the defaults: the check must not pass on rules the project did not set. files counts the
// listed files checked against a guideline (exempt and deleted ones are not).
function capCheck(listFile) {
  const r = load();
  if (r.error) return { lines: [`FAIL policy: ${r.error}`], warns: [], files: 0, code: 1 };
  let list;
  try { list = fs.readFileSync(listFile, 'utf8'); } catch (e) {
    return { lines: [`FAIL ${listFile}: cannot read the list (${e.message})`], warns: [], files: 0, code: 1 };
  }
  const out = [];
  const warns = [];
  let files = 0;
  for (const rel of list.replace(/\r/g, '').split('\n').filter((l) => l !== '')) {
    const cap = docCap(r.policy.edit, rel);
    if (cap === null) continue;
    let buf;
    try { buf = fs.readFileSync(rel); } catch (e) {
      // Listed but deleted in the working tree (a closed stream mid-update): no size to cap. The
      // pusher's own clean-tree check 1 stops before this matters; other read errors are a FAIL.
      if (e.code === 'ENOENT') continue;
      out.push(`FAIL ${rel}: cannot read (${e.code || e.message})`);
      continue;
    }
    const text = buf.toString('utf8');
    files += 1;
    // The map's 40 counts its hand-written lines, up to the marker line (ADR 0030, item 7).
    const n = rel === 'docs/HANDOFF.md' ? handoffLines(text) : lineCount(text);
    if (overLimit(cap, n, text)) {
      warns.push(cap === HANDOFF_CAP
        ? `WARN ${rel}: ${n} lines; guideline ${cap}. Trim it, or split the stream (.claude/skills/handoff/size.md).`
        : `WARN ${rel}: ${n} lines, over ${cap} without [length: <reason>]. Cut, move or split it, or state the reason (.claude/rules/docs.md).`);
    }
    if (STREAM_PATH.test(rel)) {
      const w = streamBytesWarn(rel, buf.length);
      if (w) warns.push(w);
    }
  }
  return { lines: out, warns, files, code: out.length ? 1 : 0 };
}

// The --claude-check lines for the tree at root, under the policy's edit block. Returns { lines,
// warns, info, files, code }: lines are the FAIL lines (structure), warns the WARN lines (sizes, ADR
// 0030; post-edit.js prints both as they are), code 1 only when lines is not empty, info the one
// "info: <n> imports outside the repository, not counted: ..." line or null (the imports imports.js marks outside: ~/, absolute,
// climbing above the root, with a backslash read as a separator, a ':' in any segment, or on Windows a device-name segment;
// never read, counted or failed), files the count of files read. imports.js is required here, not at the top, so the guard, which needs only load(),
// never depends on it.
function claudeCheck(root, edit) {
  const { resolve, absOf } = require('./imports');
  const lines = [];
  const warns = [];
  const read = (rel) => { try { return fs.readFileSync(absOf(root, rel), 'utf8'); } catch (_) { return null; } };
  const mdIn = (dir) => {
    try {
      return fs.readdirSync(absOf(root, dir), { withFileTypes: true })
        .filter((e) => e.isFile() && e.name.endsWith('.md')).map((e) => e.name).sort();
    } catch (_) { return []; }
  };
  const claude = read('CLAUDE.md');
  const files = new Set();
  // Every import reached from CLAUDE.md, at any hop up to four: a replacement file that itself
  // imports the section it replaces counts twice.
  const reached = claude === null ? [] : resolve(root, 'CLAUDE.md');
  const sections = mdIn('.claude/agreement').map((n) => n.slice(0, -3));
  for (const s of sections) {
    const n = reached.filter((i) => i.target === `.claude/agreement/${s}.md` || i.target === `.claude/project/${s}.md`).length;
    if (n === 0) lines.push(`FAIL CLAUDE.md: section ${s} neither imported nor replaced`);
    if (n > 1) lines.push(`FAIL CLAUDE.md: section ${s} imported twice`);
  }
  for (const n of mdIn('.claude/project')) {
    if (!sections.includes(n.slice(0, -3))) lines.push(`FAIL .claude/project/${n} replaces no agreement section`);
  }
  if (claude !== null && !claudeCapsLifted(edit)) {
    const n = lineCount(claude);
    if (n > CLAUDE_MD_CAP) warns.push(`WARN CLAUDE.md: ${n} lines; guideline ${CLAUDE_MD_CAP}. Move a rule to the agreement or project file it belongs in, a fact to docs/reference/; silence: edit.capExempt naming CLAUDE.md`);
    const loaded = new Set(['CLAUDE.md']);
    for (const i of resolve(root, 'CLAUDE.md', { skip: ['docs/HANDOFF.md'] })) {
      if (i.exists && i.target !== 'docs/HANDOFF.md') loaded.add(i.target);
    }
    let total = 0;
    for (const f of loaded) { const t = read(f); if (t !== null) total += lineCount(t); }
    if (total > CLAUDE_LOADED_CAP) warns.push(`WARN CLAUDE.md: loads ${total} lines; guideline ${CLAUDE_LOADED_CAP}. Move a procedure to a skill, a mechanism to docs/reference/, one pointer each; silence: edit.capExempt naming CLAUDE.md`);
  }
  // The handoff files together (ADR 0014's 120, a guideline since ADR 0030): docs/HANDOFF.md plus
  // every docs/handoff/*.md, [length:] marker or not, whatever edit.capExempt says; not counted for
  // a map with the marker line, whose streams do not load.
  const map = read('docs/HANDOFF.md');
  if (map === null || !hasMapMarker(map)) {
    let total = 0;
    for (const f of ['docs/HANDOFF.md', ...mdIn('docs/handoff').map((n) => `docs/handoff/${n}`)]) {
      const t = read(f);
      if (t !== null) total += lineCount(t);
    }
    if (total > HANDOFF_TOTAL_CAP) warns.push(`WARN handoff total: ${total} lines; guideline ${HANDOFF_TOTAL_CAP}. Close a stream or trim, or move to the generated map (.claude/skills/handoff/split.md, Migrate).`);
  }
  // What docs/HANDOFF.md loads, over HANDOFF_BYTES (ADR 0030, item 6), in either shape.
  if (map !== null) {
    const w = loadedWarn(handoffLoaded(root));
    if (w) warns.push(w);
  }
  // The generated map (ADR 0030, item 4): handoff-map.js's --check lines, stale and malformed
  // lines as WARN, never a FAIL. A guarded require: a tree without the script prints none.
  if (map !== null && hasMapMarker(map)) {
    try {
      const c = require('./handoff-map').check(root);
      if (Array.isArray(c.warns)) warns.push(...c.warns);
    } catch (_) { /* the script does not load: no map lines */ }
  }
  // Unresolved imports from CLAUDE.md, the handoff files, and every file they import.
  const starts = ['CLAUDE.md', 'docs/HANDOFF.md', ...mdIn('docs/handoff').map((n) => `docs/handoff/${n}`)]
    .filter((f) => read(f) !== null);
  const said = new Set();
  const outside = [];
  for (const start of starts) {
    files.add(start);
    for (const i of resolve(root, start)) {
      if (i.outside) { if (!outside.includes(i.target)) outside.push(i.target); continue; }
      if (i.exists) { files.add(i.target); continue; }
      // A directory loads nothing, so it fails like an absent file, with its own wording.
      const line = `FAIL ${i.file}: @${i.token} resolves to ${i.target}, which ${i.isDir ? 'is a directory' : 'does not exist'}`;
      if (!said.has(line)) { said.add(line); lines.push(line); }
    }
  }
  const info = outside.length ? `info: ${outside.length} imports outside the repository, not counted: ${outside.join(', ')}` : null;
  return { lines, warns, info, files: files.size, code: lines.length ? 1 : 0 };
}

module.exports = { load, loadSection, matches, docCap, lineCount, hasLengthMarker, overLimit, capCheck, claudeCheck, DOCS_CAP, HANDOFF_CAP, HANDOFF_TOTAL_CAP, HANDOFF_BYTES, HANDOFF_EARLY, STREAM_PATH, hasMapMarker, handoffLines, streamBytesWarn, handoffLoaded, loadedWarn, CLAUDE_MD_CAP, CLAUDE_LOADED_CAP, claudeCapsLifted, integrateLimits, usageVerdict, meterThresholds, schemaKeys, classifyGrant, readGrants, judgeGrants, holdCovered, holdLifted, readAccount, accountLabel, accountsDiffer, DEFAULTS };

if (require.main === module && process.argv[2] === '--cap-check') {
  const c = process.argv[3] ? capCheck(process.argv[3])
    : { lines: ['FAIL usage: --cap-check needs a list file'], warns: [], files: 0, code: 2 };
  if (c.code === 2) process.stderr.write('usage: node .claude/hooks/policy.js --cap-check <listfile>\n');
  process.stdout.write(`${[...c.lines, ...c.warns].map((l) => `${l}\n`).join('')}cap-check: ${c.files} files, ${c.warns.length} over guideline, ${c.lines.length} FAIL\n`);
  process.exitCode = c.code; // not process.exit: a write to a pipe may still be in flight
} else if (require.main === module && process.argv[2] === '--schema') {
  // One key per line, so a regenerated policy.schema.json diffs by key.
  const keys = schemaKeys();
  process.stdout.write(`{\n${Object.keys(keys).map((k) => `  ${JSON.stringify(k)}: ${JSON.stringify(keys[k])}`).join(',\n')}\n}\n`);
} else if (require.main === module && process.argv[2] === '--claude-check') {
  // A policy that does not load is a FAIL here, never the defaults, as in --cap-check.
  const r = load();
  const c = r.error ? { lines: [`FAIL policy: ${r.error}`], warns: [], files: 0, code: 1 } : claudeCheck(process.cwd(), r.policy.edit);
  process.stdout.write(`${[...c.lines, ...c.warns].map((l) => `${l}\n`).join('')}${c.info ? `${c.info}\n` : ''}claude-check: ${c.files} files, ${c.lines.length} FAIL\n`);
  process.exitCode = c.code;
} else if (require.main === module) {
  const r = load(process.argv[2]);
  if (r.error) { process.stderr.write(`policy: ${r.error}\n`); process.exit(1); }
  process.stdout.write(`source: ${r.source || '(none; defaults)'}\n${JSON.stringify(r.policy, null, 2)}\n`);
}
