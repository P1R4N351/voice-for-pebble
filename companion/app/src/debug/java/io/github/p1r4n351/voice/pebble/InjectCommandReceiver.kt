// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * DEBUG BUILDS ONLY. Feeds a watch command into the same CommandProcessor the watch uses,
 * so every phone-side path can be exercised on hardware from adb:
 *   adb shell am broadcast -n <pkg>/io.github.p1r4n351.voice.pebble.InjectCommandReceiver \
 *     --ei cmd 10 --ei req 5 [--ei art_w 88 --ei art_h 88 --ei art_fmt 2]
 * Guarded by android.permission.DUMP in the debug manifest: adb's shell holds it, apps do not.
 */
class InjectCommandReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val app = context.applicationContext as MediaPebbleApp
    if (intent.getBooleanExtra("dump", false)) {
      dump(app)
      return
    }
    if (intent.getBooleanExtra("start_watchapp", false)) {
      app.processor.startWatchapp()
      return
    }
    val cmd = intent.getIntExtra("cmd", -1)
    if (cmd < 0) {
      Log.w(TAG, "inject: missing --ei cmd (or --ez dump true)")
      return
    }
    Log.i(TAG, "inject cmd=$cmd")
    app.processor.submit(
      cmd = cmd,
      arg = intent.getIntExtra("arg", 0),
      listId = intent.getIntExtra("list", 0),
      req = intent.getIntExtra("req", 0),
      spec = ArtSpec(
        width = intent.getIntExtra("art_w", 0),
        height = intent.getIntExtra("art_h", 0),
        format = intent.getIntExtra("art_fmt", ArtFmt.NONE),
      ),
      from = null,
      thumb = ArtSpec(
        width = intent.getIntExtra("thumb_w", 0),
        height = intent.getIntExtra("thumb_h", 0),
        format = intent.getIntExtra("art_fmt", ArtFmt.NONE),
      ),
    )
  }

  /** Log the status screen's lines without opening any UI; goAsync keeps us unfrozen. */
  private fun dump(app: MediaPebbleApp) {
    val pending = goAsync()
    MainScope().launch {
      try {
        withTimeoutOrNull(DUMP_TIMEOUT_MS) {
          val ok = app.backend.connect {}
          Log.i(TAG, "dump: connect=$ok")
          app.backend.statusLines().forEach { Log.i(TAG, "dump: $it") }
        } ?: Log.w(TAG, "dump: timed out after $DUMP_TIMEOUT_MS ms")
      } finally {
        pending.finish()
      }
    }
  }

  companion object {
    private const val TAG = "PebbleMedia"
    // Under the ~10 s a background receiver may hold goAsync.
    private const val DUMP_TIMEOUT_MS = 9_000L
  }
}
