package com.core.veyraview

import com.core.veyraview.data.MediaRecency
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaRecencyTest {
    @Test
    fun newerCaptureComesFirstEvenIfTheOlderPhotoWasImportedAndEditedLater() {
        val editedPhoto = MediaRecency(modifiedAt = 500L, addedAt = 400L, id = 1L, takenAtMillis = 100_000L)
        val newerCapture = MediaRecency(modifiedAt = 300L, addedAt = 300L, id = 2L, takenAtMillis = 290_000L)

        assertEquals(listOf(newerCapture, editedPhoto), listOf(editedPhoto, newerCapture).sortedDescending())
    }

    @Test
    fun missingOrInvalidCaptureUsesAddedSecondsAndEqualTimesUseMediaId() {
        val importedImage = MediaRecency(modifiedAt = 900L, addedAt = 500L, id = 10L)
        val importedVideo = MediaRecency(modifiedAt = 0L, addedAt = 500L, id = 11L, takenAtMillis = -1L)
        val capture = MediaRecency(modifiedAt = 500L, addedAt = 500L, id = 9L, takenAtMillis = 500_001L)

        assertEquals(
            listOf(capture, importedVideo, importedImage),
            listOf(importedImage, importedVideo, capture).sortedDescending(),
        )
    }
}
