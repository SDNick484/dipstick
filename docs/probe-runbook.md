# Probe runbook

How to install the probe app, run it in each car, and get the transcripts back.

Every command block says where it runs. "The Gentoo WSL terminal" means the desktop's Gentoo, from the repo root. "Windows PowerShell" means the desktop's Windows side (Start menu, type "PowerShell"). "On the phone" means the Pixel.

## Before you start

- Do every run outdoors, in park with the parking brake set. Several runs need the engine running.
- The app sends read requests only. Nothing is ever written to the car.
- **Pull or share every export before you install a new build.** Each CI build is signed with a fresh debug key, so installing it over an older one fails with a signature mismatch (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). The fix is to uninstall the app, which deletes its exports folder.
- The app calls the cars "Car A", "Car B", and "Car C" (slots A, B, and C). Pick a slot for each car and write down which is which. That mapping stays in your notes, not in the repo.
- The truck is best effort and must not hold up the other two cars.

## 1. Install `adb`

In the Gentoo WSL terminal:

```sh
sudo emerge --ask dev-util/android-tools
```

## 2. Connect the phone

The phone and the PC must be on the same network.

1. On the phone, if Developer options is not there yet: Settings, About phone, tap "Build number" seven times.
2. On the phone: Settings, System, Developer options, Wireless debugging. Turn it on, then tap "Pair device with pairing code". It shows an address and a six-digit code. **Keep this dialog open while you run the next step:** the code and the port expire when it closes.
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

### If `adb pair` cannot reach the phone from WSL

Use `adb` on the Windows side instead. Download "SDK Platform-Tools for Windows" from <https://developer.android.com/tools/releases/platform-tools> into your Downloads folder. Then, in Windows PowerShell:

```powershell
cd $HOME\Downloads
Expand-Archive .\platform-tools-latest-windows.zip -DestinationPath .
cd .\platform-tools
.\adb.exe pair 192.0.2.10:37123
.\adb.exe connect 192.0.2.10:40555
.\adb.exe devices
```

PowerShell also needs the Windows path of the repo's `fixtures-local`. In the Gentoo WSL terminal, from the repo root:

```sh
wslpath -aw fixtures-local
```

Keep that path. The PowerShell commands below use it in place of `<fixtures-local>`.

## 3. Install the app

If the app is already installed, first pull its exports (section 7).

There is no Android SDK on the desktop yet, so the APK comes from CI. In the Gentoo WSL terminal, from the repo root, find the latest run:

```sh
gh run list --branch phase-0-probe --workflow app --limit 1 --json databaseId,status,conclusion
```

`status` must be `completed`, `conclusion` must be `success`, and `databaseId` is the run ID (a number).

Then, in the same terminal, download and install, with that number in place of `<run-id>`. The `rm` clears the last download, which `gh` will not overwrite. `fixtures-local/` is git-ignored.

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

If you are using the PowerShell fallback, download in WSL as above, then install in Windows PowerShell, from the `platform-tools` folder:

```powershell
.\adb.exe install -r "<fixtures-local>\apk\android-debug.apk"
```

For a signature mismatch there, run `.\adb.exe uninstall io.github.sdnick484.dipstick` first.

Once an Android SDK is installed (`ANDROID_HOME`, or `sdk.dir` in `app/local.properties`), you can build locally instead. In the Gentoo WSL terminal, from the repo root, with JDK 21:

```sh
(cd app && ./gradlew :android:assembleDebug)
adb install -r app/android/build/outputs/apk/debug/android-debug.apk
```

A local build and a CI build have different keys, so switching between them also needs the uninstall.

### 3.1 Desk check, before the first car

This proves that the app starts and that you can get a file off the phone. You need one paired Bluetooth device that is **not** the adapter, for example headphones.

1. On the phone: open Dipstick and allow "Nearby devices". Check that the list of paired devices shows.
2. Pick the headphones (or other device), "Car A", and "Standby check". It ends quickly without a useful result, but it still saves an export.
3. Run the pull command in section 7 and check that `probe-A-standby_check-1.jsonl` arrives.
4. Remove that dummy file, because it is named like a real slot A result. In the Gentoo WSL terminal, from the repo root:

   ```sh
   find fixtures-local -name 'probe-A-standby_check-1.jsonl' -delete
   adb shell rm /sdcard/Android/data/io.github.sdnick484.dipstick/files/exports/probe-A-standby_check-1.jsonl
   ```

   If the second command is refused, the dummy stays on the phone and comes back with every pull. Write down its name and ignore it.

