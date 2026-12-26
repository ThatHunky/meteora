package dev.thathunky.meteora.ui.playlist

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thathunky.meteora.R
import dev.thathunky.meteora.ui.browse.Load
import dev.thathunky.meteora.ui.components.ButtonKind
import dev.thathunky.meteora.ui.components.Choice
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.components.MLoading
import dev.thathunky.meteora.ui.components.MRow
import dev.thathunky.meteora.ui.components.SectionHeader
import dev.thathunky.meteora.ui.components.SegmentedChoice
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ytm.PlaylistOption
import dev.thathunky.meteora.ytm.PlaylistSource
import dev.thathunky.meteora.ytm.Privacy

/** YouTube's own limit on a playlist's name. */
internal const val MAX_NAME = 150

/** The sheet and dialogs of [PlaylistsViewModel], over whatever page or player asked. */
@Composable
fun PlaylistPrompts(vm: PlaylistsViewModel) {
    val prompt by vm.prompt.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(vm) {
        vm.messages.collect { m ->
            val text = if (m.about == null) context.getString(m.text) else context.getString(m.text, m.about)
            Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
        }
    }
    when (val p = prompt) {
        null -> Unit
        is PlaylistPrompt.Choose -> ChooseSheet(p.source, vm)
        is PlaylistPrompt.Create -> CreateDialog(p.source, vm)
        is PlaylistPrompt.Again -> Question(
            title = stringResource(R.string.playlist_again_title),
            text = stringResource(R.string.playlist_again_text, p.into.title),
            confirm = stringResource(R.string.playlist_add_anyway),
            onConfirm = { vm.addAnyway(p) },
            onDismiss = vm::dismiss,
        )
        is PlaylistPrompt.Delete -> Question(
            title = stringResource(R.string.playlist_delete_title, p.title),
            text = stringResource(R.string.playlist_delete_text),
            confirm = stringResource(R.string.action_delete),
            onConfirm = { vm.delete(p) },
            onDismiss = vm::dismiss,
        )
    }
}

@Composable
internal fun Question(title: String, text: String?, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = text?.let { { Text(it) } },
        confirmButton = { TextButton(onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ChooseSheet(source: PlaylistSource, vm: PlaylistsViewModel) {
    val options by vm.options.collectAsStateWithLifecycle()
    val look = LocalLook.current
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    ModalBottomSheet(onDismissRequest = vm::dismiss, sheetState = rememberModalBottomSheetState()) {
        SectionHeader(
            stringResource(R.string.action_save_to_playlist),
            padding = PaddingValues(horizontal = look.screenPadding + 8.dp, vertical = 8.dp),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            // Works while the list is loading, and when it does not load at all.
            item(key = "new") {
                MRow(
                    headline = stringResource(R.string.playlist_new),
                    leading = { Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, null) },
                    highlight = surface,
                    modifier = Modifier.clickable { vm.create(source) },
                )
            }
            when (val o = options) {
                Load.Loading -> item(key = "loading") { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { MLoading() } }
                is Load.Failed -> item(key = "failed") {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(R.string.load_failed), color = MaterialTheme.colorScheme.error)
                        MButton(stringResource(R.string.action_try_again), vm::retry, kind = ButtonKind.Tonal)
                    }
                }
                is Load.Ready -> items(o.value, key = { it.playlistId }) { OptionRow(it) { vm.picked(source, it) } }
            }
        }
    }
}

@Composable
private fun OptionRow(o: PlaylistOption, onClick: () -> Unit) {
    MRow(
        headline = o.title,
        supporting = if (o.hasIt == true) stringResource(R.string.playlist_has_it) else o.subtitle.ifBlank { null },
        leading = { Icon(Icons.AutoMirrored.Outlined.QueueMusic, null) },
        trailing = if (o.hasIt == true) ({ Icon(Icons.Outlined.Check, null) }) else null,
        highlight = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun CreateDialog(source: PlaylistSource, vm: PlaylistsViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var privacy by rememberSaveable { mutableStateOf(Privacy.PRIVATE) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = vm::dismiss,
        title = { Text(stringResource(R.string.playlist_new)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    name,
                    { name = it.take(MAX_NAME) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.playlist_name)) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                PrivacyChoice(privacy) { privacy = it }
            }
        },
        confirmButton = { TextButton({ vm.make(name, privacy, source) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.playlist_create)) } },
        dismissButton = { TextButton(vm::dismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
internal fun PrivacyChoice(selected: Privacy?, enabled: Boolean = true, onSelect: (Privacy) -> Unit) {
    val names = mapOf(
        Privacy.PRIVATE to R.string.privacy_private,
        Privacy.UNLISTED to R.string.privacy_unlisted,
        Privacy.PUBLIC to R.string.privacy_public,
    )
    SegmentedChoice<Privacy?>(names.map { (p, n) -> Choice(p, stringResource(n)) }, selected, { it?.let(onSelect) }, enabled = enabled)
}
