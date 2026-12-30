# Backlog

Ideas discussed but not built yet.

## Ad skipping

- **Gemini Helium as a provider.** It listens to the audio directly and finds the ads in one request
  (about 14p per hour-long episode at $1.50 / $7.50 per million tokens). It was built in v2.0.14 and
  removed in favour of Groq + DeepSeek. Worth revisiting if its timestamps prove accurate.
- **Deepgram + Claude Haiku (dormant).** Deepgram would transcribe in place of Groq. The code is still
  in the app but hidden, because it was never tried on real episodes and looked dearer. To bring it
  back, add `DEEPGRAM_CLAUDE` to `AdProvider.offered`, then test it on real episodes and check the price.
- **Per-show profiles.** Learn each show's sponsors, how the hosts lead into breaks and where breaks
  usually fall, plus Undo corrections. Pass this to the model that reads the transcript, for better
  accuracy. Use the same model (DeepSeek) for this layer.
- **Ad fingerprint library.** Save an audio fingerprint of every ad found. Recognise repeats on the
  phone for free (inserted ads are reused across episodes and shows) and only send unmatched parts
  to the AI.
- **Transcribe only likely ad windows.** Use the show profile and on-phone signals (loudness jumps,
  music, silence) to send a few minutes instead of the whole hour. That's roughly 2–5p down to near
  zero per episode, and could make on-phone Whisper viable for short clips.
- **Stronger reader model.** Try Kimi K3.1 Pro (about $2 / $10 per million tokens) if DeepSeek misses
  ads.
- **Auto-download and pre-check new episodes.** Decided against for now, because it would spend money
  on episodes that never get listened to. Revisit if it becomes per-show opt-in.
- **Evals for choosing a model.** Mark by hand where the ads really start and end in a handful of
  episodes and save that as an answer key. Run any candidate model (DeepSeek, Kimi, Haiku, Gemini…) on
  the same episodes and score how closely its skips match the key, so models can be compared fairly
  before switching.
  Part done: Settings can re-run the approved episodes with the chosen AI and compare ads, times and cost
  with the approved result. Still to do: correcting the skips, below.
- **Correct the skips, then approve.** Only episodes the AI got right can be approved, so the eval set
  leans towards easy ones. On an episode's Ads section, let the listener mark a missed ad, remove a wrong
  skip, or adjust where one starts and ends, then save the corrected times as the approved answer (and use
  them for playback). Wait until a few real mistakes have turned up, to see which corrections matter.

## Import and export from other podcast apps
- **Subscriptions:** done. Import and export OPML in Settings.
- **Played episodes and progress (depends on the app):** there's no standard. Each app's export needs its own importer (e.g. AntennaPod exports a database file). Needs to know which app, and a sample export. Exporting our own history is easy, but other apps would only take the subscriptions.
