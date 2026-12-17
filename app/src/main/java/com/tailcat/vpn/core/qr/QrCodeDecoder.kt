package com.tailcat.vpn.core.qr

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText

/**
 * Decodes one credential in memory; never includes decoded data in an error.
 * Errors meant for the user are [UiTextException]s.
 */
object QrCodeDecoder {
    fun decode(pixels: IntArray, width: Int, height: Int): String {
        if (!(width > 0 && height > 0 && width.toLong() * height == pixels.size.toLong())) {
            throw UiTextException(uiText(R.string.qr_invalid_dimensions))
        }
        val source = RGBLuminanceSource(width, height, pixels)
        val hints = mapOf(DecodeHintType.TRY_HARDER to true)
        val reader = QRCodeMultiReader()
        val results = try {
            reader.decodeMultiple(BinaryBitmap(HybridBinarizer(source)), hints)
        } catch (_: NotFoundException) {
            try {
                reader.decodeMultiple(BinaryBitmap(HybridBinarizer(source.invert())), hints)
            } catch (_: NotFoundException) {
                throw UiTextException(uiText(R.string.qr_not_found))
            }
        }
        if (results.size != 1) throw UiTextException(uiText(R.string.qr_exactly_one))
        return results.single().text
    }
}
