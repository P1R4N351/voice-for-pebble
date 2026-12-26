// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.app.Application
import android.content.Intent
import java.util.UUID

/** Each companion app names its watchapp and supplies its player backend. */
abstract class MediaPebbleApp : Application() {
  abstract val watchappUuid: UUID

  protected abstract fun createBackend(): PlayerBackend

  /** An optional settings page the status screen offers as a button: (label, intent). */
  open fun settingsShortcut(): Pair<String, Intent>? = null

  val backend: PlayerBackend by lazy { createBackend() }

  val processor: CommandProcessor by lazy { CommandProcessor(this, backend, watchappUuid) }

  /** The loopback bridge's view of the same backend the watch uses. */
  val bridgeHost: MediaBridgeHost by lazy { VoiceBridgeHost(backend) }
}
