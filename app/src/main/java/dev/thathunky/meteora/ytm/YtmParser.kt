package dev.thathunky.meteora.ytm

import dev.thathunky.meteora.domain.LikeStatus
import dev.thathunky.meteora.domain.LyricLine
import dev.thathunky.meteora.domain.Lyrics
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Defensive InnerTube parsing. Layouts move around often (search results recently moved from one
 * musicShelfRenderer into per-item itemSectionRenderers), so instead of fixed paths this finds the
 * renderers we know *anywhere* in the tree, in document order, and reads only stable fields.
 * Anything unexpected is skipped, never thrown.
 */
object YtmParser {

    // ---- public entry points ----

    fun search(root: JsonElement): SearchResults {
        val shelf = root.findAll("musicCardShelfRenderer").firstOrNull()
        val card = shelf?.let(::cardItem)
        // The songs inside an artist's card say only "Song • 4:51": the artist is the card's.
        val ofCard = shelf?.songRows().orEmpty().map { it.videoId }.toSet()
        val artist = (card as? MusicItem.Artist)?.let { ArtistRef(it.title, it.browseId) }
        val items = root.findAll("musicResponsiveListItemRenderer").mapNotNull(::responsiveItem)
            .map { if (artist != null && it is MusicItem.Song && it.artists.isEmpty() && it.videoId in ofCard) it.copy(artists = listOf(artist)) else it }
            .filterNot { card != null && it.sameAs(card) }
        val filters = root.findAll("chipCloudChipRenderer").mapNotNull { c ->
            val params = c["navigationEndpoint"]["searchEndpoint"].str("params") ?: return@mapNotNull null
            YtmClient.SearchFilter.of(params)?.let { it to params }
        }.toMap()
        val next = root.findAllOf(listOf("musicShelfRenderer", "musicShelfContinuation"))
            .firstNotNullOfOrNull { (_, s) -> s["continuations"].array().firstNotNullOfOrNull { it["nextContinuationData"].str("continuation") } }
        return SearchResults(card, items, filters, next?.let { PageToken(it, legacy = true) })
    }

    fun suggestions(root: JsonElement): List<String> =
        root.findAll("searchSuggestionRenderer").mapNotNull { it["suggestion"].runsText().ifBlank { null } }

    /** Home, artist pages, explore: every carousel/list shelf with its title. */
    fun shelves(root: JsonElement): List<Shelf> = shelves(root, SHELF_KEYS)

    private fun shelves(root: JsonElement, keys: List<String>): List<Shelf> = root.findAllOf(keys).mapNotNull { (_, shelf) ->
        val header = shelf["header"]
        val title = (header["musicCarouselShelfBasicHeaderRenderer"] ?: header["musicShelfHeaderRenderer"] ?: header["gridHeaderRenderer"])["title"].runsText()
            .ifBlank { shelf["title"].runsText() }
        val entries = (shelf["contents"] ?: shelf["items"]).array()
        val tiles = entries.mapNotNull { it["musicNavigationButtonRenderer"]?.let(::tile) }
        val items = entries.mapNotNull { c ->
            c["musicTwoRowItemRenderer"]?.let { twoRowItem(it as JsonObject) }
                ?: c["musicResponsiveListItemRenderer"]?.let { responsiveItem(it as JsonObject) }
                ?: c["musicMultiRowListItemRenderer"]?.let { episodeRow(it as JsonObject) }
        }
        val more = header["musicCarouselShelfBasicHeaderRenderer"]["moreContentButton"]
            ?.findAll("browseEndpoint")?.firstOrNull()
            ?: shelf["bottomEndpoint"]["browseEndpoint"]
        // "UC…" leads back to the channel with a tab chosen, which answers with an empty page.
        val link = more.str("browseId")?.takeIf { !it.startsWith("UC") }?.let { MoreLink(it, more.str("params")) }
        if (items.isEmpty() && tiles.isEmpty()) null else Shelf(title, items, link, tiles)
    }

    private fun tile(b: JsonElement): PageTile? {
        val to = b["clickCommand"]["browseEndpoint"]
        return PageTile(
            title = b["buttonText"].runsText().ifBlank { return null },
            link = MoreLink(to.str("browseId") ?: return null, to.str("params")),
            color = b["solid"].str("leftStripeColor")?.toLongOrNull(),
        )
    }

    /** Any page of shelves, or the further shelves behind a [BrowsePage.next]. */
    fun page(root: JsonElement): BrowsePage {
        val list = root.findAllOf(listOf("sectionListRenderer", "sectionListContinuation")).firstOrNull()?.second
        return BrowsePage(
            title = root["header"]["musicHeaderRenderer"]["title"].runsText().ifBlank { null },
            shelves = shelves(root, SHELF_KEYS + "gridRenderer"),
            chips = root.findAll("chipCloudChipRenderer").mapNotNull { c ->
                val to = c["navigationEndpoint"]["browseEndpoint"]
                PageChip(c["text"].runsText().ifBlank { return@mapNotNull null }, MoreLink(to.str("browseId") ?: return@mapNotNull null, to.str("params")))
            },
            // The list's own token only: a shelf inside may have one too, for its own rows.
            next = list["continuations"].array().firstNotNullOfOrNull { it["nextContinuationData"].str("continuation") }?.let { PageToken(it, legacy = true) }
                ?: list["contents"].array().firstNotNullOfOrNull { it["continuationItemRenderer"]?.findAll("continuationCommand")?.firstOrNull()?.str("token") }?.let { PageToken(it) },
            message = root.findAll("messageRenderer").firstOrNull()?.get("text").runsText().ifBlank { null },
        )
    }

