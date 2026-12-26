// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** Phone-side helpers shared by every backend. */
object Phone {
  private const val TAG = "PebbleMedia"
  private const val DECODE_TARGET = 200 // >= 2x the largest watch cover (88): cheap, sharp enough
  private const val DECODE_TIMEOUT_MS = 8_000L

  fun adjustVolume(context: Context, up: Boolean): Boolean {
    val audio = context.getSystemService(AudioManager::class.java) ?: return false
    val direction = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
    return true
  }

  // Blocking reads run here, outside the caller's scope, so a caller can stop waiting.
  private val blockingIo = CoroutineScope(Dispatchers.IO + SupervisorJob())

  /**
   * Run a blocking [block] and give up after [timeoutMs]. withTimeoutOrNull alone cannot do
   * this: it only cancels at suspension points, and a blocking call (a provider's openFile
   * across processes, measured at 43.6 s on Ultrasonic 4.8.0 while it downloaded a cover)
   * has none. The abandoned call finishes on its IO thread and its result is dropped.
   */
  suspend fun <T> blockingWithTimeout(timeoutMs: Long, block: () -> T?): T? {
    val job = blockingIo.async { block() }
    return withTimeoutOrNull(timeoutMs) { job.await() } ?: run {
      job.cancel()
      null
    }
  }

  /** Decode a cover from a content/file URI the caller may read; null if it cannot. */
  suspend fun bitmapFromUri(context: Context, uri: Uri): Bitmap? = blockingWithTimeout(DECODE_TIMEOUT_MS) {
    runCatching {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
      val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
      context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }.onFailure { Log.w(TAG, "cover $uri unreadable: ${it.javaClass.simpleName}") }.getOrNull()
  }

  fun bitmapFromBytes(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
  }

  /** Largest power of two that keeps the short side >= DECODE_TARGET. */
  internal fun sampleSize(w: Int, h: Int): Int {
    var s = 1
    while (minOf(w, h) / (s * 2) >= DECODE_TARGET && s < 64) s *= 2
    return s
  }
}
