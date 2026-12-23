package com.bettercam.app

import com.bettercam.app.update.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    private val answer = """{"tag_name":"v1.10.0","name":"x","draft":false,"body":"New things","assets":[
        {"name":"BetterCam-1.10.0-universal.apk","size":4,"browser_download_url":"https://e/u","digest":"sha256:ab"},
        {"name":"BetterCam-1.10.0-armeabi-v7a.apk","size":3,"browser_download_url":"https://e/7","digest":null},
        {"name":"BetterCam-1.10.0-arm64-v8a.apk","size":2,"browser_download_url":"https://e/8"},
        {"name":"mapping.txt","size":1,"browser_download_url":"https://e/m"}]}"""

    @Test fun `reads GitHub's answer`() {
        val r = Release.parse(answer)
        assertEquals("1.10.0", r.version)
        assertEquals("sha256:ab", r.assets[0].digest)
        assertNull(r.assets[2].digest)
    }

    @Test fun `picks the APK for the phone`() {
        val r = Release.parse(answer)
        assertEquals("https://e/8", r.apkFor(listOf("arm64-v8a", "armeabi-v7a"))?.url)
        assertEquals("https://e/7", r.apkFor(listOf("armeabi-v7a", "armeabi"))?.url)
        assertEquals("https://e/u", r.apkFor(listOf("riscv64"))?.url)
        assertNull(r.copy(assets = r.assets.takeLast(1)).apkFor(listOf("arm64-v8a")))
    }

    @Test fun `compares versions as numbers`() {
        assertTrue(Release.isNewer("v1.10.0", "1.9.2"))
        assertTrue(Release.isNewer("2.0", "1.99.99"))
        assertFalse(Release.isNewer("1.0.0", "1.0"))
        assertFalse(Release.isNewer("1.0.0", "1.0.1"))
        assertFalse(Release.isNewer("nightly", "1.0.0"))
        assertFalse(Release.isNewer("", "1.0.0"))
    }
}
