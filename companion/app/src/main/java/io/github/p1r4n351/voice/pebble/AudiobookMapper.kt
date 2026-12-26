// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

/** Plain copy of the session fields, so the mapping is testable off-device. */
data class SessionSnapshot(
  val hasMetadata: Boolean,
  val title: String?,
  val album: String?,
  val artist: String?,
  val author: String?,
  val displayTitle: String?,
  val displaySubtitle: String?,
  val displayDescription: String?,
  val state: Int,
  val positionMs: Long,
  val durationMs: Long,
)

/**
 * Audiobook lines: title = book, artist = author, album line = chapter. Players spell these
 * differently, so each is the first present of a fixed preference list. [bookTitle] is
 * supplied when the player's current item lacks it (Voice names only the chapter).
 */
object AudiobookMapper {
  // android.media.session.PlaybackState.STATE_* values, duplicated so this needs no Android.
  const val STATE_PAUSED = 2
  const val STATE_PLAYING = 3
  const val STATE_FAST_FORWARDING = 4
  const val STATE_REWINDING = 5
  const val STATE_BUFFERING = 6
  const val STATE_CONNECTING = 8
  const val STATE_SKIPPING_TO_PREVIOUS = 9
  const val STATE_SKIPPING_TO_NEXT = 10
  const val STATE_SKIPPING_TO_QUEUE_ITEM = 11

  fun map(s: SessionSnapshot, source: String, bookTitle: String?): NowPlaying {
    if (!s.hasMetadata) {
      return NowPlaying("Nothing playing", "Open $source or browse", "", NpState.NONE, 0, 0,
        loved = false, shuffle = false, repeatMode = 0, status = "", source = source)
    }
    val book = first(bookTitle, s.album, s.displayTitle, s.title) ?: "Unknown book"
    val chapter = first(s.title, s.displaySubtitle)?.takeIf { it != book } ?: ""
    val author = first(s.author, s.artist, s.displayDescription).orEmpty()
    return NowPlaying(
      title = book,
      artist = author,
      album = chapter,
      state = state(s.state),
      positionSec = (s.positionMs.coerceAtLeast(0)) / 1000,
      durationSec = (s.durationMs.coerceAtLeast(0)) / 1000,
      loved = false,
      shuffle = false,
      repeatMode = 0,
      status = "",
      source = source,
    )
  }

  private fun first(vararg candidates: String?): String? = candidates.firstOrNull { !it.isNullOrBlank() }

  fun state(platformState: Int): Int = when (platformState) {
    STATE_PLAYING, STATE_FAST_FORWARDING, STATE_REWINDING -> NpState.PLAYING
    STATE_BUFFERING, STATE_CONNECTING, STATE_SKIPPING_TO_NEXT, STATE_SKIPPING_TO_PREVIOUS,
    STATE_SKIPPING_TO_QUEUE_ITEM -> NpState.BUFFERING
    STATE_PAUSED -> NpState.PAUSED
    else -> NpState.PAUSED
  }

  fun isActive(platformState: Int): Boolean = state(platformState) != NpState.PAUSED
}
