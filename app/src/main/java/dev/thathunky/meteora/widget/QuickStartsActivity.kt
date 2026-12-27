package dev.thathunky.meteora.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.ui.components.ArtKind
import dev.thathunky.meteora.ui.components.ArtworkFrame
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.components.MLoading
import dev.thathunky.meteora.ui.components.MRow
import dev.thathunky.meteora.ui.settings.AppLook
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.YtmAuthStore
import dev.thathunky.meteora.ytm.YtmClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The launcher opens it when a quick starts widget is placed, and later from the widget's edit button. */
@UnstableApi
@AndroidEntryPoint
class QuickStartsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val id = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val answer = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        // Left without Save: a widget being placed is not placed.
        setResult(RESULT_CANCELED, answer)
        // Other apps can open this too; only a widget of ours has anything to choose.
        if (!QuickStartsWidget.owns(this, id)) return finish()
        setContent {
            val vm = hiltViewModel<QuickStartsViewModel, QuickStartsViewModel.Factory> { it.of(id) }
            AppLook(seed = null) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    QuickStartsScreen(vm) {
                        vm.save()
                        setResult(RESULT_OK, answer)
                        finish()
                    }
                }
            }
        }
    }
}

@UnstableApi
@HiltViewModel(assistedFactory = QuickStartsViewModel.Factory::class)
class QuickStartsViewModel @AssistedInject constructor(
    @Assisted private val widgetId: Int,
    private val store: QuickStartStore,
    private val widgets: Widgets,
    private val ytm: YtmClient,
    private val auth: YtmAuthStore,
    @AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun of(widgetId: Int): QuickStartsViewModel
    }

    sealed interface Library {
        data object Loading : Library
        data object SignedOut : Library
        data object Unread : Library
        data class Ready(val playlists: List<QuickStart>, val albums: List<QuickStart>, val artists: List<QuickStart>) : Library
    }

    /** What the widget held when this was opened: it can be taken out here, wherever it has gone since. */
    val held: List<QuickStart> = store.of(widgetId) - QuickStart.fixed.toSet()
    private val _chosen = MutableStateFlow(store.of(widgetId))
    val chosen: StateFlow<List<QuickStart>> = _chosen.asStateFlow()
    private val _library = MutableStateFlow<Library>(Library.Loading)
    val library: StateFlow<Library> = _library.asStateFlow()

    init {
        load()
    }

    fun load() {
        _library.value = Library.Loading
        viewModelScope.launch { _library.value = read() }
    }

    private suspend fun read(): Library {
        if (!auth.signedIn.first()) return Library.SignedOut
        val (playlists, albums, artists) = coroutineScope {
            listOf(
                async { runCatching { ytm.libraryPlaylists() } },
                async { runCatching { ytm.items(YtmClient.LibrarySection.Albums.browseId) } },
                async { runCatching { ytm.items(YtmClient.LibrarySection.Artists.browseId) } },
            ).awaitAll()
        }
        if (listOf(playlists, albums, artists).all { it.isFailure }) return Library.Unread
        return Library.Ready(
            // Liked songs has its own row.
            playlists.getOrDefault(emptyList()).filterIsInstance<MusicItem.Playlist>().filter { !it.isPodcast && it.playlistId != "LM" }.starts(),
            albums.getOrDefault(emptyList()).filterIsInstance<MusicItem.Album>().starts(),
            artists.getOrDefault(emptyList()).filterIsInstance<MusicItem.Artist>().starts(),
        )
    }

    private fun List<MusicItem>.starts() = map(QuickStart::of).distinctBy { it.id }

    fun toggle(start: QuickStart) = _chosen.update { it.toggled(start) }

    fun save() {
        store.set(widgetId, _chosen.value)
        // The screen is closed by then.
        appScope.launch { widgets.drawQuickStarts() }
    }
}

