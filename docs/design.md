# Dipstick design

Status: draft for approval, 2026-12-31. No code is written until this is approved. After approval
the next step is a plan for Phase 0 only.

"Dipstick" is a working name. One repo: `app/` (Android), `server/` (receiver and MCP tools),
`deploy/` (the server's deploy manifest), and `docs/`.

## 1. Purpose

Spot car problems that develop over months: fuel trims drifting, an engine running hotter, battery
or charging voltage sagging, and new trouble codes. A phone in the car logs OBD-II data from a
Bluetooth adapter, uploads it later to a small self-hosted receiver, and read-only MCP tools answer
questions such as "has the long-term fuel trim at warm idle moved since spring?".

Non-goals: live dashboards, performance tuning, repairs, and GPS or location of any kind in v1.

Anti-goals (a build that does any of these has failed, even if it works):

- It sends anything to a car that is not a read request.
- It needs attention during a drive after it has been started.
- It puts a VIN, a token, a hostname, or real trip data in the repo or in a log.
- It adds a per-request LLM call, a paid API, or a paid service.

## 2. Hardware and constraints

- Phone: Pixel 9 Pro XL. One device, installed with `adb`, never the Play Store. `minSdk` can be
  the phone's current Android release, which removes all legacy Bluetooth permission handling.
- Adapter: KOBRA OBDII, Bluetooth Classic (RFCOMM/SPP, UUID
  `00001101-0000-1000-8000-00805F9B34FB`), presumably an ELM327 clone. Version, supported protocols,
  and speed are unknown. Nothing in the design assumes them: Phase 0 measures them.
- Cars: a 2019 Honda Odyssey and a 2018 Audi SQ5 (CAN expected). A 1996 GMC Sierra (J1850 VPW
  expected) is best effort and never blocks v1.
- Server host: a small Alpine LXC (OpenRC) where RAM and disk are both tight. No development
  happens on that host.

## 3. What I think is wrong or missing in the brief

Each item ends with the change I proposed. The owner has since accepted all of them, with the
answers recorded in section 10.

1. **Docker is not how the existing apps run.** Workbench and Vigil run as OpenRC services from
   `/opt/<app>/current` and are deployed by ha-deploy's release mode (`deploy/app.toml`, `/healthz`
   reporting the commit, and a snapshot and rollback on every deploy). Docker on that host is used
   for the tunnel connector and two other services. A container here would cost image layers on a
   nearly full disk, a second deploy path, and no automatic deploys. Proposal: ha-deploy release
   mode, no Dockerfile.
2. **"Match their stack" has two answers.** Festival Planner is Flask, gunicorn, and SQLite with a
   hand-written `/mcp` endpoint. Workbench and the `mcp-server-*` family use the `mcp` SDK on
   uvicorn with modules synced from mcp-server-shared (`remote` for Cloudflare Access and
   `/healthz`, `logsafe`, and `tools`). This server has no web pages: it is one ingest route plus
   MCP tools. Proposal: the Workbench shape. See section 4.
