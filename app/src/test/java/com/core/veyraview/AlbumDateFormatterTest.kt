package com.core.veyraview

import com.core.veyraview.ui.gallery.AlbumDateFormatter
import java.time.Instant
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumDateFormatterTest {
    private val formatter = AlbumDateFormatter(Locale.KOREA)

    @Test
    fun captureIsDisplayedInKoreanTimeAcrossMidnight() {
        val evening = Instant.parse("2026-12-03T10:24:00Z").toEpochMilli()
        val afterMidnight = Instant.parse("2026-12-03T15:05:00Z").toEpochMilli()

        assertEquals("2026년 12월 3일", formatter.date(evening, 0L))
        assertEquals("오후 7시 24분", formatter.time(evening))
        assertEquals("2026년 12월 4일", formatter.date(afterMidnight, 0L))
        assertEquals("오전 12시 5분", formatter.time(afterMidnight))
    }

    @Test
    fun missingCaptureUsesTheAddedDateWithoutATime() {
        val addedAt = Instant.parse("2026-12-03T15:05:00Z").epochSecond

        assertEquals("2026년 12월 4일", formatter.date(0L, addedAt))
        assertNull(formatter.time(0L))
        assertNull(formatter.date(0L, 0L))
    }
}
