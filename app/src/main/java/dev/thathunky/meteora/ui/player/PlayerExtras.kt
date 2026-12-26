package dev.thathunky.meteora.ui.player

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.playback.SleepTimer
import dev.thathunky.meteora.ui.browse.Load
import dev.thathunky.meteora.ui.browse.loading
import dev.thathunky.meteora.ui.components.ButtonKind
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.components.MChip
import dev.thathunky.meteora.ui.components.MLoading
import dev.thathunky.meteora.ui.components.MSlider
import dev.thathunky.meteora.ui.components.SectionHeader
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ytm.CreditGroup
import dev.thathunky.meteora.ytm.YtmClient
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private val TIMER_MINUTES = listOf(5, 10, 15, 30, 45, 60)
internal val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

/** "1×", "1.25×". */
internal fun speedText(speed: Float): String = "%.2f".format(Locale.ROOT, speed).trimEnd('0').trimEnd('.') + "×"

/** To the nearest 0.05, so the slider can land on 1. */
internal fun snapSpeed(value: Float): Float = ((value * 20).roundToInt() / 20f).coerceIn(0.5f, 2f)

/** Whole minutes left, rounded up: "1 min" until it fires. */
internal fun minutesLeft(atMs: Long, nowMs: Long): Int = ((atMs - nowMs + 59_999) / 60_000).toInt().coerceAtLeast(0)

/** What the timer is set to, for its menu entry and button; null when it is off. */
@Composable
internal fun sleepText(state: SleepTimer.State): String? = when (state) {
    SleepTimer.State.Off -> null
    SleepTimer.State.EndOfTrack -> stringResource(R.string.sleep_end_of_track)
    is SleepTimer.State.At -> {
        val left by produceState(minutesLeft(state.atMs, SystemClock.elapsedRealtime()), state) {
            while (true) {
                value = minutesLeft(state.atMs, SystemClock.elapsedRealtime())
                delay(5_000)
            }
        }
        stringResource(R.string.sleep_minutes, left)
    }
}

@Composable
internal fun SleepTimerSheet(vm: PlayerViewModel, onDismiss: () -> Unit) {
    val state by vm.sleep.state.collectAsStateWithLifecycle()
    val pad = LocalLook.current.screenPadding + 8.dp
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = pad).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(stringResource(R.string.sleep_timer))
            Text(
                sleepText(state)?.let { stringResource(R.string.sleep_set, it) } ?: stringResource(R.string.sleep_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TIMER_MINUTES.forEach { m ->
                    MChip(stringResource(R.string.sleep_minutes, m), selected = false, onClick = { vm.sleep.minutes(m); onDismiss() })
                }
                MChip(stringResource(R.string.sleep_end_of_track), selected = state == SleepTimer.State.EndOfTrack, onClick = { vm.sleep.endOfTrack(); onDismiss() })
            }
            if (state != SleepTimer.State.Off) MButton(stringResource(R.string.sleep_off), { vm.sleep.off(); onDismiss() }, kind = ButtonKind.Tonal)
        }
    }
}

@Composable
internal fun SpeedSheet(speed: Float, onSpeed: (Float) -> Unit, onDismiss: () -> Unit) {
    val pad = LocalLook.current.screenPadding + 8.dp
    val label = stringResource(R.string.speed)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = pad).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(label)
            Text(speedText(speed), style = MaterialTheme.typography.headlineMediumEmphasized, modifier = Modifier.align(Alignment.CenterHorizontally))
            MSlider(
                value = speed,
                onValueChange = { onSpeed(snapSpeed(it)) },
                valueRange = 0.5f..2f,
                modifier = Modifier.semantics { contentDescription = label; stateDescription = speedText(speed) },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SPEEDS.forEach { s -> MChip(speedText(s), selected = s == speed, onClick = { onSpeed(s) }) }
            }
        }
    }
}

/** Opens the system's (or an equalizer app's) panel for what the phone plays. */
@Composable
internal fun rememberEqualizer(vm: PlayerViewModel): () -> Unit {
    val context = LocalContext.current
    // For a result: some panels refuse a caller they cannot name.
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    return {
        val panel = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, vm.audioSessionId)
            .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        try {
            launcher.launch(panel)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context.applicationContext, context.getString(R.string.equalizer_none), Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(context.applicationContext, context.getString(R.string.equalizer_none), Toast.LENGTH_LONG).show()
        }
    }
}

@HiltViewModel
class CreditsViewModel @Inject constructor(private val ytm: YtmClient) : ViewModel() {
    private val _credits = MutableStateFlow<Load<List<CreditGroup>>>(Load.Loading)
    val credits: StateFlow<Load<List<CreditGroup>>> = _credits.asStateFlow()
    private var shown: String? = null

    fun load(videoId: String, again: Boolean = false) {
        if (shown == videoId && !again && _credits.value !is Load.Failed) return
        shown = videoId
        _credits.value = Load.Loading
        viewModelScope.launch {
            val found = loading { ytm.credits(videoId) }
            if (shown == videoId) _credits.value = found
        }
    }
}

@Composable
fun CreditsDialog(videoId: String, title: String, onDismiss: () -> Unit, vm: CreditsViewModel = hiltViewModel()) {
    LaunchedEffect(videoId) { vm.load(videoId) }
    val credits by vm.credits.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            when (val c = credits) {
                Load.Loading -> Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) { MLoading() }
                is Load.Failed -> Text(stringResource(R.string.credits_failed))
                is Load.Ready -> if (c.value.isEmpty()) Text(stringResource(R.string.credits_none)) else SelectionContainer {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        c.value.forEach { g ->
                            Column {
                                Text(g.role, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                g.names.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_close)) } },
        dismissButton = if (credits is Load.Failed) ({ TextButton({ vm.load(videoId, again = true) }) { Text(stringResource(R.string.action_try_again)) } }) else null,
    )
}
