package dev.thathunky.meteora.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** What one of the owner's themes changes on top of its look; null = as the look has it. */
data class LookTweaks(
    val typeface: Typeface? = null,
    /** dp, of cards; small and large corners follow it. */
    val corner: Int? = null,
    /** dp */
    val outline: Int? = null,
    /** dp */
    val shadow: Int? = null,
    val gradient: Float? = null,
) {
    companion object {
        const val MAX_CORNER = 36
        const val MAX_OUTLINE = 4
        const val MAX_SHADOW = 8
    }
}

/** A corner this round makes buttons full pills. */
private const val PILL_FROM = 16

fun Look.with(t: LookTweaks): Look {
    val line = t.outline?.dp ?: outline
    val drop = t.shadow?.dp ?: hardShadow
    return copy(
        typeface = t.typeface ?: typeface,
        cornerSmall = t.corner?.let { (it / 2).dp } ?: cornerSmall,
        cornerMedium = t.corner?.dp ?: cornerMedium,
        cornerLarge = t.corner?.let { (it * 4 / 3).dp } ?: cornerLarge,
        pills = t.corner?.let { it >= PILL_FROM } ?: pills,
        outline = line,
        hardShadow = drop,
        surface = when {
            t.outline == null && t.shadow == null -> surface
            drop > 0.dp -> SurfaceStyle.HardShadow
            // Terminal is drawn as lines only: without a line its cards still need an edge to exist.
            line > 0.dp -> SurfaceStyle.Outline
            else -> SurfaceStyle.Tonal
        },
        gradients = t.gradient ?: gradients,
    )
}

const val CUSTOM_PREFIX = "custom-"
const val MAX_THEME_NAME = 40
const val MAX_THEME_FILE = 64 * 1024
private const val FORMAT = "meteora-theme"

/** Made by the owner or imported, so it can be edited, exported and deleted. */
val AppTheme.isCustom: Boolean get() = id.startsWith(CUSTOM_PREFIX)

/** A start for a new theme: the colours on the screen now. */
fun paletteOf(s: ColorScheme): Palette = Palette(
    background = s.background,
    raised = listOf(s.surfaceContainerHigh),
    foreground = s.onSurface,
    dimmed = s.onSurfaceVariant,
    accent1 = s.primary,
    accent2 = s.secondary,
    accent3 = s.tertiary,
    red = s.error,
    isDark = isDarkPair(s.background, s.onSurface),
)

fun isDarkPair(background: Color, text: Color): Boolean = relativeLuminance(background) < relativeLuminance(text)

enum class PalettePart { Background, Raised, Text, Dimmed, Accent1, Accent2, Accent3, Red }

fun Palette.part(p: PalettePart): Color = when (p) {
    PalettePart.Background -> background
    PalettePart.Raised -> raised.firstOrNull() ?: mix(background, foreground, 0.10f)
    PalettePart.Text -> foreground
    PalettePart.Dimmed -> dimmed
    PalettePart.Accent1 -> accent1
    PalettePart.Accent2 -> accent2
    PalettePart.Accent3 -> accent3
    PalettePart.Red -> red
}

fun Palette.with(p: PalettePart, c: Color): Palette = when (p) {
    PalettePart.Background -> copy(background = c)
    // The scheme's second tone belonged to the old first one.
    PalettePart.Raised -> copy(raised = listOf(c))
    PalettePart.Text -> copy(foreground = c)
    PalettePart.Dimmed -> copy(dimmed = c)
    PalettePart.Accent1 -> copy(accent1 = c)
    PalettePart.Accent2 -> copy(accent2 = c)
    PalettePart.Accent3 -> copy(accent3 = c)
    PalettePart.Red -> copy(red = c)
}.let { it.copy(isDark = isDarkPair(it.background, it.foreground)) }

/** The parts that are hard to read on the background or, for text, on raised surfaces. */
fun Palette.hardToRead(): List<PalettePart> = buildList {
    val raisedTone = part(PalettePart.Raised)
    if (minOf(contrast(foreground, background), contrast(foreground, raisedTone)) < 4.5) add(PalettePart.Text)
    if (contrast(dimmed, background) < 4.5) add(PalettePart.Dimmed)
    // Icons, the seek bar and buttons: WCAG asks 3 of things that are not text.
    if (contrast(accent1, background) < 3.0) add(PalettePart.Accent1)
}

fun Color.toHex(): String = "#%06X".format(java.util.Locale.ROOT, toArgb() and 0xFFFFFF)

