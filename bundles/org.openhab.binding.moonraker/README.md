# Moonraker Binding

This binding monitors and controls Klipper printers through [Moonraker](https://moonraker.readthedocs.io/).
It uses WebSocket updates for printer telemetry and REST for synchronization and commands.
Create one `moonraker:printer` Thing per Moonraker instance. The binding discovers printer components after connecting.

## Installation and authentication

Install **Moonraker Binding** from openHAB's binding list, or copy a matching binding JAR into the openHAB `addons` directory.
Add a Moonraker Printer Thing and enter the base URL, such as `http://printer.local:7125` or `https://printers.example.net/klipper/one`.
Configure the reverse proxy to forward the WebSocket upgrade as well as HTTP requests under that path.

Use the authentication method configured on your Moonraker server.

- **Trusted client** leaves all authentication fields empty. Moonraker must trust the openHAB host.
- **API key** uses the Moonraker API key in the `apiKey` field.
- **JWT** uses an access token in `jwt` and an optional `refreshToken`. Supply a refresh token for automatic renewal.
- **Username and password** uses a Moonraker account. The binding signs in, refreshes the access token, and signs in again when Moonraker rejects the refresh token.

Use one authentication method per Thing. Use HTTPS for credentials or tokens sent across an untrusted network.
The connection uses openHAB's default TLS certificate validation.

## Inbox discovery

Enable [Zeroconf](https://moonraker.readthedocs.io/en/stable/configuration/#zeroconf) in your printer's Moonraker configuration.

```ini
[zeroconf]
```

Restart Moonraker and check the openHAB Inbox, or scan for Moonraker Things from **Settings → Things → Add Thing**.
Accept the discovered **Moonraker Printer** Thing and enter credentials if required.
The Inbox prefills the advertised URL, including any Moonraker route prefix.
After accepting a Thing, edit its URL in openHAB if the printer address changes or you use a reverse proxy.

mDNS discovery requires multicast connectivity between openHAB and the printer.
If your Docker network or VLAN does not carry mDNS, add a Thing manually with the Moonraker URL.

## Thing configuration

| Group                                | Parameter                         | Default  |
| ------------------------------------ | --------------------------------- | -------- |
| Connection                           | `url`                             | Required |
| Connection                           | `timeout` (advanced)              | 10 s     |
| API Key Authentication               | `apiKey`                          | Optional |
| JWT Authentication                   | `jwt`                             | Optional |
| JWT Authentication                   | `refreshToken`                    | Optional |
| Username and Password Authentication | `username`                        | Optional |
| Username and Password Authentication | `password`                        | Optional |
| Synchronization                      | `refreshInterval`                 | 60 s     |
| Synchronization                      | `reconnectInterval` (advanced)    | 10 s     |
| Synchronization                      | `reconnectMaxInterval` (advanced) | 300 s    |
| Commands                             | `maxPendingCommands` (advanced)   | 32       |

All intervals and the request timeout are in seconds. The maximum reconnect interval must be at least the initial interval.
Set `maxPendingCommands` to an integer of at least 1. It counts commands waiting to run.
The binding rejects new commands when the queue is full.

```java
Thing moonraker:printer:workshop "Workshop printer" [
    url="https://printers.example.net/klipper/one",
    apiKey="replace-with-your-key",
    refreshInterval=60
]
```

## Channels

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
String PrinterState "State" { channel="moonraker:printer:workshop:print#state" }
Number:Time PrinterRemaining "Remaining [%.0f min]" { channel="moonraker:printer:workshop:print#remainingTime", unit="min" }
Number:Temperature Nozzle "Nozzle [%.1f °C]" { channel="moonraker:printer:workshop:extruder#temperature", unit="°C" }
Switch PrinterPaused "Paused" { channel="moonraker:printer:workshop:print#paused", autoupdate="false" }
String PrinterControl "Print Control" { channel="moonraker:printer:workshop:print#control", autoupdate="false" }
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

### JavaScript

```javascript
const { actions } = require('openhab');
const printer = actions.get('moonraker', 'moonraker:printer:workshop');
console.info(printer.pausePrint());
```

### Rules DSL

```java
rule "Pause workshop print"
when
    Item WorkshopPauseButton received command ON
then
    val printer = getActions("moonraker", "moonraker:printer:workshop")
    if (printer !== null) {
        logInfo("moonraker", printer.pausePrint())
    }
end
```

## Troubleshooting

The Thing shows **UNKNOWN** while the binding connects to Moonraker and waits for the first status update.

| Symptom                    | Check                                                                                                     |
| -------------------------- | --------------------------------------------------------------------------------------------------------- |
| Configuration error        | Verify the URL, timeout, reconnection intervals, and authentication fields.                               |
| Authentication failed      | Check the API key or user credentials. For JWT mode, check the access token and optional refresh token.   |
| Communication error        | Verify the address, TLS trust, proxy prefix, and connectivity from the openHAB host. The binding retries. |
| WebSocket shows OFF        | Verify the proxy supports the WebSocket upgrade. REST polling continues while the binding reconnects.    |
| Thing online, printer down | Moonraker can stay online during a Klipper restart. Printer data returns after rediscovery.               |
| Metadata or layers missing | Verify that Moonraker extracted the file metadata and the slicer emits Klipper layer information.         |

The binding polls for reconciliation and falls back to REST while the WebSocket is unavailable.
Commands with uncertain outcomes are surfaced to the caller. Check the latest printer state before issuing a new command.

## Development tests

From the openHAB Add-ons repository root, run the binding unit tests and the OSGi tests.

```shell
mvn -pl :org.openhab.binding.moonraker spotless:apply
mvn -pl :org.openhab.binding.moonraker spotless:check verify
mvn -pl bom/runtime-index,bom/test-index,bom/openhab-core-index,itests/org.openhab.binding.moonraker.tests -am -DwithResolver verify
```

The integration module starts a fake Moonraker HTTP and WebSocket server on a dynamic loopback port.