3. **Module voltage will not show a sagging battery.** With the engine running, PID 42 reads
   what the charging system is putting out, so it reveals charging faults, not a weak battery. A
   weak battery shows in the resting voltage before a start and in the dip while cranking.
   Proposal: also read `ATRV` (the adapter's own measurement, which works with the ignition off).
   An ELM327 does one thing at a time, and a protocol search with the ignition off blocks for
   seconds, so a trip opens with a voltage-only stage: reset, then `ATRV` in a loop, with no OBD
   request until the voltage shows the engine has started (or a short timeout passes). One more
   reading is taken about 60 s after the engine stops. Started before cranking, a trip gets resting
   and cranking voltage. Started with the engine running, it still gets charging voltage and the
   reading after shutdown. Each trip records which case it was, so trends compare the same case.
   Charging voltage is not one number either: both modern cars lower alternator output under
   light load, so the summary keeps the spread (section 6), not just a median.
4. **"Engine off" is not "trip over".** The SQ5 has auto start-stop, so RPM 0 at a traffic light
   would end trips early. Also, polling a car after the ignition is off can keep modules awake.
   Proposal: a trip ends when the ECU stops answering for 20 s (ignition off), when RPM has been 0
   for 5 minutes with the ECU still answering, or when the link is lost and reconnect gives up.
   Phase 0 records what each car and the adapter actually do at shutdown, and the numbers are set
   from that.
5. **Like-with-like needs PIDs the list leaves out.** Fuel trims only mean something in closed
   loop, and "warm" and "hotter" depend on run time and outside temperature. Proposal: also log,
   where supported, fuel system status (03), run time since start (1F), barometric pressure (33),
   ambient air temperature (46), and manifold pressure (0B, for an engine with no MAF sensor).
   Once per trip: monitor status with MIL and code count (01), distance with MIL on (21), and
   distance since codes were cleared (31).
6. **Trims reset, and a reset looks like drift.** Clearing codes (and on many cars disconnecting
   the battery) resets long-term trims. Proposal: the server marks a probable reset between two
   trips when PID 31 drops, when readiness monitors in PID 01 go from complete to incomplete, or
   when every long-term trim returns to about zero at once. No single signal catches every case
   (a battery disconnect need not reset PID 31). The compare tool reports a reset instead of
   comparing across it.
7. **The allowlist could safely be wider.** Mode 02 (freeze frame) and mode 06 (on-board monitor
   results, such as misfire counts and catalyst tests against their limits) are read requests with
   no side effects, and mode 06 is the best early warning OBD-II offers. Decided: 02 and 06 are on the
   allowlist from the start, the Phase 0 probe reports whether each car answers them, and whether
   to log them is decided after v1.
8. **The adapter itself is a risk the app cannot fix.** Pin 16 of the OBD port is always powered.
   A clone adapter left plugged in draws tens of milliamps and stays pairable with a fixed PIN, so
   anyone in Bluetooth range can send commands to the car, whatever our app refuses to send. It
   also slowly drains the battery we are trying to watch, which matters most for a truck that
   sits. Decided: one adapter per car, left plugged in, with this
   risk accepted. The probe records what it can see of standby behaviour (whether the adapter
   sleeps, and whether it still accepts a connection hours after the car was parked), so the
   choice can be revisited with data.
9. **"No real trip data in the repo" conflicts with "replayed Phase 0 transcripts in CI".** A
   transcript is real car data. Proposal: an exported transcript has only relative timestamps
   (milliseconds from the start), and never the adapter's address or any Bluetooth name. The
   recorder works on whole responses (everything up to the prompt), and the recording is held
   only in memory. The export never carries the real answer to a mode 09 request (other than the
   `0900` support bitmap): if it can parse the answer, it writes the same frame layout carrying a
   fixed fake VIN, so a replay still parses, and if it cannot, it writes a placeholder. It fails
   closed, because odd layouts are what Phase 0 exists to find. A stationary capture in that form
   is acceptable as a fixture, you review each one before it is committed, and a CI check
   reassembles every multi-frame answer in every fixture and fails on any VIN-shaped value other
   than the fake one (`FixtureVinTest`, in `:core`'s tests, run by the `core` job, is that check).
   If you say no, real transcripts stay in a git-ignored directory for local replay, and CI uses
   hand-written fixtures only.
10. **Which car is this?** The brief did not say how a trip is tied to a car. Decided: one
    adapter per car, so the phone maps each adapter to a nickname when it is first paired, and
    checks the VIN at connect where the car reports one (the 1996 truck probably has no mode 09).
    A mismatch, which means an adapter was moved, stops the trip from being filed under the wrong
    car and asks. The adapter's address and the VIN both stay on the phone.
11. **"Poll RPM and speed fast" needs a ceiling.** Here RPM and speed exist to classify the
    operating state (idle, cruise, engine off), and 1 Hz does that. A clone adapter manages a
    limited number of requests per second, far fewer on J1850, and every fast request is taken from
    the slow group. Proposal: a scheduler with a budget, not fixed timers. See section 5.

## 4. Approaches considered

**Collector.** Torque Pro as the collector was rejected before this doc (it is no longer
installable). A custom app stands.

**OBD parsing: kotlin-obd-api or our own.** The library is Apache-2.0 and maintained (v1.4.1 in
February 2026, commits through November 2026), so licence and upkeep are fine. It is still a poor
fit, for reasons in its design:

- It owns the read loop on raw streams and polls `available()`, so a dropped link looks like a
  timeout, and there is no place to record or replay a transcript.
- It assumes headers off and one ECU. Both modern cars will answer some requests from two ECUs,
  and those answers run together once whitespace is stripped. Trouble codes cannot be attributed
  to a module.
- Errors are found by substring match on the whole response and raised as exceptions. A truncated
  line that is still hex passes the check.
- It has no fuel system status and no multi-frame reassembly of its own (its VIN and trouble
  code commands strip frame bytes by fixed offsets), and it ships a "reset trouble codes" command.

Decision: our own parser. It is small (a line framer, ISO-TP reassembly, about 20 PID formulas, and
DTC decoding), and the hard parts are exactly the ones the test list in the brief targets. The
library's formulas are a useful cross-check in tests.

**Server shape.** Three options:

- A. Flask and gunicorn with a hand-written stateless `/mcp` (Festival Planner). Fewest
  dependencies, but it copies about 400 lines of MCP protocol code that has no shared source.
- B. One uvicorn process: `mcp` SDK tools plus one ingest route, with `remote`, `logsafe`, and
  `tools` synced from mcp-server-shared (Workbench). Access verification, `/healthz`, and read-only
  tool annotations are already written, tested, and kept in step by `shared.lock`.
- C. A Flask receiver plus a separate `mcp-server-dipstick` package that calls it over HTTP. Two
  processes on a host short of RAM, and two repos.

Decision: B. It is one process and reuses reviewed code on the part that faces the internet.

**Where "like with like" is computed.** On the phone (cannot be changed later without a new app
build), at query time from raw samples (slow, and heavy on a small host), or on the server at
ingest. Decision: at ingest, into small per-trip summaries, with the raw batches kept compressed so
summaries can be rebuilt when a definition changes.

**Upload path.** LAN only was considered (no public ingest route), but Android wants HTTPS, the
LAN has no certificate for this, and the MCP tools need the tunnel anyway. The brief's choice
stands: tunnel, Access service token, and a per-device bearer token.

**Auto-start (Phase 4).** A manifest receiver for the car's Bluetooth connection, or a Companion
Device association with presence observation. Both are allowed to start a `connectedDevice`
foreground service from the background. The choice is made in the Phase 4 plan, after Phase 1 has
shown how the service behaves beside Android Auto.

## 5. The app (Kotlin, Compose)

Two Gradle modules, so that everything below the UI is tested on the JVM with no Android emulator:

- `app/core`, pure Kotlin: transport interface, allowlist, framer, parser, session setup, poll
  scheduler, and trip state machine.
- `app/android`: Compose UI, the Bluetooth transport, the foreground service, Room, and
  WorkManager.

**Transport.** `Transport` is a byte stream with connect, write, read, and close. There are three
implementations: Bluetooth SPP, TCP (for the emulator), and replay (a recorded transcript, with
fault injection). The session hands each exchange to a recorder, which builds the transcript.

**Read only, enforced below the parser.** One class, the guarded transport, owns the only
reference to the output stream. It accepts a command only if the whole string matches the
allowlist:

- `01` plus one to six PIDs (a single PID may carry a reply count, as in `010C1`), `02` plus a
  PID and frame, `06` plus a monitor ID, `09` plus an info type, and bare `03`, `07`, and `0A`.
- An exact list of AT commands for setup and reading (reset, echo, linefeeds, spaces, headers,
  protocol try and describe, adaptive timing, adapter identity, and `ATRV`). Each entry
  has a comment saying why it is needed.
- Everything else is refused before a byte is written: mode 04, mode 08, every other service
  number (including the UDS services that write, reset, or unlock), AT commands that set headers
  or filters, change adapter memory, or monitor the bus, and any command with a carriage return,
  line feed, or non-hex character inside it.

Tests: a table of commands that must be refused, and a property test that anything accepted
matches the grammar. Callers build commands from a sealed type that has no way to express a
write, so the string check is the second barrier, not the only one.

**Session setup.** Reset, echo off, and the voltage-only stage (item 3). Then headers on, detect
the protocol without saving it to the adapter, read the adapter identity, and discover supported
PIDs
(`0100`, `0120`, and onward while the last bit says more) per responding ECU. Headers stay on so
every value and every trouble code is attributed to a module.

**Polling.** A loop, not timers: each cycle asks for the fast group (RPM and speed, target 1 Hz),
then as many of the slow group as the measured rate allows, in rotation, so that every slow PID is
read at least every 10 s. If the adapter and car accept several PIDs in one request (CAN only),
the scheduler uses that. The rotation follows the operating state: when the fast group shows a
warm idle (which may last only seconds on a car with auto start-stop), fuel trims and fuel system
status go to the front, so the condition that matters most is not the one with the fewest
samples. Phase 0 settles the real numbers. The listed set needs about four requests per second.
If the adapter cannot reach that, the slow interval is lengthened before anything else, and the
adapter is replaced only if it cannot hold a session or return multi-frame answers.

**Trip lifecycle.** Manual start button in v1. At start: car identity, supported PIDs, resting
voltage, and trouble codes (03, 07, and 0A, each per ECU). During: polling. At end (item 4):
trouble codes if the ECU still answers, the post-shutdown voltage, and the reason the trip ended.
A dropped link is retried with backoff (1 s doubling to 60 s, giving up after 10 minutes), and
samples resume in the same trip.

**Foreground service.** Type `connectedDevice`, with a notification that shows state and a stop
action. Testing beside Android Auto is part of Phase 1's acceptance, in both cars.

**Storage and upload.** Room is the source of truth on the phone. Each sample has the trip's
client-generated UUID, a millisecond offset from the trip's start on the monotonic clock, the
ECU, the PID, the raw data bytes, and the decoded value. The trip holds the UTC start time, so a
wall-clock jump mid-trip cannot scramble samples. WorkManager uploads closed batches (a few
minutes of samples each, gzip JSON, with a client-generated batch UUID). A batch is marked
uploaded only on a 200, and the server treats a repeat of the same batch UUID as success. Uploaded
data is pruned from the phone after 30 days.

**Secrets and identity on the phone.** The VIN, the adapter-to-nickname map, the server URL, the
bearer token, and the Access service token live only on the phone, encrypted with a Keystore key.
They are entered at runtime (paste, or a QR code printed by the server's CLI), never compiled in.

## 6. The server (Python)

**Shape.** One uvicorn process holding two separate ASGI apps, the way Workbench holds its MCP
server and its dashboard:

- The MCP server follows the mcp-server-shared pattern with nothing changed: `remote.build_app`
  serves the tools over Streamable HTTP with Cloudflare Access and `/healthz`, every tool carries
  the shared `READ_ONLY` annotation and a tier, and `remote`, `logsafe`, and `tools` come from
  mcp-server-shared via `scripts/sync_shared.py` and `shared.lock`. They are never edited here.
- The ingest route is a second, small app in front of which a dispatcher sends `/ingest/` paths.
  It has its own Access application and audience, wrapped in the shared `AccessMiddleware`, plus
  the bearer check. Neither app has the other's routes.

SQLite comes from the standard library. The one departure from the sibling servers is that this
is not published to PyPI as `mcp-server-dipstick`: the tools read the receiver's own database
file, so the server is only useful on the host that has the data.

**Ingest.** `POST /ingest/v1/batches`. The caller must pass Cloudflare Access (the phone sends
`CF-Access-Client-Id` and `CF-Access-Client-Secret`, and the server verifies the resulting
assertion and that the service token is one it knows) and must present `Authorization: Bearer`
with a per-device token. Tokens are created by a CLI on the host and stored only as hashes, so
one device can be revoked without touching another. A LAN request gets no exemption on this route.
The body is capped at 1 MiB, validated against a schema, and accepted once per batch UUID. The
phone's service token is admitted to the ingest route only, and the MCP route admits people only.

**Storage.** Two SQLite files under `/var/lib/dipstick`:

- `dipstick.db`: devices, cars (nickname and thresholds), trips, trouble-code readings, and
  per-trip summaries. Small, and snapshotted on each deploy.
- `raw.db`: each accepted batch as a compressed blob. Append-only and the larger file, so it is
  left out of deploy snapshots (`snapshot_exclude`) and covered by the nightly backup.

Rough size: about 12,000 samples per hour of driving. Kept as rows that is over 100 MB a year.
Kept as compressed batches it should be around a tenth of that. Phase 2 measures it.

**Conditions and summaries.** When a trip's batches arrive, the server tags stretches of the trip
with a condition and stores, per trip, condition, and metric: sample count, median, 10th and 90th
percentile. Starting definitions, per car and tunable once there is real data:

- `warm_idle`: coolant at or above 80 C, run time over 10 minutes, speed 0, RPM under 1000,
  closed loop, and held for 10 s.
- `warm_cruise`: coolant at or above 80 C, speed within 5 km/h of steady in the 90 to 115 km/h
  band for 30 s, and closed loop.
- `warm_up`: time from start to 80 C, recorded with the ambient temperature at start.
- `resting`, `cranking`, `charging`, and `after_shutdown` for voltage (item 3). For `charging`
  the 90th percentile is the figure to trend, since the median follows electrical load.

A sample is matched to the condition in force at its timestamp, since PIDs are read one after
another, not together.

**MCP tools, all read only.**

- `list_trips(car, since, limit)`
- `trip_summary(trip_id)`: duration, conditions seen, metrics, codes at start and end, and how
  the trip ended.
- `metric_trend(car, metric, condition, bucket)`: the median of per-trip medians per week or
  month, with the number of trips behind each point.
- `trouble_code_history(car)`: first seen, last seen, stored, pending, or permanent, and module.
- `compare_periods(car, recent, baseline)`: the change per metric and condition. It says so
  plainly when there are too few trips to compare, or when a trim reset falls between the two
  periods (item 6), and it never compares across conditions.

The tools return numbers and counts. Judging them is left to whoever is asking.

**Deploy.** ha-deploy release mode: `deploy/app.toml` at the repo root, a build script that
makes a relocatable venv from `server/`, an OpenRC init script, config in `/etc/dipstick`, and
data in `/var/lib/dipstick`. `app/` and `docs/` are in `ignore_paths`, so an app-only merge does
not redeploy the server. CI runs the release rehearsal (fresh install, and install over the
previous release with data and config surviving). Port, hostname, registry line, and the Access
applications are host-side steps for the first deploy, and are not in this repo.

## 7. Privacy

- No GPS, no location permission, and no Wi-Fi or cell identifiers.
- The VIN never leaves the phone and is never written to a transcript, a log, or an upload. The
  server knows a car only by its nickname.
- The probe redacts at export, from a recording held only in memory. A full run asks for the VIN
  last, and the export blanks every reply recorded after the first mode 09 request other than
  `0900`, so a late or split VIN reply cannot land in an entry the redactor does not recognise. In
  a rebuilt VIN reply, the legacy line checksums and the CAN frame padding are set to `00`, because
  a checksum computed over the real VIN narrows it down.
- The repo holds no tokens, hostnames, addresses, VINs, or real names. Tests use nicknames such as
  "Car A", and hosts such as `app.example.com`.
- Server logs go through `logsafe`. The app logs no payloads in release builds.
- Fixtures follow item 9 in section 3.

## 8. Testing

CI needs no car and no Android emulator.

- **Parser and framer:** byte-level fixtures for `NO DATA`, `SEARCHING...`, `?`, `STOPPED`,
  `UNABLE TO CONNECT`, `BUS INIT... ERROR`, truncated lines, a missing prompt, answers from two
  ECUs, multi-frame answers, and the non-CAN layout.
- **Allowlist:** the refusal tests in section 5.
- **Replay:** Phase 0 transcripts through the replay transport, with faults injected at chosen
  offsets: a stall, a cut line, garbage, and a disconnect mid-trip followed by a reconnect.
- **Emulator:** the TCP transport against Ircama/ELM327-emulator in CI, for the whole path from
  setup to a closed trip. It is CC BY-NC-SA 4.0, so it is installed from PyPI as a test tool and
  never copied or modified in this repo. It behaves like a well-made ELM327, so clone quirks are
  covered by replay, not by it.
- **Server:** pytest for ingest (auth, replays of the same batch, oversize and malformed bodies),
  summaries from synthetic trips with known answers, each MCP tool, and the release rehearsal.

## 9. Phases (one PR each)

0. **Probe app.** Connect, then show the adapter version, protocol, responding ECUs, supported
   PIDs, and samples per second. Export a transcript (item 9). It also measures what later phases
   depend on: single against multi-PID requests, timing settings, whether `ATRV` and modes 02, 06,
   and 09 answer, how fast `ATRV` can be read, how long a protocol search blocks with the
   ignition off, and what the car and adapter do when the engine and then the ignition are
   switched off. The probe is a stationary tool used with the screen on (no service, no driving).
   Run in each car, the results settle the polling rates and the trip-end rules. The PR stays open
   through the first car run, so the fixes that first contact with a clone adapter will need, the
   results, and the first fixtures land in it. Auto start-stop behaviour is first seen on Phase 1
   drives, and the trip-end rule is conservative until then.
1. **Trip logging** on the phone with a manual start: the service, the trip state machine, Room,
   and the Android Auto check.
2. **Receiver and uploads:** the server, its deploy, tokens, and WorkManager.
3. **MCP tools and trends:** conditions, summaries, and the five tools.
4. **Auto-start** when the phone connects to the car's own Bluetooth.

The Sierra is tried with the probe in Phase 0. If the adapter cannot speak J1850 VPW, which is
common for clones, the truck waits for a different adapter and nothing else changes.

## 10. Decisions

**Decided by the owner (2026-12-31):**

- The repo is public.
- The server is deployed with ha-deploy release mode, not Docker (item 1).
- The MCP server follows the mcp-server-shared pattern, in one process with the ingest route, and
  nothing is published to PyPI (item 2 and section 6).

- Modes 02 and 06 are on the allowlist (item 7).
- Sanitized probe transcripts may be committed as fixtures, each reviewed by the owner first
  (item 9). The repo is public, so a committed fixture is published.
- The extra PIDs and `ATRV` are logged (items 3 and 5).
- One adapter per car, left plugged in (items 8 and 10).

Nothing is open before Phase 0.

**Calls made in this doc that the brief did not make** (say so if any is wrong): our own parser,
summaries computed on the server at ingest with raw batches kept, the two SQLite files, the
voltage-only stage at the start of a trip, the state-aware polling rotation, the three trip-end
rules, a stationary probe whose PR stays open through the first car run, GitHub Actions for CI,
the MIT licence, and `io.github.sdnick484.dipstick` as the application ID (it is fixed from Phase
0 on, and the display name can still change).

**Left to the builder:** library versions, the exact AT list, the Room schema, batch size, the
upload network constraint, how the APK is signed for `adb install`, the wire format's field names,
and the condition thresholds' first values.