**If the pull fails at the desk, tap "Share" after every run, before "New run".** Share offers only the run that just finished, so it cannot rescue earlier ones. Send the file to the PC with Quick Share if you have it set up, or else send it to yourself however you normally do. Then move it into `fixtures-local/exports/`. For a file that landed in the Windows Downloads folder, in the Gentoo WSL terminal, from the repo root:

```sh
mkdir -p fixtures-local/exports
mv /mnt/c/Users/<you>/Downloads/probe-*.jsonl fixtures-local/exports/
```

## 4. Pair the adapter

1. Plug the adapter into the car's OBD port.
2. On the phone: Settings, Connected devices, Pair new device, and pick the adapter. The PIN is usually 1234 or 0000.
3. On the phone: open Dipstick.

The app lists paired devices by name only. If two adapters have the same name and you pick the wrong one, the run ends with "could not connect to the adapter" or "no adapter answered". Pick the other one.

## 5. How the screen works

1. Under "Adapter", tap the adapter. Under "Car", tap "Car A", "Car B", or "Car C". The four buttons under "Scenario" stay greyed out until both are picked.
2. While a run is going, the screen shows the current step, the number of exchanges, and a "Stop" button. Stop takes effect after the command or connection in progress.
3. When it ends, the screen shows "Complete" or "Incomplete", the reason if it ended early, the report, and a "Share" button if an export was saved. "New run" goes back.

- **Keep the app in front while a scenario runs.** There is no background service. The app keeps the screen on by itself during a run.
- If the screen shows "Bluetooth is off", "Allow Nearby devices for Dipstick in Settings", or "Pair the adapter in Bluetooth settings first", fix that and tap "Check again". The permission is under Settings, Apps, Dipstick, Permissions.

Exports are named `probe-<slot>-<scenario>-<n>.jsonl`, for example `probe-A-full-1.jsonl`.

## 6. Runs, per car

Do these on the phone, in this order. Check that the right car is selected before each one.

Roughly how long each takes, so you can spot a stuck run:

| Scenario | Duration |
|---|---|
| Standby check | a few seconds |
| Start capture | until you tap Stop, 90 s at most |
| Full probe, engine running | 1 to 4 minutes, depending on how fast the adapter answers |
| Full probe, ignition off | up to about a minute (the search alone may take 30 s) |
| Shutdown capture | ends 3 minutes after the engine stops answering, 15 minutes at most |

If the progress line has not changed for 2 minutes in a full probe, tap "Stop" and note it.

### 6.1 Standby check

Do this first, before touching a car whose adapter has been plugged in for hours: ignition off, nothing switched on. Tap "Standby check". It takes one voltage reading and ends.

**At the first car, tap "Share" next, then do one pull (section 7), before any other run.** That proves the export path on a real run before the long captures. The phone must be on the PC's network for the pull.

Note how long the adapter had been plugged in, and how long since the car was last driven. "Incomplete" is also a result here: note which message it shows.

- "could not connect to the adapter": the Bluetooth connection failed (the adapter may be asleep or out of range).
- "no adapter answered": the phone connected, but the adapter stayed silent.

If the adapter was only just plugged in, the run says nothing about standby: do it again on a later visit.

### 6.2 Start capture

1. Start with the ignition off. Tap "Start capture".
2. Wait for "Reading the battery voltage" and a rising exchange count.
3. Start the engine.
4. Wait 30 s, then tap "Stop".

It also ends by itself after 90 s, so do not wait long before starting the engine. Ending with Stop still counts as "Complete" once the capture itself has begun ("Reading the battery voltage"). A stop during setup does not.

### 6.3 Full probe, engine idling

Tap "Full probe" and wait. It reads the voltage, finds the protocol, reads the supported PIDs, trouble codes, and values, then times several request patterns. Its very last request is the VIN, followed by an adapter reset.

