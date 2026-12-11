---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md]
---

# Handwriting a place name into the search box with the pen

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

Writing on the search box with a stylus enters text, through Android 14's built-in stylus handwriting for text fields (no vendor SDK); check whether the Compose text field the search box uses (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/search/SearchOverlay.kt`) has it on already or needs it enabled. Small.
