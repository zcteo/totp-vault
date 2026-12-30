package io.github.zcteo.totpvault

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodecTest {

    private val w = 1280
    private val h = 960

    private fun drawQr(luma: ByteArray, text: String, left: Int, top: Int, size: Int) {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                luma[(top + y) * w + left + x] = if (matrix[x, y]) 0 else 0xFF.toByte()
            }
        }
    }

    @Test
    fun decodeMultiLumaFindsTwoQrCodes() {
        val luma = ByteArray(w * h) { 0xFF.toByte() }
        val a = "otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP"
        val b = "otpauth://totp/Beta:bob?secret=JBSWY3DPEHPK3PXP"
        drawQr(luma, a, 40, 200, 380)
        drawQr(luma, b, 700, 420, 380)
        val hits = QrCodec.decodeMultiLuma(luma, w, h)
        assertEquals(2, hits.size)
        assertEquals(setOf(a, b), hits.map { it.text }.toSet())
        assertTrue(hits.all { it.centerX in 0f..w.toFloat() && it.centerY in 0f..h.toFloat() })
    }

    @Test
    fun decodeMultiLumaSingleQr() {
        val luma = ByteArray(w * h) { 0xFF.toByte() }
        val a = "otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP"
        drawQr(luma, a, 400, 250, 400)
        val hits = QrCodec.decodeMultiLuma(luma, w, h)
        assertEquals(1, hits.size)
        assertEquals(a, hits[0].text)
    }

    @Test
    fun decodeMultiLumaNoQr() {
        val luma = ByteArray(w * h) { 0xFF.toByte() }
        assertTrue(QrCodec.decodeMultiLuma(luma, w, h).isEmpty())
    }
}
