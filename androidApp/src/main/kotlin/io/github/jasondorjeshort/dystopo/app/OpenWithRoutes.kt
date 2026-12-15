package io.github.jasondorjeshort.dystopo.app

/**
 * T505, debug builds: what Open with Dystopo ([OpenWith]) did with the last file another app handed over, registered with one
 * line in [Routes]. The files themselves arrive the way a user's do: `adb shell am start -a android.intent.action.VIEW -t
 * application/gpx+xml -d content://media/external/downloads/<id> -n <package>/<activity>`, or `-a android.intent.action.SEND`
 * with `--eu android.intent.extra.STREAM <content uri>` (the shell grants its read; `docs/reference/android-debug-routes.md`).
 *
 * `GET /openwith`:
 * - `count`: the files handled since the process started (an intent counts once: not again from Recents or a recreated activity).
 * - `last`: the last one's `n`, `action` (`view` or `send`), `type` (the intent's), `name` and `size` (the provider's display
 *   name and size; null where it says none), `kind` (`gpx`, `pack`, `unsupported`, or `unreadable` when the stream would not
 *   open), `by` (what told the kind: `content`, the first bytes; `name`, the extension; `type`; `none`), `line` (what the
 *   screen said in a toast; null when the route's card or the Offline maps list says it), `at` (epoch ms), and per kind:
 *   a GPX's `result` (the Routes list import's own, `GET /route/import` `last`: `imported`, `names`, `message`, or `tracks`,
 *   or `error`); a pack's `import` (`started`); `error` for an unreadable or empty intent.
 * - `packImport`: while `last` is a pack, the import's state (`GET /packs/import`: `state` `copying`, `verifying`, `done` with
 *   `name`, or `failed` with `error`; `bytesDone`, `bytesTotal`).
 * - `importLine`: the Offline maps list's import line now ("Importing <file>: 3 of 9 MB", "Imported <name>", "Import failed: ...").
 * - `offlineMapsOpen`: the Offline maps list is up.
 */
object OpenWithRoutes {
    fun handle(@Suppress("UNUSED_PARAMETER") app: DystopoApp, r: Request): Response? {
        if (r.path != "/openwith") return null
        if (r.method != "GET") return Response.json(mapOf("error" to "GET /openwith"), 405)
        return Response.json(OpenWith.json())
    }
}
