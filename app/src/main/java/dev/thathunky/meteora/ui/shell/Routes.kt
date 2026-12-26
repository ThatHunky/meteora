package dev.thathunky.meteora.ui.shell

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable sealed interface Route : NavKey

@Serializable data object HomeRoute : Route

@Serializable data object SearchRoute : Route

@Serializable data object LibraryRoute : Route

@Serializable data object SettingsRoute : Route

@Serializable data object PairingRoute : Route

/** How to connect a PC; over the pairing page or Settings. */
@Serializable data object PcGuideRoute : Route

@Serializable data class AlbumRoute(val browseId: String) : Route

/** [params] and [title]: a track list behind an artist's "More", which does not name itself. */
@Serializable data class PlaylistRoute(val playlistId: String, val params: String? = null, val title: String? = null) : Route

/** Only opened from the page of a playlist this account owns. */
@Serializable data class EditPlaylistRoute(val playlistId: String) : Route

/** A grid behind a shelf's "More". */
@Serializable data class ShelfRoute(val browseId: String, val params: String?, val title: String) : Route

/** A page made of shelves: History, Explore, a mood. */
@Serializable data class PageRoute(val browseId: String, val params: String?, val title: String) : Route

/** What YouTube relates to a song. */
@Serializable data class RelatedRoute(val videoId: String, val title: String) : Route

@Serializable data class ArtistRoute(val browseId: String) : Route

@Serializable data object SignInRoute : Route

@Serializable data object DownloadsRoute : Route

// Settings sub-screens, pushed over SettingsRoute so Settings stays the selected tab.
@Serializable data object SettingsAppearanceRoute : Route

/** [themeId]: one of the owner's themes; null makes a new one from the theme in use. */
@Serializable data class ThemeEditorRoute(val themeId: String?) : Route

@Serializable data object SettingsPlaybackRoute : Route

@Serializable data object SettingsAccountRoute : Route

@Serializable data object SettingsPcRoute : Route

@Serializable data object SettingsAboutRoute : Route

@Serializable data object SettingsFiltersRoute : Route
