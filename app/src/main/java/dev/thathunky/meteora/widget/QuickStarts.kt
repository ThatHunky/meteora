package dev.thathunky.meteora.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.media3.common.util.UnstableApi
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.playback.MediaNode
import dev.thathunky.meteora.ytm.MusicItem
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** One tile: what it starts ([MediaNode.id], or [DOWNLOADS] or [SEARCH]), and how it looked when it was chosen. */
@Serializable
data class QuickStart(val id: String, val title: String = "", val cover: String? = null) {
    companion object {
        const val DOWNLOADS = "downloads"
        const val SEARCH = "search"
        const val MAX = 8

        val liked = QuickStart(MediaNode.Liked.id)
        val downloads = QuickStart(DOWNLOADS)
        val search = QuickStart(SEARCH)
        /** Always there, without an account too. */
        val fixed = listOf(liked, downloads, search)

        fun of(item: MusicItem) = QuickStart(MediaNode.of(item).id, item.title, item.thumbnail)
    }
}

/** How many tiles go in each row when [count] of them get [columns] by [rows] places. */
fun tileRows(count: Int, columns: Int, rows: Int): List<IntRange> =
    (0 until count.coerceAtMost(columns * rows)).chunked(columns).map { it.first()..it.last() }

/** Taken in, taken out; the order is that of choosing. */
fun List<QuickStart>.toggled(start: QuickStart): List<QuickStart> = when {
    any { it.id == start.id } -> filterNot { it.id == start.id }
    size >= QuickStart.MAX -> this
    else -> this + start
}

/** What each quick starts widget holds, by the launcher's id for it. */
@Singleton
class QuickStartStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("quick_starts", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val list = ListSerializer(QuickStart.serializer())

    fun of(widgetId: Int): List<QuickStart> =
        prefs.getString("$widgetId", null)?.let { runCatching { json.decodeFromString(list, it) }.getOrNull() } ?: QuickStart.fixed

    fun set(widgetId: Int, starts: List<QuickStart>) = prefs.edit().putString("$widgetId", json.encodeToString(list, starts)).apply()

    fun forget(widgetIds: IntArray) = prefs.edit().apply { widgetIds.forEach { remove("$it") } }.apply()
}

/** Tiles that start something with one tap. */
@UnstableApi
class QuickStartsWidget : WidgetProvider(Widgets::drawQuickStarts) {
    override fun onDeleted(context: Context, ids: IntArray) =
        EntryPointAccessors.fromApplication(context.applicationContext, WidgetPress.Deps::class.java).quickStarts().forget(ids)

    companion object {
        /** Whether [id] is one of this app's quick starts widgets. */
        fun owns(context: Context, id: Int): Boolean =
            AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider == android.content.ComponentName(context, QuickStartsWidget::class.java)
    }
}
