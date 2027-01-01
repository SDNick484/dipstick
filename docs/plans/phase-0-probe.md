# Dipstick Phase 0 (Probe App) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A probe app that connects to the ELM327 adapter, reports what the adapter and each car can do, measures request rates, and exports a transcript with the VIN removed, so real numbers settle the polling rates and trip-end rules.

**Architecture:** A pure Kotlin module (`app/core`) holds everything below the UI: a transport interface, the read-only guard, reply classification, frame parsing, decoders, transcripts with redaction, and the probe itself. A thin Android module (`app/android`) adds the Bluetooth transport and one Compose screen. All tests run on the JVM against scripted replies and against ELM327-emulator over TCP.

**Tech Stack:** Kotlin, Gradle (version catalog, wrapper), kotlinx-coroutines, kotlinx-serialization-json, JUnit 5, Jetpack Compose (Material 3), GitHub Actions, ELM327-emulator 4.0.1 (test tool only).

**Spec:** `docs/design.md` (sections 3, 5, 7, 8, and 9). This plan is committed as `docs/plans/phase-0-probe.md` in Task 1.

## What the owner has to do

These are the only steps that need you. Everything else is done by Claude.

1. **Now:** merge PR #1 (the design doc), so the Phase 0 branch starts from `main`.
2. **Before Task 1, in the Gentoo WSL terminal on the desktop** (needs root, and nothing on this machine has Java or adb yet):
   `sudo emerge --ask dev-java/openjdk:21 dev-util/android-tools`
3. **Before Task 9, same terminal:** accept the Android SDK licence once, after Claude has unpacked the command-line tools into `~/Android/Sdk`: `~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager --licenses`
4. **After Task 9:** install the app and run it in each car, following `docs/probe-runbook.md` (Task 10 writes it, with every step and where to run it).
5. **After the runs:** look over each exported transcript before it is committed, then review and merge the PR.

## Global Constraints

- Read only. Nothing is written to the adapter except through `GuardedTransport`, and only strings `Allowlist.permits` accepts.
- No VIN, Bluetooth device name, adapter address, or wall-clock time in any transcript, export, log, or committed file. Timestamps are milliseconds from the start of the session.
- The repo is public: no tokens, hostnames, addresses, or real names. Placeholders are "Car A", `app.example.com`, and RFC 5737 addresses.
- Application ID and root package: `io.github.sdnick484.dipstick`. `minSdk` 34.
- `app/core` has no Android dependency. CI needs no car and no Android emulator.
- ELM327-emulator is CC BY-NC-SA 4.0: installed with pip, pinned to 4.0.1, never copied or modified in the repo.
- Dependencies are limited to the Tech Stack list plus the AndroidX libraries Compose needs. Versions are the latest stable at execution time, pinned in `app/gradle/libs.versions.toml`.
- GitHub Actions are pinned by commit SHA with the version in a comment.
- One branch (`phase-0-probe`) and one PR. The PR stays open through the first car run. Never push to `main`. Commits use the repo's configured identity and end with the session's attribution lines.
- Before every commit: `python3 scripts/privacy_check.py --staged` must pass.
- Docs and PR text use the Oxford comma and no en or em dashes.

## Review Focus

Conditions the design implies that no task would otherwise test. Each has a test in the task named.

1. The wrong Bluetooth device is picked, or the adapter never answers: the probe reports "no adapter answered" within 10 s and closes the link, never hangs (Task 7).
2. A clone sends NUL bytes, stray prompts, lowercase hex, or keeps echoing after `ATE0`: replies still classify correctly (Task 3).
3. The VIN arrives in a layout the parser does not know (spaces off, 29-bit headers, legacy protocol, or garbled): the export contains a placeholder, not the VIN (Task 6).
4. The run is cut short (link drops, or the user stops it): the partial transcript still exports, the report says incomplete and why, and the link is closed (Task 7).
5. Bluetooth is off or the permission is denied: the screen says what to do and nothing crashes (Task 9).

---

## File Structure

All Kotlin paths are under the package directory `io/github/sdnick484/dipstick/`.

- `app/settings.gradle.kts`, `app/build.gradle.kts`, `app/gradle/libs.versions.toml`, wrapper files: the Gradle build, rooted at `app/`.
- `app/core/src/main/kotlin/.../core/transport/Transport.kt`: the transport interface.
- `.../core/transport/TcpTransport.kt`: TCP, for the emulator.
- `.../core/guard/Command.kt`: the sealed command type. `Allowlist.kt`: the string grammar. `GuardedTransport.kt`: the only writer.
- `.../core/elm/Reply.kt`: reply types and `classify`. `ElmSession.kt`: one command, one reply, with timeouts.
- `.../core/obd/Protocol.kt`, `Frames.kt`: header kinds, line parsing, ISO-TP reassembly.
- `.../core/obd/Pids.kt`, `Dtc.kt`, `Vin.kt`: decoders.
- `.../core/transcript/Transcript.kt`: model and JSON Lines codec. `Redactor.kt`: VIN removal and the VIN scan. `ReplayTransport.kt`: replay with faults.
- `.../core/probe/Probe.kt`, `ProbeReport.kt`: the scenarios and what they report.
- `app/core/src/test/resources/transcripts/`: committed fixtures (hand-written now, real ones after the car runs).
- `app/android/src/main/.../android/`: `BluetoothSppTransport.kt`, `ProbeViewModel.kt`, `MainActivity.kt`, `Export.kt`, and `AndroidManifest.xml`.
- `.github/workflows/app.yml`, `scripts/privacy_check.py`, `README.md`, `.gitignore`.
- `docs/plans/phase-0-probe.md`, `docs/probe-runbook.md`, `docs/probe-results.md`.

---

### Task 1: Repo scaffolding, build, and CI

**Files:**
- Create: `.gitignore`, `README.md`, `docs/plans/phase-0-probe.md`, `scripts/privacy_check.py`, `.github/workflows/app.yml`
- Create: `app/settings.gradle.kts`, `app/build.gradle.kts`, `app/gradle.properties`, `app/gradle/libs.versions.toml`, `app/gradlew`, `app/gradle/wrapper/*`, `app/core/build.gradle.kts`
- Test: `app/core/src/test/kotlin/.../core/BuildSmokeTest.kt`

**Interfaces:**
- Produces: `cd app && ./gradlew :core:test` runs JUnit 5 tests. CI jobs named `core`, `android`, and `privacy`.

