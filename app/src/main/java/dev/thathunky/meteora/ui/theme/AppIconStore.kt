package dev.thathunky.meteora.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.R
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A launcher icon. [entry] is its activity-alias in the manifest; the names are on people's home screens, so they stay. */
enum class AppIcon(val entry: String, @param:ColorRes val ground: Int, @param:DrawableRes val mark: Int) {
    Light("dev.thathunky.meteora.MainActivity", R.color.icon_ground, R.drawable.ic_launcher_foreground),
    Dark("dev.thathunky.meteora.DarkIcon", R.color.icon_ground_dark, R.drawable.ic_launcher_foreground_dark),
}

/** Which launcher entries are on for [chosen]: always exactly one. The one to turn on comes first. */
fun launcherEntries(chosen: AppIcon): List<Pair<AppIcon, Boolean>> =
    AppIcon.entries.map { it to (it == chosen) }.sortedByDescending { it.second }

/** The chosen launcher icon. Android itself remembers it, so there is no second copy to disagree. */
@Singleton
class AppIconStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val packages = context.packageManager

    private val _icon = MutableStateFlow(
        if (packages.getComponentEnabledSetting(name(AppIcon.Dark)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) AppIcon.Dark else AppIcon.Light,
    )
    val icon: StateFlow<AppIcon> = _icon.asStateFlow()

    fun set(chosen: AppIcon) {
        if (chosen == _icon.value) return
        val states = launcherEntries(chosen).map { (icon, on) ->
            name(icon) to if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        // Android closes the screen that was opened through the entry now off; DONT_KILL_APP keeps the music going.
        if (Build.VERSION.SDK_INT >= 33) {
            packages.setComponentEnabledSettings(states.map { (n, s) -> PackageManager.ComponentEnabledSetting(n, s, PackageManager.DONT_KILL_APP) })
        } else {
            states.forEach { (n, s) -> packages.setComponentEnabledSetting(n, s, PackageManager.DONT_KILL_APP) }
        }
        _icon.value = chosen
    }

    private fun name(icon: AppIcon) = ComponentName(context, icon.entry)
}
