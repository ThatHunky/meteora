package dev.thathunky.meteora.ytm

import dev.thathunky.meteora.playback.ResumeStore
import dev.thathunky.meteora.ui.browse.ItemAction
import dev.thathunky.meteora.ui.browse.itemActions
import dev.thathunky.meteora.ui.browse.subtitleText
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastTest {
    private val episode = """{"musicMultiRowListItemRenderer":{"title":{"runs":[{"text":"One"}]},"onTap":{"watchEndpoint":{"videoId":"v1"}},
        "subtitle":{"runs":[{"text":"131K views"},{"text":" • "},{"text":"3d ago"}]},"description":{"runs":[{"text":"About it"}]},
        "playbackProgress":{"musicPlaybackProgressRenderer":{"playbackProgressPercentage":40,"durationText":{"runs":[{"text":" • "},{"text":"1 hr 5 min"}]}}}}}"""

    @Test fun showPage() {
        val p = YtmParser.collection(Json.parseToJsonElement("""{"contents":[{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Show"}]},"straplineTextOne":{"runs":[{"text":"Host"}]}}},
            {"musicShelfRenderer":{"contents":[$episode],"continuations":[{"nextContinuationData":{"continuation":"c"}}]}}]}"""))
        val e = p.tracks.single()
        assertEquals("v1", e.videoId)
        assertEquals(Episode(null, "3d ago", "1 hr 5 min", "About it", 40), e.episode)
        assertEquals("Host", e.artists.single().name)
        assertEquals("Host · 3d ago · 1 hr 5 min · 40 %", e.subtitleText())
        assertEquals(PageToken("c", legacy = true), p.next)
        val more = YtmParser.trackPage(Json.parseToJsonElement("""{"continuationContents":{"musicShelfContinuation":{"contents":[$episode]}}}"""))
        assertEquals(1, more.tracks.size)
        assertNull(more.next)
        val menu = itemActions(e)
        assertTrue(ItemAction.EpisodeDetails in menu)
        assertFalse(ItemAction.Radio in menu || ItemAction.Credits in menu)
    }

    @Test fun searchRowsOfShowsAndEpisodes() {
        fun page(type: String, id: String) = """"navigationEndpoint":{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"$type"}}}}"""
        fun col(runs: String) = """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[$runs]}}}"""
        val show = "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"
        val r = YtmParser.search(Json.parseToJsonElement("""[
            {"musicResponsiveListItemRenderer":{"flexColumns":[${col("""{"text":"Show"}""")},${col("""{"text":"Podcast"},{"text":" • "},{"text":"Host"}""")}],${page(show, "MPSPPLx")}}},
            {"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"v2"},"flexColumns":[
              ${col("""{"text":"Two","navigationEndpoint":{"watchEndpoint":{"videoId":"v2","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}}}}}""")},
              ${col("""{"text":"Episode"},{"text":" • "},{"text":"3d ago"},{"text":" • "},{"text":"Show",${page(show, "MPSPPLx")}}""")}]}}]"""))
        val s = r.items[0] as MusicItem.Playlist
        assertTrue(s.isPodcast)
        assertEquals("PLx", s.playlistId)
        assertEquals("MPSPPLx", s.pageId)
        val e = r.items[1] as MusicItem.Song
        assertEquals("3d ago", e.episode?.date)
        assertEquals(ArtistRef("Show", "MPSPPLx"), e.episode?.show)
        assertTrue(ItemAction.GoToShow in itemActions(e))
        assertEquals("abc", MusicItem.Playlist("VLabc", "", "", null, "abc").pageId)
    }

    @Test fun accounts() {
        val list = YtmParser.accounts(YtmParser.guarded(")]}'\n" + """{"contents":[
            {"accountItem":{"accountName":{"simpleText":"Me"},"isSelected":true,"serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[{"accountStateToken":{}}]}}}},
            {"accountItem":{"accountName":{"simpleText":"Band"},"channelHandle":{"simpleText":"@band"},"isSelected":false,"serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[{"pageIdToken":{"pageId":"42"}}]}}}},
            {"accountItem":{"accountName":{"simpleText":"Off"},"isDisabled":true}}]}"""))
        assertEquals(listOf("Me" to null, "Band" to "42"), list.map { it.name to it.pageId })
        assertTrue(list[0].selected)
        assertEquals("@band", list[1].handle)
    }

    @Test fun uploadsTakeMusicFilesAndGoToYouTubeOnly() {
        assertNull(MusicUploader.check("a.FLAC", 1000))
        assertEquals(MusicUploader.Reason.Format, MusicUploader.check("a.pdf", 1000))
        assertEquals(MusicUploader.Reason.Format, MusicUploader.check("mp3", 1000))
        assertEquals(MusicUploader.Reason.TooBig, MusicUploader.check("a.mp3", MusicUploader.MAX_BYTES + 1))
        assertTrue(MusicUploader.isUploadUrl("https://upload.youtube.com/upload/usermusic/http?upload_id=x"))
        assertFalse(MusicUploader.isUploadUrl("https://upload.youtube.com.evil.example/x"))
        assertFalse(MusicUploader.isUploadUrl("http://upload.youtube.com/x"))
    }

    @Test fun whatIsWorthResuming() {
        assertFalse(ResumeStore.worthKeeping(5_000, 3_600_000))
        assertTrue(ResumeStore.worthKeeping(600_000, 3_600_000))
        assertFalse(ResumeStore.worthKeeping(3_500_000, 3_600_000))
        assertTrue(ResumeStore.worthKeeping(600_000, 0))
    }
}
