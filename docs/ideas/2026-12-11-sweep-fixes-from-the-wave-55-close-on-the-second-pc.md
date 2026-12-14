---
date: 2026-12-11
kind: chore
related: [../findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md, 2026-12-03-sweep-fixtures-fail-loud.md]
---

# The sweep's six fixes from wave 55's close on the second PC

Source: a chore agent (claude-sonnet-5-5) for the coordinator, from the finding `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md` (its Next lists six task lines, none built; T481 touches only the a11y ceiling; T467's follow-ups name the `-EmuLimitGB 16` and `rainier-dem-small.pmtiles` items without fixing them).

The sweep on the second PC (label `dorje-pc`) hit faults the finding traced to `tools/sweep.ps1`: it does not copy `rainier-dem-small.pmtiles` (add it to `$optionalPacks`, copied when present with no warning); the Mont Blanc drive fixture is missing so the `features` step drives on Rainier (build the `montblanc-outdoors` and `montblanc-dem` pair and the graph into the main checkout's `out/`, or fail the step when `driveFixtureMissing` is set on a closing sweep; the owner picks); (struck by T492, superseded: the `-EmuLimitGB` 16 default for `two-maps`, now the guard's headroom stop and the reboot between collectors, and the `a11y` ceiling of 2400 s there, which T481 set); a `network` or `features` LAN sync failure should log the host's addresses, adapter state and one `adb shell ping`/`curl` to the server URL, then retry once (serving on `10.0.2.2` removes the dependency); and an ANR or "keeps stopping" system dialog should be dismissed before each part and recorded as a note, not a red. Not a change to the app.

Plan: one Sonnet-class pass in `tools/sweep.ps1` (the owner, 2026-12-11: the closing sweep fails when the Mont Blanc drive fixture is missing; the pair is built once per PC by hand). T441 finds the files and says when it cannot; this makes a closing sweep fail with `driveFixtureMissing`. With it the three settled fixes left (T492 struck the `-EmuLimitGB` and `a11y` ceiling items, superseded): `rainier-dem-small.pmtiles` in `$optionalPacks` (about line 1313), the LAN sync diagnostics plus one retry, an ANR dialog dismissed before each part. A line in `docs/reference/machines.md` on building the pair.