    /** The token of the Comments tab in a `next` response; null when the video takes no comments. */
    fun commentsToken(root: JsonElement): String? = root.findAll("tabRenderer").firstNotNullOfOrNull { t ->
        // Neither the title nor an icon says which tab it is in every language: the others open pages, this one holds a list to load.
        t["content"]["sectionListRenderer"]["continuations"].array().firstNotNullOfOrNull { it["reloadContinuationData"].str("continuation") }
    }

    /** Comments, more of them, or replies. The words are in entities beside the list that orders them. */
    fun comments(root: JsonElement): CommentPage {
        val words = root.findAll("commentEntityPayload").associateBy { it["properties"].str("commentId") }
        val items = root["onResponseReceivedEndpoints"].array().flatMap { e ->
            (e["reloadContinuationItemsCommand"] ?: e["appendContinuationItemsAction"])["continuationItems"].array()
        }
        val header = items.firstNotNullOfOrNull { it["commentsHeaderRenderer"] }
        return CommentPage(
            count = header["countText"].runsText().ifBlank { null },
            sorts = header["sortMenu"]["sortFilterSubMenuRenderer"]["subMenuItems"].array().mapNotNull { s ->
                CommentPage.Sort(s.str("title") ?: return@mapNotNull null, s["continuation"]["reloadContinuationData"].str("continuation") ?: return@mapNotNull null, s.str("selected") == "true")
            },
            comments = items.mapNotNull { i ->
                val thread = i["commentThreadRenderer"] ?: return@mapNotNull null
                val id = thread["commentViewModel"]["commentViewModel"].str("commentId") ?: return@mapNotNull null
                val c = words[id] ?: return@mapNotNull null
                Comment(
                    id = id,
                    author = c["author"].str("displayName").orEmpty(),
                    photo = c["author"].str("avatarThumbnailUrl"),
                    text = c["properties"]["content"].str("content").orEmpty(),
                    time = c["properties"].str("publishedTime").orEmpty(),
                    likes = c["toolbar"].str("likeCountNotliked").orEmpty().trim(),
                    replyCount = c["toolbar"].str("replyCount").orEmpty().trim(),
                    byCreator = c["author"].str("isCreator") == "true",
                    level = c["properties"].str("replyLevel")?.toIntOrNull() ?: 0,
                    replies = thread["replies"]?.findAll("continuationCommand")?.firstOrNull()?.str("token"),
                )
            },
            next = items.firstNotNullOfOrNull { it["continuationItemRenderer"] }?.findAll("continuationCommand")?.firstOrNull()?.str("token"),
        )
    }

    /** The `MPTR…` browse id of the Related tab in a `next` response. */
    fun relatedId(root: JsonElement): String? =
        root.findAll("browseEndpoint").firstNotNullOfOrNull { e -> e.str("browseId")?.takeIf { it.startsWith("MPTR") } }

    /** A song's credits dialog. */
    fun credits(root: JsonElement): List<CreditGroup> = root.findAll("dismissableDialogContentSectionRenderer").mapNotNull { s ->
        val names = s["subtitle"].runsText().lines().map { it.trim() }.filter { it.isNotEmpty() }
        val role = s["title"].runsText().trim()
        if (role.isEmpty() || names.isEmpty()) null else CreditGroup(role, names)
    }

    /** Album or playlist page. */
    fun collection(root: JsonElement): CollectionPage {
        val (kind, outer) = root.findAllOf(HEADER_KEYS).firstOrNull() ?: (null to null)
        // Your own playlist: the editable header wraps the one that carries the title.
        val header = outer["header"]?.findAllOf(HEADER_KEYS)?.firstOrNull()?.second ?: outer
        // A playlist's tracks are in its own shelf; other song rows on the page are suggestions.
        val shelf = root.findAll("musicPlaylistShelfRenderer").firstOrNull()
        val rows = (shelf ?: root).songRows()
        // A podcast's episodes are in a plain shelf, and it is that shelf's next page that is wanted.
        val episodes = if (shelf == null) root.findAll("musicShelfRenderer").firstOrNull { it.findAll("musicMultiRowListItemRenderer").isNotEmpty() } else null
        // An album's rows leave the artist out when it is the album's own.
        val albumArtists = if (shelf == null) artistRefs(header["straplineTextOne"]["runs"].array()) else emptyList()
        val tracks = if (albumArtists.isEmpty()) rows else rows.map { if (it.artists.isEmpty()) it.copy(artists = albumArtists) else it }
        val playlistId = outer?.findAll("watchPlaylistEndpoint")?.firstOrNull()?.str("playlistId")
            ?: outer?.findAll("watchEndpoint")?.firstNotNullOfOrNull { it.str("playlistId") }
            ?: mostFrequentPlaylistId(root)
        val strap = header["straplineTextOne"].runsText()
        return CollectionPage(
            title = header["title"].runsText(),
            subtitle = strap.ifBlank { header["subtitle"].runsText() },
            secondSubtitle = (if (strap.isNotBlank()) header["subtitle"].runsText() else header["secondSubtitle"].runsText()).ifBlank { null },
            thumbnail = header?.let(::bestThumbnail),
            playlistId = playlistId,
            tracks = tracks,
            next = (shelf ?: episodes)?.let(::nextPage),
            saved = outer?.let(::saved),
            artists = albumArtists,
            description = (outer?.findAll("musicDescriptionShelfRenderer")?.firstOrNull()["description"] ?: header["description"]).runsText().ifBlank { null },
            shelves = shelves(root, listOf("musicCarouselShelfRenderer")),
            own = if (kind == "musicEditablePlaylistDetailHeaderRenderer") {
                OwnPlaylist(outer["editHeader"]["musicPlaylistEditHeaderRenderer"].str("privacy")?.let { p -> Privacy.entries.firstOrNull { it.name == p } })
            } else null,
        )
    }

