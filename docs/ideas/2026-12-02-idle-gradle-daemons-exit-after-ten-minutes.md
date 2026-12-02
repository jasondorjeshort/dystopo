---
date: 2026-12-02
kind: chore
related: [2026-11-20-the-sweep-stops-below-a-memory-floor.md]
---

# Idle Gradle daemons exit after ten minutes, not three hours

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked.

On 2026-12-02 the 128 GB PC ran out of memory during a fast release (process creation failed for every agent; the PC was rebooted by hand). `gradle.properties` sets `org.gradle.jvmargs=-Xmx2g` and `kotlin.daemon.jvmargs=-Xmx6g` but no idle timeout, so each Gradle daemon a worktree's build starts stays up for Gradle's default three hours, and a dozen worktrees in a day can leave many alive. Wanted: `org.gradle.daemon.idletimeout=600000` (ten minutes) in `gradle.properties`, and a look at whether the Kotlin daemon's own idle shutdown needs the same; then measure what an idle evening leaves. Outranks "The sweep stops below a memory floor": it removes a cause instead of reacting to it.
