// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.media.session.MediaController
import android.os.Bundle

/**
 * What differs between audiobook players. Transport that every player spells the same way
 * (play/pause, rewind/fastForward as time skips) lives in SessionBackend.
 */
data class Profile(
  val name: String,
  val tag: String,
  val pkg: String,
  val service: String,
  val chapterPrev: (MediaController.TransportControls) -> Unit,
  val chapterNext: (MediaController.TransportControls) -> Unit,
  /** Voice's current item names only the chapter; its book title is on the root list. */
  val bookTitleFromRoot: Boolean,
  /** Exported media-button receiver: blind transport when no session is reachable. */
  val mediaButtonReceiver: String?,
)

object Profiles {
  /** Voice (de.ph1b.audiobook): media3 MediaLibraryService, legacy browser action exported. */
  val VOICE = Profile(
    name = "Voice",
    tag = "V",
    pkg = "de.ph1b.audiobook",
    service = "voice.core.playback.session.PlaybackService",
    chapterPrev = { it.sendCustomAction(VoiceCommands.ACTION, VoiceCommands.extras(VoiceCommands.PREVIOUS)) },
    chapterNext = { it.sendCustomAction(VoiceCommands.ACTION, VoiceCommands.extras(VoiceCommands.NEXT)) },
    bookTitleFromRoot = true,
    mediaButtonReceiver = null,
  )

  /**
   * Audible: exports AndroidMediaBrowserService but refuses unlisted callers (measured on
   * Audible 26.28.09: onConnectionFailed for this package). Reached instead through the
   * notification-listener session list when granted, else blind via its media buttons.
   * Its session queue is the chapter list.
   */
  val AUDIBLE = Profile(
    name = "Audible",
    tag = "A",
    pkg = "com.audible.application",
    service = "com.audible.application.AndroidMediaBrowserService",
    chapterPrev = { it.skipToPrevious() },
    chapterNext = { it.skipToNext() },
    bookTitleFromRoot = false,
    mediaButtonReceiver = "androidx.media.session.MediaButtonReceiver",
  )
}

/**
 * Voice's chapter jumps are one custom command whose argument is kotlinx-serialization JSON
 * of its sealed CustomCommand (voice/core/playback/session/CustomCommand.kt, Voice main,
 * 2026-09-18). VoiceCommandsTest compiles a replica of that declaration and checks these
 * strings against its encoder, so they are not transcribed from memory.
 */
object VoiceCommands {
  const val ACTION = "voiceCommandAction"
  const val EXTRA = "voiceCommandExtra"
  const val NEXT = """{"type":"voice.core.playback.session.CustomCommand.ForceSeekToNext"}"""
  const val PREVIOUS = """{"type":"voice.core.playback.session.CustomCommand.ForceSeekToPrevious"}"""

  fun extras(json: String): Bundle = Bundle().apply { putString(EXTRA, json) }
}
