# iVNC

Native Android client for macOS built-in Screen Sharing, using LibVNCClient with
Apple-specific authentication, encrypted control messages and clipboard support.

The viewer includes full-screen touch and trackpad control, pinch zoom, pointer-follow
panning, drag selection, an advanced keyboard, encrypted saved login and
reconnection when returning from another app. Choose enhanced Apple Standard mode
or the native High Performance preview, which uses encrypted UDP media and HEVC
decoding on a virtual display. High Performance audio uses Android AAC decoding
and AudioTrack. The performance panel shows interval samples for the decode queue,
FFmpeg calls, CPU conversion/copies, and Surface operations. Experimental GPU
upload and composition are timed on the CPU side, with EGL swap shown separately.
Supported GPUs also report asynchronous stripe-batch execution timing.
Stage percentiles use 0.25 ms buckets through 32 ms, with the interval maximum as
the upper bound for overflow samples.

The HPSS display request carries pixel size, logical size and a refresh target.
The media Answer currently supplies geometry and stripe count. The panel reports
HPSS-confirmed refresh as unknown, alongside Android display refresh, estimated
received and decoded FPS, desktop compositions, and successful Surface posts.
Unique TextureView buffer timestamps provide a presentation estimate. Android
FrameMetrics describes the app window and Choreographer describes display ticks,
so physical video presentation FPS stays unknown.

The performance panel records Android thermal pressure changes and recent media
samples, including submission FPS, decode time, and video queue age. Battery
temperature is shown separately. CPU and GPU temperatures are unavailable.
Use **Export JSON** in the performance panel to save a report through the Android
file picker. The report contains device and aggregate media diagnostics, recent
thermal and pacing samples, and no hostnames, usernames, passwords, or keys.
AudioTrack underruns, stalls and rebuild counts accumulate across playback
instances during a connection. AAC and AudioTrack ownership stays serialized
until the previous instance releases its platform resources. Experimental CPU
triple buffering can be enabled in **Media buffers** for the next connection.
The default uses two desktop buffers. **Media buffers** also selects Auto or a
1–4 thread request for the next connection. FFmpeg uses Slice threading when
available and keeps frame threading disabled. The panel and JSON report expose
the configured count, active mode, and FFmpeg NEON detection. Actual Slice and
NEON performance depends on the decoded content and needs device measurements.
CPU conversion reuses scaler setup until pixel format, stripe height, matrix or
range changes.

To try OpenGL ES, build with `MACLINK_EXPERIMENTAL_GPU=1`, select **Experimental
OpenGL ES renderer** in **Media buffers**, and reconnect. It uses retained YUV420
stripes and a persistent original-resolution desktop texture. CPU conversion
runs for screenshots and fallback. Unsupported input and GPU failures select
CPU for that media session. Startup, color matching, swap behavior and sustained
frame rate need real-device checks. PBO upload is deferred pending measurements
of direct upload cost and driver stalls.

**Media buffers** includes Retina clarity, Stable 60, High performance 120,
Automatic, and Manual modes. New sessions in Stable 60 or High performance 120
request the corresponding remote refresh rate. The selected pixel and logical
sizes stay fixed. During a session, queue age, decode load, audio pressure and
Android thermal status can lower the local submission rate with hysteresis.
Auto thread changes take effect at the next decoder creation, including media
recovery. The app does not interrupt a healthy stream to retune the decoder.
Queued HPSS input wakes the control worker, and pointer motion can be coalesced
while key and button transitions retain their order. If an unresponsive session
exhausts the transition queue, it reconnects.

## Motivation

I wanted to control my Mac from my Android phone with reliable clipboard sharing,
responsive performance, Apple's High Performance mode, and everyday conveniences
such as zoom, direct touch and trackpad control. I couldn't find an app that
combined those features in a way that worked for me, so I started building iVNC.

The goal is a comfortable remote desktop that works with macOS built-in Screen
Sharing. Clipboard, zoom and input controls are available today, alongside a native High
Performance preview undergoing real-device and Mac validation.

## Build

On Apple silicon macOS:

```sh
git submodule update --init --recursive
./scripts/bootstrap.sh
./scripts/bootstrap-native.sh
./scripts/build.sh
```

SDK, JDK, NDK and caches remain in ignored `.dev/`. The debug APK is
`android/native-app/build/outputs/apk/debug/native-app-debug.apk`.

```sh
./scripts/device.sh install -r android/native-app/build/outputs/apk/debug/native-app-debug.apk
./scripts/test-native-log.sh
```

See [native architecture](docs/NATIVE-CLIENT.md), [saved connections](docs/SAVED-CONNECTIONS.md)
and the [performance handoff](docs/MACLINK-PERFORMANCE-HANDOFF-ZH.md). Installable APKs are available on the
[GitHub releases page](https://github.com/nrylov/iVNC/releases).

For a signed release build, run `./scripts/build-release.sh`. It uses the existing
project-local signing key so it can update development installs; keep that private
key safe for future updates. Release builds exclude instrumentation and test assets. After committing the release
source, `python3 scripts/package-release.py` packages the APK, complete native
dependency sources and checksums under `.dev/releases/`.

## Licensing and provenance

The native application is GPL-3.0-or-later; LibVNCClient notices are retained and
packaged with the APK. The root MPL-2.0 license belongs to the historical project
sources. See [component provenance and archived implementation](docs/PROVENANCE.md).
