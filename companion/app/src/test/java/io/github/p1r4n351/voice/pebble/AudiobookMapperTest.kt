package io.github.p1r4n351.voice.pebble

import org.junit.Assert.assertEquals
import org.junit.Test

class AudiobookMapperTest {
  private val empty = SessionSnapshot(true, null, null, null, null, null, null, null,
    AudiobookMapper.STATE_PAUSED, 0, 0)

  @Test
  fun voiceShapeUsesTheRootBookTitleAndChapterFromTitle() {
    // Voice's current item: title = chapter, artist = author, no album.
    val s = empty.copy(title = "Chapter 3", artist = "Claire North", positionMs = 61_999, durationMs = 3_600_000)
    val np = AudiobookMapper.map(s, "Voice", bookTitle = "Slow Gods")
    assertEquals("Slow Gods", np.title)
    assertEquals("Chapter 3", np.album)
    assertEquals("Claire North", np.artist)
    assertEquals(61L, np.positionSec)
    assertEquals(3600L, np.durationSec)
    assertEquals("Voice", np.source)
  }

  @Test
  fun displayFieldsFillInWhenTheBasicOnesAreMissing() {
    val s = empty.copy(displayTitle = "Slow Gods", displaySubtitle = "Chapter 66", displayDescription = "Claire North")
    val np = AudiobookMapper.map(s, "Audible", bookTitle = null)
    assertEquals("Slow Gods", np.title)
    assertEquals("Chapter 66", np.album)
    assertEquals("Claire North", np.artist)
  }

  @Test
  fun chapterEqualToBookIsNotRepeated() {
    val np = AudiobookMapper.map(empty.copy(title = "Slow Gods"), "Audible", bookTitle = null)
    assertEquals("Slow Gods", np.title)
    assertEquals("", np.album)
  }

  @Test
  fun stateMapping() {
    assertEquals(NpState.PLAYING, AudiobookMapper.state(AudiobookMapper.STATE_PLAYING))
    assertEquals(NpState.PLAYING, AudiobookMapper.state(AudiobookMapper.STATE_FAST_FORWARDING))
    assertEquals(NpState.BUFFERING, AudiobookMapper.state(AudiobookMapper.STATE_BUFFERING))
    assertEquals(NpState.BUFFERING, AudiobookMapper.state(AudiobookMapper.STATE_SKIPPING_TO_NEXT))
    assertEquals(NpState.PAUSED, AudiobookMapper.state(AudiobookMapper.STATE_PAUSED))
    assertEquals(NpState.PAUSED, AudiobookMapper.state(0))
  }

  @Test
  fun noMetadataIsNothingPlaying() {
    val np = AudiobookMapper.map(empty.copy(hasMetadata = false), "Voice", "ignored")
    assertEquals(NpState.NONE, np.state)
    assertEquals("Nothing playing", np.title)
  }
}