    /** The answer to `playlist/get_add_to_playlist`. It does not say which of them have the songs already. */
    fun playlistOptions(root: JsonElement): List<PlaylistOption> = root.findAll("playlistAddToOptionRenderer").mapNotNull { o ->
        PlaylistOption(
            playlistId = o.str("playlistId") ?: return@mapNotNull null,
            title = o["title"].runsText().ifBlank { return@mapNotNull null },
            subtitle = o["shortBylineText"].runsText(),
        )
    }.distinctBy { it.playlistId }

    /** Whether an edit went through: YouTube answers a refused one with HTTP 200 as well. */
    fun editTaken(root: JsonElement): Boolean = root.str("status") == "STATUS_SUCCEEDED"

    /** The library toggle of an album or playlist, on its page or in its card's menu: the default icon is the state now. */
    private fun saved(o: JsonObject): Boolean? = o.findAllOf(listOf("toggleButtonRenderer", "toggleMenuServiceItemRenderer")).firstNotNullOfOrNull { (_, t) ->
        when (t["defaultIcon"].str("iconType")) {
            "BOOKMARK_BORDER" -> t.str("isToggled") == "true"
            "BOOKMARK" -> t.str("isToggled") != "true"
            else -> null
        }
    }

    private fun libraryToggle(r: JsonObject): LibraryToggle? = r["menu"]?.findAll("toggleMenuServiceItemRenderer")?.firstNotNullOfOrNull { t ->
        val saved = when (t["defaultIcon"].str("iconType")) {
            "BOOKMARK_BORDER" -> false
            "BOOKMARK" -> true
            else -> return@firstNotNullOfOrNull null
        }
        val now = t["defaultServiceEndpoint"]["feedbackEndpoint"].str("feedbackToken")?.ifBlank { null } ?: return@firstNotNullOfOrNull null
        val then = t["toggledServiceEndpoint"]["feedbackEndpoint"].str("feedbackToken")?.ifBlank { null } ?: return@firstNotNullOfOrNull null
        LibraryToggle(saved, addToken = if (saved) then else now, removeToken = if (saved) now else then)
    }

    /** Every item of a page that is one list or grid ("More", the library), with its next page. */
    fun items(root: JsonElement): Pair<List<MusicItem>, PageToken?> {
        val items = root.findAllOf(listOf("musicTwoRowItemRenderer") + ROW_KEYS)
            .mapNotNull { (kind, r) -> if (kind == "musicTwoRowItemRenderer") twoRowItem(r) else row(kind, r) }
        return items to root.findAllOf(ITEM_LIST_KEYS).firstNotNullOfOrNull { (_, list) -> nextPage(list) }
    }

    /** The answer to a playlist's [PageToken]: more rows and maybe another token. */
    fun trackPage(root: JsonElement): TrackPage {
        val page = root.findAllOf(TRACK_PAGE_KEYS).firstOrNull()?.second ?: return TrackPage(emptyList(), null)
        return TrackPage(page.songRows(), nextPage(page))
    }

    /** A library grid's next page, and the cards of such a page. */
    fun gridNext(root: JsonElement): PageToken? =
        root.findAllOf(listOf("gridRenderer", "gridContinuation")).firstNotNullOfOrNull { (_, grid) -> nextPage(grid) }

    fun cards(root: JsonElement): List<MusicItem> = root.findAll("musicTwoRowItemRenderer").mapNotNull(::twoRowItem)

    /**
     * The next page of exactly this list. Callers pass the list itself, not the page: the token on
     * a playlist page's section list leads to "Related playlists", not to more tracks.
     */
    private fun nextPage(list: JsonObject): PageToken? =
        list.findAll("continuationItemRenderer").firstNotNullOfOrNull { it.findAll("continuationCommand").firstOrNull()?.str("token") }?.let { PageToken(it) }
            ?: list["continuations"].array().firstNotNullOfOrNull { it["nextContinuationData"].str("continuation") }?.let { PageToken(it, legacy = true) }

    private fun JsonElement.songRows(): List<MusicItem.Song> =
        findAllOf(ROW_KEYS).mapNotNull { (kind, r) -> row(kind, r) }.filterIsInstance<MusicItem.Song>()

    private fun row(kind: String, r: JsonObject): MusicItem? = if (kind == "musicMultiRowListItemRenderer") episodeRow(r) else responsiveItem(r)

