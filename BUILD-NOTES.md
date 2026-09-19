# BUILD-NOTES — Voice for Pebble 0.1.1

What was verified, how, and against what; what was not; and the decisions that shaped it.

## Verified

Rows marked **0.1.1** were run on this release's source, from a clean extraction of its tree.
The other rows under *Build, emulator and tests* were run the same way on 0.1.0: the emulator
suite on its exact tree, and the build, unit tests and mutation runs on a tree identical except
for the suite's fixture text. 0.1.0's C and Kotlin sources are identical to 0.1.1's, which adds
the launcher icon and changes version numbers only. The rows under *On hardware* ran on a pre-release build whose
app code differs from this release only in the companion's package id, the watchapp UUID
and the companion URL (every other app source file compared identical).

### Build, emulator and tests

| Claim | How |
|---|---|
| `flint` = Pebble 2 Duo, `emery` = Pebble Time 2 | SDK 4.33.1 `pebble_sdk_platform.py` |
| Builds for both platforms with 0 compiler warnings | **0.1.1.** A fresh build of a clean tree compiles **16/16** core objects (8 files x 2 platforms) with **0 compiler warnings**. The SDK passes `-Wall -Wextra -Werror` but also `-Wno-error` for several classes (unused variable, unused function, format truncation among them) and exits 0 with those present, so `build.sh` and the emulator suite count warnings themselves. The one linker warning, `LOAD segment with RWX permissions`, comes from the SDK's linker script: its stock template app raises it on all 7 platforms |
| RAM (from the build report) | flint 29,875 / 65,536 B; emery 29,936 / 131,072 B. Cover and the 24 thumbnail slots are heap, allocated at start-up |
| Protocol, buttons, browse, cover, thumbnails on both emulators | **0.1.1.** `tools/emulator_suite.sh` + `tools/fake_companion.py`: **flint 41/41, emery 49/49** |
| Every screen renders on both | the emulator suite captures 15 states per platform; every frame was inspected. `store-assets/screenshots/` holds 4 of them per platform |
| Cover pixels (within the emulator suite) | each platform checks its own format, every pixel against the SDK's own drawing of the sent pattern: flint **1-bit 3136/3136** (56 x 56), emery **8-bit 7744/7744** (88 x 88). On emery a chunk carrying a stale cover id is sent mid-transfer; chunks are accepted strictly in order, so accepting it would leave its bytes in the image and fail the pixel check. Clearing the cover restores the text-only layout exactly (both platforms) |
| Row thumbnails (within the emulator suite) | exact-position search at x = 4, rows found at y 24 / 112 (flint) and 31 / 153 (emery); a row without a cover draws text only; a redrawn row does not re-request its thumbnail |
| Companion unit tests | **0.1.1.** **47/47** (JVM): wire contract parsed from `package.json` + `protocol.h`, UTF-8 truncation, chunking and size limits, cover encoder bit order and colours, list registry, blocking-call abandonment, Voice mapper, unknown / malformed media ids, source selection, Voice's chapter-command JSON encoded against a replica of Voice's own serializer |
| The watch suite can fail | a mutation harness, not shipped in this repository, run in the development tree on watch source identical to this release's (all 17 files): **10/10** injected defects caught, each at its intended check. **3 in this app's own build:** a stale-id cover chunk accepted (8-bit art, emery), thumbnail pixels never copied (thumbnails, emery), a skip button sending chapter (emery). **7 in an unreleased Ultrasonic for Pebble build of the same shared core:** among them wrong 1-bit compositing and ignored bitmap stride (1-bit art, flint) |
| The contract tests can fail | 4/4 mutants caught, each at its intended test, clean 47/47 after restore: the watchapp UUID in `VoiceApp.kt` swapped (`companionAddressesItsOwnWatchappUuid`); `CMD_THUMBS` 18 to 19 (`commandsMatchProtocolH`); the `NP_POS` key renumbered in `package.json` (`messageKeysMatchThePackageJson`); the companion whitelist altered (`companionIsWhitelistedByTheWatchapp`) |
| Command-injection receiver is debug-only | **0.1.1.** `aapt2` and `dexdump`: declared 1 / in dex 1 in the debug APK, 0 / 0 in a release build; a positive-control class is present in both |
| Launcher icon | **0.1.1.** The `.pbw` declares `IMAGE_MENU_ICON` with `menuIcon: true` (25 x 25, black on transparent: an open book). Installed on both emulators, the launcher draws it on the app's row, unselected and highlighted |
| The companion updates in place | **0.1.1.** The debug APK is signed with the same certificate as 0.1.0's (SHA-256 `259c47aaad98b6aa814763bf31e7f0835ef69c825b69eb3c1e1d3d2125b4a127`), so it installs over it |

### On hardware (Pebble Time 2 `emery`, Core Devices app 1.12.0.1, watch fw 4.36.2)

