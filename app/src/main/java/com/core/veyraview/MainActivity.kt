package com.core.veyraview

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
import androidx.lifecycle.Lifecycle
import com.core.veyraview.data.MediaAccess
import com.core.veyraview.data.mediaAccess
import com.core.veyraview.data.mediaPermissions
import com.core.veyraview.ui.gallery.GalleryScreen
import com.core.veyraview.ui.settings.AppSettingsActivity
import com.core.veyraview.ui.theme.VeyraViewTheme

class MainActivity : ComponentActivity() {
    private val refresh = mutableIntStateOf(0)
    private val albumRefresh = mutableIntStateOf(0)
    private val mediaHandler = Handler(Looper.getMainLooper())
    private val refreshMedia = Runnable { refresh.intValue++ }
    private var observedAccess: MediaAccess? = null
    private val mediaObserver = object : ContentObserver(mediaHandler) {
        override fun onChange(selfChange: Boolean) {
            albumRefresh.intValue++
            mediaHandler.removeCallbacks(refreshMedia)
            mediaHandler.postDelayed(refreshMedia, 250L)
        }
    }
    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshNow()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) observeMediaChanges()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                    albumRefreshToken = albumRefresh.intValue,
                    access = mediaAccess(this),
                    onRequestAccess = { requestPermissions.launch(mediaPermissions()) },
                    onOpenSettings = { AppSettingsActivity.open(this) },
                    onRefresh = ::refreshNow,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshNow()
        observeMediaChanges()
    }

    override fun onPause() {
        contentResolver.unregisterContentObserver(mediaObserver)
        mediaHandler.removeCallbacks(refreshMedia)
        observedAccess = null
        super.onPause()
    }

    private fun refreshNow() {
        refresh.intValue++
        albumRefresh.intValue++
    }

    private fun observeMediaChanges() {
        val access = mediaAccess(this)
        if (access == observedAccess) return

        contentResolver.unregisterContentObserver(mediaObserver)
        observedAccess = access
        if (!access.canRead) return

        val volumes = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.getExternalVolumeNames(this) + MediaStore.VOLUME_EXTERNAL
        } else {
            setOf("external")
        }
        for (volume in volumes) {
            if (access.photos || access.selected) observeCollection(MediaStore.Images.Media.getContentUri(volume))
            if (access.videos || access.selected) observeCollection(MediaStore.Video.Media.getContentUri(volume))
        }
    }

    private fun observeCollection(uri: Uri) {
        try {
            contentResolver.registerContentObserver(uri, true, mediaObserver)
        } catch (_: SecurityException) {
            // Media access can change between checking permissions and registering.
        }
    }
}
