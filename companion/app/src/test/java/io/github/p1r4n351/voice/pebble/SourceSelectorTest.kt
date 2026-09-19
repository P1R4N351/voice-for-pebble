package io.github.p1r4n351.voice.pebble

import io.github.p1r4n351.voice.pebble.SourceSelector.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceSelectorTest {
  private fun c(name: String, connected: Boolean = true, playing: Boolean = false) = Candidate(name, connected, playing)

  @Test
  fun aPlayingSourceBeatsThePreference() {
    assertEquals(1, SourceSelector.pick(listOf(c("Voice"), c("Audible", playing = true)), "Voice"))
  }

  @Test
  fun preferenceBreaksTiesBetweenPlayingSources() {
    val both = listOf(c("Voice", playing = true), c("Audible", playing = true))
    assertEquals(1, SourceSelector.pick(both, "Audible"))
    assertEquals(0, SourceSelector.pick(both, null))
  }

  @Test
  fun idleFallsBackToPreferenceThenFirstConnected() {
    assertEquals(1, SourceSelector.pick(listOf(c("Voice"), c("Audible")), "Audible"))
    assertEquals(1, SourceSelector.pick(listOf(c("Voice", connected = false), c("Audible")), "Voice"))
    assertNull(SourceSelector.pick(listOf(c("Voice", connected = false)), null))
  }

  @Test
  fun disconnectedPlayingSourceIsIgnored() {
    assertEquals(0, SourceSelector.pick(listOf(c("Voice"), c("Audible", connected = false, playing = true)), null))
  }

  @Test
  fun nextSkipsDisconnectedAndWraps() {
    val list = listOf(c("Voice"), c("X", connected = false), c("Audible"))
    assertEquals(2, SourceSelector.next(list, 0))
    assertEquals(0, SourceSelector.next(list, 2))
    assertEquals(0, SourceSelector.next(listOf(c("Voice")), 0))
    assertNull(SourceSelector.next(listOf(c("Voice", connected = false)), 0))
  }
}
