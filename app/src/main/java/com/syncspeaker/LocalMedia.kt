package com.syncspeaker

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.util.UUID

/** Turns a song picked from the phone's storage into a queue item. */
object LocalMedia {
    fun toQueueItem(ctx: Context, uri: Uri): QueueItem {
        try {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
        var title: String? = null
        var artist: String? = null
        var durationMs = 0L
        try {
            MediaMetadataRetriever().apply {
                setDataSource(ctx, uri)
                title = extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                artist = extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                durationMs = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                release()
            }
        } catch (_: Exception) {
        }
        if (title.isNullOrBlank()) title = displayName(ctx, uri)?.substringBeforeLast('.') ?: "Song"
        return QueueItem(UUID.randomUUID().toString(), title!!, artist ?: "On this phone", durationMs, null, Source.Local(uri.toString()))
    }

    private fun displayName(ctx: Context, uri: Uri): String? = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }
}
