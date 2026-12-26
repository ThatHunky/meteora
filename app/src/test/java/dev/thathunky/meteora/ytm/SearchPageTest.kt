package dev.thathunky.meteora.ytm

import dev.thathunky.meteora.data.SearchHistory
import dev.thathunky.meteora.ytm.YtmClient.SearchFilter
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchPageTest {
    @Test fun filtersAreKnownByTheirParamsInAnyLanguage() {
        // As two different queries gave them (2026-12-26).
        assertEquals(SearchFilter.Songs, SearchFilter.of("EgWKAQIIAWoSEAUQCRADEAoQBBAOEBAQFRAR"))
        assertEquals(SearchFilter.Songs, SearchFilter.of("EgWKAQIIAWoQEBEQEBAFEAQQAxAJEAoQFQ%3D%3D"))
        assertEquals(SearchFilter.Videos, SearchFilter.of("EgWKAQIQAWoSEAUQCRADEAoQBBAOEBAQFRAR"))
        assertEquals(SearchFilter.Playlists, SearchFilter.of("EgeKAQQoAEABahIQBRAJEAMQChAEEA4QEBAVEBE%3D"))
        assertEquals(SearchFilter.FeaturedPlaylists, SearchFilter.of("EgeKAQQoADgBahIQBRAJEAMQChAEEA4QEBAVEBE%3D"))
        assertEquals(SearchFilter.Profiles, SearchFilter.of("EgWKAQJYAWoSEAUQCRADEAoQBBAOEBAQFRAR"))
        assertNull(SearchFilter.of("something else"))
        SearchFilter.entries.forEach { f -> f.params?.let { assertEquals(f, SearchFilter.of(it)) } }
    }

    @Test fun filtersAndNextPage() {
        val r = YtmParser.search(Json.parseToJsonElement("""{"contents":[
            {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Відео"}]},"navigationEndpoint":{"searchEndpoint":{"query":"q","params":"EgWKAQIQxyz"}}}},
            {"musicShelfRenderer":{"contents":[],"continuations":[{"nextContinuationData":{"continuation":"c1"}}]}}]}"""))
        assertEquals(mapOf(SearchFilter.Videos to "EgWKAQIQxyz"), r.filters)
        assertEquals(PageToken("c1", legacy = true), r.next)
        val more = YtmParser.search(Json.parseToJsonElement("""{"continuationContents":{"musicShelfContinuation":{"contents":[]}}}"""))
        assertNull(more.next)
    }

    @Test fun recentSearches() {
        assertEquals(listOf("b", "a"), SearchHistory.with(listOf("a"), " b "))
        assertEquals(listOf("A", "b"), SearchHistory.with(listOf("b", "a"), "A"))
        assertEquals(listOf("a"), SearchHistory.with(listOf("a"), "  "))
        val many = (1..30).fold(emptyList<String>()) { l, i -> SearchHistory.with(l, "q$i") }
        assertEquals(SearchHistory.MAX, many.size)
        assertEquals("q30", many.first())
    }
}