- [ ] **Step 1:** Confirm `java -version` reports 21 and `adb version` works (owner step 2). Stop and say so if not.
- [ ] **Step 2:** `git switch -c phase-0-probe origin/main` (after PR #1 is merged).
- [ ] **Step 3:** Look up the latest stable Gradle, Kotlin, kotlinx-coroutines, kotlinx-serialization, and JUnit versions and pin them in `libs.versions.toml`. Download the Gradle distribution into the scratchpad, check its SHA-256 against gradle.org, and run `gradle wrapper --gradle-version <v> --distribution-type bin` in `app/`. Set `distributionSha256Sum` in `gradle-wrapper.properties`.
- [ ] **Step 4:** Write `app/core/build.gradle.kts`: Kotlin JVM plugin, serialization plugin, JVM toolchain 21, `useJUnitPlatform()`, dependencies on coroutines, serialization-json, JUnit 5, and coroutines-test. `settings.gradle.kts` includes `:core` only for now.
- [ ] **Step 5:** Write `BuildSmokeTest` with one test, `build runs tests`, asserting `1 + 1 == 2`. Run `./gradlew :core:test`. Expected: 1 test passed.
- [ ] **Step 6:** Copy `scripts/privacy_check.py` from SDNick484/vigil at its current `main` commit (same owner, MIT), and note the source commit in the file's header. Run `python3 scripts/privacy_check.py`. Expected: exit 0.
- [ ] **Step 7:** Write `.gitignore` (Gradle and Android build output, `local.properties`, `*.jks`, `.idea/`, and `fixtures-local/`, the place for unreviewed transcripts).
- [ ] **Step 8:** Write `.github/workflows/app.yml`, triggered on pull requests and pushes to `main`. Job `core`: checkout, Temurin 21, `./gradlew :core:test` in `app/`, with the wrapper validated. Job `privacy`: `python3 scripts/privacy_check.py`, with `PRIVACY_LIST` taken from the secret of that name when it is set. (The `android` job and the emulator step are added in Tasks 8 and 9.)
- [ ] **Step 9:** Write `README.md`: what Dipstick is (three sentences), that it is read only, the repo layout, how to run the tests, and a link to `docs/design.md`. Copy this plan to `docs/plans/phase-0-probe.md`.
- [ ] **Step 10:** Commit, push, and open the PR titled "Phase 0: probe app". Expected: `core` and `privacy` green.

### Task 2: Transport, commands, and the read-only guard

**Files:**
- Create: `core/transport/Transport.kt`, `core/guard/Command.kt`, `core/guard/Allowlist.kt`, `core/guard/GuardedTransport.kt`
- Test: `core/guard/AllowlistTest.kt`, `core/guard/CommandTest.kt`, `core/guard/GuardedTransportTest.kt`, `core/guard/OnlyWriterTest.kt`, and test double `core/testing/FakeTransport.kt`

**Interfaces:**
- Produces:

```kotlin
interface Transport {
    suspend fun open()                          // throws IOException
    suspend fun write(bytes: ByteArray)         // throws IOException when the link is down
    val incoming: ReceiveChannel<ByteArray>     // closed when the link drops or close() is called
    fun close()
}

sealed interface Command { val wire: String }
enum class At(override val wire: String) : Command {
    RESET("ATZ"), DEFAULTS("ATD"), IDENTIFY("ATI"), DEVICE_DESCRIPTION("AT@1"),
    ECHO_OFF("ATE0"), LINEFEEDS_OFF("ATL0"), SPACES_OFF("ATS0"), SPACES_ON("ATS1"),
    HEADERS_ON("ATH1"), MEMORY_OFF("ATM0"), TIMING_OFF("ATAT0"), TIMING_AUTO1("ATAT1"),
    TIMING_AUTO2("ATAT2"), DESCRIBE_PROTOCOL("ATDP"), DESCRIBE_PROTOCOL_NUMBER("ATDPN"),
    READ_VOLTAGE("ATRV"), IGNITION("ATIGN"), PROTOCOL_CLOSE("ATPC"),
}
data class AtTryProtocol(val protocol: Char) : Command          // '0'..'9', 'A'..'C' -> "ATTP6"
data class AtSetTimeout(val units4ms: Int) : Command            // 1..255 -> "ATST19"
data class Mode01(val pids: List<Int>, val expectedReplies: Int? = null) : Command
data class Mode02(val pid: Int) : Command                       // frame is always 00 -> "020200"
data object Mode03 : Command
data class Mode06(val mid: Int) : Command
data object Mode07 : Command
data class Mode09(val infoType: Int) : Command
data object Mode0A : Command

object Allowlist { fun permits(wire: String): Boolean }
class RefusedCommandException(val wire: String) : IllegalArgumentException()
class GuardedTransport(private val inner: Transport) {
    suspend fun open()
    suspend fun send(command: Command)          // sendWire(command.wire)
    internal suspend fun sendWire(wire: String) // throws RefusedCommandException before any byte is written; writes wire + "\r"
    val incoming: ReceiveChannel<ByteArray>
    fun close()
}
```

- `FakeTransport` (test sources): records every `write` in `written: List<String>`, and lets a test push bytes into `incoming` or close it.
- Each `At` entry carries a one-line comment saying why the probe needs it. `ATSP`, `ATSH`, `ATPP`, and `ATMA` are deliberately absent: they save to adapter memory, address arbitrary modules, or flood the link.

The grammar `Allowlist.permits` accepts, and nothing else (upper-case hex, no spaces, no control characters):

- `01` plus one PID, optionally followed by one digit `1` to `9` (reply count); or `01` plus two to six PIDs.
- `02` plus one PID plus `00`. `06` plus one byte. `09` plus one byte.
- Exactly `03`, `07`, or `0A`.
- Exactly one of the `At` wires; `ATTP` plus one of `0-9A-C`; `ATST` plus two hex digits other than `00`.

- [ ] **Step 1: Write the failing tests**

```kotlin
// AllowlistTest
@ParameterizedTest @ValueSource(strings = [
    "0100", "010C", "010C1", "010C0D", "010C0D04050610", "020200", "03", "0600", "07",
    "0900", "0902", "0A", "ATZ", "AT@1", "ATRV", "ATTP0", "ATTPA", "ATST19",
])
fun `permits read requests`(wire: String) = assertTrue(Allowlist.permits(wire))

@ParameterizedTest @ValueSource(strings = [
    "", "01", "010", "010C0", "010C0D1", "010C0D04050610FF", "010c", "01 0C", "020201", "0300",
    "04", "0400", "0700", "08", "0800", "0A00", "1003", "1101", "14FFFFFF", "2701",
    "2E0102", "2F0102", "3101", "3E00", "ATSP0", "ATSH7E0", "ATPP0CSV01", "ATMA", "ATCRA7E8",
    "AT Z", "atz", "ATST00", "ATTPD", "010C\r04", "010C\n04", "ATZ\r", "010C;04", "０１００",
])
fun `refuses everything else`(wire: String) = assertFalse(Allowlist.permits(wire))

@Test fun `anything permitted is in the documented grammar`() {
    val alphabet = "0123456789ABCDEFabcdefAT@ \r\nZSPHRVMI"
    val documented = Regex("01[0-9A-F]{2}[1-9]?|01([0-9A-F]{2}){2,6}|02[0-9A-F]{2}00|0[69][0-9A-F]{2}|03|07|0A|AT.*")
    val random = Random(20261231)
    repeat(200_000) {
        val wire = String(CharArray(random.nextInt(0, 17)) { alphabet[random.nextInt(alphabet.length)] })
        if (Allowlist.permits(wire)) {
            assertTrue(documented.matches(wire), wire)
            if (wire.startsWith("AT")) assertTrue(
                At.entries.any { it.wire == wire } || Regex("ATTP[0-9A-C]|ATST(?!00)[0-9A-F]{2}").matches(wire), wire)
        }
    }
}

// CommandTest
@Test fun `every command the types can build is permitted`()   // all At entries, AtTryProtocol('0'..'C'), AtSetTimeout(1), AtSetTimeout(255),
                                                                 // Mode01(listOf(0x0C)), Mode01(listOf(0x0C), 1), Mode01(six pids), Mode02(2), Mode03,
                                                                 // Mode06(0), Mode07, Mode09(2), Mode0A
@Test fun `wire forms`() {
    assertEquals("010C0D", Mode01(listOf(0x0C, 0x0D)).wire)
    assertEquals("010C1", Mode01(listOf(0x0C), expectedReplies = 1).wire)
    assertEquals("020200", Mode02(0x02).wire)
    assertEquals("ATST19", AtSetTimeout(0x19).wire)
}
@Test fun `constructors reject what the grammar refuses`()      // Mode01(emptyList()), Mode01(seven pids), Mode01(two pids, expectedReplies = 1),
                                                                 // Mode01(listOf(0x100)), AtSetTimeout(0), AtTryProtocol('D') each throw IllegalArgumentException

// GuardedTransportTest
@Test fun `a refused wire writes nothing`() = runTest {
    val fake = FakeTransport(); val guard = GuardedTransport(fake)
    assertThrows<RefusedCommandException> { guard.sendWire("04") }
    assertEquals(emptyList<String>(), fake.written)
}
@Test fun `a permitted command is written with one carriage return`() = runTest {
    val fake = FakeTransport(); GuardedTransport(fake).send(Mode01(listOf(0x0C)))
    assertEquals(listOf("010C\r"), fake.written)
}

// OnlyWriterTest: reads every .kt file under app/core/src/main and app/android/src/main (when present).
@Test fun `only GuardedTransport calls Transport write`()       // no file other than GuardedTransport.kt and the Transport implementations
                                                                 // themselves contains ".write(" on a Transport-typed value; implemented as: the
                                                                 // text "inner.write(" appears only in GuardedTransport.kt, and no main source
                                                                 // file outside core/transport/ and the Android BluetoothSppTransport.kt contains ".write("
```

- [ ] **Step 2:** Run `./gradlew :core:test`. Expected: compile failure (types not defined).
- [ ] **Step 3:** Implement the four files. `Allowlist` is written from the grammar above and does not call into `Command`, so the two are independent barriers.
- [ ] **Step 4:** Run `./gradlew :core:test`. Expected: all pass.
- [ ] **Step 5:** Commit.

### Task 3: Reply classification and the ELM session

**Files:**
- Create: `core/elm/Reply.kt`, `core/elm/ElmSession.kt`
- Test: `core/elm/ClassifyTest.kt`, `core/elm/ElmSessionTest.kt`

**Interfaces:**
- Consumes: `GuardedTransport`, `Command`, `FakeTransport`.
- Produces:

```kotlin
sealed interface Reply {
    data class Data(val lines: List<String>) : Reply        // hex lines, upper-cased, inner spaces kept
    data class Text(val lines: List<String>) : Reply        // answers to AT commands
    data object NoData : Reply
    data object Unknown : Reply                             // "?"
    data object Stopped : Reply
    data object UnableToConnect : Reply
    data class AdapterError(val text: String) : Reply       // "BUS INIT: ...ERROR", "CAN ERROR", "BUS BUSY", "FB ERROR", "DATA ERROR", "BUFFER FULL", "LV RESET"
    data class Garbled(val lines: List<String>) : Reply     // a prompt arrived, but a line is neither hex nor a known message
    data class Timeout(val partial: String) : Reply         // no prompt in time
    data object Disconnected : Reply                        // the link closed before a prompt
}
fun classify(wire: String, raw: String): Reply              // raw is everything before the prompt
val Reply.kind: String                                      // "data", "text", "no-data", "unknown", "stopped", "unable-to-connect",
                                                            // "adapter-error", "garbled", "timeout", "disconnected"

data class Exchange(val wire: String, val raw: String, val reply: Reply, val sentAtMs: Long, val elapsedMs: Long)
class ElmSession(
    private val link: GuardedTransport,
    private val clock: () -> Long,                          // monotonic milliseconds
    private val onExchange: (Exchange) -> Unit = {},
) {
    suspend fun open()
    suspend fun exchange(command: Command, timeoutMs: Long = 5_000): Exchange
    fun close()
}
```

`classify` rules, in order: drop NUL bytes and any `>`; split on `\r` and `\n`; trim; drop empty lines, one leading line equal to `wire` (echo), and lines starting with `SEARCHING`. Then: no lines left is `Garbled(emptyList())`; for an `AT` wire, a line `?` is `Unknown` and anything else is `Text`; for an OBD wire, the first line that is a known message decides (`?`, `NO DATA`, `STOPPED`, `UNABLE TO CONNECT`, or the `AdapterError` texts, matched ignoring case, with any text containing `ERROR` counting as `AdapterError`); otherwise all lines must match `[0-9A-Fa-f ]+` for `Data`, else `Garbled`.

`exchange` discards bytes that arrived before the write (late bytes from an earlier timeout), writes, then collects until `>`, until `timeoutMs` passes (`Timeout` with what arrived), or until `incoming` closes (`Disconnected`).

- [ ] **Step 1: Write the failing tests**

```kotlin
// ClassifyTest (each is one assertEquals on classify(wire, raw))
"010C", "7E8 04 41 0C 1A F8 \r\r"                         -> Data(listOf("7E8 04 41 0C 1A F8"))
"0100", "SEARCHING...\r7E8 06 41 00 BE 3F A8 13 \r7E9 06 41 00 98 18 80 01 \r\r"
                                                           -> Data(listOf("7E8 06 41 00 BE 3F A8 13", "7E9 06 41 00 98 18 80 01"))
"010C", "010C\r7e8 04 41 0c 1a f8\r\r"                     -> Data(listOf("7E8 04 41 0C 1A F8"))     // echo still on, lower case
"010C", "\u0000\u0000NO DATA\r\r"                          -> NoData
"0100", "SEARCHING...\rUNABLE TO CONNECT\r\r"              -> UnableToConnect
"0100", "BUS INIT: ...ERROR\r\r"                           -> AdapterError("BUS INIT: ...ERROR")
"010C", "STOPPED\r\r"                                      -> Stopped
"0600", "?\r\r"                                            -> Unknown
"ATPP", "?\r\r"                                            -> Unknown
"ATI",  "ELM327 v1.5\r\r"                                  -> Text(listOf("ELM327 v1.5"))
"ATRV", "12.4V\r\r"                                        -> Text(listOf("12.4V"))
"010C", "7E8 04 41 0C 1A\r<DATA ERROR\r\r"                 -> AdapterError("<DATA ERROR")
"010C", "7E8 04 41 0C 1A F8\rxyz!\r\r"                     -> Garbled(listOf("7E8 04 41 0C 1A F8", "xyz!"))
"010C", "\r\r"                                             -> Garbled(emptyList())

// ElmSessionTest (runTest, with clock = { testScheduler.currentTime })
@Test fun `reply ends at the prompt`()                     // push "41 0C", then " 1A F8\r\r>" in two chunks -> reply is Data, raw has no '>'
@Test fun `no prompt is a timeout with the partial text`() // push "7E8 04 41" only, timeoutMs = 500 -> Timeout("7E8 04 41"), elapsedMs == 500
@Test fun `closed link is Disconnected not Timeout`()      // close incoming after the write -> Disconnected, returns before the timeout
@Test fun `late bytes from the last command are discarded`() // push "OLD\r>" before exchange(), then reply "12.4V\r\r>" -> Text(listOf("12.4V"))
@Test fun `onExchange sees every exchange, failures included`()
```

- [ ] **Step 2:** Run the tests. Expected: compile failure.
- [ ] **Step 3:** Implement `Reply.kt` and `ElmSession.kt`.
- [ ] **Step 4:** Run the tests. Expected: all pass.
- [ ] **Step 5:** Commit.

### Task 4: Header kinds, frame parsing, and multi-frame reassembly

**Files:**
- Create: `core/obd/Protocol.kt`, `core/obd/Frames.kt`
- Test: `core/obd/ProtocolTest.kt`, `core/obd/FramesTest.kt`

**Interfaces:**
- Produces:

```kotlin
enum class HeaderKind { CAN_11, CAN_29, LEGACY }                // LEGACY: J1850, ISO 9141, and KWP (3 header bytes and a checksum)
fun headerKindOf(atDpn: String): HeaderKind?                    // "A6", "6", "8" -> CAN_11; "7", "9" -> CAN_29; "1".."5" -> LEGACY; else null
data class EcuMessage(val ecu: String, val bytes: List<Int>)    // ecu: "7E8", "18DAF110", or the legacy source byte such as "10"
sealed interface Parsed {
    data class Messages(val messages: List<EcuMessage>) : Parsed
    data class Malformed(val reason: String, val line: String) : Parsed
}
fun parseData(lines: List<String>, kind: HeaderKind): Parsed
```

`parseData` removes spaces first, so it works with spaces on or off. CAN: the header is 3 hex digits (`CAN_11`) or 8 (`CAN_29`), then a PCI byte. `0n` is a single frame of `n` bytes, `1n nn` starts a message of that total length, `2n` continues it in order (wrapping `2F` to `20`), and `3n` (flow control) is ignored. Frames from different ECUs may interleave. A line shorter than its PCI says, an odd number of hex digits after the header, a continuation with no start, or a message left incomplete is `Malformed`. Padding after the stated length is dropped. Legacy: each line is 3 header bytes, data, and a checksum byte, and gives one `EcuMessage` whose `ecu` is the third header byte. Lines are not joined.

- [ ] **Step 1: Write the failing tests**

```kotlin
headerKindOf("A6") == CAN_11; headerKindOf("7") == CAN_29; headerKindOf("2") == LEGACY; headerKindOf("?") == null

parseData(listOf("7E8 04 41 0C 1A F8"), CAN_11)
    == Messages(listOf(EcuMessage("7E8", listOf(0x41, 0x0C, 0x1A, 0xF8))))
parseData(listOf("7E804410C1AF8"), CAN_11)                                      // spaces off: same result
parseData(listOf("7E8 06 41 00 BE 3F A8 13", "7E9 06 41 00 98 18 80 01"), CAN_11)   // two ECUs -> two messages, in order
parseData(listOf("7E8 10 08 43 03 01 43 01 96", "7E8 21 02 34 00 00 00 00 00"), CAN_11)
    == Messages(listOf(EcuMessage("7E8", listOf(0x43, 0x03, 0x01, 0x43, 0x01, 0x96, 0x02, 0x34))))
parseData(listOf("7E8 10 0A 41 0C 1A F8 0D 3C", "7E9 04 41 0C 1A F8", "7E8 21 05 7B 04 80 00 00 00"), CAN_11)
    // interleaved: 7E8 -> 41 0C 1A F8 0D 3C 05 7B 04 80, and 7E9 -> 41 0C 1A F8
parseData(listOf("18DAF110 04 41 0C 1A F8"), CAN_29)      == Messages(listOf(EcuMessage("18DAF110", listOf(0x41, 0x0C, 0x1A, 0xF8))))
parseData(listOf("48 6B 10 41 0C 1A F8 2A"), LEGACY)      == Messages(listOf(EcuMessage("10", listOf(0x41, 0x0C, 0x1A, 0xF8))))
parseData(listOf("7E8 04 41 0C 1A"), CAN_11)              is Malformed          // cut line
parseData(listOf("7E8 04 41 0C 1A F"), CAN_11)            is Malformed          // half a byte
parseData(listOf("7E8 10 08 43 03 01 43 01 96"), CAN_11)  is Malformed          // continuation never arrived
parseData(listOf("7E8 21 02 34 00 00 00 00 00"), CAN_11)  is Malformed          // continuation with no start
parseData(listOf("7E8 30 00 00", "7E8 04 41 0C 1A F8"), CAN_11)                 // flow control ignored -> one message
```

- [ ] **Step 2:** Run the tests. Expected: compile failure.
- [ ] **Step 3:** Implement both files.
- [ ] **Step 4:** Run the tests. Expected: all pass.
- [ ] **Step 5:** Commit.

### Task 5: Decoders for PIDs, trouble codes, and the VIN

**Files:**
- Create: `core/obd/Pids.kt`, `core/obd/Dtc.kt`, `core/obd/Vin.kt`
- Test: `core/obd/PidsTest.kt`, `core/obd/DtcTest.kt`, `core/obd/VinTest.kt`

**Interfaces:**
- Consumes: `EcuMessage`, `HeaderKind`.
- Produces:

```kotlin
data class PidSpec(val pid: Int, val name: String, val unit: String, val length: Int, val decode: (List<Int>) -> Double)
object Pids {
    val all: Map<Int, PidSpec>
    val fast: List<Int>          // 0x0C, 0x0D
    val slow: List<Int>          // 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0B, 0x0F, 0x10, 0x11, 0x03, 0x1F, 0x33, 0x42, 0x46
    val oncePerTrip: List<Int>   // 0x01, 0x21, 0x31
}
fun supportedPids(base: Int, data: List<Int>): Set<Int>         // base 0x00, 0x20, ...; data is the 4 bitmap bytes
data class PidValue(val ecu: String, val pid: Int, val value: Double, val raw: List<Int>)
fun decodeMode01(message: EcuMessage): List<PidValue>?          // null unless bytes start with 0x41 and every PID is known and complete
data class MonitorStatus(val milOn: Boolean, val dtcCount: Int)
fun decodeMonitorStatus(raw: List<Int>): MonitorStatus          // PID 01's four bytes
fun decodeDtcs(message: EcuMessage, kind: HeaderKind): List<String>?   // replies 0x43, 0x47, and 0x4A; null for anything else
fun decodeVin(messages: List<EcuMessage>): String?              // from 49 02 replies, CAN or legacy; null when absent or not 17 characters
```

Formulas are SAE J1979's. PID 03 decodes to its first byte (2 means closed loop). PID 01's `PidSpec` decodes to the code count. CAN trouble-code replies carry a count byte after the service byte; legacy ones do not, carry three codes per message, and pad with `00 00`, which is dropped. A legacy VIN arrives as five messages, `49 02 nn` plus four bytes each, with leading `00` padding.

- [ ] **Step 1: Write the failing tests**

```kotlin
// PidsTest: decode(raw) for Pids.all[pid], within 0.001
0x04 [0x80] -> 50.196      0x05 [0x7B] -> 83.0       0x06 [0x80] -> 0.0        0x06 [0x8A] -> 7.8125
0x0B [0x20] -> 32.0        0x0C [0x1A, 0xF8] -> 1726.0                         0x0D [0x3C] -> 60.0
0x0F [0x41] -> 25.0        0x10 [0x01, 0xF4] -> 5.0  0x11 [0x33] -> 20.0       0x1F [0x01, 0x2C] -> 300.0
0x31 [0x12, 0x34] -> 4660.0                          0x33 [0x65] -> 101.0      0x42 [0x37, 0xDC] -> 14.3
0x46 [0x3C] -> 20.0        0x03 [0x02, 0x00] -> 2.0
supportedPids(0x00, listOf(0xBE, 0x3F, 0xA8, 0x13))
    == setOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20)
supportedPids(0x20, listOf(0x80, 0x00, 0x00, 0x01)) == setOf(0x21, 0x40)
decodeMode01(EcuMessage("7E8", listOf(0x41, 0x0C, 0x1A, 0xF8, 0x0D, 0x3C)))    // two values: 0x0C -> 1726.0, 0x0D -> 60.0
decodeMode01(EcuMessage("7E8", listOf(0x41, 0x0C, 0x1A))) == null                // short
decodeMode01(EcuMessage("7E8", listOf(0x7F, 0x01, 0x12))) == null                // negative response
decodeMonitorStatus(listOf(0x83, 0x07, 0xE5, 0x00)) == MonitorStatus(milOn = true, dtcCount = 3)
every pid in Pids.fast + Pids.slow + Pids.oncePerTrip has an entry in Pids.all

// DtcTest
decodeDtcs(EcuMessage("7E8", listOf(0x43, 0x03, 0x01, 0x43, 0x01, 0x96, 0x02, 0x34)), CAN_11) == listOf("P0143", "P0196", "P0234")
decodeDtcs(EcuMessage("7E8", listOf(0x43, 0x00)), CAN_11) == emptyList<String>()
decodeDtcs(EcuMessage("10", listOf(0x47, 0x41, 0x23, 0xC1, 0x23, 0x00, 0x00)), LEGACY) == listOf("C0123", "U0123")
decodeDtcs(EcuMessage("7E8", listOf(0x4A, 0x01, 0x81, 0x23)), CAN_11) == listOf("B0123")
decodeDtcs(EcuMessage("7E8", listOf(0x41, 0x0C, 0x1A, 0xF8)), CAN_11) == null

// VinTest ("REALV1N1234567890" stands in for a real VIN in tests)
decodeVin(listOf(EcuMessage("7E8", listOf(0x49, 0x02, 0x01) + "REALV1N1234567890".map { it.code }))) == "REALV1N1234567890"
decodeVin(legacy five-message form of the same string) == "REALV1N1234567890"
decodeVin(listOf(EcuMessage("7E8", listOf(0x49, 0x02, 0x01, 0x52, 0x45)))) == null
```

- [ ] **Step 2:** Run the tests. Expected: compile failure.
- [ ] **Step 3:** Implement the three files.
- [ ] **Step 4:** Run the tests. Expected: all pass.
- [ ] **Step 5:** Commit.

### Task 6: Transcripts, redaction, and replay

**Files:**
- Create: `core/transcript/Transcript.kt`, `core/transcript/Redactor.kt`, `core/transcript/ReplayTransport.kt`
- Create: `app/core/src/test/resources/transcripts/synthetic-can-two-ecu.jsonl`
- Test: `core/transcript/TranscriptCodecTest.kt`, `RedactorTest.kt`, `ReplayTransportTest.kt`, `FixtureVinTest.kt`

**Interfaces:**
- Consumes: `Exchange`, `Reply`, `parseData`, `decodeVin`, `HeaderKind`, `Transport`.
- Produces:

```kotlin
const val FAKE_VIN = "TESTV1N0000000000"
const val REDACTED = "[redacted]"

@Serializable data class TranscriptHeader(val v: Int = 1, val kind: String = "dipstick-probe",
                                          val slot: String, val scenario: String, val app: String)   // slot is "A", "B", or "C"
@Serializable data class TranscriptEntry(val t: Long, val tx: String, val rx: String, val end: String) // end: "prompt", "timeout", or "closed"
data class Transcript(val header: TranscriptHeader, val entries: List<TranscriptEntry>, val report: JsonObject? = null)
object TranscriptCodec { fun encode(t: Transcript): String; fun decode(text: String): Transcript }     // JSON Lines: header, entries, then {"report":...}

class TranscriptRecorder(private val clock: () -> Long) {
    fun record(exchange: Exchange)                       // pass as ElmSession's onExchange; t is relative to the first exchange
    val entries: List<TranscriptEntry>
}

class VinLeakException : IllegalStateException()
object Redactor {
    fun redact(entries: List<TranscriptEntry>, kind: HeaderKind?): List<TranscriptEntry>
    fun findVins(entries: List<TranscriptEntry>): Set<String>
    fun export(transcript: Transcript, kind: HeaderKind?): String   // redact, then throw VinLeakException unless findVins is a subset of {FAKE_VIN}, then encode
}

sealed interface Fault { val at: Int                     // index of the exchange it applies to
    data class Cut(override val at: Int, val keepChars: Int) : Fault
    data class Stall(override val at: Int) : Fault
    data class Garbage(override val at: Int, val text: String) : Fault
    data class Disconnect(override val at: Int) : Fault }
class ReplayMismatch(message: String) : AssertionError(message)
class ReplayTransport(entries: List<TranscriptEntry>, faults: List<Fault> = emptyList(), strict: Boolean = true) : Transport
```

Redaction rules, for every entry whose `tx` starts with `09`: `0900` is kept only if it parses under `kind` as a `49 00` reply; `0902` is rebuilt with `FAKE_VIN` in the same lines, headers, and frame bytes if `decodeVin` succeeds under `kind`; every other case, including `kind == null` and anything that does not parse, becomes `REDACTED`. All other entries are unchanged.

`findVins` decodes every entry's `rx` under each of the three header kinds and collects every run of 17 characters from the VIN alphabet (`A-H`, `J-N`, `P`, `R-Z`, and digits) in the ASCII of each reassembled message.

`ReplayTransport`: in strict mode each write must equal the next entry's `tx` plus `\r`, or it throws `ReplayMismatch`. Otherwise the next unused entry with that `tx` answers, and `?` answers when there is none. An entry's `rx` is delivered followed by `>` when `end` is `prompt`, alone when `timeout`, and followed by closing the channel when `closed`. Faults replace that for their exchange.

- [ ] **Step 1: Write the failing tests**

```kotlin
// TranscriptCodecTest
@Test fun `round trip`()                                 // decode(encode(t)) == t, with rx holding "\r" and a report
@Test fun `first line is the header and t never decreases`()

// RedactorTest
val vinReply = "7E8 10 14 49 02 01 52 45 41 \r7E8 21 4C 56 31 4E 31 32 33 \r7E8 22 34 35 36 37 38 39 30 \r\r"   // REALV1N1234567890
@Test fun `CAN VIN is replaced in the same layout`() {
    val out = Redactor.redact(listOf(TranscriptEntry(0, "0902", vinReply, "prompt")), CAN_11).single()
    assertEquals("7E8 10 14 49 02 01 54 45 53 \r7E8 21 54 56 31 4E 30 30 30 \r7E8 22 30 30 30 30 30 30 30 \r\r", out.rx)
}
@Test fun `replaced VIN still decodes to the fake`()     // parseData + decodeVin on the output == FAKE_VIN
@Test fun `spaces off is still replaced`()               // same reply with spaces removed -> decodes to FAKE_VIN
@Test fun `unknown protocol is a placeholder`()          // kind = null -> rx == REDACTED
@Test fun `wrong kind is a placeholder`()                // the CAN reply redacted as LEGACY -> rx == REDACTED
@Test fun `garbled VIN reply is a placeholder`()         // vinReply with its middle line cut short -> REDACTED
@Test fun `other mode 09 answers are placeholders`()     // tx "0904" and "090A" -> REDACTED
@Test fun `0900 bitmap is kept`()                        // "7E8 06 49 00 55 40 00 00 \r\r" unchanged
@Test fun `non mode 09 entries are untouched`()
@Test fun `findVins sees a VIN split over frames`()      // findVins(entry with vinReply) == setOf("REALV1N1234567890")
@Test fun `export refuses when a VIN survives`()         // a transcript whose tx "010C" entry carries vinReply as rx -> VinLeakException
@Test fun `export of a redacted transcript succeeds`()

// ReplayTransportTest (through GuardedTransport and ElmSession)
@Test fun `strict replay answers in order`()
@Test fun `strict replay fails on an unexpected command`()   // ReplayMismatch
@Test fun `loose replay answers by command and says unknown otherwise`()
@Test fun `Cut delivers the first keepChars and no prompt`() // reply is Timeout with that partial text
@Test fun `Stall gives a Timeout with empty partial`()
@Test fun `Garbage replaces the reply`()                 // Garbage(0, "xyz!\r\r") -> Garbled
@Test fun `Disconnect closes the link`()                 // Disconnected, and the next exchange is Disconnected too

// FixtureVinTest
@Test fun `no committed transcript holds a VIN`()        // for every *.jsonl under resources/transcripts: findVins is a subset of {FAKE_VIN},
                                                         // and every entry with tx starting "09" other than 0900 and 0902 has rx == REDACTED
@Test fun `no committed transcript holds a wall-clock time or a device name`()   // header has only the five known fields; the first t is 0
```

- [ ] **Step 2:** Run the tests. Expected: compile failure.
- [ ] **Step 3:** Implement the three files. Write `synthetic-can-two-ecu.jsonl` by hand: a full session for two ECUs (`7E8` and `7E9`) covering every command Task 7's full probe sends, with `FAKE_VIN` as the VIN.
- [ ] **Step 4:** Run the tests. Expected: all pass.
- [ ] **Step 5:** Commit.

### Task 7: The probe and its report

**Files:**
- Create: `core/probe/Probe.kt`, `core/probe/ProbeReport.kt`
- Create: `app/core/src/test/resources/transcripts/synthetic-ignition-off.jsonl`, `synthetic-clone-quirks.jsonl`
- Test: `core/probe/ProbeTest.kt`

**Interfaces:**
- Consumes: everything from Tasks 2 to 6.
- Produces:

```kotlin
enum class Scenario { FULL, START_CAPTURE, SHUTDOWN_CAPTURE, STANDBY_CHECK }
data class ProbeLimits(
    val resetTimeoutMs: Long = 3_000, val commandTimeoutMs: Long = 5_000, val searchTimeoutMs: Long = 12_000,
    val voltageReads: Int = 20, val rateRequests: Int = 30, val cycleMs: Long = 20_000,
    val startCaptureMs: Long = 90_000, val shutdownCaptureMs: Long = 180_000,
)
@Serializable data class AdapterInfo(val identity: String, val description: String?)
@Serializable data class VoltageStats(val reads: Int, val min: Double, val max: Double, val perSecond: Double)
@Serializable data class ProtocolInfo(val number: String, val description: String, val headerKind: String, val searchMs: Long)
@Serializable data class EcuInfo(val ecu: String, val supported: List<Int>)
@Serializable data class ReadValue(val ecu: String, val pid: Int, val name: String, val value: Double, val unit: String)
@Serializable data class RateResult(val name: String, val supported: Boolean, val requests: Int, val ok: Int,
                                    val failures: Map<String, Int>, val medianMs: Long, val p95Ms: Long,
                                    val requestsPerSecond: Double, val valuesPerSecond: Double)
@Serializable data class TimelinePoint(val t: Long, val wire: String, val kind: String, val value: Double?)
@Serializable data class ProbeReport(
    val scenario: String, val complete: Boolean, val stoppedBecause: String?,
    val adapter: AdapterInfo?, val voltage: VoltageStats?, val protocol: ProtocolInfo?, val searchFailedAfterMs: Long?,
    val ecus: List<EcuInfo>, val modes: Map<String, String>, val dtcs: Map<String, List<String>>,
    val vinRead: Boolean, val values: List<ReadValue>, val rates: List<RateResult>, val timeline: List<TimelinePoint>,
)
class Probe(private val session: ElmSession, private val clock: () -> Long,
            private val stopRequested: () -> Boolean = { false }, private val progress: (String) -> Unit = {}) {
    suspend fun run(scenario: Scenario, limits: ProbeLimits = ProbeLimits()): ProbeReport   // never throws for link or adapter trouble; always closes the session
    val headerKind: HeaderKind?                                                               // for Redactor.export
}
```

What each scenario does. A failed step is recorded and the run moves on, unless the step says it ends the run.

- **Every scenario starts** with `ATZ` (`resetTimeoutMs`), `ATE0`, `ATL0`, `ATH1`, `ATM0`, `ATI`, and `AT@1`. If `ATZ` and `ATI` both end in `Timeout` or `Disconnected`, the run ends: `complete = false`, `stoppedBecause = "no adapter answered"`.
- **STANDBY_CHECK:** one `ATRV`, then done.
- **START_CAPTURE:** `ATRV` in a loop, with no OBD request at all, until `stopRequested()` or `startCaptureMs`. Every read goes on the timeline, and `voltage` holds the count, minimum, maximum, and reads per second.
- **FULL:**
  1. Voltage: `voltageReads` back-to-back `ATRV` reads.
  2. Protocol: `ATTP0`, then `0100` with `searchTimeoutMs`. If `ATTP0` is `Unknown`, try `ATTP` 6, 8, 7, 9, 2, 1, 3, 4, and 5 in turn, each followed by `0100`. On success record `ATDPN`, `ATDP`, and the time the search took. If nothing answers, record `searchFailedAfterMs` and end the run with `stoppedBecause = "no ECU answered (ignition off?)"`.
  3. Discovery: `0100`, then `0120`, `0140`, and on to `01C0`, for as long as any ECU's bitmap says the next range exists. `ecus` lists each ECU with its supported PIDs.
  4. Modes: `0900`, `0902`, `03`, `07`, `0A`, `0600`, and `020200`. `modes` maps each wire to its reply kind, `dtcs` maps `"stored"`, `"pending"`, and `"permanent"` to decoded codes as `"7E8:P0143"`, and `vinRead` says whether a VIN decoded. The VIN itself is never stored in the report.
  5. Values: each PID from `Pids.fast`, `Pids.slow`, and `Pids.oncePerTrip` that some ECU supports, read once.
  6. Rates, `rateRequests` requests each unless noted, and an experiment whose first three requests all fail is marked `supported = false` and abandoned:
     `single` (`010C`), `single-count` (`010C1`), `timing-auto2` (`ATAT2`, then `010C`, then `ATAT1`), `spaces-off` (`ATS0`, then `010C`, then `ATS1`), `multi-2` (`010C0D`), `multi-6` (six supported PIDs), and `cycle` (for `cycleMs`: the fast PIDs, then the next slow PID in rotation, repeated). The two `multi` experiments run only on CAN. `valuesPerSecond` counts decoded PID values.
- **SHUTDOWN_CAPTURE:** protocol as in FULL step 2, then alternate `010C` and `ATRV` until `stopRequested()`, or until `shutdownCaptureMs` after the first reply to `010C` that is not `Data`. Every exchange goes on the timeline with its reply kind.
- `stopRequested()` is checked between exchanges in every scenario: the run ends with `stoppedBecause = "stopped by user"`. A `Disconnected` reply ends any run with `stoppedBecause = "link lost"`. Both leave `complete = false` and keep what was gathered.

- [ ] **Step 1: Write the failing tests** (all use `ReplayTransport(strict = false)`, `runTest`, and the virtual clock)

```kotlin
@Test fun `full probe on two ECUs`() {                   // synthetic-can-two-ecu.jsonl
    // complete == true; adapter.identity == "ELM327 v1.5"; protocol.headerKind == "CAN_11"
    // ecus.map { it.ecu } == listOf("7E8", "7E9"); 0x0C in ecus[0].supported
    // values has pid 0x0C from "7E8" with value 1726.0; vinRead == true; dtcs["stored"] == listOf("7E8:P0143")
    // rates.map { it.name } == listOf("single", "single-count", "timing-auto2", "spaces-off", "multi-2", "multi-6", "cycle")
    // rates.first { it.name == "single" }.ok == 30
}
@Test fun `report never holds the VIN`()                 // Json.encodeToString(report) does not contain FAKE_VIN
@Test fun `ignition off ends at the search with its duration`()   // synthetic-ignition-off.jsonl: searchFailedAfterMs != null,
                                                         // stoppedBecause == "no ECU answered (ignition off?)", voltage != null, rates.isEmpty()
@Test fun `ATTP0 unknown falls back to trying each protocol`()    // transcript answers "?" to ATTP0 and data after ATTP6: protocol.number == "6"
@Test fun `clone quirks still give a complete report`()  // synthetic-clone-quirks.jsonl: NULs after ATZ, echo never turns off, lower-case hex,
                                                         // "?" to AT@1, 010C1, and 0600: complete == true, modes["0600"] == "unknown",
                                                         // rates.first { it.name == "single-count" }.supported == false
@Test fun `no adapter answers`()                         // empty transcript with Fault.Stall on every exchange: stoppedBecause == "no adapter answered",
                                                         // virtual time elapsed <= 10_000, transport closed
@Test fun `link lost mid-run keeps what was gathered`()  // Fault.Disconnect at exchange 25: complete == false, stoppedBecause == "link lost",
                                                         // adapter != null, transport closed
@Test fun `stop request ends the run`()                  // stopRequested flips to true after 12 exchanges: stoppedBecause == "stopped by user"
@Test fun `start capture sends nothing but ATRV after setup`()    // every tx after the setup commands == "ATRV"; voltage.reads > 0
@Test fun `shutdown capture stops a fixed time after the engine stops answering`()
                                                         // transcript: 010C gives data 5 times, then NO DATA forever: the timeline's last t minus
                                                         // the first no-data t is within one exchange of shutdownCaptureMs
@Test fun `standby check`()                              // three-entry transcript: complete == true, voltage.reads == 1
@Test fun `a partial run still exports`()                // after the link-lost run, Redactor.export(recorded transcript, probe.headerKind) succeeds
@Test fun `every command any scenario sends is on the allowlist`()   // no RefusedCommandException in any test above (asserted via a wrapper that counts them)
```

- [ ] **Step 2:** Run the tests. Expected: compile failure.
- [ ] **Step 3:** Implement `ProbeReport.kt` and `Probe.kt`, and write the two remaining synthetic transcripts by hand.
- [ ] **Step 4:** Run the tests. Expected: all pass.
- [ ] **Step 5:** Commit.

### Task 8: TCP transport and the emulator in CI

**Files:**
- Create: `core/transport/TcpTransport.kt`
- Modify: `.github/workflows/app.yml` (emulator steps in the `core` job)
- Test: `core/transport/TcpTransportTest.kt`, `core/probe/EmulatorProbeTest.kt`

**Interfaces:**
- Produces: `class TcpTransport(private val host: String, private val port: Int) : Transport`. `open()` connects with a 5 s timeout, and a reader coroutine on `Dispatchers.IO` feeds `incoming` and closes it at end of stream or on error.

- [ ] **Step 1: Write the failing tests**

```kotlin
// TcpTransportTest (against a java.net.ServerSocket on an ephemeral port, no emulator needed)
@Test fun `bytes go both ways`()
@Test fun `server closing the socket closes incoming`()
@Test fun `close unblocks the reader and is safe to call twice`()
@Test fun `open to a dead port throws IOException`()

// EmulatorProbeTest, enabled only when the environment variable DIPSTICK_EMULATOR is set (host:port)
@Test fun `full probe against the emulator`() {
    // complete == true; adapter.identity starts with "ELM327"; protocol != null; ecus is not empty
    // values holds a decoded 0x0C; no RefusedCommandException
    // Redactor.export(...) succeeds, and the exported text does not contain the VIN the emulator's car scenario serves
}
```

- [ ] **Step 2:** Run the tests. Expected: compile failure.
- [ ] **Step 3:** Implement `TcpTransport`.
- [ ] **Step 4:** Locally: make a virtualenv in the session's scratchpad directory (outside the repo) with `uv venv`, `uv pip install ELM327-emulator==4.0.1` into it, start `python -m elm -s car -n 35000 -b emulator.log` in the background, run `DIPSTICK_EMULATOR=127.0.0.1:35000 ./gradlew :core:test`, then stop the emulator with SIGINT (only that process, by its PID). Expected: all pass. If the emulator answers a probe command with `?`, that is a finding to note in the PR, not a failure, unless it breaks one of the assertions above.
- [ ] **Step 5:** In the `core` job: set up Python, `pip install ELM327-emulator==4.0.1`, start the emulator the same way, wait for the port, run the tests with `DIPSTICK_EMULATOR` set, stop it, and upload `emulator.log` when the job fails.
- [ ] **Step 6:** Commit and push. Expected: `core` green with the emulator test reported as run, not skipped.

### Task 9: The Android app

**Files:**
- Modify: `app/settings.gradle.kts` (include `:android`), `app/gradle/libs.versions.toml`, `.github/workflows/app.yml` (job `android`)
- Create: `app/android/build.gradle.kts`, `app/android/src/main/AndroidManifest.xml`, `app/android/src/main/res/xml/file_paths.xml`
- Create: `.../android/BluetoothSppTransport.kt`, `ProbeViewModel.kt`, `MainActivity.kt`, `Export.kt`
- Test: `app/android/src/test/.../android/ProbeViewModelTest.kt`

**Interfaces:**
- Consumes: `Transport`, `GuardedTransport`, `ElmSession`, `TranscriptRecorder`, `Probe`, `Scenario`, `ProbeReport`, `Redactor`, `Transcript`, `TranscriptHeader`.
- Produces:

```kotlin
class BluetoothSppTransport(private val device: BluetoothDevice) : Transport
    // UUID 00001101-0000-1000-8000-00805F9B34FB. open() tries a secure RFCOMM socket, then an insecure one.

data class PairedDevice(val id: Int, val name: String)          // id is an index into the paired list; the address never leaves this module
sealed interface ScreenState {
    data class Blocked(val reason: String) : ScreenState        // "Bluetooth is off", "Allow Nearby devices for Dipstick in Settings", "Pair the adapter in Bluetooth settings first"
    data class Ready(val devices: List<PairedDevice>) : ScreenState
    data class Running(val scenario: Scenario, val progress: String, val exchanges: Int) : ScreenState
    data class Finished(val report: ProbeReport, val exportReady: Boolean, val exportError: String?) : ScreenState
}
class ProbeViewModel(private val bluetooth: BluetoothGateway, private val exports: ExportStore) : ViewModel() {
    val state: StateFlow<ScreenState>
    fun refresh(); fun start(deviceId: Int, slot: String, scenario: Scenario); fun stop()
}
interface BluetoothGateway {                                    // the real one wraps BluetoothAdapter; the test one is a fake
    fun status(): String?                                       // null when usable, else the Blocked reason
    fun paired(): List<PairedDevice>
    fun transportFor(deviceId: Int): Transport
}
interface ExportStore { fun save(name: String, text: String) }  // real one: getExternalFilesDir("exports"), name "probe-<slot>-<scenario>-<n>.jsonl"
```

The screen is one Compose column: the blocked reason or the paired-device list, a car slot picker (A, B, or C), four scenario buttons, a Stop button and progress line while running, then the report (adapter, protocol, ECUs with PID counts, mode results, values, and the rate list) and a Share button that sends the exported file through a `FileProvider`. The window keeps the screen on while a scenario runs. The manifest asks only for `BLUETOOTH_CONNECT`. Device names are shown on screen and written nowhere. `applicationId` is `io.github.sdnick484.dipstick`, with default debug signing.

- [ ] **Step 1:** Unpack the Android command-line tools into `~/Android/Sdk` (checksum checked against Google's page), then stop for owner step 3 (the licence). Then install `platform-tools`, the current platform, and build-tools with `sdkmanager`, and write `app/local.properties` (git-ignored).
- [ ] **Step 2: Write the failing tests** (JVM, with a fake `BluetoothGateway` that hands out a `ReplayTransport`)

```kotlin
@Test fun `bluetooth off is Blocked with its reason`()           // status() returns "Bluetooth is off" -> state is Blocked("Bluetooth is off")
@Test fun `permission denied is Blocked and start does nothing`()
@Test fun `no paired devices is Blocked`()                       // "Pair the adapter in Bluetooth settings first"
@Test fun `a run goes Ready, Running, Finished and saves an export`()   // ExportStore received one file named "probe-A-full-1.jsonl"
@Test fun `the saved export has no device name`()                // the fake device is named "OBDII-secret"; the saved text does not contain it
@Test fun `stop during a run finishes with stopped by user and still saves`()
@Test fun `a VIN leak blocks the export and says so`()           // transcript crafted so Redactor.export throws: exportReady == false, exportError != null
@Test fun `transport that fails to open finishes with a readable reason`()
```

- [ ] **Step 3:** Run `./gradlew :android:testDebugUnitTest`. Expected: compile failure.
- [ ] **Step 4:** Implement the module. Extend `OnlyWriterTest`'s scan to `app/android/src/main`.
- [ ] **Step 5:** Run `./gradlew :core:test :android:testDebugUnitTest :android:lintDebug :android:assembleDebug`. Expected: all pass, and `app/android/build/outputs/apk/debug/android-debug.apk` exists.
- [ ] **Step 6:** Add the `android` CI job (Temurin 21, the same Gradle command, and the APK uploaded as an artifact). Commit and push. Expected: `core`, `android`, and `privacy` green.

### Task 10: Runbook, car runs, and results

**Files:**
- Create: `docs/probe-runbook.md`, `docs/probe-results.md`
- Create (after the runs): `app/core/src/test/resources/transcripts/car-<slot>-<scenario>.jsonl`, `core/probe/RealTranscriptReplayTest.kt`
- Modify (after the runs): `docs/design.md` (sections 5 and 9, with the measured numbers)

- [ ] **Step 1:** Write `docs/probe-runbook.md`. It says where each command runs (the Gentoo WSL terminal, or the phone), and uses placeholder addresses such as `192.0.2.10:37123`. Contents:
  - Install: on the phone, Settings, System, Developer options, Wireless debugging, "Pair device with pairing code". In WSL: `adb pair <address>`, `adb connect <address>`, and `adb install -r app/android/build/outputs/apk/debug/android-debug.apk`.
  - Pair the adapter in the phone's Bluetooth settings (the PIN is usually 1234 or 0000), then allow "Nearby devices" when the app asks.
  - Per car, in this order: (1) Standby check, before touching a car whose adapter has been plugged in for hours. (2) Start capture: ignition off, tap the button, start the engine, wait 30 s, tap Stop. (3) Full probe, engine idling. (4) Shutdown capture: tap the button, wait 20 s, switch the car off the normal way, and leave everything alone until the app says it has finished. (5) Full probe once more with the ignition off, which measures how long a failed search blocks.
  - The Sierra: the same list. If the full probe reports "no ECU answered" with the engine running, the adapter cannot speak J1850 VPW, and that is the result.
  - Getting the files off the phone, in WSL: `adb pull /sdcard/Android/data/io.github.sdnick484.dipstick/files/exports fixtures-local/`, with the Share button as the fallback.
- [ ] **Step 2:** Write `docs/probe-results.md` as a template with one section per car and these headings: adapter identity, protocol and search time, ECUs, supported PIDs from the logging set, modes answered, request rates per experiment, voltage read rate and the cranking minimum, what happened at shutdown, and standby behaviour. Commit and push.
- [ ] **Step 3 (owner):** Run the runbook in at least one car and pull the files.
- [ ] **Step 4:** For each pulled file run the VIN and field checks locally, show the owner a summary (entry count, commands seen, `findVins` result), and copy it into `resources/transcripts/` only when he says yes. Fix whatever first contact with the real adapter broke, each fix with a test that replays the transcript that exposed it.
- [ ] **Step 5:** Write `RealTranscriptReplayTest`: each committed real transcript replays in strict mode through the same scenario and gives a report equal to the one stored in its last line. Add fault runs on one real full-probe transcript: `Cut`, `Stall`, `Garbage`, and `Disconnect` at the middle exchange each end with a report and no exception.
- [ ] **Step 6:** Fill in `docs/probe-results.md`, and update `docs/design.md` with the numbers that were left open: the fast and slow polling rates, whether multi-PID requests and reply counts are used, the `ATRV` rate for the voltage-only stage, and the trip-end timings. If the adapter cannot reach about four requests per second, say so and lengthen the slow interval as section 5 of the design directs.
- [ ] **Step 7:** Commit and push. Expected: all three jobs green. Log the work in Workbench (`dipstick`), with the PR as the URL and "owner reviews and merges the Phase 0 PR" as what is waiting.

## Changes made during execution

What differs from the task text above.

- The VIN request (`0902`) is the last request of a full run, followed only by an adapter reset (`ATZ`). The export blanks every reply recorded after the first mode 09 request other than `0900`. Reason: a late or split VIN reply could otherwise land in a later entry that the redactor would not recognise.
- A rebuilt VIN reply has its legacy line checksums and its CAN frame padding set to `00`, because a checksum computed over the real VIN narrows it down.
- The export also refuses any entry with a line whose last seven bytes look like VIN characters, and any 17-character run of VIN-alphabet characters in the report. Numbers in the report are rounded to three decimals so they cannot trip that check.
- The session waits for the link to go quiet (`settle`) before its first command, and after any exchange that timed out.
- `TranscriptRecorder` takes no clock: times come from the exchanges. `ReplayTransport` gained a reply delay, and in loose mode repeats the last entry for a command.
- If `ATZ` gets no answer, `ATI` is tried next, and the run ends if that is silent too.
- A capture ended with Stop counts as complete once the capture itself has begun; a stop during setup or the protocol search does not. The shutdown capture has a 15 minute limit (`maxCaptureMs`).
- CAN frames longer than 8 bytes are rejected as malformed.
- The Android module is included in the build only when an SDK is found, and was compiled and tested in CI only. `minSdk` stayed 34. Connecting to the adapter has a 10 s budget in total. Android unit tests use JUnit 4.
- The emulator is installed in CI with `GITHUB_RUN_NUMBER` unset, because its build script appends that number to its version.
- Implementers committed and the controller pushed, except for the Android task, which pushed its own commits to get CI results.
- `BUS INIT: ... OK` banner lines are dropped, and a stray prompt with nothing collected is ignored.
- A padded single frame is never treated as a VIN fragment. A refused export falls back to a file with every reply left out (`-blanked.jsonl`).
- The protocol search timeout is 30 s. Each fallback protocol gets 12 s, and they are tried in the order 6, 7, 8, 9, 2, 1, 3, 4, and 5.
- The report gained `setup` and `searchFailedKind`, and transcript entries gained `ms`.
- The allowlist was trimmed to the commands actually sent: `ATD`, `ATAT0`, `ATIGN`, `ATPC`, `ATST`, and `ATTPA` to `ATTPC` were removed.
- The shutdown capture's 3 minute countdown restarts if the engine answers again.
- An unexpected error inside a run ends it as `internal error (<exception class name>)`, and what was gathered is still exported.
- A mode's result can be `negative`.
- A failed connection reports `could not connect to the adapter`, separate from `no adapter answered`.
- The transcript header's `app` value carries the build's short commit (`local` for a local build).

## Self-Review Notes

- Spec coverage: section 9's Phase 0 list maps to Task 7 (adapter version, protocol, ECUs, supported PIDs, rates, single against multi-PID, timing, `ATRV`, modes 02, 06, and 09, search blocking, and shutdown), Task 6 (transcript and VIN rules from item 9), Task 2 (read-only guard from section 5), Tasks 3 to 5 and 8 (section 8's parser, replay, and emulator tests), and Task 10 (runs, fixtures, and results). The standby check from item 8 is the `STANDBY_CHECK` scenario.
- Not in Phase 0, by design: the foreground service, Room, uploads, car identity, trips, and anything on the server.
- Mid-trip disconnect and reconnect (section 8) is only half covered here: the `Disconnect` fault and the probe's clean stop. Reconnect with backoff belongs to Phase 1's trip state machine.
