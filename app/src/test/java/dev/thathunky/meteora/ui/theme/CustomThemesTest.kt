package dev.thathunky.meteora.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomThemesTest {
    private val mine = AppTheme.Fixed(
        "custom-1", "Mine", NordPalette, LookId.Flat,
        tweaks = LookTweaks(Typeface.Mono, corner = 18, outline = 1, shadow = 0, gradient = 0.5f),
    )

    private fun file(colors: String = """"background":"#101010","text":"#EEEEEE","accent1":"#80A0FF"""", rest: String = "") =
        """{"format":"meteora-theme","version":1,"name":"T","colors":{$colors}$rest}"""

    @Test fun `every built-in theme survives export and import`() {
        for (t in FixedThemes) assertEquals(t.copy(id = "custom-x", author = null), importTheme(exportTheme(t), "custom-x"))
        assertEquals(mine.copy(id = "custom-x"), importTheme(exportTheme(mine), "custom-x"))
    }

    @Test fun `the stored list keeps ids, and one bad entry costs only itself`() {
        val two = listOf(mine, mine.copy(id = "custom-2", name = "Друга", tweaks = null))
        assertEquals(two, decodeThemes(encodeThemes(two)))
        val broken = encodeThemes(two).replaceFirst("#", "?")
        assertEquals(listOf("custom-2"), decodeThemes(broken).map { it.id })
        for (bad in listOf(null, "", "{", "7", "[7,null]")) assertEquals(emptyList<AppTheme.Fixed>(), decodeThemes(bad))
        // An id of a built-in theme is not taken from storage.
        assertEquals(emptyList<AppTheme.Fixed>(), decodeThemes(encodeThemes(listOf(mine.copy(id = "nord")))))
    }

    @Test fun `files that are not themes are refused`() {
        val bad = listOf(
            "", "hello", "[]", "{}", "null", file().replace("meteora-theme", "other"),
            file(colors = """"background":"#101010","text":"#EEEEEE""""),
            file(colors = """"background":"#80101010","text":"#EEEEEE","accent1":"#80A0FF""""),
            file(colors = """"background":"red","text":"#EEEEEE","accent1":"#80A0FF""""),
            file().replace("\"T\"", "\"  \""),
            file() + " ".repeat(MAX_THEME_FILE),
            "[".repeat(60_000),
        )
        for (b in bad) assertNull(b.take(80), importTheme(b, "custom-x"))
    }

    @Test fun `the id never comes from a file`() =
        assertEquals("custom-x", importTheme(file(rest = ""","id":"nord""""), "custom-x")!!.id)

    @Test fun `missing colours are filled in and light or dark is worked out`() {
        val t = importTheme(file(), "custom-x")!!
        assertEquals(t.palette.accent1, t.palette.accent3)
        assertTrue(t.palette.isDark)
        assertEquals(LookId.Expressive, t.look)
        assertNull(t.tweaks)
        val light = importTheme(file(colors = """"background":"FFFFFF","text":"#222222","accent1":"#0000FF""""), "custom-x")!!
        assertEquals(false, light.palette.isDark)
    }

    @Test fun `numbers are clamped and nonsense is ignored`() {
        val t = importTheme(file(rest = ""","style":"Brutalist","adjust":{"font":"Comic","corners":900,"outline":-5,"shadow":"x","gradient":1e40}"""), "custom-x")!!
        assertEquals(LookTweaks(corner = LookTweaks.MAX_CORNER, outline = 0), t.tweaks)
        assertEquals(MAX_THEME_NAME, importTheme(file().replace("\"T\"", "\"${"n".repeat(500)}\""), "custom-x")!!.name.length)
    }

    @Test fun `a chosen theme that is gone falls back`() {
        assertEquals("custom-1", parseThemeId("custom-1", listOf(mine)))
        assertEquals("album", parseThemeId("custom-1", emptyList()))
    }

    @Test fun `adjustments lie over the look, and a Style choice covers them`() {
        val l = effectiveLook(mine, null)
        assertEquals(LookId.Flat, l.id)
        assertEquals(18.dp, l.cornerMedium)
        assertEquals(Typeface.Mono, l.typeface)
        assertEquals(SurfaceStyle.Outline, l.surface)
        assertTrue(l.pills)
        assertEquals(Looks.Soft, effectiveLook(mine, LookId.Soft))
        assertEquals(SurfaceStyle.HardShadow, Looks.Soft.with(LookTweaks(shadow = 3)).surface)
        assertEquals(SurfaceStyle.Tonal, Looks.Retro.with(LookTweaks(outline = 0, shadow = 0)).surface)
        for (look in Looks.all) assertEquals(look, look.with(LookTweaks()))
    }

    @Test fun `hard to read colours are named`() {
        assertEquals(emptyList<PalettePart>(), MoonflyPalette.hardToRead())
        val p = MoonflyPalette.with(PalettePart.Text, Color(0xFF333333))
        assertTrue(PalettePart.Text in p.hardToRead())
        assertTrue(PalettePart.Accent1 in MoonflyPalette.with(PalettePart.Accent1, Color(0xFF101010)).hardToRead())
    }

    @Test fun `hex codes`() {
        assertEquals("#80A0FF", Color(0xFF80A0FF).toHex())
        assertEquals(Color(0xFF80A0FF), parseHex("80a0ff"))
        for (bad in listOf(null, "", "#FFF", "#GGGGGG", "#+12345", "#80A0FF00")) assertNull(parseHex(bad))
        assertNotNull(parseHex(" #000000 "))
    }
}
