package com.core.veyraview

import com.core.veyraview.data.MediaRecency
import com.core.veyraview.data.albumRecencyNewestFirst
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaRecencyTest {
    @Test
    fun folderCoverMatchesFirstAlbumItemWhenCaptureAndFileDatesDiffer() {
        val reimportedPhoto = MediaRecency(modifiedAt = 300L, addedAt = 900L, id = 1L)
        val capture = MediaRecency(modifiedAt = 500L, addedAt = 800L, id = 2L, takenAtMillis = 400_000L)
        val olderCapture = capture.copy(id = 3L, takenAtMillis = 200_000L)
        val undated = MediaRecency(modifiedAt = 0L, addedAt = 1_000L, id = 4L)

        val entries = listOf(undated, olderCapture, reimportedPhoto, capture)

        val album = entries.sortedWith(albumRecencyNewestFirst)

        assertEquals(listOf(capture, reimportedPhoto, olderCapture, undated), album)
        assertEquals(album.first(), entries.minWithOrNull(albumRecencyNewestFirst))
    }

    @Test
    fun newerCaptureComesFirstEvenIfTheOlderPhotoWasImportedAndEditedLater() {
        val editedPhoto = MediaRecency(modifiedAt = 500L, addedAt = 400L, id = 1L, takenAtMillis = 100_000L)
        val newerCapture = MediaRecency(modifiedAt = 300L, addedAt = 300L, id = 2L, takenAtMillis = 290_000L)

        assertEquals(listOf(newerCapture, editedPhoto), listOf(editedPhoto, newerCapture).sortedWith(albumRecencyNewestFirst))
    }

    @Test
    fun equalDatesUseAddedTimeAndMediaIdInBothViews() {
        val image = MediaRecency(modifiedAt = 500L, addedAt = 600L, id = 10L)
        val video = image.copy(id = 11L, takenAtMillis = -1L)
        val capture = image.copy(addedAt = 500L, id = 12L, takenAtMillis = 500_000L)
        val entries = listOf(capture, image, video)

        assertEquals(listOf(video, image, capture), entries.sortedWith(albumRecencyNewestFirst))
        assertEquals(video, entries.minWithOrNull(albumRecencyNewestFirst))
    }
}
