package dev.thathunky.meteora.playback

import android.app.AlarmManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.di.AppScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Pauses whichever target is playing, after some minutes or when the track ends. Not kept over an app restart. */
@UnstableApi
@Singleton
class SleepTimer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: PlaybackRouter,
    @AppScope private val scope: CoroutineScope,
) {
    sealed interface State {
        data object Off : State
        /** [atMs]: `elapsedRealtime` when it fires. */
        data class At(val atMs: Long) : State
        data object EndOfTrack : State
    }

    private val _state = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = _state.asStateFlow()

    private val alarms = context.getSystemService(AlarmManager::class.java)
    // An alarm rather than a delay: with the PC playing, the phone may sleep through a delay.
    private val alarm = AlarmManager.OnAlarmListener { fire() }
    private var endWatch: Job? = null

    /** Main thread, like [endOfTrack] and [off]. */
    fun minutes(minutes: Int) {
        off()
        val at = SystemClock.elapsedRealtime() + minutes * 60_000L
        _state.value = State.At(at)
        alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, "meteora:sleep", alarm, Handler(Looper.getMainLooper()))
    }

    fun endOfTrack() {
        off()
        _state.value = State.EndOfTrack
        router.local.pauseAtItemEnd(true) { off() }
        // The PC cannot be told to stop there: pause it as the next track comes in.
        endWatch = scope.launch(Dispatchers.Main) {
            router.pc.state.map { it?.track?.videoId }.distinctUntilChanged().drop(1).first { it != null }
            if (!router.isPhone) fire()
        }
    }

    fun off() {
        alarms.cancel(alarm)
        endWatch?.cancel()
        router.local.pauseAtItemEnd(false)
        _state.value = State.Off
    }

    private fun fire() {
        off()
        router.send(Command.Pause)
    }
}
