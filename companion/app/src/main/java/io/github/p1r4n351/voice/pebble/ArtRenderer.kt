// Copyright (c) 2026 PiSCES.
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package io.github.p1r4n351.voice.pebble

import android.graphics.Bitmap
import java.util.zip.CRC32

/** Encoded cover ready to send: [id] is a content hash, so identical covers are not resent. */
class EncodedArt(val id: Long, val spec: ArtSpec, val data: ByteArray)

object ArtRenderer {
  /** Centre-crop to square, scale to the watch's size, dither and pack. */
  fun render(source: Bitmap, spec: ArtSpec): EncodedArt {
    require(spec.valid) { "invalid art spec $spec" }
    val side = minOf(source.width, source.height)
    val cropped = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
    val scaled = Bitmap.createScaledBitmap(cropped, spec.width, spec.height, true)
    val pixels = IntArray(spec.width * spec.height)
    scaled.getPixels(pixels, 0, spec.width, 0, 0, spec.width, spec.height)
    val data = ArtEncoder.encode(pixels, spec.width, spec.height, spec.format)
    val crc = CRC32().apply { update(data) }.value
    // Never 0: the watch starts with art id 0 and would treat it as already current.
    return EncodedArt(if (crc == 0L) 1L else crc, spec, data)
  }
}
