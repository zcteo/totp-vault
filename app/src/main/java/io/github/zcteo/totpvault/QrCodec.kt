package io.github.zcteo.totpvault

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** ZXing 二维码生成与相机 Y 平面解码（仅依赖 zxing core，不需要 GMS）。 */
object QrCodec {
    fun encode(text: String, sizePx: Int): Bitmap {
        val size = sizePx.coerceAtLeast(160)
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 4
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    /** 用相册图片（Bitmap）解码二维码，失败返回 null。 */
    fun decodeBitmap(bitmap: Bitmap): String? {
        return try {
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val source = RGBLuminanceSource(width, height, pixels)
            val bitmap2 = BinaryBitmap(HybridBinarizer(source))
            val reader = MultiFormatReader()
            reader.setHints(
                mapOf(
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.CHARACTER_SET to "UTF-8"
                )
            )
            reader.decodeWithState(bitmap2).text
        } catch (_: Exception) {
            null
        }
    }

    /** 多码解码结果：二维码文本 + 中心坐标（luma 像素坐标）。 */
    data class QrHit(val text: String, val centerX: Float, val centerY: Float)

    /** 一帧内检测多个二维码（QRCodeMultiReader），返回文本与中心坐标（luma 坐标系）；失败返回空列表。 */
    fun decodeMultiLuma(luma: ByteArray, width: Int, height: Int): List<QrHit> {
        return try {
            val source = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val hints = mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8"
            )
            val results = QRCodeMultiReader().decodeMultiple(bitmap, hints) ?: return emptyList()
            results.mapNotNull { r ->
                val text = r.text ?: return@mapNotNull null
                val pts = r.resultPoints
                if (pts == null || pts.isEmpty()) return@mapNotNull null
                var minX = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE
                for (pt in pts) {
                    if (pt.x < minX) minX = pt.x
                    if (pt.x > maxX) maxX = pt.x
                    if (pt.y < minY) minY = pt.y
                    if (pt.y > maxY) maxY = pt.y
                }
                QrHit(text, (minX + maxX) / 2f, (minY + maxY) / 2f)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 用相机 Y 平面（灰度）图像解码二维码，失败返回 null。 */
    fun decodeLuma(luma: ByteArray, width: Int, height: Int): String? {
        return try {
            val source = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val reader = MultiFormatReader()
            reader.setHints(
                mapOf(
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.CHARACTER_SET to "UTF-8"
                )
            )
            reader.decodeWithState(bitmap).text
        } catch (_: Exception) {
            null
        }
    }
}


