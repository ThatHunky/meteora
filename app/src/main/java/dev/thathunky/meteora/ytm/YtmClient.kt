package dev.thathunky.meteora.ytm

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import dev.thathunky.meteora.domain.Lyrics
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class YtmException(val status: Int, message: String) : Exception(message) {
    val isAuthProblem get() = status == 401 || status == 403
}

/** Extra headers for a signed-in request (cookie + SAPISIDHASH). Null = signed out. */
fun interface YtmAuthProvider {
    suspend fun headers(): Map<String, String>?
}

/**
 * Unofficial YouTube Music InnerTube client (WEB_REMIX). HTTPS only. Works signed-out for
 * search / album / artist / playlist pages; Home and Library need [auth] (M4b).
 */
class YtmClient(
    private val http: HttpClient,
    private val auth: YtmAuthProvider = YtmAuthProvider { null },
) {
    @Volatile private var clientVersion: String = FALLBACK_CLIENT_VERSION
    @Volatile private var versionRead = false
    /** `System.nanoTime` of the last try, null before the first. */
    @Volatile private var versionTriedAt: Long? = null
    private val json = Json { ignoreUnknownKeys = true }
    /** Who YouTube thinks a signed-out caller is. Only for this run, and never sent with the account. */
    @Volatile private var visitor: String? = null

    /** [params]: what an earlier answer for this query gave for the filter ([SearchResults.filters]). */
    suspend fun search(query: String, filter: SearchFilter = SearchFilter.All, params: String? = null): SearchResults =
        YtmParser.search(post("search", buildJsonObject {
            put("query", query)
            (params ?: filter.params)?.let { put("params", it) }
        }))

    /** The rows after [SearchResults.next]. */
    suspend fun moreResults(token: PageToken): SearchResults {
        val t = token.value.encodeURLParameter()
        return YtmParser.search(post("search", buildJsonObject {}, query = "&ctoken=$t&continuation=$t&type=next"))
    }

    suspend fun suggestions(input: String): List<String> =
        YtmParser.suggestions(post("music/get_search_suggestions", buildJsonObject { put("input", input) }))

    suspend fun album(browseId: String): CollectionPage = YtmParser.collection(browse(browseId))

    /** [params]: from a shelf's [MoreLink]. */
    suspend fun playlist(playlistId: String, params: String? = null): CollectionPage =
        YtmParser.collection(browse(if (playlistId.startsWith("VL") || playlistId.startsWith(MusicItem.PODCAST)) playlistId else "VL$playlistId", params))
            // A podcast's page names its playlist nowhere but in its own id.
            .let { if (playlistId.startsWith(MusicItem.PODCAST)) it.copy(playlistId = playlistId.removePrefix(MusicItem.PODCAST)) else it }

    /** The accounts and channels this sign-in can act as; empty signed out. */
    suspend fun accounts(): List<YtmAccount> {
        if (auth.headers() == null) return emptyList()
        return YtmParser.accounts(accountsRaw())
    }

    /** The web player's own account menu. (`account/accounts_list` answers this client with nothing but "OK".) */
    internal suspend fun accountsRaw(): JsonElement {
        val res = http.get("$ORIGIN/getAccountSwitcherEndpoint") {
            header(HttpHeaders.UserAgent, USER_AGENT)
            header(HttpHeaders.Referrer, "$ORIGIN/")
            auth.headers()?.forEach { (k, v) -> header(k, v) }
        }
        if (!res.status.isSuccess()) throw YtmException(res.status.value, "account switcher: HTTP ${res.status.value}")
        return YtmParser.guarded(res.bodyAsText())
    }

    /** Every item of a grid or list page: a shelf's "More", or one of the [LibrarySection]s. */
    suspend fun items(browseId: String, params: String? = null): List<MusicItem> {
        var (items, token) = YtmParser.items(browse(browseId, params))
        val seen = HashSet<String>()
        while (true) {
            val t = token ?: return items
            if (!seen.add(t.value) || seen.size > MAX_PAGES) return items
            val (more, next) = YtmParser.items(browseMore(t))
            items = items + more
            token = next
        }
    }

    /** The library's own lists. The ids are from memory and need a signed-in check (docs/page-controls-plan.md). */
    enum class LibrarySection(val browseId: String) {
        Songs("FEmusic_liked_videos"),
        Albums("FEmusic_liked_albums"),
        Artists("FEmusic_library_corpus_track_artists"),
        Subscriptions("FEmusic_library_corpus_artists"),
        Podcasts("FEmusic_library_non_music_audio_list"),
        Uploads("FEmusic_library_privately_owned_tracks"),
    }

    /** Save an album or playlist to the library, or take it out. Throws when YouTube refuses. */
    suspend fun savePlaylist(playlistId: String, save: Boolean) {
        post(if (save) "like/like" else "like/removelike", buildJsonObject {
            putJsonObject("target") { put("playlistId", playlistId.removePrefix("VL")) }
        })
    }

    /** [channelId] from the page's [Subscription], not its browse id. */
    suspend fun subscribe(channelId: String, subscribe: Boolean) {
        post(if (subscribe) "subscription/subscribe" else "subscription/unsubscribe", buildJsonObject {
            putJsonArray("channelIds") { add(channelId) }
        })
    }

    /** The account's playlists [source] can go into. */
    suspend fun playlistOptions(source: PlaylistSource): List<PlaylistOption> =
        YtmParser.playlistOptions(post("playlist/get_add_to_playlist", buildJsonObject {
            when (source) {
                is PlaylistSource.Songs -> putJsonArray("videoIds") { source.videoIds.forEach { add(it) } }
                is PlaylistSource.Collection -> put("playlistId", source.playlistId.removePrefix("VL"))
                PlaylistSource.None -> Unit
            }
        }))

    /** The new playlist's id; null when YouTube did not name one. */
    suspend fun createPlaylist(title: String, privacy: Privacy, source: PlaylistSource): String? =
        post("playlist/create", buildJsonObject {
            put("title", title)
            put("privacyStatus", privacy.name)
            when (source) {
                is PlaylistSource.Songs -> putJsonArray("videoIds") { source.videoIds.forEach { add(it) } }
                is PlaylistSource.Collection -> put("sourcePlaylistId", source.playlistId.removePrefix("VL"))
                PlaylistSource.None -> Unit
            }
        }).str("playlistId")

    /** False when YouTube did not take it. Without [anyway] that is also its answer to a song that is there already. */
    suspend fun addToPlaylist(playlistId: String, source: PlaylistSource, anyway: Boolean): Boolean {
        fun JsonObjectBuilder.dedupe() {
            // "Skip the check", not "skip the song".
            if (anyway) put("dedupeOption", "DEDUPE_OPTION_SKIP")
        }
        return sendEdits(playlistId) {
            when (source) {
                is PlaylistSource.Songs -> source.videoIds.forEach { id ->
                    addJsonObject {
                        put("action", "ACTION_ADD_VIDEO")
                        put("addedVideoId", id)
                        dedupe()
                    }
                }
                is PlaylistSource.Collection -> addJsonObject {
                    put("action", "ACTION_ADD_PLAYLIST")
                    put("addedFullListId", source.playlistId.removePrefix("VL"))
                    dedupe()
                }
                PlaylistSource.None -> Unit
            }
        }
    }

    /** All of [edits] in one request, in order. False when YouTube did not take them. */
    suspend fun editPlaylist(playlistId: String, edits: List<PlaylistEdit>): Boolean = sendEdits(playlistId) {
        edits.forEach { e ->
            addJsonObject {
                when (e) {
                    is PlaylistEdit.Remove -> {
                        put("action", "ACTION_REMOVE_VIDEO")
                        put("setVideoId", e.setVideoId)
                        put("removedVideoId", e.videoId)
                    }
                    is PlaylistEdit.Move -> {
                        put("action", "ACTION_MOVE_VIDEO_BEFORE")
                        put("setVideoId", e.setVideoId)
                        e.before?.let { put("movedSetVideoIdSuccessor", it) }
                    }
                    is PlaylistEdit.Name -> {
                        put("action", "ACTION_SET_PLAYLIST_NAME")
                        put("playlistName", e.name)
                    }
                    is PlaylistEdit.Description -> {
                        put("action", "ACTION_SET_PLAYLIST_DESCRIPTION")
                        put("playlistDescription", e.text)
                    }
                    is PlaylistEdit.SetPrivacy -> {
                        put("action", "ACTION_SET_PLAYLIST_PRIVACY")
                        put("playlistPrivacy", e.privacy.name)
                    }
                }
            }
        }
    }

    private suspend fun sendEdits(playlistId: String, actions: JsonArrayBuilder.() -> Unit): Boolean =
        YtmParser.editTaken(post("browse/edit_playlist", buildJsonObject {
            put("playlistId", playlistId.removePrefix("VL"))
            putJsonArray("actions", actions)
        }))

    /** Throws when YouTube refuses. */
    suspend fun deletePlaylist(playlistId: String) {
        post("playlist/delete", buildJsonObject { put("playlistId", playlistId.removePrefix("VL")) })
    }

    suspend fun artist(browseId: String): ArtistPage = YtmParser.artist(browse(browseId))

    suspend fun home(): List<Shelf> = YtmParser.shelves(browse("FEmusic_home"))

    /** Any page made of shelves ([BrowsePage]). */
    suspend fun page(link: MoreLink): BrowsePage = YtmParser.page(browse(link.browseId, link.params))

    /** The shelves after [BrowsePage.next]. */
    suspend fun morePage(token: PageToken): BrowsePage = YtmParser.page(browseMore(token))

    /** What YouTube relates to a song; no shelves when it has nothing. */
    suspend fun related(videoId: String): BrowsePage =
        YtmParser.relatedId(nextRaw(videoId))?.let { page(MoreLink(it, null)) } ?: BrowsePage(null, emptyList())

    /** The comments under a video. Null: it takes none. */
    suspend fun comments(videoId: String): CommentPage? = YtmParser.commentsToken(nextRaw(videoId))?.let { moreComments(it) }

    /** The page behind any comments token: another order, more comments, replies. */
    suspend fun moreComments(token: String): CommentPage = YtmParser.comments(post("next", buildJsonObject { put("continuation", token) }))

    /** Who made a song; empty when YouTube has no credits for it (it answers those with an error). */
    suspend fun credits(videoId: String): List<CreditGroup> = try {
        YtmParser.credits(browse("MPTC$videoId"))
    } catch (e: YtmException) {
        if (e.status == 404 || e.status == 400 || e.status == 500) emptyList() else throw e
    }

    /**
     * Counts a play in the account's history, the way the web player does. False when signed out
     * or when YouTube gave no address to call. Never called unless the owner switched it on.
     */
    suspend fun reportPlay(videoId: String): Boolean {
        val headers = auth.headers() ?: return false
        val root = post("player", buildJsonObject {
            put("videoId", videoId)
            putJsonObject("playbackContext") {
                putJsonObject("contentPlaybackContext") { put("signatureTimestamp", System.currentTimeMillis() / 86_400_000 - 1) }
            }
        })
        val url = root["playbackTracking"]["videostatsPlaybackUrl"].str("baseUrl")?.takeIf(::isTrackingUrl) ?: return false
        val cpn = (1..16).map { CPN_CHARS.random() }.joinToString("")
        val sep = if ('?' in url) '&' else '?'
        return http.get("$url${sep}ver=2&c=WEB_REMIX&cpn=$cpn") {
            header(HttpHeaders.UserAgent, USER_AGENT)
            header(HttpHeaders.Referrer, "$ORIGIN/")
            headers.forEach { (k, v) -> header(k, v) }
        }.status.isSuccess()
    }

    /**
     * The newest like first. Asked for by name: without it YouTube uses an order of its own choosing
     * ("Top voted" on the account probed), which puts a new like last. Asking does not change that.
     */
    suspend fun likedSongs(): CollectionPage = YtmParser.collection(browse("VLLM", NEWEST_FIRST_PARAMS))

    /** The next tracks of a playlist page, from [CollectionPage.next]. */
    suspend fun moreTracks(token: PageToken): TrackPage = YtmParser.trackPage(browseMore(token))

    /**
     * [page] with every track, reading page after page. [onPage] gets the list as it grows, so what
     * was read is not lost when a later page throws.
     */
    suspend fun whole(page: CollectionPage, onPage: (CollectionPage) -> Unit = {}): CollectionPage {
        var all = page
        val seen = HashSet<String>()
        while (true) {
            val token = all.next ?: return all
            // The same token again would go round for ever; the limit is far above YouTube's 5000 tracks.
            if (!seen.add(token.value) || seen.size > MAX_PAGES) return all.copy(next = null)
            all += moreTracks(token)
            onPage(all)
        }
    }

    suspend fun libraryPlaylists(): List<MusicItem> {
        val first = browse("FEmusic_liked_playlists")
        val items = YtmParser.shelves(first).flatMap { it.items }.ifEmpty { YtmParser.cards(first) }.toMutableList()
        var token = YtmParser.gridNext(first)
        val seen = HashSet<String>()
        while (token != null && seen.add(token.value) && seen.size <= MAX_PAGES) {
            val more = browseMore(token)
            items += YtmParser.cards(more)
            token = YtmParser.gridNext(more)
        }
        return items
    }

    private suspend fun browseMore(token: PageToken): JsonElement =
        if (token.legacy) {
            val t = token.value.encodeURLParameter()
            post("browse", buildJsonObject {}, query = "&ctoken=$t&continuation=$t&type=next")
        } else {
            post("browse", buildJsonObject { put("continuation", token.value) })
        }

    /** What the YTM player would queue for this video and/or playlist (radio when only a video). */
    suspend fun watchQueue(videoId: String? = null, playlistId: String? = null, params: String? = null): WatchQueue =
        YtmParser.watchQueue(nextRaw(videoId, playlistId, params))

    /** The raw `next` response behind [watchQueue]. [params]: from a `watchPlaylistEndpoint` (automix). */
    internal suspend fun nextRaw(videoId: String? = null, playlistId: String? = null, params: String? = null): JsonElement {
        require(videoId != null || playlistId != null)
        return post("next", buildJsonObject {
            videoId?.let { put("videoId", it) }
            put("playlistId", playlistId ?: "RDAMVM$videoId")
            params?.let { put("params", it) }
            put("enablePersistentPlaylistPanel", true)
            put("isAudioOnly", true)
            put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
        })
    }

    /** More radio tracks after [WatchQueue.continuation]. */
    suspend fun watchQueueContinuation(continuation: String): WatchQueue =
        YtmParser.watchQueue(post("next", buildJsonObject {
            put("continuation", continuation)
            put("enablePersistentPlaylistPanel", true)
            put("isAudioOnly", true)
        }))

    /** Every track of a collection as the player would queue it, not only the first 50. A radio, which never ends: its first page. */
    suspend fun wholeQueue(playlistId: String): WatchQueue {
        var all = watchQueue(playlistId = playlistId)
        if (isEndless(playlistId)) return all
        val seen = HashSet<String>()
        while (true) {
            val token = all.continuation ?: return all
            if (!seen.add(token) || seen.size > MAX_PAGES) return all.copy(continuation = null)
            val more = watchQueueContinuation(token)
            all = all.copy(songs = (all.songs + more.songs).distinctBy { it.videoId }, continuation = more.continuation, likes = all.likes + more.likes)
        }
    }

    /** Like / dislike / clear for the signed-in account. */
    suspend fun rate(videoId: String, status: dev.thathunky.meteora.domain.LikeStatus) {
        val endpoint = when (status) {
            dev.thathunky.meteora.domain.LikeStatus.Like -> "like/like"
            dev.thathunky.meteora.domain.LikeStatus.Dislike -> "like/dislike"
            else -> "like/removelike"
        }
        post(endpoint, buildJsonObject { putJsonObject("target") { put("videoId", videoId) } })
    }

    /**
     * Sends one of an item's [ItemFeedback] tokens ("Not interested", "Don't recommend artist"):
     * it changes the whole account's recommendations. True only when YouTube answers that it
     * processed it. False, never a throw, when signed out (nothing is sent), on an HTTP error or
     * any failure. The token and the answer's body are never logged: only the outcome.
     */
    suspend fun feedback(token: String): Boolean {
        if (auth.headers() == null) return false
        val ok = try {
            YtmParser.feedbackProcessed(post("feedback", buildJsonObject { putJsonArray("feedbackTokens") { add(token) } }))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { android.util.Log.i(FEEDBACK_TAG, "feedback failed: ${e.javaClass.simpleName}${(e as? YtmException)?.let { " HTTP ${it.status}" }.orEmpty()}") }
            return false
        }
        runCatching { android.util.Log.i(FEEDBACK_TAG, "feedback isProcessed=$ok") }
        return ok
    }

    suspend fun browse(browseId: String, params: String? = null): JsonElement = post("browse", buildJsonObject {
        put("browseId", browseId)
        params?.let { put("params", it) }
    })

    /** The lyrics tab's browse id for [videoId] (one `next` call), or null when the response has none. */
    suspend fun lyricsId(videoId: String): String? = YtmParser.lyricsId(nextRaw(videoId))

    /**
     * Lyrics behind a [lyricsId]. Timed ones only come to the Android music client, asked signed
     * out (docs/api-notes.md › Lyrics); if that call fails, the web client's plain text, marked
     * [Lyrics.stopgap] so it is not taken as the track's answer. Null: the track has no lyrics.
     * Throws when neither call gets an answer.
     */
    suspend fun lyrics(browseId: String): Lyrics? {
        val body = buildJsonObject { put("browseId", browseId) }
        val android = try {
            post("browse", body, android = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (android != null) return YtmParser.lyrics(android)
        return YtmParser.lyrics(post("browse", body))?.copy(stopgap = true)
    }

    private suspend fun post(endpoint: String, body: JsonObject, android: Boolean = false, query: String = ""): JsonElement {
        if (!android) ensureClientVersion()
        val locale = Locale.getDefault()
        val version = if (android) ANDROID_MUSIC_VERSION else clientVersion
        val full = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    if (android) {
                        put("clientName", "ANDROID_MUSIC")
                        put("clientVersion", version)
                        put("androidSdkVersion", 30)
                        put("osName", "Android")
                        put("osVersion", "11")
                    } else {
                        put("clientName", "WEB_REMIX")
                        put("clientVersion", version)
                    }
                    put("hl", if (locale.language == "uk") "uk" else "en")
                    put("gl", locale.country.ifBlank { "UA" })
                }
            }
            body.forEach { (k, v) -> put(k, v) }
        }
        // The Android client is always asked signed out: never with the account's cookies.
        val authHeaders = if (android) null else auth.headers()
        val res = http.post("$BASE/$endpoint?prettyPrint=false$query") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Origin, ORIGIN)
            if (android) {
                header(HttpHeaders.UserAgent, ANDROID_MUSIC_USER_AGENT)
                header("X-YouTube-Client-Name", "21")
                header("X-YouTube-Client-Version", version)
            } else {
                header(HttpHeaders.Referrer, "$ORIGIN/")
                header(HttpHeaders.UserAgent, USER_AGENT)
                header("X-Goog-Api-Format-Version", "1")
            }
            authHeaders?.forEach { (k, v) -> header(k, v) }
            // Signed out, a next page is empty unless it is asked for by the visitor the first one was given to.
            if (authHeaders == null && !android) visitor?.let { header("X-Goog-Visitor-Id", it) }
            setBody(full.toString())
        }
        val text = res.bodyAsText()
        if (!res.status.isSuccess()) throw YtmException(res.status.value, "InnerTube $endpoint: HTTP ${res.status.value}")
        return json.parseToJsonElement(text).also {
            if (authHeaders == null && !android) it["responseContext"].str("visitorData")?.let { v -> visitor = v }
        }
    }

    /** The web client version drifts; read the current one from the page once per process. A failed try (offline) is repeated, a minute later at the earliest. */
    private suspend fun ensureClientVersion() {
        val now = System.nanoTime()
        if (versionRead || versionTriedAt?.let { now - it < VERSION_PAUSE_NS } == true) return
        versionTriedAt = now
        runCatching {
            val page = http.get(ORIGIN) { header(HttpHeaders.UserAgent, USER_AGENT) }.bodyAsText()
            Regex("\"INNERTUBE_CLIENT_VERSION\":\"([0-9.]+)\"").find(page)?.groupValues?.get(1)
        }.getOrNull()?.let {
            clientVersion = it
            versionRead = true
        }
    }

    /** [code]: how the params of this filter start, whatever the query. */
    enum class SearchFilter(val params: String?, private val code: String?) {
        All(null, null),
        // Filter params, each verified live on 2026-11-21 (see docs/api-notes.md).
        Songs("EgWKAQIIAWoMEAMQBBAJEA4QChAF", "EgWKAQII"),
        Videos("EgWKAQIQAWoMEAMQBBAJEA4QChAF", "EgWKAQIQ"),
        Albums("EgWKAQIYAWoMEAMQBBAJEA4QChAF", "EgWKAQIY"),
        Artists("EgWKAQIgAWoMEAMQBBAJEA4QChAF", "EgWKAQIg"),
        Playlists("EgeKAQQoAEABagoQAxAEEAoQCRAF", "EgeKAQQoAE"),
        FeaturedPlaylists("EgeKAQQoADgBagwQAxAEEAkQDhAKEAU%3D", "EgeKAQQoAD"),
        Podcasts("EgWKAQJQAWoMEAMQBBAJEA4QChAF", "EgWKAQJQ"),
        Episodes("EgWKAQJIAWoMEAMQBBAJEA4QChAF", "EgWKAQJI"),
        Profiles("EgWKAQJYAWoMEAMQBBAJEA4QChAF", "EgWKAQJY"),
        ;

        companion object {
            fun of(params: String): SearchFilter? = entries.firstOrNull { it.code != null && params.startsWith(it.code) }
        }
    }

    companion object {
        const val ORIGIN = "https://music.youtube.com"
        private const val MAX_PAGES = 100
        private const val VERSION_PAUSE_NS = 60_000_000_000L
        private const val CPN_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"

        /** The account's cookies go along with this call: YouTube's own hosts over HTTPS only. */
        internal fun isTrackingUrl(url: String): Boolean {
            val u = runCatching { java.net.URI(url.substringBefore('?')) }.getOrNull() ?: return false
            return u.scheme == "https" && u.userInfo == null && u.host?.let { it == "youtube.com" || it.endsWith(".youtube.com") } == true
        }
        /** The web player's "Shuffle play": the whole list in random order, over all its pages (docs/bugfix-plan.md). */
        const val SHUFFLE_PARAMS = "wAEB8gECKAE%3D"
        /** A playlist page's "Newest first", from its own sort menu (docs/api-notes.md). */
        const val NEWEST_FIRST_PARAMS = "oAYBwgYCIgDaCAQIAhAD"
        /** Logcat tag for the feedback call's outcome (never its token). */
        const val FEEDBACK_TAG = "YtmFeedback"
        private const val BASE = "$ORIGIN/youtubei/v1"
        const val FALLBACK_CLIENT_VERSION = "1.20261117.06.00"
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        /** Probed 2026-11-22; version 5.01 got HTTP 400, so an old version is refused. */
        const val ANDROID_MUSIC_VERSION = "7.27.52"
        private const val ANDROID_MUSIC_USER_AGENT = "com.google.android.apps.youtube.music/$ANDROID_MUSIC_VERSION (Linux; U; Android 11) gzip"
    }
}
