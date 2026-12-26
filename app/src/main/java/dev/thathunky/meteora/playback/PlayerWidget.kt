package dev.thathunky.meteora.playback

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews
import androidx.media3.common.util.UnstableApi
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dagger.hilt.android.AndroidEntryPoint
import dev.thathunky.meteora.MeteoraActivity
import dev.thathunky.meteora.R
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.domain.PlaybackState
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The home-screen widget: what plays, on the phone or the PC, and its three buttons. */
@UnstableApi
@AndroidEntryPoint
class PlayerWidget : AppWidgetProvider() {
    @Inject lateinit var router: PlaybackRouter
    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val command = when (intent.action) {
            TOGGLE -> if (router.state.value?.isPlaying == true) Command.Pause else Command.Play
            NEXT -> Command.Next
            PREVIOUS -> Command.Previous
            else -> return
        }
        hold { SessionControl.send(context, router, command) }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = hold {
        // A widget just placed has no cover yet, whatever the others show.
        coverOn = null
        show(context, shown(router.state.value))
    }

    private fun hold(block: suspend () -> Unit) {
        val pending = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(9_000) { block() }
            } finally {
                pending.finish()
            }
        }
    }

    data class Shown(val title: String?, val artist: String, val artwork: String?, val playing: Boolean)

    companion object {
        private const val TOGGLE = "dev.thathunky.meteora.widget.TOGGLE"
        private const val NEXT = "dev.thathunky.meteora.widget.NEXT"
        private const val PREVIOUS = "dev.thathunky.meteora.widget.PREVIOUS"
        private const val ART_PX = 256

        fun shown(s: PlaybackState?) = Shown(s?.track?.title, s?.track?.artist.orEmpty(), s?.track?.artworkUrl, s?.isPlaying == true)

        /** The address of the cover the widgets show now. */
        @Volatile private var coverOn: String? = null

        /** Without the cover when it does not load in time. */
        suspend fun show(context: Context, s: Shown) {
            android.service.quicksettings.TileService.requestListeningState(context, ComponentName(context, PlayTile::class.java))
            val manager = AppWidgetManager.getInstance(context)
            val me = ComponentName(context, PlayerWidget::class.java)
            val ids = manager.getAppWidgetIds(me)
            if (ids.isEmpty()) return
            if (s.artwork != null && s.artwork == coverOn) {
                // Partially, so the cover stays: drawn anew it would turn into the placeholder and back at every pause.
                manager.partiallyUpdateAppWidget(ids, RemoteViews(context.packageName, R.layout.widget_player).apply { words(context, s); toggle(context, s) })
                return
            }
            coverOn = null
            manager.updateAppWidget(me, views(context, s, null))
            if (s.artwork == null) return
            withTimeoutOrNull(5_000) { load(context, s.artwork) }?.let {
                manager.updateAppWidget(me, views(context, s, it))
                coverOn = s.artwork
            }
        }

        /** At once, for a service that is going away. */
        fun showStopped(context: Context, s: Shown) {
            val manager = AppWidgetManager.getInstance(context)
            val me = ComponentName(context, PlayerWidget::class.java)
            // Partially, so the cover stays.
            if (manager.getAppWidgetIds(me).isNotEmpty()) manager.partiallyUpdateAppWidget(manager.getAppWidgetIds(me), RemoteViews(context.packageName, R.layout.widget_player).apply { toggle(context, s) })
        }

        private suspend fun load(context: Context, url: String): Bitmap? =
            (SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).size(ART_PX).allowHardware(false).build()) as? SuccessResult)
                ?.image?.toBitmap(ART_PX, ART_PX)

        private fun views(context: Context, s: Shown, cover: Bitmap?) = RemoteViews(context.packageName, R.layout.widget_player).apply {
            words(context, s)
            if (cover != null) setImageViewBitmap(R.id.widget_cover, cover) else setImageViewResource(R.id.widget_cover, R.drawable.widget_no_cover)
            setOnClickPendingIntent(R.id.widget_root, open(context))
            toggle(context, s)
            setOnClickPendingIntent(R.id.widget_next, press(context, NEXT))
            setOnClickPendingIntent(R.id.widget_previous, press(context, PREVIOUS))
        }

        private fun RemoteViews.words(context: Context, s: Shown) {
            setTextViewText(R.id.widget_title, s.title ?: context.getString(R.string.widget_nothing))
            setTextViewText(R.id.widget_artist, s.artist)
            setViewVisibility(R.id.widget_artist, if (s.artist.isEmpty()) View.GONE else View.VISIBLE)
        }

        private fun RemoteViews.toggle(context: Context, s: Shown) {
            setImageViewResource(R.id.widget_toggle, if (s.playing) R.drawable.ic_pause else R.drawable.ic_play)
            setContentDescription(R.id.widget_toggle, context.getString(if (s.playing) R.string.action_pause else R.string.action_play))
            // Nothing to go on with: open the app instead.
            setOnClickPendingIntent(R.id.widget_toggle, if (s.title == null) open(context) else press(context, TOGGLE))
        }

        private fun open(context: Context) = PendingIntent.getActivity(context, 1, Intent(context, MeteoraActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun press(context: Context, action: String) =
            PendingIntent.getBroadcast(context, 0, Intent(context, PlayerWidget::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