The VIN never leaves the phone: the export replaces it with a fake one, and blanks every reply recorded after that request.

### 6.4 Shutdown capture

1. With the engine still running, tap "Shutdown capture".
2. Wait for "Waiting for the engine to stop", then another 20 s.
3. Switch the car off the normal way.
4. Leave the car and the phone alone until the app says it has finished.

It ends by itself 3 minutes after the engine stops answering, with a hard limit of 15 minutes ("capture limit reached"). If it finishes less than 3 minutes after you switched off, note it and run it again. If you end it with Stop after "Waiting for the engine to stop" has appeared, it still counts as "Complete". A stop during setup or the protocol search does not.

### 6.5 Full probe, ignition off

With the ignition off, tap "Full probe" again. The expected result is "Incomplete", "no ECU answered (ignition off?)", and "The search failed after N ms". The search waits up to 30 s. That time, and the kind of reply it ended with (`searchFailedKind` in the report), are what this run measures. If it finds the car anyway, note that.

If the adapter refuses the automatic search, the app tries the protocols one at a time, 12 s each, so the run can take about 2 minutes.

### The truck (J1850, best effort)

Use the same list. If the full probe with the engine running reports "no ECU answered", try once more. If it says the same, the adapter cannot speak J1850 VPW, and that is the result: skip the shutdown capture, which would stop at the same search. Do not spend more time on it until the other two cars are done.

### When something goes wrong

- **"could not connect to the adapter" or "no adapter answered" right after a previous run:** wait a few seconds and try again.
- **"Replies were left out of the export because it may contain the VIN":** the app saved `probe-<slot>-<scenario>-<n>-blanked.jsonl`, with every reply left out. The report line is left out too if it may hold the VIN. Pull the file and mention it.
- **"internal error (...)" as the reason:** what was gathered is still exported. Send that file back.
- **"The export could not be saved":** note the car and the scenario.
- **The app closes by itself:** before rebooting the phone or reinstalling, in the Gentoo WSL terminal, from the repo root, save the crash log and send the file back:

  ```sh
  mkdir -p fixtures-local
  adb logcat -d -b crash > fixtures-local/crash.txt
  ```

  With the PowerShell fallback, in Windows PowerShell: `.\adb.exe logcat -d -b crash > "<fixtures-local>\crash.txt"`.

## 7. Get the files off the phone

Connect again if needed (section 2). Then, in the Gentoo WSL terminal, from the repo root:

```sh
dest="fixtures-local/pull-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$dest"
adb pull /sdcard/Android/data/io.github.sdnick484.dipstick/files/exports "$dest"/
find "$dest" -name 'probe-*.jsonl'
```

With the PowerShell fallback, in Windows PowerShell, from the `platform-tools` folder. Creating the directory first puts the files in `$dest\exports\`.

```powershell
$dest = "<fixtures-local>\pull-$(Get-Date -Format yyyyMMdd-HHmmss)"
New-Item -ItemType Directory -Force $dest
.\adb.exe pull /sdcard/Android/data/io.github.sdnick484.dipstick/files/exports $dest
```

Each pull gets its own directory because file numbering starts again at 1 after a reinstall.

If the pull does not work, use "Share" after every run, as in section 3.1.

### Check for a busy adapter

In the Gentoo WSL terminal, from the repo root, look for a reply of `STOPPED` or `?` directly after an entry whose `end` is `timeout`:

```sh
find fixtures-local -name 'probe-*.jsonl' -exec grep -h -A1 '"end":"timeout"' {} + | grep -E '"rx":"[^"]*(STOPPED|\?)'
```

No output is the good result. If anything prints, mention it: a command reached the adapter while it was still busy.

### Do not commit the files

Each file is checked first (a VIN scan and a field check). You get a summary, and a file is copied into the repo only when you say yes.

## What to send back

- The names of the pulled files, and the directory they are in.
- Which slot is which car. Tell Claude; it is not written into the transcripts.
- Anything the screen showed that looked wrong, including any `-blanked` file or "internal error".
- Any run that reported "could not connect to the adapter" or "no adapter answered".
- For each standby check: how long the adapter had been plugged in, and the time since the car was last driven.
- `fixtures-local/crash.txt`, if the app closed by itself.
