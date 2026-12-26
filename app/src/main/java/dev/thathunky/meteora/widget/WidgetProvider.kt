package dev.thathunky.meteora.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import androidx.media3.common.util.UnstableApi
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One kind of widget. [draw] is asked for when one is placed, and after a reboot or an update of the app. */
@UnstableApi
abstract class WidgetProvider(private val draw: suspend Widgets.() -> Unit) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, WidgetPress.Deps::class.java)
        val pending = goAsync()
        deps.scope().launch {
            try {
                withTimeoutOrNull(9_000) { deps.widgets().draw() }
            } finally {
                pending.finish()
            }
        }
    }
}
