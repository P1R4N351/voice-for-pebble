// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.content.Context
import android.util.Log
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.TransmissionResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serialised AppMessage sender. The watch inbox takes one message at a time, so every send
 * waits for the previous one's result; list items and art chunks arrive in order.
 */
class WatchLink(context: Context, private val appUuid: UUID) : AutoCloseable {
  private val sender = DefaultPebbleSender(context)
  private val lock = Mutex()

  suspend fun send(watch: WatchIdentifier?, data: PebbleDictionary): Boolean = lock.withLock {
    val results = sender.sendDataToPebble(appUuid, data, watch?.let { listOf(it) })
    if (results == null) {
      Log.w(TAG, "Pebble app unreachable (not installed, or not selected)")
      return@withLock false
    }
    val failures = results.filterValues { it != TransmissionResult.Success }
    failures.forEach { (w, r) -> Log.w(TAG, "send to ${w.value}: $r") }
    results.isNotEmpty() && failures.isEmpty()
  }

  /** Open this watchapp on every connected watch (PebbleKit needs no permission for it). */
  suspend fun startApp(): Boolean = lock.withLock {
    val results = sender.startAppOnTheWatch(appUuid) ?: return@withLock false
    results.forEach { (w, r) -> Log.i(TAG, "start on ${w.value}: $r") }
    results.isNotEmpty() && results.values.all { it == TransmissionResult.Success }
  }

  override fun close() = sender.close()

  companion object {
    private const val TAG = "WatchLink"
  }
}
