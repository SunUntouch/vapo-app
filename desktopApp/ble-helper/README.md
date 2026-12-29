# VapoBleHelper

A small .NET console program that gives the Kotlin/JVM desktop app Bluetooth LE access on Windows.
The JVM has no usable BLE API, so the app starts `VapoBleHelper.exe` as a child process and talks to it
over stdin/stdout, one JSON object per line. The helper uses the WinRT API `Windows.Devices.Bluetooth`
(no extra NuGet packages; the projection comes with the `net10.0-windows10.0.22621.0` target framework).

The wire format is specified in [PROTOCOL.md](PROTOCOL.md); that file is the contract with the Kotlin side
(`WindowsBlePlatform`).

## Layout

```
ble-helper/
  PROTOCOL.md                  contract with the Kotlin app
  VapoBleHelper.slnx           solution
  src/VapoBleHelper/
    Program.cs                 stdin loop, wiring, exit on quit / stdin closed
    Protocol/                  wire format: message types + source-generated JSON context,
                               request parser, serialized line writer, address/UUID formats
    Dispatch/                  IBleBackend / IBleEventSink, RequestDispatcher (validation,
                               one reply per request, connect timeout), event-to-JSON sink
    Cleanup/                   LinkRelease (release step by step, no step can stop the others),
                               LateResult (releases what a given-up operation still delivers)
    WinRt/                     WinRtBleBackend (watcher, radio, connections), WinRtConnection
                               (device + GattSession + services + characteristics), GATT errors
    Properties/PublishProfiles/win-x64.pubxml
  tests/VapoBleHelper.Tests/   xUnit tests for everything that needs no radio (fake backend)
```

Everything above `WinRt/` is plain .NET and is tested against `FakeBackend`; only `WinRt/` touches the radio.

## Commands

The .NET 10 SDK is needed; `global.json` picks it when newer ones are installed too. Example for a portable one that is
not on the PATH:

```bash
export DOTNET_ROOT=C:/Tools/dotnet
DOTNET=/c/Tools/dotnet/dotnet.exe

$DOTNET build VapoBleHelper.slnx -m:1
$DOTNET test VapoBleHelper.slnx -m:1
$DOTNET format VapoBleHelper.slnx --verify-no-changes
$DOTNET publish src/VapoBleHelper -p:PublishProfile=win-x64 -m:1
```

`publish` writes one self-contained, trimmed single file `publish/VapoBleHelper.exe` (win-x64, about 14 MB,
no .NET installation needed on the target). The Gradle installer bundles that file. The .NET runtime inside has the version
that the installed SDK brings, and no scan checks it: use the newest patch for a release (`dotnet sdk check`).

The program still runs on Windows 10 from version 2004 (`SupportedOSPlatformVersion` 10.0.19041.0); what needs the newer
API is asked for with `OperatingSystem.IsWindowsVersionAtLeast`.

The Windows SDK projection is pinned to `10.0.22621.87` (`WindowsSdkPackageVersion`): the SDK's default
`.57` produces IL2104 trim warnings for `WinRT.Runtime` and `Microsoft.Windows.SDK.NET`, `.87` none.

## Trying it by hand

Pipe JSON lines in; replies and events come out on stdout, log text on stderr:

```bash
( echo '{"id":1,"op":"hello"}'
  echo '{"id":2,"op":"adapter"}'
  echo '{"id":3,"op":"scanStart"}'
  sleep 10
  echo '{"id":4,"op":"scanStop"}'
  echo '{"id":5,"op":"quit"}' ) | ./publish/VapoBleHelper.exe
```

Expected output: the `hello` and `adapter` replies, then `{"event":"adv",...}` lines for every advertisement
nearby, then `{"id":4,"ok":true}` and `{"id":5,"ok":true}`. Closing stdin (end of the pipe) also ends the
helper after disconnecting everything.

Careful with real devices: the Venty accepts only one connection, so `connect` takes it away from the phone.

## Behaviour worth knowing

- Requests run concurrently; every reply carries its request's `id`. All stdout lines go through one lock.
- A scan remembers the address type (public / random) of each advertiser; `connect` uses it, and tries
  `Random` then `Public` for an address it has not seen.
- While connecting and for 5 s after it the helper asks Windows 11 for a short radio interval (`FastInterval`): discovery is
  one question per radio slot, and at Windows' own 60 ms the Volcano Hybrid took 8.4 s instead of 2.4 s. Afterwards Windows
  chooses again, to save the battery of the Venty. Windows 10 has no such API.
- In an active scan the name often comes only in the scan response: the helper remembers the last
  non-empty name per address and puts it into later adverts of that address that carry no name.
- When a device drops the link by itself, the helper releases all WinRT objects of that connection
  (so `MaintainConnection` does not bring it back) and sends `connection` `Disconnected`; reconnecting is
  the app's job.
- Releasing a link (`disconnect`, a lost link, a failed `connect`): `MaintainConnection` off, then services, session and device, each as
  its own step with 0.5 s. A step that throws or hangs is logged and left behind; before, it kept the
  session alive, and with it the link, while the helper had already forgotten it (inbox/vapo-app#114).
- After `disconnect` the helper looks at 2, 10 and 60 s whether Windows still has the link and logs
  "STILL CONNECTED" then. The app shows stderr in its Bluetooth log (History → Protocol) as "helper: …".
- At logoff Windows ends the helper after the app (`SetProcessShutdownParameters`), so the app can still switch
  pump and heater off.
- Services whose characteristics Windows refuses to list (e.g. protected system services) are skipped
  and logged to stderr instead of failing the whole connect.
