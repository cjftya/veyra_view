package com.core.veyraview

import android.Manifest.permission.READ_MEDIA_IMAGES
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.core.veyraview.data.AlbumChanged
import com.core.veyraview.data.AlbumPageSize
import com.core.veyraview.data.AlbumRepository
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.MediaAccess
import com.core.veyraview.data.MediaFolder
import com.core.veyraview.data.MediaRecency
import com.core.veyraview.data.albumRecencyNewestFirst
import com.core.veyraview.data.mediaAccess
import com.core.veyraview.ui.gallery.AlbumAnchor
import com.core.veyraview.ui.gallery.AlbumLoadKey
import com.core.veyraview.ui.gallery.AlbumScreen
import com.core.veyraview.ui.gallery.AlbumSession
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
@OptIn(ExperimentalTestApi::class)
class AlbumPagingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver get() = context.contentResolver
    private val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
    private val images = MediaStore.Images.Media.getContentUri(volume)
    private val videos = MediaStore.Video.Media.getContentUri(volume)

    @Before
    fun grantReadPermissions() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.grantRuntimePermission(context.packageName, READ_MEDIA_IMAGES)
        automation.grantRuntimePermission(context.packageName, READ_MEDIA_VIDEO)
    }

    @Test
    fun pagesMatchMaterializedReferenceAndRestoreAfterExternalChanges() = runBlocking {
        val directory = "DCIM/VeyraPaging-${UUID.randomUUID()}/"
        val folderId = "$volume/${directory.trimEnd('/')}"
        val access = mediaAccess(context)
        assertTrue(access.full)
        val base = 1_740_000_000_000L
        try {
            insertFixtures(directory, 415, includeVideos = true)
            val missingDate = insert(directory, "missing-date.jpg", false, null)
            insert(directory + "subfolder/", "nested.jpg", false, base)
            val started = SystemClock.elapsedRealtime()
            val expected = fullReference(directory)
            Log.i("VeyraAlbumTest", "fixture_reference_ms=${SystemClock.elapsedRealtime() - started} count=${expected.size}")
            assertEquals(416, expected.size)
            assertEquals(0L, expected.first { it.uri == missingDate }.recency.takenAtMillis)

            val anchor = expected[255].uri
            AlbumRepository(context, access, folderId).use { repository ->
                val count = repository.count()
                assertEquals(expected.size, count)
                repository.prepareDates()
                val first = repository.page(0, count, null)
                assertEquals(expected.take(AlbumPageSize).map { it.uri }, first.items.map { it.cover.uri })
                val index = repository.buildIndex(count)
                val middle = repository.page(200, count, null, before = first.items.last())
                val end = repository.page(400, count, index)
                val reverse = repository.page(200, count, null, after = end.items.first())
                assertEquals(middle, reverse)
                val pages = first.items + middle.items + end.items
                assertEquals(expected.map { it.uri }, pages.map { it.cover.uri })
                assertEquals(expected.first { it.uri == missingDate }.recency,
                    pages.first { it.cover.uri == missingDate }.cover.recency)
                assertEquals(255, repository.rankOf(anchor, index))
                assertEquals(null, repository.rankOf(anchor.buildUpon().appendPath("9").build(), index))

                assertEquals(1, resolver.delete(expected[100].uri, null, null))
                assertEquals(1, resolver.delete(expected[210].uri, null, null))
                assertEquals(1, resolver.delete(missingDate, null, null))
                insert(directory, "replacement.jpg", false, base + 10_000)
                val stale = runCatching { repository.page(200, count, index) }.exceptionOrNull()
                assertTrue("Old generation was accepted: $stale", stale is AlbumChanged)
            }

            val changed = fullReference(directory)
            val anchorRank = changed.indexOfFirst { it.uri == anchor }
            assertEquals(414, changed.size)
            assertNotEquals(255, anchorRank)
            withContext(Dispatchers.Main) {
                val session = AlbumSession()
                val entry = AlbumLoadKey(access, refreshToken = 0)
                val reload = entry.copy(refreshToken = 1)
                val job = launch { session.run(context, folderId) }
                try {
                    session.request(entry)
                    await { session.windowFor(entry)?.state?.ready == true }
                    val entryWindow = checkNotNull(session.windowFor(entry))
                    assertEquals(changed.first().uri, entryWindow.item(0)?.cover?.uri)
                    session.request(entry, AlbumAnchor(255, anchor.toString()))
                    delay(50)
                    assertSame(entryWindow, session.windowFor(entry))

                    session.request(reload, AlbumAnchor(255, anchor.toString()))
                    await { session.windowFor(reload)?.state?.ready == true }
                    val window = checkNotNull(session.windowFor(reload))
                    assertEquals(anchorRank, window.state.restoredRank)
                    assertEquals(anchor, window.item(anchorRank)?.cover?.uri)
                    window.request(402, 1)
                    window.request(190, -1)
                    window.request(413, 1)
                    await { window.item(413)?.cover?.uri == changed.last().uri }
                    window.request(295, -1)
                    window.request(1, -1)
                    await { window.item(1)?.cover?.uri == changed[1].uri }
                    assertTrue(window.state.pages.size <= 3)
                    assertEquals(414, window.state.count)

                    val revoked = reload.copy(access = MediaAccess(photos = false, videos = false, selected = false))
                    assertNull(session.windowFor(revoked))
                    session.request(revoked)
                    await { session.windowFor(revoked)?.state?.ready == true }
                    assertEquals(0, session.windowFor(revoked)?.state?.count)
                } finally {
                    job.cancelAndJoin()
                }
            }
        } finally {
            listOf(images, videos).forEach {
                resolver.delete(it, "${MediaColumns.RELATIVE_PATH} IN (?, ?)", arrayOf(directory, directory + "subfolder/"))
            }
        }
    }

    @Test
    fun fastScrollDragMovesTheAlbumBeforeReleaseAndKeepsTheDestination() {
        val name = "VeyraScrub-${UUID.randomUUID()}"
        val path = "DCIM/$name/"
        val count = 415
        try {
            insertFixtures(path, count, includeVideos = false)
            waitForStableMediaStore()
            val top = fullReference(path).first()
            val folder = MediaFolder("$volume/${path.trimEnd('/')}", name, count, FolderCover(top.uri, false, top.recency))
            val access = mediaAccess(context)
            val refresh = mutableIntStateOf(0)
            compose.setContent {
                val session = remember { AlbumSession() }
                LaunchedEffect(session) { session.run(context, folder.id) }
                AlbumScreen(
                    folder = folder,
                    loadKey = AlbumLoadKey(access, refresh.intValue),
                    session = session,
                    coverPreview = null,
                    entered = true,
                    active = true,
                    sharedCard = { _, modifier: Modifier -> modifier },
                    onBack = {},
                )
            }
            val position = hasText("/ $count", substring = true)
            try {
                compose.waitUntilExactlyOneExists(position, 35_000)
            } catch (error: ComposeTimeoutException) {
                throw AssertionError(compose.onRoot().printToString(), error)
            }
            compose.onRoot().performTouchInput {
                swipe(Offset(width * 0.8f, height * 0.55f), Offset(width * 0.25f, height * 0.55f))
            }
            val slider = context.getString(R.string.album_fast_scroll)
            compose.waitUntilExactlyOneExists(hasContentDescription(slider), 5_000)
            val scrollAxis = SemanticsProperties.HorizontalScrollAxisRange
            val album = compose.onNode(SemanticsMatcher.keyIsDefined(scrollAxis))
            val beforeDrag = album.fetchSemanticsNode().config[scrollAxis].value()
            compose.onNodeWithContentDescription(slider).performTouchInput {
                down(Offset(width * 0.14f, height / 2f))
                moveTo(Offset(width * 0.91f, height / 2f))
            }
            try {
                compose.waitUntil(5_000) { album.fetchSemanticsNode().config[scrollAxis].value() > beforeDrag + 20f }
            } finally {
                compose.onRoot().performTouchInput { up() }
            }
            compose.waitUntil(8_000) {
                val text = compose.onNode(position).fetchSemanticsNode().config[SemanticsProperties.Text].first().text
                val firstRank = text.takeWhile { it.isDigit() }.toIntOrNull()
                firstRank != null && firstRank in 320..400
            }
            val destination = album.fetchSemanticsNode().config[scrollAxis].value()
            compose.runOnIdle { refresh.intValue++ }
            compose.waitUntil(35_000) {
                val restored = compose.onAllNodes(SemanticsMatcher.keyIsDefined(scrollAxis))
                    .fetchSemanticsNodes().singleOrNull()?.config?.get(scrollAxis)?.value()
                restored != null && abs(restored - destination) < 0.01f
            }
        } finally {
            resolver.delete(images, "${MediaColumns.RELATIVE_PATH} = ?", arrayOf(path))
        }
    }

    private suspend fun await(predicate: () -> Boolean) = withTimeout(15_000) {
        while (!predicate()) delay(20)
    }

    private fun waitForStableMediaStore() {
        val timeout = SystemClock.elapsedRealtime() + 45_000
        var previous = MediaStore.getGeneration(context, volume)
        var quietSince = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() < timeout) {
            SystemClock.sleep(300)
            val current = MediaStore.getGeneration(context, volume)
            val now = SystemClock.elapsedRealtime()
            if (current != previous) quietSince = now
            else if (now - quietSince >= 1_500) return
            previous = current
        }
        throw AssertionError("Test data was still being scanned by MediaStore")
    }

    private fun insertFixtures(path: String, count: Int, includeVideos: Boolean) {
        val base = 1_740_000_000_000L
        val rows = (0 until count).groupBy { includeVideos && it % 9 == 0 }
        rows.forEach { (video, positions) ->
            val suffix = if (video) "mp4" else "jpg"
            val values = positions.map {
                val date = if (includeVideos && it < 20) base else base - it * 86_400_000L
                values(path, "fixture-$it.$suffix", video, date)
            }
            assertEquals(positions.size, resolver.bulkInsert(if (video) videos else images, values.toTypedArray()))
        }
    }

    private fun insert(path: String, name: String, video: Boolean, date: Long?): Uri =
        checkNotNull(resolver.insert(if (video) videos else images, values(path, name, video, date)))

    private fun values(path: String, name: String, video: Boolean, date: Long?) = ContentValues().apply {
        put(MediaColumns.RELATIVE_PATH, path)
        put(MediaColumns.DISPLAY_NAME, name)
        put(MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/jpeg")
        if (date != null) put(MediaColumns.DATE_TAKEN, date)
    }

    private data class Reference(val uri: Uri, val recency: MediaRecency)

    private fun fullReference(path: String): List<Reference> {
        val rows = mutableListOf<Reference>()
        val columns = arrayOf(MediaColumns._ID, MediaColumns.DATE_MODIFIED, MediaColumns.DATE_ADDED, MediaColumns.DATE_TAKEN)
        for (uri in listOf(images, videos)) {
            checkNotNull(resolver.query(uri, columns, "${MediaColumns.RELATIVE_PATH} = ?", arrayOf(path), null)).use {
                while (it.moveToNext()) {
                    val id = it.getLong(0)
                    rows.add(Reference(ContentUris.withAppendedId(uri, id), MediaRecency(it.getLong(1), it.getLong(2), id, it.getLong(3))))
                }
            }
        }
        return rows.sortedWith(compareBy(albumRecencyNewestFirst) { item: Reference -> item.recency }.thenBy { it.uri.toString() })
    }
}
