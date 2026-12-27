package dev.thathunky.meteora.widget

import android.animation.ValueAnimator
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.text.format.DateUtils
import android.util.LruCache
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.media3.common.util.UnstableApi
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.MeteoraActivity
import dev.thathunky.meteora.R
import dev.thathunky.meteora.data.LaunchRequests
import dev.thathunky.meteora.data.PairedPcStore
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.domain.LikeStatus
import dev.thathunky.meteora.domain.Lyrics
import dev.thathunky.meteora.domain.Track
import dev.thathunky.meteora.domain.currentLine
import dev.thathunky.meteora.domain.withArtSize
import dev.thathunky.meteora.lyrics.LyricsRepository
import dev.thathunky.meteora.playback.PlayTile
import dev.thathunky.meteora.playback.PlayerWidget
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Draws the home-screen widgets. They follow the session service, which runs whenever something
 * plays, on the phone or the PC (docs/widgets-plan.md). Always a whole update: loaded covers are
 * kept, so a redraw has its cover at once and does not flash.
 */
@UnstableApi
@Singleton
class Widgets @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: PlaybackRouter,
    private val pcs: PairedPcStore,
    private val starts: QuickStartStore,
    private val lyrics: LyricsRepository,
    @AppScope private val scope: CoroutineScope,
) {
    private val manager: AppWidgetManager get() = AppWidgetManager.getInstance(context)
    private val covers = object : LruCache<String, Bitmap>(COVERS_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Whether a PC is paired, as last read. */
    @Volatile private var paired = false

    /** For the session service, as long as it lives. */
    fun follow(scope: CoroutineScope) {
        scope.launch {
            router.state.map(NowShown::of).distinctUntilChanged().collect { TileService.requestListeningState(context, ComponentName(context, PlayTile::class.java)) }
        }
        scope.launch {
            combine(router.state, router.target, pcs.pc) { _, _, pc -> paired = pc != null; player() to standsAt(router.state.value) }.distinctUntilChanged().collectLatest { drawPlayer() }
        }
        scope.launch {
            combine(counting, placings) { on, _ -> on }.collectLatest { if (it) followPosition() }
        }
        scope.launch {
            router.state.map(UpNextShown::of).distinctUntilChanged().collectLatest { drawUpNext() }
        }
        scope.launch {
            combine(router.state, counting, placings) { s, on, n -> Sung(NowShown.of(s), s?.track?.videoId, (s?.track?.durationSec ?: 0.0) > 0, standsAt(s), on, n) }
                .distinctUntilChanged().collectLatest { followLyrics(it.on) }
        }
    }

    /** What the words depend on. The length counts because LRCLIB is not asked before it is known. */
    private data class Sung(val now: NowShown, val videoId: String?, val known: Boolean, val standsAt: Int?, val on: Boolean, val placings: Int)

    /** Counts widgets being placed, so that what ticks looks again whether there is one. */
    private val placings = MutableStateFlow(0)

    /** Something plays and somebody can see it: only then does anything tick. */
    private val counting: Flow<Boolean> by lazy {
        combine(screenOn(), router.state.map { it?.isPlaying == true }.distinctUntilChanged()) { on, playing -> on && playing }.distinctUntilChanged()
    }

    private fun screenOn(): Flow<Boolean> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { trySend(intent.action == Intent.ACTION_SCREEN_ON) }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        trySend(context.getSystemService(PowerManager::class.java).isInteractive)
        awaitClose { context.unregisterReceiver(receiver) }
    }.conflate()

    /** All of them, from the state as it is now. */
    suspend fun drawAll() {
        // Also in a process that has just been started for a press.
        paired = pcs.pc.first() != null
        drawPlayer()
        drawUpNext()
        followLyrics(on = false)
    }

    /** At once, for a service that is going away. */
    fun drawStopped() {
        val p = player()
        putPlayer(p.copy(now = p.now.copy(playing = false), counting = false))
        val u = UpNextShown.of(router.state.value)
        putUpNext(u.copy(now = u.now.copy(playing = false)))
        putLyrics(u.now.copy(playing = false), lastWords)
    }

    // ---- Player ----

    private fun player() = PlayerShown.of(router.state.value, router.isPhone, paired)

    /** A player widget was placed, or its drawing is out of date. */
    suspend fun placedPlayer() {
        paired = pcs.pc.first() != null
        placings.value++
        drawPlayer()
    }

    private suspend fun drawPlayer() {
        val p = player()
        if (!putPlayer(p)) return
        if (loadMissing(listOfNotNull(p.now.artwork), COVER_PX)) putPlayer(player())
    }

    @Volatile private var drawnSec = 0.0
    @Volatile private var drawnAtMs = 0L

    /** False: no such widget is on a home screen. */
    private fun putPlayer(p: PlayerShown): Boolean = put(PlayerWidget::class, p.now) { now, _ ->
        drawnAtMs = SystemClock.elapsedRealtime()
        drawnSec = router.state.value?.progressAt(drawnAtMs) ?: 0.0
        fun views(layout: Int) = RemoteViews(context.packageName, layout).apply {
            now(now, titleLines = if (layout == R.layout.widget_player_full) 2 else 1)
            extras(p)
        }
        // The launcher takes the largest that fits. Sizes in dp.
        RemoteViews(
            mapOf(
                SizeF(100f, 40f) to views(R.layout.widget_player_small),
                SizeF(210f, 40f) to views(R.layout.widget_player).apply { setViewVisibility(R.id.widget_previous, View.GONE) },
                SizeF(350f, 40f) to views(R.layout.widget_player),
                SizeF(230f, 124f) to views(R.layout.widget_player_rows),
                SizeF(230f, 168f) to views(R.layout.widget_player_full),
                SizeF(230f, 280f) to views(R.layout.widget_player_large),
            ),
        )
    }

    /** The clock counts by itself; the bar has to be moved. */
    private suspend fun followPosition() {
        while (placed(PlayerWidget::class).isNotEmpty()) {
            delay(1_000)
            val s = router.state.value ?: continue
            val now = SystemClock.elapsedRealtime()
            if (now - drawnAtMs >= BAR_EVERY_MS || seeked(drawnSec, drawnAtMs, s.progressAt(now), now, s.speed)) putPlayer(player())
        }
    }

    private fun RemoteViews.extras(p: PlayerShown) {
        val something = p.now.title != null
        setViewVisibility(R.id.widget_like, if (something && p.like != LikeStatus.Unknown) View.VISIBLE else View.INVISIBLE)
        val liked = p.like == LikeStatus.Like
        icon(R.id.widget_like, if (liked) R.drawable.ic_like_on else R.drawable.ic_like, if (liked) R.string.action_unlike else R.string.action_like, liked)
        setOnClickPendingIntent(R.id.widget_like, WidgetPress.intent(context, WidgetPress.LIKE))
        when (p.onPhone) {
            null -> icon(R.id.widget_other, R.drawable.ic_shuffle, R.string.shuffle, p.shuffle)
            true -> icon(R.id.widget_other, R.drawable.ic_phone, R.string.widget_to_pc)
            false -> icon(R.id.widget_other, R.drawable.ic_pc, R.string.widget_to_phone)
        }
        setOnClickPendingIntent(R.id.widget_other, WidgetPress.intent(context, if (p.onPhone == null) WidgetPress.SHUFFLE else WidgetPress.OTHER_TARGET))

        setViewVisibility(R.id.widget_progress_row, if (something && p.lengthSec > 0) View.VISIBLE else View.INVISIBLE)
        setProgressBar(R.id.widget_progress, 1000, progressOf1000(drawnSec, p.lengthSec), false)
        setChronometer(R.id.widget_position, drawnAtMs - (drawnSec * 1000).toLong(), null, p.counting)
        // A stopped clock takes the moment the launcher gets to this drawing, which can be minutes later: say the time instead.
        if (!p.counting) setTextViewText(R.id.widget_position, DateUtils.formatElapsedTime(drawnSec.toLong()))
        setTextViewText(R.id.widget_length, DateUtils.formatElapsedTime(p.lengthSec.toLong()))
    }

    // ---- Up next ----

    suspend fun drawUpNext() {
        val u = UpNextShown.of(router.state.value)
        if (!putUpNext(u)) return
        val now = loadMissing(listOfNotNull(u.now.artwork), COVER_PX)
        if (loadMissing(u.songs.mapNotNull { it.artwork }, ROW_PX) || now) putUpNext(UpNextShown.of(router.state.value))
    }

    private fun putUpNext(u: UpNextShown): Boolean = put(UpNextWidget::class, u.now) { now, _ ->
        RemoteViews(context.packageName, R.layout.widget_up_next).apply {
            now(now)
            val rows = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
            u.songs.forEach { song ->
                rows.addItem(
                    song.index.toLong(),
                    RemoteViews(context.packageName, R.layout.widget_up_next_row).apply {
                        cover(R.id.widget_row_cover, song.artwork, ROW_PX)
                        setTextViewText(R.id.widget_row_title, song.title)
                        setTextViewText(R.id.widget_row_artist, song.artist)
                        setOnClickFillInIntent(R.id.widget_row, Intent().putExtra(WidgetPress.VIDEO_ID, song.videoId).putExtra(WidgetPress.INDEX, song.index))
                    },
                )
            }
            setRemoteAdapter(R.id.widget_list, rows.build())
            setEmptyView(R.id.widget_list, R.id.widget_empty)
            setPendingIntentTemplate(R.id.widget_list, WidgetPress.template(context, WidgetPress.JUMP))
        }
    }

    // ---- Lyrics ----

    private sealed interface Words {
        data class Lines(val shown: LinesShown) : Words
        data class Note(val text: Int?) : Words
    }

    /** What is on the widget, for a redraw that is about something else. */
    @Volatile private var lastWords: Words = Words.Note(R.string.widget_lyrics_waiting)

    suspend fun placedLyrics() {
        placings.value++
        followLyrics(on = false)
    }

    /** Draws the words, and with [on] goes on doing so line after line. YouTube is asked only here: not without such a widget. */
    private suspend fun followLyrics(on: Boolean) {
        if (placed(LyricsWidget::class).isEmpty()) return
        val track = router.state.value?.track ?: return showWords(Words.Note(R.string.widget_lyrics_waiting))
        coroutineScope {
            // Beside the words, which can take seconds.
            launch { if (loadMissing(listOfNotNull(track.artworkUrl), COVER_PX)) showWords() }
            var found = findLyrics(track, clear = true)
            // No network for a moment is not the whole song.
            while (found.isFailure && on) {
                showWords(Words.Note(R.string.lyrics_error))
                delay(LYRICS_AGAIN_MS)
                found = findLyrics(track, clear = false)
            }
            followLines(track, found, on)
        }
    }

    /** [words], or those it has with what has changed around them. */
    @Synchronized
    private fun showWords(words: Words = lastWords) {
        lastWords = words
        putLyrics(NowShown.of(router.state.value), words)
    }

    /** [clear]: nothing in the words' place while they are looked for, but not for the blink a kept answer takes. */
    private suspend fun findLyrics(track: Track, clear: Boolean): Result<Lyrics?> = coroutineScope {
        val looking = launch { if (clear) { delay(150); showWords(Words.Note(null)) } }
        try {
            Result.success(lyrics.lyrics(track))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            looking.cancel()
        }
    }

    private suspend fun followLines(track: Track, found: Result<Lyrics?>, on: Boolean) {
        val words = found.getOrNull()
        val lines = words?.lines.orEmpty()
        if (words?.synced != true || lines.isEmpty()) {
            return showWords(Words.Note(if (found.isFailure) R.string.lyrics_error else if (lines.isEmpty()) R.string.lyrics_none else R.string.widget_lyrics_untimed))
        }
        var shown = -2
        while (true) {
            val s = router.state.value ?: return
            if (s.track?.videoId != track.videoId) return
            val at = (s.progressAt(SystemClock.elapsedRealtime()) * 1000).toLong()
            val line = currentLine(lines, at)
            if (line != shown) showWords(Words.Lines(LinesShown.of(lines, line)))
            shown = line
            if (!on) return
            delay(untilNextLineMs(lines, line, at, s.speed))
        }
    }

    /** What the lyrics widget had last: another line slides in, the same ones stay as they are. */
    private var drawnWords: Words? = null
    private var linesTurn = Turn()

    private fun putLyrics(now: NowShown, words: Words): Boolean = put(LyricsWidget::class, now) { song, tidy ->
        val turn = linesTurn.next(changed = drawnWords != null && drawnWords != words, tidy)
        drawnWords = words
        linesTurn = turn
        fun views(around: Int) = RemoteViews(context.packageName, R.layout.widget_lyrics).apply {
            now(song)
            turn(R.id.widget_lyrics_lines, R.id.widget_lyrics_flip, R.layout.widget_lyrics_flip, turn, lines(words, around))
        }
        RemoteViews(mapOf(SizeF(170f, 90f) to views(1), SizeF(170f, 190f) to views(2), SizeF(170f, 240f) to views(3), SizeF(170f, 280f) to views(4)))
    }

    /** [around]: how many lines beside the one being sung have room. */
    private fun lines(words: Words, around: Int) = RemoteViews(context.packageName, R.layout.widget_lyrics_lines).apply {
        val lines = (words as? Words.Lines)?.shown
        fun line(id: Int, text: String?, room: Boolean) {
            setTextViewText(id, text.orEmpty())
            setViewVisibility(id, if (room && text != null) View.VISIBLE else View.GONE)
        }
        line(R.id.widget_lyrics_before, lines?.before, around >= 2)
        line(R.id.widget_lyrics_line, lines?.line ?: (words as? Words.Note)?.text?.let(context::getString).orEmpty(), true)
        line(R.id.widget_lyrics_after, lines?.after?.getOrNull(0), around >= 1)
        line(R.id.widget_lyrics_after2, lines?.after?.getOrNull(1), around >= 3)
        line(R.id.widget_lyrics_after3, lines?.after?.getOrNull(2), around >= 4)
        // What the app says is not a line of the song.
        setTextViewTextSize(R.id.widget_lyrics_line, TypedValue.COMPLEX_UNIT_SP, if (lines != null) 20f else 16f)
        setColor(R.id.widget_lyrics_line, "setTextColor", if (lines != null) R.color.widget_accent else R.color.widget_text_soft)
    }

    // ---- Quick starts ----

    suspend fun drawQuickStarts() {
        val ids = placed(QuickStartsWidget::class)
        if (ids.isEmpty()) return
        ids.forEach(::putQuickStarts)
        if (loadMissing(ids.flatMap { id -> starts.of(id).mapNotNull { it.cover } }, TILE_PX)) ids.forEach(::putQuickStarts)
    }

    private fun putQuickStarts(id: Int) {
        val all = starts.of(id)
        val sizes = buildMap {
            for ((columns, width) in listOf(2 to 130f, 3 to 200f, 4 to 270f)) for ((rows, height) in listOf(1 to 80f, 2 to 190f)) {
                put(SizeF(width, height), quickStarts(all, columns, rows))
            }
        }
        manager.updateAppWidget(id, RemoteViews(sizes))
    }

    private fun quickStarts(all: List<QuickStart>, columns: Int, rows: Int) = RemoteViews(context.packageName, R.layout.widget_quick_starts).apply {
        removeAllViews(R.id.widget_rows)
        tileRows(all.size, columns, rows).forEach { places ->
            val row = RemoteViews(context.packageName, R.layout.widget_start_row)
            row.removeAllViews(R.id.widget_row)
            all.slice(places).forEach { row.addView(R.id.widget_row, tile(it)) }
            addView(R.id.widget_rows, row)
        }
    }

    private fun tile(start: QuickStart) = RemoteViews(context.packageName, R.layout.widget_start_tile).apply {
        val icon = when (start.id) {
            QuickStart.liked.id -> R.drawable.ic_like_on
            QuickStart.DOWNLOADS -> R.drawable.ic_shortcut_downloads_symbol
            QuickStart.SEARCH -> R.drawable.ic_shortcut_search_symbol
            else -> null
        }
        if (icon != null) {
            setImageViewResource(R.id.widget_tile_icon, icon)
            setViewVisibility(R.id.widget_tile_icon, View.VISIBLE)
        } else {
            cover(R.id.widget_tile_cover, start.cover, TILE_PX)
        }
        val name = when (start.id) {
            QuickStart.liked.id -> context.getString(R.string.library_liked)
            QuickStart.DOWNLOADS -> context.getString(R.string.library_downloads)
            QuickStart.SEARCH -> context.getString(R.string.nav_search)
            else -> start.title
        }
        setTextViewText(R.id.widget_tile_title, name)
        setOnClickPendingIntent(R.id.widget_tile, if (start.id == QuickStart.SEARCH) openSearch() else WidgetPress.start(context, start.id))
    }

    private fun openSearch() = PendingIntent.getActivity(
        context, 3,
        Intent(context, MeteoraActivity::class.java).setAction(LaunchRequests.OPEN).setData(Uri.fromParts("meteora-open", LaunchRequests.Place.Search.name.lowercase(), null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // ---- What they share ----

    private fun placed(widget: KClass<out AppWidgetProvider>): IntArray = manager.getAppWidgetIds(ComponentName(context, widget.java))

    /**
     * How a drawing treats one of the ViewFlippers. [turns]: it moves on to something new. [held]:
     * an earlier drawing did, and the one that tidies up after it has not come yet.
     */
    private data class Turn(val turns: Boolean = false, val held: Boolean = false) {
        val open get() = turns || held

        fun next(changed: Boolean, tidy: Boolean) = when {
            tidy -> Turn()
            !changed -> Turn(held = open)
            // One change right after another: show it at once.
            open || !ValueAnimator.areAnimatorsEnabled() -> Turn()
            else -> Turn(turns = true)
        }
    }

    /** A song as a widget has it, with the picture that is really on it, and where that is from. */
    private data class Song(val now: NowShown, val cover: Bitmap?, val coverUrl: String?, val coverTurn: Turn, val wordsTurn: Turn)

    private val drawn = HashMap<KClass<out AppWidgetProvider>, Song>()
    private val redraw = HashMap<KClass<out AppWidgetProvider>, () -> Unit>()
    private val tidying = HashMap<KClass<out AppWidgetProvider>, Job>()

    @Synchronized
    private fun put(widget: KClass<out AppWidgetProvider>, now: NowShown, tidy: Boolean = false, views: (Song, tidy: Boolean) -> RemoteViews): Boolean {
        val ids = placed(widget)
        if (ids.isEmpty()) {
            drawn.remove(widget)
            return false
        }
        val before = drawn[widget]
        val url = now.artwork
        // The old cover stays until the new one is here, rather than a blank between them.
        val loaded = url?.let { covers[key(it, COVER_PX)] }
        val waits = loaded == null && url != null && url !in unread && before != null
        val cover = if (waits) before.cover else loaded
        val coverUrl = if (waits) before.coverUrl else url.takeIf { loaded != null }
        val song = Song(
            now, cover, coverUrl,
            coverTurn = (before?.coverTurn ?: Turn()).next(before != null && before.coverUrl != coverUrl, tidy),
            wordsTurn = (before?.wordsTurn ?: Turn()).next(before != null && (before.now.title != now.title || before.now.artist != now.artist), tidy),
        )
        manager.updateAppWidget(ids, views(song, tidy))
        drawn[widget] = song
        redraw[widget] = { put(widget, now, tidy = true, views) }
        // Then a whole drawing, for the next turn to start from and for a launcher that starts anew.
        val open = song.coverTurn.open || song.wordsTurn.open || (widget == LyricsWidget::class && linesTurn.open)
        if (open && tidying[widget]?.isActive != true) {
            tidying[widget] = scope.launch {
                delay(TURN_MS)
                synchronized(this@Widgets) {
                    tidying.remove(widget)
                    redraw[widget]?.invoke()
                }
            }
        }
        return true
    }

    /**
     * Shows [views] in the ViewFlipper in [frame], which has a single child whenever nothing moves.
     * A turn adds the new one and goes to it. Counting on which of several is shown does not work:
     * a launcher that is not in front misses drawings and gets only the last one.
     */
    private fun RemoteViews.turn(frame: Int, flipper: Int, layout: Int, turn: Turn, views: RemoteViews) {
        when {
            turn.held -> Unit
            turn.turns -> {
                addView(flipper, views)
                setDisplayedChild(flipper, 1)
            }
            else -> {
                removeAllViews(frame)
                addView(frame, RemoteViews(context.packageName, layout).apply { removeAllViews(flipper); addView(flipper, views) })
            }
        }
    }

    /** The cover, the words, and play, next and previous where the layout has them. */
    private fun RemoteViews.now(song: Song, titleLines: Int = 1) {
        val n = song.now
        val picture = RemoteViews(context.packageName, R.layout.widget_cover_image).apply {
            if (song.cover != null) setImageViewBitmap(R.id.widget_cover_image, song.cover) else setImageViewResource(R.id.widget_cover_image, R.drawable.widget_no_cover)
        }
        val words = RemoteViews(context.packageName, R.layout.widget_song).apply {
            setTextViewText(R.id.widget_title, n.title ?: context.getString(R.string.widget_nothing))
            setInt(R.id.widget_title, "setMaxLines", titleLines)
            setTextViewText(R.id.widget_artist, n.artist)
            setViewVisibility(R.id.widget_artist, if (n.artist.isEmpty()) View.GONE else View.VISIBLE)
        }
        turn(R.id.widget_cover, R.id.widget_cover_flip, R.layout.widget_cover_flip, song.coverTurn, picture)
        turn(R.id.widget_song, R.id.widget_song_flip, R.layout.widget_song_flip, song.wordsTurn, words)
        setImageViewResource(R.id.widget_toggle, if (n.playing) R.drawable.ic_pause else R.drawable.ic_play)
        setContentDescription(R.id.widget_toggle, context.getString(if (n.playing) R.string.action_pause else R.string.action_play))
        // Nothing to go on with: open the app instead.
        setOnClickPendingIntent(R.id.widget_toggle, if (n.title == null) open() else WidgetPress.intent(context, WidgetPress.TOGGLE))
        setOnClickPendingIntent(R.id.widget_next, WidgetPress.intent(context, WidgetPress.NEXT))
        setOnClickPendingIntent(R.id.widget_previous, WidgetPress.intent(context, WidgetPress.PREVIOUS))
        setOnClickPendingIntent(R.id.widget_root, open())
    }

    private fun RemoteViews.icon(id: Int, image: Int, label: Int, on: Boolean = false) {
        setImageViewResource(id, image)
        setContentDescription(id, context.getString(label))
        setColor(id, "setColorFilter", if (on) R.color.widget_accent else R.color.widget_text)
    }

    private fun RemoteViews.cover(id: Int, url: String?, px: Int) {
        val bitmap = url?.let { covers[key(it, px)] }
        if (bitmap != null) setImageViewBitmap(id, bitmap) else setImageViewResource(id, R.drawable.widget_no_cover)
    }

    private fun open() = PendingIntent.getActivity(
        context, 1, Intent(context, MeteoraActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun key(url: String, px: Int) = "$px $url"

    /** Pictures that did not load: nothing is waited for there. */
    private val unread: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** True when there is something to draw again for: a picture was missing. */
    private suspend fun loadMissing(urls: List<String>, px: Int): Boolean {
        val missing = urls.distinct().filter { covers[key(it, px)] == null }
        if (missing.isEmpty()) return false
        val loader = SingletonImageLoader.get(context)
        withTimeoutOrNull(5_000) {
            missing.forEach { url ->
                launch {
                    // Filled, not fitted: a video's picture is wide, and the widget crops it.
                    val request = ImageRequest.Builder(context).data(url.withArtSize(px)).size(px).scale(Scale.FILL).allowHardware(false).build()
                    (loader.execute(request) as? SuccessResult)?.image?.toBitmap()?.let { covers.put(key(url, px), it) }
                }
            }
        }
        missing.forEach { if (covers[key(it, px)] == null) unread += it else unread -= it }
        // Also when none came: the widget still has the cover from before.
        return true
    }

    private companion object {
        const val COVERS_BYTES = 8 * 1024 * 1024
        const val COVER_PX = 480
        const val ROW_PX = 120
        const val TILE_PX = 240
        const val BAR_EVERY_MS = 5_000L
        const val LYRICS_AGAIN_MS = 15_000L
        /** A little longer than the longest animation in res/anim/widget_*. */
        const val TURN_MS = 600L
    }
}
