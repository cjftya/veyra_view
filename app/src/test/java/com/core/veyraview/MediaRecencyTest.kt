package com.core.veyraview

import com.core.veyraview.data.MediaRecency
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaRecencyTest {
    @Test
    fun mostRecentlyModifiedItemComesFirstEvenIfItWasAddedEarlier() {
        val editedPhoto = MediaRecency(modifiedAt = 500L, addedAt = 100L, id = 1L)
        val newerImport = MediaRecency(modifiedAt = 300L, addedAt = 400L, id = 2L)

        assertEquals(listOf(editedPhoto, newerImport), listOf(newerImport, editedPhoto).sortedDescending())
    }

    @Test
    fun missingModificationUsesAddedTimeAndEqualSecondsUseMediaId() {
        val firstCapture = MediaRecency(modifiedAt = 500L, addedAt = 500L, id = 10L)
        val secondCapture = MediaRecency(modifiedAt = 0L, addedAt = 500L, id = 11L)
        val older = MediaRecency(modifiedAt = 480L, addedAt = 480L, id = 9L)

        assertEquals(listOf(secondCapture, firstCapture, older), listOf(firstCapture, older, secondCapture).sortedDescending())
    }
}
