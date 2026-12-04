# UI v2 acceptance checklist

Status: implementation committed; build and device validation pending. No screenshots from the actual APK have been verified.

- Build: scripts/test-hp.sh, scripts/test-input.sh, scripts/build-native-client.sh.
- Cold launch shows home before connecting; settings accessible with no saved device and with saved device. Background resume remains native lifecycle behavior.
- Settings: presets, custom dimensions, invalid values, 30/60/120 Hz, HUD switch, cancel without saving, persistence after relaunch.
- Device editor: saved password not displayed, wrong credentials, cancel, successful HPSS/Standard/Compatibility, remember/forget, discovery, multiple devices.
- Connection: progress, cancel, failure, retry, first frame, disconnect, background resume.
- Viewer: touch/trackpad, physical mouse/keyboard, IME, shortcuts, clipboard, fit/fill, zoom, drag lock, refresh, reconnect, toolbar collapse, non-modal panel touch boundaries, portrait/landscape, keyboard avoidance.
- HUD: drag title, collapse/expand, persist normalized position, rotation, stale metrics after 3 seconds, disconnect hides. Received frame estimate is not negotiated Mac Hz; Android panel Hz is not actual presentation FPS. End-to-end latency unavailable.
- Visual: compare actual APK screenshots against index.html, typography, colors, spacing, touch targets, narrow portrait, landscape, large font, Chinese/English. Some advanced dialogs still use Android Views; do not claim full migration.
- Synthetic test mode retains legacy toolbar/editor; it does not validate Compose interactions.
