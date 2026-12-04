package com.core.veyraview

import com.core.veyraview.data.AlbumMediaBadge
import com.core.veyraview.data.imageFormatBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumMediaBadgeTest {
    @Test
    fun stationaryGifAndWebpDoNotGetAnAnimationBadge() {
        assertNull(imageFormatBadge("image/gif", animated = false))
        assertNull(imageFormatBadge("image/webp", animated = false))
        assertNull(imageFormatBadge("image/jpeg", animated = false))
    }

    @Test
    fun verifiedAnimationUsesTheGifBadgeOnlyForGif() {
        assertEquals(AlbumMediaBadge.GIF, imageFormatBadge("image/gif", animated = true))
        assertEquals(AlbumMediaBadge.ANIMATED_IMAGE, imageFormatBadge("image/webp", animated = true))
    }

    @Test
    fun decodedDngGetsARawBadgeButGenericTiffDoesNot() {
        assertEquals(AlbumMediaBadge.RAW, imageFormatBadge("image/x-adobe-dng", animated = false))
        assertNull(imageFormatBadge("image/tiff", animated = false))
    }
}
