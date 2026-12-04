# Lyriq

A small (~1.3 MB, mostly fonts) Android app with one job: show synced lyrics for whatever is playing on
your phone, on a pure-black AMOLED screen, with kinetic typography. Built to sit on a
bedside table in landscape while music plays through a Bluetooth speaker.

<p align="center">
  <img src="docs/motion.gif" width="640" alt="Kinetic lyrics in motion">
</p>

<p align="center">
  <img src="docs/reel.png" width="560" alt="A vertical-hero scene">
  &nbsp;
  <img src="docs/settings.png" width="220" alt="Settings with live preview">
  &nbsp;
  <img src="docs/widget.png" width="220" alt="Home-screen widget sizes">
</p>

## What it does
- **Works with any player**: Spotify, YouTube Music, JioSaavn, Apple Music… It reads the
  phone's media session, so there's no per-app setup.
- **Word-by-word sync** when a source has it, with smooth interpolation for line-synced lyrics.
- **Three lyrics sources queried in parallel**: word-synced results show immediately and the
  best result wins. Results are cached on the device.
- **Kinetic "reel" style** (default): every phrase becomes a scene with its own motion.
  Words slam in, flash one at a time, slide along a tilted line, stand vertical, fall
  and land, spin in from afar, get typed out behind a cursor, flip into place like a
  station split-flap board, or spiral in on an orbit. Words appear only as they're sung (0.5 s early, so the
  animation lands on the beat). Held notes fill up and glow.
- **Classic style**: a smooth scrolling list with a karaoke wipe. Double-tap to switch styles.
- **Home-screen widget**: the line being sung, lit up word by word, with the next line
  below. It resizes from 4×1 (just the line) to large (previous, current and next lines),
  and shows a thin clock when nothing is playing. It only updates while the screen is on
  and music is playing. Background opacity, word highlighting and the title line are adjustable.
- **Self-updating**: when you open the app it checks GitHub Releases (at most every 30 minutes). If
  there's a newer version, it offers to download it and hands it to Android's installer. Android
  only accepts an update signed with the same key, so a tampered download can't replace the app.
- **Playback controls**: swipe left/right to skip songs, or tap for previous / play-pause / next.
  It controls whichever app is playing.
- **Sync per speaker**: every Bluetooth speaker or pair of headphones remembers its own sync
  offset, and Lyriq switches automatically when you connect one.
- **Hinglish**: show Hindi (Devanagari) lyrics in Roman letters, the way people type them
  (दिल → dil, ज़िंदगी → zindagi). It runs offline on the phone and keeps word timing.
- **Album glow**: a dim, slowly drifting wash of the cover's colour behind the words
  (set it to 0 for pure black).
- **Share a lyric**: turns the line on screen into a 4:5 image card in your font, ready for
  Instagram or WhatsApp.
- **Listening history**: songs you've played, searchable. Tap one to read its lyrics offline.
  Tap any line there to share it.
- **Screen saver**: set Lyriq as Android's screen saver and it takes over while charging.
- **On your TV**: connect an HDMI or wireless (Miracast) display and the lyrics mirror onto it.
  Lyriq also installs on Android TV / Google TV and works with the remote (◀ ▶ skip, OK plays or
  pauses, ▲ ▼ adjust sync).
- **Idle clock**: a big, thin clock that drifts slowly to protect the panel.
- Hindi/Devanagari and other scripts render as the source provides them (or as Hinglish).

## Install
1. Download the APK from [Releases](../../releases) (or build it, see below) and open it on the phone.
2. Open Lyriq and tap the screen to grant **Notification access**. This is how Android lets
   an app see what's playing and the playback position.
   - Android 13+: if the toggle is greyed out, go to **Settings → Apps → Lyriq → ⋮ → Allow
     restricted settings**, then try again.
3. Play music.

