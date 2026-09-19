package voice.core.playback.session

import kotlinx.serialization.Serializable

// Replica of the two objects the watch uses from Voice's
// core/playback/src/main/kotlin/voice/core/playback/session/CustomCommand.kt (main, 2026-09-18):
// same package, same sealed-interface name, same object names, no @SerialName. The serial
// name, and so the JSON the watch sends, derives from exactly these; the other two members
// (SetSkipSilence, SetGain) do not affect how these two encode.
@Serializable
internal sealed interface CustomCommand {
  @Serializable
  data object ForceSeekToNext : CustomCommand

  @Serializable
  data object ForceSeekToPrevious : CustomCommand
}