    /** An episode as podcast pages list it: title, date, length and a description. */
    fun episodeRow(r: JsonObject): MusicItem.Song? {
        val title = r["title"].runsText().ifBlank { return null }
        val videoId = r["onTap"]["watchEndpoint"].str("videoId")
            ?: r["title"]["runs"].array().firstNotNullOfOrNull { it["navigationEndpoint"]["browseEndpoint"].str("browseId") }?.takeIf { it.startsWith("MPED") }?.removePrefix("MPED")
            ?: return null
        val progress = r["playbackProgress"]["musicPlaybackProgressRenderer"]
        return MusicItem.Song(
            videoId, title, emptyList(), null, null, bestThumbnail(r), isVideo = true,
            episode = Episode(
                show = r["secondTitle"]["runs"].array().firstOrNull { it.pageType() == PT_PODCAST }?.let(::showRef),
                date = r["subtitle"].runsText().split("•").map { it.trim() }.lastOrNull { it.isNotEmpty() },
                length = progress["durationText"].runsText().trim(' ', '•').ifBlank { null },
                description = r["description"].runsText().ifBlank { null },
                heard = progress.str("playbackProgressPercentage")?.toDoubleOrNull()?.toInt()?.coerceIn(0, 100) ?: 0,
            ),
        ).withFeedback(itemFeedback(r)) as MusicItem.Song
    }

    private fun showRef(run: JsonElement) = ArtistRef(run.str("text").orEmpty(), run["navigationEndpoint"]["browseEndpoint"].str("browseId"))

    /** JSON behind the `)]}'` line that YouTube puts before some answers. */
    fun guarded(text: String): JsonElement = kotlinx.serialization.json.Json.parseToJsonElement(text.substring(text.indexOf('{').coerceAtLeast(0)))

    /** The accounts and channels of the account switcher. */
    fun accounts(root: JsonElement): List<YtmAccount> = root.findAllOf(listOf("accountItem", "accountItemRenderer")).mapNotNull { (_, a) ->
        val name = a["accountName"].runsText().ifBlank { return@mapNotNull null }
        // Not something to act as: "Add account" and accounts that are signed out.
        if (a.str("isDisabled") == "true") return@mapNotNull null
        YtmAccount(
            name = name,
            handle = (a["channelHandle"].runsText().ifBlank { a["accountByline"].runsText() }).ifBlank { null },
            photo = a["accountPhoto"]["thumbnails"].array().lastOrNull().str("url"),
            pageId = a["serviceEndpoint"]?.findAll("pageIdToken")?.firstOrNull()?.str("pageId"),
            selected = a.str("isSelected") == "true",
        )
    }.distinctBy { it.pageId }

    fun artist(root: JsonElement): ArtistPage {
        val header = root.findAllOf(HEADER_KEYS).firstOrNull()?.second
        val watchPlaylists = header?.findAll("watchPlaylistEndpoint").orEmpty().mapNotNull { it.str("playlistId") }
        fun button(name: String) = header[name]?.findAll("watchEndpoint")?.firstNotNullOfOrNull { it.str("playlistId") }
        val subscribe = header?.findAll("subscribeButtonRenderer")?.firstOrNull()
        return ArtistPage(
            name = header["title"].runsText(),
            thumbnail = header?.let(::bestThumbnail),
            description = header["description"].runsText().ifBlank { null },
            shelves = shelves(root),
            // The header's buttons are watchEndpoints; watchPlaylistEndpoints were an older form.
            radioPlaylistId = button("startRadioButton") ?: watchPlaylists.firstOrNull { it.startsWith("RD") },
            shufflePlaylistId = button("playButton") ?: watchPlaylists.firstOrNull { !it.startsWith("RD") },
            subscription = subscribe.str("channelId")?.let {
                Subscription(it, subscribe.str("subscribed") == "true", subscribe["subscriberCountText"].runsText().ifBlank { null })
            },
            audience = header["monthlyListenerCount"].runsText().ifBlank { null },
        )
    }

    /** The `next` endpoint's watch queue (radio / album / playlist as the player would queue it). */
    fun watchQueue(root: JsonElement): WatchQueue {
        val counterparts = counterparts(root)
        val songs = root.queueItems().mapNotNull { r ->
            val videoId = r.str("videoId") ?: return@mapNotNull null
            val byline = r["longBylineText"]["runs"].array()
            val counterpart = counterparts[videoId]
            MusicItem.Song(
                videoCounterpartId = counterpart?.first,
                segments = counterpart?.second.orEmpty(),
                videoId = videoId,
                title = r["title"].runsText().ifBlank { return@mapNotNull null },
                artists = artistRefs(byline.takeWhile { it.str("text")?.trim() != "•" }.ifEmpty { byline }),
                album = byline.firstOrNull { it.pageType() == PT_ALBUM }?.let {
                    AlbumRef(it.str("text").orEmpty(), it["navigationEndpoint"]["browseEndpoint"].str("browseId"))
                },
                duration = r["lengthText"].runsText().ifBlank { null },
                thumbnail = bestThumbnail(r),
                isVideo = r.findAll("watchEndpointMusicConfig").firstOrNull()?.str("musicVideoType")
                    ?.let { it != "MUSIC_VIDEO_TYPE_ATV" } ?: false,
                episode = if (r.findAll("watchEndpointMusicConfig").firstOrNull()?.str("musicVideoType") == VT_EPISODE) Episode() else null,
            )
        }.distinctBy { it.videoId }
        // By id, in the list without duplicates: an index into the raw items would be off by the duplicates before it.
        val selectedId = root.queueItems().firstOrNull { (it["selected"] as? JsonPrimitive)?.contentOrNull == "true" }?.str("videoId")
        val selected = songs.indexOfFirst { it.videoId == selectedId }
        val continuation = root.findAll("nextRadioContinuationData").firstOrNull()?.str("continuation")
            ?: root.findAll("nextContinuationData").firstOrNull()?.str("continuation")
        return WatchQueue(songs, selected.coerceAtLeast(0), continuation, queueLikes(root), automix(root))
    }

