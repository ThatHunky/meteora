package dev.thathunky.meteora.data

import android.app.SearchManager
import android.content.Intent
import android.provider.MediaStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow

/** What the app was opened for: a launcher shortcut's page, or "play …". */
@Singleton
class LaunchRequests @Inject constructor() {
    enum class Place { Search, Library, Downloads }

    /** Set until the shell has gone there. */
    val place = MutableStateFlow<Place?>(null)
    /** Set until it is played; empty means "play something". */
    val query = MutableStateFlow<String?>(null)

    fun take(intent: Intent?) {
        when (intent?.action) {
            OPEN -> place.value = placeOf(intent.data?.schemeSpecificPart)
            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> query.value = intent.getStringExtra(SearchManager.QUERY).orEmpty()
        }
    }

    companion object {
        const val OPEN = "dev.thathunky.meteora.OPEN"
        fun placeOf(name: String?): Place? = Place.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}
