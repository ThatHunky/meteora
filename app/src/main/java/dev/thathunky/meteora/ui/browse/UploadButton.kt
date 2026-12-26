package dev.thathunky.meteora.ui.browse

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.ui.components.ButtonKind
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ytm.MusicUploader
import javax.inject.Inject

@HiltViewModel
class UploadViewModel @Inject constructor(val uploader: MusicUploader) : ViewModel()

/** Over the uploads: picks a music file and sends it to the owner's account. */
@Composable
fun UploadButton(vm: UploadViewModel = hiltViewModel()) {
    val state by vm.uploader.state.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm.uploader::upload) }
    Column(Modifier.fillMaxWidth().padding(horizontal = LocalLook.current.screenPadding, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MButton(stringResource(R.string.upload_file), { pick.launch(arrayOf("audio/*")) }, enabled = state !is MusicUploader.State.Sending, kind = ButtonKind.Tonal)
        val text = when (val s = state) {
            MusicUploader.State.Idle -> stringResource(R.string.upload_note)
            is MusicUploader.State.Sending -> stringResource(R.string.upload_sending, s.name)
            is MusicUploader.State.Done -> stringResource(R.string.upload_done, s.name)
            is MusicUploader.State.Failed -> stringResource(
                when (s.reason) {
                    MusicUploader.Reason.SignedOut -> R.string.library_change_signed_out
                    MusicUploader.Reason.Format -> R.string.upload_format
                    MusicUploader.Reason.TooBig -> R.string.upload_big
                    MusicUploader.Reason.Refused -> R.string.upload_refused
                },
            )
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = if (state is MusicUploader.State.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
