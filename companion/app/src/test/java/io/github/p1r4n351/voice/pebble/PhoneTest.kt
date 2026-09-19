package io.github.p1r4n351.voice.pebble

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTest {
  @Test
  fun blockingCallIsAbandonedAtTheTimeoutNotWhenItReturns() = runBlocking {
    val started = System.nanoTime()
    // Thread.sleep has no suspension point: withTimeoutOrNull alone would wait all 3 s.
    val result = Phone.blockingWithTimeout(200) { Thread.sleep(3_000); "late" }
    val elapsedMs = (System.nanoTime() - started) / 1_000_000
    assertNull(result)
    assertTrue("returned after $elapsedMs ms", elapsedMs < 1_000)
  }

  @Test
  fun fastBlockingCallReturnsItsValue() = runBlocking {
    assertEquals("ok", Phone.blockingWithTimeout(2_000) { Thread.sleep(20); "ok" })
  }

  // Expected values computed by executing the same loop, not by hand.
  @Test
  fun sampleSizeKeepsTheShortSideAtLeast200() {
    assertEquals(1, Phone.sampleSize(300, 296))
    assertEquals(4, Phone.sampleSize(800, 800))
    assertEquals(4, Phone.sampleSize(1600, 1200))
    assertEquals(1, Phone.sampleSize(100, 5000))
    assertEquals(2, Phone.sampleSize(400, 400))
    assertEquals(1, Phone.sampleSize(399, 399))
  }
}
