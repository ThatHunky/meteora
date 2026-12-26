package dev.thathunky.meteora.ui.settings

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thathunky.meteora.ui.theme.LocalAlbumSeed
import dev.thathunky.meteora.ui.theme.LocalArtworkShape
import dev.thathunky.meteora.ui.theme.MeteoraTheme
import dev.thathunky.meteora.ui.theme.isDark
import dev.thathunky.meteora.ui.theme.themeById

/** The theme, mode and look chosen in the settings, for any of the app's activities. */
@Composable
fun ComponentActivity.AppLook(seed: Color?, content: @Composable () -> Unit) {
    val appearance: AppearanceViewModel = hiltViewModel()
    val themeId by appearance.themeId.collectAsStateWithLifecycle()
    val mode by appearance.mode.collectAsStateWithLifecycle()
    val pureBlack by appearance.pureBlack.collectAsStateWithLifecycle()
    val artworkShape by appearance.artworkShape.collectAsStateWithLifecycle()
    val lookOverride by appearance.look.collectAsStateWithLifecycle()
    val custom by appearance.custom.collectAsStateWithLifecycle()
    val theme = themeById(themeId, custom)
    val dark = isDark(theme, mode, isSystemInDarkTheme())
    // Bar icons follow the app's theme: a dark theme on a light phone needs light icons.
    LaunchedEffect(dark) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
    CompositionLocalProvider(LocalArtworkShape provides artworkShape, LocalAlbumSeed provides seed) {
        MeteoraTheme(theme = theme, mode = mode, pureBlack = pureBlack, albumSeed = seed, lookOverride = lookOverride, content = content)
    }
}
