# Probe results

What the probe measured, filled in from the exported files after the car runs (see [probe-runbook.md](probe-runbook.md)).

Each file's last line is `{"report": ...}`. The field names below are fields of that object. The lines before it are the transcript: one entry per command, with `t` (ms from the first command), `ms` (how long the exchange took), `tx`, `rx`, and `end`. The first line is the header, whose `app` value carries the build's short commit.

A file ending in `-blanked.jsonl` has every reply left out, because the export check suspected a VIN. The report line is left out too if it may hold the VIN.

To read a report, in the Gentoo WSL terminal, from the repo root:

```sh
tail -n 1 fixtures-local/pull-<date>/exports/probe-A-full-1.jsonl | python3 -I -m json.tool
```

## Adapter, all cars

Facts that do not depend on the car. If one unit behaves differently, note it in that car's section.

| Fact | Where it comes from | Value |
|---|---|---|
| Version it claims | `adapter.identity` (the `ATI` reply) | to be filled in after the run |
| Maker's description | `adapter.description` (the `AT@1` reply) | to be filled in after the run |
| Accepts `ATTP0` (automatic search) | transcript: the reply to `ATTP0` is not `?` | to be filled in after the run |
| Accepts `ATAT2` | `rates`, `timing-auto2`: 0 requests means refused | to be filled in after the run |
| Accepts `ATS0` | `rates`, `spaces-off`: 0 requests means refused | to be filled in after the run |
| Accepts a reply count (`010C1`) | `rates`, `single-count`: `supported` | to be filled in after the run |
| Accepts `ATM0` | `setup`: the kind of reply to `ATM0` (`unknown` means refused) | to be filled in after the run |

If `ATM0` is refused, a successful protocol search may be saved in the adapter's own memory.

## Car slot A

### Adapter identity

From `adapter.identity` and `adapter.description` in any run.

to be filled in after the run

### Protocol and search time

From `protocol.number`, `protocol.description`, `protocol.headerKind`, and `protocol.searchMs` in the engine-idling full probe, and `searchFailedAfterMs` and `searchFailedKind` in the ignition-off full probe.

to be filled in after the run

### ECUs

From `ecus[].ecu` and the size of each `ecus[].supported` in the engine-idling full probe.

to be filled in after the run

### Supported PIDs from the logging set

From `ecus[].supported`, which lists PIDs in decimal.

- Fast: `0C` (12), `0D` (13)
- Slow: `03` (3), `04` (4), `05` (5), `06` (6), `07` (7), `08` (8), `09` (9), `0B` (11), `0F` (15), `10` (16), `11` (17), `1F` (31), `33` (51), `42` (66), `46` (70)
- Once per trip: `01` (1), `21` (33), `31` (49)

to be filled in after the run

### Modes answered

From `modes` (command to reply kind: `0900`, `0902`, `03`, `07`, `0A`, `0600`, and `020200`) and `vinRead` in the engine-idling full probe. A kind of `negative` means the ECU answered with a refusal.

to be filled in after the run

### Request rates per experiment

From `rates[]` in the engine-idling full probe: `requestsPerSecond`, `valuesPerSecond`, `medianMs`, `p95Ms`, `ok` of `requests`, and `failures`. The `multi` experiments run only on CAN.

| Experiment | Requests/s | Values/s | Median ms | p95 ms | ok/requests | Failures |
|---|---|---|---|---|---|---|
| `single` | to be filled in after the run | | | | | |
| `single-count` | to be filled in after the run | | | | | |
| `timing-auto2` | to be filled in after the run | | | | | |
| `spaces-off` | to be filled in after the run | | | | | |
| `multi-2` | to be filled in after the run | | | | | |
| `multi-6` | to be filled in after the run | | | | | |
| `cycle` | to be filled in after the run | | | | | |

### Voltage read rate and the cranking minimum

Read rate from `voltage.perSecond` and `voltage.reads` in the full probe. Cranking minimum from `voltage.min` in the start capture, checked against the `value` of each point in its `timeline`.

to be filled in after the run

### What happened at shutdown

From the shutdown capture: `timeline[]` (`t`, `wire`, `kind`, and `value`), `complete`, and `stoppedBecause`. Note when `010C` stopped returning `data`, what it returned instead, and how the voltage moved.

