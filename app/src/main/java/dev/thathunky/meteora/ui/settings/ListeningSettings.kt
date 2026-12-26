package dev.thathunky.meteora.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.playback.ListeningStore
import dev.thathunky.meteora.ui.components.Choice
import dev.thathunky.meteora.ui.components.SegmentedChoice
import javax.inject.Inject

@HiltViewModel
class ListeningSettingsViewModel @Inject constructor(val store: ListeningStore) : ViewModel()

@Composable
private fun StoreSwitch(title: Int, note: Int, s: ListeningStore.Switch) {
    val on by s.on.collectAsStateWithLifecycle()
    SettingsSwitchRow(stringResource(title), on, s::set, supporting = stringResource(note))
}

/** Settings → Playback: what mobile data may be used for. */
@Composable
fun MobileDataSettings(vm: ListeningSettingsViewModel = hiltViewModel()) {
    SettingsGroupTitle(stringResource(R.string.data_title))
    StoreSwitch(R.string.data_wifi_only, R.string.data_wifi_only_note, vm.store.wifiOnly)
    StoreSwitch(R.string.data_no_video, R.string.data_no_video_note, vm.store.noMobileVideo)
}

/** Settings → Playback, the last group: volume, the seek step and the account's history. */
@Composable
fun ListeningSettings(vm: ListeningSettingsViewModel = hiltViewModel()) {
    val step by vm.store.seekStep.collectAsStateWithLifecycle()
    StoreSwitch(R.string.even_volume, R.string.even_volume_note, vm.store.evenVolume)
    StoreSwitch(R.string.skip_silence, R.string.skip_silence_note, vm.store.skipSilence)
    StoreSwitch(R.string.report_plays, R.string.report_plays_note, vm.store.reportPlays)
    Text(stringResource(R.string.seek_step), style = MaterialTheme.typography.labelLarge)
    SegmentedChoice(
        ListeningStore.SEEK_STEPS.map { Choice(it, stringResource(R.string.seconds_short, it)) },
        step,
        vm.store::setSeekStep,
        Modifier.fillMaxWidth(),
    )
    SettingsNote(stringResource(R.string.seek_step_note))
}
