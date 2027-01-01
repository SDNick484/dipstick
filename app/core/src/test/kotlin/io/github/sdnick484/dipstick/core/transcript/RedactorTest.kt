package io.github.sdnick484.dipstick.core.transcript

import io.github.sdnick484.dipstick.core.elm.Reply
import io.github.sdnick484.dipstick.core.elm.classify
import io.github.sdnick484.dipstick.core.obd.EcuMessage
import io.github.sdnick484.dipstick.core.obd.HeaderKind
import io.github.sdnick484.dipstick.core.obd.HeaderKind.CAN_11
import io.github.sdnick484.dipstick.core.obd.HeaderKind.CAN_29
import io.github.sdnick484.dipstick.core.obd.HeaderKind.LEGACY
import io.github.sdnick484.dipstick.core.obd.Parsed
import io.github.sdnick484.dipstick.core.obd.decodeVin
import io.github.sdnick484.dipstick.core.obd.parseData
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

private const val REAL_VIN = "REALV1N1234567890"

class RedactorTest {
    private val vinReply =
        "7E8 10 14 49 02 01 52 45 41 \r7E8 21 4C 56 31 4E 31 32 33 \r7E8 22 34 35 36 37 38 39 30 \r\r"
    private val fakeReply =
        "7E8 10 14 49 02 01 54 45 53 \r7E8 21 54 56 31 4E 30 30 30 \r7E8 22 30 30 30 30 30 30 30 \r\r"

    // J1850: five numbered messages of four VIN bytes, the first padded with three 00.
    private val legacyReply = "48 6B 10 49 02 01 00 00 00 52 AA \r48 6B 10 49 02 02 45 41 4C 56 AA \r" +
        "48 6B 10 49 02 03 31 4E 31 32 AA \r48 6B 10 49 02 04 33 34 35 36 AA \r" +
        "48 6B 10 49 02 05 37 38 39 30 AA \r\r"

    private fun entry(tx: String, rx: String) = TranscriptEntry(0, tx, rx, "prompt")

    private fun redacted(tx: String, rx: String, kind: HeaderKind?) =
        Redactor.redact(listOf(entry(tx, rx)), kind).single().rx

    private fun messages(rx: String, kind: HeaderKind): List<EcuMessage> {
        val lines = (classify("0902", rx) as Reply.Data).lines
        return (parseData(lines, kind) as Parsed.Messages).messages
    }

    private fun transcript(vararg entries: TranscriptEntry, report: JsonObject? = null) = Transcript(
        TranscriptHeader(slot = "A", scenario = "full", app = "test"),
        entries.toList(),
        report,
    )

    @Test
    fun `CAN VIN is replaced in the same layout`() {
        val out = Redactor.redact(listOf(TranscriptEntry(0, "0902", vinReply, "prompt")), CAN_11).single()
        assertEquals(fakeReply, out.rx)
    }

    @Test
    fun `replaced VIN still decodes to the fake`() {
        assertEquals(FAKE_VIN, decodeVin(messages(redacted("0902", vinReply, CAN_11), CAN_11)))
    }

    @Test
    fun `spaces off is still replaced`() {
        val out = redacted("0902", vinReply.replace(" ", ""), CAN_11)
        assertEquals(fakeReply.replace(" ", ""), out)
        assertEquals(FAKE_VIN, decodeVin(messages(out, CAN_11)))
    }

    @Test
    fun `29-bit headers are replaced in the same layout`() {
        val headers = { rx: String -> rx.replace("7E8", "18 DA F1 10") }
        assertEquals(headers(fakeReply), redacted("0902", headers(vinReply), CAN_29))
    }

    @Test
    fun `echo, progress, NUL, and prompt characters stay where they were`() {
        val wrap = { rx: String -> "0902\rSEARCHING...\r\u0000" + rx.replace("49 02", "49 \u000002") + ">" }
        assertEquals(wrap(fakeReply), redacted("0902", wrap(vinReply), CAN_11))
    }

    @Test
    fun `VINs from two ECUs are both replaced`() {
        fun interleave(rx: String) = rx.removeSuffix("\r\r").split("\r")
            .flatMap { listOf(it, it.replace("7E8", "7E9")) }
            .joinToString("\r", postfix = "\r\r")
        assertEquals(interleave(fakeReply), redacted("0902", interleave(vinReply), CAN_11))
    }

    @Test
    fun `legacy VIN is replaced and the padding stays`() {
        val expected = "48 6B 10 49 02 01 00 00 00 54 AA \r48 6B 10 49 02 02 45 53 54 56 AA \r" +
            "48 6B 10 49 02 03 31 4E 30 30 AA \r48 6B 10 49 02 04 30 30 30 30 AA \r" +
            "48 6B 10 49 02 05 30 30 30 30 AA \r\r"
        val out = redacted("0902", legacyReply, LEGACY)
        assertEquals(expected, out)
        assertEquals(FAKE_VIN, decodeVin(messages(out, LEGACY)))
    }

