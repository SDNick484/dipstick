package io.github.sdnick484.dipstick.core.transcript

import io.github.sdnick484.dipstick.core.elm.Exchange
import io.github.sdnick484.dipstick.core.elm.Reply
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TranscriptCodecTest {
    private val transcript = Transcript(
        header = TranscriptHeader(slot = "A", scenario = "full", app = "0.1"),
        entries = listOf(
            TranscriptEntry(0, "ATZ", "\r\rELM327 v1.5\r\r", "prompt"),
            TranscriptEntry(900, "010C", "7E8 04 41 0C 1A F8 \r\r", "prompt"),
            TranscriptEntry(900, "010D", "7E8 03", "timeout"),
        ),
        report = buildJsonObject { put("complete", JsonPrimitive(true)) },
    )

    @Test
    fun `round trip`() {
        assertEquals(transcript, TranscriptCodec.decode(TranscriptCodec.encode(transcript)))
        val noReport = transcript.copy(report = null)
        assertEquals(noReport, TranscriptCodec.decode(TranscriptCodec.encode(noReport)))
    }

    @Test
    fun `first line is the header and t never decreases`() {
        val text = TranscriptCodec.encode(transcript)
        assertTrue(text.endsWith("\n"))
        assertFalse('\r' in text)
        val lines = text.removeSuffix("\n").split("\n").map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(5, lines.size)
        assertEquals("dipstick-probe", lines[0].getValue("kind").jsonPrimitive.content)
        assertEquals(1, lines[0].getValue("v").jsonPrimitive.int)
        val times = lines.subList(1, 4).map { it.getValue("t").jsonPrimitive.int }
        assertEquals(times.sorted(), times)
        assertEquals(setOf("report"), lines[4].keys)
    }

    @Test
    fun `decode refuses what is not a transcript`() {
        val header = """{"v":1,"kind":"dipstick-probe","slot":"A","scenario":"full","app":"x"}"""
        val entry = """{"t":0,"tx":"ATZ","rx":"","end":"prompt"}"""
        val bad = listOf(
            "",
            entry,
            """{"slot":"A","scenario":"full","app":"x"}""",
            header.replace("dipstick-probe", "other"),
            header.replace("\"v\":1", "\"v\":2"),
            "$header\nnot json",
            "$header\n{\"t\":0}",
            "$header\n${entry.dropLast(1)},\"extra\":1}",
            "$header\n{\"report\":{}}\n$entry",
            "$header\n[1]",
        )
        bad.forEach { text -> assertThrows<IllegalArgumentException>(text) { TranscriptCodec.decode(text) } }
    }

    @Test
    fun `recorder times from the first exchange and names the end`() {
        val recorder = TranscriptRecorder()
        recorder.record(Exchange("ATZ", "ok\r", Reply.Text(listOf("ok")), sentAtMs = 5_000, elapsedMs = 1))
        recorder.record(Exchange("010C", "7E8", Reply.Timeout("7E8"), sentAtMs = 5_100, elapsedMs = 1))
        recorder.record(Exchange("010D", "", Reply.Disconnected, sentAtMs = 5_200, elapsedMs = 1))

        assertEquals(
            listOf(
                TranscriptEntry(0, "ATZ", "ok\r", "prompt"),
                TranscriptEntry(100, "010C", "7E8", "timeout"),
                TranscriptEntry(200, "010D", "", "closed"),
            ),
            recorder.entries,
        )
    }
}
