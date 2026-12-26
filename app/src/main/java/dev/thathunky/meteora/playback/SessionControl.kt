package dev.thathunky.meteora.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.data.ConnectionState
import dev.thathunky.meteora.data.PlaybackRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Sends one command from outside the app (widget, tile), with the session service up while it does. */
@UnstableApi
object SessionControl {
    suspend fun send(context: Context, router: PlaybackRouter, command: Command) = withContext(Dispatchers.Main) {
        val app = context.applicationContext
        val controller = withTimeoutOrNull(3_000) {
            MediaController.Builder(app, SessionToken(app, ComponentName(app, MeteoraSessionService::class.java))).buildAsync().await()
        }
        try {
            // The service connects to the PC; the command has to wait for that.
            if (!router.isPhone) withTimeoutOrNull(4_000) { router.pc.connection.first { it is ConnectionState.Connected } } ?: return@withContext
            router.send(command)
            delay(1_000)
        } finally {
            controller?.release()
        }
    }
}
