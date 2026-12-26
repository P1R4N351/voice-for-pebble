// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One audiobook player, reached in the best of three ways it allows:
 *  - BROWSER: the framework MediaBrowser, as Android Auto uses it (Voice). Full control,
 *    covers, and the player's own library tree.
 *  - SESSION: the player's session from MediaSessionManager, which needs this app's
 *    notification-listener access (Audible, which refuses unlisted browsers). Full control
 *    and covers; the browse list is the session queue (Audible: chapters).
 *  - BLIND: media-button intents to the player's exported receiver. Transport only.
 * Covers come from session metadata as bitmaps, which a third party can read even where the
 * cover URI (Voice's FileProvider) is granted only to system UI, Android Auto and Wear.
 * Main thread only.
 */
class SessionBackend(private val context: Context, val profile: Profile) {
  enum class Mode { NONE, BROWSER, SESSION, BLIND }

  var mode: Mode = Mode.NONE
    private set
  private var browserRefused = false
  private val handler = Handler(Looper.getMainLooper())
  private var browser: MediaBrowser? = null
  private var controller: MediaController? = null
  private var onChange: (() -> Unit)? = null
  private val icons = HashMap<String, Pair<Bitmap?, String?>>()
  var lastError: String? = null
    private set
  var bookTitle: String? = null
    private set

  private val callback = object : MediaController.Callback() {
    override fun onMetadataChanged(metadata: MediaMetadata?) = onChange?.invoke() ?: Unit
    override fun onPlaybackStateChanged(state: PlaybackState?) = onChange?.invoke() ?: Unit
    override fun onSessionDestroyed() {
      Log.i(TAG, "${profile.name} session destroyed")
      dropConnection()
      onChange?.invoke()
    }
  }

  val installed: Boolean
    get() = runCatching { context.packageManager.getPackageInfo(profile.pkg, 0) }.isSuccess

  /** Commandable at all: blind mode counts, since its buttons still work. */
  val connected: Boolean
    get() = when (mode) {
      Mode.BROWSER -> controller != null && browser?.isConnected == true
      Mode.SESSION -> controller != null
      Mode.BLIND -> true
      Mode.NONE -> false
    }

  suspend fun connect(onChange: () -> Unit): Boolean {
    this.onChange = onChange
    if (connected && mode != Mode.BLIND) return true
    if (!installed) {
      lastError = "not installed"
      mode = Mode.NONE
      return false
    }
    dropConnection()
    mode = Mode.NONE
    if (!browserRefused) {
      val ok = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { connectOnce() } ?: false
      if (ok) mode = Mode.BROWSER
      if (!ok && lastError == null) lastError = "no answer in ${CONNECT_TIMEOUT_MS / 1000} s"
      if (!ok) dropConnection()
    }
    if (mode == Mode.NONE) connectSession()
    if (mode == Mode.NONE && profile.mediaButtonReceiver != null) mode = Mode.BLIND
    Log.i(TAG, "${profile.name} connect -> $mode (${lastError ?: "ok"})")
    return connected
  }

  private fun connectSession() {
    val msm = context.getSystemService(MediaSessionManager::class.java) ?: return
    val listener = ComponentName(context, MediaAccessListener::class.java)
    val found = try {
      msm.getActiveSessions(listener).firstOrNull { it.packageName == profile.pkg }
    } catch (e: SecurityException) {
      lastError = "needs notification access for ${context.packageName}"
      return
    }
    if (found == null) {
      lastError = "no active ${profile.name} session"
      return
    }
    found.registerCallback(callback, handler)
    controller = found
    mode = Mode.SESSION
    lastError = null
  }

  private suspend fun connectOnce(): Boolean = suspendCancellableCoroutine { cont ->
    lateinit var b: MediaBrowser
    val cb = object : MediaBrowser.ConnectionCallback() {
      override fun onConnected() {
        runCatching {
          controller = MediaController(context, b.sessionToken).also { it.registerCallback(callback, handler) }
        }.onFailure { lastError = "no session token: ${it.javaClass.simpleName}" }
        lastError = if (controller != null) null else lastError
        if (cont.isActive) cont.resume(controller != null)
      }

      override fun onConnectionFailed() {
        // A refusal is the player's allowlist, not a transient fault: don't ask again.
        browserRefused = true
        lastError = "browser refused by ${profile.name}"
        if (cont.isActive) cont.resume(false)
      }

      override fun onConnectionSuspended() {
        lastError = "suspended"
        controller?.unregisterCallback(callback)
        controller = null
      }
    }
    b = MediaBrowser(context, ComponentName(profile.pkg, profile.service), cb, null)
    browser = b
    b.connect()
  }

  private fun dropConnection() {
    controller?.unregisterCallback(callback)
    controller = null
    browser?.disconnect()
    browser = null
  }

  fun release() {
    dropConnection()
    onChange = null
  }

  fun playbackState(): Int = controller?.playbackState?.state ?: PlaybackState.STATE_NONE

  fun snapshot(): SessionSnapshot? {
    val c = controller ?: return null
    val md = c.metadata
    val ps = c.playbackState
    fun s(key: String) = md?.getString(key)
    return SessionSnapshot(
      hasMetadata = md != null && md.size() > 0,
      title = s(MediaMetadata.METADATA_KEY_TITLE),
      album = s(MediaMetadata.METADATA_KEY_ALBUM),
      artist = s(MediaMetadata.METADATA_KEY_ARTIST),
      author = s(MediaMetadata.METADATA_KEY_AUTHOR),
      displayTitle = s(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
      displaySubtitle = s(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
      displayDescription = s(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION),
      state = ps?.state ?: PlaybackState.STATE_NONE,
      positionMs = position(ps),
      durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
    )
  }

  /** The reported position advanced by elapsed time while playing. */
  private fun position(ps: PlaybackState?): Long {
    if (ps == null) return 0L
    if (ps.state != PlaybackState.STATE_PLAYING) return ps.position
    val elapsed = SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime
    return ps.position + (elapsed * ps.playbackSpeed).toLong()
  }

  /** Every metadata key present, for the status screen: players spell fields differently. */
  fun metadataDump(): List<String> {
    val md = controller?.metadata ?: return listOf("(no metadata)")
    return md.keySet().sorted().map { key ->
      val bmp = md.getBitmap(key)
      val text = md.getText(key)?.toString()
      val value = when {
        bmp != null -> "bitmap ${bmp.width}x${bmp.height}"
        text != null -> text.take(DUMP_CHARS)
        else -> md.getLong(key).toString()
      }
      "  ${key.substringAfterLast('.')}=$value"
    }
  }

  fun customActions(): List<String> =
    controller?.playbackState?.customActions?.map { "${it.action} (${it.name})" }.orEmpty()

  fun artKey(): String? {
    val md = controller?.metadata ?: return null
    val bmp = coverBitmap(md)
    val uri = coverUri(md)
    if (bmp == null && uri == null) return null
    val item = md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
      ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: md.getString(MediaMetadata.METADATA_KEY_TITLE)
    return "${profile.tag}|$item|${bmp?.let { "${it.width}x${it.height}" } ?: uri}"
  }

  suspend fun artBitmap(): Bitmap? {
    val md = controller?.metadata ?: return null
    return coverBitmap(md) ?: coverUri(md)?.let { Phone.bitmapFromUri(context, android.net.Uri.parse(it)) }
  }

  private fun coverBitmap(md: MediaMetadata): Bitmap? =
    md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
      ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
      ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

  private fun coverUri(md: MediaMetadata): String? =
    md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
      ?: md.getString(MediaMetadata.METADATA_KEY_ART_URI)
      ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)

  fun transport(): MediaController.TransportControls? = controller?.transportControls

  /** A watch transport command, in whatever way this player is reachable. */
  fun transportCommand(cmd: Int): Boolean {
    if (mode == Mode.BLIND) return mediaButton(cmd)
    val t = transport() ?: return false
    when (cmd) {
      Cmd.PLAY_PAUSE -> if (isPlaying()) t.pause() else t.play()
      Cmd.SKIP_BACK -> t.rewind()
      Cmd.SKIP_FWD -> t.fastForward()
      Cmd.CHAPTER_PREV, Cmd.PREV -> profile.chapterPrev(t)
      Cmd.CHAPTER_NEXT, Cmd.NEXT -> profile.chapterNext(t)
      else -> return false
    }
    return true
  }

  private fun mediaButton(cmd: Int): Boolean {
    val receiver = profile.mediaButtonReceiver ?: return false
    val code = when (cmd) {
      Cmd.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
      Cmd.SKIP_BACK -> KeyEvent.KEYCODE_MEDIA_REWIND
      Cmd.SKIP_FWD -> KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
      Cmd.CHAPTER_PREV, Cmd.PREV -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
      Cmd.CHAPTER_NEXT, Cmd.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
      else -> return false
    }
    for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
      context.sendBroadcast(
        Intent(Intent.ACTION_MEDIA_BUTTON)
          .setComponent(ComponentName(profile.pkg, receiver))
          .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(action, code)),
      )
    }
    Log.i(TAG, "${profile.name} media button $code (blind)")
    return true
  }

  fun isPlaying(): Boolean = AudiobookMapper.isActive(playbackState())

  /** Children of [parentId], or of the root when null; null on failure or timeout. */
  suspend fun children(parentId: String?): List<BrowseItem>? {
    if (mode == Mode.SESSION) return if (parentId == null) queueItems() else null
    val b = browser?.takeIf { it.isConnected } ?: return null
    val parent = parentId ?: b.root
    return withTimeoutOrNull(BROWSE_TIMEOUT_MS) {
      suspendCancellableCoroutine { cont ->
        val sub = object : MediaBrowser.SubscriptionCallback() {
          override fun onChildrenLoaded(id: String, children: List<MediaBrowser.MediaItem>) {
            b.unsubscribe(id, this)
            if (cont.isActive) cont.resume(children.map(::toItem))
          }

          override fun onError(id: String) {
            b.unsubscribe(id, this)
            if (cont.isActive) cont.resume(null)
          }
        }
        b.subscribe(parent, sub)
        cont.invokeOnCancellation { handler.post { runCatching { b.unsubscribe(parent, sub) } } }
      }
    }
  }

  /** The session queue as a playable list (Audible: its chapters). */
  private fun queueItems(): List<BrowseItem>? {
    val queue = controller?.queue ?: return null
    if (icons.size + queue.size > MAX_ICONS) icons.clear()
    return queue.map { q ->
      val id = QUEUE_PREFIX + q.queueId
      icons[id] = q.description.iconBitmap to q.description.iconUri?.toString()
      BrowseItem(id, q.description.title?.toString() ?: "(untitled)",
        q.description.subtitle?.toString().orEmpty(), browsable = false, playable = true)
    }
  }

  fun play(mediaId: String): Boolean {
    val t = transport() ?: return false
    if (mediaId.startsWith(QUEUE_PREFIX)) {
      t.skipToQueueItem(mediaId.removePrefix(QUEUE_PREFIX).toLongOrNull() ?: return false)
    } else {
      t.playFromMediaId(mediaId, null)
    }
    return true
  }

  private fun toItem(m: MediaBrowser.MediaItem): BrowseItem {
    val d = m.description
    val id = m.mediaId ?: ""
    if (icons.size >= MAX_ICONS) icons.clear()
    icons[id] = d.iconBitmap to d.iconUri?.toString()
    return BrowseItem(
      mediaId = id,
      label = d.title?.toString()?.takeIf { it.isNotBlank() } ?: "(untitled)",
      sub = d.subtitle?.toString().orEmpty(),
      browsable = m.isBrowsable,
      playable = m.isPlayable,
    )
  }

  /** Row cover: the bitmap the player put on the row, else its icon URI if readable. */
  suspend fun itemBitmap(mediaId: String): Bitmap? {
    val (bmp, uri) = icons[mediaId] ?: return null
    return bmp ?: uri?.let { Phone.bitmapFromUri(context, android.net.Uri.parse(it)) }
  }

  fun itemArtKey(mediaId: String): String? {
    val (bmp, uri) = icons[mediaId] ?: return null
    return if (bmp != null) "${profile.tag}|row|$mediaId" else uri
  }

  /** Voice's current item names only the chapter; its root list is most-recent-first. */
  suspend fun refreshBookTitle() {
    if (!profile.bookTitleFromRoot) return
    bookTitle = children(null)?.firstOrNull()?.label
  }

  companion object {
    private const val TAG = "VoicePebble"
    private const val CONNECT_TIMEOUT_MS = 15_000L
    private const val BROWSE_TIMEOUT_MS = 20_000L
    private const val DUMP_CHARS = 60
    private const val MAX_ICONS = 256
    private const val QUEUE_PREFIX = "q:"
  }
}
