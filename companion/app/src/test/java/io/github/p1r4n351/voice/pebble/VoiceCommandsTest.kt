package io.github.p1r4n351.voice.pebble

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import voice.core.playback.session.CustomCommand

class VoiceCommandsTest {
  // Voice encodes with the default Json instance: Json.encodeToString(CustomCommand.serializer(), c).
  @Test
  fun chapterCommandsMatchVoicesOwnEncoding() {
    assertEquals(Json.encodeToString(CustomCommand.serializer(), CustomCommand.ForceSeekToNext), VoiceCommands.NEXT)
    assertEquals(Json.encodeToString(CustomCommand.serializer(), CustomCommand.ForceSeekToPrevious), VoiceCommands.PREVIOUS)
  }

  @Test
  fun voiceDecodesWhatWeSend() {
    assertEquals(CustomCommand.ForceSeekToNext, Json.decodeFromString(CustomCommand.serializer(), VoiceCommands.NEXT))
    assertEquals(CustomCommand.ForceSeekToPrevious, Json.decodeFromString(CustomCommand.serializer(), VoiceCommands.PREVIOUS))
  }
}
