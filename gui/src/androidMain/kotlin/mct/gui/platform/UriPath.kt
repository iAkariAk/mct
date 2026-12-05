package mct.gui.platform

import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.absolutePath

/** Maps a picked `content://` URI to a `/storage/…` path; returns `null` when it has no filesystem path. */
fun PlatformFile.uriToRealPath(): String? {
    val raw = absolutePath()
    if (!raw.startsWith("content://")) return raw
    val uri = Uri.parse(raw)

    // Android 13+'s photo picker returns `content://media/picker/…/<id>`, which `getDocumentId` rejects; the tail is the MediaStore row.
    if (uri.authority == "media") {
        val id = uri.pathSegments.lastOrNull()?.toLongOrNull() ?: return null
        return runCatching {
            appContext.contentResolver
                .query(
                    MediaStore.Files.getContentUri("external"),
                    arrayOf("_data"),
                    "_id=?",
                    arrayOf(id.toString()),
                    null,
                )
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
    }

    val documentId = runCatching {
        if (uri.pathSegments.firstOrNull() == "tree") DocumentsContract.getTreeDocumentId(uri)
        else DocumentsContract.getDocumentId(uri)
    }.getOrNull() ?: return null

    return when (uri.authority) {
        // The file manager's own provider: `primary:Dir/file` or `1234-5678:Dir/file`.
        "com.android.externalstorage.documents" -> {
            val volume = documentId.substringBefore(':', "")
            val relative = documentId.substringAfter(':', "")
            val root = when {
                volume.isEmpty() || volume.equals("primary", ignoreCase = true) ->
                    Environment.getExternalStorageDirectory().absolutePath

                else -> "/storage/$volume"
            }
            if (relative.isEmpty()) root else "$root/$relative"
        }

        // `raw:/storage/...` is a real path; an opaque id or `msf:<id>` needs a `_data` query on this provider's uri.
        "com.android.providers.downloads.documents" -> {
            val raw = documentId.removePrefix("raw:").takeIf { it.startsWith("/") }
            if (raw != null) {
                raw
            } else {
                runCatching {
                    val id = documentId.removePrefix("msf:")
                    appContext.contentResolver
                        .query(
                            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            arrayOf("_data"),
                            "_id=?",
                            arrayOf(id),
                            null,
                        )
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                }.getOrNull()
            }
        }

        // Document id is `<kind>:<media id>`; the path is one query away.
        "com.android.providers.media.documents" -> runCatching {
            val parts = documentId.split(':', limit = 2)
            val collection = when (parts[0]) {
                "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                else -> MediaStore.Files.getContentUri("external")
            }
            appContext.contentResolver
                .query(collection, arrayOf("_data"), "_id=?", arrayOf(parts[1]), null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()

        else -> null
    }
}