    /**
     * Primary video id → its counterpart's id and segment map, from the signed-in wrapper
     * `playlistPanelVideoWrapperRenderer { primaryRenderer, counterpart: [{ counterpartRenderer, segmentMap }] }`.
     * The segment field names are not verified against a recorded response (docs/api-notes.md);
     * a map that does not parse is left empty.
     */
    private fun counterparts(root: JsonElement): Map<String, Pair<String, List<VideoSegment>>> {
        val out = HashMap<String, Pair<String, List<VideoSegment>>>()
        for (w in root.findAll("playlistPanelVideoWrapperRenderer")) {
            val primary = w["primaryRenderer"]["playlistPanelVideoRenderer"].str("videoId") ?: continue
            val c = (w["counterpart"] as? JsonArray)?.firstOrNull() ?: continue
            val id = c["counterpartRenderer"]["playlistPanelVideoRenderer"].str("videoId") ?: continue
            val raw = c["segmentMap"]["segment"].array()
            val segments = raw.mapNotNull { s ->
                VideoSegment(
                    audioStartMs = s.str("primaryVideoStartTimeMilliseconds")?.toLongOrNull() ?: return@mapNotNull null,
                    videoStartMs = s.str("counterpartVideoStartTimeMilliseconds")?.toLongOrNull() ?: return@mapNotNull null,
                    durationMs = s.str("durationMilliseconds")?.toLongOrNull() ?: return@mapNotNull null,
                )
            }
            // One unreadable segment and the map can't be trusted for the rest either.
            out[primary] = id to segments.takeIf { it.size == raw.size }.orEmpty()
        }
        return out
    }

    /** The item after the last track of an album or playlist queue (seen signed out on 2026-11-21). */
    private fun automix(root: JsonElement): AutomixRef? {
        val endpoint = root.findAll("automixPreviewVideoRenderer").firstOrNull()?.findAll("watchPlaylistEndpoint")?.firstOrNull()
        val playlistId = endpoint.str("playlistId") ?: return null
        return AutomixRef(playlistId, endpoint.str("params"))
    }

    /**
     * Like status per queued track. Signed in, each item's menu has a liked-songs toggle whose
     * default icon is the action on offer: `UNFAVORITE` ("remove from liked songs") means the
     * track is liked. The player overlay gives the full status, dislike included, but only for
     * the current track. Seen on a signed-in response on 2026-11-21; signed out there is neither.
     */
    private fun queueLikes(root: JsonElement): Map<String, LikeStatus> {
        val likes = HashMap<String, LikeStatus>()
        for (r in root.queueItems()) {
            val videoId = r.str("videoId") ?: continue
            val icon = r.findAll("toggleMenuServiceItemRenderer").firstNotNullOfOrNull { t ->
                t["defaultIcon"].str("iconType")?.takeIf { it == "FAVORITE" || it == "UNFAVORITE" }
            } ?: continue
            likes[videoId] = if (icon == "UNFAVORITE") LikeStatus.Like else LikeStatus.Indifferent
        }
        val overlay = root.findAll("playerOverlayRenderer").firstOrNull()?.findAll("likeButtonRenderer")?.firstOrNull()
        val current = overlay?.get("target").str("videoId")
        val status = when (overlay?.str("likeStatus")) {
            "LIKE" -> LikeStatus.Like
            "DISLIKE" -> LikeStatus.Dislike
            "INDIFFERENT" -> LikeStatus.Indifferent
            else -> null
        }
        if (current != null && status != null) likes[current] = status
        return likes
    }

    // ---- item renderers ----

    fun responsiveItem(r: JsonObject): MusicItem? = responsiveItemBare(r)?.withFeedback(itemFeedback(r))

