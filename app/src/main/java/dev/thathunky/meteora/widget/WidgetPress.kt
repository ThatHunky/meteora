package dev.thathunky.meteora.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.media3.common.util.UnstableApi
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.thathunky.meteora.R
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.data.ConnectionState
import dev.thathunky.meteora.data.LibraryActions
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.data.PlaybackTarget
import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.domain.PlaybackState
import dev.thathunky.meteora.downloads.DownloadManager
import dev.thathunky.meteora.downloads.DownloadState
import dev.thathunky.meteora.playback.MediaNode
import dev.thathunky.meteora.playback.MediaTree
import dev.thathunky.meteora.playback.SessionControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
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
        fun library(): LibraryActions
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
        // Less than the broadcast has: when time runs out, that is said too.
        val started = withTimeoutOrNull(8_300) { begin(context, id, deps) } == true
        if (!started) say(context, R.string.widget_starts_failed)
    }

    /** False when it did not start, as far as can be told. */
    private suspend fun begin(context: Context, id: String, deps: Deps): Boolean = coroutineScope {
        val node = if (id == QuickStart.DOWNLOADS) {
            // Read from the disk after a cold start.
            val done = withTimeoutOrNull(2_000) { deps.downloads().index.songs.map { all -> all.values.filter { it.state == DownloadState.Done } }.first { it.isNotEmpty() } }
            done?.minByOrNull { it.title.lowercase() }?.let { MediaNode.Download(it.videoId) }
        } else MediaNode.parse(id)
        if (node == null) return@coroutineScope false
        val router = deps.router()
        val pressedAt = SystemClock.elapsedRealtime()
        val connected = router.isPhone || router.pc.connection.value is ConnectionState.Connected
        val failed = async(start = CoroutineStart.UNDISPATCHED) { merge(router.errors, deps.library().failed).first() }
        var before: PlaybackState? = null
        var beforeMs = 0L
        // The queue comes from YouTube first: the service has to stay until something plays.
        val began = SessionControl.run(
            context, router,
            until = { failed.isCompleted || startedAnew(before, beforeMs, router.state.value, SystemClock.elapsedRealtime()) },
            untilMs = 6_000,
        ) {
            // Something may be playing already, and that is not what was asked for.
            before = heard(router, connected, pressedAt)?.takeIf { it.isPlaying }
            beforeMs = SystemClock.elapsedRealtime()
            deps.tree().play(node)
        }
        val wrong = failed.isCompleted
        failed.cancel()
        // A PC asked for the list it is already playing just goes on.
        !wrong && (began || (!router.isPhone && before != null))
    }

    /**
     * What the player does. A PC that was only connected to since the press has to say so itself:
     * the state kept from the last time may be hours old.
     */
    private suspend fun heard(router: PlaybackRouter, connected: Boolean, pressedAt: Long): PlaybackState? =
        if (connected) router.state.value else withTimeoutOrNull(2_000) { router.state.first { it != null && it.reportedAtMs >= pressedAt } }

    private suspend fun say(context: Context, text: Int) =
        withContext(Dispatchers.Main) { Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show() }

    private suspend fun jump(context: Context, intent: Intent, router: PlaybackRouter) {
        val videoId = intent.getStringExtra(VIDEO_ID) ?: return
        val pressedAt = SystemClock.elapsedRealtime()
        val connected = router.isPhone || router.pc.connection.value is ConnectionState.Connected
        SessionControl.run(context, router) {
            // Connected comes a moment before the PC's queue does. Without that the place could be another song's by now.
            if (heard(router, connected, pressedAt) != null) router.queueCommandFor(videoId, intent.getIntExtra(INDEX, 0)) { Command.PlayQueueIndex(it) }
        }
    }

    /** What plays goes along. The service stays until the other side has it. */
    private suspend fun move(context: Context, router: PlaybackRouter) {
        if (!router.isPhone) return moveTo(context, router, toPhone = true)
        // The phone pauses as soon as the PC is the target, so first see that there is a PC.
        router.pc.acquire()
        try {
            val there = withTimeoutOrNull(4_000) { router.pc.connection.first { it is ConnectionState.Connected } } != null
            if (there) moveTo(context, router, toPhone = false) else say(context, R.string.share_no_pc)
        } finally {
            router.pc.release()
        }
    }

    private suspend fun moveTo(context: Context, router: PlaybackRouter, toPhone: Boolean) {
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
