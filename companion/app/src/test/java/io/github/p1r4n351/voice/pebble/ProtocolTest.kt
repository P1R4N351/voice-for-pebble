package io.github.p1r4n351.voice.pebble

import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.util.sizeInBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
  private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size

  @Test
  fun asciiTruncatesAtTheByteBudget() {
    assertEquals("abcde", Protocol.utf8Truncate("abcdefgh", 5))
    assertEquals("abc", Protocol.utf8Truncate("abc", 5))
    assertEquals("", Protocol.utf8Truncate("abc", 0))
  }

  @Test
  fun multibyteIsNeverSplit() {
    // "Rahmān": ā is 2 bytes; a 5-byte budget must stop before it, not cut it in half.
    assertEquals("Rahm", Protocol.utf8Truncate("Rahmān", 5))
    assertEquals("Rahmā", Protocol.utf8Truncate("Rahmān", 6))
    // Em dash is 3 bytes.
    assertEquals("a", Protocol.utf8Truncate("a—b", 3))
    assertEquals("a—", Protocol.utf8Truncate("a—b", 4))
  }

  @Test
  fun surrogatePairsStayWhole() {
    val s = "x🎵y" // x, U+1F3B5 (4 bytes), y
    assertEquals("x", Protocol.utf8Truncate(s, 4))
    assertEquals("x🎵", Protocol.utf8Truncate(s, 5))
  }

  @Test
  fun truncationNeverExceedsBudgetAcrossWidths() {
    val s = "aā—🎵".repeat(20)
    for (budget in 0..64) {
      val out = Protocol.utf8Truncate(s, budget)
      assertTrue("budget $budget -> ${bytes(out)}", bytes(out) <= budget)
      assertTrue(s.startsWith(out))
    }
  }

  @Test
  fun nowPlayingFieldsAreClampedAndTruncated() {
    val np = NowPlaying("T".repeat(200), "A".repeat(200), "B", NpState.PLAYING,
      positionSec = -5, durationSec = 1L shl 40, loved = true, shuffle = true,
      repeatMode = 2, status = "")
    val d = Protocol.nowPlaying(np)
    assertEquals(Limits.NP_TITLE, bytes((d[Keys.NP_TITLE.toUInt()] as PebbleDictionaryItem.Text).value))
    assertEquals(Limits.NP_LINE, bytes((d[Keys.NP_ARTIST.toUInt()] as PebbleDictionaryItem.Text).value))
    assertEquals(0u, (d[Keys.NP_POS.toUInt()] as PebbleDictionaryItem.UInt32).value)
    assertEquals(0xFFFF_FFFFu, (d[Keys.NP_DUR.toUInt()] as PebbleDictionaryItem.UInt32).value)
    assertEquals((0x01 or 0x02 or (2 shl 2)).toUByte(), (d[Keys.NP_FLAGS.toUInt()] as PebbleDictionaryItem.UInt8).value)
  }

  @Test
  fun flagsEncodeEachRepeatMode() {
    val base = NowPlaying("t", "a", "b", 0, 0, 0, false, false, 0, "")
    assertEquals(0, Protocol.flags(base))
    assertEquals(1 shl 2, Protocol.flags(base.copy(repeatMode = 1)))
    assertEquals(2 shl 2, Protocol.flags(base.copy(repeatMode = 2)))
    assertEquals(2 shl 2, Protocol.flags(base.copy(repeatMode = 9)))
  }

  @Test
  fun listItemFlags() {
    val d = Protocol.listItem(3, 7, BrowseItem("id", "Guru", "A. R. Rahman", true, true))
    assertEquals(3.toUShort(), (d[Keys.LIST_ID.toUInt()] as PebbleDictionaryItem.UInt16).value)
    assertEquals(7.toUShort(), (d[Keys.ITEM_INDEX.toUInt()] as PebbleDictionaryItem.UInt16).value)
    assertEquals(3.toUByte(), (d[Keys.ITEM_FLAGS.toUInt()] as PebbleDictionaryItem.UInt8).value)
  }

  @Test
  fun listHeaderCapsCountAtWatchCapacity() {
    val d = Protocol.listHeader(1, 9, "Albums", 100)
    assertEquals(Limits.MAX_ITEMS.toUShort(), (d[Keys.LIST_COUNT.toUInt()] as PebbleDictionaryItem.UInt16).value)
  }

  @Test
  fun readIntAcceptsWhatTheWatchSends() {
    val d = mapOf(Keys.CMD.toUInt() to PebbleDictionaryItem.UInt32(12u),
      Keys.ARG.toUInt() to PebbleDictionaryItem.Int32(4))
    assertEquals(12L, Protocol.readInt(d, Keys.CMD))
    assertEquals(4L, Protocol.readInt(d, Keys.ARG))
    assertNull(Protocol.readInt(d, Keys.REQ))
  }

  @Test
  fun artChunksFitTheWatchInboxAndCoverTheImageInOrder() {
    val data = ByteArray(7744) { (it % 251).toByte() }
    val chunks = Protocol.artChunks(0x1234L, data)
    assertEquals(8, chunks.size)
    val joined = chunks.flatMap { (it[Keys.ART_DATA.toUInt()] as PebbleDictionaryItem.Bytes).value.toList() }
    assertEquals(data.toList(), joined)
    chunks.forEachIndexed { i, c ->
      assertEquals((i * Limits.ART_CHUNK_MAX).toUShort(), (c[Keys.ART_OFFSET.toUInt()] as PebbleDictionaryItem.UInt16).value)
      val size = c.sizeInBytes()
      assertTrue("chunk $i is $size B", size <= Limits.INBOX_SIZE)
    }
  }

  @Test
  fun artHeaderCarriesSpecAndTotal() {
    val h = Protocol.artHeader(7L, ArtSpec(56, 56, ArtFmt.ONE_BIT), 392)
    assertEquals(1.toUByte(), (h[Keys.ART_FMT.toUInt()] as PebbleDictionaryItem.UInt8).value)
    assertEquals(392.toUShort(), (h[Keys.ART_TOTAL.toUInt()] as PebbleDictionaryItem.UInt16).value)
    assertEquals(56.toUByte(), (h[Keys.ART_W.toUInt()] as PebbleDictionaryItem.UInt8).value)
  }

  @Test
  fun sourceIsSentOnlyWhenSet() {
    val base = NowPlaying("t", "a", "b", 0, 0, 0, false, false, 0, "")
    assertNull(Protocol.nowPlaying(base)[Keys.SOURCE.toUInt()])
    assertEquals("Audible", (Protocol.nowPlaying(base.copy(source = "Audible"))[Keys.SOURCE.toUInt()] as PebbleDictionaryItem.Text).value)
  }

  @Test
  fun largestThumbnailIsOneMessageThatFitsTheInbox() {
    val spec = ArtSpec(30, 30, ArtFmt.EIGHT_BIT)
    val msg = Protocol.thumb(3, 39, spec, ByteArray(Limits.THUMB_MAX_BYTES))
    assertTrue("${msg.sizeInBytes()} B", msg.sizeInBytes() <= Limits.INBOX_SIZE)
    assertEquals(0.toUByte(), (Protocol.thumbNone(3, 39)[Keys.ART_FMT.toUInt()] as PebbleDictionaryItem.UInt8).value)
  }

  @Test
  fun oversizedThumbnailIsRefusedNotTruncated() {
    val spec = ArtSpec(31, 30, ArtFmt.EIGHT_BIT)
    assertTrue(runCatching { Protocol.thumb(1, 0, spec, ByteArray(930)) }.isFailure)
  }
}
