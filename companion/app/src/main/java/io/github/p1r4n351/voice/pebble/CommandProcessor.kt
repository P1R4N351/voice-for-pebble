// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.rebble.pebblekit2.common.model.WatchIdentifier
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One per process (owned by [MediaPebbleApp]): the watch's list ids must resolve the same way
 * whichever entry point delivered the command. Commands run one at a time, in arrival order,
 * on the main thread. Cover art is sent by its own job so commands can interleave with chunks.
 */
class CommandProcessor(context: Context, private val backend: PlayerBackend, appUuid: UUID) {
  private val scope = MainScope()
  private val link = WatchLink(context, appUuid)
  private val registry = ListRegistry()
  private val handleLock = Mutex()
  private var watch: WatchIdentifier? = null
  private var pushJob: Job? = null
  private var artJob: Job? = null
  private var artSpec: ArtSpec? = null
  private var artKey: String? = null
  private var artRetries = 0
  private var artShown: Long? = null
  private var thumbSpec: ArtSpec? = null
  private val thumbLock = Mutex()
  private val thumbCache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > THUMB_CACHE
  }

  fun submit(
    cmd: Int,
    arg: Int,
    listId: Int,
    req: Int,
    spec: ArtSpec?,
    from: WatchIdentifier?,
    thumb: ArtSpec? = null,
  ) {
    if (from != null) watch = from
    if (cmd == Cmd.THUMBS) {
      // Own lock: fetching covers must never hold up a button press.
      scope.launch { thumbLock.withLock { sendThumbs(listId, arg) } }
      return
    }
    scope.launch { handleLock.withLock { handle(cmd, arg, listId, req, spec, thumb) } }
  }

  /** Debug/test path: open the watchapp, which then sends its own HELLO. */
  fun startWatchapp() {
    scope.launch { Log.i(TAG, "start watchapp -> ${link.startApp()}") }
  }

  fun release() {
    pushJob?.cancel()
    artJob?.cancel()
    backend.release()
  }

  private suspend fun handle(cmd: Int, arg: Int, listId: Int, req: Int, spec: ArtSpec?, thumb: ArtSpec?) {
    Log.i(TAG, "cmd=$cmd arg=$arg list=$listId req=$req")
    if (cmd == Cmd.HELLO) {
      // A fresh watchapp shows no cover: forget what was sent to the previous instance.
      artSpec = spec?.takeIf { it.valid }
      thumbSpec = thumb?.takeIf { it.valid && ArtEncoder.rowBytes(it.width, it.format) * it.height <= Limits.THUMB_MAX_BYTES }
      if (thumbSpec == null) thumbCache.clear()
      artKey = null
      artShown = null
    }
    if (!backend.connect(::schedulePush)) {
      link.send(watch, Protocol.nowPlaying(unreachable()))
      if (req != 0) link.send(watch, Protocol.listHeader(ERROR_LIST, req, "Unavailable", 0))
      return
    }
    val ok = dispatch(cmd, arg, listId, req)
    Log.i(TAG, "cmd=$cmd req=$req result=$ok")
    if (!ok) {
      link.send(watch, Protocol.status("Player refused that"))
    } else if (cmd in PUSH_AFTER) {
      pushNowPlaying()
    }
  }

  private suspend fun dispatch(cmd: Int, arg: Int, listId: Int, req: Int): Boolean = when (cmd) {
    Cmd.HELLO -> true
    Cmd.BROWSE_ROOT -> sendList(null, backend.rootTitle, req)
    Cmd.OPEN -> open(listId, arg, req)
    Cmd.PLAY_ITEM -> playItem(listId, arg)
    else -> backend.command(cmd)
  }

  private suspend fun open(listId: Int, index: Int, req: Int): Boolean {
    val item = registry.item(listId, index)
    if (item == null) {
      link.send(watch, Protocol.listHeader(ERROR_LIST, req, "List expired", 0))
      return false
    }
    return sendList(item.mediaId, item.label, req)
  }

  private suspend fun sendList(parentId: String?, title: String, req: Int): Boolean {
    val items = backend.children(parentId)
    if (items == null) {
      link.send(watch, Protocol.listHeader(ERROR_LIST, req, "Browse failed", 0))
      return false
    }
    val id = registry.register(items)
    val shown = items.take(Limits.MAX_ITEMS)
    val label = if (items.size > shown.size) "$title (${shown.size}+)" else title
    Log.i(TAG, "list $id req=$req '$label': ${shown.size} of ${items.size} -> " +
      shown.take(LOG_ITEMS).joinToString {
        "${it.label}[${if (it.browsable) "b" else ""}${if (it.playable) "p" else ""}]" +
          "{${it.mediaId.substringBefore('|').take(LOG_ID_CHARS)}}"
      })
    if (!link.send(watch, Protocol.listHeader(id, req, label, shown.size))) return false
    shown.forEachIndexed { i, item ->
      if (!link.send(watch, Protocol.listItem(id, i, item))) return false
    }
    return true
  }

  private suspend fun playItem(listId: Int, index: Int): Boolean {
    val item = registry.item(listId, index) ?: return false
    Log.i(TAG, "play '${item.label}'")
    return backend.play(item)
  }

  private suspend fun sendThumbs(listId: Int, start: Int) {
    val spec = thumbSpec
    val started = SystemClock.elapsedRealtime()
    var sent = 0
    for (i in start until start + Limits.THUMB_BATCH) {
      val item = registry.item(listId, i) ?: continue
      val data = if (spec == null) null else thumbBytes(item, spec)
      val msg = if (data == null || spec == null) Protocol.thumbNone(listId, i) else Protocol.thumb(listId, i, spec, data)
      if (!link.send(watch, msg)) return
      if (data != null) sent++
    }
    Log.i(TAG, "thumbs list=$listId from=$start: $sent covers, ${SystemClock.elapsedRealtime() - started} ms")
  }

  private suspend fun thumbBytes(item: BrowseItem, spec: ArtSpec): ByteArray? {
    val key = backend.itemArtKey(item)
    if (key == null) {
      Log.i(TAG, "thumb '${item.label.take(LOG_ID_CHARS)}': player offers no cover")
      return null
    }
    val cacheKey = "${spec.width}x${spec.height}/${spec.format}|$key"
    thumbCache[cacheKey]?.let { return it }
    val started = SystemClock.elapsedRealtime()
    val bitmap = backend.itemBitmap(item)
    if (bitmap == null) {
      Log.i(TAG, "thumb '${item.label.take(LOG_ID_CHARS)}': cover unreadable (${key.take(LOG_ID_CHARS)})")
      return null
    }
    val data = withContext(Dispatchers.Default) { ArtRenderer.render(bitmap, spec).data }
    thumbCache[cacheKey] = data
    Log.i(TAG, "thumb '${item.label.take(LOG_ID_CHARS)}': ${bitmap.width}x${bitmap.height} -> " +
      "${data.size} B in ${SystemClock.elapsedRealtime() - started} ms")
    return data
  }

  private fun unreachable() = NowPlaying(backend.rootTitle, "Not reachable on this phone", "",
    NpState.NONE, 0, 0, loved = false, shuffle = false, repeatMode = 0,
    status = "Is the player installed?")

  private fun schedulePush() {
    pushJob?.cancel()
    pushJob = scope.launch {
      delay(PUSH_DEBOUNCE_MS)
      pushNowPlaying()
    }
  }

  private suspend fun pushNowPlaying() {
    val np = backend.nowPlaying() ?: return
    Log.i(TAG, "push np '${np.title}' state=${np.state} pos=${np.positionSec}/${np.durationSec} " +
      "loved=${np.loved} repeat=${np.repeatMode} shuffle=${np.shuffle} source=${np.source}")
    link.send(watch, Protocol.nowPlaying(np))
    updateArt()
  }

  private fun updateArt() {
    val spec = artSpec ?: return
    val key = backend.artKey()
    // Same cover: already on the watch, or its transfer is still running. Restarting an
    // in-flight transfer on every player event could starve it forever.
    if (key == artKey && (artShown != null || artJob?.isActive == true)) return
    if (key != artKey) artRetries = 0
    artKey = key
    artJob?.cancel()
    artJob = scope.launch { sendArt(key, spec) }
  }

  private suspend fun sendArt(key: String?, spec: ArtSpec) {
    val started = SystemClock.elapsedRealtime()
    val bitmap = if (key == null) null else backend.artBitmap()
    if (bitmap == null) {
      if (key != null && artRetries < ART_RETRIES) {
        // e.g. Ultrasonic fetches a cover on first request: try again shortly.
        artRetries++
        artKey = null
        delay(ART_RETRY_MS)
        updateArt()
        return
      }
      if (artShown != NO_ART && link.send(watch, Protocol.artNone(NONE_HEADER_ID))) artShown = NO_ART
      Log.i(TAG, "art none (key=${key?.take(LOG_ID_CHARS)})")
      return
    }
    val art = withContext(Dispatchers.Default) { ArtRenderer.render(bitmap, spec) }
    if (art.id == artShown) return
    val chunks = Protocol.artChunks(art.id, art.data)
    artShown = null
    if (!link.send(watch, Protocol.artHeader(art.id, spec, art.data.size))) return
    for (chunk in chunks) {
      if (!link.send(watch, chunk)) return
    }
    artShown = art.id
    Log.i(TAG, "art sent id=${art.id} ${spec.width}x${spec.height} fmt=${spec.format} " +
      "${art.data.size} B in ${chunks.size} chunks, ${SystemClock.elapsedRealtime() - started} ms")
  }

  companion object {
    private const val TAG = "PebbleMedia"
    private const val PUSH_DEBOUNCE_MS = 250L
    private const val LOG_ITEMS = 6
    private const val LOG_ID_CHARS = 24
    private const val ART_RETRIES = 3
    private const val ART_RETRY_MS = 2_000L
    private const val NO_ART = 0L
    private const val NONE_HEADER_ID = 1L
    private const val THUMB_CACHE = 128
    // Error headers need a non-zero id: the watch treats list id 0 as "no list".
    private const val ERROR_LIST = 0xFFFF
    private val PUSH_AFTER = setOf(Cmd.HELLO, Cmd.LOVE, Cmd.REPEAT, Cmd.SOURCE)
  }
}