    @Test
    fun `unknown protocol is a placeholder`() {
        assertEquals(REDACTED, redacted("0902", vinReply, null))
        assertEquals(REDACTED, redacted("0900", "7E8 06 49 00 55 40 00 00 \r\r", null))
    }

    @Test
    fun `wrong kind is a placeholder`() {
        assertEquals(REDACTED, redacted("0902", vinReply, LEGACY))
        assertEquals(REDACTED, redacted("0902", vinReply, CAN_29))
        assertEquals(REDACTED, redacted("0902", legacyReply, CAN_11))
    }

    @Test
    fun `garbled VIN reply is a placeholder`() {
        val cut = vinReply.replace("7E8 21 4C 56 31 4E 31 32 33 ", "7E8 21 4C 56 ")
        assertEquals(REDACTED, redacted("0902", cut, CAN_11))
    }

    @Test
    fun `VIN reply with anything unaccounted for is a placeholder`() {
        val extras = listOf(
            "STOPPED\r",
            "SEARCHING...7E8 21 4C 56 \r", // data run into a progress line
            "7E9 10 0A 49 02 01 52 45 41 \r7E9 21 4C 56 31 4E \r", // a second ECU whose VIN does not decode
            "7E8 30 4C 56 31 4E \r", // flow control, which the parser ignores
        )
        extras.forEach { assertEquals(REDACTED, redacted("0902", it + vinReply, CAN_11), it) }
    }

    @Test
    fun `other mode 09 answers are placeholders`() {
        assertEquals(REDACTED, redacted("0904", "7E8 06 49 04 41 42 43 44 \r\r", CAN_11))
        assertEquals(REDACTED, redacted("090A", "7E8 06 49 0A 41 42 43 44 \r\r", CAN_11))
        assertEquals(REDACTED, redacted("0902", "NO DATA\r\r", CAN_11))
        assertEquals(REDACTED, redacted("0900", vinReply, CAN_11))
    }

    @Test
    fun `0900 bitmap is kept`() {
        val bitmap = "7E8 06 49 00 55 40 00 00 \r\r"
        assertEquals(bitmap, redacted("0900", bitmap, CAN_11))
    }

    @Test
    fun `non mode 09 entries are untouched`() {
        val entries = listOf(
            entry("010C", "7E8 04 41 0C 1A F8 \r\r"),
            entry("ATZ", "\r\rELM327 v1.5\r\r"),
            entry("03", "7E8 02 43 00 \r\r"),
        )
        assertEquals(entries, Redactor.redact(entries, CAN_11))
        assertEquals(entries, Redactor.redact(entries, null))
    }

    private val firstFrame = "7E8 10 14 49 02 01 52 45 41 \r"
    private val orphan = "7E8 21 4C 56 31 4E 31 32 33"
    private val lateFrames = "$orphan \r7E8 22 34 35 36 37 38 39 30 \r\r"
    private val rpmReply = "7E8 04 41 0C 1A F8 \r\r"

    @Test
    fun `an unfinished mode 09 exchange taints the next reply`() {
        val out = Redactor.redact(
            listOf(
                TranscriptEntry(0, "0902", firstFrame, "timeout"),
                TranscriptEntry(1, "03", lateFrames, "prompt"),
                TranscriptEntry(2, "010C", rpmReply, "prompt"),
            ),
            CAN_11,
        )
        assertEquals(listOf(REDACTED, REDACTED, rpmReply), out.map { it.rx })
    }

    @Test
    fun `the taint lasts until a prompt`() {
        val out = Redactor.redact(
            listOf(
                TranscriptEntry(0, "0902", firstFrame, "timeout"),
                TranscriptEntry(1, "03", lateFrames, "timeout"),
                TranscriptEntry(2, "07", "7E8 02 47 00 \r\r", "prompt"),
                TranscriptEntry(3, "010C", rpmReply, "prompt"),
            ),
            CAN_11,
        )
        assertEquals(listOf(REDACTED, REDACTED, REDACTED, rpmReply), out.map { it.rx })
    }

    @Test
    fun `a mode 09 exchange that reached its prompt taints nothing`() {
        val out = Redactor.redact(listOf(entry("0902", vinReply), entry("010C", rpmReply)), CAN_11)
        assertEquals(listOf(fakeReply, rpmReply), out.map { it.rx })
    }

    private fun fragments(vararg entries: TranscriptEntry) = Redactor.findVinFragments(entries.toList())

    @Test
    fun `an orphan continuation line is a fragment`() {
        assertEquals(listOf(1), fragments(entry("010C", rpmReply), entry("03", "$orphan \r\r")))
        assertEquals(listOf(0), fragments(entry("03", orphan.replace(" ", "") + "\r\r")))
        assertEquals(listOf(0), fragments(entry("03", "18 DA F1 10 21 4C 56 31 4E 31 32 33\r")))
        assertEquals(listOf(0), fragments(entry("03", "\u0000$orphan>\r")))
    }

