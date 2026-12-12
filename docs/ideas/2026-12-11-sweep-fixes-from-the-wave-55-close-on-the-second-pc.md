---
date: 2026-12-11
kind: chore
related: [../findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md, 2026-12-03-sweep-fixtures-fail-loud.md]
---

# The sweep's six fixes from wave 55's close on the second PC

Source: a chore agent (claude-sonnet-5-5) for the coordinator, from the finding `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md` (its Next lists six task lines, none built; T481 touches only the a11y ceiling; T467's follow-ups name the `-EmuLimitGB 16` and `rainier-dem-small.pmtiles` items without fixing them).

The sweep on the second PC (label `dorje-pc`) hit faults the finding traced to `tools/sweep.ps1`: it does not copy `rainier-dem-small.pmtiles` (add it to `$optionalPacks`, copied when present with no warning); the Mont Blanc drive fixture is missing so the `features` step drives on Rainier (build the `montblanc-outdoors` and `montblanc-dem` pair and the graph into the main checkout's `out/`, or fail the step when `driveFixtureMissing` is set on a closing sweep; the owner picks); `two-maps` peaks near 14 GB, so default `-EmuLimitGB` to 16 for `dorje-pc` beside the startup budget's per-PC lookup (T454); the `a11y` part needs 2400 s there, or the 86 screens split in two; a `network` or `features` LAN sync failure should log the host's addresses, adapter state and one `adb shell ping`/`curl` to the server URL, then retry once (serving on `10.0.2.2` removes the dependency); and an ANR or "keeps stopping" system dialog should be dismissed before each part and recorded as a note, not a red. Not a change to the app.

Question: for the Mont Blanc drive fixture missing on the second PC, should the sweep build the `montblanc-outdoors` and `montblanc-dem` pair and its graph into the main checkout's `out/`, or fail the closing sweep with `driveFixtureMissing`? Recommendation: fail a closing sweep (a sweep that silently drives Rainier tested nothing it claims), and let the owner build the files once by hand; the other five fixes are settled and become one Plan once this is answered: add `rainier-dem-small.pmtiles` to `$optionalPacks` in `tools/sweep.ps1` (about line 1313), default `-EmuLimitGB` (line 442, now 12) to 16 for the second PC beside T454's per-PC lookup, the `a11y` ceiling 2400 s there, the LAN sync diagnostics plus one retry, and dismissing an ANR dialog before each part. T441 already looks for the montblanc files in the main checkout's `out\`, so what is missing is the files, not the search.
Options: (a) fail the closing sweep, owner builds the pair once; (b) the sweep builds the pair itself (a long tilebuild step); (c) keep the warning, no change.
Answer: as recommended: the closing sweep fails when the Mont Blanc drive fixture is missing; the pair is built once per PC (the owner, 2026-12-11).
