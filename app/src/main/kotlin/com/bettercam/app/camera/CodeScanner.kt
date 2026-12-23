package com.bettercam.app.camera

import com.bettercam.imaging.Raster
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

data class ScannedCode(val text: String, val isLink: Boolean, val isWifi: Boolean)

class CodeScanner {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(
            BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC, BarcodeFormat.EAN_13, BarcodeFormat.CODE_128,
        )))
    }

    fun scan(frame: Raster): ScannedCode? = try {
        val text = reader.decodeWithState(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(frame.width, frame.height, frame.pixels)))).text
        parse(text)
    } catch (e: NotFoundException) {
        null
    } catch (e: RuntimeException) {
        null // ZXing trips over some damaged codes.
    } finally {
        reader.reset()
    }

    companion object {
        fun parse(text: String): ScannedCode? {
            val t = text.trim()
            if (t.isEmpty()) return null
            // Only web links are ever opened. Other schemes could start calls, messages or apps.
            val link = t.startsWith("https://", true) || t.startsWith("http://", true)
            return ScannedCode(t.take(2000), link, t.startsWith("WIFI:", true))
        }
    }
}
