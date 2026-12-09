package io.github.jasondorjeshort.dystopo.app.map

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.SettingsRegistryTest
import io.github.jasondorjeshort.dystopo.app.SettingsRoutes
import io.github.jasondorjeshort.dystopo.app.help.HelpRegistry
import io.github.jasondorjeshort.dystopo.app.map.VolumeKeyZoom.Front
import io.github.jasondorjeshort.dystopo.app.map.VolumeKeyZoom.KEYCODE_VOLUME_DOWN
import io.github.jasondorjeshort.dystopo.app.map.VolumeKeyZoom.KEYCODE_VOLUME_UP
import io.github.jasondorjeshort.dystopo.app.map.VolumeKeyZoom.Why
import io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup
import io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout
import io.github.jasondorjeshort.dystopo.app.settings.SettingsRow
import io.github.jasondorjeshort.dystopo.app.sync.SettingsSync
import io.github.jasondorjeshort.dystopo.horizon.SkyView
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T471: the volume keys zoom the map only with the setting on and the map in front (no sky view, no Settings, no sheet);
 * a held key's repeats add a level each from where the last ease was going, within the map's zooms; the setting is a
 * synced row of the Map page, off by default, with its help.
 */
class VolumeKeyZoomTest {
    private val map = Front(SkyView.MAP, settingsOpen = false, sheetOpen = false)

    @Test
    fun withTheSettingOnAndTheMapInFrontUpZoomsInAndDownOut() {
        assertEquals(VolumeKeyZoom.Decision(1, Why.ZOOM), VolumeKeyZoom.decide(true, KEYCODE_VOLUME_UP, map))
        assertEquals(VolumeKeyZoom.Decision(-1, Why.ZOOM), VolumeKeyZoom.decide(true, KEYCODE_VOLUME_DOWN, map))
        assertEquals(android.view.KeyEvent.KEYCODE_VOLUME_UP, KEYCODE_VOLUME_UP)
        assertEquals(android.view.KeyEvent.KEYCODE_VOLUME_DOWN, KEYCODE_VOLUME_DOWN)
    }

    @Test
    fun withTheSettingOffTheKeysAreTheSystems() {
        for (k in listOf(KEYCODE_VOLUME_UP, KEYCODE_VOLUME_DOWN)) assertEquals(VolumeKeyZoom.Decision(0, Why.OFF), VolumeKeyZoom.decide(false, k, map))
    }

    @Test
    fun aSkyViewInFrontLeavesTheKeysToTheSystem() {
        for (v in listOf(SkyView.HORIZON, SkyView.PANORAMA, SkyView.LIST)) for (k in listOf(KEYCODE_VOLUME_UP, KEYCODE_VOLUME_DOWN)) {
            assertEquals(VolumeKeyZoom.Decision(0, Why.SKY_VIEW), VolumeKeyZoom.decide(true, k, Front(v, settingsOpen = false, sheetOpen = false)), "$v")
        }
        // Settings opened over a sky view: still the sky view's (the map is not in front either way).
        assertEquals(Why.SKY_VIEW, VolumeKeyZoom.decide(true, KEYCODE_VOLUME_UP, Front(SkyView.PANORAMA, settingsOpen = true, sheetOpen = false)).why)
    }

    @Test
    fun settingsOpenLeavesTheKeysToTheSystem() {
        for (k in listOf(KEYCODE_VOLUME_UP, KEYCODE_VOLUME_DOWN)) {
            assertEquals(VolumeKeyZoom.Decision(0, Why.SETTINGS), VolumeKeyZoom.decide(true, k, Front(SkyView.MAP, settingsOpen = true, sheetOpen = false)))
        }
    }

    @Test
    fun aSheetOpenLeavesTheKeysToTheSystem() {
        for (k in listOf(KEYCODE_VOLUME_UP, KEYCODE_VOLUME_DOWN)) {
            assertEquals(VolumeKeyZoom.Decision(0, Why.SHEET), VolumeKeyZoom.decide(true, k, Front(SkyView.MAP, settingsOpen = false, sheetOpen = true)))
        }
    }