    @Test
    fun `a fragment is seen whatever the reply is classified as`() {
        assertEquals(listOf(0), fragments(entry("010C", "$orphan \rBUFFER FULL\r\r")))
    }

    @Test
    fun `ordinary replies are not fragments`() {
        val clear = arrayOf(
            entry("010C", rpmReply),
            entry("010D", "7E8 03 41 0D 3C 55 55 55 55 \r\r"),
            entry("03", "7E8 21 34 35 55 55 55 55 55 \r\r"), // five 0x55 is padding
            entry("03", "31 4E 31 32 33 34\r"), // 12 digits
            entry("ATI", "SEARCHING 4C 56 31 4E 31 32 33\r"), // not a hex line
            entry("03", REDACTED),
        )
        assertEquals(emptyList<Int>(), fragments(*clear))
    }

    @Test
    fun `the rebuilt fake VIN is not a fragment but other 0902 frames are`() {
        assertEquals(emptyList<Int>(), fragments(entry("0902", fakeReply)))
        assertEquals(listOf(0), fragments(entry("010C", fakeReply)))
        assertEquals(listOf(0), fragments(entry("0902", vinReply)))
        assertEquals(listOf(0), fragments(entry("0902", "$orphan \r$fakeReply")))
    }

    @Test
    fun `export refuses a VIN fragment`() {
        val leaking = transcript(entry("010C", "$orphan \r\r"))
        assertThrows<VinLeakException> { Redactor.export(leaking, CAN_11) }
    }

    @Test
    fun `findVins sees a VIN split over frames`() {
        assertEquals(setOf(REAL_VIN), Redactor.findVins(listOf(entry("0902", vinReply))))
        assertEquals(setOf(REAL_VIN), Redactor.findVins(listOf(entry("010C", vinReply.replace(" ", "")))))
        assertEquals(setOf(REAL_VIN), Redactor.findVins(listOf(entry("010C", "STOPPED?x\r$vinReply"))))
    }

    @Test
    fun `findVins sees a legacy VIN split over messages`() {
        assertEquals(setOf(REAL_VIN), Redactor.findVins(listOf(entry("0902", legacyReply))))
    }

    @Test
    fun `findVins reports the first 17 characters of a longer run`() {
        // A single frame cannot hold 17 bytes, so this is a first and two consecutive frames of "A".
        val reply = "7E8 10 14 41 41 41 41 41 41 \r7E8 21 41 41 41 41 41 41 41 \r" +
            "7E8 22 41 41 41 41 41 41 41 \r\r"
        assertEquals(setOf("A".repeat(17)), Redactor.findVins(listOf(entry("010C", reply))))
    }

    @Test
    fun `findVins sees a VIN written as text`() {
        assertEquals(setOf(REAL_VIN), Redactor.findVins(listOf(entry("ATI", "id:$REAL_VIN\r\r"))))
        assertEquals(setOf(REAL_VIN), Redactor.findVins(listOf(entry("ATI", "REALV1N\u00001234567890\r"))))
        val notVins = listOf(
            entry("010C", "7E806410C1AF81234\r\r"), // 17 hex digits: a spaces-off data line
            entry("ATI", "X$REAL_VIN\r"), // 18 characters
            entry("ATI", "x$REAL_VIN\r"),
        )
        assertEquals(emptySet<String>(), Redactor.findVins(notVins))
    }

    @Test
    fun `export refuses when a VIN survives`() {
        val leaking = transcript(entry("010C", vinReply))
        assertThrows<VinLeakException> { Redactor.export(leaking, CAN_11) }
        assertThrows<VinLeakException> { Redactor.export(transcript(entry("ATI", REAL_VIN)), CAN_11) }
    }

    @Test
    fun `export refuses a VIN in the report`() {
        val reports = listOf(
            JsonObject(mapOf("note" to JsonPrimitive("vin $REAL_VIN"))),
            JsonObject(mapOf("note" to JsonPrimitive("vin\n$REAL_VIN"))), // escaped in the encoded text
            JsonObject(mapOf(REAL_VIN to JsonPrimitive(1))),
            JsonObject(mapOf("list" to JsonArray(listOf(JsonObject(mapOf("v" to JsonPrimitive(REAL_VIN))))))),
        )
        reports.forEach { report ->
            assertThrows<VinLeakException> { Redactor.export(transcript(report = report), CAN_11) }
        }
        val fine = JsonObject(mapOf("vin" to JsonPrimitive(FAKE_VIN), "id" to JsonPrimitive("X$REAL_VIN")))
        Redactor.export(transcript(report = fine), CAN_11)
    }

    @Test
    fun `export of a redacted transcript succeeds`() {
        val text = Redactor.export(transcript(entry("0902", vinReply), entry("0904", "x\r")), CAN_11)
        assertTrue("54 45 53" in text)
        assertFalse("52 45 41" in text)
        assertEquals(
            listOf(fakeReply, REDACTED),
            TranscriptCodec.decode(text).entries.map { it.rx },
        )
    }
}
