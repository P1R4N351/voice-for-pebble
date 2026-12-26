// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Adapts the player backend this app already keeps for the watch into the
 * loopback bridge's contract, so a pair of glasses reads exactly what the
 * watch reads — including which source is live, since this app fronts both
 * Voice and Audible behind one backend.
 *
 * Every call hops to the main thread, because the backend documents that all
 * its calls happen there while NanoHTTPD answers each request on its own
 * worker. The hop is bounded: a player that stops answering must fail this
 * request rather than hold a socket open until the glasses give up.
 */
class VoiceBridgeHost(
  private val backend: PlayerBackend,
) : MediaBridgeHost {
  private val callTimeoutMs = 2_000L

  override fun state(): MediaBridgeLogic.State? = onMain { stateOf(backend.nowPlaying()) }

  override fun command(action: String): Boolean =
    onMain {
      val cmd =
        when (action) {
          // play and pause both map to the toggle: the backend's transport IS
          // a toggle, and pretending otherwise would let "pause" start an
          // audiobook that was stopped.
          "play", "pause", "playpause" -> Cmd.PLAY_PAUSE
          // An audiobook's "next" is the next CHAPTER, not the next book: a
          // glasses app asking for next while listening to a 14-hour book
          // means the chapter, and skipping the book would lose the place.
          "next" -> Cmd.CHAPTER_NEXT
          "prev" -> Cmd.CHAPTER_PREV
          "volup" -> Cmd.VOL_UP
          "voldown" -> Cmd.VOL_DOWN
          else -> null
        } ?: return@onMain false
      backend.command(cmd)
    } ?: false

  private fun stateOf(np: NowPlaying?): MediaBridgeLogic.State? {
    if (np == null) return null
    // Profiles exposes the two it defines; there is no ALL list to drift.
    val profile = listOf(Profiles.VOICE, Profiles.AUDIBLE).firstOrNull { it.name == np.source }
    return MediaBridgeLogic.State(
      hasItem = np.state != NpState.NONE,
      isPlaying = np.state == NpState.PLAYING,
      isBuffering = np.state == NpState.BUFFERING,
      title = np.title,
      artist = np.artist,
      album = np.album,
      // The watch wire format carries SECONDS; the bridge contract carries
      // MILLISECONDS. This is the conversion, and it is pinned by a test.
      positionMs = np.positionSec * 1000L,
      durationMs = np.durationSec * 1000L,
      packageName = profile?.pkg.orEmpty(),
      appLabel = np.source.ifEmpty { "Voice" },
    )
  }

  private fun <T> onMain(block: suspend () -> T): T? =
    runBlocking {
      withTimeoutOrNull(callTimeoutMs) {
        withContext(Dispatchers.Main) { block() }
      }
    }
}
