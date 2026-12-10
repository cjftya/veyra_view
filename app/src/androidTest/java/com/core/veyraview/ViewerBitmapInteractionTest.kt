package com.core.veyraview

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import android.net.Uri
import android.os.SystemClock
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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.MediaRecency
import com.core.veyraview.ui.viewer.EnhancementResult
import com.core.veyraview.ui.viewer.MediaViewer
import com.core.veyraview.ui.viewer.SmartLensMode
import com.core.veyraview.ui.viewer.ViewerAdjustmentPanel
import com.core.veyraview.ui.viewer.ViewerAdjustmentState
import com.core.veyraview.ui.viewer.ViewerEntryBounds
import com.core.veyraview.ui.viewer.readSmartLensModels
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
    fun autoAnalysisStatusKeepsAdjustmentControlsInPlace() {
        val state = ViewerAdjustmentState()
        val result = mutableStateOf<Result<EnhancementResult>?>(null)
        compose.setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                ViewerAdjustmentPanel(state, result.value, video = false, sdr = true, onClose = {})
            }
        }
        val slider = description(R.string.viewer_adjust_brightness)
        val bounds = slider.fetchSemanticsNode().boundsInRoot

        text(R.string.viewer_adjust_auto).performClick()
        text(R.string.viewer_adjust_analyzing).assertExists()
        assertEquals(bounds, slider.fetchSemanticsNode().boundsInRoot)

        compose.runOnIdle { result.value = Result.success(EnhancementResult()) }
        text(R.string.viewer_adjust_analyzing).assertDoesNotExist()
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
            if (SmartLensMode.Fast in readSmartLensModels(compose.activity)) {
                openPhotoEnhancement()
                text(R.string.viewer_sr_apply).performClick()
                waitForLensResult()
                compose.runOnIdle { assertEquals(ActivityInfo.COLOR_MODE_HDR, compose.activity.window.colorMode) }
            }
        } finally {
            photo.recycle()
            gain.recycle()
            file.delete()
        }
    }

    @Test
    fun translucentPngCanUseFast() {
        assumeTrue(SmartLensMode.Fast in readSmartLensModels(compose.activity))
        val file = File.createTempFile("viewer-lens-alpha-", ".png", compose.activity.cacheDir)
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.TRANSPARENT)
            for (y in 16 until 80) for (x in 16 until 80) {
                bitmap.setPixel(x, y, Color.argb(128, if (x < 48) 180 else 80, 100, 90))
            }
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            showStill(file, "image/png")
            openPhotoEnhancement()
            text(R.string.viewer_sr_apply).performClick()
            waitForLensResult()
        } finally {
            bitmap.recycle()
            file.delete()
        }
    }

    @Test
    fun heicStillCanUseFast() {
        assumeTrue(SmartLensMode.Fast in readSmartLensModels(compose.activity))
        val file = File.createTempFile("viewer-lens-", ".heic", compose.activity.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("smart-lens-still.heic").use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            showStill(file, "image/heic")
            openPhotoEnhancement()
            text(R.string.viewer_sr_apply).performClick()
            waitForLensResult()
        } finally {
            file.delete()
        }
    }

    @Test
    fun animatedGifRequiresPauseAndClearsOnResume() {
        assumeTrue(SmartLensMode.Fast in readSmartLensModels(compose.activity))
        val file = File.createTempFile("viewer-lens-animation-", ".gif", compose.activity.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("smart-lens-animation.gif").use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            showStill(file, "image/gif", waitForName = false)
            compose.onRoot().performTouchInput { click() }
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_pause)), 20_000)
            openPhotoEnhancement(showControls = false)
            text(R.string.viewer_sr_pause).assertExists()
            description(R.string.viewer_adjust_close).performClick()
            description(R.string.viewer_pause).performClick()
            description(R.string.viewer_adjust).performClick()
            text(R.string.viewer_sr_title).performClick()
            text(R.string.viewer_sr_apply).performClick()
            waitForLensResult()
            description(R.string.viewer_adjust_close).performClick()
            description(R.string.viewer_play).performClick()
            description(R.string.viewer_sr_move).assertDoesNotExist()
        } finally {
            file.delete()
        }
    }

    @Test
    fun embeddedMotionVideoRequiresPauseAndClearsOnResume() {
        assumeTrue(SmartLensMode.Fast in readSmartLensModels(compose.activity))
        val file = File.createTempFile("viewer-lens-motion-", ".jpg", compose.activity.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("smart-lens-motion-photo.jpg").use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            showStill(file, "image/jpeg")
            compose.onRoot().performTouchInput { click() }
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_motion_play)), 20_000)
            description(R.string.viewer_motion_play).performClick()
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_pause)), 20_000)
            SystemClock.sleep(700)
            description(R.string.viewer_pause).performClick()
            description(R.string.viewer_adjust).performClick()
            text(R.string.viewer_sr_title).performClick()
            text(R.string.viewer_sr_fast).performClick()
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_sr_move)), 20_000)
            description(R.string.viewer_sr_size).performSemanticsAction(SemanticsActions.SetProgress) {
                assertTrue(it(0.08f))
            }
            text(R.string.viewer_sr_apply).performClick()
            waitForLensResult()
            description(R.string.viewer_adjust_close).performClick()
            description(R.string.viewer_play).performClick()
            description(R.string.viewer_sr_move).assertDoesNotExist()
        } finally {
            file.delete()
        }
    }

    private fun showStill(file: File, mime: String, waitForName: Boolean = true) {
        val cover = FolderCover(Uri.fromFile(file), false, MediaRecency(0, 0, 0))
        val item = AlbumMedia(cover, file.name, mimeType = mime)
        compose.setContent { MediaViewer(1, { item.takeIf { _ -> it == 0 } }, 0, null, null, { _, _, _ -> }, {}, null, { _, _ -> }, {}) }
        if (waitForName) compose.waitUntilExactlyOneExists(hasContentDescription(item.name), 20_000)
    }

    private fun openPhotoEnhancement(showControls: Boolean = true) {
        if (showControls) compose.onRoot().performTouchInput { click() }
        compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_adjust)), 15_000)
        description(R.string.viewer_adjust).performClick()
        text(R.string.viewer_sr_title).performClick()
        text(R.string.viewer_sr_fast).performClick()
    }

    @Test
    fun fastLensCanBeMovedAndResizedOnScreenBeforeApplying() {
        assumeTrue(SmartLensMode.Fast in readSmartLensModels(compose.activity))
        val file = File.createTempFile("viewer-lens-", ".jpg", compose.activity.cacheDir)
        val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(140, 90, 70))
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            val cover = FolderCover(Uri.fromFile(file), false, MediaRecency(0, 0, 0))
            val item = AlbumMedia(cover, file.name, mimeType = "image/jpeg")
            compose.setContent { MediaViewer(1, { item.takeIf { _ -> it == 0 } }, 0, null, null, { _, _, _ -> }, {}, null, { _, _ -> }, {}) }
            compose.waitUntilExactlyOneExists(hasContentDescription(item.name), 10_000)
            compose.waitUntil(20_000) { redAtCenter() in 0.52f..0.58f }
            compose.onRoot().performTouchInput { click() }
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_adjust)), 10_000)
            description(R.string.viewer_adjust).performClick()
            text(R.string.viewer_sr_title).performClick()
            text(R.string.viewer_sr_fast).performClick()
            val resize = description(R.string.viewer_sr_size)
            val range = SemanticsProperties.ProgressBarRangeInfo
            val originalRadius = resize.fetchSemanticsNode().config[range].current
            resize.performTouchInput { swipe(center, center.copy(x = center.x - width * 1.2f)) }
            assertTrue(resize.fetchSemanticsNode().config[range].current < originalRadius)
            val lens = description(R.string.viewer_sr_move)
            val originalCenter = lens.fetchSemanticsNode().boundsInRoot.center
            lens.performTouchInput { swipe(center, center.copy(x = center.x - width * 0.6f)) }
            assertTrue(lens.fetchSemanticsNode().boundsInRoot.center.x < originalCenter.x)
            text(R.string.viewer_sr_apply).performClick()
            waitForLensResult()
            text(R.string.viewer_sr_off).performClick()
            description(R.string.viewer_sr_move).assertDoesNotExist()
        } finally {
            bitmap.recycle()
            file.delete()
        }
    }

    @Test
    fun videoLensRequiresUserPauseAndClearsOnResume() {
        checkVideoLens("smart-lens-test-pattern.mp4", false)
    }

    @Test
    fun hlgVideoLensCanApplyWhilePaused() {
        checkVideoLens("smart-lens-hlg.mp4", true)
    }

    private fun checkVideoLens(asset: String, hdr: Boolean) {
        assumeTrue(SmartLensMode.Fast in readSmartLensModels(compose.activity))
        val file = File.createTempFile("viewer-lens-video-", ".mp4", compose.activity.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open(asset).use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            val cover = FolderCover(Uri.fromFile(file), true, MediaRecency(0, 0, 0))
            val item = AlbumMedia(cover, file.name, 160f / 96f, "video/mp4")
            compose.setContent { MediaViewer(1, { item.takeIf { _ -> it == 0 } }, 0, null, null, { _, _, _ -> }, {}, null, { _, _ -> }, {}) }
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_play)), 20_000)
            description(R.string.viewer_adjust).performClick()
            text(R.string.viewer_sr_title).performClick()
            text(R.string.viewer_sr_fast).performClick()
            text(R.string.viewer_sr_pause).assertExists()
            description(R.string.viewer_adjust_close).performClick()
            description(R.string.viewer_play).performClick()
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_pause)), 20_000)
            SystemClock.sleep(700)
            description(R.string.viewer_pause).performClick()
            description(R.string.viewer_adjust).performClick()
            text(R.string.viewer_sr_title).performClick()
            compose.waitUntilExactlyOneExists(hasContentDescription(compose.activity.getString(R.string.viewer_sr_move)), 20_000)
            description(R.string.viewer_sr_size).performSemanticsAction(SemanticsActions.SetProgress) {
                assertTrue(it(0.08f))
            }
            text(R.string.viewer_sr_apply).performClick()
            waitForLensResult()
            if (hdr) compose.runOnIdle { assertEquals(ActivityInfo.COLOR_MODE_HDR, compose.activity.window.colorMode) }
            description(R.string.viewer_adjust_close).performClick()
            description(R.string.viewer_play).performClick()
            description(R.string.viewer_sr_move).assertDoesNotExist()
        } finally {
            file.delete()
        }
    }

    private fun waitForLensResult() {
        compose.waitUntilExactlyOneExists(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription, compose.activity.getString(R.string.viewer_sr_applied),
            ),
            75_000,
        )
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