    private fun responsiveItemBare(r: JsonObject): MusicItem? {
        val cols = r["flexColumns"].array().map { it["musicResponsiveListItemFlexColumnRenderer"]["text"] }
        val title = cols.getOrNull(0).runsText().ifBlank { return null }
        val subtitleRuns = cols.drop(1).flatMap { it["runs"].array() }
        val subtitle = subtitleRuns.joinToString("") { it.str("text").orEmpty() }
        val thumb = bestThumbnail(r)
        val browse = r["navigationEndpoint"]["browseEndpoint"]
        val videoId = r["playlistItemData"].str("videoId")
            ?: r["overlay"]?.findAll("watchEndpoint")?.firstOrNull()?.str("videoId")
            ?: cols.firstOrNull()?.findAll("watchEndpoint")?.firstOrNull()?.str("videoId")

        if (browse == null && videoId != null) {
            val watch = r.findAll("watchEndpoint").firstOrNull { it.str("videoId") == videoId }
            val videoType = watch?.findAll("watchEndpointMusicConfig")?.firstOrNull()?.str("musicVideoType")
            val duration = r["fixedColumns"].array().firstOrNull()
                ?.get("musicResponsiveListItemFixedColumnRenderer")["text"].runsText().ifBlank { null }
                ?: subtitleRuns.map { it.str("text").orEmpty().trim() }.lastOrNull { DURATION.matches(it) }
            if (videoType == VT_EPISODE) {
                val show = subtitleRuns.firstOrNull { it.pageType() == PT_PODCAST }?.let(::showRef)
                val date = subtitleRuns.map { it.str("text").orEmpty().trim() }.firstOrNull { it.isNotEmpty() && it != "•" && it !in TYPE_LABELS && it != show?.name }
                return MusicItem.Song(videoId, title, listOfNotNull(show?.copy(browseId = null)), null, duration, thumb, isVideo = true, episode = Episode(show, date))
            }
            return MusicItem.Song(
                videoId = videoId,
                title = title,
                // Only the artist column may be guessed from: an album's row leaves it empty and
                // has "38M plays" in the next one.
                artists = artistRefs(subtitleRuns, guessFrom = cols.getOrNull(1)["runs"].array()),
                album = subtitleRuns.firstOrNull { it.pageType() == PT_ALBUM }?.let {
                    AlbumRef(it.str("text").orEmpty(), it["navigationEndpoint"]["browseEndpoint"].str("browseId"))
                },
                duration = duration,
                thumbnail = thumb,
                isVideo = videoType != null && videoType != "MUSIC_VIDEO_TYPE_ATV",
                liked = r["menu"]?.findAll("likeButtonRenderer")?.firstOrNull().str("likeStatus")?.let { it == "LIKE" },
                library = libraryToggle(r),
                setVideoId = r["playlistItemData"].str("playlistSetVideoId"),
            )
        }
        return browse?.let { browseItem(it, title, cleanSubtitle(subtitle), thumb, r) }
    }

    fun twoRowItem(r: JsonObject): MusicItem? = twoRowItemBare(r)?.withFeedback(itemFeedback(r))

    private fun twoRowItemBare(r: JsonObject): MusicItem? {
        val title = r["title"].runsText().ifBlank { return null }
        val subtitle = r["subtitle"].runsText()
        val thumb = bestThumbnail(r)
        val nav = r["navigationEndpoint"]
        nav["browseEndpoint"]?.let { return browseItem(it, title, subtitle, thumb, r) }
        nav["watchEndpoint"]?.let { w ->
            val videoId = w.str("videoId") ?: return null
            // Was always "video": every Home card that plays said Video, songs included.
            val videoType = w.findAll("watchEndpointMusicConfig").firstOrNull()?.str("musicVideoType")
            return MusicItem.Song(
                videoId, title, artistRefs(r["subtitle"]["runs"].array()), null, null, thumb,
                isVideo = videoType != null && videoType != "MUSIC_VIDEO_TYPE_ATV",
                episode = if (videoType == VT_EPISODE) Episode() else null,
            )
        }
        nav["watchPlaylistEndpoint"].str("playlistId")?.let { pid ->
            return MusicItem.Playlist("VL$pid", title, subtitle, thumb, pid)
        }
        return null
    }

    /**
     * The "Not interested" and "Don't recommend artist" tokens from the item's own menu, told
     * apart by icon (labels are translated). Only `menuServiceItemRenderer` entries: the library
     * toggles (KEEP, BOOKMARK_BORDER) are `toggleMenuServiceItemRenderer`s with feedback
     * endpoints of their own. Null when the menu has neither.
     */
    fun itemFeedback(r: JsonObject): ItemFeedback? {
        var notInterested: String? = null
        var dontRecommend: String? = null
        var history: String? = null
        for (entry in r["menu"]["menuRenderer"]["items"].array()) {
            val o = entry["menuServiceItemRenderer"] ?: continue
            val token = o["serviceEndpoint"]["feedbackEndpoint"].str("feedbackToken")?.ifBlank { null } ?: continue
            when (o["icon"].str("iconType")) {
                "NOT_INTERESTED" -> notInterested = notInterested ?: token
                "REMOVE_CIRCLE" -> dontRecommend = dontRecommend ?: token
                "REMOVE_FROM_HISTORY" -> history = history ?: token
            }
        }
        return if (notInterested == null && dontRecommend == null && history == null) null else ItemFeedback(notInterested, dontRecommend, history)
    }

    /** A `feedback` answer: true only when YouTube says the (first) token was processed. */
    fun feedbackProcessed(root: JsonElement): Boolean =
        root["feedbackResponses"].array().firstOrNull()?.str("isProcessed") == "true"

    private fun cardItem(r: JsonObject): MusicItem? {
        val title = r["title"].runsText().ifBlank { return null }
        val subtitle = r["subtitle"].runsText()
        val thumb = bestThumbnail(r)
        val nav = r["title"]["runs"].array().firstOrNull()?.get("navigationEndpoint") ?: r["onTap"]
        nav["browseEndpoint"]?.let { return browseItem(it, cleanSubtitle(subtitle), thumb, r, title) }
        nav["watchEndpoint"].str("videoId")?.let {
            return MusicItem.Song(it, title, artistRefs(r["subtitle"]["runs"].array()), null, null, thumb, isVideo = false)
        }
        return null
    }

    private fun browseItem(browse: JsonElement, subtitle: String, thumb: String?, ctx: JsonObject, title: String): MusicItem? =
        browseItem(browse, title, subtitle, thumb, ctx)

