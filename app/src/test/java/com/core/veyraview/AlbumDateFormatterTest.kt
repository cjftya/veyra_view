package com.core.veyraview

import com.core.veyraview.data.MediaRecency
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

        assertEquals("2026년 12월 3일", formatter.date(evening))
        assertEquals("오후 7시 24분", formatter.time(evening))
        assertEquals("2026년 12월 4일", formatter.date(afterMidnight))
        assertEquals("오전 12시 5분", formatter.time(afterMidnight))
    }

    @Test
    fun missingCaptureUsesFileDateAndOmitsUnknownDates() {
        val modifiedAt = Instant.parse("2026-12-03T15:05:00Z").epochSecond
        val media = MediaRecency(modifiedAt = modifiedAt, addedAt = modifiedAt + 86_400L, id = 1L)

        assertEquals("2026년 12월 4일", formatter.date(media.albumDateMillis))
        assertNull(formatter.time(media.takenAtMillis))
        assertNull(formatter.date(media.copy(modifiedAt = 0L).albumDateMillis))
    }
}