to be filled in after the run

### Standby behaviour

From the standby check: `complete`, `stoppedBecause`, and `voltage.min`, plus how long the adapter had been plugged in (from the owner).

to be filled in after the run

## Car slot B

### Adapter identity

From `adapter.identity` and `adapter.description` in any run.

to be filled in after the run

### Protocol and search time

From `protocol.number`, `protocol.description`, `protocol.headerKind`, and `protocol.searchMs` in the engine-idling full probe, and `searchFailedAfterMs` and `searchFailedKind` in the ignition-off full probe.

to be filled in after the run

### ECUs

From `ecus[].ecu` and the size of each `ecus[].supported` in the engine-idling full probe.

to be filled in after the run

### Supported PIDs from the logging set

From `ecus[].supported`, which lists PIDs in decimal (the logging set is listed under slot A).

to be filled in after the run

### Modes answered

From `modes` (`negative` means the ECU refused) and `vinRead` in the engine-idling full probe.

to be filled in after the run

### Request rates per experiment

From `rates[]` in the engine-idling full probe.

| Experiment | Requests/s | Values/s | Median ms | p95 ms | ok/requests | Failures |
|---|---|---|---|---|---|---|
| `single` | to be filled in after the run | | | | | |
| `single-count` | to be filled in after the run | | | | | |
| `timing-auto2` | to be filled in after the run | | | | | |
| `spaces-off` | to be filled in after the run | | | | | |
| `multi-2` | to be filled in after the run | | | | | |
| `multi-6` | to be filled in after the run | | | | | |
| `cycle` | to be filled in after the run | | | | | |

### Voltage read rate and the cranking minimum

From `voltage.perSecond` and `voltage.reads` in the full probe, and `voltage.min` and `timeline[]` in the start capture.

to be filled in after the run

### What happened at shutdown

From `timeline[]`, `complete`, and `stoppedBecause` in the shutdown capture.

to be filled in after the run

### Standby behaviour

From `complete`, `stoppedBecause`, and `voltage.min` in the standby check, plus how long the adapter had been plugged in.

to be filled in after the run

## Car slot C

For the truck, in whichever slot it is, best effort: "no ECU answered" with the engine running is a complete answer.

### Adapter identity

From `adapter.identity` and `adapter.description` in any run.

to be filled in after the run

### Protocol and search time

From `protocol.number`, `protocol.description`, `protocol.headerKind`, and `protocol.searchMs` in the engine-idling full probe, and `searchFailedAfterMs` and `searchFailedKind` in any run that found no ECU.

to be filled in after the run

### ECUs

From `ecus[].ecu` and the size of each `ecus[].supported` in the engine-idling full probe.

to be filled in after the run

### Supported PIDs from the logging set

From `ecus[].supported`, which lists PIDs in decimal (the logging set is listed under slot A).

to be filled in after the run

### Modes answered

From `modes` (`negative` means the ECU refused) and `vinRead` in the engine-idling full probe.

to be filled in after the run

### Request rates per experiment

From `rates[]` in the engine-idling full probe.

| Experiment | Requests/s | Values/s | Median ms | p95 ms | ok/requests | Failures |
|---|---|---|---|---|---|---|
| `single` | to be filled in after the run | | | | | |
| `single-count` | to be filled in after the run | | | | | |
| `timing-auto2` | to be filled in after the run | | | | | |
| `spaces-off` | to be filled in after the run | | | | | |
| `multi-2` | to be filled in after the run | | | | | |
| `multi-6` | to be filled in after the run | | | | | |
| `cycle` | to be filled in after the run | | | | | |

### Voltage read rate and the cranking minimum

From `voltage.perSecond` and `voltage.reads` in the full probe, and `voltage.min` and `timeline[]` in the start capture.

to be filled in after the run

### What happened at shutdown

From `timeline[]`, `complete`, and `stoppedBecause` in the shutdown capture.

to be filled in after the run

### Standby behaviour

From `complete`, `stoppedBecause`, and `voltage.min` in the standby check, plus how long the adapter had been plugged in.

to be filled in after the run
