package com.core.veyraview

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.MediaRecency
import com.core.veyraview.ui.viewer.EnhancementResult
import com.core.veyraview.ui.viewer.MediaViewer
import com.core.veyraview.ui.viewer.ViewerAdjustmentPanel
import com.core.veyraview.ui.viewer.ViewerAdjustmentState
import com.core.veyraview.ui.viewer.ViewerEntryBounds
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun swipeDownOnMediaInfoDismissesItBeforeReturningToAlbum() {
        val file = writePhoto(60)
        val item = AlbumMedia(FolderCover(Uri.fromFile(file), false, MediaRecency(0, 0, 1)), file.name)
        try {
            var returned = false
            compose.setContent {
                MediaViewer(
                    count = 1,
                    itemAt = { item.takeIf { _ -> it == 0 } },
                    startIndex = 0,
                    preview = null,
                    sourceBounds = null,
                    onPage = { _, _, _ -> },
                    onEntrySourceHiddenChange = {},
                    returnTarget = null,
                    onBack = { _, _ -> returned = true },
                    onClosed = {},
                )
            }

            compose.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.3f) }
            text(R.string.viewer_info).assertExists()
            compose.onRoot().performTouchInput { swipeDown(startY = height * 0.55f, endY = height * 0.91f) }
            text(R.string.viewer_info).assertDoesNotExist()
            compose.runOnIdle { assertTrue(!returned) }

            compose.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.3f) }
            text(R.string.viewer_info).assertExists()
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            text(R.string.viewer_info).assertDoesNotExist()
            compose.runOnIdle { assertTrue(!returned) }

            compose.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.7f) }
            compose.runOnIdle { assertTrue(returned) }
        } finally {
            file.delete()
        }
    }

    @Test
    fun backAfterSwipeWaitsForTheNewPageIdentity() {
        val first = writePhoto(50)
        val second = writePhoto(140)
        try {
            val items = listOf(first, second).mapIndexed { index, file ->
                AlbumMedia(FolderCover(Uri.fromFile(file), false, MediaRecency(0, 0, index.toLong())), file.name)
            }
            val secondLoaded = mutableStateOf(false)
            var returned: Pair<Int, String?>? = null
            compose.setContent {
                MediaViewer(
                    2, { rank -> items[rank].takeIf { rank == 0 || secondLoaded.value } },
                    0, null, null, { _, _, _ -> }, {}, null,
                    { rank, uri -> returned = rank to uri }, {},
                )
            }
            compose.waitUntilExactlyOneExists(hasContentDescription(items[0].name), 10_000)
            compose.onRoot().performTouchInput { swipeLeft() }
            compose.runOnIdle {
                compose.activity.onBackPressedDispatcher.onBackPressed()
                secondLoaded.value = true
            }
            compose.waitUntil(5_000) { returned != null }
            compose.runOnIdle { assertEquals(1 to items[1].cover.uri.toString(), returned) }
        } finally {
            first.delete()
            second.delete()
        }
    }

    @Test
    fun autoAnalysisStatusKeepsAdjustmentControlsInPlace() {
        val state = ViewerAdjustmentState()
        val result = mutableStateOf<Result<EnhancementResult>?>(null)
        compose.setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                ViewerAdjustmentPanel(state, result.value, false, true, {}, {}, {})
            }
        }
        val slider = description(R.string.viewer_adjust_brightness)
        val bounds = slider.fetchSemanticsNode().boundsInRoot

        text(R.string.viewer_adjust_auto).performClick()
        compose.onNode(autoAnalyzing()).assertExists()
        assertEquals(bounds, slider.fetchSemanticsNode().boundsInRoot)

        compose.runOnIdle { result.value = Result.success(EnhancementResult()) }
        compose.onNode(autoAnalyzing()).assertDoesNotExist()
        assertEquals(bounds, slider.fetchSemanticsNode().boundsInRoot)

        compose.runOnIdle { result.value = Result.failure(IllegalStateException()) }
        text(R.string.viewer_adjust_auto_error).assertExists()
        assertEquals(bounds, slider.fetchSemanticsNode().boundsInRoot)

        text(R.string.viewer_adjust_reset).performClick()
        text(R.string.viewer_adjust_auto_error).assertDoesNotExist()
        assertEquals(bounds, slider.fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun adjustmentAndResetWorkAfterHandoffAndZoom() {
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
            val entryFinished = AtomicBoolean(false)
            var returnedMedia: Pair<Int, String?>? = null
            compose.setContent {
                MediaViewer(
                    count = items.size,
                    itemAt = items::getOrNull,
                    startIndex = 0,
                    preview = preview,
                    sourceBounds = ViewerEntryBounds(card, card),
                    onPage = { _, _, _ -> },
                    onEntrySourceHiddenChange = { hidden -> entryFinished.set(!hidden) },
                    returnTarget = null,
                    onBack = { rank, uri -> returnedMedia = rank to uri },
                    onClosed = {},
                )
            }
            compose.waitUntil(10000) { entryFinished.get() && redAtCenter() in 0.14f..0.17f }
            val original = redAtCenter()
            compose.onRoot().performTouchInput { click() }
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_adjust)), 5_000)
            description(R.string.viewer_adjust).performClick()
            description(R.string.viewer_adjust_brightness).performSemanticsAction(SemanticsActions.SetProgress) {
                assertTrue(it(0.2f))
            }
            val adjusted = redAtCenter()
            text(R.string.viewer_adjust_original).performTouchInput { down(center) }
            assertEquals(original, redAtCenter(), 0.01f)
            text(R.string.viewer_adjust_original).performTouchInput { up() }
            assertEquals(adjusted, redAtCenter(), 0.01f)
            description(R.string.viewer_adjust_close).performClick()
            compose.onRoot().performTouchInput { doubleClick() }
            assertTrue(redAtCenter() > original + 0.15f)

            description(R.string.viewer_adjust).performClick()
            text(R.string.viewer_adjust_reset).performClick()
            description(R.string.viewer_adjust_close).performClick()
            assertEquals(original, redAtCenter(), 0.01f)

            compose.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.7f) }
            compose.runOnIdle { assertNull(returnedMedia) }
            compose.onRoot().performTouchInput { doubleClick() }
            compose.waitForIdle()
            compose.onRoot().performTouchInput { swipeLeft() }
            compose.waitUntil(10000) { redAtCenter() in 0.45f..0.49f }
            compose.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.3f + 24f) }
            compose.runOnIdle { assertNull(returnedMedia) }
            compose.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.7f) }
            compose.runOnIdle { assertEquals(1 to items[1].cover.uri.toString(), returnedMedia) }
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
            val item = AlbumMedia(FolderCover(Uri.fromFile(file), false, MediaRecency(0, 0, 0)), file.name, mimeType = "image/jpeg")
            compose.setContent { MediaViewer(1, { item.takeIf { _ -> it == 0 } }, 0, null, null, { _, _, _ -> }, {}, null, { _, _ -> }, {}) }
            compose.waitUntilExactlyOneExists(hasContentDescription(item.name), 10000)
            compose.runOnIdle { assertEquals(ActivityInfo.COLOR_MODE_HDR, compose.activity.window.colorMode) }
        } finally {
            photo.recycle()
            gain.recycle()
            file.delete()
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 34)
    fun gainmapPhotoCanSelectAndApplyAnAutomaticAlgorithmByTappingTheArrow() {
        val file = File.createTempFile("viewer-hdr-auto-", ".jpg", compose.activity.cacheDir)
        val photo = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(47, 47, 47))
        }
        val gain = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        try {
            photo.gainmap = Gainmap(gain).apply {
                setRatioMax(2f, 2f, 2f)
                displayRatioForFullHdr = 2f
            }
            file.outputStream().use { assertTrue(photo.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            showStill(file, "image/jpeg")
            compose.onRoot().performTouchInput { click() }
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_adjust)), 10_000)
            description(R.string.viewer_adjust).performClick()
            val original = redAtCenter()
            description(R.string.viewer_adjust_algorithm).performClick()
            text(R.string.viewer_adjust_adaptive_gamma).performClick()
            assertEquals(original, redAtCenter(), 0.01f)
            text(R.string.viewer_adjust_auto).performClick()
            compose.waitUntil(10_000) { redAtCenter() > original + 0.015f }
            text(R.string.viewer_adjust_original).performTouchInput { down(center) }
            assertEquals(original, redAtCenter(), 0.01f)
            text(R.string.viewer_adjust_original).performTouchInput { up() }
            compose.runOnIdle { assertEquals(ActivityInfo.COLOR_MODE_HDR, compose.activity.window.colorMode) }
        } finally {
            photo.recycle()
            gain.recycle()
            file.delete()
        }
    }

    private fun showStill(file: File, mime: String, waitForName: Boolean = true) {
        val cover = FolderCover(Uri.fromFile(file), false, MediaRecency(0, 0, 0))
        val item = AlbumMedia(cover, file.name, mimeType = mime)
        compose.setContent { MediaViewer(1, { item.takeIf { _ -> it == 0 } }, 0, null, null, { _, _, _ -> }, {}, null, { _, _ -> }, {}) }
        if (waitForName) compose.waitUntilExactlyOneExists(hasContentDescription(item.name), 20_000)
    }

    private fun autoAnalyzing() = SemanticsMatcher("Auto analysis state") {
        it.config.getOrElse(SemanticsProperties.StateDescription) { "" }
            .contains(compose.activity.getString(R.string.viewer_adjust_analyzing))
    }

    private fun description(id: Int) = compose.onNodeWithContentDescription(compose.activity.getString(id))
    private fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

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
