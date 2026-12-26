# Voice for Pebble

A Pebble watchapp that drives an audiobook player on the phone from the wrist, plus the
small Android companion it needs. One watchapp covers two players:

| Player | Package | What the companion does |
|---|---|---|
| **Voice** | `de.ph1b.audiobook` (open-source audiobook player) | full transport, browse, chapter skip, the now-playing cover. No row covers: Voice grants cover files only to system UI, Android Auto, Wear and Google |
| **Audible** | `com.audible.application` | with notification access granted to this companion: full transport, title/cover, chapter list. Without it: buttons only — skip, chapter, play/pause via `MediaButtonReceiver`, no titles, no browse |

Targets the current Core Devices hardware (SDK 4.33.1 `pebble_sdk_platform.py`):

| Watch | SDK platform | Screen | Cover | Row thumbnail |
|---|---|---|---|---|
| Pebble 2 Duo | `flint` | 144 x 168, black and white, 64 KB app RAM | 56 x 56, 1-bit, Atkinson-dithered | 28 x 28 |
| Pebble Time 2 | `emery` | 200 x 228, 64 colours, 128 KB app RAM | 88 x 88, 64-colour, Floyd–Steinberg-dithered | 30 x 30 |

## Status

Tested on hardware (Pebble Time 2): Audible in buttons-only mode, skip forward and back.
Not yet tested on hardware: the Voice app itself (not installed on the test phone; its
path is unit-tested against a replica of Voice's command serializer), Audible with
notification access, Audible chapter skip and play/pause, and the Pebble 2 Duo (`flint`
runs in the emulator only). Details in `BUILD-NOTES.md`.

## Watch controls

**Now playing:** title, author, chapter, progress, cover when the player offers one.

| Button | Click | Hold |
|---|---|---|
| Up | Skip back (the player's skip time) | Previous chapter |
| Select | Play / pause | Actions menu |
| Down | Skip forward | Next chapter |

**Actions:** Browse books, Source (switch between Voice and Audible), Volume up, Volume down.

**Browse:** the player's library (Voice: its book list; Audible: its chapter list, with
notification access), with a cover thumbnail on each row the player gives a cover for.
Select opens a folder or plays an item; hold Select plays a playable folder.

## Sources — what each player allows

- **Voice** exposes a `MediaBrowserService` any app can bind to. Full transport is built from Voice's
  own source but has not been tested against the running app (see Status). Its
  now-playing cover is delivered as a bitmap through the session. **Row covers are not
  reachable**: Voice's cover `FileProvider` grants only system UI, Android Auto, Wear and
  Google. Voice's *next* / *previous* are skip-time by default; chapters use a custom
  session command — see `Profiles.kt`.
- **Audible** refuses the media-browser connection Android Auto uses for any app not on
  its allowlist (measured on 26.28.09). What remains is (a) its playback session through
  `MediaSessionManager.getActiveSessions`, which Android only lists to an app holding
  notification access, and (b) its exported `MediaButtonReceiver`, which accepts key events
  from anyone. Hence two modes:
    - **Full mode** — user grants notification access to "Voice for Pebble". The companion sees
      Audible's session, which provides controls, titles, cover and chapters. Not yet
      tested on hardware.
    - **Buttons-only mode** — no permission needed. The companion sends media-button broadcasts
      for skip, chapter and play/pause (skip is verified on hardware); the watch shows
      "Buttons only". The companion's
      status screen has a shortcut that opens the exact Android settings page.

The listener component itself reads no notifications; it exists solely so the OS lists
Audible's session to this app. No notifications are inspected, stored or forwarded.

## Not affiliated

This project is not affiliated with Voice (`de.ph1b.audiobook`), with Audible, Amazon, or
with Core Devices. Names are trademarks of their respective owners.

## How it works

```
watch (C) --AppMessage--> Core Devices Pebble app --PebbleKit 2--> companion
                                                                     |
                            Voice: framework MediaBrowser + session  |
             Audible: session via notification access, else          |
                     media-button broadcasts                         v
                                                              the player app
```

The companion holds no server address, no credentials, no reachable cloud. Covers are
dithered and packed on the phone (`ArtEncoder`) and sent in 1000-byte chunks; identical
covers are not resent (content hash). Row thumbnails are fetched lazily, four rows at a
time as the watch draws them, into 24 bitmaps the watch allocates once at start-up. When a
thumbnail transfer stalls the watch keeps drawing.

## Install

1. `bash build.sh` builds both artifacts into `dist/`. Requires the Pebble SDK 4.33.1
   (`pebble-tool` + `arm-none-eabi-gcc`) on `PATH`, an Android SDK with platform 36 +
   build-tools 36, and a Java toolchain (17 to compile, 21 to run tests).
2. Install the APK on your Android phone: `adb install -r dist/voice-for-pebble-0.1.1-debug.apk`.
3. Open the `.pbw` with the Core Devices Pebble app (over adb: push to `/sdcard/Download`,
   media-scan, then `am start -a android.intent.action.VIEW` its `content://` URI with
   `-n coredevices.coreapp/.MainActivity`; the phone must be unlocked).
4. For Audible titles, cover, and chapter list: open "Voice for Pebble" and tap the
   notification-access button to grant it. Without this, Audible is buttons-only.

The debug APK is signed with the Android debug keystore. For a release build, sign the APK
with your own key and use `assembleRelease`.

## Layout

| Path | What |
|---|---|
| `watchapp/src/c/` | shared watch C: now playing, cover, thumbnails, browse, messaging; `variant.h` picks the Voice/Audible transport labels |
| `watchapp/package.json` | UUID, PebbleKit companion whitelist, message-key numbers |
| `companion/app/src/main/java/io/github/p1r4n351/voice/pebble/` | Kotlin: protocol codec, command processor, cover encoder, listener, Voice/Audible backends |
| `tools/` | emulator suite driver (`emulator_suite.sh`, `fake_companion.py`), on-device test (`device_matrix.sh`) |
| `store-assets/screenshots/` | emulator screenshots, 4 per platform, at the store's required sizes |
| `store-assets/marketing/` | store icons (80 x 80, 144 x 144) and banners (720 x 320, 1400 x 1400) |
| `BUILD-NOTES.md` | what was verified, how, and what was not — read this before trusting a claim |

## Support

If this work is useful to you, donations are gratefully accepted.
They are voluntary, unlock nothing, and go to this repository's maintainers (PiSCES).

- Bitcoin: `bc1q4a3lqcg87rvw7vxulausdqhhuwkwwa6w6v4mxx`
- VitaDB profile: [PiSCES](https://www.rinnegatamante.eu/vitadb/#/user/PiSCES)
- Hugging Face: [P1R4N351](https://huggingface.co/P1R4N351)
- Eden Forgejo (Switch ports, BananaNative): [P1R4N351](https://git.eden-emu.dev/P1R4N351)

## Licence

Copyright (c) 2026 PiSCES.

Code: [PolyForm Noncommercial 1.0.0](LICENSE). Documentation: [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/).
You may use, change and share this for any noncommercial purpose. You may not sell it or use it commercially.
The libraries in the Android companion keep their own licences; see `NOTICE`.

Versions published before 2026-12-26 (up to 0.2.0) were released under the Mozilla Public License 2.0 (code) and CC BY 4.0 (documentation), and copies of them keep that licence.

## Glasses apps (Even Hub)

The companion can also serve what is playing to a pair of Even Realities
glasses, so a glasses app shows the same now-playing the watch does and can
drive transport. It is **off by default** — turn on *Share now-playing with
glasses apps* on the status screen.

While it is on, the app serves on the phone's loopback interface only:

```
GET http://127.0.0.1:8766/media           -> now playing
GET http://127.0.0.1:8766/media/<action>  -> play|pause|playpause|next|prev|volup|voldown
GET http://127.0.0.1:8766/health          -> {"ok":true,"media":<on>}
```

This is the contract Even Hub companion apps already speak, so a glasses app
written against any other provider of it works here unchanged.

Three things worth knowing before you turn it on:

- **It is loopback-only.** `127.0.0.1` is not reachable from your network; no
  other device can read it and nothing leaves the phone. The `INTERNET`
  permission in the manifest is what Android requires to open a local socket,
  not a sign that the app phones home.
- **Any app on the same phone can read it while it is on.** That is the price
  of a local bridge with no pairing step, and it is why the switch starts off.
- **Only one app can hold port 8766.** If another installed app already serves
  this contract, this one cannot bind, and the status screen says so rather
  than showing a switch that is on and doing nothing.

The bridge runs while the app's process does — while the watchapp session is
open, or while the status screen is. There is no always-on background service.