## Using it
| Gesture | Does |
|---|---|
| Tap | Shows controls: ⏮ ⏯ ⏭, sync `−`/`+` (0.25 s steps) for this speaker, and icons for share, history, settings and search again |
| Tap the clock | Shows history and settings icons (works with nothing playing) |
| Swipe left / right | Next / previous song |
| Double-tap | Switches kinetic ↔ classic style |
| Long-press | Opens settings |
| Drag | Scrolls lyrics in classic style (snaps back) |

### Settings
A live preview loops a demo song through the real renderer, so changes show instantly.
- **Motion**: bounce (calm by default), speed, motion amount, exit time, breathing, camera push-in
- **Scenes**: turn each of Slam, Tilt, Flash, Cascade, Vertical, Spin zoom, Typewriter,
  Split-flap and Orbit on or off
- **Fonts**: 12 lyrics typefaces (Inter Tight, Bricolage, Syne, Unbounded, Oswald, Space
  Grotesk, Outfit, Fraunces, Playfair, Playfair Italic, Caveat, and Baloo 2 with Devanagari),
  an optional second font for the big word, and letter spacing
- **Text**: size, weight, album-colour tint, album glow, Hinglish, fade for sung words,
  brightness, glow, letter wave, caps for small words, next-line preview, title intro
- **Timing**: animation lead, sync offset for the current speaker, separate offsets per speaker
- **Screen**: orientation lock, keep screen on, 12/24-hour clock, date, swipe to skip, TV mirroring
- **Screen saver**: shortcut to set Lyriq as the screen saver
- **History**: keep a listening history on or off, open it
- **Widget**: word highlighting, title line, background opacity, add-to-home-screen button
- **Sources**: toggle each source, clear saved lyrics, reset to defaults
- **Updates**: a check-for-updates button at the top of settings (it turns into "Update to x.y" when one is out), plus automatic checks on or off

## Lyrics sources
| Source | Sync |
|---|---|
| Musixmatch | word (richsync) / line |
| LRCLIB | word (lyricsfile) / line / plain |
| NetEase | word (YRC) / line |

## Build
Requires JDK 17 and the Android SDK (platform 35).

```sh
./gradlew assembleRelease
# → app/build/outputs/apk/release/app-release.apk
```

**Signing.** Put a `keystore.properties` next to `settings.gradle.kts`:
```properties
storeFile=lyriq.keystore
storePassword=…
keyAlias=…
keyPassword=…
```
Both files are git-ignored. Without them, release builds are signed with the debug key.
Keep your keystore safe: Android only installs an update over an existing install if
it's signed with the same key.

**CI and releases.** `.github/workflows/build.yml` builds the APK on every push. When a
push to `main` bumps `versionName` in `app/build.gradle.kts`, the workflow creates the
`vX.Y` tag and a GitHub Release with the signed APK attached, so there's no manual tagging.
Releases are published only when these repo secrets are set (so the APK installs over
existing ones): `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

**Tests.** `ScreenshotTest`, `VideoTest`, `SettingsShotTest`, `WidgetShotTest` and `FontsShotTest` render the UI offline with
Robolectric into `shots/`. `LiveSourcesTest` hits the real lyrics APIs, and `UpdaterTest` checks the
latest GitHub release and downloads its APK.

## Credits
Typefaces, all under the SIL Open Font License (texts in `app/src/main/assets/fonts/OFL_*.txt`):
[Inter Tight](https://github.com/rsms/inter),
[Bricolage Grotesque](https://github.com/ateliertriay/bricolage),
[Syne](https://gitlab.com/bonjour-monde/fonderie/syne-typeface),
[Unbounded](https://github.com/googlefonts/unbounded),
[Oswald](https://github.com/googlefonts/OswaldFont),
[Space Grotesk](https://github.com/floriankarsten/space-grotesk),
[Outfit](https://github.com/Outfitio/Outfit-Fonts),
[Fraunces](https://github.com/undercasetype/Fraunces),
[Playfair Display](https://github.com/clauseggers/Playfair),
[Caveat](https://github.com/googlefonts/caveat),
[Baloo 2](https://github.com/EkType/Baloo2).
They're subset to Latin (Baloo 2 also keeps Devanagari), with every axis except weight pinned.
