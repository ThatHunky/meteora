package dev.thathunky.meteora.playback

import dev.thathunky.meteora.data.bestMatch
import dev.thathunky.meteora.data.LaunchRequests
import dev.thathunky.meteora.library.DeviceFiles
import dev.thathunky.meteora.stream.CaptionLine
import dev.thathunky.meteora.stream.Captions
import dev.thathunky.meteora.ytm.MusicItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutsideAppTest {
    @Test fun nodesSurviveTheTripThroughACar() {
        val all = listOf(
            MediaNode.Root, MediaNode.Liked, MediaNode.Folder("home"), MediaNode.Song("abc"), MediaNode.Playlist("PL-1_2"),
            MediaNode.Album("MPREb_x"), MediaNode.Artist("UCx"), MediaNode.Download("abc"),
        )
        all.forEach { assertEquals(it, MediaNode.parse(it.id)) }
        assertNull(MediaNode.parse("song/"))
        assertNull(MediaNode.parse("other/x"))
        assertNull(MediaNode.parse(""))
        assertEquals("playlist/PLx", MediaNode.of(MusicItem.Playlist("VLPLx", "", "", null, "PLx")).id)
    }

    @Test fun shortcuts() {
        assertEquals(LaunchRequests.Place.Downloads, LaunchRequests.placeOf("downloads"))
        assertNull(LaunchRequests.placeOf("settings"))
        assertNull(LaunchRequests.placeOf(null))
    }

    @Test fun deviceIds() {
        assertEquals(42L, DeviceFiles.mediaId("device.42"))
        assertFalse(DeviceFiles.isDevice("dQw4w9WgXcQ"))
        assertFalse(DeviceFiles.isDevice("device.x"))
    }

    @Test fun captions() {
        val url = "https://www.youtube.com/api/timedtext?v=x&lang=en"
        val tracks = Captions.tracks("""{"captions":{"playerCaptionsTracklistRenderer":{"captionTracks":[
            {"baseUrl":"$url","languageCode":"en","kind":"asr","name":{"runs":[{"text":"English (auto-generated)"}]}},
            {"baseUrl":"$url","languageCode":"pt-BR","name":{"simpleText":"Portuguese"}},
            {"baseUrl":"https://elsewhere.example/api/timedtext?v=x","languageCode":"de","name":{"simpleText":"German"}}]}}}""")
        assertEquals(listOf("a.en", "pt-BR"), tracks.map { it.key })
        assertTrue(Captions.tracks("{}").isEmpty())
        assertEquals("a.en", Captions.pick(tracks, "en")?.key)
        assertEquals("pt-BR", Captions.pick(tracks, "pt-PT")?.key)
        assertNull(Captions.pick(tracks, null))
        assertNull(Captions.pick(tracks, "ja"))

        val lines = Captions.lines("""{"events":[{"tStartMs":0,"dDurationMs":100},{"tStartMs":1000,"dDurationMs":3000,"segs":[{"utf8":"one "},{"utf8":"two"}]},
            {"tStartMs":2000,"dDurationMs":1000,"aAppend":1,"segs":[{"utf8":"\n"}]},{"tStartMs":2500,"dDurationMs":2000,"segs":[{"utf8":"three"}]}]}""")
        assertEquals(CaptionLine(1000, 4000, "one two"), lines.first())
        assertNull(Captions.at(lines, 999))
        assertEquals("one two", Captions.at(lines, 1000))
        assertEquals("three", Captions.at(lines, 3000))
        assertNull(Captions.at(lines, 4500))
    }

    @Test fun captionsComeFromYouTubeOnly() {
        assertTrue(Captions.isCaptionUrl("https://www.youtube.com/api/timedtext?v=x"))
        assertFalse(Captions.isCaptionUrl("http://www.youtube.com/api/timedtext"))
        assertFalse(Captions.isCaptionUrl("https://www.youtube.com.evil.example/api/timedtext"))
        assertFalse(Captions.isCaptionUrl("https://www.youtube.com/other"))
    }

    @Test fun `play picks the song that was named`() {
        fun song(title: String) = MusicItem.Song(videoId = title, title = title, artists = emptyList(), album = null, duration = null, thumbnail = null, isVideo = false)
        val artist = MusicItem.Artist("UC1", "Daft Punk", "", null)
        val around = song("Around the World (Radio Edit)")
        val items = listOf(artist, song("End of Line"), song("Around"), around)
        assertEquals(around, bestMatch("daft punk around the world", artist, items))
        // Even when YouTube has another song on top.
        assertEquals(around, bestMatch("Daft Punk, around the world!", items[1], items))
        assertEquals(artist, bestMatch(" daft punk", artist, items))
        assertEquals(items[1], bestMatch("that tron song by daft punk", artist, items))
        assertEquals(items[1], bestMatch("something else", items[1], items))
        assertEquals(artist, bestMatch("someone else", artist, listOf(artist)))
        val ukrainian = song("Обійми")
        assertEquals(ukrainian, bestMatch("Океан Ельзи обійми", artist, listOf(song("Інша"), ukrainian)))
    }
}
