package dev.thathunky.meteora.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.media3.common.util.UnstableApi
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.thathunky.meteora.R
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.data.ConnectionState
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.data.PlaybackTarget
import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.downloads.DownloadManager
import dev.thathunky.meteora.downloads.DownloadState
import dev.thathunky.meteora.playback.MediaNode
import dev.thathunky.meteora.playback.MediaTree
import dev.thathunky.meteora.playback.SessionControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Every press on a widget. Not exported: only the widgets' own PendingIntents reach it. */
@UnstableApi
class WidgetPress : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun router(): PlaybackRouter
        fun widgets(): Widgets
        fun quickStarts(): QuickStartStore
        fun tree(): MediaTree
        fun downloads(): DownloadManager
        @AppScope fun scope(): CoroutineScope
    }

    override fun onReceive(context: Context, intent: Intent) {
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, Deps::class.java)
        val pending = goAsync()
        deps.scope().launch {
            try {
                // A broadcast has 10 s.
                withTimeoutOrNull(9_000) { if (intent.action == START) start(context, intent, deps) else press(context, intent, deps.router(), deps.widgets()) }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun press(context: Context, intent: Intent, router: PlaybackRouter, widgets: Widgets) {
        if (intent.action == OTHER_TARGET) return move(context, router)
        // The app was ended since the widget was drawn, and its queue went with it. Say so; play then opens the app.
        if (router.isPhone && router.local.state.value == null) return widgets.drawAll()
        if (intent.action == JUMP) return jump(context, intent, router)
        val command = when (intent.action) {
            TOGGLE -> if (router.state.value?.isPlaying == true) Command.Pause else Command.Play
            NEXT -> Command.Next
            PREVIOUS -> Command.Previous
            LIKE -> Command.ToggleLike
            SHUFFLE -> Command.ToggleShuffle
            else -> return
        }
        SessionControl.send(context, router, command)
    }

    private suspend fun start(context: Context, intent: Intent, deps: Deps) {
        val id = intent.getStringExtra(START_ID) ?: return
        val node = if (id == QuickStart.DOWNLOADS) {
            // Read from the disk after a cold start.
            val done = withTimeoutOrNull(2_000) { deps.downloads().index.songs.map { all -> all.values.filter { it.state == DownloadState.Done } }.first { it.isNotEmpty() } }
            done?.minByOrNull { it.title.lowercase() }?.let { MediaNode.Download(it.videoId) }
        } else MediaNode.parse(id)
        val router = deps.router()
        // The queue comes from YouTube first: the service has to stay until something plays.
        val started = node != null && SessionControl.run(context, router, until = { router.state.value?.isPlaying == true }, untilMs = 6_000) { deps.tree().play(node) }
        if (!started) withContext(Dispatchers.Main) { Toast.makeText(context.applicationContext, R.string.widget_starts_failed, Toast.LENGTH_SHORT).show() }
    }

    private suspend fun jump(context: Context, intent: Intent, router: PlaybackRouter) {
        val videoId = intent.getStringExtra(VIDEO_ID) ?: return
        SessionControl.run(context, router) {
            // Connected comes a moment before the PC's queue does.
            withTimeoutOrNull(2_000) { router.state.first { it != null } }
            router.queueCommandFor(videoId, intent.getIntExtra(INDEX, 0)) { Command.PlayQueueIndex(it) }
        }
    }

    /** What plays goes along. The service stays until the other side has it. */
    private suspend fun move(context: Context, router: PlaybackRouter) {
        val toPhone = !router.isPhone
        val playing = router.state.value?.isPlaying == true
        SessionControl.run(
            context, router, needsPc = false,
            until = { if (playing) router.state.value?.isPlaying == true else toPhone || router.pc.connection.value is ConnectionState.Connected },
        ) { router.setTarget(if (toPhone) PlaybackTarget.Phone else PlaybackTarget.Pc) }
    }

    companion object {
        private const val P = "dev.thathunky.meteora.widget."
        const val TOGGLE = P + "TOGGLE"
        const val NEXT = P + "NEXT"
        const val PREVIOUS = P + "PREVIOUS"
        const val LIKE = P + "LIKE"
        const val SHUFFLE = P + "SHUFFLE"
        const val OTHER_TARGET = P + "OTHER_TARGET"
        const val JUMP = P + "JUMP"
        const val START = P + "START"
        const val START_ID = "id"
        const val VIDEO_ID = "videoId"
        const val INDEX = "index"

        fun intent(context: Context, action: String): PendingIntent =
            PendingIntent.getBroadcast(context, 0, Intent(context, WidgetPress::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /** The id is in the address as well: Android tells two PendingIntents apart by that, not by the extras. */
        fun start(context: Context, id: String): PendingIntent = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, WidgetPress::class.java).setAction(START).setData(Uri.fromParts("meteora-start", id, null)).putExtra(START_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** For the rows of a list, which add what they are: that takes a mutable one. It names its receiver, so it goes nowhere else. */
        fun template(context: Context, action: String): PendingIntent =
            PendingIntent.getBroadcast(context, 0, Intent(context, WidgetPress::class.java).setAction(action), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
