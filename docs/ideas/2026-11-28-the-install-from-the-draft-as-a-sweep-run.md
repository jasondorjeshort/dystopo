---
date: 2026-11-28
kind: chore
related: [2026-11-24-a-phone-capture-script-for-a-release-build-over-usb.md, 2026-11-28-releases-are-getting-very-slow.md]
---

# The release's install-from-the-draft as a sweep run

Source: coordinator (claude-fable-5-2), a wave close; offered and accepted by the owner; not sanity-checked.

Step 5 of the `release` skill has an agent download the draft's APK and run `tools/android-ui.py` `upgrade`,
`features` and `strings` on a fresh emulator. The agent builds the setup by hand each time: the emulator, a server
for the Sync step, the packs. For v0.1.45-alpha `features` failed its `search-tiles` step because that step also
needs the debug build installed beside the release with its location permission granted and the Rainier pack
pushed, which the sweep's emulator has and a boot-only one lacks; it took two more runs to find.

The idea: `tools/sweep.ps1` takes the draft's APK (`-Apk <file>`, or `-FromDraft <tag>` that downloads and checks
it against `SHA256SUMS.txt`) in place of its own release build and runs the release parts named with `-Only`,
with the setup the sweep already makes. The release agent's job becomes one command and reading its summary, and
the draft is checked the way the swept build was.

Lever: every release runs this step; it took about half an hour this time, a third of it on the setup.

## Open

- Which parts: the skill names three; `update` and `first-run` from the draft would cost about twelve minutes more.
- The sweep re-signs its APK copies from a worktree (T293); a draft's APK must be installed as it is.

2026-11-29 (triage), from the log of v0.1.46-alpha (wave 50): the draft's check on a fresh emulator again lacked what
`features` needs (the debug build and its location grant, the Rainier pack, and a clean save folder: an earlier
`kept-folder` run on the same emulator had left the save dialog on another folder); 22 of 25 steps passed there and
the check took about 80 minutes.

Plan: one implementer (Opus-class; PowerShell and Python, no app change). `tools/sweep.ps1` gains `-Apk <universal
APK>` and `-FromDraft <tag>`; the second downloads the draft's APKs (`gh release download`) and checks each against
the draft's `SHA256SUMS.txt`, as the `-PrevRelease` path already does for the last release. With either, the
release build step (`Build-Release`) builds nothing: the given files become the sweep's `apk\` copies and are
installed as they are, never re-signed (T293's `Sign-Release` is skipped; `apks.json` records the hash, the signing
certificate as read from the file, and `from: draft <tag>` or the path; `summary.json` carries the same). The parts
default to what step 5 of the `release` skill names (`device-boot`, `upgrade`, `features`, `features-sky`,
`apk-strings`) and `-Only` may name others; a part that needs a build of the tree (`update`) is refused with a line
saying why. The setup is the sweep's own: its emulator on a fresh AVD (so no remembered save folder), the debug
build from the checkout installed beside the release with its location grant, the Rainier packs and the sprite
pushed, the server for the Sync step. The `release` skill's step 5 becomes that one command, its summary read, and
the phone lines as they are; the `sweep` skill and the script's header gain the two switches. Verify: `-FromDraft`
on the last published release through `features` with no hand setup, `search-tiles` and `kept-folder` green; a copy
with one byte changed refused by its checksum; `-ListParts` unchanged; the sweep's own tests. Out of scope:
`first-run` and `update` from the draft (twelve minutes more; a later choice), the phone steps, the release workflow.
