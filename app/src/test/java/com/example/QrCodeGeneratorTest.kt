package com.example.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeGeneratorTest {

    private fun assertFinderPatternAt(matrix: QrCodeGenerator.QrMatrix, r0: Int, c0: Int) {
        for (dr in 0..6) {
            for (dc in 0..6) {
                val expected = (dr == 0 || dr == 6 || dc == 0 || dc == 6) ||
                    (dr in 2..4 && dc in 2..4)
                assertEquals("Finder mismatch at ($r0+$dr, $c0+$dc)", expected, matrix[r0 + dr, c0 + dc])
            }
        }
    }

    @Test
    fun `encodes short and long Cloud CDN APK URLs with valid finder timing and dark modules`() {
        val shortUrl = "https://moonaskstore.com"
        val shortQr = QrCodeGenerator.encode(shortUrl)
        assertEquals(2, shortQr.version)
        assertEquals(25, shortQr.size)
        assertFinderPatternAt(shortQr, 0, 0)
        assertFinderPatternAt(shortQr, 0, shortQr.size - 7)
        assertFinderPatternAt(shortQr, shortQr.size - 7, 0)
        assertTrue(shortQr[shortQr.size - 8, 8])

        val longApkUrl =
            "https://cdn.moonaskstore.com/storage/v1/object/public/app-apks/apks/app_moonask_demo/rel_v12/MoonAsk_Demo_v1.2.0.apk?download=MoonAsk_Demo_v1.2.0.apk&token=98f2a4b0-1122-44cc-8899-abcdef123456"
        val longQr = QrCodeGenerator.encode(longApkUrl)
        assertTrue("Expected version >= 7 for long APK URL, got ${longQr.version}", longQr.version >= 7)
        assertEquals(longQr.version * 4 + 17, longQr.size)
        assertFinderPatternAt(longQr, 0, 0)
        assertFinderPatternAt(longQr, 0, longQr.size - 7)
        assertFinderPatternAt(longQr, longQr.size - 7, 0)
        assertTrue(longQr[longQr.size - 8, 8])

        // Timing patterns alternate cleanly
        for (i in 8 until longQr.size - 8) {
            assertEquals(i % 2 == 0, longQr[6, i])
            assertEquals(i % 2 == 0, longQr[i, 6])
        }
        // Center alignment pattern present for version >= 2
        assertFalse(shortQr[18, 17])
        assertTrue(shortQr[18, 18])
    }

    @Test
    fun `builds canonical app detail page URL and encodes via ZXing`() {
        val detailUrl = QrCodeGenerator.buildAppDetailPageUrl("app moonask+1", "com.moonask.demo")
        assertEquals("https://moonaskstore.com/?app=app+moonask%2B1", detailUrl)

        val fallbackUrl = QrCodeGenerator.buildAppDetailPageUrl("", "com.moonask.demo")
        assertEquals("https://moonaskstore.com/?app=com.moonask.demo", fallbackUrl)

        val qr = QrCodeGenerator.encode(detailUrl)
        assertTrue(qr.size >= 21)
        assertFinderPatternAt(qr, 0, 0)
        assertFinderPatternAt(qr, 0, qr.size - 7)
        assertFinderPatternAt(qr, qr.size - 7, 0)
        assertTrue(qr[qr.size - 8, 8])
    }
}
