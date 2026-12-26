// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem

/** AppMessage keys. Must equal every watch variant's package.json (ContractMatchesWatchappTest). */
object Keys {
  const val CMD = 1
  const val ARG = 2
  const val LIST_ID = 3
  const val REQ = 4
  const val NP_TITLE = 10
  const val NP_ARTIST = 11
  const val NP_ALBUM = 12
  const val NP_STATE = 13
  const val NP_POS = 14
  const val NP_DUR = 15
  const val NP_FLAGS = 16
  const val STATUS = 17
  const val SOURCE = 18
  const val LIST_TITLE = 20
  const val LIST_COUNT = 21
  const val ITEM_INDEX = 22
  const val ITEM_LABEL = 23
  const val ITEM_SUB = 24
  const val ITEM_FLAGS = 25
  const val ART_ID = 30
  const val ART_W = 31
  const val ART_H = 32
  const val ART_FMT = 33
  const val ART_OFFSET = 34
  const val ART_DATA = 35
  const val ART_TOTAL = 36
  const val THUMB_LIST = 40
  const val THUMB_INDEX = 41
  const val THUMB_W = 42
  const val THUMB_H = 43

  val ALL: Map<String, Int> = mapOf(
    "CMD" to CMD, "ARG" to ARG, "LIST_ID" to LIST_ID, "REQ" to REQ,
    "NP_TITLE" to NP_TITLE, "NP_ARTIST" to NP_ARTIST, "NP_ALBUM" to NP_ALBUM,
    "NP_STATE" to NP_STATE, "NP_POS" to NP_POS, "NP_DUR" to NP_DUR, "NP_FLAGS" to NP_FLAGS,
    "STATUS" to STATUS, "SOURCE" to SOURCE, "LIST_TITLE" to LIST_TITLE, "LIST_COUNT" to LIST_COUNT,
    "ITEM_INDEX" to ITEM_INDEX, "ITEM_LABEL" to ITEM_LABEL, "ITEM_SUB" to ITEM_SUB,
    "ITEM_FLAGS" to ITEM_FLAGS, "ART_ID" to ART_ID, "ART_W" to ART_W, "ART_H" to ART_H,
    "ART_FMT" to ART_FMT, "ART_OFFSET" to ART_OFFSET, "ART_DATA" to ART_DATA,
    "ART_TOTAL" to ART_TOTAL, "THUMB_LIST" to THUMB_LIST, "THUMB_INDEX" to THUMB_INDEX,
    "THUMB_W" to THUMB_W, "THUMB_H" to THUMB_H,
  )
}

object Cmd {
  const val HELLO = 1
  const val PLAY_PAUSE = 2
  const val NEXT = 3
  const val PREV = 4
  const val LOVE = 5
  const val SHUFFLE = 6
  const val REPEAT = 7
  const val VOL_UP = 8
  const val VOL_DOWN = 9
  const val BROWSE_ROOT = 10
  const val OPEN = 11
  const val PLAY_ITEM = 12
  const val SKIP_BACK = 13
  const val SKIP_FWD = 14
  const val CHAPTER_PREV = 15
  const val CHAPTER_NEXT = 16
  const val SOURCE = 17
  const val THUMBS = 18
}

object NpState {
  const val NONE = 0
  const val PAUSED = 1
  const val PLAYING = 2
  const val BUFFERING = 3
  const val ENDED = 4
}

object ArtFmt {
  const val NONE = 0
  const val ONE_BIT = 1
  const val EIGHT_BIT = 2
}

/** Byte budgets = watch buffer size - 1 (NUL). Mirrors watch/core/protocol.h. */
object Limits {
  const val NP_TITLE = 63
  const val NP_LINE = 47
  const val STATUS = 63
  const val SOURCE = 15
  const val ITEM_LABEL = 39
  const val ITEM_SUB = 31
  const val LIST_TITLE = 31
  const val MAX_ITEMS = 40
  const val ART_CHUNK_MAX = 1000
  const val ART_MAX_SIDE = 100
  const val INBOX_SIZE = 1280
  const val THUMB_BATCH = 4
  const val THUMB_MAX_BYTES = 900
}

