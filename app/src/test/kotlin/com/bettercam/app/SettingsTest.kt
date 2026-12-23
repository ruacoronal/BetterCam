package com.bettercam.app

import com.bettercam.app.data.AppSettings
import com.bettercam.app.data.CameraMode
import com.bettercam.app.data.json
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTest {
    private val s = AppSettings.serializer()

    @Test fun `settings survive a round trip`() {
        val a = AppSettings(mode = CameraMode.PRO, tone = -0.4f, videoFps = 60, jpegQuality = 100)
        assertEquals(a, json.decodeFromString(s, json.encodeToString(s, a)))
    }

    @Test fun `settings from another version still load`() =
        assertEquals(AppSettings(videoFps = 60), json.decodeFromString(s, """{"videoFps":60,"mode":"HOLOGRAM","gone":true}"""))
}
