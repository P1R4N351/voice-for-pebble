package io.github.p1r4n351.voice.pebble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtEncoderTest {
  private fun solid(argb: Int, w: Int, h: Int) = IntArray(w * h) { argb }

  private fun b(v: Int) = v.toByte()

  // GColor8 bytes, from SDK 4.33.1 pebble.h: GColorRedARGB8 0b11110000,
  // GColorOrangeARGB8 0b11110100, GColorBlueARGB8 0b11000011, white 0xFF, black 0xC0.
  @Test
  fun eightBitSolidColoursAreExactGColor8Bytes() {
    assertArrayEquals(ByteArray(4) { b(0xF0) }, ArtEncoder.encode(solid(0xFFFF0000.toInt(), 2, 2), 2, 2, ArtFmt.EIGHT_BIT))
    assertArrayEquals(ByteArray(4) { b(0xF4) }, ArtEncoder.encode(solid(0xFFFF5500.toInt(), 2, 2), 2, 2, ArtFmt.EIGHT_BIT))
    assertArrayEquals(ByteArray(4) { b(0xC3) }, ArtEncoder.encode(solid(0xFF0000FF.toInt(), 2, 2), 2, 2, ArtFmt.EIGHT_BIT))
    assertArrayEquals(ByteArray(4) { b(0xFF) }, ArtEncoder.encode(solid(-1, 2, 2), 2, 2, ArtFmt.EIGHT_BIT))
    assertArrayEquals(ByteArray(4) { b(0xC0) }, ArtEncoder.encode(solid(0xFF000000.toInt(), 2, 2), 2, 2, ArtFmt.EIGHT_BIT))
  }

  @Test
  fun transparentPixelsCompositeOverWhite() {
    assertArrayEquals(ByteArray(1) { b(0xFF) }, ArtEncoder.encode(intArrayOf(0x00000000), 1, 1, ArtFmt.EIGHT_BIT))
    assertEquals(255, ArtEncoder.overWhite(0x00123456, 16))
    assertEquals(0x12, ArtEncoder.overWhite(0xFF123456.toInt(), 16))
  }

  @Test
  fun oneBitPacksLeastSignificantBitAsLeftmostPixel() {
    // One row of 10: black at x=0 and x=9, white elsewhere -> byte0 bit0 clear, byte1 bit1 clear.
    val row = IntArray(10) { -1 }.also { it[0] = 0xFF000000.toInt(); it[9] = 0xFF000000.toInt() }
    val out = ArtEncoder.encode(row, 10, 1, ArtFmt.ONE_BIT)
    assertArrayEquals(byteArrayOf(b(0xFE), b(0xFD)), out)
  }

  @Test
  fun oneBitRowsAreCeilWidthOver8AndPaddingIsWhite() {
    val out = ArtEncoder.encode(solid(0xFF000000.toInt(), 9, 3), 9, 3, ArtFmt.ONE_BIT)
    assertEquals(2 * 3, out.size)
    for (r in 0 until 3) {
      assertEquals(0x00.toByte(), out[r * 2])
      assertEquals(0xFE.toByte(), out[r * 2 + 1]) // x=8 black, bits 1..7 are padding (white)
    }
  }

  @Test
  fun midGreyDithersToRoughlyHalfWhite() {
    val w = 64
    val h = 64
    val out = ArtEncoder.encode(solid(0xFF808080.toInt(), w, h), w, h, ArtFmt.ONE_BIT)
    val white = out.sumOf { Integer.bitCount(it.toInt() and 0xFF) }
    val frac = white.toDouble() / (w * h)
    assertTrue("white fraction $frac", frac in 0.40..0.60)
  }

  @Test
  fun eightBitDitherPreservesMeanLevel() {
    // 0x40 = 64 sits between levels 0 and 85; the dithered mean must stay close to 64.
    val w = 40
    val h = 40
    val out = ArtEncoder.encode(solid(0xFF404040.toInt(), w, h), w, h, ArtFmt.EIGHT_BIT)
    val mean = out.map { ((it.toInt() shr 4) and 3) * 85.0 }.average()
    assertTrue("mean red $mean", kotlin.math.abs(mean - 64.0) < 4.0)
  }

  @Test
  fun rejectsOutOfContractSizes() {
    val bad = listOf(0 to 1, 101 to 10, 10 to 101)
    for ((w, h) in bad) {
      val thrown = runCatching { ArtEncoder.encode(IntArray(maxOf(w * h, 0)), w, h, ArtFmt.ONE_BIT) }.isFailure
      assertTrue("${w}x$h accepted", thrown)
    }
  }
}
