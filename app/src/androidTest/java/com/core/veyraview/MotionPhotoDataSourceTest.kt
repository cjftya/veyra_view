package com.core.veyraview

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.core.veyraview.data.MotionPhotoVideo
import com.core.veyraview.ui.viewer.MotionPhotoDataSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class MotionPhotoDataSourceTest {
    private val photo = byteArrayOf(11, 12, 21, 22, 23, 24, 31, 32)
    private val clip = MotionPhotoVideo(offset = 2L, length = 4L)
    private val uri = Uri.parse("memory:motion-photo")

    @Test
    fun seekingReadsOnlyTheEmbeddedRange() {
        val source = MotionPhotoDataSource(ByteArrayDataSource(photo), clip)
        try {
            val request = DataSpec.Builder().setUri(uri).setPosition(1L).setLength(6L).build()
            assertEquals(3L, source.open(request))
            val bytes = ByteArray(3)
            assertEquals(3, source.read(bytes, 0, bytes.size))
            assertArrayEquals(byteArrayOf(22, 23, 24), bytes)
            assertEquals(C.RESULT_END_OF_INPUT, source.read(bytes, 0, bytes.size))
        } finally {
            source.close()
        }
    }

    @Test
    fun exactEndIsEmptyAndPastEndIsRejected() {
        val source = MotionPhotoDataSource(ByteArrayDataSource(photo), clip)
        try {
            val request = DataSpec.Builder().setUri(uri).setPosition(clip.length).build()
            assertEquals(0L, source.open(request))
            assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(1), 0, 1))
            source.close()

            val error = assertThrows(DataSourceException::class.java) {
                source.open(request.subrange(1L))
            }
            assertEquals(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, error.reason)
        } finally {
            source.close()
        }
    }
}
