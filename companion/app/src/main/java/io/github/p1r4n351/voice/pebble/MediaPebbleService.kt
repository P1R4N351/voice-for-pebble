// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.util.Log
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import java.util.UUID

/** Bound by the Pebble phone app while the watchapp is open; hands commands to the processor. */
class MediaPebbleService : BasePebbleListenerService() {
  private val app by lazy { application as MediaPebbleApp }

  override fun onAppOpened(watchappUUID: UUID, watch: WatchIdentifier) {
    /* The glasses bridge rides along with the watch session: this app's
     * process is reliably alive while the watchapp is open. A no-op when the
     * switch is off. */
    MediaBridgeController.start(applicationContext, (application as MediaPebbleApp).bridgeHost)
    if (watchappUUID != app.watchappUuid) return
    Log.i(TAG, "watchapp opened on ${watch.value}")
  }

  override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) {
    if (watchappUUID != app.watchappUuid) return
    Log.i(TAG, "watchapp closed on ${watch.value}")
    app.processor.release()
  }

  override fun onDestroy() {
    app.processor.release()
    super.onDestroy()
  }

  override suspend fun onMessageReceived(
    watchappUUID: UUID,
    data: PebbleDictionary,
    watch: WatchIdentifier,
  ): ReceiveResult {
    if (watchappUUID != app.watchappUuid) return ReceiveResult.Nack
    val cmd = Protocol.readInt(data, Keys.CMD)?.toInt() ?: return ReceiveResult.Nack
    val spec = ArtSpec(
      width = Protocol.readInt(data, Keys.ART_W)?.toInt() ?: 0,
      height = Protocol.readInt(data, Keys.ART_H)?.toInt() ?: 0,
      format = Protocol.readInt(data, Keys.ART_FMT)?.toInt() ?: ArtFmt.NONE,
    )
    // Ack first: the watch's outbox waits on this; replies travel as separate messages.
    app.processor.submit(
      cmd = cmd,
      arg = Protocol.readInt(data, Keys.ARG)?.toInt() ?: 0,
      listId = Protocol.readInt(data, Keys.LIST_ID)?.toInt() ?: 0,
      req = Protocol.readInt(data, Keys.REQ)?.toInt() ?: 0,
      spec = spec,
      from = watch,
      thumb = ArtSpec(
        width = Protocol.readInt(data, Keys.THUMB_W)?.toInt() ?: 0,
        height = Protocol.readInt(data, Keys.THUMB_H)?.toInt() ?: 0,
        format = spec.format,
      ),
    )
    return ReceiveResult.Ack
  }

  companion object {
    private const val TAG = "PebbleMedia"
  }
}
