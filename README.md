# Podcatcher

Android podcast player: Kotlin, Jetpack Compose, Media3/ExoPlayer, Room.

- **Search** – Podcast Index API (`/search/byterm`)
- **Episodes** – parsed directly from each podcast's RSS feed
- **Playback** – Media3 `MediaSessionService`: background audio, notification and lock-screen controls, headphone-unplug pause, resume position per episode
- **Downloads** – Media3 `DownloadManager`/`DownloadService`; downloaded episodes play offline from the same cache
- **Subscriptions** – stored locally in Room

## API credentials

Get a free key at https://api.podcastindex.org, then add to `local.properties` (git-ignored):

```
PODCASTINDEX_API_KEY=your_key
PODCASTINDEX_API_SECRET=your_secret
```

Environment variables with the same names also work (e.g. for CI). Note that values compiled into
an APK can be extracted from it; this keeps them out of source control, not out of the app.

## Ad skipping

Optional, per episode: downloading asks "Download & skip ads" or "Just download". For chosen episodes
the app transcribes the downloaded file with Groq (open Whisper model) and DeepSeek returns the ad
segments; Deepgram + Claude Haiku is the alternative. Feeds that publish a timed transcript skip the
transcription step. The player skips the ads and offers Undo. API keys are entered in Settings and
stored only on the device, never in this repository. Ideas for later are in [BACKLOG.md](BACKLOG.md).

## Build & install

```
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
# or with the phone connected:
./gradlew installDebug
```
