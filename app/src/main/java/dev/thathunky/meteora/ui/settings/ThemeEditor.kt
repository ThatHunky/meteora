package dev.thathunky.meteora.ui.settings

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thathunky.meteora.R
import dev.thathunky.meteora.ui.components.ButtonKind
import dev.thathunky.meteora.ui.components.Choice
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.components.MChip
import dev.thathunky.meteora.ui.components.MIconButton
import dev.thathunky.meteora.ui.components.MProgress
import dev.thathunky.meteora.ui.components.MSurface
import dev.thathunky.meteora.ui.components.SegmentedChoice
import dev.thathunky.meteora.ui.components.screenTitleStyle
import dev.thathunky.meteora.ui.playlist.Question
import dev.thathunky.meteora.ui.theme.AppTheme
import dev.thathunky.meteora.ui.theme.CUSTOM_PREFIX
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ui.theme.LookId
import dev.thathunky.meteora.ui.theme.LookTweaks
import dev.thathunky.meteora.ui.theme.Looks
import dev.thathunky.meteora.ui.theme.MAX_THEME_FILE
import dev.thathunky.meteora.ui.theme.MAX_THEME_NAME
import dev.thathunky.meteora.ui.theme.MeteoraTheme
import dev.thathunky.meteora.ui.theme.PalettePart
import dev.thathunky.meteora.ui.theme.Typeface
import dev.thathunky.meteora.ui.theme.decodeThemes
import dev.thathunky.meteora.ui.theme.effectiveLook
import dev.thathunky.meteora.ui.theme.encodeThemes
import dev.thathunky.meteora.ui.theme.exportTheme
import dev.thathunky.meteora.ui.theme.hardToRead
import dev.thathunky.meteora.ui.theme.importTheme
import dev.thathunky.meteora.ui.theme.isCustom
import dev.thathunky.meteora.ui.theme.paletteOf
import dev.thathunky.meteora.ui.theme.parseHex
import dev.thathunky.meteora.ui.theme.part
import dev.thathunky.meteora.ui.theme.themeById
import dev.thathunky.meteora.ui.theme.titleFontFor
import dev.thathunky.meteora.ui.theme.toHex
import dev.thathunky.meteora.ui.theme.with
import java.io.IOException
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun newId() = CUSTOM_PREFIX + UUID.randomUUID()

/** null when the file cannot be read; more than the limit is cut one past it, so the import refuses it. */
private suspend fun read(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    try {
        context.contentResolver.openInputStream(uri)?.use { s ->
            val buffer = ByteArray(MAX_THEME_FILE + 1)
            var n = 0
            while (n < buffer.size) {
                val r = s.read(buffer, n, buffer.size - n)
                if (r < 0) break
                n += r
            }
            if (n > MAX_THEME_FILE) "" else String(buffer, 0, n, Charsets.UTF_8)
        }
    } catch (_: IOException) { null } catch (_: SecurityException) { null }
}

private suspend fun write(context: Context, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
    try {
        // "wt": over an older, longer file nothing of it may stay behind.
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } != null
    } catch (_: IOException) { false } catch (_: SecurityException) { false }
}

