package dev.thathunky.meteora.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.media3.common.util.UnstableApi
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.data.ConnectionState
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.data.PlaybackTarget
import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.playback.SessionControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Every press on a widget. Not exported: only the widgets' own PendingIntents reach it. */
@UnstableApi
class WidgetPress : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun router(): PlaybackRouter
        fun widgets(): Widgets
        @AppScope fun scope(): CoroutineScope
    }

    override fun onReceive(context: Context, intent: Intent) {
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, Deps::class.java)
        val pending = goAsync()
        deps.scope().launch {
            try {
                // A broadcast has 10 s.
                withTimeoutOrNull(9_000) { press(context, intent, deps.router(), deps.widgets()) }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun press(context: Context, intent: Intent, router: PlaybackRouter, widgets: Widgets) {
        if (intent.action == OTHER_TARGET) return move(context, router)
        // The app was ended since the widget was drawn, and its queue went with it. Say so; play then opens the app.
        if (router.isPhone && router.local.state.value == null) return widgets.drawAll()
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

        fun intent(context: Context, action: String): PendingIntent =
            PendingIntent.getBroadcast(context, 0, Intent(context, WidgetPress::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
