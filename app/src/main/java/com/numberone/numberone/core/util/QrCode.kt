package com.numberone.numberone.core.util

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Generates a QR code bitmap from text. Used so the QR shown to customers is always
 * built from the account value stored in the admin panel, never from a static image.
 */
object QrCode {
    fun generate(content: String, sizePx: Int = 512): ImageBitmap? {
        val text = content.trim()
        if (text.isEmpty()) return null
        return try {
            val hints: Map<EncodeHintType, Any> = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1
            )
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                for (x in 0 until sizePx) {
                    pixels[y * sizePx + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888).asImageBitmap()
        } catch (e: Exception) {
            android.util.Log.e(
                "QrCode",
                "generate failed: ${e.javaClass.simpleName} - ${e.message}",
                e
            )
            null
        }
    }
}
