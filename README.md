# Visual Sounds

Fortnite-style **visual sound effects** for Android. While gaming, directional arcs are drawn
on a ring around your screen center showing who is coming from your left, your right, and how
loud (close) they are — like Fortnite's "Visual Sound Effects" accessibility setting, but as a
system overlay that works over **any** game.

Built for speed: **no AI, no ML, no sorting, no buffering**. Raw stereo samples are processed in
5.3 ms blocks with 6 biquad filters and simple energy math. End-to-end latency (game audio frame
→ pixel on screen) is roughly **15–30 ms** — faster than a single animation frame.

## Requirements

- Android 10+ (API 29) — uses the `AudioPlaybackCapture` API
- The game must output stereo audio (all mobile games do)

## How it works

1. You grant the "display over other apps" permission and a one-tap media projection consent.
2. The app captures the **game's audio output digitally** (not the microphone), so there is no
   room noise, no echo, and full stereo channel separation is preserved.
3. A fixed 256-sample DSP loop (~5.3 ms at 48 kHz) splits the mix into three bands:
   - **low** (below 500 Hz) — gunfire, explosions, vehicles
   - **mid** (500–3000 Hz) — footsteps, movement
   - **high** (above 3000 Hz) — reloads, gadgets, glass
4. **Self-filtering:** your own character's sounds are mixed dead-center in every game
   (equal energy in left and right channels). Any band whose energy is balanced within
   ±25° of center is discarded — that's you. Everything panned off-center is someone else.
5. **Onset detection** (fast peak vs. slow average) means only *new* sounds pop a cue —
   continuous ambience, rain, and your own engine noise never spam the ring.
6. The overlay draws arcs on a ring at display refresh rate via `Choreographer`.

### Color legend (Fortnite-style)

| Color | Meaning |
|-------|---------|
| Yellow | Footsteps / movement |
| Red | Gunfire / explosions |
| Blue | Gadgets / high-detail sounds |

Brighter, thicker and closer to the edge of the ring = louder = closer.

## Latency budget

| Stage | Cost |
|-------|------|
| Capture buffer | ~10 ms |
| DSP block | 5.3 ms |
| Next display vsync | 0–8 ms |
| **Total** | **~15–30 ms** |

For comparison, ML-based "sound visualizer" apps run 44/48 kHz STFT through a neural net and
typically land at 100–300 ms — useless for footsteps.

## Setup

1. Open the project in Android Studio (let it sync and install the NDK-free build).
2. Build and install the `debug` APK on your phone.
3. Tap **1. Allow display over other apps** → enable it for Visual Sounds.
4. Tap **2. Start capture** → accept the screen-capture dialog (audio only).
5. Switch to your game. Cues appear on the ring around screen center.

To build from the command line: `./gradlew :app:assembleDebug` →
`app/build/outputs/apk/debug/app-debug.apk`.

## Tuning

All knobs are constants at the top of
[`app/src/main/java/com/visualsounds/app/DspEngine.kt`](app/src/main/java/com/visualsounds/app/DspEngine.kt):

| Constant | Default | Meaning |
|----------|---------|---------|
| `ONSET_RATIO` | 1.7 | How much louder than its recent average a sound must be to pop a cue. Lower = more sensitive. |
| `SUSTAIN_RATIO` | 3.0 | Very loud continuous sounds (vehicles) also get a cue above this multiple. |
| `RMS_FLOOR` | 0.0016 | Quiet sounds below this level are ignored (kills distant noise clutter). |
| `CENTER_GATE` | 0.14 | Sounds balanced within ±25° are treated as you and dropped. Raise to filter more aggressively. |
| `CUE_LIFE_FRAMES` | 66 | How long a cue stays on the ring (~350 ms). |
| `MERGE_DEGREES` | 28 | Cues within this angular distance of the same band merge into one arc. |

## Honest limitations

- **Front vs. back:** stereo game audio physically cannot distinguish "in front" from "behind"
  — a rear-left enemy is panned exactly like a front-left one. The ring shows left/right
  placement and loudness; a heavily low-passed sound is *usually* occluded/behind, which you
  can experiment with via `REAR_GUESS` (off by default because it can mislabel occluded
  front sounds). Treat left/right cues as "someone is on that side" and react accordingly —
  which is exactly what you need when you have no headphones.
- **Center enemies:** an enemy dead-ahead or dead-behind is panned center like your own
  sounds and is filtered out. Angular enemies are the ones that get cues.
- **Games that opt out of capture:** Android lets apps forbid audio capture (rare; mostly
  DRM-protected streamers' apps). If a game does, the ring stays silent.

## Privacy

Nothing is recorded, stored, or sent anywhere. Audio exists only in memory for a few
milliseconds and is discarded. The media projection consent dialog is required by Android and
the app captures audio only — the `AudioPlaybackCapture` configuration requests no video.
