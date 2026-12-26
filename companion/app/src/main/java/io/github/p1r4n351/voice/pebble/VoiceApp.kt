// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import java.util.UUID

class VoiceApp : MediaPebbleApp() {
  override val watchappUuid: UUID = UUID.fromString("b6792770-4012-42e5-9824-56a63ba5b3fe")

  override fun createBackend(): PlayerBackend =
    AudiobookBackend(this, listOf(SessionBackend(this, Profiles.VOICE), SessionBackend(this, Profiles.AUDIBLE)))

  // Opens this app's own notification-access page; the user decides there.
  override fun settingsShortcut(): Pair<String, Intent> =
    "Notification access (Audible titles and covers)" to
      Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(
          Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
          ComponentName(this, MediaAccessListener::class.java).flattenToString(),
        )
}