/** New theme and Import; for one of the owner's own themes also Edit, Export and Delete. */
@Composable
internal fun OwnThemeActions(theme: AppTheme, vm: AppearanceViewModel, onEdit: (String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun say(text: Int, vararg about: String) =
        Toast.makeText(context.applicationContext, context.getString(text, *about), Toast.LENGTH_LONG).show()
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val own = (theme as? AppTheme.Fixed)?.takeIf { it.isCustom }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = read(context, uri)
            val t = text?.let { importTheme(it, newId()) }
            when {
                text == null -> say(R.string.theme_file_failed)
                t == null -> say(R.string.theme_import_failed)
                else -> { vm.saveTheme(t); say(R.string.theme_imported, t.name) }
            }
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null && own != null) scope.launch {
            if (write(context, uri, exportTheme(own))) say(R.string.theme_exported, own.name) else say(R.string.theme_file_failed)
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (own != null) MButton(stringResource(R.string.edit_short), { onEdit(own.id) }, kind = ButtonKind.Tonal)
        MButton(stringResource(R.string.theme_new), { onEdit(null) }, kind = ButtonKind.Tonal)
        // Files from a chat or a browser often come without the JSON type.
        MButton(stringResource(R.string.theme_import), { opener.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }, kind = ButtonKind.Outlined)
        if (own != null) {
            val file = own.name.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '-' }.joinToString("")
            MButton(stringResource(R.string.theme_export), { saver.launch("$file.meteora.json") }, kind = ButtonKind.Outlined)
            MButton(stringResource(R.string.action_delete), { deleting = own.id }, kind = ButtonKind.Outlined)
        }
    }
    if (deleting != null && own?.id == deleting) {
        Question(
            title = stringResource(R.string.playlist_delete_title, own!!.name),
            text = stringResource(R.string.theme_delete_text),
            confirm = stringResource(R.string.action_delete),
            onConfirm = { deleting = null; vm.deleteTheme(own.id) },
            onDismiss = { deleting = null },
        )
    }
}

/** The draft as its own file format, so it survives rotation and process death. */
private val DraftSaver = Saver<AppTheme.Fixed, String>(
    save = { encodeThemes(listOf(it.copy(name = it.name.ifBlank { " -" }))) },
    restore = { decodeThemes(it).firstOrNull()?.let { t -> if (t.name == "-") t.copy(name = "") else t } },
)

@Composable
fun ThemeEditorScreen(themeId: String?, onDone: () -> Unit, bottomPadding: Dp, vm: AppearanceViewModel = hiltViewModel()) {
    val custom by vm.custom.collectAsStateWithLifecycle()
    val currentId by vm.themeId.collectAsStateWithLifecycle()
    val override by vm.look.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val defaultName = stringResource(R.string.theme_default_name)
    val start = remember {
        custom.firstOrNull { it.id == themeId } ?: run {
            val from = themeById(currentId, custom)
            val fixed = from as? AppTheme.Fixed
            AppTheme.Fixed(
                id = newId(),
                name = defaultName,
                palette = fixed?.palette ?: paletteOf(scheme),
                look = override ?: from.look,
                tweaks = fixed?.tweaks.takeIf { override == null },
            )
        }
    }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(start) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val dirty = themeId == null || draft != custom.firstOrNull { it.id == themeId }
    // A new theme nobody has changed yet is not worth a question.
    val worthAsking = if (themeId == null) draft.copy(id = start.id) != start else dirty
    val leave = { if (worthAsking) asking = true else onDone() }
    BackHandler(enabled = worthAsking) { leave() }
    if (asking) {
        Question(
            title = stringResource(R.string.playlist_discard_title),
            text = null,
            confirm = stringResource(R.string.playlist_discard),
            onConfirm = { asking = false; onDone() },
            onDismiss = { asking = false },
        )
    }
    val gutter = LocalLook.current.screenPadding
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        // Pinned while there is room; on a short screen (landscape, keyboard open) it scrolls away.
        val pinned = maxHeight >= 560.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = gutter, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                MIconButton(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), leave, text = stringResource(R.string.action_back))
                Text(
                    stringResource(if (themeId == null) R.string.theme_new else R.string.theme_edit),
                    style = screenTitleStyle(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp).weight(1f),
                )
                MButton(
                    stringResource(R.string.playlist_save),
                    { vm.saveTheme(draft.copy(name = draft.name.trim())); onDone() },
                    enabled = dirty && draft.name.isNotBlank(),
                )
            }
            if (pinned) Preview(draft, Modifier.padding(horizontal = gutter).padding(bottom = 8.dp))
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = gutter).padding(bottom = 16.dp + bottomPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!pinned) Preview(draft)
                OutlinedTextField(
                    draft.name,
                    { draft = draft.copy(name = it.take(MAX_THEME_NAME)) },
                    singleLine = true,
                    isError = draft.name.isBlank(),
                    label = { Text(stringResource(R.string.playlist_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Colours(draft) { draft = it }
                StyleParts(draft) { draft = it }
            }
        }
    }
}

