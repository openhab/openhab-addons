# BYD Battery-Box Binding

This binding reads the BYD Battery-Box Premium HVS/HVM home batteries over your local network.
Its focus is long-term monitoring of the battery's health: every cell voltage and cell temperature, balancing, state of charge and state of health, and the battery's own event logs.
All values can be persisted and used in rules, for example to be alerted when the voltage spread between the cells grows.

The binding only reads from the battery and never changes its settings.
To get fresh cell values and the event log, it asks the battery to measure its cells and to load its log, as the BYD configuration tool does.
For towers with 160 cells, an additional measurement can be enabled, see [Towers With 160 Cells](#towers-with-160-cells).

## Supported Things

| Thing Type   | Description                                                                                     |
|--------------|-------------------------------------------------------------------------------------------------|
| `hv-premium` | One BYD Battery-Box Premium HVS/HVM system, addressed through its BMU (battery management unit) |

Towers and modules are not separate Things, but channel groups of the `hv-premium` Thing.
Channel groups are defined for up to 3 towers with up to 8 modules each.
After the first reading, the binding removes the channels of towers and modules your battery does not have.

| Battery                                   | Status                                                                                                                                |
|-------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------------|
| Battery-Box Premium HVS, BMU firmware 3.x | Tested (HVS 7.7, 1 tower with 3 modules)                                                                                              |
| Battery-Box Premium HVS with 5 modules    | Tested with recorded data of 2 towers with 5 modules each; see [Towers With 160 Cells](#towers-with-160-cells)                        |
| Battery-Box Premium HVM                   | Untested, but expected to work (16 cells and 8 temperature sensors per module)                                                        |
| Several towers in parallel                | Tested with recorded data of 2 towers                                                                                                 |
| Battery-Box Premium HVL                   | Partly supported: status values and event logs, no tower and cell details yet; see [Help Wanted: HVL Owners](#help-wanted-hvl-owners) |
| Battery-Box Premium LVS                   | Not supported. Status values may work, cell details are not available.                                                                |
| Battery-Box HVB / BCU 2.0                 | Not supported                                                                                                                         |

### Help Wanted: HVL Owners

With a Battery-Box Premium HVL, the binding reads the status values and the event logs, but no tower and cell details.
The cell layout of HVL modules is not known yet, and no HVL system was available for testing.
If you own an HVL and would like to help, please get in touch in the [community thread](https://community.openhab.org/t/byd-battery-box-5-2-0-6-0-0/171008).
A short recording of the battery's answers, taken with a script on any computer in your network, is enough to add tower and cell details for HVL.

## Before You Start

### Only One App at a Time

The battery accepts **only one connection at a time**.
While the BYD app (Be Connect), another tool or another home automation system is connected to the battery, openHAB cannot read it, and the Thing goes `OFFLINE` with the message that another client is probably connected.
openHAB connects only for the few seconds a reading takes, so you can use the BYD app between two readings.
If the battery is busy, the binding tries again later, waiting longer after each failed attempt (at most 15 minutes).

### Connecting the Battery to Your Network

The battery is reached on port 8080, in one of two ways:

- **Ethernet**: the LAN port of the BMU, connected to your home network. Look up the address the battery received from your router (DHCP server).
- **Wi-Fi access point**: the BMU's own access point, with the battery at `192.168.16.254`. The openHAB host, or another host in between, needs a Wi-Fi interface connected to this access point with a static address, e.g. `192.168.16.50/24`, and no default route.

If openHAB runs on a different host than the one connected to the battery's access point, forward the port on the connected host, for example with `socat`:

```shell
socat TCP-LISTEN:8080,fork,reuseaddr,max-children=1 TCP:192.168.16.254:8080
```

Then enter the address of the forwarding host as `hostname`.
The one-connection limit still applies: an app connected through the forwarding host and an app connected directly to the battery still exclude each other.

## Discovery

Discovery is not supported, because the battery cannot be found automatically on the network.
Add the Thing manually with its hostname or IP address.

## Thing Configuration

### `hv-premium` Thing Configuration

| Name                | Type    | Description                                                                                                                                       | Default | Required | Advanced |
|---------------------|---------|---------------------------------------------------------------------------------------------------------------------------------------------------|---------|----------|----------|
| `hostname`          | text    | Hostname or IP address of the battery, or of the forwarding host                                                                                  | N/A     | yes      | no       |
| `port`              | integer | Port of the battery                                                                                                                               | 8080    | no       | yes      |
| `refreshInterval`   | integer | Seconds between two status readings (minimum 30)                                                                                                  | 60      | no       | no       |
| `detailInterval`    | integer | Seconds between two cell measurements, `0` turns them off                                                                                         | 600     | no       | no       |
| `eventLogInterval`  | integer | Seconds between two event log readings (at least 150), `0` turns them off                                                                         | 600     | no       | no       |
| `eventLogFrom`      | text    | Oldest entry a recovery may reach, empty for no limit, see [History of the Event Log](#history-of-the-event-log)                                  | N/A     | no       | yes      |
| `eventLogPages`     | integer | Pages of 20 entries a recovery may read at most, a cap on how long the battery is busy, see [History of the Event Log](#history-of-the-event-log) | 5       | no       | yes      |
| `readExtendedCells` | boolean | Also read cells 129–160 of towers with 5 modules, see [Towers With 160 Cells](#towers-with-160-cells)                                             | false   | no       | yes      |
| `connectionTimeout` | integer | Seconds to wait for the battery to connect and to answer                                                                                          | 5       | no       | yes      |

Cell measurements and event logs are read together with a status reading.
Their intervals are therefore rounded up to a multiple of `refreshInterval`: with `refreshInterval=60`, a `detailInterval` of 90 seconds results in a cell measurement every 120 seconds.
A cell measurement takes about 2–3 seconds per tower; during that time, the BYD app cannot connect.

### Towers With 160 Cells

In a regular measurement, the battery reports at most 128 cell voltages per tower.
An HVS tower with 5 modules has 160 cells, so the cell voltages and the module voltage of its 5th module stay `UNDEF`; its temperatures are always available.

With `readExtendedCells` enabled, the binding requests a second measurement for such towers to get cells 129–160, the same way other integrations (ioBroker, Home Assistant, smarthomeNG) do.
BYD does not document this measurement; on the tested system, it affected nothing beyond that one measurement.
It adds about 3 seconds per tower to each cell measurement.
Towers with at most 128 cells are never measured twice.

The number of balancing cells includes the 5th module only with the option enabled, and has not yet been verified for that module.

### Properties

| Property                       | Description                                                                                                                    |
|--------------------------------|--------------------------------------------------------------------------------------------------------------------------------|
| `serialNumber`                 | Serial number of the system, as reported by the battery                                                                        |
| `modelId`                      | Module type: `HVS` or `HVM`                                                                                                    |
| `firmwareVersion`              | BMU firmware currently in use, e.g. `3.26-B`                                                                                   |
| `bmuFirmwareA`, `bmuFirmwareB` | BMU firmware in slot A and slot B                                                                                              |
| `bmsFirmware`                  | BMS firmware currently in use                                                                                                  |
| `towers`                       | Number of towers                                                                                                               |
| `modulesPerTower`              | Number of modules per tower                                                                                                    |
| `cellsPerModule`               | Number of cells per module                                                                                                     |
| `temperatureSensorsPerModule`  | Number of temperature sensors per module                                                                                       |
| `nominalCapacity`              | Capacity of the system when new, e.g. `7.68 kWh` (HVS and HVM only, see [Capacity](#capacity))                                 |
| `parameterTable`               | Version of the parameter table                                                                                                 |
| `inverterType`                 | Inverter setting of the battery, e.g. `Fronius HV (0)`, or only the number if the name is not known                            |
| `application`                  | Application setting of the battery: `Off Grid (0)`, `On Grid (1)` or `Backup (2)`, or only the number if the name is not known |
| `phase`                        | Phase setting of the battery: `Single-phase (0)` or `Three-phase (1)`, or only the number if the name is not known             |
| `tower<n>SerialNumber`         | Serial number of the BMS of tower n (after the first cell measurement)                                                         |
| `tower<n>Firmware`             | BMS firmware of tower n, slot A and slot B                                                                                     |

## Channels

The current is positive while the battery discharges and negative while it charges, as reported by the battery.
The same applies to the power.

### Group `status`

Updated every `refreshInterval`.

| Channel                | Type                     | Description                                                                |
|------------------------|--------------------------|----------------------------------------------------------------------------|
| `state-of-charge`      | Number:Dimensionless     | State of charge (1 % resolution)                                           |
| `state-of-health`      | Number:Dimensionless     | State of health                                                            |
| `voltage`              | Number:ElectricPotential | Battery voltage                                                            |
| `output-voltage`       | Number:ElectricPotential | Voltage at the battery output, behind the main relay                       |
| `current`              | Number:ElectricCurrent   | Battery current                                                            |
| `power`                | Number:Power             | Battery power, calculated from current and output voltage                  |
| `max-cell-voltage`     | Number:ElectricPotential | Highest cell voltage (10 mV resolution)                                    |
| `min-cell-voltage`     | Number:ElectricPotential | Lowest cell voltage (10 mV resolution)                                     |
| `cell-voltage-spread`  | Number:ElectricPotential | Highest minus lowest cell voltage (10 mV resolution)                       |
| `max-cell-temperature` | Number:Temperature       | Highest cell temperature                                                   |
| `min-cell-temperature` | Number:Temperature       | Lowest cell temperature                                                    |
| `bmu-temperature`      | Number:Temperature       | Temperature of the BMU                                                     |
| `charged-energy`       | Number:Energy            | Lifetime charged energy                                                    |
| `discharged-energy`    | Number:Energy            | Lifetime discharged energy                                                 |
| `efficiency`           | Number:Dimensionless     | Lifetime discharged energy divided by lifetime charged energy              |
| `usable-capacity`      | Number:Energy            | Nominal capacity reduced by the state of health, see [Capacity](#capacity) |
| `stored-energy`        | Number:Energy            | Energy currently stored: usable capacity multiplied by the state of charge |
| `error`                | Switch                   | `ON` while the battery reports a system error                              |
| `errors`               | String                   | The system errors as text, or `None`                                       |

### Capacity

The battery does not report its capacity, so the binding calculates it from the number of towers and modules: 2.56 kWh per HVS module and 2.76 kWh per HVM module.
An HVS 7.7 with 3 modules has a nominal capacity of 7.68 kWh.

- `usable-capacity` is the nominal capacity multiplied by the state of health: with a state of health of 94 %, the HVS 7.7 has 7.22 kWh left.
- `stored-energy` is the usable capacity multiplied by the state of charge: at 50 %, it holds 3.61 kWh.
- Each tower has its own `usable-capacity` and `stored-energy`, calculated from its own state of health and state of charge; the usable capacity shows whether one tower ages faster than the others.

These values are only as precise as the state of charge and state of health reported by the battery, in steps of 1 %.
For batteries with an unknown module type, such as the HVL, they are `UNDEF`.

### Group `tower-<n>`

One group per tower, updated every `detailInterval`.
Minimum, maximum, average and spread cover all cells of the tower; cells and sensors are numbered from 1 within the tower.

| Channel                       | Type                     | Description                                                                                              |
|-------------------------------|--------------------------|----------------------------------------------------------------------------------------------------------|
| `state-of-charge`             | Number:Dimensionless     | State of charge (0.1 % resolution)                                                                       |
| `state-of-health`             | Number:Dimensionless     | State of health                                                                                          |
| `voltage`                     | Number:ElectricPotential | Tower voltage                                                                                            |
| `output-voltage`              | Number:ElectricPotential | Voltage at the tower output, behind the main relay                                                       |
| `current`                     | Number:ElectricCurrent   | Tower current                                                                                            |
| `power`                       | Number:Power             | Tower current × tower output voltage                                                                     |
| `charged-energy`              | Number:Energy            | Lifetime charged energy of the tower (Wh resolution)                                                     |
| `discharged-energy`           | Number:Energy            | Lifetime discharged energy of the tower (Wh resolution)                                                  |
| `usable-capacity`             | Number:Energy            | Nominal capacity of the tower reduced by its state of health                                             |
| `stored-energy`               | Number:Energy            | Usable capacity of the tower multiplied by its state of charge (0.1 % resolution)                        |
| `efficiency`                  | Number:Dimensionless     | Lifetime discharged energy of the tower divided by its lifetime charged energy (advanced)                |
| `max-cell-voltage`            | Number:ElectricPotential | Highest cell voltage                                                                                     |
| `max-cell-voltage-cell`       | Number                   | Number of the cell with the highest voltage                                                              |
| `min-cell-voltage`            | Number:ElectricPotential | Lowest cell voltage                                                                                      |
| `min-cell-voltage-cell`       | Number                   | Number of the cell with the lowest voltage                                                               |
| `average-cell-voltage`        | Number:ElectricPotential | Average cell voltage                                                                                     |
| `cell-voltage-spread`         | Number:ElectricPotential | Highest minus lowest cell voltage (1 mV resolution)                                                      |
| `max-cell-temperature`        | Number:Temperature       | Highest cell temperature                                                                                 |
| `max-cell-temperature-sensor` | Number                   | Number of the sensor with the highest temperature                                                        |
| `min-cell-temperature`        | Number:Temperature       | Lowest cell temperature                                                                                  |
| `min-cell-temperature-sensor` | Number                   | Number of the sensor with the lowest temperature                                                         |
| `average-cell-temperature`    | Number:Temperature       | Average temperature of all sensors of the tower                                                          |
| `balancing-cells`             | Number                   | Number of cells currently being balanced                                                                 |
| `warning`                     | Switch                   | `ON` while the tower reports a warning                                                                   |
| `warnings`                    | String                   | The tower warnings as text, or `None`                                                                    |
| `error`                       | Switch                   | `ON` while the tower reports an error                                                                    |
| `errors`                      | String                   | The tower errors as text, e.g. `Main relay failure`, or `None`                                           |
| `event`                       | Number                   | Advanced. Code of the newest entry of the event log of the tower, see [below](#history-of-the-event-log) |

### Group `tower-<n>-module-<m>`

One group per module, updated every `detailInterval`.
Module m holds cells `(m-1) × 32 + 1` to `m × 32` of the tower for HVS (16 cells per module for HVM), in the order the battery reports them.
HVM modules only have the channels `cell-voltage-01` … `cell-voltage-16` and `cell-temperature-01` … `cell-temperature-08`.
A module's `balancing-cells` and `balancing-cell-numbers` show which module and which cells the battery keeps balancing, an early sign of a weak module.
They are `UNDEF` for the 5th module of a 160-cell tower without `readExtendedCells`.
Cell and sensor numbers count from 1 within the module.

| Channel                                       | Type                     | Description                                                                      |
|-----------------------------------------------|--------------------------|----------------------------------------------------------------------------------|
| `voltage`                                     | Number:ElectricPotential | Sum of the cell voltages of the module                                           |
| `max-cell-voltage`                            | Number:ElectricPotential | Highest cell voltage of the module                                               |
| `max-cell-voltage-cell`                       | Number                   | Number of the cell with the highest voltage, 1–32 within the module              |
| `min-cell-voltage`                            | Number:ElectricPotential | Lowest cell voltage of the module                                                |
| `min-cell-voltage-cell`                       | Number                   | Number of the cell with the lowest voltage, 1–32 within the module               |
| `average-cell-voltage`                        | Number:ElectricPotential | Average cell voltage of the module                                               |
| `cell-voltage-spread`                         | Number:ElectricPotential | Highest minus lowest cell voltage of the module                                  |
| `max-cell-temperature`                        | Number:Temperature       | Highest temperature of the module                                                |
| `max-cell-temperature-sensor`                 | Number                   | Number of the sensor with the highest temperature, 1–12 within the module        |
| `min-cell-temperature`                        | Number:Temperature       | Lowest temperature of the module                                                 |
| `min-cell-temperature-sensor`                 | Number                   | Number of the sensor with the lowest temperature, 1–12 within the module         |
| `average-cell-temperature`                    | Number:Temperature       | Average temperature of the module                                                |
| `balancing-cells`                             | Number                   | Number of cells of the module currently being balanced (advanced)                |
| `balancing-cell-numbers`                      | String                   | Cells of the module currently being balanced, e.g. `5, 17`, or `None` (advanced) |
| `cell-voltage-01` … `cell-voltage-32`         | Number:ElectricPotential | Voltage of each cell (HVM: 01 … 16)                                              |
| `cell-temperature-01` … `cell-temperature-12` | Number:Temperature       | Temperature of each sensor (HVM: 01 … 08)                                        |

### Group `events`

Updated every `eventLogInterval` from the logs of the BMU and of each tower.

| Channel           | Type     | Description                                                                                                                             |
|-------------------|----------|-----------------------------------------------------------------------------------------------------------------------------------------|
| `last-event`      | String   | Newest log entry with its reason where it has one, e.g. `BMS 1: Stop discharging` or `BMU: System status changed (Pre-charge → Active)` |
| `last-event-time` | DateTime | Time of the newest log entry                                                                                                            |
| `event`           | Trigger  | Fired once for every new log entry, oldest first, with the source and event code as payload, e.g. `BMS1:7`                              |
| `event-details`   | Trigger  | Advanced. Fired after `event` for the same entry, with the entry as a JSON object, see [below](#payload-of-event-details)               |
| `bmu-event`       | Number   | Advanced. Code of the newest entry of the event log of the BMU, see [below](#history-of-the-event-log)                                  |
| `system-state`    | Number   | Advanced. System state after the newest change of it, see [below](#history-of-the-event-log)                                            |

`last-event` leaves out the values the battery records with an entry, such as the state of charge, voltage and current.
It therefore takes only a limited number of different texts and is suitable for persistence and for timeline charts.
The recorded values are part of the `event-details` payload.
The daily `Timing record` of a BMS reports only the state of charge, because the battery stores different data with this entry depending on its firmware version.

Entries with a reason are status changes of the BMU, events records (the error or the warnings that appeared or disappeared), power off and date/time calibration.
The reasons of power off and date/time calibration and the BMU errors from `Address registration failed` on have not yet been seen in the log of a real battery.
If you see one, please report it in the community thread.

The entries of the BMU and of the towers are read one log after the other, but reported as one stream ordered by time.

When a reading finds several new entries, `last-event` and `last-event-time` show the newest of them, while the triggers fire once for each entry.
A rule triggered by `event` or `event-details` should therefore take the entry from its payload (`receivedEvent`), not from `last-event`.
Use `event` to react to a specific entry: in the Main UI it offers the known events by name, and its payload does not depend on the language.
Use `event-details` where a rule needs the time of the entry, the values it carries or the reason behind it.

#### Payload of `event-details`

```json
{
  "time": "2026-11-28T15:28:14+01:00",
  "id": "BMS1:5",
  "unit": "BMS",
  "tower": 1,
  "code": 5,
  "event": "Stop charging",
  "soc": 7,
  "soh": 94,
  "voltage": 309.2,
  "current": 0.0,
  "text": "BMS 1: Stop charging (SoC 7 %, 309.2 V, 0.0 A)"
}
```

| Member                                     | Type    | Entries that have it                                    | Description                                                                                              |
|--------------------------------------------|---------|---------------------------------------------------------|----------------------------------------------------------------------------------------------------------|
| `time`                                     | string  | all                                                     | Time of the entry in ISO-8601, corrected by the offset of the battery clock, in the time zone of openHAB |
| `id`                                       | string  | all                                                     | Payload of the `event` trigger of the same entry, e.g. `BMS1:5`                                          |
| `unit`                                     | string  | all                                                     | `BMU` or `BMS`                                                                                           |
| `tower`                                    | number  | BMS                                                     | Number of the tower                                                                                      |
| `code`                                     | number  | all                                                     | Event code                                                                                               |
| `event`                                    | string  | all                                                     | Name of the event, translated                                                                            |
| `reason`                                   | string  | entries with a reason                                   | Reason of the entry, translated                                                                          |
| `reasonCode`                               | number  | power off, date/time calibration, BMU events record     | Value the reason is read from; a power off that reports no reason has none                               |
| `present`                                  | boolean | BMU events record                                       | Whether the condition appeared or disappeared                                                            |
| `errorBits`                                | number  | BMU events record with `reasonCode` 23                  | Bitmap of the BMU error numbers 0 to 15, which such an entry carries instead of a single error           |
| `from`, `to`                               | number  | BMU system status changed                               | System status before and after the change                                                                |
| `warningBits`, `warning3Bits`, `faultBits` | number  | BMS events record                                       | Bitmaps of the warnings and faults, see below; also reported when they are zero                          |
| `soc`                                      | number  | BMS entries that record values, and the `Timing record` | State of charge in %                                                                                     |
| `soh`                                      | number  | BMS entries whose byte holds it, see below              | State of health in %                                                                                     |
| `voltage`                                  | number  | BMS entries that record values                          | Battery voltage in V                                                                                     |
| `current`                                  | number  | BMS entries that record values                          | Current in A, negative while charging                                                                    |
| `text`                                     | string  | all                                                     | The event, its reason and the recorded values as one translated line, without the time                   |

Members an entry does not have are left out, so a rule has to check for them.
`soh` is reported for the BMS entries that record values and for the `Timing record`, except for the entries of a state of charge calibration and for `Address registered`:
the calibration entries hold the state of charge before and after the calibration where the other entries have the state of health, and `Address registered` has not been seen in the log of a real battery yet, so its byte could not be confirmed against the state of health the battery reports.
`event`, `reason` and `text` follow the language of openHAB; the other members do not depend on it.

The bits of the three bitmaps of a BMS events record have the meaning of the tower `warnings` and `errors` channels:

| Bit | `warningBits`                       | `warning3Bits`                     | `faultBits`                              |
|-----|-------------------------------------|------------------------------------|------------------------------------------|
| 0   | Battery overvoltage                 | Battery overvoltage                | Cell voltage sensor failure              |
| 1   | Battery undervoltage                | Battery undervoltage               | Temperature sensor failure               |
| 2   | Cell overvoltage                    | Cell overvoltage                   | Cell monitoring communication failure    |
| 3   | Cell undervoltage                   | Cell undervoltage                  | Pack voltage sensor failure              |
| 4   | Cell imbalance                      | Voltage sensor failure             | Current sensor failure                   |
| 5   | High temperature while charging     | Temperature sensor failure         | Charging switch failure                  |
| 6   | Low temperature while charging      | High temperature while discharging | Discharging switch failure               |
| 7   | High temperature while discharging  | Low temperature while discharging  | Pre-charge switch failure                |
| 8   | Low temperature while discharging   | High temperature while charging    | Main relay failure                       |
| 9   | Overcurrent while charging          | Low temperature while charging     | Pre-charge failed                        |
| 10  | Overcurrent while discharging       | Overcurrent while discharging      | Heater failure                           |
| 11  | Hardware overcurrent while charging | Overcurrent while charging         | Cooling failure                          |
| 12  | Short circuit                       | Main circuit failure               | Cell monitoring balancing failure        |
| 13  | Inverse connection                  | Short circuit alarm                | Cell failure                             |
| 14  | Interlock switch abnormal           | Cell imbalance                     | Circuit board temperature sensor failure |
| 15  | Air switch abnormal                 | Current sensor failure             | Functional safety failure                |

The battery keeps several weeks of entries per unit and hands them out in pages of 20, newest first.
Each request returns the next older page, and only after a pause of about two minutes does the battery start at the newest page again.
The binding therefore reads the event logs at most every 150 seconds, also when `eventLogInterval` is set lower or a reading failed.
If more than 20 entries were written since the previous reading, it reads up to 5 pages, so that up to 100 new entries fire the trigger.
After a restart of openHAB or of the binding, entries that were already in the log do not fire the trigger again; only newer entries do.
The battery clock is not set automatically, so the binding corrects the times of the log entries by the measured deviation (see `bmu-clock-offset`).

### History of the Event Log

The battery keeps a log of its last entries and hands it out page by page, so a log holds entries from before openHAB started.
The binding publishes those entries as a [time series](https://www.openhab.org/docs/concepts/persistence.html), which records each entry at the time the battery logged it instead of the time openHAB read it.

| Channel               | Value                                                                  |
|-----------------------|------------------------------------------------------------------------|
| `events#bmu-event`    | Code of each entry of the BMU log                                      |
| `tower-<n>#event`     | Code of each entry of the log of tower n                               |
| `events#system-state` | State the system changed to, from the BMU entries that report a change |
| `events#last-event`   | Text of each entry of every log                                        |

The codes and states are numbers, so that persistence and charts do not depend on the language; the Main UI shows the text of each value.
`system-state` has no other source than the event log: the status block of the battery does not carry the system state, so the channel stays undefined until the log holds a change of it.

Three conditions have to be met for the history to be stored:

- The persistence service has to be able to store historic values, which in openHAB means a `ModifiablePersistenceService`, for example InfluxDB or JDBC. rrd4j and MapDB cannot.
- The items have to be persisted with the strategy `forecast`, which is the strategy openHAB stores a time series with. `everyUpdate` works as well, but it also records a second value at the time of the reading, as `everyChange` and `everyMinute` do.
- The thing has to have read the log at least once, which happens every `eventLogInterval`.

The history is written with the policy `ADD`, which adds the entries without removing anything.
Reading a log again therefore offers the same entries at the same times, which a persistence service keeps as one value per time instead of a duplicate.
That holds as long as the times do not move, which is what the correction described next is pinned for.

The battery reports its entries in the time of its own clock, which the binding corrects by the deviation of that clock from openHAB.
The deviation is measured once and then kept for as long as the position is kept, because an entry that is read again has to carry the time it was published with.
The battery clock has a resolution of one second and the deviation is measured against the current time, so a second measurement yields another value even for a clock that never moved; every entry of a history that is recovered again would then be stored next to the value already held instead of over it.
The correction is stored together with the position and is dropped with it when the battery is replaced or the thing is removed.

**Synchronise the battery clock before you create the first thing for a battery.**
The correction is pinned from the deviation measured then and is not revised afterwards, so a clock that is a minute off files every entry a minute off for as long as the thing exists.
`diagnostics#bmu-clock-offset` reports the deviation measured in the last reading, positive if the battery clock is ahead.
The binding logs a warning when the deviation it pins is larger than a minute, and once more if the clock later moves that far away from the pinned correction.

**Do not synchronise the battery clock and then read a history again.**
The log keeps the time its clock had when an entry was written, and synchronising does not rewrite those entries, so a log that spans a correction of the clock holds two kinds of time and no single correction fits both.
A history read after such a correction would file the older entries wrong and publish them a second time next to the ones already stored.
If the clock has to be corrected, either keep the thing as it is, which keeps the pinned correction and the times of the entries already stored, or create the thing again with `eventLogFrom` set to the moment of the correction, so that the new thing pins the new deviation and only recovers the entries that were written under it.

Several entries of a unit can share one second; because a time series holds one entry per timestamp, such entries are moved a millisecond apart, which keeps all of them and the order the battery logged them in.

The binding remembers the newest entry of every unit across restarts, so after a restart it reads a log only back to the entry it reported last and closes exactly the gap openHAB missed.
The position is kept per thing together with the serial number of the battery and is dropped when the battery is replaced or the thing is removed.
A unit whose history the binding has not published yet, for example after the thing was created, is read as far back as `eventLogFrom` and `eventLogPages` allow, 5 pages of 20 entries by default; an older entry cannot be reached.
That reading only happens once an item is linked to one of the channels it fills, because a time series without a linked item is dropped and the unit would never offer its history again.
Link the items first, then the history arrives with the next reading of the log; the order in which you create them does not matter.
The binding remembers which channels a history reached, so a channel that is linked later is filled from a new reading of the log instead of staying empty.
`events#last-event` carries the entries of every unit, so linking it does not count as the history of the `event` channel of a tower.

Two settings bound such a reading, and it stops at whichever of them comes first.
**`eventLogFrom` says how much history you want**; `eventLogPages` is a cap on how long the battery may be busy producing it.

`eventLogFrom` is the oldest entry a recovery may reach, as a date and time of the openHAB time zone, for example `2026-12-05T18:00:00`, or one that names its own offset; empty means no limit.
It is compared against the corrected time, the one the entries carry in persistence, so it can be read off a stored series.
It bounds every reading that no entry already reported bounds: a recovery, and the first reading of a unit, which publishes its page as a history as well.
A reading that closes the gap to the entry a unit reported last is bounded by that entry and is never shortened by the setting, however far back that entry is.
Lowering it recovers the history of every unit again, because the log then reaches further back than the entries that were published before; raising it changes nothing.

`eventLogPages` is the number of pages of 20 entries a recovery may read.
A page takes about three seconds, the pages of a unit are read in one cycle, and the battery reports nothing else while that cycle runs, so 1000 pages keep the thing busy for the better part of an hour and its other channels do not update in the meantime.
That is what the cap is for, and why the default of 5 pages is deliberately small.
It has no upper bound, because a reading stops at the end of the log anyway: a value beyond the length of the log reads the whole log.
Raising it recovers the history of every unit again, as far back as the new value allows; lowering it changes nothing, so a value that was once used is not read again with fewer pages.

Because the cap applies as well, a recovery can run out of pages before it reaches `eventLogFrom` — asking for a year with the default of 5 pages yields 100 entries.
The binding reports that at `info`, naming the limit it did not reach, so raise `eventLogPages` when you widen `eventLogFrom`.

Use `eventLogFrom` when you create a thing again for a battery whose entries are already stored.
A thing that is created anew has no position and no recovered channels, so it reads every log as far back as it may and publishes every entry it finds, at the correction it pins rather than the one those entries were written with.
Set it to the moment you create the thing to publish nothing that is already there, or to the newest entry you have if you also want the gap closed; the limit applies to every unit, so a unit whose stored entries end earlier than it loses what lies in between.
With the limit at the moment of creation there is nothing in the log the binding may report, so the event channels stay undefined until the battery writes the next entry.

Such a reading takes about three seconds per page, long enough to be interrupted by the outage of a battery without internet access, and an interrupted reading has to start over because the battery rewinds to its newest page after about two minutes.
A battery without internet access goes silent for about 20 seconds every two minutes; a battery that stays reachable can be read deeper.
A log can reach back years — an HVS 7.7 returned 11820 entries of its BMU log, back to the day it was commissioned — so a recovery can reach past the retention of the persistence service.
A service that rejects values older than its retention window logs an error for the entries it drops while storing the rest; the entries are not lost by the binding, they are refused by the service.
The binding therefore recovers **one unit per cycle**: the BMU in the first reading of the log, tower 1 in the second and so on.
A battery with three towers has its whole history after four readings.

The first reading of a unit after a restart fires no trigger, so a restart causes no notifications for entries that are only being recovered; those entries still reach the history.
If more entries were written than a reading can reach, the entries in between are out of reach, because the battery always answers with its newest page again.

### Group `diagnostics`

| Channel              | Type        | Description                                                                                        |
|----------------------|-------------|----------------------------------------------------------------------------------------------------|
| `bmu-clock-offset`   | Number:Time | How far the battery clock, taken as UTC, is ahead of the openHAB clock; negative when it is behind |
| `last-detail-update` | DateTime    | Time of the last successful cell measurement                                                       |

## Full Example

### Thing Configuration

```java
Thing bydbatterybox:hv-premium:home "BYD Battery-Box" [ hostname="192.168.69.9", refreshInterval=60, detailInterval=600, eventLogInterval=600 ]
```

### Item Configuration

```java
Group gBattery "Battery" ["Battery"]

Number:Dimensionless     BYD_SoC          "State of Charge [%.0f %%]"     <batterylevel> (gBattery) ["Measurement", "StateOfCharge"] { channel="bydbatterybox:hv-premium:home:status#state-of-charge" }
Number:Dimensionless     BYD_SoH          "State of Health [%.0f %%]"                    (gBattery) ["Measurement"]                  { channel="bydbatterybox:hv-premium:home:status#state-of-health" }
Number:Power             BYD_Power        "Power [%.0f W]"                               (gBattery) ["Measurement", "Power"]         { channel="bydbatterybox:hv-premium:home:status#power" }
Switch                   BYD_Error        "Error"                                        (gBattery) ["Alarm"]                        { channel="bydbatterybox:hv-premium:home:status#error" }
String                   BYD_Errors       "Errors [%s]"                                  (gBattery) ["Status"]                       { channel="bydbatterybox:hv-premium:home:status#errors" }

Number:ElectricPotential BYD_CellSpread   "Cell Spread [%.0f mV]"                        (gBattery) ["Measurement", "Voltage"]       { channel="bydbatterybox:hv-premium:home:tower-1#cell-voltage-spread", unit="mV" }
Number:ElectricPotential BYD_CellMin      "Lowest Cell [%.0f mV]"                        (gBattery) ["Measurement", "Voltage"]       { channel="bydbatterybox:hv-premium:home:tower-1#min-cell-voltage", unit="mV" }
Number                   BYD_CellMinNo    "Lowest Cell No. [%d]"                         (gBattery)                                  { channel="bydbatterybox:hv-premium:home:tower-1#min-cell-voltage-cell" }
Number:ElectricPotential BYD_M1_Spread    "Module 1 Spread [%.0f mV]"                    (gBattery) ["Measurement", "Voltage"]       { channel="bydbatterybox:hv-premium:home:tower-1-module-1#cell-voltage-spread", unit="mV" }
Number:ElectricPotential BYD_M1_Cell01    "Module 1 Cell 1 [%.0f mV]"                    (gBattery) ["Measurement", "Voltage"]       { channel="bydbatterybox:hv-premium:home:tower-1-module-1#cell-voltage-01", unit="mV" }
Number:Temperature       BYD_M1_Temp01    "Module 1 Sensor 1 [%.0f °C]"                  (gBattery) ["Measurement", "Temperature"]   { channel="bydbatterybox:hv-premium:home:tower-1-module-1#cell-temperature-01" }

String                   BYD_LastEvent    "Last Event [%s]"                              (gBattery) ["Status"]                       { channel="bydbatterybox:hv-premium:home:events#last-event" }
DateTime                 BYD_LastEventTime "Last Event Time [%1$tF %1$tR]"               (gBattery) ["Status", "Timestamp"]          { channel="bydbatterybox:hv-premium:home:events#last-event-time" }
```

To keep the history of every cell, link all `cell-voltage-*` and `cell-temperature-*` channels and persist them, e.g. with an `everyChange` strategy.
Cell voltages change in steps of 1 mV, so `everyChange` stores only real changes.

### Rule Example

Alert when the voltage spread between the cells of a tower exceeds 80 mV, log every new battery event, and react to one specific event:

```java
rule "Battery cell spread alert"
when
    Item BYD_CellSpread changed
then
    val spread = (BYD_CellSpread.state as QuantityType<?>).toUnit("mV").doubleValue
    if (spread > 80) {
        logWarn("battery", "Cell voltage spread is {} mV, lowest cell is no. {}", spread, BYD_CellMinNo.state)
    }
end

rule "Battery event"
when
    Channel "bydbatterybox:hv-premium:home:events#event-details" triggered
then
    logInfo("battery", "Battery event {}", transform("JSONPATH", "$.text", receivedEvent))
end

rule "Battery stopped discharging"
when
    Channel "bydbatterybox:hv-premium:home:events#event" triggered "BMS1:7"
then
    logInfo("battery", "Tower 1 stopped discharging")
end
```

The spread depends on the state of charge: near empty and near full, LiFePO4 cells show a much larger spread than in the middle range.
Compare values taken at a similar state of charge, or use a lower threshold in the middle range.

## Troubleshooting

### Thing Status Messages

| Thing status message                 | Meaning                                                                                                 |
|--------------------------------------|---------------------------------------------------------------------------------------------------------|
| Another client is probably connected | The battery refused the connection. Close the BYD app or the other tool.                                |
| The battery cannot be reached        | Wrong hostname or port, the battery or the forwarding host is offline, or the Wi-Fi connection is down. |
| The battery did not answer in time   | The connection is slow or interrupted; increase `connectionTimeout` if this happens regularly.          |

### When a Reading Fails

If the battery cannot be reached or does not answer, the binding repeats the reading 20 seconds later, before it reports the Thing as `OFFLINE`.
While the battery stays unreachable, the binding keeps trying at the next readings, waiting longer after each failed attempt.

### Short Interruptions Without Internet Access

If the battery is blocked from the internet, for example by a router or firewall rule, its network connection restarts every 103 seconds.
Each time, the battery does not answer on the network for about 19 seconds, not even to `ping`.
In a measurement over 14 hours, about one in five readings fell into such an interruption.
The repeated reading 20 seconds later always succeeded, so the values arrived only a little later and the Thing stayed `ONLINE`.
No setting is needed for this, and allowing the battery to access the internet made the interruptions disappear.

If the Thing still goes `OFFLINE` regularly with the message that the battery cannot be reached, the cause is probably a different one: check the cable or Wi-Fi connection and the battery's address.

### Logging

Set the log level of `org.openhab.binding.bydbatterybox` to `DEBUG` to see every reading with its result and duration, or to `TRACE` to also see the data exchanged with the battery.

## Credits

BYD does not publish the protocol.
The binding was written from scratch, using the following projects to understand the protocol:

- [ioBroker.bydhvs](https://github.com/christianh17/ioBroker.bydhvs)
- [python-bydhvs](https://github.com/bbr111/python-bydhvs)
- [smarthomeNG plugin byd_bat](https://github.com/smarthomeNG/plugins/tree/develop/byd_bat), which also documents the event log
- [byd_battery_box for Home Assistant](https://github.com/TimWeyand/byd_battery_box), whose code tables and recorded event logs helped to decode the tower status words and more event entries

Readings were cross-checked with "BYD-Logger" by Olli from the Photovoltaik-Forum.
