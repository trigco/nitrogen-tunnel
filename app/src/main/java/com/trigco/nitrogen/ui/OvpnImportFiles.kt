package com.trigco.nitrogen.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.trigco.nitrogen.core.OvpnExternalFiles
import com.trigco.nitrogen.data.ProfileNit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reading picked/shared import files (slice D): one .ovpn plus
 * its ca.crt/client.key/ta.key/p12 companions, a .zip bundle,
 * or several .ovpn sharing companions. Bytes stay in memory;
 * companions are inlined by [OvpnExternalFiles] and the result
 * is stored Keystore-encrypted with the profile.
 */
internal object OvpnImportFiles {

    fun displayName(context: Context, uri: Uri): String {
        val queried = try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)
                else null
            }
        } catch (_: Exception) {
            null
        }
        return queried?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "file"
    }

    /** Read every uri, capped; keyed by display name. */
    suspend fun readAll(
        context: Context,
        uris: List<Uri>,
    ): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        val out = linkedMapOf<String, ByteArray>()
        for (uri in uris) {
            val name = displayName(context, uri)
            val bytes = context.contentResolver
                .openInputStream(uri)?.use { input ->
                    val data = input.readBytes()
                    if (data.size > ProfileNit.MAX_FILE_BYTES &&
                        data.size >
                        OvpnExternalFiles.MAX_COMPANION_BYTES) {
                        throw IllegalStateException(
                            "\"$name\" is too large to import.",
                        )
                    }
                    data
                } ?: throw IllegalStateException(
                    "Could not open \"$name\".",
                )
            // Same display name twice: keep both under a
            // suffixed key so ambiguity is reported, not hidden.
            var key = name
            var n = 2
            while (out.containsKey(key)) key = "$name (${n++})"
            out[key] = bytes
        }
        out
    }

    /**
     * Route a multi-file selection to the import sheet: a zip
     * or single profile goes as-is; .ovpn + companions carries
     * the companions; several .ovpn carry the rest as choices.
     */
    fun postSelection(files: Map<String, ByteArray>) {
        if (files.isEmpty()) return
        val zip = files.entries.firstOrNull {
            OvpnExternalFiles.isZip(it.value) ||
                it.key.lowercase().endsWith(".zip")
        }
        if (zip != null && files.size == 1) {
            PendingNitImport.post(zip.value, zip.key)
            return
        }
        val configs = files.filterKeys {
            it.lowercase().endsWith(".ovpn")
        }
        if (configs.isEmpty()) {
            // Not an OpenVPN bundle (.nit/.conf/link file):
            // first file keeps the existing unified handling.
            val first = files.entries.first()
            PendingNitImport.post(first.value, first.key)
            return
        }
        val companions = files.filterKeys { it !in configs.keys }
            .toMutableMap()
        if (zip != null) companions[zip.key] = zip.value
        val first = configs.entries.first()
        PendingNitImport.post(
            bytes = first.value,
            fileName = first.key,
            companions = companions,
            altConfigs = configs.entries.drop(1).map {
                it.key to it.value.toString(Charsets.UTF_8)
            },
        )
    }
}
