package dev.thathunky.meteora.ytm

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentsTest {
    private fun parse(s: String) = Json.parseToJsonElement(s)
    private fun words(id: String, text: String, level: Int = 0) = """{"payload":{"commentEntityPayload":{"properties":{"commentId":"$id","content":{"content":"$text"},"publishedTime":"1 day ago","replyLevel":$level},
        "author":{"displayName":"@$id","avatarThumbnailUrl":"https://yt3.ggpht.com/x","isCreator":true},"toolbar":{"likeCountNotliked":"5","replyCount":"2"}}}}"""
    private fun thread(id: String, replies: String = "") = """{"commentThreadRenderer":{"commentViewModel":{"commentViewModel":{"commentId":"$id"}}$replies}}"""
    private fun more(token: String) = """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"$token"}}}}"""

    @Test fun token() {
        assertEquals("t", YtmParser.commentsToken(parse("""{"tabs":[{"tabRenderer":{"title":"Up next","content":{"musicQueueRenderer":{}}}},{"tabRenderer":{"title":"Lyrics","endpoint":{"browseEndpoint":{"browseId":"MPLYx"}}}},
            {"tabRenderer":{"title":"Comments","content":{"sectionListRenderer":{"continuations":[{"reloadContinuationData":{"continuation":"t"}}]}}}}]}""")))
        assertNull(YtmParser.commentsToken(parse("""{"tabs":[{"tabRenderer":{"title":"Up next"}}]}""")))
    }

    @Test fun firstPage() {
        val replies = ""","replies":{"commentRepliesRenderer":{"subThreads":[${more("r1")}]}}"""
        val p = YtmParser.comments(parse("""{"onResponseReceivedEndpoints":[
            {"reloadContinuationItemsCommand":{"continuationItems":[{"commentsHeaderRenderer":{"countText":{"runs":[{"text":"2"},{"text":" Comments"}]},"sortMenu":{"sortFilterSubMenuRenderer":{"subMenuItems":[
              {"title":"Top","selected":true,"continuation":{"reloadContinuationData":{"continuation":"top"}}},{"title":"Newest","selected":false,"continuation":{"reloadContinuationData":{"continuation":"new"}}}]}}}}]}},
            {"reloadContinuationItemsCommand":{"continuationItems":[${thread("a", replies)},${thread("b")},${thread("gone")},${more("n")}]}}],
            "frameworkUpdates":{"entityBatchUpdate":{"mutations":[${words("b", "second")},${words("a", "first")}]}}}"""))
        assertEquals("2 Comments", p.count)
        assertEquals(listOf("top", "new"), p.sorts.map { it.token })
        assertTrue(p.sorts[0].selected)
        // In the list's order, not the entities'; one whose words are missing is left out.
        assertEquals(listOf("first", "second"), p.comments.map { it.text })
        assertEquals("r1", p.comments[0].replies)
        assertNull(p.comments[1].replies)
        assertEquals("5", p.comments[0].likes)
        // The page's own token, not that of a thread's replies.
        assertEquals("n", p.next)
    }

    @Test fun repliesAndMore() {
        val p = YtmParser.comments(parse("""{"onResponseReceivedEndpoints":[{"appendContinuationItemsAction":{"continuationItems":[${thread("c")},
            {"continuationItemRenderer":{"button":{"buttonRenderer":{"command":{"continuationCommand":{"token":"m"}}}}}}]}}],"frameworkUpdates":{"m":[${words("c", "reply", 1)}]}}"""))
        assertEquals(1, p.comments.single().level)
        assertEquals("m", p.next)
        val both = CommentPage(comments = p.comments) + p
        assertEquals(1, both.comments.size)
    }

    @Test fun pageWithOnlyAMessage() {
        val p = YtmParser.page(parse("""{"contents":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"messageRenderer":{"text":{"runs":[{"text":"Nothing yet"}]}}}]}}]}}}"""))
        assertTrue(p.shelves.isEmpty())
        assertEquals("Nothing yet", p.message)
    }
}