| Claim | How |
|---|---|
| Voice watchapp install | fetched by the Core app from its locker when the companion first addressed its UUID (AppFetch); its HELLO was answered "Audible / Buttons only" |
| Audible in buttons-only mode | skip forward then back through media-button broadcasts, position read from Audible's own session: 628478 -> 658488 (+30010 ms) -> 628488 ms; residual +10 ms, not restorable without SEEK_TO, which buttons-only mode lacks |

## Not verified

- **Voice itself.** `de.ph1b.audiobook` is not installed on the reference phone. The Voice
  path is built from Voice's source (session commands, chapter-command JSON, root book
  list) and unit-tested against a replica of its command class. It is not exercised
  against the running app.
- **Audible with notification access.** Not granted on the reference phone, so full
  control, titles, cover and chapter list from Audible are untested end-to-end.
  `tools/device_matrix.sh` covers both modes; when Audible has no session it exits
  SETUP-ERROR (the guard refusing, as designed).
- **Audible chapter skip and play/pause** on hardware (buttons-only or otherwise) — only
  skip forward/back was measured.
- **Thumbnails on the real watch.** Emulator-verified only; hardware thumbnail transfers
  were driven by an injected HELLO in an unreleased Ultrasonic for Pebble build that uses this
  same watch core.
- **The blocking-cover timeout on hardware.** Unit-tested here (`PhoneTest`, part of the
  47/47); in the development tree, on identical code, a mutant that makes the call
  non-abandonable is caught by that test. The 43.6 s stall it fixes, observed once against
  Ultrasonic 4.8.0's cover provider, has not been reproduced against it.
- **Pebble 2 Duo (`flint`) hardware.** No flint watch was paired for this release; flint is
  emulator-only.

## Findings

The Audible finding was measured on hardware with the pre-release build described above.
The Voice findings were read from Voice's own source (upstream commit `fa29cba`), since
Voice was not installed on the test phone.

1. **Audible refuses media-browser connections from apps not on its allowlist** (measured:
   26.28.09). What remains is its playback session through
   `MediaSessionManager.getActiveSessions`, listed only to an app holding notification
   access, and its exported `MediaButtonReceiver`. Hence the two modes.
2. **Voice's covers are unreadable to third parties.** Its cover `FileProvider`
   (`ImageFileProvider`) grants read access only to system UI, Android Auto, Wear and
   Google packages, and Voice publishes covers only as that provider's URI. The now-playing
   cover still reaches the companion: media3 (1.10.1, the version Voice uses) decodes the
   URI inside Voice's own process and puts the bitmap in the platform session's metadata
   (`METADATA_KEY_ALBUM_ART`), which is where the companion reads it. Browse rows carry
   only the URI, so they get no cover.
3. **Voice's next/previous are skip-time, not chapter.** Its player maps `seekToNext` /
   `seekToPrevious` to seeking by the user's skip time. Chapters are a custom session
   command (`voiceCommandAction`, extra `voiceCommandExtra` = serialized
   `voice.core.playback.session.CustomCommand.ForceSeekToNext` /
   `ForceSeekToPrevious`). The test replica of that serializer lives at
   `companion/app/src/test/java/voice/core/playback/session/CustomCommandReplica.kt`.

## Decisions

- **Voice and Audible share one watchapp** with a *Source* action, because they are the
  same class of player with the same controls. The active source is whichever is playing,
  else the saved preference, else the first reachable.
- **Buttons-only fallback for Audible** rather than refusing without notification access:
  skip, chapter and play/pause are sent with no permission at all (only skip is verified on
  hardware).
- **Covers are encoded on the phone.** Floyd–Steinberg to `GColor8` (4 levels per channel)
  for colour, Atkinson to 1-bit for black-and-white; the watch copies rows into a bitmap it
  allocated once. 1-bit rows are LSB = leftmost, 1 = white, drawn with `GCompOpAssign`
  (`GCompOpSet` blanks black pixels on 1-bit).
- **Thumbnails: 24 slots, allocated at start-up, LRU.** Requested four rows at a time as
  the watch draws them, never re-requested for a row already asked about. 900 B cap per
  thumbnail keeps one transfer per AppMessage.
- **Companion, not PebbleKit JS.** PKJS has no media API.
- **PebbleKit 2 client 1.2.0.** 1.3.x declares `minCompileSdk=37`; this project targets 36 to
  keep the Android SDK requirement one level lower. To upgrade, install
  `platforms;android-37` and set `compileSdk = 37`.
- **Unit tests run on a JDK 21 toolchain.** PebbleKit 2's pure-JVM jars are Java 21
  bytecode; D8 handles that for the APK, but host unit tests load those classes directly
  and need a 21 runtime. `compileOptions` still target Java 17 for the APK itself.
- **Explicit message-key numbers** (`package.json` object form), so the companion's
  constants are declared, not derived from declaration order.