@UnstableApi
@Composable
private fun QuickStartsScreen(vm: QuickStartsViewModel, onSave: () -> Unit) {
    val chosen by vm.chosen.collectAsStateWithLifecycle()
    val library by vm.library.collectAsStateWithLifecycle()
    val look = LocalLook.current
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = look.screenPadding, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.widget_starts), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            MButton(stringResource(R.string.widget_starts_save), onSave, enabled = chosen.isNotEmpty())
        }
        Text(
            stringResource(R.string.widget_starts_hint, QuickStart.MAX),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = look.screenPadding).padding(bottom = 8.dp),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            item { IconRow(QuickStart.liked, stringResource(R.string.library_liked), Icons.Outlined.ThumbUp, chosen, vm::toggle) }
            item { IconRow(QuickStart.downloads, stringResource(R.string.library_downloads), Icons.Outlined.Download, chosen, vm::toggle) }
            item { IconRow(QuickStart.search, stringResource(R.string.nav_search), Icons.Outlined.Search, chosen, vm::toggle) }
            if (library != QuickStartsViewModel.Library.Loading) {
                val listed = (library as? QuickStartsViewModel.Library.Ready)?.let { (it.playlists + it.albums + it.artists).map(QuickStart::id) }.orEmpty().toSet()
                section(R.string.widget_starts_elsewhere, vm.held.filter { it.id !in listed }, ArtKind.Song, chosen, vm::toggle)
            }
            when (val l = library) {
                QuickStartsViewModel.Library.Loading -> item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { MLoading() } }
                QuickStartsViewModel.Library.SignedOut -> item { Note(stringResource(R.string.widget_starts_sign_in)) }
                QuickStartsViewModel.Library.Unread -> item {
                    Column {
                        Note(stringResource(R.string.widget_starts_unread))
                        MButton(stringResource(R.string.action_retry), vm::load, Modifier.padding(horizontal = look.screenPadding))
                    }
                }
                is QuickStartsViewModel.Library.Ready -> {
                    section(R.string.filter_playlists, l.playlists, ArtKind.Song, chosen, vm::toggle)
                    section(R.string.filter_albums, l.albums, ArtKind.Album, chosen, vm::toggle)
                    section(R.string.filter_artists, l.artists, ArtKind.Artist, chosen, vm::toggle)
                }
            }
        }
    }
}

private fun LazyListScope.section(title: Int, all: List<QuickStart>, art: ArtKind, chosen: List<QuickStart>, toggle: (QuickStart) -> Unit) {
    if (all.isEmpty()) return
    item {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = LocalLook.current.screenPadding).padding(top = 20.dp, bottom = 4.dp),
        )
    }
    items(all, key = { it.id }) { start ->
        StartRow(start, start.title, chosen, toggle) { ArtworkFrame(start.cover, art, Modifier.size(LocalLook.current.rowArt)) }
    }
}

@Composable
private fun IconRow(start: QuickStart, name: String, icon: ImageVector, chosen: List<QuickStart>, toggle: (QuickStart) -> Unit) =
    StartRow(start, name, chosen, toggle) {
        Box(Modifier.size(LocalLook.current.rowArt), contentAlignment = Alignment.Center) { Icon(icon, null) }
    }

/** A chosen row shows its place. */
@Composable
private fun StartRow(start: QuickStart, name: String, chosen: List<QuickStart>, toggle: (QuickStart) -> Unit, leading: @Composable () -> Unit) {
    val place = chosen.indexOfFirst { it.id == start.id }
    MRow(
        headline = name,
        leading = leading,
        trailing = {
            if (place >= 0) {
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primary) {
                    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { Text("${place + 1}", style = MaterialTheme.typography.labelLarge) }
                }
            }
        },
        marked = place >= 0,
        modifier = Modifier.toggleable(place >= 0, enabled = place >= 0 || chosen.size < QuickStart.MAX, role = Role.Checkbox) { toggle(start) },
    )
}

@Composable
private fun Note(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = LocalLook.current.screenPadding, vertical = 16.dp),
)
