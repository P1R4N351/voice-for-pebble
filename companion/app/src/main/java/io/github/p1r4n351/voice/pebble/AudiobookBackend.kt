// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.content.Context
import android.graphics.Bitmap
import android.util.Log

/** Which source the watch talks to. Pure, so the rule is testable off-device. */
object SourceSelector {
  data class Candidate(val name: String, val connected: Boolean, val playing: Boolean)

  /** A playing source wins (preferred first if both play); else the preferred; else the first. */
  fun pick(candidates: List<Candidate>, preferred: String?): Int? {
    val live = candidates.withIndex().filter { it.value.connected }
    if (live.isEmpty()) return null
    val playing = live.filter { it.value.playing }
    return (playing.firstOrNull { it.value.name == preferred } ?: playing.firstOrNull()
      ?: live.firstOrNull { it.value.name == preferred } ?: live.first()).index
  }

  /** The next connected source after [current], wrapping; [current] itself if it is alone. */
  fun next(candidates: List<Candidate>, current: Int): Int? {
    if (candidates.isEmpty()) return null
    for (step in 1..candidates.size) {
      val i = (current + step) % candidates.size
      if (candidates[i].connected) return i
    }
    return null
  }
}

/**
 * Voice and Audible behind one watchapp. Browse ids are tagged with their source so a row
 * browsed in one player can never be played in the other after a source switch.
 */
class AudiobookBackend(private val context: Context, private val sources: List<SessionBackend>) : PlayerBackend {
  private val prefs = context.getSharedPreferences("voice_pebble", Context.MODE_PRIVATE)
  private var lastTitleKey: String? = null

  override val rootTitle: String get() = active()?.profile?.name ?: "Voice"

  private fun candidates() = sources.map {
    SourceSelector.Candidate(it.profile.name, it.connected, it.isPlaying())
  }

  private fun active(): SessionBackend? =
    SourceSelector.pick(candidates(), prefs.getString(PREF_SOURCE, null))?.let { sources[it] }

  override suspend fun connect(onChange: () -> Unit): Boolean {
    var any = false
    for (s in sources) {
      any = s.connect(onChange) || any
    }
    return any
  }

  override fun release() = sources.forEach { it.release() }

  override fun nowPlaying(): NowPlaying? {
    val s = active() ?: return null
    if (s.mode == SessionBackend.Mode.BLIND) return blind(s)
    val snap = s.snapshot() ?: return null
    return AudiobookMapper.map(snap, s.profile.name, s.bookTitle)
  }

  // Buttons reach the player, but nothing comes back: say so, and say how to fix it.
  private fun blind(s: SessionBackend) = NowPlaying(s.profile.name, "Buttons only", "",
    NpState.NONE, 0, 0, loved = false, shuffle = false, repeatMode = 0,
    status = "Allow notification access for titles", source = s.profile.name)

  override fun artKey(): String? = active()?.artKey()

  override suspend fun artBitmap(): Bitmap? {
    val s = active() ?: return null
    // The book title rides along with cover changes: both follow the current item.
    val key = s.artKey()
    if (key != lastTitleKey) {
      lastTitleKey = key
      s.refreshBookTitle()
    }
    return s.artBitmap()
  }

  override suspend fun command(cmd: Int): Boolean {
    if (cmd == Cmd.VOL_UP || cmd == Cmd.VOL_DOWN) return Phone.adjustVolume(context, cmd == Cmd.VOL_UP)
    if (cmd == Cmd.SOURCE) return cycleSource()
    val s = active() ?: return false
    return s.transportCommand(cmd).also { if (!it) Log.w(TAG, "unsupported cmd $cmd on ${s.profile.name}") }
  }

  private fun cycleSource(): Boolean {
    val c = candidates()
    val current = SourceSelector.pick(c, prefs.getString(PREF_SOURCE, null)) ?: return false
    val next = SourceSelector.next(c, current) ?: return false
    prefs.edit().putString(PREF_SOURCE, sources[next].profile.name).apply()
    Log.i(TAG, "source -> ${sources[next].profile.name}")
    return true
  }

  override suspend fun children(parentId: String?): List<BrowseItem>? {
    val (s, id) = if (parentId == null) active() to null else route(parentId)
    s ?: return null
    return s.children(id)?.map { it.copy(mediaId = "${s.profile.tag}$SEP${it.mediaId}") }
  }

  override suspend fun play(item: BrowseItem): Boolean {
    val (s, id) = route(item.mediaId)
    return if (s == null || id == null) false else s.play(id)
  }

  override suspend fun itemBitmap(item: BrowseItem): Bitmap? {
    val (s, id) = route(item.mediaId)
    return if (s == null || id == null) null else s.itemBitmap(id)
  }

  override fun itemArtKey(item: BrowseItem): String? {
    val (s, id) = route(item.mediaId)
    return if (s == null || id == null) null else s.itemArtKey(id)
  }

  private fun route(tagged: String): Pair<SessionBackend?, String?> {
    val tag = tagged.substringBefore(SEP, "")
    return sources.firstOrNull { it.profile.tag == tag } to tagged.substringAfter(SEP, "").ifEmpty { null }
  }

  override suspend fun statusLines(): List<String> = sources.flatMap { s ->
    val head = "${s.profile.name}: " + when {
      !s.installed -> "NOT INSTALLED"
      s.connected -> "${s.mode}" + (s.lastError?.let { " ($it)" } ?: "")
      else -> "not connected (${s.lastError})"
    }
    if (!s.connected) listOf(head) else listOf(head, "  custom actions: ${s.customActions()}") +
      s.metadataDump() + listOf("  mapped: ${nowPlayingFor(s)}", "  cover: ${s.artKey() ?: "none"}")
  } + listOf("Active: ${active()?.profile?.name ?: "none"}")

  private fun nowPlayingFor(s: SessionBackend): String {
    val np = s.snapshot()?.let { AudiobookMapper.map(it, s.profile.name, s.bookTitle) } ?: return "?"
    val state = if (np.state == NpState.PLAYING) "playing" else "paused"
    return "'${np.title}' / '${np.album}' / '${np.artist}' $state ${np.positionSec}/${np.durationSec}s"
  }

  companion object {
    private const val TAG = "VoicePebble"
    private const val PREF_SOURCE = "source"
    private const val SEP = '\u001F'
  }
}
