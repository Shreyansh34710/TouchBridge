package com.touchbridge.app.core.security

import android.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.set
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

object QrBitmapGenerator {
    fun generateQrImageBitmap(payload: String, sizePx: Int = 512): ImageBitmap? {
        if (payload.isBlank() || sizePx <= 0) return null
        return try {
            val hints = mapOf(
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val bmp = createBitmap(sizePx, sizePx)
            for (y in 0 until sizePx) {
                for (x in 0 until sizePx) {
                    bmp[x, y] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            bmp.asImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }
}
