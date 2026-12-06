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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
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
    val stateHolder = rememberSaveableStateHolder()
    val context = LocalContext.current
    val repository = remember(context.assets) { LicenseRepository(context.assets) }
    val goBack = {
        when {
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
                        stringResource(page.title),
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
                    val index by produceState<Result<List<LicenseEntry>>?>(null, repository) {
                        value = repository.readIndex()
                    }
                    val entries = index?.getOrNull()
                    val detailId = selectedId
                    when {
                        index == null -> LicenseMessage(R.string.licenses_loading, modifier)
                        entries == null -> LicenseMessage(R.string.licenses_index_error, modifier)
                        detailId == null -> stateHolder.SaveableStateProvider("licenses") {
                            LicenseList(entries, modifier) { selectedId = it }
                        }
                        else -> stateHolder.SaveableStateProvider("detail/$detailId") {
                            val entry = entries.find { it.id == detailId }
                            if (entry == null) {
                                LicenseMessage(R.string.licenses_entry_error, modifier)
                            } else {
                                LicenseDetail(entry, repository, modifier)
                            }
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
private fun LicenseList(entries: List<LicenseEntry>, modifier: Modifier, onSelect: (String) -> Unit) {
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 16.dp)) {
        item { Text(stringResource(R.string.licenses_intro), Modifier.padding(16.dp)) }
        for (category in LicenseCategory.entries) {
            val group = entries.filter { it.category == category }
            if (group.isEmpty()) continue
            item { SectionHeading(stringResource(category.title)) }
            items(group, key = { it.id }) { entry ->
                SettingsRow(
                    entry.displayTitle(),
                    listOfNotNull(entry.upstreamName.takeIf { it != entry.displayName }, entry.license)
                        .joinToString(" · "),
                    onClick = { onSelect(entry.id) },
                )
            }
        }
    }
}

@Composable
private fun LicenseDetail(entry: LicenseEntry, repository: LicenseRepository, modifier: Modifier) {
    val documents by produceState<List<List<String>?>?>(null, entry, repository) {
        value = repository.readDocuments(entry)
    }
    val loaded = documents
    if (loaded == null) {
        LicenseMessage(R.string.licenses_loading, modifier)
        return
    }
    val uriHandler = LocalUriHandler.current
    var linkError by remember { mutableStateOf(false) }
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        item { SectionHeading(entry.displayTitle()) }
        if (entry.upstreamName != entry.displayName) item { DetailText(entry.upstreamName) }
        entry.license?.let { item { DetailText(it) } }
        entry.revision?.let { item { DetailText(it) } }
        if (entry.components.isNotEmpty()) {
            item { SectionHeading(stringResource(R.string.licenses_component_versions)) }
            items(entry.components) { DetailText(it) }
        }
        if (entry.sources.isNotEmpty()) {
            item { SectionHeading(stringResource(R.string.licenses_sources)) }
            items(entry.sources) { url ->
                TextButton(onClick = {
                    linkError = try {
                        uriHandler.openUri(url)
                        false
                    } catch (_: IllegalArgumentException) {
                        true
                    }
                }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(url) }
            }
            if (linkError) item { DetailText(stringResource(R.string.licenses_link_error)) }
        }
        noticeDocuments(entry, loaded)
    }
}

private fun LazyListScope.noticeDocuments(entry: LicenseEntry, documents: List<List<String>?>) {
    entry.documents.zip(documents).forEach { (document, blocks) ->
        item(key = "title/${document.path}") {
            val heading = stringResource(document.type.title)
            SectionHeading(listOfNotNull(heading, document.name).joinToString(" · "))
        }
        if (blocks == null) {
            item { DetailText(stringResource(R.string.licenses_document_error, document.path)) }
        } else {
            items(blocks.size, key = { "text/${document.path}/$it" }) { index ->
                SelectionContainer {
                    Text(
                        blocks[index],
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }
}

@Composable
private fun LicenseEntry.displayTitle(): String = when (id) {
    "adaptive-lut" -> stringResource(R.string.licenses_adaptive_lut)
    else -> displayName
}

@Composable
private fun LicenseMessage(message: Int, modifier: Modifier) {
    LazyColumn(modifier) { item { DetailText(stringResource(message)) } }
}

@Composable
private fun SectionHeading(title: String) {
    Text(
        title,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun DetailText(text: String) {
    Text(text, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
}

@Composable
private fun SettingsRow(title: String, description: String? = null, onClick: (() -> Unit)? = null) {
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
