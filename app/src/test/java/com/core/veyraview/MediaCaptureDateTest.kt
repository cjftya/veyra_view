package com.core.veyraview

import com.core.veyraview.data.MediaRecency
import com.core.veyraview.data.albumRecencyNewestFirst
import com.core.veyraview.data.parseExifCaptureDate
import com.core.veyraview.data.parseVideoCaptureDate
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCaptureDateTest {
    @Test
    fun exifWithoutOffsetUsesKoreanTimeAndKeepsSubseconds() {
        assertEquals(
            Instant.parse("2024-05-25T08:34:56.120Z").toEpochMilli(),
            parseExifCaptureDate("2024:05:25 17:34:56", null, "12"),
        )
    }

    @Test
    fun exifExplicitOffsetWinsOverDefaultTimezone() {
        assertEquals(
            Instant.parse("2024-05-25T23:04:56Z").toEpochMilli(),
            parseExifCaptureDate("2024:05:25 17:34:56", "-05:30"),
        )
    }

    @Test
    fun acceptsCompactAndIsoVideoCreationTimestamps() {
        val expected = Instant.parse("2024-05-25T08:34:56.125Z").toEpochMilli()
        assertEquals(expected, parseVideoCaptureDate("20240525T083456.125Z"))
        assertEquals(expected, parseVideoCaptureDate("2024-05-25T17:34:56.125+09:00"))
    }

    @Test
    fun invalidCaptureDatesAreRejectedAndRecoveredCaptureDatesChangeTheCover() {
        assertNull(parseExifCaptureDate("2024:02:31 11:00:00", "+09:00"))
        assertNull(parseExifCaptureDate("2024:02:29 11:00:00", "+09:75"))
        assertNull(parseVideoCaptureDate("20240525T253456Z"))

        val olderPhoto = MediaRecency(modifiedAt = 0, addedAt = 1_720_000_000, id = 1)
        val laterVideo = MediaRecency(modifiedAt = 0, addedAt = 1_719_000_000, id = 2, takenAtMillis = 1_719_000_000_000)
        val exifDate = checkNotNull(parseExifCaptureDate("2024:05:25 17:34:56", null))
        val recoveredPhoto = olderPhoto.copy(takenAtMillis = exifDate)
        assertTrue(albumRecencyNewestFirst.compare(laterVideo, recoveredPhoto) < 0)

        val newerExifPhoto = olderPhoto.copy(takenAtMillis = laterVideo.takenAtMillis + 1)
        val entries = listOf(laterVideo, recoveredPhoto, newerExifPhoto)
        assertEquals(newerExifPhoto, entries.sortedWith(albumRecencyNewestFirst).first())
        assertEquals(newerExifPhoto, entries.minWithOrNull(albumRecencyNewestFirst))
    }
}
