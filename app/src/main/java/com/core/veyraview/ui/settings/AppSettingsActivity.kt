package com.core.veyraview.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.core.veyraview.BuildConfig
import com.core.veyraview.R
import com.core.veyraview.data.MediaAccess
import com.core.veyraview.data.mediaAccess
import com.core.veyraview.ui.theme.VeyraViewTheme

private const val PermissionSettingsVisited = "permissionSettingsVisited"

internal class AppSettingsActivity : ComponentActivity() {
    private var access by mutableStateOf(MediaAccess(photos = false, videos = false, selected = false))
    private var permissionSettingsVisited = false
    private val managePermissions = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        permissionSettingsVisited = true
        setResult(RESULT_OK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        permissionSettingsVisited = savedInstanceState?.getBoolean(PermissionSettingsVisited) == true
        if (permissionSettingsVisited) setResult(RESULT_OK)
        enableEdgeToEdge()
        setContent {
            VeyraViewTheme(dynamicColor = false) {
                AppSettings(
                    access = access,
                    onClose = ::finish,
                    onManagePermissions = {
                        managePermissions.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", packageName, null)
                        })
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        access = mediaAccess(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(PermissionSettingsVisited, permissionSettingsVisited)
    }
}

private enum class SettingsPage(val title: Int) {
    Home(R.string.gallery_settings),
    About(R.string.settings_about),
    Permissions(R.string.settings_permissions),
    Licenses(R.string.licenses_title),
}

@Composable
private fun AppSettings(access: MediaAccess, onClose: () -> Unit, onManagePermissions: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.Home) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDocumentPath by rememberSaveable { mutableStateOf<String?>(null) }
    val stateHolder = rememberSaveableStateHolder()
    val context = LocalContext.current
    val repository = remember(context.assets) { LicenseRepository(context.assets) }
    val showingLicenses = page == SettingsPage.Licenses
    val index by produceState<Result<List<LicenseEntry>>?>(null, showingLicenses, repository) {
        if (showingLicenses && value?.isSuccess != true) value = repository.readIndex()
    }
    val entries = index?.getOrNull()
    val selectedEntry = entries?.find { it.id == selectedId }
    val selectedDocument = selectedEntry?.documents?.find { it.path == selectedDocumentPath }
    val title = when {
        showingLicenses && selectedDocument != null -> stringResource(selectedDocument.type.title)
        showingLicenses && selectedEntry != null -> selectedEntry.displayTitle()
        else -> stringResource(page.title)
    }
    val goBack = {
        when {
            selectedDocumentPath != null -> {
                stateHolder.removeState("document/$selectedId/$selectedDocumentPath")
                selectedDocumentPath = null
            }
            selectedId != null -> {
                stateHolder.removeState("detail/${selectedId}")
                selectedId = null
            }
            page == SettingsPage.Licenses -> {
                stateHolder.removeState("licenses")
                page = SettingsPage.Home
            }
            page == SettingsPage.Permissions -> page = SettingsPage.About
            page == SettingsPage.About -> page = SettingsPage.Home
            else -> onClose()
        }
    }
    BackHandler(enabled = page != SettingsPage.Home, onBack = goBack)

    Scaffold(
        topBar = {
            Surface {
                Row(
                    Modifier.fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .heightIn(min = 56.dp).padding(start = 4.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = goBack) {
                        Icon(painterResource(R.drawable.ic_settings_back), stringResource(R.string.settings_back))
                    }
                    Text(
                        title,
                        Modifier.padding(vertical = 8.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
        },
    ) { insets ->
        Crossfade(
            targetState = page,
            modifier = Modifier.fillMaxSize().padding(insets),
            animationSpec = tween(160),
            label = "Settings page",
        ) { displayedPage ->
            val modifier = Modifier.fillMaxSize()
            when (displayedPage) {
                SettingsPage.Home -> LazyColumn(modifier) {
                    item { SettingsRow(stringResource(R.string.settings_about), onClick = { page = SettingsPage.About }) }
                    item { SettingsRow(stringResource(R.string.licenses_title), onClick = { page = SettingsPage.Licenses }) }
                }
                SettingsPage.About -> LazyColumn(modifier) {
                    item { SettingsRow(stringResource(R.string.settings_version), BuildConfig.VERSION_NAME) }
                    item { SettingsRow(stringResource(R.string.settings_permissions), onClick = { page = SettingsPage.Permissions }) }
                }
                SettingsPage.Permissions -> PermissionSettings(access, modifier, onManagePermissions)
                SettingsPage.Licenses -> {
                    when {
                        index == null -> LicenseMessage(R.string.licenses_loading, modifier)
                        entries == null -> LicenseMessage(R.string.licenses_index_error, modifier)
                        selectedId == null -> stateHolder.SaveableStateProvider("licenses") {
                            LicenseList(entries, modifier) { selectedId = it }
                        }
                        selectedEntry == null -> LicenseMessage(R.string.licenses_entry_error, modifier)
                        selectedDocumentPath == null -> stateHolder.SaveableStateProvider("detail/${selectedEntry.id}") {
                            LicenseDetail(selectedEntry, modifier) { selectedDocumentPath = it }
                        }
                        selectedDocument == null -> LicenseMessage(R.string.licenses_entry_error, modifier)
                        else -> stateHolder.SaveableStateProvider("document/${selectedEntry.id}/${selectedDocument.path}") {
                            LicenseDocumentPage(selectedEntry, selectedDocument, repository, modifier)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionSettings(access: MediaAccess, modifier: Modifier, onManagePermissions: () -> Unit) {
    LazyColumn(modifier) {
        item {
            SettingsRow(
                stringResource(R.string.settings_permission_photos),
                stringResource(permissionStatus(access.photos, access.selected)),
            )
        }
        item {
            SettingsRow(
                stringResource(R.string.settings_permission_videos),
                stringResource(permissionStatus(access.videos, access.selected)),
            )
        }
        item { SettingsRow(stringResource(R.string.settings_permission_manage), onClick = onManagePermissions) }
    }
}

private fun permissionStatus(granted: Boolean, selected: Boolean): Int = when {
    granted -> R.string.settings_permission_granted
    selected -> R.string.settings_permission_selected
    else -> R.string.settings_permission_denied
}

@Composable
internal fun SettingsRow(title: String, description: String? = null, onClick: (() -> Unit)? = null) {
    val interaction = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).then(interaction).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!description.isNullOrBlank()) {
                Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (onClick != null) Icon(painterResource(R.drawable.ic_settings_chevron), contentDescription = null)
    }
}
