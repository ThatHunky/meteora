package dev.thathunky.meteora.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.media3.common.util.UnstableApi
import dagger.hilt.android.AndroidEntryPoint
import dev.thathunky.meteora.MeteoraActivity
import dev.thathunky.meteora.R
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.di.AppScope
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Quick Settings: play or pause. With nothing loaded it opens the app. */
@UnstableApi
@AndroidEntryPoint
class PlayTile : TileService() {
    @Inject lateinit var router: PlaybackRouter
    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onStartListening() {
        val s = router.state.value
        qsTile?.apply {
            state = if (s?.isPlaying == true) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            subtitle = s?.track?.title ?: getString(R.string.widget_nothing)
            updateTile()
        }
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        if (router.state.value?.track == null) {
            val open = Intent(this, MeteoraActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_IMMUTABLE)) else startActivityAndCollapse(open)
            return
        }
        val command = if (router.state.value?.isPlaying == true) Command.Pause else Command.Play
        scope.launch { SessionControl.send(applicationContext, router, command) }
    }
}