/** A small piece of the app in the draft's own theme. */
@Composable
private fun Preview(t: AppTheme.Fixed, modifier: Modifier = Modifier) {
    val edge = MaterialTheme.colorScheme.outlineVariant
    MeteoraTheme(theme = t) {
        val scheme = MaterialTheme.colorScheme
        val look = LocalLook.current
        val shape = MaterialTheme.shapes.medium
        Column(
            modifier
                .fillMaxWidth()
                .border(1.dp, edge, shape)
                .clip(shape)
                .background(scheme.background)
                .then(
                    if (look.gradients > 0f) Modifier.background(Brush.verticalGradient(listOf(scheme.primaryContainer.copy(alpha = look.gradients), Color.Transparent)))
                    else Modifier,
                )
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MSurface(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(scheme.tertiaryContainer), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.MusicNote, null, tint = scheme.onTertiaryContainer)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.theme_preview_title), style = MaterialTheme.typography.titleMedium, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.theme_preview_artist), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    listOf(scheme.primary, scheme.secondary, scheme.tertiary).forEach { Box(Modifier.size(12.dp).clip(CircleShape).background(it)) }
                }
            }
            MProgress(progress = { 0.45f }, amplitude = { 1f })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MButton(stringResource(R.string.action_play), {}, icon = Icons.Outlined.PlayArrow)
                MButton(stringResource(R.string.shuffle), {}, kind = ButtonKind.Tonal)
            }
        }
    }
}

private fun partName(p: PalettePart): Int = when (p) {
    PalettePart.Background -> R.string.theme_background
    PalettePart.Raised -> R.string.theme_raised
    PalettePart.Text -> R.string.theme_text
    PalettePart.Dimmed -> R.string.theme_dimmed
    PalettePart.Accent1 -> R.string.theme_accent1
    PalettePart.Accent2 -> R.string.theme_accent2
    PalettePart.Accent3 -> R.string.theme_accent3
    PalettePart.Red -> R.string.theme_red
}

