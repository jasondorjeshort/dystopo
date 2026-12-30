// Dystopo for Android (phase 1 shell, T10): MapLibre over a local region pack, with contour tiles
// generated on the device by the shared module, and a loopback tile server that also carries the
// debug endpoints in debug builds. Only included when an Android SDK is installed (settings.gradle.kts).
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// T612: the measuring build, for cold starts as users have them (tools/android-cold-start.py): the release's settings with the
// debug routes on. It is there only when a task of the call names it (:androidApp:assembleMeasure), it is an app of its own signed
// with the debug key, and a call that also makes a release, or gives a release's version, is refused: nothing of it can be published.
val measuring = gradle.startParameter.taskNames.any { it.contains("Measure") }
if (measuring && (project.hasProperty("dystopoVersion") || gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) })) {
    throw GradleException("the measuring build is never part of a release: build it alone, without a version")
}

android {
    namespace = "io.github.jasondorjeshort.dystopo.app"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "io.github.jasondorjeshort.dystopo"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.compileSdk.get().toInt()
        // The release workflow passes the tag: -PdystopoVersion=0.1.2-alpha -PdystopoVersionCode=<commit count>.
        // Local builds are "0.1.0-dev" with code 1; a phone updates only to a higher or equal code.
        versionCode = (project.findProperty("dystopoVersionCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("dystopoVersion") as String?) ?: "0.1.0-dev"
        // Loopback port of the tile server (and, in debug builds, the debug endpoints).
        buildConfigField("int", "SERVER_PORT", "8686")
        manifestPlaceholders["appLabel"] = "@string/app_name"
    }

    // T55: the release key comes from tools/release.properties (gitignored, like tools/release.keystore; the
    // keytool command and the file's four keys are in docs/reference/android-release.md). Without it, release builds are
    // signed with the debug key so `assembleRelease` still gives an installable APK on any machine.
    val releaseProps = rootProject.file("tools/release.properties").takeIf { it.isFile }?.let { f ->
        Properties().apply { f.inputStream().use { load(it) } }
    }
    signingConfigs {
        if (releaseProps != null) {
            create("release") {
                storeFile = rootProject.file(releaseProps.getProperty("storeFile", "tools/release.keystore"))
                storePassword = releaseProps.getProperty("storePassword")
                keyAlias = releaseProps.getProperty("keyAlias", "dystopo")
                keyPassword = releaseProps.getProperty("keyPassword") ?: releaseProps.getProperty("storePassword")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "DEBUG_ENDPOINTS", "true")
            // T303: the debug build is its own app (io.github.jasondorjeshort.dystopo.debug, labelled "Dystopo debug"), so it
            // installs beside the release on one phone and never touches the release's data. Its tile server takes 8688, not
            // the release's 8686, so both can run at once (two apps cannot bind one loopback port). The scripts read both ids
            // from one place per language: tools/android_debug.py (Python) and tools/android-ids.ps1 (PowerShell).
            applicationIdSuffix = ".debug"
            buildConfigField("int", "SERVER_PORT", "8688")
            manifestPlaceholders["appLabel"] = "Dystopo debug"
        }
        release {
            buildConfigField("boolean", "DEBUG_ENDPOINTS", "false")
            // R8 in full mode (the AGP 8 default; gradle.properties does not turn it off). Keep rules and why: proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        if (measuring) create("measure") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".measure"
            buildConfigField("boolean", "DEBUG_ENDPOINTS", "true")
            buildConfigField("int", "SERVER_PORT", "8690") // beside the release's 8686 and the debug build's 8688
            manifestPlaceholders["appLabel"] = "Dystopo measure"
        }
    }

    // T55: one APK per ABI (what a phone needs: MapLibre's native library is about 13 MB per ABI) plus a
    // universal APK with all four. `assembleRelease` writes androidApp-<abi>-release.apk and androidApp-universal-release.apk.
    // Splits cannot be set per build type, so they are on only when the build asks for a release task: debug
    // builds keep the single androidApp-debug.apk that android-emu.ps1 and CI install. (Building debug and
    // release in one Gradle invocation splits debug too.)
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = true
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/*.version", "kotlin/**", "DebugProbesKt.bin")
    }

    lint {
        // Lint runs in `check`; keep it to real errors so the JVM-first workflow stays fast and green.
        abortOnError = true
        checkReleaseBuilds = false
        disable += setOf("PropertyEscape", "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

// T80: label glyphs and the marker sprite sheet are bundled in the APK (assets glyphs/ and sprites/, copied into the
// files dir on first start by firstrun/BundledAssets.kt), so an install never lacks labels or icons. The glyph PBFs
// (Noto Sans, SIL OFL 1.1) come from the shared download cache, fetched once from protomaps' basemaps-assets as
// tools/android-push-pack.ps1 does; the sprite sheet is drawn by `devtool sprite`. The fonts must equal
// MapLibreStyle.FONTS. Every range of the Basic Multilingual Plane is bundled, MapLibreStyle.GLYPH_RANGES among
// them: MapLibre asks for whatever range a label's characters fall in, and a range the fonts lack is a valid empty
// glyph PBF (an empty 200 makes MapLibre log "Failed to load glyph range" and the map never counts as loaded).
// BundledAssetsTest checks that every bundled file is a non-empty, parseable glyph PBF.
val glyphFonts = listOf("Noto Sans Regular", "Noto Sans Italic", "Noto Sans Medium")
val glyphRanges = (0 until 65536 step 256).map { "$it-${it + 255}" }

/** A valid glyph PBF with no glyphs: `glyphs { stacks { name, range } }`. Mirrors firstrun/EmptyGlyphs.kt. */
fun emptyGlyphPbf(font: String, range: String): ByteArray {
    fun field(tag: Int, bytes: ByteArray) = byteArrayOf(tag.toByte()) + varint(bytes.size) + bytes
    val stack = field(0x0A, font.toByteArray()) + field(0x12, range.toByteArray())
    return field(0x0A, stack)
}
fun varint(v: Int): ByteArray {
    val out = ArrayList<Byte>()
    var x = v
    while (x >= 0x80) { out += ((x and 0x7F) or 0x80).toByte(); x = x ushr 7 }
    out += x.toByte()
    return out.toByteArray()
}
// T264: the world overview (Natural Earth's water, country borders and country and city labels, z0 to z5, about 1.75 MB) is
// bundled as assets/world/world-outdoors.pmtiles and copied to the files dir on first start, off the main thread
// (firstrun/BundledAssets.kt, WorldOverview). The file is committed beside its recipe (tilebuild/PROFILE.md, "World
// overview"): ./gradlew :tilebuild:run --no-daemon --args="--natural-earth-only --profile outdoors --max-zoom 5
// --out tilebuild/world/world-outdoors.pmtiles". A rebuild changes the SHA-256 below on purpose, in the same commit.
val worldOverview = rootProject.file("tilebuild/world/world-outdoors.pmtiles")
val worldOverviewSha256 = "76883128a058f45065617154dd9c58c23b0e71d40d8370a9ee2524ce5a87187e"
val mapAssetsDir = layout.buildDirectory.dir("generated/mapAssets")
val bundleMapAssets by tasks.registering {
    group = "build"
    description = "Collects the label glyphs, draws the sprite sheet and adds the world overview into the APK's assets."
    dependsOn(":devtool:installDist")
    val out = mapAssetsDir
    val devtoolHome = rootProject.layout.projectDirectory.dir("devtool/build/install/devtool")
    val cacheRoot = (System.getenv("DYSTOPO_CACHE")?.takeIf { it.isNotBlank() }?.let { File(it) } ?: rootProject.file("cache"))
    val repoRoot = rootProject.projectDir
    inputs.property("fonts", glyphFonts)
    inputs.property("ranges", glyphRanges)
    inputs.files(fileTree(rootProject.file("shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/style")))
    val world = worldOverview
    val worldSha = worldOverviewSha256
    inputs.file(world)
    inputs.property("worldSha256", worldSha)
    outputs.dir(out)
    doLast {
        val root = out.get().asFile
        root.deleteRecursively()
        val pool = Executors.newFixedThreadPool(16)
        try {
            glyphFonts.flatMap { font -> glyphRanges.map { range -> font to range } }.map { (font, range) ->
                pool.submit(Callable<Unit> {
                    val cached = File(cacheRoot, "glyphs/$font/$range.pbf")
                    if (!cached.isFile || cached.length() == 0L) {
                        cached.parentFile.mkdirs()
                        // T87: a transient failure (a 5xx, a 429, a reset) is retried with backoff before the build fails.
                        var attempt = 0
                        var bytes: ByteArray
                        while (true) {
                            attempt++
                            val conn = URI("https", "protomaps.github.io", "/basemaps-assets/fonts/$font/$range.pbf", null).toURL().openConnection() as HttpURLConnection
                            conn.connectTimeout = 20_000
                            conn.readTimeout = 60_000
                            val got: ByteArray? = try {
                                when (val status = conn.responseCode) {
                                    200 -> conn.inputStream.use { it.readBytes() }
                                    404 -> ByteArray(0)
                                    429, in 500..599 -> if (attempt < 4) null else error("glyph range $font/$range: HTTP $status after $attempt attempts")
                                    else -> error("glyph range $font/$range: HTTP $status")
                                }
                            } catch (e: java.io.IOException) {
                                if (attempt < 4) null else throw e
                            } finally {
                                conn.disconnect()
                            }
                            if (got != null) { bytes = got; break }
                            Thread.sleep(2_000L shl attempt)
                        }
                        val tmp = File(cached.parentFile, "$range.pbf.${Thread.currentThread().id}.part")
                        tmp.writeBytes(if (bytes.isEmpty()) emptyGlyphPbf(font, range) else bytes)
                        check(tmp.renameTo(cached) || cached.isFile) { "could not store $cached" }
                    }
                    cached.copyTo(File(root, "glyphs/$font/$range.pbf"), overwrite = true)
                    Unit
                })
            }.forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        val windows = System.getProperty("os.name").startsWith("Windows")
        val script = devtoolHome.file(if (windows) "bin/devtool.bat" else "bin/devtool").asFile
        val sprites = File(root, "sprites")
        val proc = ProcessBuilder(script.absolutePath, "sprite", "--out", sprites.absolutePath)
            .directory(repoRoot).redirectErrorStream(true)
            .apply { environment()["JAVA_HOME"] = System.getProperty("java.home") }
            .start()
        val log = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { "devtool sprite failed: $log" }
        for (f in listOf("sprite.json", "sprite.png", "sprite@2x.json", "sprite@2x.png")) check(File(sprites, f).isFile) { "devtool sprite wrote no $f" }
        // T264: the world overview, checked against the hash recorded above.
        val sha = MessageDigest.getInstance("SHA-256").digest(world.readBytes()).joinToString("") { "%02x".format(it) }
        check(sha == worldSha) { "${world.path}: SHA-256 $sha, the build file records $worldSha (update it when the overview is rebuilt)" }
        world.copyTo(File(root, "world/world-outdoors.pmtiles"), overwrite = true)
    }
}
android.sourceSets.getByName("main").assets.srcDir(bundleMapAssets) // the task's output dir, with the task as its builder
// T302: the launch budget's ceilings and the emulator's medians, for Report a problem › Report recent stats (assets/launch-budget.json).
val bundleLaunchBudget by tasks.registering {
    val src = rootProject.file("tools/launch-budget.json")
    val out = layout.buildDirectory.dir("generated/launchBudget")
    inputs.file(src)
    outputs.dir(out)
    doLast { src.copyTo(File(out.get().asFile, "launch-budget.json"), overwrite = true) }
}
android.sourceSets.getByName("main").assets.srcDir(bundleLaunchBudget)
// T216: the attestation test root (ADR 0051) goes into debug builds only, so two debug phones share it for
// POST /identity/test-chain; release builds never hold it (ReleaseListsTest). The one committed copy is shared's test resource.
android.sourceSets.getByName("debug").assets.srcDir(rootProject.file("shared/src/jvmTest/resources/identity"))
tasks.withType<Test>().configureEach {
    dependsOn(bundleMapAssets)
    systemProperty("dystopo.mapAssets", mapAssetsDir.get().asFile.path) // BundledAssetsTest reads the bundled glyphs
    // T573a: a failure on CI says what it found, as devtool's do, and a slow test how long it took.
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStackTraces = false
    }
    afterTest(KotlinClosure2<TestDescriptor, TestResult, Unit>({ d, r ->
        val ms = r.endTime - r.startTime
        if (ms > 5_000) logger.lifecycle("slow test: ${d.className?.substringAfterLast('.')} > ${d.name}: $ms ms")
    }))
}
// Lint reads the asset dirs too.
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") || it.name.startsWith("generate") && it.name.endsWith("Assets") || it.name.contains("lint", ignoreCase = true) }
    .configureEach { dependsOn(bundleMapAssets, bundleLaunchBudget) } // T302: the launch budget too

kotlin {
    jvmToolchain(21)
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// T105: the app's own Kotlin compiles (debug and release main, not the tests) never go through the build cache. An entry
// whose META-INF/androidApp_debug.kotlin_module listed two file facades instead of all of them (145 bytes, a whole one
// is about 1.4 KB) sat in this machine's shared cache under main's sources; every worktree at that commit restored it,
// and the unit-test compile, which finds main's top-level functions through that file, failed with "Unresolved
// reference" on every internal top-level function the tests call (finding
// docs/findings/2026-10-14-debug-test-compile-loses-internal-after-cache-hit.md). Compiling instead costs about 21 s
// per variant on a fresh checkout (a cache hit took 0.5 s); incremental builds in a checkout are unchanged.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().matching { it.name == "compileDebugKotlin" || it.name == "compileReleaseKotlin" || it.name == "compileMeasureKotlin" }
    .configureEach { outputs.cacheIf("the module file of a restored entry can be partial (T105)") { false } }

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.maplibre.android)
    implementation(libs.okhttp) // T586: MapHttp.kt; what MapLibre brings, no new dependency
    implementation(libs.sqldelight.android.driver)
    // T156 (ADR 0046): interrupted area downloads resume through a WorkManager chain (areas/DownloadWorker.kt).
    implementation(libs.work.runtime)
    // T57: the QR scanner's camera frames and preview (CameraX, Apache-2.0); the QR decoding itself is ours
    // (share/QrDecoder.kt), not ML Kit. 1.5.x is the newest line for compile SDK 35: its AAR metadata asks
    // minCompileSdk 35, and 1.6 asks 36 (ADR 0083 item 1, T494).
    implementation("androidx.camera:camera-camera2:1.5.3")
    implementation("androidx.camera:camera-lifecycle:1.5.3")
    implementation("androidx.camera:camera-view:1.5.3")
    testImplementation(kotlin("test"))
    testImplementation(project(":serverlib")) // T583a: ServerPiecesTest joins the phone's ask for a routing piece to the server that answers it
}
