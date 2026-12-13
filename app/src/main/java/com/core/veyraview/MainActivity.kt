package com.core.veyraview

import android.Manifest
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.core.veyraview.data.MediaAccess
import com.core.veyraview.data.canReadPhotoLocation
import com.core.veyraview.data.mediaAccess
import com.core.veyraview.data.mediaPermissions
import com.core.veyraview.ui.gallery.GalleryScreen
import com.core.veyraview.ui.settings.AppSettingsActivity
import com.core.veyraview.ui.theme.VeyraViewTheme
import com.core.veyraview.ui.viewer.deleteRetiredEnhancementFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val PhotoLocationRequested = "photo_location_requested"

class MainActivity : ComponentActivity() {
    private val refresh = mutableIntStateOf(0)
    private val access = mutableStateOf(MediaAccess(photos = false, videos = false, selected = false))
    private val photoLocationAllowed = mutableStateOf(false)
    private var resumed = false
    private var pendingMediaRefresh = false
    private val mediaHandler = Handler(Looper.getMainLooper())
    private val refreshMedia = Runnable { refreshNow() }
    private var observedAccess: MediaAccess? = null
    private var observedVolumes: Set<String>? = null
    private val mediaObserver = object : ContentObserver(mediaHandler) {
        override fun onChange(selfChange: Boolean) {
            // Watch during a pause, but defer list updates until the activity is visible again.
            pendingMediaRefresh = true
            if (!resumed) return
            mediaHandler.removeCallbacks(refreshMedia)
            mediaHandler.postDelayed(refreshMedia, 250L)
        }
    }
    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        updateMediaAccess()
        refreshNow()
        if (resumed) requestPhotoLocationIfNeeded()
    }
    private val requestPhotoLocation = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        photoLocationAllowed.value = canReadPhotoLocation(this)
    }
    private val openSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val accessChanged = updateMediaAccess()
        if (accessChanged || (result.resultCode == RESULT_OK && access.value.selected && !access.value.full)) refreshNow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch(Dispatchers.IO) {
            deleteRetiredEnhancementFiles(filesDir, cacheDir)
        }
        access.value = mediaAccess(this)
        photoLocationAllowed.value = canReadPhotoLocation(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        setContent {
            VeyraViewTheme(darkTheme = true, dynamicColor = false) {
                GalleryScreen(
                    refreshToken = refresh.intValue,
                    access = access.value,
                    photoLocationAllowed = photoLocationAllowed.value,
                    onRequestAccess = { requestPermissions.launch(mediaPermissions()) },
                    onOpenSettings = { openSettings.launch(Intent(this, AppSettingsActivity::class.java)) },
                    onRetry = ::refreshNow,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (updateMediaAccess() || pendingMediaRefresh) refreshNow()
    }

    override fun onPostResume() {
        super.onPostResume()
        requestPhotoLocationIfNeeded()
    }

    private fun requestPhotoLocationIfNeeded() {
        if (Build.VERSION.SDK_INT < 29 || photoLocationAllowed.value) return
        val media = access.value
        if (!media.photos && !media.selected) return
        val preferences = getPreferences(MODE_PRIVATE)
        if (preferences.getBoolean(PhotoLocationRequested, false)) return
        preferences.edit().putBoolean(PhotoLocationRequested, true).apply()
        requestPhotoLocation.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    override fun onPause() {
        resumed = false
        mediaHandler.removeCallbacks(refreshMedia)
        super.onPause()
    }

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(mediaObserver)
        super.onDestroy()
    }

    private fun refreshNow() {
        mediaHandler.removeCallbacks(refreshMedia)
        pendingMediaRefresh = false
        refresh.intValue++
    }

    private fun updateMediaAccess(): Boolean {
        val latestAccess = mediaAccess(this)
        photoLocationAllowed.value = canReadPhotoLocation(this)
        val accessChanged = latestAccess != access.value
        access.value = latestAccess
        val volumes = when {
            !latestAccess.canRead -> emptySet()
            Build.VERSION.SDK_INT >= 29 -> MediaStore.getExternalVolumeNames(this) + MediaStore.VOLUME_EXTERNAL
            else -> setOf("external")
        }
        val previousVolumes = observedVolumes
        if (latestAccess != observedAccess || volumes != previousVolumes) {
            contentResolver.unregisterContentObserver(mediaObserver)
            observedAccess = latestAccess
            observedVolumes = volumes
            for (volume in volumes) {
                if (latestAccess.photos || latestAccess.selected) observeCollection(MediaStore.Images.Media.getContentUri(volume))
                if (latestAccess.videos || latestAccess.selected) observeCollection(MediaStore.Video.Media.getContentUri(volume))
            }
        }
        return accessChanged || (previousVolumes != null && volumes != previousVolumes)
    }

    private fun observeCollection(uri: Uri) {
        try {
            contentResolver.registerContentObserver(uri, true, mediaObserver)
        } catch (_: SecurityException) {
            // Media access can change between checking permissions and registering.
            observedAccess = null
        }
    }
}
