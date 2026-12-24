**Test on the phone: panning far from any pack no longer freezes or crashes the app (T527).** It
waits on the owner because only a real phone ran out of memory: no emulator run did, before or
after the fix. The reasoning and the open heap half: `docs/findings/2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`.

Do: with no pack under the view, pan and zoom for a minute thousands of miles from any pack (as for issues #36 to #38), then Settings > About and advanced > Report a problem > Send diagnostics.
Expect: no freeze and no crash; the diagnostics file's `direct` section shows the threads and each pool's peak bounded; send the file (share it or attach it to an issue).
Release: v0.1.59-alpha

So far: no freeze on v0.1.60-alpha (the owner, 2026-12-23), who keeps watching; the diagnostics file is still to come.

Takes about five minutes on the phone. When done: the coordinator deletes this file and records
what the file showed in the finding above (a phone heap dump at the peak if it still runs out of
memory).