/** `#RRGGBB`, the # optional; anything else is null. Never transparent. */
fun parseHex(s: String?): Color? =
    s?.trim()?.removePrefix("#")?.takeIf { t -> t.length == 6 && t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } }
        ?.let { Color(0xFF000000 or it.toLong(16)) }

private fun AppTheme.Fixed.toJson(withId: Boolean): JsonObject = buildJsonObject {
    put("format", FORMAT)
    put("version", 1)
    if (withId) put("id", id)
    put("name", name)
    put("style", look.name)
    putJsonObject("colors") {
        put("background", palette.background.toHex())
        putJsonArray("raised") { palette.raised.take(2).forEach { add(JsonPrimitive(it.toHex())) } }
        put("text", palette.foreground.toHex())
        put("quietText", palette.dimmed.toHex())
        put("accent1", palette.accent1.toHex())
        put("accent2", palette.accent2.toHex())
        put("accent3", palette.accent3.toHex())
        put("error", palette.red.toHex())
    }
    tweaks?.let { t ->
        putJsonObject("adjust") {
            t.typeface?.let { put("font", it.name) }
            t.corner?.let { put("corners", it) }
            t.outline?.let { put("outline", it) }
            t.shadow?.let { put("shadow", it) }
            t.gradient?.let { put("gradient", it) }
        }
    }
}

private val pretty = Json { prettyPrint = true }

/** The file of Export. It carries no id. */
fun exportTheme(t: AppTheme.Fixed): String = pretty.encodeToString(JsonElement.serializer(), t.toJson(withId = false))

private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.contentOrNull
private fun JsonObject.number(key: String): Float? = (get(key) as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }
private fun JsonObject.dp(key: String, max: Int): Int? = number(key)?.toInt()?.coerceIn(0, max)

private fun readTheme(o: JsonObject, id: String): AppTheme.Fixed? {
    if (o.text("format") != FORMAT) return null
    val colors = o["colors"] as? JsonObject ?: return null
    fun color(key: String) = parseHex(colors.text(key))
    val background = color("background") ?: return null
    val text = color("text") ?: return null
    val accent1 = color("accent1") ?: return null
    val accent2 = color("accent2") ?: accent1
    val raised = (colors["raised"] as? JsonArray).orEmpty().take(2)
        .mapNotNull { e -> parseHex((e as? JsonPrimitive)?.contentOrNull) }
    val adjust = o["adjust"] as? JsonObject
    val name = o.text("name").orEmpty().filterNot { it.isISOControl() }.trim().take(MAX_THEME_NAME).trim()
    if (name.isEmpty()) return null
    return AppTheme.Fixed(
        id = id,
        name = name,
        palette = Palette(
            background = background,
            raised = raised,
            foreground = text,
            dimmed = color("quietText") ?: mix(text, background, 0.3f),
            accent1 = accent1,
            accent2 = accent2,
            accent3 = color("accent3") ?: accent2,
            red = color("error") ?: Color(0xFFFF5D5D),
            isDark = isDarkPair(background, text),
        ),
        look = parseLookOverride(o.text("style")) ?: LookId.Expressive,
        tweaks = adjust?.let { a ->
            LookTweaks(
                typeface = Typeface.entries.firstOrNull { it.name == a.text("font") },
                corner = a.dp("corners", LookTweaks.MAX_CORNER),
                outline = a.dp("outline", LookTweaks.MAX_OUTLINE),
                shadow = a.dp("shadow", LookTweaks.MAX_SHADOW),
                gradient = a.number("gradient")?.coerceIn(0f, 1f),
            )
        }?.takeIf { it != LookTweaks() },
    )
}

/** A file from anywhere: null when it is not a theme. [id] is this phone's, whatever the file says. */
fun importTheme(text: String, id: String): AppTheme.Fixed? {
    if (text.length > MAX_THEME_FILE) return null
    // A deeply nested file overflows the parser's stack, which is an Error and not an Exception.
    val o = try { Json.parseToJsonElement(text.removePrefix("\uFEFF")) } catch (_: Exception) { null } catch (_: StackOverflowError) { null }
    return (o as? JsonObject)?.let { readTheme(it, id) }
}

fun encodeThemes(list: List<AppTheme.Fixed>): String =
    buildJsonArray { list.forEach { add(it.toJson(withId = true)) } }.toString()

/** What cannot be read is left out, so one bad entry does not take the others with it. */
fun decodeThemes(stored: String?): List<AppTheme.Fixed> =
    (runCatching { Json.parseToJsonElement(stored ?: "[]") }.getOrNull() as? JsonArray).orEmpty()
        .mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            o.text("id")?.takeIf { it.startsWith(CUSTOM_PREFIX) }?.let { readTheme(o, it) }
        }
        .distinctBy { it.id }
