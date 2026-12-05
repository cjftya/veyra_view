package com.core.veyraview.ui.settings

import android.content.res.AssetManager
import androidx.annotation.StringRes
import com.core.veyraview.R
import java.io.IOException
import java.io.InputStreamReader
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class LicenseCategory(@get:StringRes val title: Int) {
    AI_MODEL(R.string.licenses_models),
    LIBRARY(R.string.licenses_libraries),
    OTHER(R.string.licenses_other),
}

internal enum class LicenseDocumentType(@get:StringRes val title: Int) {
    LICENSE(R.string.licenses_license),
    NOTICE(R.string.licenses_notice),
    THIRD_PARTY(R.string.licenses_third_party),
}

internal data class LicenseDocument(val type: LicenseDocumentType, val path: String, val name: String?)

internal data class LicenseEntry(
    val id: String,
    val category: LicenseCategory,
    val displayName: String,
    val upstreamName: String,
    val revision: String?,
    val license: String?,
    val sources: List<String>,
    val components: List<String>,
    val documents: List<LicenseDocument>,
)

internal class LicenseRepository(private val assets: AssetManager) {
    suspend fun readIndex(): Result<List<LicenseEntry>> = withContext(Dispatchers.IO) {
        try {
            val index = JSONObject(reader("licenses/index.json").use { it.readText() })
            require(index.getInt("schemaVersion") == 1)
            val entries = index.getJSONArray("entries").map { readEntry(getJSONObject(it)) }
            require(entries.isNotEmpty() && entries.map(LicenseEntry::id).distinct().size == entries.size)
            Result.success(entries)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun readDocuments(entry: LicenseEntry): List<List<String>?> = withContext(Dispatchers.IO) {
        entry.documents.map { document ->
            try {
                reader(document.path).useLines { lines ->
                    lines.chunked(20).map { it.joinToString("\n") }.toList().takeIf { blocks ->
                        blocks.any(String::isNotBlank)
                    }
                }
            } catch (_: IOException) {
                null
            }
        }
    }

    private fun reader(path: String) = InputStreamReader(assets.open(path), Charsets.UTF_8.newDecoder()).buffered()

    private fun readEntry(json: JSONObject): LicenseEntry = with(json) {
        LicenseEntry(
            id = getString("id"),
            category = LicenseCategory.valueOf(getString("category")),
            displayName = getString("displayName"),
            upstreamName = getString("upstreamName"),
            revision = optString("revision").takeIf { it.isNotBlank() },
            license = optString("license").takeIf { it.isNotBlank() },
            sources = getJSONArray("sources").map { getString(it) }.filter { url ->
                val uri = URI(url)
                uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null
            },
            components = getJSONArray("components").map { getString(it) },
            documents = getJSONArray("documents").map {
                val doc = getJSONObject(it)
                LicenseDocument(
                    LicenseDocumentType.valueOf(doc.getString("type")),
                    doc.getString("path"),
                    doc.optString("name").takeIf { it.isNotBlank() },
                )
            },
        )
    }

    private inline fun <T> JSONArray.map(transform: JSONArray.(Int) -> T): List<T> =
        List(length()) { transform(it) }
}
