package io.github.jasondorjeshort.dystopo.app.launch

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T612: the list of classes loaded ahead follows what the `online` and `tiles` stages make. A source read, as [LaunchBindingsTest]. */
class LaunchClassesTest {
    private val mainDir = File("src/main/kotlin")
    private val app = File(mainDir, "io/github/jasondorjeshort/dystopo/app")

    /** The names of the app's own top-level classes. */
    private val ours: Set<String> by lazy {
        val top = Regex("""(?m)^(?:internal |open |abstract |data )*class (\w+)""")
        mainDir.walkTopDown().filter { it.extension == "kt" }.flatMap { f -> top.findAll(f.readText()).map { it.groupValues[1] } }.toSet()
    }

    /** A property made as the object is made: `val x = Foo(`, `val x: Foo = a.b.Foo(`, `val x = Foo.of(`. */
    private val made = Regex("""(?m)^    (?:@Volatile )?(?:private |internal |override )*va[lr] \w+(?:: [\w.<>?, ]+)? = (?:[a-z]\w*\.)*([A-Z]\w+)(?:\.of)?\(""")

    private fun madeIn(file: String, after: String): Set<String> {
        val text = File(app, file).readText()
        assertTrue(after in text, "$file has no '$after'")
        return made.findAll(text.substringAfter(after)).map { it.groupValues[1] }.filter { it in ours }.toSet()
    }

    @Test fun everyClassThatTheStagesMakeIsLoadedAhead() {
        val online = madeIn("online/OnlineService.kt", "class OnlineService private constructor(")
        val tiles = madeIn("TileService.kt", "\nclass TileService(")
        assertTrue(online.size >= 6 && tiles.size >= 9, "the read found $online and $tiles: has the shape of the sources changed?")
        val ahead = (LaunchClasses.online() + LaunchClasses.tiles()).map { it.simpleName }.toSet()
        assertEquals(emptySet(), online + tiles - ahead, "made by a stage and not in LaunchClasses")
    }

    @Test fun nothingIsLoadedAheadThatTheStagesDoNotName() {
        val text = listOf("online/OnlineService.kt", "TileService.kt").joinToString("\n") { File(app, it).readText() }
        val stale = (LaunchClasses.online() + LaunchClasses.tiles()).map { it.simpleName }.filterNot { Regex("""\b$it\b""").containsMatchIn(text) }
        assertEquals(emptyList(), stale, "in LaunchClasses, and neither stage's source names it")
    }

    @Test fun loadingThemTellsWhenItWasDone() {
        LaunchClasses.load()
        assertEquals(LaunchClasses.online().size + LaunchClasses.tiles().size, LaunchClasses.loaded)
        assertTrue(LaunchClasses.to >= LaunchClasses.from && LaunchClasses.from != 0L)
        assertNull(LaunchClasses.failure)
    }
}
