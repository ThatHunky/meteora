# A guide for connecting a PC, in the app

**Why:** pairing with pear-desktop failed over Wi-Fi with "Couldn't reach the PC" though everything in Meteora and the player was right. Windows Firewall let the player in on Public networks only, and the network was Private. The app gave no hint of it.

## What

One page, "How to connect a PC", with short numbered steps:

1. **Turn on the player's server.** pear-desktop: Plugins → API Server [Beta], Enable HTTPS off, Hostname 0.0.0.0. YTMDesktop: Settings → Integrations → Companion server, and "Enable companion authorization" while pairing.
2. **Same network,** or Tailscale on both. Guest Wi-Fi often keeps devices apart.
3. **Let it through Windows Firewall:** the "Allow an app" list, the Private box for the player (not Public: nothing needs it at home). Ports for other firewalls and systems.
4. **Connect** and press Allow on the PC.
5. **Still nothing:** type the address, allow "Local network" for Meteora in Android's settings, restart the player.

Opened from the pairing page, from "Couldn't reach the PC" and from Settings → Paired PC. Back returns there; a pairing under it keeps its state.

## Files

- `ui/pairing/PcGuideScreen.kt` (new), `PairingScreen.kt`, `ui/shell/Routes.kt`, `MeteoraShell.kt`, `SettingsScreens.kt`, `report/Metric` mapping (counts as the pairing screen), strings in English and Ukrainian.

## Checks

The page from all three places and back, on a phone; Ukrainian; the firewall steps against a real Windows PC as far as they can be seen without changing it.