data class NowPlaying(
  val title: String,
  val artist: String,
  val album: String,
  val state: Int,
  val positionSec: Long,
  val durationSec: Long,
  val loved: Boolean,
  val shuffle: Boolean,
  val repeatMode: Int,
  val status: String,
  val source: String = "",
)

data class BrowseItem(
  val mediaId: String,
  val label: String,
  val sub: String,
  val browsable: Boolean,
  val playable: Boolean,
)

/** What a watch asked for in HELLO. */
data class ArtSpec(val width: Int, val height: Int, val format: Int) {
  val valid: Boolean
    get() = width in 1..Limits.ART_MAX_SIDE && height in 1..Limits.ART_MAX_SIDE &&
      (format == ArtFmt.ONE_BIT || format == ArtFmt.EIGHT_BIT)
}

object Protocol {
  private const val FLAG_LOVED = 0x01
  private const val FLAG_SHUFFLE = 0x02
  private const val REPEAT_SHIFT = 2
  private const val ITEM_BROWSABLE = 0x01
  private const val ITEM_PLAYABLE = 0x02
  private const val U32_MAX = 0xFFFF_FFFFL

  /** Longest prefix of [s] whose UTF-8 encoding fits [maxBytes]; never splits a code point. */
  fun utf8Truncate(s: String, maxBytes: Int): String {
    require(maxBytes >= 0) { "maxBytes must be >= 0" }
    var bytes = 0
    var end = 0
    while (end < s.length) {
      val cp = s.codePointAt(end)
      val width = utf8Width(cp)
      if (bytes + width > maxBytes) break
      bytes += width
      end += Character.charCount(cp)
    }
    return s.substring(0, end)
  }

  private fun utf8Width(cp: Int): Int = when {
    cp < 0x80 -> 1
    cp < 0x800 -> 2
    cp < 0x10000 -> 3
    else -> 4
  }

  private fun text(s: String, max: Int) = PebbleDictionaryItem.Text(utf8Truncate(s, max))

  private fun u8(v: Int) = PebbleDictionaryItem.UInt8(v.coerceIn(0, 255).toUByte())

  private fun u16(v: Int) = PebbleDictionaryItem.UInt16(v.coerceIn(0, 0xFFFF).toUShort())

  private fun u32(v: Long) = PebbleDictionaryItem.UInt32(v.coerceIn(0, U32_MAX).toUInt())

  fun flags(np: NowPlaying): Int {
    val repeat = np.repeatMode.coerceIn(0, 2) shl REPEAT_SHIFT
    return (if (np.loved) FLAG_LOVED else 0) or (if (np.shuffle) FLAG_SHUFFLE else 0) or repeat
  }

  fun nowPlaying(np: NowPlaying): PebbleDictionary = buildMap {
    put(Keys.NP_TITLE.toUInt(), text(np.title, Limits.NP_TITLE))
    put(Keys.NP_ARTIST.toUInt(), text(np.artist, Limits.NP_LINE))
    put(Keys.NP_ALBUM.toUInt(), text(np.album, Limits.NP_LINE))
    put(Keys.NP_STATE.toUInt(), u8(np.state))
    put(Keys.NP_POS.toUInt(), u32(np.positionSec))
    put(Keys.NP_DUR.toUInt(), u32(np.durationSec))
    put(Keys.NP_FLAGS.toUInt(), u8(flags(np)))
    put(Keys.STATUS.toUInt(), text(np.status, Limits.STATUS))
    if (np.source.isNotEmpty()) put(Keys.SOURCE.toUInt(), text(np.source, Limits.SOURCE))
  }

  fun status(message: String): PebbleDictionary =
    mapOf(Keys.STATUS.toUInt() to text(message, Limits.STATUS))

