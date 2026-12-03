package com.syncspeaker.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.syncspeaker.Party
import com.syncspeaker.Prefs
import com.syncspeaker.Role
import com.syncspeaker.host.YouTube
import com.syncspeaker.host.toQueueItem
import kotlin.concurrent.thread

/**
 * Target of "Share → SyncSpeaker" from the YouTube / YouTube Music apps.
 * Invisible: adds the song (or whole playlist) to the party queue and closes right away,
 * so you stay in YouTube and keep picking songs. Starts a party if none is running.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val url = YouTube.findUrl(text)
        val app = applicationContext
        when {
            url == null -> toast(app, "That isn't a YouTube link")
            Party.role.value == Role.GUEST -> toast(app, "Only the party host can add songs")
            else -> {
                if (Party.role.value == Role.NONE) {
                    Party.startHost(app, "${Prefs.name(app)}'s party")
                    toast(app, "Party started. Adding song…")
                }
                thread(name = "ShareAdd") {
                    try {
                        val results = YouTube.resolveLink(url)
                        val host = Party.host ?: return@thread
                        host.add(results.map { it.toQueueItem() }, playNow = false)
                        toast(app, if (results.size == 1) "Added: ${results[0].title}" else "Added ${results.size} songs from the playlist")
                    } catch (e: Exception) {
                        toast(app, "Couldn't add that link")
                    }
                }
            }
        }
        finish()
    }

    private fun toast(ctx: Context, msg: String) =
        Handler(Looper.getMainLooper()).post { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }
}
