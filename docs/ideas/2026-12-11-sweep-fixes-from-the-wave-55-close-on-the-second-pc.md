---
date: 2026-12-11
kind: chore
related: [../findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md, 2026-12-03-sweep-fixtures-fail-loud.md]
---

# The sweep's six fixes from wave 55's close on the second PC

Source: a chore agent (claude-sonnet-5-5) for the coordinator, from the finding `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md` (its Next lists six task lines, none built; T481 touches only the a11y ceiling; T467's follow-ups name the `-EmuLimitGB 16` and `rainier-dem-small.pmtiles` items without fixing them).

The sweep on the second PC (label `dorje-pc`) hit faults the finding traced to `tools/sweep.ps1`: it does not copy `rainier-dem-small.pmtiles` (add it to `$optionalPacks`, copied when present with no warning); the Mont Blanc drive fixture is missing so the `features` step drives on Rainier (build the `montblanc-outdoors` and `montblanc-dem` pair and the graph into the main checkout's `out/`, or fail the step when `driveFixtureMissing` is set on a closing sweep; the owner picks); `two-maps` peaks near 14 GB, so default `-EmuLimitGB` to 16 for `dorje-pc` beside the startup budget's per-PC lookup (T454); the `a11y` part needs 2400 s there, or the 86 screens split in two; a `network` or `features` LAN sync failure should log the host's addresses, adapter state and one `adb shell ping`/`curl` to the server URL, then retry once (serving on `10.0.2.2` removes the dependency); and an ANR or "keeps stopping" system dialog should be dismissed before each part and recorded as a note, not a red. Not a change to the app.

Plan: one Sonnet-class pass in `tools/sweep.ps1` (the owner, 2026-12-11: the closing sweep fails when the Mont Blanc drive fixture is missing; the pair is built once per PC by hand). T441 finds the files and says when it cannot; this makes a closing sweep fail with `driveFixtureMissing`. With it the five settled fixes: `rainier-dem-small.pmtiles` in `$optionalPacks` (about line 1313), `-EmuLimitGB` 16 for the second PC beside T454's per-PC lookup, the `a11y` ceiling 2400 s there, the LAN sync diagnostics plus one retry, an ANR dialog dismissed before each part. A line in `docs/reference/machines.md` on building the pair.
