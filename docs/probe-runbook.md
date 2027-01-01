# Probe runbook

How to install the probe app, run it in each car, and get the transcripts back.

Every command block says where it runs. "The Gentoo WSL terminal" means the desktop's Gentoo, from the repo root. "On the phone" means the Pixel.

## Before you start

- Do every run with the car parked, outdoors or with the garage door open. Several runs need the engine running.
- The app sends read requests only. Nothing is ever written to the car.
- **Pull or share every export before you install a new build.** Each CI build is signed with a fresh debug key, so installing it over an older one fails with a signature mismatch (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). The fix is to uninstall the app, which deletes its exports folder.
- Cars are slot A, slot B, and slot C. The Sierra is slot C. It is best effort and must not hold up the other two.

## 1. Install `adb`

In the Gentoo WSL terminal:

```sh
sudo emerge --ask dev-util/android-tools
```

## 2. Connect the phone

The phone and the PC must be on the same network.

1. On the phone, if Developer options is not there yet: Settings, About phone, tap "Build number" seven times.
2. On the phone: Settings, System, Developer options, Wireless debugging. Turn it on, then tap "Pair device with pairing code". It shows an address and a six-digit code.
3. In the Gentoo WSL terminal, pair with that address. `adb` asks for the code. This is needed once.

   ```sh
   adb pair 192.0.2.10:37123
   ```

4. In the same terminal, connect. Use the address on the main Wireless debugging screen, which has a different port from the pairing one. The port changes when Wireless debugging is turned off and on.

   ```sh
   adb connect 192.0.2.10:40555
   adb devices
   ```

   `adb devices` should list the phone as `device`.

If `adb pair` cannot reach the phone from WSL, run the same `adb` commands from Windows with Google's "SDK Platform-Tools for Windows" zip: unzip it, open PowerShell (Start menu, type "PowerShell"), `cd` into the unzipped `platform-tools` folder, and type the commands there with `.\adb.exe` in place of `adb`. For local file paths, run `wslpath -w fixtures-local` in the Gentoo WSL terminal and use the Windows path it prints.

## 3. Install the app

If the app is already installed, first pull its exports (section 7).

There is no Android SDK on the desktop yet, so the APK comes from CI. In the Gentoo WSL terminal, from the repo root, find the latest run. It must show `completed` and `success`.

```sh
gh run list --branch phase-0-probe --workflow app --limit 1
```

Then, in the same terminal, download and install, with the run ID from that list in place of `<run-id>`. The `rm` clears the last download, which `gh` will not overwrite. `fixtures-local/` is git-ignored.

```sh
rm -rf fixtures-local/apk
gh run download <run-id> -n android-debug-apk -D fixtures-local/apk
adb install -r fixtures-local/apk/android-debug.apk
```

If the install fails with a signature mismatch, check that the exports are pulled, then, in the same terminal:

```sh
adb uninstall io.github.sdnick484.dipstick
adb install fixtures-local/apk/android-debug.apk
```

Once an Android SDK is installed (`ANDROID_HOME`, or `sdk.dir` in `app/local.properties`), you can build locally instead. In the Gentoo WSL terminal, from the repo root, with JDK 21:

```sh
(cd app && ./gradlew :android:assembleDebug)
adb install -r app/android/build/outputs/apk/debug/android-debug.apk
```

A local build and a CI build have different keys, so switching between them also needs the uninstall.

## 4. Pair the adapter

1. Plug the adapter into the car's OBD port.
2. On the phone: Settings, Bluetooth, pair a new device, and pick the adapter. The PIN is usually 1234 or 0000.
3. On the phone: open Dipstick and allow "Nearby devices" when it asks.

The app lists paired devices by name only. If two adapters have the same name and you pick the wrong one, the run ends with "no adapter answered". Pick the other one.

## 5. How the screen works

1. Under "Adapter", tap the adapter. Under "Car", tap "Car A", "Car B", or "Car C". The four buttons under "Scenario" stay greyed out until both are picked.
2. While a run is going, the screen shows the current step, the number of exchanges, and a "Stop" button. Stop takes effect after the command or connection in progress.
3. When it ends, the screen shows "Complete" or "Incomplete", the reason if it ended early, the report, and a "Share" button if an export was saved. "New run" goes back.

