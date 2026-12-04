package com.core.veyraview

import com.core.veyraview.data.MediaRecency
import com.core.veyraview.data.albumRecencyNewestFirst
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaRecencyTest {
    @Test
    fun albumUsesCaptureThenFileDateAndPutsUndatedFilesLast() {
        val reimportedPhoto = MediaRecency(modifiedAt = 300L, addedAt = 900L, id = 1L)
        val capture = MediaRecency(modifiedAt = 500L, addedAt = 800L, id = 2L, takenAtMillis = 400_000L)
        val olderCapture = capture.copy(id = 3L, takenAtMillis = 200_000L)
        val undated = MediaRecency(modifiedAt = 0L, addedAt = 1_000L, id = 4L)

        val entries = listOf(undated, olderCapture, reimportedPhoto, capture)

        assertEquals(listOf(capture, reimportedPhoto, olderCapture, undated), entries.sortedWith(albumRecencyNewestFirst))
    }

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