    private fun browseItem(browse: JsonElement, title: String, subtitle: String, thumb: String?, ctx: JsonObject): MusicItem? {
        val id = browse.str("browseId") ?: return null
        return when (browse.pageTypeOfEndpoint()) {
            PT_ALBUM, PT_AUDIOBOOK -> MusicItem.Album(id, title, subtitle, thumb, ctx.findAll("watchPlaylistEndpoint").firstOrNull()?.str("playlistId"), linkedArtists(ctx), saved = ctx["menu"].asObject()?.let(::saved))
            // "MPLA" + channel is the artist cut down to what is in the library; the plain id is the whole page.
            PT_ARTIST, PT_LIBRARY_ARTIST, PT_USER_CHANNEL -> MusicItem.Artist(id.removePrefix("MPLA"), title, subtitle, thumb)
            PT_PLAYLIST, PT_PODCAST -> MusicItem.Playlist(id, title, subtitle, thumb, id.removePrefix("VL").removePrefix(MusicItem.PODCAST), saved = ctx["menu"].asObject()?.let(::saved))
            else -> if (id.startsWith("VL")) MusicItem.Playlist(id, title, subtitle, thumb, id.removePrefix("VL"), saved = ctx["menu"].asObject()?.let(::saved)) else null
        }
    }

    // ---- helpers ----

    private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

    private fun artistRefs(runs: List<JsonObject>, guessFrom: List<JsonObject> = runs): List<ArtistRef> {
        val linked = runs.filter { it.pageType() == PT_ARTIST || it.pageType() == PT_USER_CHANNEL }
            .map { ArtistRef(it.str("text").orEmpty(), it["navigationEndpoint"]["browseEndpoint"].str("browseId")) }
        if (linked.isNotEmpty()) return linked
        // Unlinked: first run that isn't a type label / separator / duration / count.
        return guessFrom.map { it.str("text").orEmpty().trim() }
            .firstOrNull { it.isNotEmpty() && it != "•" && it !in TYPE_LABELS && !DURATION.matches(it) }
            ?.let { listOf(ArtistRef(it, null)) }.orEmpty()
    }

    /** Artists a card's or row's subtitle links to; none when it links none (no guessing from plain text). */
    private fun linkedArtists(ctx: JsonObject): List<ArtistRef> {
        val runs = ctx["subtitle"]["runs"].array() +
            ctx["flexColumns"].array().drop(1).flatMap { it["musicResponsiveListItemFlexColumnRenderer"]["text"]["runs"].array() }
        return runs.filter { it.pageType() == PT_ARTIST || it.pageType() == PT_USER_CHANNEL }
            .map { ArtistRef(it.str("text").orEmpty(), it["navigationEndpoint"]["browseEndpoint"].str("browseId")) }
    }

    private fun cleanSubtitle(s: String) = s.split(" • ").filterNot { it in TYPE_LABELS }.joinToString(" • ")

    private fun MusicItem.sameAs(other: MusicItem): Boolean = when {
        this is MusicItem.Song && other is MusicItem.Song -> videoId == other.videoId
        this is MusicItem.Album && other is MusicItem.Album -> browseId == other.browseId
        this is MusicItem.Artist && other is MusicItem.Artist -> browseId == other.browseId
        this is MusicItem.Playlist && other is MusicItem.Playlist -> browseId == other.browseId
        else -> false
    }

    private fun mostFrequentPlaylistId(root: JsonElement): String? =
        root.findAll("watchEndpoint").mapNotNull { it.str("playlistId") }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    /** The `MPLY…` browse id of the lyrics tab in a `next` response (it belongs to the requested track). */
    fun lyricsId(root: JsonElement): String? =
        root.findAll("browseEndpoint").firstNotNullOfOrNull { e -> e.str("browseId")?.takeIf { it.startsWith("MPLY") } }

    /**
     * Lyrics from a lyrics `browse` (docs/api-notes.md › Lyrics). As ANDROID_MUSIC: a
     * `timedLyricsModel`, timed when its lines carry cue ranges. As WEB_REMIX: plain text in a
     * `musicDescriptionShelfRenderer`. Null when the track has none.
     */
    fun lyrics(root: JsonElement): Lyrics? {
        // The first model only: the share sheet in the same response repeats the lyrics.
        root.findAll("timedLyricsModel").firstOrNull()?.get("lyricsData")?.let { data ->
            val raw = data["timedLyricsData"].array()
            val lines = raw.map { LyricLine(it["cueRange"].str("startTimeMilliseconds")?.toLongOrNull(), it.str("lyricLine").orEmpty()) }
            if (lines.isNotEmpty()) {
                val synced = data.str("staticLayout") != "true" && lines.all { it.startMs != null } &&
                    lines.zipWithNext().all { (a, b) -> a.startMs!! <= b.startMs!! }
                return Lyrics(
                    lines = if (synced) lines else lines.map { it.copy(startMs = null) },
                    synced = synced,
                    source = data.str("sourceMessage")?.ifBlank { null },
                )
            }
        }
        val shelf = root.findAll("musicDescriptionShelfRenderer").firstOrNull() ?: return null
        val text = shelf["description"].runsText()
        if (text.isBlank()) return null
        return Lyrics(
            lines = text.trim().lines().map { LyricLine(null, it.trimEnd()) },
            synced = false,
            source = shelf["footer"].runsText().ifBlank { null },
        )
    }

