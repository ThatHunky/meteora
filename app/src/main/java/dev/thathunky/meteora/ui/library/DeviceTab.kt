package dev.thathunky.meteora.ui.library

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.library.DeviceFiles
import dev.thathunky.meteora.playback.LocalSong
import dev.thathunky.meteora.ui.browse.Load
import dev.thathunky.meteora.ui.browse.Loaded
import dev.thathunky.meteora.ui.browse.MessageState
import dev.thathunky.meteora.ui.browse.loading
import dev.thathunky.meteora.ui.components.ArtKind
import dev.thathunky.meteora.ui.components.ArtworkFrame
import dev.thathunky.meteora.ui.components.MRow
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@UnstableApi
@HiltViewModel
class DeviceViewModel @Inject constructor(val files: DeviceFiles, private val router: PlaybackRouter) : ViewModel() {
    private val _songs = MutableStateFlow<Load<List<LocalSong>>>(Load.Loading)
    val songs: StateFlow<Load<List<LocalSong>>> = _songs.asStateFlow()

    fun load() {
        viewModelScope.launch { _songs.value = loading { files.songs() } }
    }

    /** False when the PC is the target: it cannot play the phone's files. */
    fun play(songs: List<LocalSong>, index: Int): Boolean {
        if (router.isPhone) router.local.setQueue(songs, index)
        return router.isPhone
    }
}

/** Library → Device files. */
@UnstableApi
@Composable
fun DeviceTab(bottomPadding: Dp, vm: DeviceViewModel = hiltViewModel()) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(vm.files.allowed()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    // Also when coming back from the system settings, or with a file added meanwhile.
    LifecycleResumeEffect(allowed) {
        allowed = vm.files.allowed()
        if (allowed) vm.load()
        onPauseOrDispose {}
    }
    if (!allowed) {
        MessageState(stringResource(R.string.device_ask), action = stringResource(R.string.device_allow) to { ask.launch(DeviceFiles.PERMISSION) }, bottomPadding = bottomPadding)
        return
    }
    val songs by vm.songs.collectAsStateWithLifecycle()
    Loaded(songs, onRetry = vm::load, bottomPadding = bottomPadding) { list ->
        if (list.isEmpty()) {
            MessageState(stringResource(R.string.device_empty), bottomPadding = bottomPadding)
            return@Loaded
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
            itemsIndexed(list, key = { _, s -> s.videoId }) { i, s ->
                MRow(
                    headline = s.title,
                    supporting = listOfNotNull(s.artist.ifBlank { null }, s.album).joinToString(" · "),
                    leading = { ArtworkFrame(s.artworkUrl, ArtKind.Song, Modifier.size(48.dp)) },
                    modifier = Modifier.clickable {
                        if (!vm.play(list, i)) Toast.makeText(context.applicationContext, context.getString(R.string.device_pc), Toast.LENGTH_LONG).show()
                    },
                )
            }
        }
    }
}
