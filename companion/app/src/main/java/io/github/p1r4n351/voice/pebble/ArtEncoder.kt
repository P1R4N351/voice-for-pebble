// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

/**
 * Converts ARGB pixels (Android Bitmap.getPixels order, row-major) into the watch's packed
 * formats, per watch/core/protocol.h:
 *  - 8-bit: one GColor8 byte per pixel, 0bAARRGGBB, alpha always 3; Floyd–Steinberg dithered
 *    to the 4 levels per channel the watch can show.
 *  - 1-bit: ceil(w/8) bytes per row, least significant bit = leftmost pixel, 1 = white;
 *    Atkinson dithered on luminance (it keeps highlights clean at 56 px).
 * Transparent pixels are composited over white first. Pure JVM: no Android types.
 */
object ArtEncoder {
  private const val LEVEL = 85 // 255 / 3: the four channel levels are 0, 85, 170, 255
  private const val OPAQUE = 0xC0

  fun encode(argb: IntArray, width: Int, height: Int, format: Int): ByteArray {
    require(width in 1..Limits.ART_MAX_SIDE && height in 1..Limits.ART_MAX_SIDE) {
      "size ${width}x$height outside 1..${Limits.ART_MAX_SIDE}"
    }
    require(argb.size == width * height) { "pixel count ${argb.size} != ${width * height}" }
    return when (format) {
      ArtFmt.EIGHT_BIT -> encode8(argb, width, height)
      ArtFmt.ONE_BIT -> encode1(argb, width, height)
      else -> throw IllegalArgumentException("format $format has no pixels")
    }
  }

  fun rowBytes(width: Int, format: Int): Int = if (format == ArtFmt.ONE_BIT) (width + 7) / 8 else width

  /** Channel [shift] of [argb] after compositing over white. */
  internal fun overWhite(argb: Int, shift: Int): Int {
    val a = (argb ushr 24) and 0xFF
    val c = (argb ushr shift) and 0xFF
    return (c * a + 255 * (255 - a) + 127) / 255
  }

  private fun encode8(argb: IntArray, w: Int, h: Int): ByteArray {
    val channels = Array(3) { ch -> FloatArray(w * h) { i -> overWhite(argb[i], 16 - 8 * ch).toFloat() } }
    val levels = Array(3) { IntArray(w * h) }
    for (ch in 0 until 3) {
      floydSteinberg(channels[ch], levels[ch], w, h)
    }
    return ByteArray(w * h) { i ->
      (OPAQUE or (levels[0][i] shl 4) or (levels[1][i] shl 2) or levels[2][i]).toByte()
    }
  }

  private fun floydSteinberg(v: FloatArray, out: IntArray, w: Int, h: Int) {
    for (y in 0 until h) {
      for (x in 0 until w) {
        val i = y * w + x
        val level = ((v[i] + LEVEL / 2f) / LEVEL).toInt().coerceIn(0, 3)
        out[i] = level
        val err = v[i] - level * LEVEL
        spread(v, w, h, x + 1, y, err * 7 / 16)
        spread(v, w, h, x - 1, y + 1, err * 3 / 16)
        spread(v, w, h, x, y + 1, err * 5 / 16)
        spread(v, w, h, x + 1, y + 1, err * 1 / 16)
      }
    }
  }

  private fun encode1(argb: IntArray, w: Int, h: Int): ByteArray {
    val lum = FloatArray(w * h) { i ->
      val r = overWhite(argb[i], 16)
      val g = overWhite(argb[i], 8)
      val b = overWhite(argb[i], 0)
      (299 * r + 587 * g + 114 * b) / 1000f
    }
    val stride = rowBytes(w, ArtFmt.ONE_BIT)
    val out = ByteArray(stride * h) { 0xFF.toByte() }
    for (y in 0 until h) {
      for (x in 0 until w) {
        val i = y * w + x
        val white = lum[i] >= 128f
        if (!white) {
          val idx = y * stride + x / 8
          out[idx] = (out[idx].toInt() and (1 shl (x % 8)).inv()).toByte()
        }
        atkinson(lum, w, h, x, y, lum[i] - if (white) 255f else 0f)
      }
    }
    return out
  }

  // Atkinson: 1/8 of the error to six neighbours; 2/8 is dropped on purpose.
  private fun atkinson(v: FloatArray, w: Int, h: Int, x: Int, y: Int, err: Float) {
    val e = err / 8
    spread(v, w, h, x + 1, y, e)
    spread(v, w, h, x + 2, y, e)
    spread(v, w, h, x - 1, y + 1, e)
    spread(v, w, h, x, y + 1, e)
    spread(v, w, h, x + 1, y + 1, e)
    spread(v, w, h, x, y + 2, e)
  }

  private fun spread(v: FloatArray, w: Int, h: Int, x: Int, y: Int, amount: Float) {
    if (x in 0 until w && y in 0 until h) {
      v[y * w + x] += amount
    }
  }
}
