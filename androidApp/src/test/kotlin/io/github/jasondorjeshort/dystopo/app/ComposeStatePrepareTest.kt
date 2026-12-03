package io.github.jasondorjeshort.dystopo.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T240 (T226's follow-up), T440: Compose state held in an `object` is made when the object is first touched, by whichever
 * thread touches it; made on a thread outside any snapshot while a composition's snapshot is open, a plain
 * `mutableStateOf` cannot be read in that composition ("Reading a state that was created after the snapshot was taken";
 * finding 2026-12-02-updater-state-read-before-it-exists-crashes-a-cold-start, `docs/reference/android-app.md`, The UI
 * thread and the watchdog). Until T440 this test asked that each such object be prepared from `onCreate`; it counted a
 * name written there, so `Updater.start` inside the launch's `updater` stage (a worker, after the first frame) passed, and
 * crashed a cold start. Since T440 every such state is made by [objectStateOf] and its siblings ([visibleToEverySnapshot]),
 * readable from every snapshot whatever thread made it. This test reads the app's sources for every named `object` (or companion object) whose
 * top level (outside every function and nested block) calls `mutableStateOf` or a sibling (`mutableIntStateOf`,
 * `mutableStateListOf`, `derivedStateOf`, ...) and fails on each. A regex read, not a parse: the checks that the read
 * found what it expects name the pattern they could not find.
 */
class ComposeStatePrepareTest {
    private val root = File("..")
    private val mainDir = File(root, "androidApp/src/main/kotlin")

    private fun rel(f: File): String = f.relativeTo(root).invariantSeparatorsPath

    private val sources: List<File> by lazy { mainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.sortedBy { it.path }.toList() }

    @Test
    fun everyObjectsComposeStateIsVisibleToEverySnapshot() {
        val plain = ArrayList<String>()
        var safe = 0
        val unbalanced = ArrayList<String>()
        for (f in sources) {
            val scan = scan(f.readText())
            plain += scan.plain.map { "${rel(f)}:${it.line} object ${it.name}" }
            safe += scan.safe.size
            if (scan.unbalanced) unbalanced += rel(f)
        }
        assertEquals(emptyList(), unbalanced, "the braces of these files did not balance after strings and comments were blanked: has the reader's string handling failed?")
        assertTrue(safe > 15, "expected to find the app's objects holding Compose state by objectStateOf (found $safe): has the pattern `object Name { ... objectStateOf` changed?")
        assertEquals(
            emptyList(), plain,
            "these objects make Compose state with a plain mutableStateOf (or a sibling) at their top level; made by a thread outside " +
                "any snapshot while a composition's snapshot is open, it throws when that composition reads it (T440). Use objectStateOf, " +
                "objectIntStateOf, objectStateMapOf (app/ObjectState.kt; add a sibling there if one is missing)",
        )
    }

    @Test
    fun theReaderFindsObjectsAndTheirStates() {
        val src = """
            package p
            // object Commented { val a = mutableStateOf(1) }
            object Plain { val n = 1; fun f() { val x = mutableStateOf(2) } }
            object Holds { val s = "}{ object Fake" ; var a by mutableStateOf(0) }
            object Derived { val d: Int by derivedStateOf { 1 } }
            object Safe { var a by objectStateOf(0); val m = objectStateMapOf<String, Int>() }
            class K(val a: Int) { var b by mutableStateOf(0) }
            fun top() { }
            class Owner { companion object { var c by mutableStateOf(0) } }
        """.trimIndent()
        val s = scan(src)
        assertEquals(listOf("Holds", "Derived", "Owner"), s.plain.map { it.name })
        assertEquals(listOf(4, 5, 9), s.plain.map { it.line })
        assertEquals(listOf("Safe"), s.safe.map { it.name })
        assertEquals(false, s.unbalanced)
    }

    private class Found(val name: String, val line: Int)
    private class Scan(val plain: List<Found>, val safe: List<Found>, val unbalanced: Boolean)

    private class Frame(val name: String?, val kind: String?, val line: Int) {
        val own = StringBuilder()
    }

    private fun scan(raw: String): Scan {
        val s = Blanker(raw).run()
        val stack = ArrayList<Frame>()
        stack += Frame(null, null, 1)
        val plain = ArrayList<Found>()
        val safe = ArrayList<Found>()
        var line = 1
        var boundary = -1
        var unbalanced = false
        fun owner(): String? = stack.lastOrNull { it.name != null }?.name
        for (i in s.indices) {
            val c = s[i]
            when (c) {
                '{' -> {
                    val header = s.substring(boundary + 1, i)
                    var name: String? = null
                    var kind: String? = null
                    DECL.findAll(header).lastOrNull()?.let { m ->
                        var rest = header.substring(m.range.last + 1)
                        while (true) {
                            val n = rest.replace(PARENS, " ")
                            if (n == rest) break
                            rest = n
                        }
                        if (!BAD_AFTER.containsMatchIn(rest)) {
                            val k = m.groupValues[1]
                            if (k.startsWith("companion")) { name = owner(); kind = "companion" } else { name = m.groupValues[2].ifEmpty { null }; kind = k }
                        }
                    }
                    stack += Frame(name, kind, line)
                    boundary = i
                }
                '}' -> {
                    if (stack.size == 1) {
                        unbalanced = true
                    } else {
                        val f = stack.removeAt(stack.size - 1)
                        if ((f.kind == "object" || f.kind == "companion") && f.name != null && STATE.containsMatchIn(f.own)) plain += Found(f.name, f.line)
                        if ((f.kind == "object" || f.kind == "companion") && f.name != null && SAFE_STATE.containsMatchIn(f.own)) safe += Found(f.name, f.line)
                    }
                    boundary = i
                }
                ';' -> boundary = i
                '\n' -> line++
            }
            if (c != '{' && c != '}') stack.last().own.append(c)
        }
        if (stack.size != 1) unbalanced = true
        return Scan(plain, safe, unbalanced)
    }

    /** A Kotlin source with comments and the insides of string and character literals replaced by spaces (newlines kept). */
    private class Blanker(val src: String) {
        val out = StringBuilder(src.length)
        var i = 0

        fun at(k: Int) = if (i + k < src.length) src[i + k] else '\u0000'
        fun blank() { out.append(if (src[i] == '\n') '\n' else ' '); i++ }
        fun keep() { out.append(src[i]); i++ }

        fun run(): String { code(false); return out.toString() }

        fun code(inTemplate: Boolean) {
            var depth = 0
            while (i < src.length) {
                val c = src[i]
                when {
                    c == '/' && at(1) == '/' -> while (i < src.length && src[i] != '\n') blank()
                    c == '/' && at(1) == '*' -> {
                        blank(); blank()
                        while (i < src.length && !(src[i] == '*' && at(1) == '/')) blank()
                        if (i < src.length) { blank(); blank() }
                    }
                    src.startsWith("\"\"\"", i) -> { repeat(3) { keep() }; string("\"\"\"", raw = true) }
                    c == '"' -> { keep(); string("\"", raw = false) }
                    c == '\'' -> {
                        keep()
                        if (at(0) == '\\') { blank(); blank() }
                        while (i < src.length && src[i] != '\'' && src[i] != '\n') blank()
                        if (i < src.length && src[i] == '\'') keep()
                    }
                    c == '{' -> { depth++; keep() }
                    c == '}' -> {
                        if (inTemplate && depth == 0) { blank(); return }
                        depth--; keep()
                    }
                    else -> keep()
                }
            }
        }

        fun string(delim: String, raw: Boolean) {
            while (i < src.length) {
                if (src.startsWith(delim, i)) { repeat(delim.length) { keep() }; return }
                val c = src[i]
                if (c == '\n' && !raw) return
                if (!raw && c == '\\') { blank(); if (i < src.length) blank(); continue }
                if (c == '$' && at(1) == '{') { blank(); blank(); code(inTemplate = true); continue }
                blank()
            }
        }
    }

    private companion object {
        val STATE = Regex("""\b(?:mutableStateOf|mutableIntStateOf|mutableLongStateOf|mutableFloatStateOf|mutableDoubleStateOf|mutableStateListOf|mutableStateMapOf|mutableStateSetOf|derivedStateOf)\b""")
        val SAFE_STATE = Regex("""\b(?:objectStateOf|objectIntStateOf|objectStateMapOf)\b""")
        val DECL = Regex("""\b(companion\s+object|object|class|interface)\b\s*(\w*)""")
        val BAD_AFTER = Regex("""\b(fun|val|var|class|object|interface|import|typealias)\b|[=;]""")
        val PARENS = Regex("""\([^()]*\)""")
    }
}
