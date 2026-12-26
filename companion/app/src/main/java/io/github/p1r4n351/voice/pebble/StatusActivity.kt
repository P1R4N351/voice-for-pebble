// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import io.rebble.pebblekit2.client.DefaultPebbleAndroidAppPicker
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Diagnostic screen: is each end of the chain present, and does the player answer? */
class StatusActivity : Activity() {
  private val scope = MainScope()
  private lateinit var report: TextView
  private lateinit var bridgeState: TextView

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val pad = (16 * resources.displayMetrics.density).toInt()
    report = TextView(this).apply { textSize = 15f }
    val test = Button(this).apply {
      text = "Test player connection"
      setOnClickListener { runCheck() }
    }
    val column = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(pad, pad * 3, pad, pad)
      addView(report)
      addView(test)
      // The glasses bridge. Off by default and left off until asked: while it
      // is on, any app on this phone can read what is playing and drive
      // transport over loopback.
      addView(Switch(this@StatusActivity).apply {
        text = "Share now-playing with glasses apps (127.0.0.1:${MediaBridgeLogic.PORT})"
        isChecked = MediaBridgeController.isEnabled(this@StatusActivity)
        setOnCheckedChangeListener { _, checked ->
          val app = application as MediaPebbleApp
          MediaBridgeController.setEnabled(applicationContext, checked, app.bridgeHost)
          bridgeState.text = MediaBridgeController.statusLine(this@StatusActivity)
        }
      })
      bridgeState = TextView(this@StatusActivity).apply {
        textSize = 13f
        text = MediaBridgeController.statusLine(this@StatusActivity)
      }
      addView(bridgeState)
      (application as MediaPebbleApp).settingsShortcut()?.let { (label, intent) ->
        addView(Button(this@StatusActivity).apply {
          text = label
          setOnClickListener { startActivity(intent) }
        })
      }
    }
    setContentView(ScrollView(this).apply { addView(column) })
    runCheck()
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  private fun runCheck() {
    val app = application as MediaPebbleApp
    scope.launch {
      val picker = DefaultPebbleAndroidAppPicker.getInstance(this@StatusActivity)
      val head = listOf(
        "Watchapp: ${app.watchappUuid}",
        "Pebble apps: ${picker.getAllEligibleApps().ifEmpty { listOf("NONE") }.joinToString()}",
        "Selected: ${picker.getCurrentlySelectedApp() ?: "NONE"}",
      )
      report.text = head.joinToString("\n") + "\n\nConnecting..."
      val connected = app.backend.connect {}
      val body = if (connected) app.backend.statusLines() else listOf("Player: NOT reachable")
      report.text = (head + "" + body).joinToString("\n")
    }
  }
}
