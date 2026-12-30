# Podcatcher

A simple podcast app for Android. Find podcasts, subscribe, download episodes, and listen in the
background with lock-screen, car and headphone controls. No account needed.

One optional extra: add your own AI keys and it can find and skip the ads, in the episodes you
choose, for a few pence each.

<p align="center">
  <a href="docs/images/1-home.png"><img src="docs/images/1-home.png" width="24%" alt="All your podcasts in one place"></a>
  <a href="docs/images/2-latest.png"><img src="docs/images/2-latest.png" width="24%" alt="Or see the latest episodes first"></a>
  <a href="docs/images/3-explore.png"><img src="docs/images/3-explore.png" width="24%" alt="Search, or browse by category"></a>
  <a href="docs/images/4-downloads.png"><img src="docs/images/4-downloads.png" width="24%" alt="Download to listen offline"></a>
</p>
<p align="center">
  <a href="docs/images/5-ask.png"><img src="docs/images/5-ask.png" width="24%" alt="Let AI skip the ads in your downloads"></a>
  <a href="docs/images/6-skip.png"><img src="docs/images/6-skip.png" width="24%" alt="It jumps straight over them"></a>
  <a href="docs/images/7-costs.png"><img src="docs/images/7-costs.png" width="24%" alt="Keep track of what it costs"></a>
</p>

<sub>The podcasts shown are made up.</sub>

## Install

1. On your Android phone, open the [latest release](../../releases/latest) and download the `.apk` file.
2. Open it. Android will ask you to allow installs from your browser: allow it, then tap **Install**.
3. That's it. When a new version comes out, the app shows **Update available** at the bottom: tap
   **Update**, then **Install**. (The first time, Android asks you to let Podcatcher install updates.)

Android may warn that the app is from an unknown developer; this app isn't in the Play Store.
From 2027 Google may also make you wait 24 hours the first time you install an app like this.

## Set up (all optional)

Everything works without any accounts: search uses the Apple Podcasts directory. Keys are typed
into **Settings** and stay on your phone.

- **Ad skipping** needs two keys, and you pay the providers directly, only for episodes you choose
  "Download & skip ads" for. With the default providers that's roughly 2–4p per episode.
  - **Groq** transcribes the audio: create a key at [console.groq.com/keys](https://console.groq.com/keys). The free tier is enough for most people.
  - **DeepSeek** finds the ads in the transcript: create a key at [platform.deepseek.com/api_keys](https://platform.deepseek.com/api_keys) and top up a small balance (it's prepaid, so you can't overspend).
  - Prefer another AI? In Settings, **Checked by** also offers Claude Haiku ([key](https://platform.claude.com/settings/keys)) or OpenAI ([key](https://platform.openai.com/api-keys)) in place of DeepSeek, for about the same price. They need API credit: a Claude or ChatGPT subscription doesn't cover it.
  - Tip: costs are small (five to ten hour-long episodes a day is roughly 20–40p), but if you'd like a safety net, most providers let you set a monthly spending limit or turn off auto top-up in their billing settings.
- **Podcast Index** search: a free key from [api.podcastindex.org](https://api.podcastindex.org/signup).

## Features

- Search, or browse the charts by category (from Apple Podcasts)
- Home shows your podcasts or their latest episodes, whichever you prefer (Settings → Home shows)
- Subscribe, and import or export subscriptions as OPML (Settings → Subscriptions)
- Background playback with notification, lock-screen, car and headphone controls; 30-second skips
- Downloads for offline listening, with resume position per episode
- Optional queue and listening history
- Ad skipping: once an episode downloads, Groq transcribes it, DeepSeek (or Claude Haiku or OpenAI) marks the ads, and the player jumps over them with an Undo button. Feeds that publish a timed transcript skip
  the transcription step.
- Costs tab: what ad checks have cost (in pounds) and how much ad time they removed, by day, week or month

## How it works

Kotlin, Jetpack Compose, Media3 (ExoPlayer, MediaSession, DownloadManager, Transformer), Room and
WorkManager. Ideas for later are in [BACKLOG.md](BACKLOG.md).

## Build it yourself

```
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Every push to `main` builds a signed release APK and publishes it as a GitHub release. Signing
uses a key held in the repository secret `SIGNING_KEYSTORE_BASE64`; a fork needs its own key
(and its own `UPDATE_REPO` in `app/build.gradle.kts`, so its app updates from the fork).
No API keys are kept in this repository.

## Licence

[GNU GPL v3](LICENSE). You're free to use, change and share this app; if you share a changed
version, it must be under the GPL too, with its source available.