  fun listHeader(listId: Int, req: Int, title: String, count: Int): PebbleDictionary = mapOf(
    Keys.LIST_ID.toUInt() to u16(listId),
    Keys.REQ.toUInt() to u8(req),
    Keys.LIST_TITLE.toUInt() to text(title, Limits.LIST_TITLE),
    Keys.LIST_COUNT.toUInt() to u16(count.coerceAtMost(Limits.MAX_ITEMS)),
  )

  fun listItem(listId: Int, index: Int, item: BrowseItem): PebbleDictionary {
    val itemFlags = (if (item.browsable) ITEM_BROWSABLE else 0) or
      (if (item.playable) ITEM_PLAYABLE else 0)
    return mapOf(
      Keys.LIST_ID.toUInt() to u16(listId),
      Keys.ITEM_INDEX.toUInt() to u16(index),
      Keys.ITEM_LABEL.toUInt() to text(item.label, Limits.ITEM_LABEL),
      Keys.ITEM_SUB.toUInt() to text(item.sub, Limits.ITEM_SUB),
      Keys.ITEM_FLAGS.toUInt() to u8(itemFlags),
    )
  }

  fun artNone(artId: Long): PebbleDictionary = mapOf(
    Keys.ART_ID.toUInt() to u32(artId),
    Keys.ART_FMT.toUInt() to u8(ArtFmt.NONE),
  )

  fun artHeader(artId: Long, spec: ArtSpec, total: Int): PebbleDictionary = mapOf(
    Keys.ART_ID.toUInt() to u32(artId),
    Keys.ART_FMT.toUInt() to u8(spec.format),
    Keys.ART_W.toUInt() to u8(spec.width),
    Keys.ART_H.toUInt() to u8(spec.height),
    Keys.ART_TOTAL.toUInt() to u16(total),
  )

  /** The encoded image split into ART_CHUNK_MAX-byte chunk messages, in offset order. */
  fun artChunks(artId: Long, data: ByteArray): List<PebbleDictionary> =
    (data.indices step Limits.ART_CHUNK_MAX).map { off ->
      mapOf(
        Keys.ART_ID.toUInt() to u32(artId),
        Keys.ART_OFFSET.toUInt() to u16(off),
        Keys.ART_DATA.toUInt() to PebbleDictionaryItem.Bytes(
          data.copyOfRange(off, minOf(off + Limits.ART_CHUNK_MAX, data.size)),
        ),
      )
    }

  /** One browse-row thumbnail, whole, in a single message. */
  fun thumb(listId: Int, index: Int, spec: ArtSpec, data: ByteArray): PebbleDictionary {
    require(data.size <= Limits.THUMB_MAX_BYTES) { "thumbnail ${data.size} B > ${Limits.THUMB_MAX_BYTES}" }
    return mapOf(
      Keys.THUMB_LIST.toUInt() to u16(listId),
      Keys.THUMB_INDEX.toUInt() to u16(index),
      Keys.ART_FMT.toUInt() to u8(spec.format),
      Keys.ART_W.toUInt() to u8(spec.width),
      Keys.ART_H.toUInt() to u8(spec.height),
      Keys.ART_DATA.toUInt() to PebbleDictionaryItem.Bytes(data),
    )
  }

  /** "This row has no cover": the watch stops asking for it. */
  fun thumbNone(listId: Int, index: Int): PebbleDictionary = mapOf(
    Keys.THUMB_LIST.toUInt() to u16(listId),
    Keys.THUMB_INDEX.toUInt() to u16(index),
    Keys.ART_FMT.toUInt() to u8(ArtFmt.NONE),
  )

  /** Integer value of [key] in a received dictionary, or null. Watch ints arrive as (U)Int32. */
  fun readInt(data: PebbleDictionary, key: Int): Long? = when (val v = data[key.toUInt()]) {
    is PebbleDictionaryItem.UInt32 -> v.value.toLong()
    is PebbleDictionaryItem.Int32 -> v.value.toLong()
    is PebbleDictionaryItem.UInt16 -> v.value.toLong()
    is PebbleDictionaryItem.UInt8 -> v.value.toLong()
    else -> null
  }
}
