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
import org.junit.jupiter.api.Assertions.assertNull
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

    private fun entry(tx: String, rx: String) = TranscriptEntry(0, tx, rx, "prompt", ms = 0)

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
        val out = Redactor.redact(listOf(TranscriptEntry(0, "0902", vinReply, "prompt", ms = 0)), CAN_11).single()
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
        val expected = "48 6B 10 49 02 01 00 00 00 54 00 \r48 6B 10 49 02 02 45 53 54 56 00 \r" +
            "48 6B 10 49 02 03 31 4E 30 30 00 \r48 6B 10 49 02 04 30 30 30 30 00 \r" +
            "48 6B 10 49 02 05 30 30 30 30 00 \r\r"
        val out = redacted("0902", legacyReply, LEGACY)
        assertEquals(expected, out)
        assertEquals(FAKE_VIN, decodeVin(messages(out, LEGACY)))
    }

    @Test
    fun `legacy checksums, which were computed over the VIN, become 00`() {
        var line = 0
        val checksums = listOf("1F", "2E", "3D", "4C", "5B")
        val reply = Regex("AA").replace(legacyReply) { checksums[line++] }
        assertEquals(redacted("0902", legacyReply, LEGACY), redacted("0902", reply, LEGACY))
        val kept = redacted("0902", reply, LEGACY).trim().split("\r").map { it.trim().takeLast(2) }
        assertEquals(List(5) { "00" }, kept)
    }

    @Test
    fun `CAN padding becomes 00`() {
        // Three 00 before the VIN push it into a fourth frame with four stale bytes after it. A second
        // ECU's "response pending" has stale bytes too.
        val reply = "7E9 03 7F 09 78 39 30 41 42 \r7E8 10 17 49 02 01 00 00 00 \r" +
            "7E8 21 52 45 41 4C 56 31 4E \r7E8 22 31 32 33 34 35 36 37 \r7E8 23 38 39 30 37 38 39 30 \r\r"
        val expected = "7E9 03 7F 09 78 00 00 00 00 \r7E8 10 17 49 02 01 00 00 00 \r" +
            "7E8 21 54 45 53 54 56 31 4E \r7E8 22 30 30 30 30 30 30 30 \r7E8 23 30 30 30 00 00 00 00 \r\r"
        assertEquals(expected, redacted("0902", reply, CAN_11))
    }

    @Test
    fun `a CAN negative response of any length but three is a placeholder`() {
        assertEquals(REDACTED, redacted("0902", "7E8 07 7F 09 78 37 38 39 30 \r$vinReply", CAN_11))
        assertEquals(REDACTED, redacted("0902", "7E8 02 7F 09 \r$vinReply", CAN_11))
        assertEquals("7E8 03 7F 09 78 \r$fakeReply", redacted("0902", "7E8 03 7F 09 78 \r$vinReply", CAN_11))
    }

    @Test
    fun `a 49 02 answer too short to be numbered is a placeholder`() {
        assertEquals(REDACTED, redacted("0902", "7E8 02 49 02 \r$vinReply", CAN_11))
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

    private fun legacyLine(number: Int) = legacyReply.split("\r")[number - 1]

    private val legacyRest = (2..5).joinToString("") { "${legacyLine(it)}\r" } + "\r"

    /** Redacts and exports, and checks that no four characters of the stand-in VIN got out. */
    private fun assertNothingAfter0902(vararg entries: TranscriptEntry) {
        val first = entries.indexOfFirst { it.tx == "0902" }
        val out = Redactor.redact(entries.toList(), LEGACY)
        assertTrue(out.drop(first + 1).isNotEmpty())
        assertEquals(emptyList<String>(), out.drop(first + 1).map { it.rx }.filter { it != REDACTED })

        val windows = REAL_VIN.windowed(4)
        val hexWindows = windows.map { window -> window.map { "%02X".format(it.code) }.joinToString("") }
        val unredacted = entries.joinToString { it.rx }.replace(" ", "")
        assertTrue(hexWindows.any { it in unredacted }, "the case holds no VIN to begin with")

        val text = Redactor.export(transcript(*entries), LEGACY).replace(" ", "")
        assertEquals(emptyList<String>(), (windows + hexWindows).filter { it in text })
    }

    @Test
    fun `a legacy VIN reply split by a stray prompt does not get out`() {
        assertNothingAfter0902(entry("0902", "${legacyLine(1)} \r"), entry("03", legacyRest))
    }

    @Test
    fun `replies running one behind do not let the VIN out`() {
        assertNothingAfter0902(
            TranscriptEntry(0, "0900", "", "timeout", ms = 0),
            entry("0902", "48 6B 10 49 00 55 40 00 00 AA \r\r"),
            entry("03", legacyRest),
        )
    }

    @Test
    fun `a whole VIN reply under another command does not get out`() {
        assertNothingAfter0902(entry("0902", "NO DATA\r\r"), entry("ATRV", legacyReply))
    }

    @Test
    fun `a VIN reply with a repeated line does not get out`() {
        assertNothingAfter0902(
            entry("0902", "${legacyLine(1)} \r"),
            entry("03", "${legacyLine(2)}\r$legacyRest"),
        )
    }

    @Test
    fun `VIN lines before an error text do not get out`() {
        assertNothingAfter0902(
            entry("0902", "${legacyLine(1)} \r"),
            entry("03", "${legacyRest.trimEnd()} <DATA ERROR\r\r"),
        )
    }

    @Test
    fun `entries before the VIN request are unchanged and all after it are placeholders`() {
        val before = listOf(
            entry("ATZ", "\r\rELM327 v1.5\r\r"),
            entry("0900", "7E8 06 49 00 55 40 00 00 \r\r"),
            TranscriptEntry(0, "010C", "7E8 04", "timeout", ms = 0),
        )
        val after = listOf(
            entry("010C", rpmReply),
            entry("0900", "7E8 06 49 00 55 40 00 00 \r\r"),
            entry("0902", vinReply),
            entry("ATI", "ELM327 v1.5\r\r"),
        )
        val out = Redactor.redact(before + entry("0902", vinReply) + after, CAN_11)
        assertEquals(before.map { it.rx } + fakeReply + after.map { REDACTED }, out.map { it.rx })
    }

    @Test
    fun `any other mode 09 request starts the placeholders`() {
        val out = Redactor.redact(listOf(entry("0904", "x\r"), entry("0902", vinReply)), CAN_11)
        assertEquals(listOf(REDACTED, REDACTED), out.map { it.rx })
    }

    @Test
    fun `a transcript that asks only 0900 of mode 09 is unchanged`() {
        val entries = listOf(
            entry("0900", "7E8 06 49 00 55 40 00 00 \r\r"),
            entry("010C", rpmReply),
            entry("03", "7E8 02 43 00 \r\r"),
        )
        assertEquals(entries, Redactor.redact(entries, CAN_11))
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
    fun `a whole single frame with uniform padding is not a fragment`() {
        val lines = listOf(
            "7E8 04 41 42 36 42 55 55 55",
            "7E8 04 41 31 34 35 55 55 55",
            "7E8 07 41 42 43 44 45 46 47", // nothing after the stated bytes
            "7E8 06 41 42 43 44 45 46 47", // one byte after them
        )
        val all = lines + lines.map { it.replace("7E8", "18 DA F1 10") }
        for (line in all + all.map { it.replace(" ", "") } + all.map { it.lowercase() }) {
            assertEquals(emptyList<Int>(), fragments(entry("0142", "$line \r\r")), line)
        }
    }

    @Test
    fun `anything short of a whole single frame is still a fragment`() {
        val lines = listOf(
            "7E8 21 4C 56 31 4E 31 32 33", // a consecutive frame
            "7E8 03 41 42 36 42 55 55 55", // the bytes after the stated ones differ
            "7E8 04 41 42 36 42 55 55 56",
            "7E8 00 41 42 36 42 55 55 55", // no length
            "7E8 08 41 42 36 42 55 55 55", // too long for a single frame
            "7E8 04 41 42 36 42 55 55 55 55 41 42 43 44 45 46", // more than 8 bytes
            "04 41 42 36 42 55 55 55", // no header
        )
        for (line in lines + lines.map { it.replace("7E8", "18 DA F1 10") }) {
            assertEquals(listOf(0), fragments(entry("0142", "$line \r\r")), line)
        }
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
        val fine = JsonObject(mapOf("vin" to JsonPrimitive(FAKE_VIN), "id" to JsonPrimitive("A".repeat(16))))
        Redactor.export(transcript(report = fine), CAN_11)
        // Standing against other characters does not hide a VIN, and only the fake itself is allowed.
        listOf("X$REAL_VIN", "x$REAL_VIN", "${REAL_VIN}9", "X$FAKE_VIN").forEach { value ->
            val report = JsonObject(mapOf("id" to JsonPrimitive(value)))
            assertThrows<VinLeakException>(value) { Redactor.export(transcript(report = report), CAN_11) }
        }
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

    @Test
    fun `a blanked export keeps everything but the replies`() {
        val fine = JsonObject(mapOf("complete" to JsonPrimitive(true)))
        val leaking = transcript(
            entry("ATI", "$REAL_VIN\r\r"),
            TranscriptEntry(120, "010C", "$orphan \r", "timeout", ms = 5_000),
            entry("0902", vinReply),
            report = fine,
        )
        assertThrows<VinLeakException> { Redactor.export(leaking, CAN_11) }

        for (kind in HeaderKind.entries + null) {
            val out = TranscriptCodec.decode(Redactor.exportBlanked(leaking, kind))
            assertEquals(leaking.copy(entries = leaking.entries.map { it.copy(rx = REDACTED) }), out)
            assertEquals(emptySet<String>(), Redactor.findVins(out.entries))
            assertEquals(emptyList<Int>(), Redactor.findVinFragments(out.entries))
        }
    }

    @Test
    fun `a blanked export leaves out a report that may hold the VIN`() {
        val report = JsonObject(mapOf("identity" to JsonPrimitive("id $REAL_VIN")))
        val text = Redactor.exportBlanked(transcript(entry("ATI", "$REAL_VIN\r\r"), report = report), CAN_11)
        assertNull(TranscriptCodec.decode(text).report)
        assertFalse(REAL_VIN in text)
    }
}
