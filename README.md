# SyncSpeaker

Turn every phone into one loud speaker. One phone hosts, the others join over the same
Wi-Fi or the host's hotspot, and all of them play the same song at the same moment.

**Website and download:** https://syncspeaker.nahraf.tech

- **Music sources:** YouTube (search or paste a link, no ads) and songs saved on the host phone.
- **Streaming:** playback starts in about a second; nothing is downloaded up front.
- **Local only:** phones talk to each other only over the local network. Only the host needs
  internet, and only for YouTube.

## Screenshots

| Home | Party | Queue |
|:---:|:---:|:---:|
| <img src="docs/screenshots/home.jpg" width="250" alt="Home screen"> | <img src="docs/screenshots/party.jpg" width="250" alt="Party screen, now playing"> | <img src="docs/screenshots/queue.jpg" width="250" alt="Queue and autoplay"> |
| **Search** | **Invite and hand over** | **Share from YouTube** |
| <img src="docs/screenshots/search.jpg" width="250" alt="YouTube search"> | <img src="docs/screenshots/invite.jpg" width="250" alt="Invite friends, Make host"> | <img src="docs/screenshots/share.jpg" width="250" alt="Share sheet with SyncSpeaker"> |

## Install

```
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
./gradlew :app:assembleRelease
# APK: dist/SyncSpeaker-v1.0.apk  (send it to friends and install)
adb install -r dist/SyncSpeaker-v1.0.apk
```

## Use

1. Host: turn on hotspot (or join a Wi-Fi), open the app, tap **Start a party**, then **Add songs**.
   Faster: in the YouTube app tap **Share → SyncSpeaker**. The song (or whole playlist) is
   queued and you stay in YouTube. It starts a party if none is running.
2. Friends: connect to the hotspot/Wi-Fi, open the app, tap **Join a party**, pick the party
   (or type the IP shown on the host's screen).
3. **Autoplay** (on by default) keeps adding similar songs when the queue runs out.
4. **Hand over:** tap "N phones connected" under the party name, then **Make host** next to a
   friend. Their phone takes over the queue and carries on from the same spot; your phone stays
   in the party as a speaker. The new host needs internet for YouTube. Songs stored on the old
   host's phone are dropped from the queue.
5. If one phone sounds slightly early or late (common with Bluetooth speakers), use
   **Timing** on that phone.

## How the sync works

| Piece | File |
| --- | --- |
| Clock sync (NTP-style UDP pings, fastest samples win) | `net/ClockSync.kt` |
| Host decodes the song and stamps every 20 ms piece with "play at host time T" | `host/DecodeSession.kt` |
| Host sends pieces to every phone over TCP, plus pause/skip "flush" commands | `host/HostEngine.kt`, `net/Proto.kt` |
| Each phone asks Android exactly when sound leaves its speaker (`AudioTrack.getTimestamp`) | `audio/SyncPlayer.kt` |
| Picks the right sample for that moment; fixes small drift with a tiny (≤0.4%) speed change | `audio/Renderer.kt` |
| YouTube search and progressive download through NewPipeExtractor | `host/YouTube.kt`, `host/GrowingDownload.kt` |

Ports: UDP 45454 (discovery), UDP 45455 (clock), TCP 45456 (audio).

## Website

The site in [website/](website/) is plain HTML, CSS and JS (no build step), deployed to Vercel:

```
cp dist/SyncSpeaker-v1.0.apk website/
cd website && npx vercel deploy --prod
```

## Tests

```
./gradlew :app:testDebugUnitTest                                   # sync logic
YT_LIVE=1 ./gradlew :app:testDebugUnitTest --tests '*YouTubeLive*' # real YouTube
PROBE_HOST=<host ip> ./gradlew :app:testDebugUnitTest --tests '*GuestProbe*'  # act as a guest
```

If YouTube stops working, bump the `NewPipeExtractor` version in `app/build.gradle.kts`.
