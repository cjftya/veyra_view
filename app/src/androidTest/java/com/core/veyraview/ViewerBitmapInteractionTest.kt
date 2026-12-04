package com.core.veyraview

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.MediaRecency
import com.core.veyraview.ui.viewer.MediaViewer
import com.core.veyraview.ui.viewer.ViewerEntryBounds
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
@OptIn(ExperimentalTestApi::class)
class ViewerBitmapInteractionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun adjustmentAndOriginalPreviewSurviveHandoffZoomAndMediaChange() {
        val first = writePhoto(40)
        val second = writePhoto(120)
        try {
            val items = listOf(first, second).mapIndexed { index, file ->
                AlbumMedia(FolderCover(Uri.fromFile(file), false, MediaRecency(0, 0, index.toLong())), file.name)
            }
            val preview = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
            }
            val card = Rect(32f, 32f, 180f, 180f)
            compose.setContent {
                MediaViewer(items, 0, preview, ViewerEntryBounds(card, card), {}, null, {}, {})
            }
            compose.waitUntil(10000) { redAtCenter() in 0.14f..0.17f }
            val original = redAtCenter()
            compose.onRoot().performTouchInput { click() }
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_adjust)))
            description(R.string.viewer_adjust).performClick()
            description(R.string.viewer_adjust_brightness).performSemanticsAction(SemanticsActions.SetProgress) {
                assertTrue(it(0.2f))
            }
            description(R.string.viewer_adjust_close).performClick()
            compose.onRoot().performTouchInput { doubleClick() }
            assertTrue(redAtCenter() > original + 0.15f)

            description(R.string.viewer_adjust).performClick()
            compose.onNodeWithText(compose.activity.getString(R.string.viewer_adjust_original)).performClick()
            description(R.string.viewer_adjust_close).performClick()
            assertEquals(original, redAtCenter(), 0.01f)

            compose.onRoot().performTouchInput { doubleClick() }
            compose.waitForIdle()
            compose.onRoot().performTouchInput { swipeLeft() }
            compose.waitUntil(10000) { redAtCenter() in 0.45f..0.49f }
        } finally {
            first.delete()
            second.delete()
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 34)
    fun gainmapPhotoStillRequestsAnHdrWindow() {
        val file = File.createTempFile("viewer-hdr-", ".jpg", compose.activity.cacheDir)
        val photo = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        val gain = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        try {
            photo.gainmap = Gainmap(gain).apply {
                setRatioMax(2f, 2f, 2f)
                displayRatioForFullHdr = 2f
            }
            file.outputStream().use { assertTrue(photo.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            val item = AlbumMedia(FolderCover(Uri.fromFile(file), false, MediaRecency(0, 0, 0)), file.name)
            compose.setContent { MediaViewer(listOf(item), 0, null, null, {}, null, {}, {}) }
            compose.waitUntilExactlyOneExists(hasContentDescription(item.name), 10000)
            compose.runOnIdle { assertEquals(ActivityInfo.COLOR_MODE_HDR, compose.activity.window.colorMode) }
        } finally {
            photo.recycle()
            gain.recycle()
            file.delete()
        }
    }

    private fun description(id: Int) = compose.onNodeWithContentDescription(compose.activity.getString(id))

    private fun redAtCenter(): Float = compose.onRoot().captureToImage().toPixelMap().let {
        it[it.width / 2, it.height / 2].red
    }

    private fun writePhoto(level: Int): File {
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(level, level, level))
        }
        return File.createTempFile("viewer-renderer-", ".png", compose.activity.cacheDir).also { file ->
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}
