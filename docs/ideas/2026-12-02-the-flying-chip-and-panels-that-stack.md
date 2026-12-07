---
date: 2026-12-02
kind: bug
related: []
---

# The activity chip opens the recording panel, and stacked panels show that they scroll

The owner, 2026-12-02: "When I have my track running I see just the one word 'flying' as a button ... I have to press the button twice to get the recording info to pop up." And: "Opening too many things at once can cause spacing problems. Recording a track and bringing up details on a second track becomes confusing. You get a secretly scrollable window without much clarity."

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: the chip is `activity/ActivityChip.kt`; while recording a tap unfolds the track bar and opens the activity picker (`ActivityPicker.openForMode`), which stacks above the recording panel and pushes it into a silent `verticalScroll` (`TrackControls.kt`); a second tap closes the picker; the recording info's real entry is the red distance chip. The picked track's card is laid out by a separate rule and shrinks its chart.

Wanted (one small pass): while recording, the chip opens the recording panel with its activity line (`ActivityLine` exists there); perhaps "Activity: Flying" as the chip's text; a fade or edge mark on anything that scrolls; the recording panel folds to one line while a picked track's card is open. Confirm the double press on an emulator first.

Plan: one implementer (Opus-class), built in alpha and shown with screenshots and new strings (ADR 0031). Confirm the
double press on an emulator while recording (`ActivityChip.kt` `clickable` calls `ActivityPicker.openForMode`; the
recording panel is in `TrackControls.kt`). Then: while recording, a tap on the chip opens the recording panel with its
`ActivityLine`, the picker stays one tap deeper (a change-activity control on that line); the chip text reads "Activity:
Flying" if it fits at font scale 2.0; any `verticalScroll` panel shows a fade or edge mark when content is hidden; the
recording panel folds to one line while a picked track's card is open. Verify: Compose/debug-route state checks, and
screenshots at default and font scale 2.0 with a recording plus a picked track open. Out of scope: redesigning the track
bar. No board task overlaps (T470 is the Settings screen).