- **Keep the app in front while a scenario runs.** There is no background service. The app keeps the screen on by itself during a run.
- If the screen shows "Bluetooth is off", "Allow Nearby devices for Dipstick in Settings", or "Pair the adapter in Bluetooth settings first", fix that and tap "Check again". The permission is under Settings, Apps, Dipstick, Permissions.
- If it shows "The export was blocked because it may contain the VIN", nothing was saved. Note which car and scenario, and tell Claude.
- If it shows "The export could not be saved", note it too.

Exports are named `probe-<slot>-<scenario>-<n>.jsonl`, for example `probe-A-full-1.jsonl`.

## 6. Runs, per car

Do these on the phone, in this order. Check that the right car is selected before each one.

### 6.1 Standby check

Do this first, before touching a car whose adapter has been plugged in for hours: ignition off, nothing switched on. Tap "Standby check". It takes one voltage reading and ends.

Note how long the adapter had been plugged in, and how long since the car was last driven. "Incomplete" with "no adapter answered" is also a result (the adapter may be asleep): note it. If the adapter was only just plugged in, skip this and do it on a later visit.

### 6.2 Start capture

1. Start with the ignition off. Tap "Start capture".
2. Wait for "Reading the battery voltage" and a rising exchange count.
3. Start the engine.
4. Wait 30 s, then tap "Stop".

It also ends by itself after 90 s, so do not wait long before starting the engine. Ending with Stop still counts as "Complete".

### 6.3 Full probe, engine idling

Tap "Full probe" and wait. It reads the voltage, finds the protocol, reads the supported PIDs, trouble codes, and values, then times several request patterns. Its very last request is the VIN, followed by an adapter reset.

The VIN never leaves the phone: the export replaces it with a fake one, and blanks every reply recorded after that request.

### 6.4 Shutdown capture

1. With the engine still running, tap "Shutdown capture".
2. Wait for "Waiting for the engine to stop", then another 20 s.
3. Switch the car off the normal way.
4. Leave the car and the phone alone until the app says it has finished.

It ends by itself 3 minutes after the engine stops answering, with a hard limit of 15 minutes ("capture limit reached"). If you end it with Stop, it still counts as "Complete".

### 6.5 Full probe, ignition off

With the ignition off, tap "Full probe" again. The expected result is "Incomplete", "no ECU answered (ignition off?)", and "The search failed after N ms". That time is what this run measures. If it finds the car anyway, note that.

### The Sierra (slot C)

Use the same list. If the full probe with the engine running reports "no ECU answered", try once more. If it says the same, the adapter cannot speak J1850 VPW, and that is the result: skip the shutdown capture, which would stop at the same search. Do not spend more time on it until the other two cars are done.

## 7. Get the files off the phone

Connect again if needed (section 2, step 4). Then, in the Gentoo WSL terminal, from the repo root:

```sh
dest="fixtures-local/pull-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$dest"
adb pull /sdcard/Android/data/io.github.sdnick484.dipstick/files/exports "$dest"/
find "$dest" -name 'probe-*.jsonl'
```

Each pull gets its own directory because file numbering starts again at 1 after a reinstall.

The fallback is the "Share" button on the phone. It offers only the run that just finished, so use it before you tap "New run".

### Check for a busy adapter

In the Gentoo WSL terminal, from the repo root, look for a reply of `STOPPED` or `?` directly after an entry whose `end` is `timeout`:

```sh
grep -h -A1 '"end":"timeout"' fixtures-local/pull-*/exports/*.jsonl | grep -E '"rx":"[^"]*(STOPPED|\?)'
```

No output is the good result. If anything prints, mention it: a command reached the adapter while it was still busy.

### Do not commit the files

Each file is checked first (a VIN scan and a field check). You get a summary, and a file is copied into the repo only when you say yes.

## What to send back

- The names of the pulled files, and the directory they are in.
- Which slot is which car.
- Anything the screen showed that looked wrong.
- For each standby check: how long the adapter had been plugged in.
