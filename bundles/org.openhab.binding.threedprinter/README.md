# 3D Printer Binding

This binding integrates FDM 3D printers into openHAB, allowing you to monitor print status, temperatures, and job progress, and to control prints (pause, resume, cancel). Klipper and OctoPrint also allow adjusting temperatures, print speed, and fan speed; PrusaLink exposes these as read-only, since Buddy firmware does not expose an API to change them (see [Channels](#channels)).

Three printer firmware/server platforms are supported:

- **PrusaLink** — Prusa printers with Buddy Board running Buddy firmware (MK4(s), Core ONE, XL, Mini+, etc.)
- **Klipper** — Klipper firmware printers accessed via Moonraker with WebSocket updates and REST synchronization
- **OctoPrint** — Any printer managed by an OctoPrint server

## Tested Hardware

This binding has been tested against:

- **Prusa MK4** running PrusaLink server 2.1.2 / Buddy firmware 6.5.7+12836 (`prusa-link` thing type)
- **Prusa Core One** running PrusaLink server 2.1.2 / Buddy firmware 6.5.7+12836 (`prusa-link` thing type)
- **Snapmaker U1** running Klipper via Moonraker 1.4.1.6 (`klipper` thing type), including its 4 toolheads (see [Multi-toolhead printers](#multi-toolhead-printers))

Other Buddy-firmware Prusa printers (MK3.5, MINI+, XL) and other Klipper/Moonraker printers are expected to work the same way, since they expose the same PrusaLink v1 and Moonraker APIs respectively, but have not been verified by the author.
The `octoprint` thing type has not been tested against a live OctoPrint server; it is expected to work against any standard OctoPrint installation (the print preview additionally requires the [PrusaSlicer Thumbnails](https://plugins.octoprint.org/plugins/prusaslicerthumbnails/) plugin).

## Supported Things

| Thing ID     | Description                                 |
| ------------ | ------------------------------------------- |
| `prusa-link` | Prusa printer via the PrusaLink v1 REST API |
| `klipper`    | Klipper printer via Moonraker                |
| `octoprint`  | Printer managed by an OctoPrint server       |

## Discovery

Scan for Klipper printers in the 3D Printer binding to discover devices in the Inbox.
Standard Moonraker installations use the [Moonraker Zeroconf](https://moonraker.readthedocs.io/en/stable/configuration/#zeroconf) service (`_moonraker._tcp.local.`).
The Snapmaker U1 can also be discovered through the stock firmware's `_snapmaker._tcp.local.` service, which openHAB uses to find Moonraker on HTTP port 7125.
The Inbox prefills the Moonraker URL. Enter any authentication details after accepting the Thing.
If multicast cannot reach openHAB, add a Klipper Thing manually.
PrusaLink and OctoPrint Things are added manually.

## Thing Configuration

### PrusaLink (`prusa-link`)

| Parameter         | Description                                                               | Default | Required |
|-------------------|---------------------------------------------------------------------------|---------|----------|
| `hostname`        | Hostname or IP address of the printer.                                    | –       | Yes      |
| `port`            | HTTP port of the PrusaLink API.                                           | `80`    | No       |
| `apiKey`          | API key shown in the printer's settings menu under **Network → API Key**. | –       | Yes      |
| `refreshInterval` | How often to poll the printer, in seconds.                                | `30`    | No       |

### Klipper (`klipper`)

Specify either a full Moonraker `url` or the existing `hostname` and `port` settings.
The URL takes precedence and supports HTTPS, custom ports, and reverse-proxy path prefixes.
With no URL configured, openHAB uses HTTP and port 7125 by default.
The reverse proxy must forward HTTP requests and WebSocket upgrades.

| Group                                | Parameter                         | Default  |
| ------------------------------------ | --------------------------------- | -------- |
| Connection                           | `url`                             | Optional |
| Connection                           | `timeout` (advanced)              | 10 s     |
| API Key Authentication               | `apiKey`                          | Optional |
| JWT Authentication                   | `jwt`                             | Optional |
| JWT Authentication                   | `refreshToken`                    | Optional |
| Username and Password Authentication | `username`                        | Optional |
| Username and Password Authentication | `password`                        | Optional |
| Synchronization                      | `refreshInterval`                 | 30 s     |
| Synchronization                      | `reconnectInterval` (advanced)    | 10 s     |
| Synchronization                      | `reconnectMaxInterval` (advanced) | 300 s    |
| Commands                             | `maxPendingCommands` (advanced)   | 32       |
| Camera                               | `cameraSnapshotUrl`               | Optional |
| Camera                               | `cameraRefreshInterval`           | 1000 ms  |

The command queue limit counts commands waiting to run and accepts integers of at least 1.
The binding rejects new commands when the queue is full.

Use the authentication method configured on your Moonraker server.

- **Trusted client** leaves all authentication fields empty. Moonraker must trust the openHAB host.
- **API key** uses the Moonraker API key in the `apiKey` field.
- **JWT** uses an access token in `jwt` and an optional `refreshToken`. Supply a refresh token for automatic renewal.
- **Username and password** uses a Moonraker account. The binding signs in, refreshes the access token, and signs in again when Moonraker rejects the refresh token.

Use one authentication method per Thing. Use HTTPS for credentials or tokens sent across an untrusted network.
The connection uses openHAB's default TLS certificate validation.

#### Camera snapshots

Link `camera-snapshot` to an `Image` Item to receive a still image and `camera-enabled` to a `Switch` Item to control polling.
Camera polling is enabled by default for linked snapshot Items.
Sending `OFF` cancels snapshot requests and clears the image to `UNDEF`.
Sending `ON` resumes snapshot requests immediately when an Image Item is linked.
For managed Things, openHAB saves the switch state as a Thing property across restarts.
The **Camera Refresh Interval** sets the delay between snapshots in milliseconds and runs independently of the printer refresh interval.
A linked snapshot Item accepts `REFRESH` for an immediate fetch while camera polling is enabled.
By default it uses the first enabled Moonraker webcam with a usable snapshot URL on the printer host.
On a direct HTTP connection at port 7125, relative `/server/files/` URLs use Moonraker and other relative webcam URLs use the printer's HTTP frontend.
Set **Camera → Camera Snapshot URL** (`cameraSnapshotUrl`) to override discovery, including for a camera on a different host.
For a Snapmaker U1 that exposes a JPEG through Moonraker, use `http://printer:7125/server/files/camera/monitor.jpg`.
The binding wakes the U1 camera over the Moonraker WebSocket while snapshots are enabled and a linked Item needs them.
After the camera has idled, the Image Item stays undefined until the printer serves a fresh frame.
The binding sends Moonraker credentials only for snapshots under the configured Moonraker URL's `/server/files/` path, including any reverse-proxy prefix.
Other camera endpoints must allow unauthenticated snapshot requests.
The channel publishes `UNDEF` when an image is unavailable.

### OctoPrint (`octoprint`)

| Parameter         | Description                                                 | Default | Required |
|-------------------|-------------------------------------------------------------|---------|----------|
| `hostname`        | Hostname or IP address of the OctoPrint server.             | –       | Yes      |
| `port`            | HTTP port of the OctoPrint API.                             | `5000`  | No       |
| `apiKey`          | OctoPrint API key from **Settings → API → Global API Key**. | –       | Yes      |
| `refreshInterval` | How often to poll the printer, in seconds.                  | `30`    | No       |

## Channels

All three Thing types expose the common channel IDs below, but `nozzle-temperature-setpoint`, `bed-temperature-setpoint`, `print-speed`, and `fan-speed` are read-only on `prusa-link` things: PrusaLink on Buddy firmware does not expose an API to change these, so commands sent to them are ignored. On `klipper` and `octoprint` things, these four channels accept commands.

| Channel ID                    | Item Type            | R/W | Description                                                                                                                                                                                                                               |
|-------------------------------|----------------------|-----|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `printer-state`               | String               | R   | Current printer state: `IDLE`, `PRINTING`, `PAUSED`, `FINISHED`, `ERROR`, or `BUSY`.                                                                                                                                                      |
| `job-name`                    | String               | R   | Name of the file currently loaded or being printed.                                                                                                                                                                                       |
| `job-progress`                | Number:Dimensionless | R   | Print completion percentage (0–100).                                                                                                                                                                                                      |
| `time-elapsed`                | Number:Time          | R   | Seconds elapsed since the print started.                                                                                                                                                                                                  |
| `time-remaining`              | Number:Time          | R   | Estimated seconds remaining.                                                                                                                                                                                                              |
| `nozzle-temperature`          | Number:Temperature   | R   | Current nozzle (hotend) temperature.                                                                                                                                                                                                      |
| `nozzle-temperature-setpoint` | Number:Temperature   | RW* | Nozzle temperature target. Send a temperature to change it. Read-only on `prusa-link`.                                                                                                                                                    |
| `bed-temperature`             | Number:Temperature   | R   | Current heated bed temperature.                                                                                                                                                                                                           |
| `bed-temperature-setpoint`    | Number:Temperature   | RW* | Bed temperature target. Send a temperature to change it. Read-only on `prusa-link`.                                                                                                                                                       |
| `print-speed`                 | Number:Dimensionless | RW* | Print speed as a percentage of the configured profile speed (1–200). Read-only on `prusa-link`.                                                                                                                                           |
| `fan-speed`                   | Number:Dimensionless | RW* | Part-cooling fan speed percentage (0–100) on `klipper`/`octoprint`. On `prusa-link` this channel is `Number:Frequency` (RPM) and read-only, since Buddy firmware reports raw fan RPM and the maximum RPM varies by printer model.         |
| `pause-resume`                | Switch               | RW  | `ON` when the print is paused. Send `ON` to pause, `OFF` to resume.                                                                                                                                                                       |
| `cancel`                      | Switch               | W   | Send `ON` to cancel the current print. Resets to `OFF` automatically.                                                                                                                                                                     |
| `job-preview`                 | Image                | R   | Thumbnail image of the object being printed. Only populated when the sliced file contains embedded thumbnails. For OctoPrint, requires the [PrusaSlicer Thumbnails](https://plugins.octoprint.org/plugins/prusaslicerthumbnails/) plugin. |

### Multi-toolhead printers

Both `klipper` and `octoprint` things automatically detect additional toolheads and add extra channels for them; `prusa-link` does not, since PrusaLink's status API only ever reports one active nozzle even on tool-changer machines like the Prusa XL.

The added channels follow the same pattern on both platforms: `nozzle-temperature-N` / `nozzle-temperature-setpoint-N`, where `N` is the tool number.
The primary toolhead is tool 1 and is exposed as the regular `nozzle-temperature`/`nozzle-temperature-setpoint` channels; the second toolhead is tool 2, the third is tool 3, and so on, with no fixed upper limit.
These extra channels are not listed in the table above since they only appear on things with more than one toolhead; add them to your `.items` file the same way as the primary nozzle channels, substituting the tool number, e.g. `threedprinter:klipper:voron:nozzle-temperature-2`.

- **Klipper**: additional toolheads are configured as `extruder1`, `extruder2`, ... alongside the primary `extruder`. The binding discovers toolheads at startup and after reconnecting to a restarted printer.
- **OctoPrint**: additional toolheads appear as `tool1`, `tool2`, ... in the same `temperature` object already polled every cycle (per the printer profile's configured extruder count), so no extra discovery request is needed.

## Full Example

### Things

`threedprinter.things`

```java
Thing threedprinter:prusa-link:mk4 "Prusa MK4" [
    hostname="192.168.1.50",
    apiKey="xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
    refreshInterval=15
]

Thing threedprinter:klipper:voron "Voron 2.4" [
    hostname="voron.local",
    port=7125,
    refreshInterval=10
]

Thing threedprinter:octoprint:ender "Ender 3 (OctoPrint)" [
    hostname="octopi.local",
    apiKey="xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
    refreshInterval=20
]
```

### Items

`threedprinter.items`

```java
String               Voron_State         "Printer state [%s]"          { channel="threedprinter:klipper:voron:printer-state" }
String               Voron_JobName       "Current job [%s]"            { channel="threedprinter:klipper:voron:job-name" }
Number:Dimensionless Voron_Progress      "Progress [%.1f %%]"          { channel="threedprinter:klipper:voron:job-progress" }
Number:Time          Voron_TimeElapsed   "Time elapsed [%d %unit%]"    { channel="threedprinter:klipper:voron:time-elapsed" }
Number:Time          Voron_TimeRemaining "Time remaining [%d %unit%]"  { channel="threedprinter:klipper:voron:time-remaining" }
Number:Temperature   Voron_NozzleTemp    "Nozzle temp [%.1f %unit%]"   { channel="threedprinter:klipper:voron:nozzle-temperature" }
Number:Temperature   Voron_NozzleTarget  "Nozzle target [%.1f %unit%]" { channel="threedprinter:klipper:voron:nozzle-temperature-setpoint" }
Number:Temperature   Voron_BedTemp       "Bed temp [%.1f %unit%]"      { channel="threedprinter:klipper:voron:bed-temperature" }
Number:Temperature   Voron_BedTarget     "Bed target [%.1f %unit%]"    { channel="threedprinter:klipper:voron:bed-temperature-setpoint" }
Number:Dimensionless Voron_PrintSpeed    "Print speed [%d %%]"         { channel="threedprinter:klipper:voron:print-speed" }
Number:Dimensionless Voron_FanSpeed      "Fan speed [%d %%]"           { channel="threedprinter:klipper:voron:fan-speed" }
Switch               Voron_PauseResume   "Paused"                      { channel="threedprinter:klipper:voron:pause-resume" }
Switch               Voron_Cancel        "Cancel print"                { channel="threedprinter:klipper:voron:cancel" }
Image                Voron_Preview       "Print preview"               { channel="threedprinter:klipper:voron:job-preview" }
```

### Sitemap

`threedprinter.sitemap`

```perl
sitemap threedprinter label="3D Printers" {
    Frame label="Voron 2.4" {
        Text     item=Voron_State
        Text     item=Voron_JobName
        Text     item=Voron_Progress
        Text     item=Voron_TimeElapsed
        Text     item=Voron_TimeRemaining
        Text     item=Voron_NozzleTemp
        Setpoint item=Voron_NozzleTarget minValue=0 maxValue=300 step=5
        Text     item=Voron_BedTemp
        Setpoint item=Voron_BedTarget   minValue=0 maxValue=120 step=5
        Slider   item=Voron_PrintSpeed  minValue=1 maxValue=200 step=10
        Slider   item=Voron_FanSpeed    minValue=0 maxValue=100 step=5
        Switch   item=Voron_PauseResume label="Pause/Resume"
        Switch   item=Voron_Cancel      label="Cancel Print"
        Image    item=Voron_Preview
    }
}
```

## Additional Klipper channels and actions

### Print Job

| Channel                   | Item type              | Access       | Value                                    |
| ------------------------- | ---------------------- | ------------ | ---------------------------------------- |
| `print#state`             | `String`               | Read         | Print State                              |
| `print#filename`          | `String`               | Read         | Filename                                 |
| `print#message`           | `String`               | Read         | Print Message                            |
| `print#progress`          | `Number:Dimensionless` | Read         | Print Progress                           |
| `print#duration`          | `Number:Time`          | Read         | Printing Duration                        |
| `print#totalDuration`     | `Number:Time`          | Read         | Total Job Duration                       |
| `print#currentLayer`      | `Number`               | Read         | Current Layer                            |
| `print#totalLayers`       | `Number`               | Read         | Total Layers                             |
| `print#filamentUsed`      | `Number:Length`        | Read         | Filament Used                            |
| `print#paused`            | `Switch`               | Read / write | Paused                                   |
| `print#control`           | `String`               | Write        | Print Control                            |
| `print#printing`          | `Switch`               | Read         | Printing (calculated)                    |
| `print#remainingTime`     | `Number:Time`          | Read         | Remaining Printing Time (calculated)     |
| `print#estimatedDuration` | `Number:Time`          | Read         | Estimated Printing Duration (calculated) |
| `print#startedAt`         | `DateTime`             | Read         | Started At (calculated)                  |
| `print#finishesAt`        | `DateTime`             | Read         | Finishes At (calculated)                 |
| `print#remainingLayers`   | `Number`               | Read         | Remaining Layers (calculated)            |
| `print#layerProgress`     | `Number:Dimensionless` | Read         | Layer Progress (calculated)              |
| `print#filamentRemaining` | `Number:Length`        | Read         | Filament Remaining (calculated)          |
| `print#averageLayerTime`  | `Number:Time`          | Read         | Average Layer Time (calculated)          |

### Print File

| Channel                 | Item type           | Access | Value              |
| ----------------------- | ------------------- | ------ | ------------------ |
| `file#size`             | `Number:DataAmount` | Read   | File Size          |
| `file#slicer`           | `String`            | Read   | Slicer             |
| `file#slicerVersion`    | `String`            | Read   | Slicer Version     |
| `file#estimatedTime`    | `Number:Time`       | Read   | Slicer Estimate    |
| `file#filamentTotal`    | `Number:Length`     | Read   | Total Filament     |
| `file#filamentWeight`   | `Number:Mass`       | Read   | Filament Weight    |
| `file#filamentType`     | `String`            | Read   | Filament Type      |
| `file#layerHeight`      | `Number:Length`     | Read   | Layer Height       |
| `file#firstLayerHeight` | `Number:Length`     | Read   | First Layer Height |
| `file#objectHeight`     | `Number:Length`     | Read   | Object Height      |
| `file#nozzleDiameter`   | `Number:Length`     | Read   | Nozzle Diameter    |

The binding retrieves metadata for the active job. Available fields depend on the G-code file and the slicer.

### Toolhead

| Channel                    | Item type              | Access       | Value                       |
| -------------------------- | ---------------------- | ------------ | --------------------------- |
| `toolhead#positionX`       | `Number:Length`        | Read         | X Position                  |
| `toolhead#positionY`       | `Number:Length`        | Read         | Y Position                  |
| `toolhead#positionZ`       | `Number:Length`        | Read         | Z Position                  |
| `toolhead#homedAxes`       | `String`               | Read         | Homed Axes                  |
| `toolhead#activeExtruder`  | `String`               | Read         | Active Extruder             |
| `toolhead#speed`           | `Number:Speed`         | Read         | Toolhead Speed              |
| `toolhead#speedFactor`     | `Number:Dimensionless` | Read / write | Speed Factor                |
| `toolhead#extrusionFactor` | `Number:Dimensionless` | Read / write | Extrusion Factor            |
| `toolhead#homedX`          | `Switch`               | Read         | X Homed (calculated)        |
| `toolhead#homedY`          | `Switch`               | Read         | Y Homed (calculated)        |
| `toolhead#homedZ`          | `Switch`               | Read         | Z Homed (calculated)        |
| `toolhead#allHomed`        | `Switch`               | Read         | All Axes Homed (calculated) |

### Printer

| Channel                  | Item type | Access | Value                       |
| ------------------------ | --------- | ------ | --------------------------- |
| `printer#idleState`      | `String`  | Read   | Idle State                  |
| `printer#displayMessage` | `String`  | Read   | Display Message             |
| `printer#ready`          | `Switch`  | Read   | Printer Ready (calculated)  |
| `printer#error`          | `Switch`  | Read   | Printer Error (calculated)  |
| `printer#heatersActive`  | `Switch`  | Read   | Heaters Active (calculated) |

### Moonraker Server

| Channel                     | Item type              | Access | Value                            |
| --------------------------- | ---------------------- | ------ | -------------------------------- |
| `server#klippyConnected`    | `Switch`               | Read   | Klippy Connected                 |
| `server#klippyState`        | `String`               | Read   | Klippy State                     |
| `server#stateMessage`       | `String`               | Read   | Klippy State Message             |
| `server#moonrakerVersion`   | `String`               | Read   | Moonraker Version                |
| `server#klipperVersion`     | `String`               | Read   | Klipper Version                  |
| `server#cpuTemperature`     | `Number:Temperature`   | Read   | CPU Temperature                  |
| `server#cpuUsage`           | `Number:Dimensionless` | Read   | CPU Usage                        |
| `server#memoryUsage`        | `Number:Dimensionless` | Read   | Memory Usage                     |
| `server#uptime`             | `Number:Time`          | Read   | Host Uptime                      |
| `server#diskFree`           | `Number:DataAmount`    | Read   | Disk Free                        |
| `server#diskTotal`          | `Number:DataAmount`    | Read   | Disk Total                       |
| `server#diskUsage`          | `Number:Dimensionless` | Read   | Disk Usage (calculated)          |
| `server#webSocketConnected` | `Switch`               | Read   | WebSocket Connected (calculated) |
| `server#lastUpdate`         | `DateTime`             | Read   | Last Update (calculated)         |

The Thing properties include the hostname, firmware versions and available MCU build information.
Host metrics and disk capacity depend on the capabilities and permissions of the Moonraker server.

### Discovered components

The main extruder uses group `extruder`, additional extruders use their Klipper names, and the heated bed uses `bed`.
Generic heaters use `heater-<name>`. Standalone temperature sensors use `temperature-<name>`.
Part cooling uses `fan`, manually controllable named fans use `fan-<name>` and controller fans use `controller-fan-<name>`.
Heater fans use `heater-fan_<name>` and temperature-controlled fans use `temperature-fan_<name>`.
Filament switches use `filament-<name>` and filament motion sensors use `filament-motion_<name>`.
Characters outside letters, digits and hyphens in a component name are encoded as underscore-delimited Unicode code points in hexadecimal.
Check a discovered channel's full UID in the Thing before linking it.

### Heaters

Each heater channel has a component-specific label, such as **Extruder 0 Heating** or **Bed Heating**.
When adding Items in MainUI, link a separate Item to each heater channel.

| Channel                 | Item type              | Access       | Value                               |
| ----------------------- | ---------------------- | ------------ | ----------------------------------- |
| `temperature`           | `Number:Temperature`   | Read         | Temperature                         |
| `targetTemperature`     | `Number:Temperature`   | Read / write | Target Temperature                  |
| `power`                 | `Number:Dimensionless` | Read         | Heater Power                        |
| `temperatureDifference` | `Number`               | Read         | Temperature Difference (calculated) |
| `heating`               | `Switch`               | Read         | Heating (calculated)                |
| `atTargetTemperature`   | `Switch`               | Read         | At Target Temperature (calculated)  |

The temperature difference is a fixed degrees Celsius value. Link it to a plain `Number` Item. Multiply by 1.8 to display the difference in degrees Fahrenheit.

### Temperature Sensors

| Channel           | Item type            | Access | Value            |
| ----------------- | -------------------- | ------ | ---------------- |
| `temperature`     | `Number:Temperature` | Read   | Temperature      |
| `measuredMinTemp` | `Number:Temperature` | Read   | Measured Minimum |
| `measuredMaxTemp` | `Number:Temperature` | Read   | Measured Maximum |

Temperature-controlled fans also report temperature. Minimum and maximum readings appear when the sensor reports them.

### Fans

| Channel   | Item type          | Access        | Value                    |
| --------- | ------------------ | ------------- | ------------------------ |
| `speed`   | `Dimmer`           | Read / write¹ | Fan Speed                |
| `rpm`     | `Number:Frequency` | Read          | Fan Speed in RPM         |
| `running` | `Switch`           | Read          | Fan Running (calculated) |

¹ The part-cooling fan and generic fans accept manual speed commands. Automatic fans expose speed as a read-only Dimmer.

### Filament Sensors

| Channel    | Item type | Access | Value                   |
| ---------- | --------- | ------ | ----------------------- |
| `detected` | `Switch`  | Read   | Filament Detected       |
| `enabled`  | `Switch`  | Read   | Filament Sensor Enabled |

### Calculated values

- The live estimate divides printing duration by fractional print progress once progress is at least 1% and printing duration is at least 60 seconds.
  Before that, the binding uses the slicer estimate when it exists. `file#estimatedTime` always shows the original slicer estimate.
- Remaining time subtracts printing duration from the estimate and is clamped to zero.
  On pause, the latest available remaining time is held and the finish timestamp becomes `UNDEF`.
  Completion publishes zero remaining time and records when the binding first observed the completion.
- The start timestamp is captured from the time of observation minus total job duration.
  The finish timestamp adds remaining time to the observation time while printing.
  A cancellation, error, or new print clears the previous estimate. Estimates can be unavailable until the binding receives the required inputs.
- Layer progress is current layer divided by total layers.
  Remaining layers subtracts current from total, and average layer time divides printing duration by the number of completed layers.
  Klipper requires the slicer to emit `SET_PRINT_STATS_INFO` for layer information.
- Remaining filament subtracts consumed filament from the file's metadata and is clamped to zero.
- Temperature difference is target minus measured temperature, in relative degrees.
  A heater with a positive target heats below the target by more than 2 °C and is at target within 2 °C.
- Fan running indicates a positive fan speed. All axes homed requires X, Y and Z to report homed.
- Printer ready requires a ready Klippy connection. Printer error includes Klippy error or shutdown and print errors.
  Heaters active indicates at least one enabled target. Disk usage is used bytes divided by total bytes.

```java
String PrinterState "State" { channel="threedprinter:klipper:workshop:print#state" }
Number:Time PrinterRemaining "Remaining [%.0f min]" { channel="threedprinter:klipper:workshop:print#remainingTime", unit="min" }
Number:Temperature Nozzle "Nozzle [%.1f °C]" { channel="threedprinter:klipper:workshop:extruder#temperature", unit="°C" }
Switch PrinterPaused "Paused" { channel="threedprinter:klipper:workshop:print#paused", autoupdate="false" }
String PrinterControl "Print Control" { channel="threedprinter:klipper:workshop:print#control", autoupdate="false" }
```

## Thing actions and commands

Each action returns a `String` describing the accepted command in openHAB's configured language when a translation is available.
Read the channels for confirmed printer state.
The refresh action reports when synchronization is requested. Rejected actions and communication failures raise exceptions.

| Thing action                                               | Description                                          |
| ---------------------------------------------------------- | ---------------------------------------------------- |
| `startPrint(String filename)`                              | Start an existing G-code file.                       |
| `cancelPrint()`                                            | Cancel the active print.                             |
| `pausePrint()`                                             | Pause the active print.                              |
| `resumePrint()`                                            | Resume the paused print.                             |
| `homeAll()`                                                | Home all printer axes.                               |
| `homeAxis(String axis)`                                    | Home an individual axis.                             |
| `moveAxis(String axis, double distance, double speed)`     | Move a homed axis by a relative distance.            |
| `moveAxisTo(String axis, double position, double speed)`   | Move a homed axis to an absolute position.           |
| `setExtruderTemperature(int extruder, double temperature)` | Set the temperature target of an installed extruder. |
| `setBedTemperature(double temperature)`                    | Set the bed heater target temperature.               |
| `turnOffHeaters()`                                         | Turn off all printer heaters.                        |
| `setFanSpeed(int percentage)`                              | Set the speed of the part cooling fan.               |
| `setSpeedFactor(int percentage)`                           | Adjust the printing speed multiplier.                |
| `setExtrusionFactor(int percentage)`                       | Adjust the extrusion multiplier.                     |
| `refresh()`                                                | Request an immediate synchronization.                |

`print#control` accepts `PAUSE`, `RESUME`, and `CANCEL`. The pause switch accepts `ON` to pause and `OFF` to resume.
Channels reflect Moonraker's confirmed state. Use `autoupdate="false"` on Items that should display only feedback from the printer.
Move and home commands require an idle printer. Movement uses the requested axis's home state, configured limits, and current coordinate mode.
Filenames are relative to the Moonraker G-code directory. Fan percentage is 0–100 and speed and extrusion factors are 1–1000 percent.

### Klipper manual motion setup

The four homing and movement actions require Klipper's `[pause_resume]` module and the following macro in `printer.cfg`.
Enable `[pause_resume]` once, either in the main configuration or in an included file.
After saving the macro, restart Klipper when the printer is idle.
The binding checks the macro version and printer limits before submitting a request.
The macro checks the job again on the printer, including a virtual SD job that has started since the binding's check.
If the printer firmware prevents installing macros, the four motion actions are unavailable.

```ini
[gcode_macro OPENHAB_MOTION]
variable_guard_version: 1
gcode:
    {% if printer.pause_resume.is_paused is not sameas false or printer.idle_timeout.state not in ["Idle", "Ready"]
          or ("print_stats" in printer and printer.print_stats.state not in ["standby", "complete", "cancelled", "error"])
          or ("virtual_sdcard" in printer and printer.virtual_sdcard.is_active) %}
        {action_raise_error("Manual motion requires an idle printer")}
    {% endif %}
    {% set axis = params.AXIS|default("") %}
    {% set mode = params.MODE %}
    {% if axis not in ["", "X", "Y", "Z"] %}
        {action_raise_error("Invalid axis")}
    {% elif mode == "HOME" %}
        G28 {axis}
    {% elif mode in ["RELATIVE", "ABSOLUTE"] and axis and axis|lower in printer.toolhead.homed_axes %}
        {% set move = printer.gcode_move %}
        {% set index = "XYZ".index(axis) %}
        {% set value = params.VALUE|float %}
        {% set delta = value if mode == "RELATIVE" else value - move.gcode_position[index] %}
        {% set target = move.position[index] + delta %}
        {% if target < printer.toolhead.axis_minimum[index] or target > printer.toolhead.axis_maximum[index]
              or move.speed_factor <= 0 or params.SPEED|float <= 0 or params.SPEED|float > printer.toolhead.max_velocity %}
            {action_raise_error("Movement exceeds printer limits")}
        {% endif %}
        {% set arg = move.gcode_position[index] + delta if move.absolute_coordinates else delta %}
        SAVE_GCODE_STATE NAME=openhab_moonraker
        G1 {axis}{arg} F{params.SPEED|float * 60 / move.speed_factor}
        RESTORE_GCODE_STATE NAME=openhab_moonraker
    {% else %}
        {action_raise_error("Invalid movement or unhomed axis")}
    {% endif %}
```

### JavaScript

```javascript
const { actions } = require('openhab');
const printer = actions.get('moonraker', 'threedprinter:klipper:workshop');
console.info(printer.pausePrint());
```

### Rules DSL

```java
rule "Pause workshop print"
when
    Item WorkshopPauseButton received command ON
then
    val printer = getActions("threedprinter", "threedprinter:klipper:workshop")
    if (printer !== null) {
        logInfo("threedprinter", printer.pausePrint())
    }
end
```

## Klipper troubleshooting

The Thing shows **UNKNOWN** while the binding connects to Moonraker and waits for the first status update.

| Symptom                    | Check                                                                                                     |
| -------------------------- | --------------------------------------------------------------------------------------------------------- |
| Configuration error        | Verify the URL, timeout, reconnection intervals, and authentication fields.                               |
| Authentication failed      | Check the API key or user credentials. For JWT mode, check the access token and optional refresh token.   |
| Communication error        | Verify the address, TLS trust, proxy prefix, and connectivity from the openHAB host. The binding retries. |
| WebSocket shows OFF        | Verify the proxy supports the WebSocket upgrade. REST polling continues while the binding reconnects.    |
| Klippy unavailable         | The Thing is offline during a Klipper restart. Moonraker server channels can still report available data. |
| Metadata or layers missing | Verify that Moonraker extracted the file metadata and the slicer emits Klipper layer information.         |

The binding polls for reconciliation and falls back to REST while the WebSocket is unavailable.
Commands with uncertain outcomes are surfaced to the caller. Check the latest printer state before issuing a new command.

## Development tests

From the openHAB Add-ons repository root, run the binding unit tests and the OSGi tests.

```shell
mvn -pl :org.openhab.binding.threedprinter spotless:apply
mvn -pl :org.openhab.binding.threedprinter spotless:check verify
mvn -pl bom/runtime-index,bom/test-index,bom/openhab-core-index,itests/org.openhab.binding.threedprinter.tests -am -DwithResolver verify
```

The integration module starts a fake Moonraker HTTP and WebSocket server on a dynamic loopback port.
