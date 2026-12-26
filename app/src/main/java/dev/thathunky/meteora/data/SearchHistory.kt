package dev.thathunky.meteora.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** The last searches, newest first. Kept on this phone only. */
@Singleton
class SearchHistory @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("search_history", Context.MODE_PRIVATE)
    private val _recent = MutableStateFlow(read())
    val recent: StateFlow<List<String>> = _recent.asStateFlow()

    fun add(query: String) = save(with(_recent.value, query))

    fun remove(query: String) = save(_recent.value - query)

    fun clear() = save(emptyList())

    private fun save(list: List<String>) {
        _recent.value = list
        prefs.edit().putString(KEY, Json.encodeToString(FORMAT, list)).apply()
    }

    private fun read(): List<String> =
        prefs.getString(KEY, null)?.let { runCatching { Json.decodeFromString(FORMAT, it) }.getOrNull() }.orEmpty()

    companion object {
        const val MAX = 20
        private const val KEY = "queries"
        private val FORMAT = ListSerializer(String.serializer())

        /** [query] first; the same words in another case or spacing are the same search. */
        fun with(recent: List<String>, query: String): List<String> {
            val q = query.trim()
            if (q.isEmpty()) return recent
            return (listOf(q) + recent.filterNot { it.equals(q, ignoreCase = true) }).take(MAX)
        }
    }
}
