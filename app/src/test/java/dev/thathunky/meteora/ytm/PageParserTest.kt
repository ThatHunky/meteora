package dev.thathunky.meteora.ytm

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Small copies of the shapes probed on 2026-12-26 (docs/api-notes.md). */
class PageParserTest {
    private fun page(s: String) = YtmParser.page(Json.parseToJsonElement(s))

    private fun card(id: String) = """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"$id"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"VL$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}}}"""
    private fun tile(name: String, color: String = "") = """{"musicNavigationButtonRenderer":{"buttonText":{"runs":[{"text":"$name"}]},$color"clickCommand":{"browseEndpoint":{"browseId":"FEmusic_moods_and_genres_category","params":"p$name"}}}}"""

    @Test fun shelvesTilesAndTitle() {
        val p = page("""{"header":{"musicHeaderRenderer":{"title":{"runs":[{"text":"Moods & genres"}]}}},"contents":{"sectionListRenderer":{"contents":[
            {"gridRenderer":{"header":{"gridHeaderRenderer":{"title":{"runs":[{"text":"Genres"}]}}},"items":[${tile("Rock", "\"solid\":{\"leftStripeColor\":4294901760},")},${tile("Jazz")}]}},
            {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"New"}]}}},"contents":[${card("PL1")}]}},
            {"musicShelfRenderer":{"contents":[]}}]}}}""")
        assertEquals("Moods & genres", p.title)
        assertEquals(listOf("Genres", "New"), p.shelves.map { it.title })
        assertEquals(listOf("Rock", "Jazz"), p.shelves[0].tiles.map { it.title })
        assertEquals(MoreLink("FEmusic_moods_and_genres_category", "pRock"), p.shelves[0].tiles[0].link)
        assertEquals(4294901760L, p.shelves[0].tiles[0].color)
        assertNull(p.shelves[0].tiles[1].color)
        assertNull(p.next)
    }

    @Test fun chipsAndNextPage() {
        val p = page("""{"contents":{"sectionListRenderer":{"header":{"chipCloudRenderer":{"chips":[
            {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Relax"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"FEmusic_home","params":"x"}}}},
            {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Search one"}]},"navigationEndpoint":{"searchEndpoint":{}}}}]}},
            "contents":[{"musicShelfRenderer":{"contents":[],"continuations":[{"nextContinuationData":{"continuation":"shelf's own"}}]}}],
            "continuations":[{"nextContinuationData":{"continuation":"list"}}]}}}""")
        assertEquals(listOf(PageChip("Relax", MoreLink("FEmusic_home", "x"))), p.chips)
        assertEquals(PageToken("list", legacy = true), p.next)
        val more = page("""{"continuationContents":{"sectionListContinuation":{"contents":[{"musicCarouselShelfRenderer":{"contents":[${card("PL2")}]}}]}}}""")
        assertEquals(1, (p + more).shelves.size)
        assertNull((p + more).next)
    }

    @Test fun credits() {
        val c = YtmParser.credits(Json.parseToJsonElement("""{"onResponseReceivedActions":[{"openPopupAction":{"popup":{"dismissableDialogRenderer":{"sections":[
            {"dismissableDialogContentSectionRenderer":{"title":{"runs":[{"text":"Written by"}]},"subtitle":{"runs":[{"text":"A"},{"text":"\n"},{"text":"B"}]}}},
            {"dismissableDialogContentSectionRenderer":{"title":{"runs":[{"text":"Produced by"}]},"subtitle":{"runs":[]}}}]}}}}]}"""))
        assertEquals(listOf(CreditGroup("Written by", listOf("A", "B"))), c)
    }

    @Test fun historyTokenIsReadAndNeverPrinted() {
        val row = Json.parseToJsonElement("""{"menu":{"menuRenderer":{"items":[{"menuServiceItemRenderer":{"icon":{"iconType":"REMOVE_FROM_HISTORY"},"serviceEndpoint":{"feedbackEndpoint":{"feedbackToken":"secret"}}}}]}}}""")
        val f = YtmParser.itemFeedback(row as kotlinx.serialization.json.JsonObject)!!
        assertEquals("secret", f.removeFromHistory)
        assertNull(f.notInterested)
        assertFalse("secret" in f.toString())
    }

    @Test fun trackingGoesToYouTubeOnly() {
        assertTrue(YtmClient.isTrackingUrl("https://s.youtube.com/api/stats/playback?a=|b"))
        assertFalse(YtmClient.isTrackingUrl("http://s.youtube.com/api/stats/playback"))
        assertFalse(YtmClient.isTrackingUrl("https://s.youtube.com.evil.example/x"))
        assertFalse(YtmClient.isTrackingUrl("https://s.youtube.com@evil.example/x"))
        assertFalse(YtmClient.isTrackingUrl("https://notyoutube.com/x"))
    }
}