    fun bestThumbnail(o: JsonElement): String? {
        val all = o.findArrays("thumbnails").flatMap { arr -> arr.mapNotNull { it as? JsonObject } }
        val best = all.maxByOrNull { (it.str("width")?.toIntOrNull() ?: 0) * (it.str("height")?.toIntOrNull() ?: 0) } ?: return null
        val url = best.str("url") ?: return null
        return if (url.startsWith("//")) "https:$url" else url
    }

    private fun JsonElement.pageType(): String? = this["navigationEndpoint"]["browseEndpoint"].pageTypeOfEndpoint()

    private fun JsonElement?.pageTypeOfEndpoint(): String? =
        this["browseEndpointContextSupportedConfigs"]["browseEndpointContextMusicConfig"].str("pageType")

    private val SHELF_KEYS = listOf("musicCarouselShelfRenderer", "musicShelfRenderer", "musicPlaylistShelfRenderer")
    private val ITEM_LIST_KEYS = listOf("gridRenderer", "gridContinuation", "musicShelfRenderer", "musicShelfContinuation", "appendContinuationItemsAction")
    private val TRACK_PAGE_KEYS = listOf("appendContinuationItemsAction", "musicPlaylistShelfContinuation", "musicShelfContinuation")
    private val ROW_KEYS = listOf("musicResponsiveListItemRenderer", "musicMultiRowListItemRenderer")
    private const val VT_EPISODE = "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"
    private val HEADER_KEYS = listOf(
        "musicResponsiveHeaderRenderer", "musicImmersiveHeaderRenderer", "musicVisualHeaderRenderer",
        "musicDetailHeaderRenderer", "musicEditablePlaylistDetailHeaderRenderer", "musicHeaderRenderer",
    )
    private val DURATION = Regex("^\\d{1,2}(:\\d{2}){1,2}$")
    private val TYPE_LABELS = setOf("Song", "Video", "Album", "Single", "EP", "Artist", "Playlist", "Episode", "Podcast", "Profile")

    private const val PT_ALBUM = "MUSIC_PAGE_TYPE_ALBUM"
    private const val PT_AUDIOBOOK = "MUSIC_PAGE_TYPE_AUDIOBOOK"
    private const val PT_ARTIST = "MUSIC_PAGE_TYPE_ARTIST"
    private const val PT_LIBRARY_ARTIST = "MUSIC_PAGE_TYPE_LIBRARY_ARTIST"
    private const val PT_USER_CHANNEL = "MUSIC_PAGE_TYPE_USER_CHANNEL"
    private const val PT_PLAYLIST = "MUSIC_PAGE_TYPE_PLAYLIST"
    private const val PT_PODCAST = "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"
}

// ---- tiny JSON tree helpers (null-tolerant) ----

internal operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.let { it[key] }

internal fun JsonElement?.array(): List<JsonObject> = (this as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

internal fun JsonElement?.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** Concatenated text of `{runs:[{text}]}` or `{simpleText}`. */
internal fun JsonElement?.runsText(): String {
    this.str("simpleText")?.let { return it }
    return this["runs"].array().joinToString("") { it.str("text").orEmpty() }
}

/** All objects stored under [key] anywhere below this element, depth-first, document order. */
internal fun JsonElement.findAll(key: String): List<JsonObject> {
    val out = ArrayList<JsonObject>()
    fun walk(e: JsonElement) {
        when (e) {
            is JsonObject -> for ((k, v) in e) {
                if (k == key && v is JsonObject) out += v
                walk(v)
            }
            is JsonArray -> e.forEach(::walk)
            else -> Unit
        }
    }
    walk(this)
    return out
}

/** Like [findAll] for several keys, preserving document order, not descending into matches. */
/**
 * The queue's items. Signed in, a song that also has a music video comes wrapped with the other
 * version under `counterpart` (the audio/video switch in the official app); that one is not a
 * separate queue entry, so it is skipped.
 */
internal fun JsonElement.queueItems(): List<JsonObject> {
    val out = ArrayList<JsonObject>()
    fun walk(e: JsonElement) {
        when (e) {
            is JsonObject -> for ((k, v) in e) {
                if (k == "counterpart") continue
                if (k == "playlistPanelVideoRenderer" && v is JsonObject) out += v
                walk(v)
            }
            is JsonArray -> e.forEach(::walk)
            else -> Unit
        }
    }
    walk(this)
    return out
}

internal fun JsonElement.findAllOf(keys: Collection<String>): List<Pair<String, JsonObject>> {
    val out = ArrayList<Pair<String, JsonObject>>()
    fun walk(e: JsonElement) {
        when (e) {
            is JsonObject -> for ((k, v) in e) {
                if (k in keys && v is JsonObject) out += k to v else walk(v)
            }
            is JsonArray -> e.forEach(::walk)
            else -> Unit
        }
    }
    walk(this)
    return out
}

internal fun JsonElement.findArrays(key: String): List<JsonArray> {
    val out = ArrayList<JsonArray>()
    fun walk(e: JsonElement) {
        when (e) {
            is JsonObject -> for ((k, v) in e) {
                if (k == key && v is JsonArray) out += v
                walk(v)
            }
            is JsonArray -> e.forEach(::walk)
            else -> Unit
        }
    }
    walk(this)
    return out
}
