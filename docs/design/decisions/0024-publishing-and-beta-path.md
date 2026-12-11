# 0024. Publishing: an alpha after every green sweep on GitHub Releases; beta on Google Play

Date: 2026-10-10 (publishing), 2026-10-11 (universal APK only, beta path)
Status: accepted (owner's policy; amended 2026-11-29: the gate after a fix; 2026-12-11: known reds, flakes and tool reds)

Record: the "Publishing (owner's policy, 2026-10-10)" paragraph that was in `CLAUDE.md` (now the
`release` skill, `.claude/skills/release/SKILL.md`); `docs/TASKS.md` › Owner actions (releases, beta
path); the release entries in the `docs/PLANNING.md` log (v0.1.2-alpha to v0.1.4-alpha); T55 (release
build), T81 (install from the draft), T83 (in-app updates).

## Context

The owner wants regular public builds without being asked each time, a phone that updates itself
from them, and, past alpha, installs without the "unknown publisher" warning. Sideloaded APKs from
GitHub need a Play Protect "More details › Install anyway" tap on first install; Google's developer
verification for sideloaded apps and the Play Console share one identity check.

## Decision

### Alpha (now)

- **Cadence.** The coordinator publishes an alpha from `main` at the end of every wave once the
  post-wave sweep is green, without asking the owner again. Tag `v0.<minor>.<patch>-alpha`; the
  patch bumps per wave, the minor when the owner calls a milestone.
- **Channel.** GitHub Releases only, as a pre-release. Alpha releases ship only the universal APK
  (owner, 2026-10-11); per-ABI files return at beta or once a server picks the ABI. Phones update
  through the in-app updater (T83), which checks `version.json` and `SHA256SUMS.txt` and the signing
  certificate.
- **Version strings are derived, never typed.** The version name is the tag and the version code the
  commit count (`release.yml`, or the same Gradle properties in a local build), so every build updates
  over the last.
- **Verified from the draft itself.** The workflow builds a draft; an agent downloads the APK from the
  draft (never a local build) and checks the certificate (`CN=Dystopo release`, fingerprint
  `47:31:38:10...`), the version and the checksums, then installs it from the draft on a fresh
  emulator (upgrade over the last published release, the feature pass, the string scan) and, when a
  phone is connected over USB, on the phone. Only then is the draft published. Notes are written by
  hand from the CHANGELOG section and scanned with `PrivacyCheck`.
- **One key forever.** The release key (RSA 4096, made 2026-10-10) lives only on the owner's
  machine and in the `RELEASE_*` Actions secrets; it never changes, because a phone only updates an
  app signed by the same key.
- **Fallback.** When Actions cannot run (2026-10-11, billing), an agent builds the same release
  locally from a detached worktree at the tag and uploads it as a draft; verification is unchanged.

The steps are the `release` skill.

### Beta (decided 2026-10-11)

- Google Play, starting with closed testing, under one developer registration the owner makes once
  (a Play Console account, a one-time fee per developer; its identity check also covers Google's
  developer verification for sideloaded installs). Register the package
  `io.github.jasondorjeshort.dystopo` and the release certificate under it.
- Our own key stays the upload and app-signing key under Play App Signing; automatic updates come
  from Play; the unknown-publisher warning disappears as a side effect.
- Sideloading from GitHub is a short-lived alpha arrangement, not the long-term channel.

## Consequences

- Every wave ends with a public build, so a defect the sweep misses reaches alpha users within a wave;
  the install-from-draft step and the updater's checks are the guard.
- The registration is an owner action on the board; until it is done, alphas stay on GitHub.
- A superseded draft is deleted together with its tag; the release is recorded in the planning log
  and the README status line.
- Supersede when the owner changes the channel or the cadence (for example at beta).

## Amendment 2026-11-29: a green sweep after a fix is the red sweep plus a computed rerun

The owner, 2026-11-29, by multiple choice on `docs/ideas/2026-11-28-releases-are-getting-very-slow.md`: "Four tooling
tasks", whose second item makes the map from changed files to sweep parts "the release's gate after a fix". Until
then a fix to a red closing sweep was followed by a whole new sweep (wave 49: three of them, about two and a quarter
hours each), except where the coordinator ruled by hand (T394). From wave 51 (T401 builds the tool):

- After a red closing sweep and the fix that answers it, the sweep counts as green when a rerun on the new `main`
  (`sweep.ps1 -Only <parts> -RerunOf <the red sweep's folder>`) is green for the set `tools/sweep-parts.py` computes
  from every file the fix changed [no-check: T401 adds the tool], plus every part that was red, plus `check` always.
- The set fails closed: a changed file the map does not name puts every part in the set, and so does a change to the
  app's code the map cannot narrow to its parts.
- Reruns chain at most twice; a third fix, or a fix whose set is every device part, means a whole sweep again.
- The release's record is the red sweep's folder and the rerun's (or reruns'), each named in the log entry; the
  before-and-after sheet comes from the rerun's summary with `-Prev` when the app changed, else from the first sweep's.
- The coordinator still rules on a set by hand when the tool is wrong, and says so in the log entry.

## Amendment 2026-12-11: a sweep is red only for a new product fault

The owner, 2026-12-09, releasing over wave 56's red: "Running a 4 hour sweep only to fail on a minor detail or crashed
tool isn't sustainable." Wave 56's 202-minute close was red on a timing flake (one contour tile at 1152 ms against
1000, the second device tour run 10/10), the known sky-agree spread (finding
`docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`) and a `-First` name whose frames
the diff had left out; wave 55's on the same known red, a timed-out `a11y` and an emulator network fault. Decided in
T481 (the critic's objection 8 of wave 57's review, from the owner's words):

- **Known reds.** `tools/sweep-known.json` lists known faults: a part, a step, a signature (a regex on the step's error
  and numeric bounds, such as the sky-agree spread at most 3.5 m), the finding and an `until` wave. A failed step whose
  error matches an entry with its finding in the checkout and `until` not passed reads `known-red`; another signature,
  a missing finding or an expired entry stays red. The entries are the coordinator's alone, each named in the release
  notes' known limits; an entry is struck when its fix lands, or renewed with a later `until` and a line in the log.
- **Timing flakes.** The device tour's first run failing only on timing (settled, idle, a contour tile) at most 1.5
  times its budget, with its second run clean, passes as `flaked`, recorded in `retries.json` and named in the log
  entry. An assertion, a golden, a count or a budget over 1.5 times is never a flake.
- **Product and tool.** Every other red part is `kind: product` or `kind: tool` (a part's ceiling, a guard stop, an
  emulator gone, a refused boot, a harness error, a device-class line, the diff). The sweep exits 1 on a product red, 3
  on tool reds alone, 0 otherwise; the sheet's first line says which. A red diff is a tool red, and a `-First` name
  met only in frames left out for privacy is a note.
- **The gate.** A sweep whose only reds are `known-red` entries with a finding and an unexpired `until`, and `flaked`
  parts, is green and publishes. Exit 3 (tool reds alone) does not publish: the tool-red parts are rerun as the counted
  rerun of the amendment above (`sweep.ps1 -Only <the tool-red parts> -RerunOf <the folder>`), and the release follows
  when that rerun is green by the same rule. Exit 1 needs a fix, as before.
