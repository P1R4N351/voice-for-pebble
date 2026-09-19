package io.github.p1r4n351.voice.pebble

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The watchapp declares its wire contract in `watchapp/src/c/protocol.h` and its identity
 * in `watchapp/package.json`. The companion must not drift from either. Both are read from
 * source so this fails on any change one side does not mirror.
 */
class ContractMatchesWatchappTest {
    private val watchRoot = File(System.getProperty("watchRoot") ?: error("watchRoot not set"))
    private val protocolH = File(watchRoot, "src/c/protocol.h")
    private val ourPackage = "io.github.p1r4n351.voice.pebble"

    private fun pebble(): JsonObject =
        Json.parseToJsonElement(File(watchRoot, "package.json").readText())
            .jsonObject["pebble"]!!.jsonObject

    private fun cDefines(): Map<String, Int> {
        val text = protocolH.readText()
        val enumEntry = Regex("""^\s*([A-Z][A-Z0-9_]+)\s*=\s*(\d+)\s*,""", RegexOption.MULTILINE)
        val define = Regex("""^#define\s+([A-Z][A-Z0-9_]+)\s+(\d+)\s*$""", RegexOption.MULTILINE)
        return (enumEntry.findAll(text) + define.findAll(text))
            .associate { it.groupValues[1] to it.groupValues[2].toInt() }
    }

    @Test
    fun messageKeysMatchThePackageJson() {
        val keys = pebble()["messageKeys"]!!.jsonObject.mapValues { it.value.jsonPrimitive.int }
        assertEquals(keys, Keys.ALL)
    }

    @Test
    fun commandsMatchProtocolH() {
        val kotlin = mapOf(
            "CMD_HELLO" to Cmd.HELLO, "CMD_PLAY_PAUSE" to Cmd.PLAY_PAUSE, "CMD_NEXT" to Cmd.NEXT,
            "CMD_PREV" to Cmd.PREV, "CMD_LOVE" to Cmd.LOVE, "CMD_SHUFFLE" to Cmd.SHUFFLE,
            "CMD_REPEAT" to Cmd.REPEAT, "CMD_VOL_UP" to Cmd.VOL_UP, "CMD_VOL_DOWN" to Cmd.VOL_DOWN,
            "CMD_BROWSE_ROOT" to Cmd.BROWSE_ROOT, "CMD_OPEN" to Cmd.OPEN, "CMD_PLAY_ITEM" to Cmd.PLAY_ITEM,
            "CMD_SKIP_BACK" to Cmd.SKIP_BACK, "CMD_SKIP_FWD" to Cmd.SKIP_FWD,
            "CMD_CHAPTER_PREV" to Cmd.CHAPTER_PREV, "CMD_CHAPTER_NEXT" to Cmd.CHAPTER_NEXT,
            "CMD_SOURCE" to Cmd.SOURCE, "CMD_THUMBS" to Cmd.THUMBS,
        )
        assertEquals(cDefines().filterKeys { it.startsWith("CMD_") }, kotlin)
    }

    @Test
    fun statesAndArtFormatsMatchProtocolH() {
        val c = cDefines()
        assertEquals(
            c.filterKeys { it.startsWith("NP_STATE_") },
            mapOf(
                "NP_STATE_NONE" to NpState.NONE, "NP_STATE_PAUSED" to NpState.PAUSED,
                "NP_STATE_PLAYING" to NpState.PLAYING, "NP_STATE_BUFFERING" to NpState.BUFFERING,
                "NP_STATE_ENDED" to NpState.ENDED,
            ),
        )
        assertEquals(
            c.filterKeys { it.startsWith("ART_FMT_") },
            mapOf(
                "ART_FMT_NONE" to ArtFmt.NONE, "ART_FMT_1BIT" to ArtFmt.ONE_BIT,
                "ART_FMT_8BIT" to ArtFmt.EIGHT_BIT,
            ),
        )
    }

    @Test
    fun byteBudgetsLeaveRoomForTheWatchNul() {
        val c = cDefines()
        assertEquals(c["NP_TITLE_SIZE"]!! - 1, Limits.NP_TITLE)
        assertEquals(c["NP_LINE_SIZE"]!! - 1, Limits.NP_LINE)
        assertEquals(c["STATUS_SIZE"]!! - 1, Limits.STATUS)
        assertEquals(c["SOURCE_SIZE"]!! - 1, Limits.SOURCE)
        assertEquals(c["ITEM_LABEL_SIZE"]!! - 1, Limits.ITEM_LABEL)
        assertEquals(c["ITEM_SUB_SIZE"]!! - 1, Limits.ITEM_SUB)
        assertEquals(c["LIST_TITLE_SIZE"]!! - 1, Limits.LIST_TITLE)
        assertEquals(c["MAX_ITEMS"]!!, Limits.MAX_ITEMS)
    }

    @Test
    fun artLimitsMatchProtocolH() {
        val c = cDefines()
        assertEquals(c["ART_CHUNK_MAX"]!!, Limits.ART_CHUNK_MAX)
        assertEquals(c["ART_MAX_SIDE"]!!, Limits.ART_MAX_SIDE)
        assertEquals(c["INBOX_SIZE"]!!, Limits.INBOX_SIZE)
        assertEquals(c["THUMB_BATCH"]!!, Limits.THUMB_BATCH)
        assertEquals(c["THUMB_MAX_BYTES"]!!, Limits.THUMB_MAX_BYTES)
    }

    @Test
    fun companionIsWhitelistedByTheWatchapp() {
        val apps = pebble()["companionApp"]!!.jsonObject["android"]!!.jsonObject["apps"].toString()
        assertTrue("apps did not contain $ourPackage: $apps", apps.contains("\"$ourPackage\""))
    }

    /**
     * MediaPebbleService drops every message whose UUID is not the app's watchappUuid, so a
     * companion that names a different UUID than its own watchapp answers nothing. Nothing
     * else can see this: the emulator suite's fake companion reads the UUID from
     * package.json, so the source of VoiceApp.kt is read here directly.
     */
    @Test
    fun companionAddressesItsOwnWatchappUuid() {
        val voiceApp = File(
            watchRoot.parentFile,
            "companion/app/src/main/java/io/github/p1r4n351/voice/pebble/VoiceApp.kt",
        )
        assertTrue("missing $voiceApp", voiceApp.isFile)
        val pattern = Regex("""watchappUuid\s*:\s*UUID\s*=\s*UUID\.fromString\("([0-9a-fA-F-]{36})"\)""")
        val found = pattern.findAll(voiceApp.readText()).map { it.groupValues[1] }.toList()
        assertEquals("expected exactly one watchappUuid declaration in $voiceApp", 1, found.size)
        val declared = pebble()["uuid"]!!.jsonPrimitive.content
        assertEquals(declared.lowercase(), found.single().lowercase())
    }
}
