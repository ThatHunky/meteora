package dev.thathunky.meteora.playback

import androidx.media3.common.util.UnstableApi
import dev.thathunky.meteora.widget.WidgetProvider
import dev.thathunky.meteora.widget.Widgets

/** What plays, on the phone or the PC, and its buttons. Do not move or rename: placed widgets point at this class. */
@UnstableApi
class PlayerWidget : WidgetProvider(Widgets::placedPlayer)
