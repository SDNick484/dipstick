# Dipstick

Dipstick is a personal car data logger: an Android app that reads an ELM327 OBD-II adapter, and later a small self-hosted receiver. The goal is to spot car problems that develop over months, such as fuel trims drifting, the engine running hotter, or battery voltage sagging. The first phase is a probe app that reports what the adapter and each car can do.

Dipstick is read only: it never clears trouble codes or writes to the car.

"Dipstick" is a working name.

## Layout

- `app/`: the Gradle build. `app/core` is pure Kotlin with no Android dependency, and `app/android` is the probe app. Without an Android SDK, the build skips `app/android`.
- `scripts/`: repo tooling, including the privacy check.
- `docs/`: the design doc and plans.

To install and run the probe app, see [docs/probe-runbook.md](docs/probe-runbook.md).

## Tests

The tests need JDK 21 and no car.

```sh
cd app
./gradlew :core:test
```

Before committing, run the privacy check:

```sh
python3 scripts/privacy_check.py --staged
```

## Design

See [docs/design.md](docs/design.md).
