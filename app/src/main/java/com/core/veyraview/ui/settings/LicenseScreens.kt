package com.core.veyraview.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.core.veyraview.R

@Composable
internal fun LicenseList(entries: List<LicenseEntry>, modifier: Modifier, onSelect: (String) -> Unit) {
    val groups = entries.groupBy(LicenseEntry::category)
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 16.dp)) {
        for (category in LicenseCategory.entries) {
            val group = groups[category] ?: continue
            item { LicenseHeading(stringResource(category.title)) }
            items(group, key = { it.id }) { entry ->
                SettingsRow(entry.displayTitle(), entry.license, onClick = { onSelect(entry.id) })
            }
        }
    }
}

@Composable
internal fun LicenseDetail(entry: LicenseEntry, modifier: Modifier, onOpenDocument: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    var linkError by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        if (entry.upstreamName != entry.displayName) item { LicenseMetadata(entry.upstreamName) }
        entry.license?.let { item { LicenseMetadata(it) } }
        if (entry.documents.isNotEmpty()) {
            item { LicenseHeading(stringResource(R.string.licenses_documents)) }
            items(entry.documents, key = { it.path }) { document ->
                SettingsRow(stringResource(document.type.title), document.displayName()) {
                    onOpenDocument(document.path)
                }
            }
        }
        if (entry.components.isNotEmpty()) {
            item { LicenseHeading(stringResource(R.string.licenses_component_versions)) }
            items(entry.components) { LicenseMetadata(it) }
        }
        if (entry.sources.isNotEmpty() || entry.revision != null) {
            item { LicenseHeading(stringResource(R.string.licenses_sources)) }
            entry.revision?.let { item { LicenseMetadata(stringResource(R.string.licenses_revision, it)) } }
            items(entry.sources) { url ->
                TextButton(
                    onClick = {
                        linkError = try {
                            uriHandler.openUri(url)
                            false
                        } catch (_: IllegalArgumentException) {
                            true
                        }
                    },
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) { Text(url) }
            }
            if (linkError) item { LicenseMetadata(stringResource(R.string.licenses_link_error)) }
        }
    }
}

@Composable
internal fun LicenseDocumentPage(
    entry: LicenseEntry,
    document: LicenseDocument,
    repository: LicenseRepository,
    modifier: Modifier,
) {
    val result by produceState<Result<List<String>>?>(null, document, repository) {
        value = repository.readDocument(document)
    }
    val blocks = result?.getOrNull()
    when {
        result == null -> LicenseMessage(R.string.licenses_loading, modifier)
        blocks == null -> LicenseMessage(R.string.licenses_document_error, modifier)
        else -> LazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(
                    entry.displayTitle(),
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                document.displayName()?.let { LicenseMetadata(it) }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            items(blocks.size) { index ->
                SelectionContainer {
                    Text(
                        blocks[index],
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }
}

@Composable
internal fun LicenseEntry.displayTitle(): String = when (id) {
    "adaptive-lut" -> stringResource(R.string.licenses_adaptive_lut)
    else -> displayName
}

@Composable
private fun LicenseDocument.displayName(): String? = name ?: if (path.startsWith("licenses/embedded/")) {
    stringResource(R.string.licenses_embedded_document)
} else null

@Composable
internal fun LicenseMessage(@StringRes message: Int, modifier: Modifier) {
    Box(modifier.padding(16.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LicenseHeading(title: String) {
    Text(
        title,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun LicenseMetadata(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}
