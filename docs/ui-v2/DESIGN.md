# MacLink UI v2

Reference: index.html. Compose is the presentation layer; existing Java activity owns connection, input, credentials and TextureView. No WebView in the APK.

## Tokens
Dark background #101216; card #20242C; primary #3679E8; foreground #EDF1F7; muted #9CA8BA; success #8DE6AE; danger #FF8585. Card radius 22dp, controls 12dp, toolbar 22dp. Spacing 4/8/12/16/24/32dp. Minimum interactive target 48dp. System font, 25sp title, 20sp section, 15sp body, 12sp HUD monospace. Scrollable content, max width 900dp, compact margins 18dp. Dark theme first; accessibility contrast and font scaling require device verification.

## Navigation and state
Home -> device editor or display settings; back returns home. Connection progress must allow cancellation; failure exposes retry and edit. Settings use draft state, explicit save, validation and cancel without mutation. Refresh request 30/60/120 Hz, FFmpeg only. HUD shows distinct received frame estimate, surface posts, Android panel Hz and requested Hz; unavailable metrics use dash. No fabricated latency.

## Integration
ComposeView hosted in existing Activity requires lifecycle, saved state and view model owners. Keep native TextureView and remote input unchanged. UI callbacks call existing activity methods; no credentials in Compose saved state. Migrate home first, then settings, then viewer controls. Verify actual screenshots in portrait and landscape against prototype; test back, keyboard, focus, touch passthrough, cancellation and reconnect. Prototype is not a working remote client.