@Composable
private fun Colours(t: AppTheme.Fixed, change: (AppTheme.Fixed) -> Unit) {
    var open by rememberSaveable { mutableStateOf<PalettePart?>(null) }
    SettingsGroupTitle(stringResource(R.string.theme_colors))
    val bad = t.palette.hardToRead()
    if (bad.isNotEmpty()) {
        val names = bad.map { stringResource(partName(it)) }.joinToString(", ")
        Text(stringResource(R.string.theme_hard_to_read, names), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
    PalettePart.entries.forEach { p ->
        val c = t.palette.part(p)
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { open = if (open == p) null else p },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(c).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                Text(stringResource(partName(p)), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(c.toHex(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open == p) Picker(c) { change(t.copy(palette = t.palette.with(p, it))) }
        }
    }
}

private fun hsv(c: Color): FloatArray = FloatArray(3).also { android.graphics.Color.colorToHSV(c.toArgb(), it) }

/** Hue, saturation and brightness of one colour, and its code. */
@Composable
private fun Picker(color: Color, onColor: (Color) -> Unit) {
    // Kept apart from the colour: a grey has no hue and black no saturation, and the sliders
    // must not jump to zero on the way through them.
    val first = remember { hsv(color) }
    var h by remember { mutableFloatStateOf(first[0]) }
    var s by remember { mutableFloatStateOf(first[1]) }
    var v by remember { mutableFloatStateOf(first[2]) }
    var code by remember { mutableStateOf(color.toHex()) }
    fun slid() {
        val c = Color.hsv(h.coerceIn(0f, 360f), s, v)
        // Through 8-bit steps, so the colour kept is the one the code says.
        code = c.toHex()
        onColor(parseHex(code)!!)
    }
    Column(Modifier.padding(start = 48.dp, bottom = 12.dp)) {
        ColourSlider(R.string.theme_hue, h, 0f..360f, (0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) }) { h = it; slid() }
        ColourSlider(R.string.theme_saturation, s, 0f..1f, listOf(Color.hsv(h.coerceIn(0f, 360f), 0f, v), Color.hsv(h.coerceIn(0f, 360f), 1f, v))) { s = it; slid() }
        ColourSlider(R.string.theme_brightness, v, 0f..1f, listOf(Color.Black, Color.hsv(h.coerceIn(0f, 360f), s, 1f))) { v = it; slid() }
        OutlinedTextField(
            code,
            { typed ->
                code = typed.trim().take(7)
                parseHex(code)?.let { c ->
                    val n = hsv(c)
                    h = n[0]; s = n[1]; v = n[2]
                    onColor(c)
                }
            },
            singleLine = true,
            isError = parseHex(code) == null,
            label = { Text(stringResource(R.string.theme_hex)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ColourSlider(name: Int, value: Float, range: ClosedFloatingPointRange<Float>, track: List<Color>, onChange: (Float) -> Unit) {
    val label = stringResource(name)
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    // The colours show through where the slider's own track would be.
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(Brush.horizontalGradient(track))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        )
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

@Composable
private fun StyleParts(t: AppTheme.Fixed, change: (AppTheme.Fixed) -> Unit) {
    val base = Looks.of(t.look)
    val now = effectiveLook(t, null)
    val tweaks = t.tweaks ?: LookTweaks()
    fun adjust(n: LookTweaks) = change(t.copy(tweaks = n.takeIf { it != LookTweaks() }))
    SettingsGroupTitle(stringResource(R.string.appearance_style))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LookId.entries.forEach { id ->
            MChip(stringResource(lookName(id)), selected = t.look == id, onClick = { change(t.copy(look = id)) }, fontFamily = titleFontFor(Looks.of(id).typeface))
        }
    }
    SettingsGroupTitle(stringResource(R.string.theme_font))
    SegmentedChoice(
        listOf(
            Choice(Typeface.System, stringResource(R.string.theme_font_system)),
            Choice(Typeface.Mono, stringResource(R.string.theme_font_mono)),
            Choice(Typeface.SerifTitles, stringResource(R.string.theme_font_serif)),
        ),
        now.typeface,
        { adjust(tweaks.copy(typeface = it.takeIf { f -> f != base.typeface })) },
    )
    SettingsGroupTitle(stringResource(R.string.theme_details))
    Amount(R.string.theme_corners, now.cornerMedium.value, LookTweaks.MAX_CORNER) { adjust(tweaks.copy(corner = it)) }
    Amount(R.string.theme_outline, now.outline.value, LookTweaks.MAX_OUTLINE) { adjust(tweaks.copy(outline = it)) }
    Amount(R.string.theme_shadow, now.hardShadow.value, LookTweaks.MAX_SHADOW) { adjust(tweaks.copy(shadow = it)) }
    Amount(R.string.theme_gradient, now.gradients * 100, 100) { adjust(tweaks.copy(gradient = it / 100f)) }
    MButton(stringResource(R.string.theme_reset), { adjust(LookTweaks()) }, kind = ButtonKind.Text, enabled = t.tweaks != null)
}

/** One whole number, 0 to [max]. */
@Composable
private fun Amount(name: Int, value: Float, max: Int, onChange: (Int) -> Unit) {
    val label = stringResource(name)
    val shown = value.roundToInt()
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text("$shown", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            value = value,
            onValueChange = { v -> v.roundToInt().let { if (it != shown) onChange(it) } },
            valueRange = 0f..max.toFloat(),
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}
