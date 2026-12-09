package com.tailcat.vpn.core.qr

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
        assertThrows(IllegalArgumentException::class.java) { QrImageImporter.checkSourceSize(16384, 16384) }
        assertThrows(IllegalArgumentException::class.java) { QrImageImporter.checkSourceSize(16385, 10) }
        assertThrows(IllegalArgumentException::class.java) { QrImageImporter.checkSourceSize(0, 10) }
    }
}
