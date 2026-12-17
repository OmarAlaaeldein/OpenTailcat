package com.tailcat.vpn.core.qr

import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class QrImageImporterTest {

    @Test
    fun theSampledSizeFitsEvenWhenTheDecoderRoundsUp() {
        assertEquals(1, QrImageImporter.sampleSize(2048, 2048))
        assertEquals(2, QrImageImporter.sampleSize(2049, 100))
        assertEquals(2, QrImageImporter.sampleSize(4096, 4096))
        // 4097 / 2 rounds down to 2048 but decodes as 2049.
        assertEquals(4, QrImageImporter.sampleSize(4097, 100))
        assertEquals(4, QrImageImporter.sampleSize(100, 4097))
        for (side in listOf(2047, 4095, 4097, 8193, 16384)) {
            val sample = QrImageImporter.sampleSize(side, side)
            assertTrue("$side / $sample", (side + sample - 1) / sample <= 2048)
        }
    }

    @Test
    fun theTotalPixelCountIsCappedNotOnlyEachSide() {
        QrImageImporter.checkSourceSize(8192, 6144)
        val tooManyPixels = assertThrows(UiTextException::class.java) { QrImageImporter.checkSourceSize(16384, 16384) }
        assertEquals(uiText(R.string.qr_too_many_pixels), tooManyPixels.text)
        val tooWide = assertThrows(UiTextException::class.java) { QrImageImporter.checkSourceSize(16385, 10) }
        assertEquals(uiText(R.string.qr_unsupported_image), tooWide.text)
        val empty = assertThrows(UiTextException::class.java) { QrImageImporter.checkSourceSize(0, 10) }
        assertEquals(uiText(R.string.qr_unsupported_image), empty.text)
    }
}
