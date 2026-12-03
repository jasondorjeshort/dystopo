package io.github.jasondorjeshort.dystopo.app.update

import androidx.compose.runtime.snapshots.Snapshot
import java.lang.reflect.InvocationTargetException
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * T440: the cold start of finding 2026-12-02-updater-state-read-before-it-exists-crashes-a-cold-start. The launch's
 * `updater` stage makes [Updater] on its own thread (`launch-updater`, outside any snapshot) while the map's composition,
 * in a snapshot taken a moment before, evaluates the update offer ([offerShown]), which reads [Updater.started]. Before
 * T440 that read threw "Reading a state that was created after the snapshot was taken".
 *
 * [Updater] is an `object`, made once per class loader, and other tests in this JVM touch it first; so the app's classes
 * are loaded afresh here ([FreshAppClasses]: the app's own package child-first, Compose and Kotlin shared), and the
 * object is first touched on another thread after the stand-in composition's snapshot was taken, as on the device.
 */
class UpdaterColdStartTest {
    private class FreshAppClasses(parent: ClassLoader) : ClassLoader(parent) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (!name.startsWith("io.github.jasondorjeshort.dystopo.app.")) return super.loadClass(name, resolve)
            synchronized(this) {
                findLoadedClass(name)?.let { return it }
                val bytes = parent.getResourceAsStream(name.replace('.', '/') + ".class")?.use { it.readBytes() }
                    ?: return super.loadClass(name, resolve)
                return defineClass(name, bytes, 0, bytes.size)
            }
        }
    }

    private fun Any.read(getter: String): Any? = try {
        javaClass.getMethod(getter).invoke(this)
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }

    @Test
    fun theOfferReadsAnUpdaterMadeOnTheLaunchThreadAfterTheCompositionsSnapshot() {
        val loader = FreshAppClasses(javaClass.classLoader!!)
        val updaterClass = Class.forName("io.github.jasondorjeshort.dystopo.app.update.Updater", false, loader)
        val overlayKt = Class.forName("io.github.jasondorjeshort.dystopo.app.update.UpdateOverlayKt", false, loader)
        val composition = Snapshot.takeMutableSnapshot()
        try {
            var updater: Any? = null
            thread(name = "launch-updater") { updater = updaterClass.getField("INSTANCE").get(null) }.join()
            val u = updater!!
            composition.enter {
                assertEquals(false, u.read("getStarted"))
                assertEquals(false, u.read("getFoldOpen"))
                assertEquals(null, u.read("getAcknowledgedTag"))
                assertEquals(false, u.read("getWaitingForNavigation"))
                u.read("getState")
                val shown = try {
                    overlayKt.getMethod("offerShown", Boolean::class.javaPrimitiveType).invoke(null, false) as Boolean
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
                assertFalse(shown, "nothing is offered before the start")
            }
        } finally {
            composition.dispose()
        }
    }
}