    @Test
    fun otherKeysAreNeverOurs() {
        for (k in listOf(android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent.KEYCODE_VOLUME_MUTE, android.view.KeyEvent.KEYCODE_ENTER)) {
            assertEquals(VolumeKeyZoom.Decision(0, Why.NOT_VOLUME), VolumeKeyZoom.decide(true, k, map), "$k")
        }
    }

    @Test
    fun aHeldKeyAddsALevelEachFromWhereTheLastEaseWasGoing() {
        assertEquals(14.4, VolumeKeyZoom.target(13.4, null, 1, 1.0, 18.0), 1e-9)
        assertEquals(12.4, VolumeKeyZoom.target(13.4, null, -1, 1.0, 18.0), 1e-9)
        // A repeat while the first ease is halfway (the camera at 13.9, going to 14.4) goes to 15.4, not 14.9.
        assertEquals(15.4, VolumeKeyZoom.target(13.9, 14.4, 1, 1.0, 18.0), 1e-9)
        assertEquals(13.4, VolumeKeyZoom.target(13.9, 14.4, -1, 1.0, 18.0), 1e-9)
        // Within the map's zooms.
        assertEquals(18.0, VolumeKeyZoom.target(17.6, null, 1, 1.0, 18.0), 1e-9)
        assertEquals(18.0, VolumeKeyZoom.target(18.0, 18.0, 1, 1.0, 18.0), 1e-9)
        assertEquals(1.0, VolumeKeyZoom.target(1.5, null, -1, 1.0, 18.0), 1e-9)
        assertEquals(300, VolumeKeyZoom.EASE_MS)
    }

    @Test
    fun theSettingIsASyncedMapRowOffByDefaultWithItsHelp() {
        AppSettings.load(SettingsRegistryTest.FakePrefs(mapOf("server" to "")))
        assertFalse(AppSettings.VOLUME_KEYS_ZOOM.value, "off by default: an opt-in that takes over system keys")
        assertEquals(false, AppSettings.json()["volumeKeysZoom"])
        assertTrue(AppSettings.VOLUME_KEYS_ZOOM.synced)
        assertTrue(AppSettings.KEY_VOLUME_KEYS_ZOOM in SettingsRoutes.KEYS)
        assertEquals("off", SettingsSync.current()["app.volumeKeysZoom"])
        assertEquals(true, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("volumeKeysZoom" to "1")))[AppSettings.VOLUME_KEYS_ZOOM])
        assertTrue(assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("volumeKeysZoom" to "maybe"))).message.contains("volumeKeysZoom"))
        val plan = SettingsSync.plan(mapOf("app.volumeKeysZoom" to "on"), emptyMap(), SettingsRoutes.KEYS)
        assertEquals(true, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(plan.params))[AppSettings.VOLUME_KEYS_ZOOM])
        assertEquals(SettingsRow.VOLUME_KEYS_ZOOM, SettingsLayout.rows(SettingsGroup.MAP).last())
        assertEquals("Volume keys zoom the map", SettingsRow.VOLUME_KEYS_ZOOM.label)
        assertEquals(AppSettings.KEY_VOLUME_KEYS_ZOOM, SettingsRow.VOLUME_KEYS_ZOOM.id)
        assertTrue("volume keys" in SettingsGroup.MAP.summary, SettingsGroup.MAP.summary)
        val help = HelpRegistry.byKey("settings.volumeKeysZoom")!!
        assertEquals("Settings › Map options › Volume keys zoom the map", help.placed)
        val text = help.text(ContourUnits.FEET)
        for (w in listOf("Horizon, Panorama or List", "spoken directions", "volume panel", "another view")) assertTrue(w in text, "$w: $text")
    }
}
