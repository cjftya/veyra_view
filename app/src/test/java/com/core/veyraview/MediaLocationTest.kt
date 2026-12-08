package com.core.veyraview

import com.core.veyraview.data.MediaLocation
import com.core.veyraview.data.parseVideoLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaLocationTest {
    @Test
    fun parsesSignedVideoCoordinatesWithOptionalAltitude() {
        assertEquals(MediaLocation(37.5665, 126.978), parseVideoLocation("+37.5665+126.9780/"))
        assertEquals(MediaLocation(-33.86, -151.2), parseVideoLocation("-33.86-151.20+18.5/"))
        assertEquals(MediaLocation(0.0, 0.0), parseVideoLocation("+00.0+000.0/"))
    }

    @Test
    fun rejectsMissingMalformedAndOutOfRangeCoordinates() {
        assertNull(parseVideoLocation(null))
        assertNull(parseVideoLocation("37.5665,126.978"))
        assertNull(parseVideoLocation("+91.0+126.978/"))
        assertNull(parseVideoLocation("+37.56+181.0/"))
    }
}
