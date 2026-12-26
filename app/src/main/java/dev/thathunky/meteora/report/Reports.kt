package dev.thathunky.meteora.report

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.BuildConfig
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.di.AppScope
import java.io.File
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * Crash and usage reports, each only if the person switched it on (docs/reports-plan.md).
 * Until then nothing is counted, written or sent.
 */
@Singleton
class Reports @Inject constructor(@ApplicationContext private val context: Context, @AppScope private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("reports", Context.MODE_PRIVATE)
    val files = ReportFiles(File(context.filesDir, "reports")) {
        ReportAbout(
            BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, if (BuildConfig.DEBUG) "debug" else "release",
            Build.VERSION.SDK_INT, "${Build.MANUFACTURER} ${Build.MODEL}", Locale.getDefault().language,
        )
    }

    /** One thread, so counts keep their order and never hold up the caller. */
    private val writer = Dispatchers.IO.limitedParallelism(1)

    private val _crashes = MutableStateFlow(prefs.getBoolean(KEY_CRASHES, false))
    val crashes: StateFlow<Boolean> = _crashes.asStateFlow()
    private val _usage = MutableStateFlow(prefs.getBoolean(KEY_USAGE, false))
    val usage: StateFlow<Boolean> = _usage.asStateFlow()

    private val _ask = MutableStateFlow(false)
    /** Time to ask, once ever. */
    val ask: StateFlow<Boolean> = _ask.asStateFlow()

    fun setCrashes(on: Boolean) {
        _crashes.value = on
        // Only what happens from now on.
        prefs.edit().putBoolean(KEY_CRASHES, on).putLong(KEY_EXITS, System.currentTimeMillis()).apply()
        answered()
        if (!on) scope.launch(writer) { files.clearCrashes() }
    }

    fun setUsage(on: Boolean) {
        _usage.value = on
        prefs.edit().putBoolean(KEY_USAGE, on).apply()
        answered()
        if (on) count(Metric.Opened) else scope.launch(writer) { files.clearCounts() }
    }

    /** The question was answered, or the switches were found without it. */
    fun answered() {
        _ask.value = false
        prefs.edit().putBoolean(KEY_ASKED, true).apply()
    }

    /** The app came to the screen. */
    fun opened() {
        count(Metric.Opened)
        if (prefs.getBoolean(KEY_ASKED, false)) return
        // Kept on the phone, and only until the question is answered.
        val times = prefs.getInt(KEY_OPENED, 0) + 1
        prefs.edit().putInt(KEY_OPENED, times).apply()
        if (times >= ASK_AT) _ask.value = true
    }

    fun count(metric: Metric) = countKey(metric.key)

    /** ExoPlayer's own number for what went wrong. */
    fun playbackError(code: Int) = countKey("playback_error_$code")

    fun command(command: Command) {
        count(
            when (command) {
                Command.Next -> Metric.Next
                Command.Previous -> Metric.Previous
                Command.ToggleShuffle -> Metric.Shuffle
                Command.ToggleLike -> Metric.Like
                Command.ToggleDislike -> Metric.Dislike
                is Command.SeekTo -> Metric.Seek
                is Command.SetRepeat -> Metric.Repeat
                else -> return
            },
        )
    }

    private fun countKey(key: String) {
        if (!_usage.value) return
        scope.launch(writer) {
            // Again here: it may have been switched off meanwhile.
            if (_usage.value) runCatching { if (files.count(key, today())) ReportWorker.afterMidnight(context) }
        }
    }

    /** Once, when the process starts. */
    fun start() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                if (_crashes.value) files.crash(CrashKind.Crash, today(), ReportFiles.traceOf(error))
            } catch (_: Throwable) {
                // Android's own handling matters more.
            }
            before?.uncaughtException(thread, error)
        }
        if (!_crashes.value && !_usage.value) return
        scope.launch(writer) {
            if (_crashes.value) runCatching(::readExits).onFailure { Log.w(TAG, "exits not read: ${it.javaClass.simpleName}") }
            files.closeBefore(today())
            if (files.waiting().isNotEmpty()) ReportWorker.now(context)
        }
    }

    /** "Not responding" and native crashes end the process without passing our handler; Android remembers them. */
    private fun readExits() {
        val since = prefs.getLong(KEY_EXITS, Long.MAX_VALUE)
        val exits = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 16).filter { it.timestamp > since }
        exits.sortedBy { it.timestamp }.forEach { e ->
            val on = java.time.Instant.ofEpochMilli(e.timestamp).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
            when (e.reason) {
                ApplicationExitInfo.REASON_ANR ->
                    files.crash(CrashKind.NotResponding, on, e.traceInputStream?.bufferedReader()?.useLines { ReportFiles.mainThreadOf(it) }.orEmpty())
                ApplicationExitInfo.REASON_CRASH_NATIVE -> files.crash(CrashKind.Native, on, listOf("signal ${e.status}"))
            }
        }
        exits.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong(KEY_EXITS, it).apply() }
    }

    fun preview(): JsonObject = files.preview(today())

    fun today(): String = LocalDate.now().toString()

    private companion object {
        const val TAG = "Reports"
        const val KEY_CRASHES = "crashes"
        const val KEY_USAGE = "usage"
        const val KEY_ASKED = "asked"
        const val KEY_OPENED = "opened"
        const val KEY_EXITS = "exits_seen"
        const val ASK_AT = 3
    }
}
