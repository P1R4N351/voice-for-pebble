// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.graphics.Bitmap

/**
 * One phone-side player (or a selector over several). All calls happen on the main thread.
 * Transport commands arrive as Cmd.* values; a backend returns false for any it cannot do.
 */
interface PlayerBackend {
  /** Title of the browse root shown on the watch. */
  val rootTitle: String

  /** Connect or confirm the connection; [onChange] fires on any player change. */
  suspend fun connect(onChange: () -> Unit): Boolean

  fun release()

  fun nowPlaying(): NowPlaying?

  /** Cheap identity of the current cover (URI, or item id), or null when there is none. */
  fun artKey(): String?

  /** The current cover, decoded; null when absent or unreadable. */
  suspend fun artBitmap(): Bitmap?

  suspend fun command(cmd: Int): Boolean

  /** Children of [parentId], or of the root when null. Null on failure. */
  suspend fun children(parentId: String?): List<BrowseItem>?

  suspend fun play(item: BrowseItem): Boolean

  /** Cheap identity of a browse row's cover, or null when the player offers none. */
  fun itemArtKey(item: BrowseItem): String? = null

  /** A browse row's cover, decoded; null when absent or unreadable. */
  suspend fun itemBitmap(item: BrowseItem): Bitmap? = null

  /** Human-readable diagnostics for the status screen. */
  suspend fun statusLines(): List<String>
}
