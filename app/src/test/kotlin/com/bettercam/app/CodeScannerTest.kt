package com.bettercam.app

import com.bettercam.app.camera.CodeScanner
import com.bettercam.imaging.Raster
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeScannerTest {
    private fun frame(text: String): Raster {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 300, 300)
        return Raster(300, 300, IntArray(300 * 300) { if (m[it % 300, it / 300]) 0xFF101010.toInt() else 0xFFE8E4DC.toInt() })
    }

    @Test fun `reads a link from a camera frame`() {
        val code = CodeScanner().scan(frame("https://example.org/menu"))!!
        assertEquals("https://example.org/menu", code.text)
        assertTrue(code.isLink)
    }

    @Test fun `finds nothing in an empty scene`() =
        assertNull(CodeScanner().scan(Raster(300, 300, IntArray(90000) { 0xFF808080.toInt() })))

    @Test fun `only web links count as links`() {
        for (text in listOf("tel:+4912345", "intent://x#Intent;end", "javascript:alert(1)", "file:///data/x", "smsto:1:hi", "httpsx://a"))
            assertFalse(text, CodeScanner.parse(text)!!.isLink)
        assertTrue(CodeScanner.parse(" HTTPS://EXAMPLE.ORG ")!!.isLink)
    }

    @Test fun `recognises wifi codes and ignores blanks`() {
        assertTrue(CodeScanner.parse("WIFI:T:WPA;S:Home;P:secret;;")!!.isWifi)
        assertNull(CodeScanner.parse("   "))
    }
}
