// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.service.notification.NotificationListenerService

/**
 * Exists only so the system will list active media sessions to this app
 * (MediaSessionManager.getActiveSessions requires an enabled listener component). It reads
 * no notifications: every callback keeps the framework's no-op default.
 */
class MediaAccessListener : NotificationListenerService()
