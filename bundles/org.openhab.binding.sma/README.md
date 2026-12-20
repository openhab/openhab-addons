# SMA Binding

This binding reads SMA inverters via the SMA Modbus protocol (Modbus TCP).
It uses the Modbus TCP bridge of the [Modbus Binding](/addons/bindings/modbus/), which is installed together with this binding.

The binding is **read only**.
It uses the SMA specific registers (unit ID 3), not SunSpec, and therefore offers SMA values that SunSpec does not have: device and grid relay status, events, insulation and residual current, battery values and the values of an SMA Energy Meter / Sunny Home Manager as known by the inverter.

## Supported Devices

SMA devices of the **Speedwire platform** share one Modbus register space; they differ in the registers they offer.
The binding detects the available channels itself (see [Channel Detection](#channel-detection)), so no model specific configuration is needed.

Tested:

- Sunny Tripower 10.0 SE (hybrid inverter with battery and Sunny Home Manager)
- Sunny Tripower 10.0-3AV-40

According to the SMA register lists the following devices use the same registers and are expected to work:
Sunny Tripower 3.0–10.0 (-3AV-40), Sunny Tripower 5.0–10.0 SE, Sunny Tripower CORE1, Sunny Tripower TL-30, Sunny Highpower PEAK3, Sunny Boy 3.0–6.0 (-1AV-41, -1VL-40), Sunny Boy Storage 2.5 and 3.7–6.0.
Reports about further devices are welcome.

Not supported:

- devices of the ennexOS platform (e.g. Sunny Tripower X, Sunny Tripower 80, Data Manager): same register numbers, but different unit IDs per device
- older devices without Modbus interface

## Supported Things

| Thing type         | Device class     | Example                                  |
| ------------------ | ---------------- | ---------------------------------------- |
| `inverter`         | Solar inverter   | Sunny Tripower -3AV-40, CORE1, Sunny Boy |
| `hybrid-inverter`  | Hybrid inverter  | Sunny Tripower SE                        |
| `battery-inverter` | Battery inverter | Sunny Boy Storage                        |

The thing types differ only in the channel groups they offer.
If the device class reported by the device does not match the thing type, a warning in the log names the fitting thing type.

## Preparation

1. Enable the Modbus server of the inverter: in the inverter's web interface (installer login) under _Device Parameters_ → _External Communication_ → _Modbus_ → _TCP Server_ set _Activated_ to _Yes_.
   The menu names may differ with the firmware version; the default port is 502.
1. Create a Modbus TCP bridge (`modbus:tcp`) with the IP address of the inverter, port 502 and **id 3**, the unit ID of the SMA specific registers.
   The inverter also offers SunSpec at unit ID 126 (SMA unit ID + 123), e.g. for the SunSpec binding, but this binding does not use it.
   Both can be used side by side, each with its own bridge.
1. Add one of the SMA things to the bridge.

An SMA inverter accepts at most 4 Modbus TCP connections.
Every bridge to the same inverter uses one of them.

## Thing Configuration

| Parameter     | Default | Description                                                                                                                             |
| ------------- | ------- | --------------------------------------------------------------------------------------------------------------------------------------- |
| `refresh`     | 15      | Poll interval in seconds for power, current, voltage and status values, at least 10 (SMA recommends at least 10 s).                     |
| `slowRefresh` | 60      | Poll interval in seconds for counters, temperatures and diagnostic values, at least 10. A value below `refresh` is raised to `refresh`. |
| `maxTries`    | 3       | Maximum tries per read request.                                                                                                         |
| `mppTrackers` | 0       | Number of DC inputs (groups `dc-a` … `dc-f`), 0 to 6. 0 detects them automatically.                                                     |

All parameters are advanced; the defaults fit the SMA devices.

## Channel Detection

An SMA device returns "not a number" (NaN) for registers it does not support, but it does the same for many registers at night.
Therefore the binding decides at initialization which channels to create:

- Values that are valid around the clock if supported (device health, events, counters, battery) are decided immediately.
- Values that are only valid while the inverter feeds in (AC and DC values, grid relay, operating and run status, insulation, residual current) are decided while the inverter feeds in.
  If the thing is initialized at night, these channels are created and decided at the first poll in operation; unsupported ones are removed then.
- The groups `battery` and `meter` are removed completely if the device has no battery or no energy meter data.
- If a register has an old and a new address (e.g. reactive power 31497 / 30805), the one returning a value is used.
- Some devices return 0 instead of NaN for registers they do not support.
  The lifetime counters `energy#operating-time`, `energy#feed-in-time` and `energy#pv-total-yield` are therefore removed if they report 0.
- A single NaN (or 0 of a lifetime counter) is no proof: such channels are read once more after `slowRefresh` seconds and created if they return a value then.
  Only a Modbus exception of the device removes a channel at once.

The result is logged at level INFO.
To detect the channels again, e.g. after adding a battery, disable and enable the thing.

## Properties

| Property          | Description                                  |
| ----------------- | -------------------------------------------- |
| `vendor`          | Manufacturer                                 |
| `modelId`         | SMA model designation, e.g. `STP10.0-3SE-40` |
| `serialNumber`    | Serial number                                |
| `firmwareVersion` | Software package, e.g. `4.8.39.R`            |
| `deviceClass`     | SMA device class                             |

## Channels

Values the device reports as "not available" (NaN) are handled per channel, as given in the column _When not available_:

- Power and current (`0`): SMA devices report NaN instead of 0 while their power stage is off, e.g. at night.
  These channels therefore show `0` while the inverter does not feed in, and `UNDEF` while it feeds in.
- Other measurement values become `UNDEF`.
- Counters keep their last value.

<!-- BEGIN channel tables -->

### Group `status`

Device status.
Status codes are numbers with state options (labels as in the SMA documentation).

| Channel              | Type   | Register | Description                         | When not available |
| -------------------- | ------ | -------- | ----------------------------------- | ------------------ |
| `health`             | Number | 30201    | Device Health (status code)         | UNDEF              |
| `grid-relay`         | Number | 30217    | Grid Relay (status code)            | UNDEF              |
| `operating-status`   | Number | 40029    | Operating Status (status code)      | UNDEF              |
| `run-status`         | Number | 33003    | Run Status (status code)            | UNDEF              |
| `derating-reason`    | Number | 30219    | Derating Reason (status code)       | UNDEF              |
| `recommended-action` | Number | 30211    | Recommended Action (status code)    | UNDEF              |
| `event-message`      | Number | 30213    | Event Message (status code)         | UNDEF              |
| `corrective-action`  | Number | 30215    | Corrective Action (status code)     | UNDEF              |
| `grid-connection`    | Number | 30881    | Plant Grid Connection (status code) | UNDEF              |

### Group `ac`

AC side of the inverter, measured at its grid terminals.

| Channel           | Type                     | Register      | Description                                                                                          | When not available |
| ----------------- | ------------------------ | ------------- | ---------------------------------------------------------------------------------------------------- | ------------------ |
| `active-power`    | Number:Power             | 30775         | Active power at the AC output. Negative when a hybrid inverter charges its battery from the AC side. | 0                  |
| `active-power-l1` | Number:Power             | 30777         | Active Power L1                                                                                      | 0                  |
| `active-power-l2` | Number:Power             | 30779         | Active Power L2                                                                                      | 0                  |
| `active-power-l3` | Number:Power             | 30781         | Active Power L3                                                                                      | 0                  |
| `reactive-power`  | Number:Power             | 31497 → 30805 | Reactive Power                                                                                       | 0                  |
| `apparent-power`  | Number:Power             | 30813         | Apparent Power                                                                                       | 0                  |
| `current`         | Number:ElectricCurrent   | 30795         | AC Current                                                                                           | 0                  |
| `current-l1`      | Number:ElectricCurrent   | 30977         | AC Current L1                                                                                        | 0                  |
| `current-l2`      | Number:ElectricCurrent   | 30979         | AC Current L2                                                                                        | 0                  |
| `current-l3`      | Number:ElectricCurrent   | 30981         | AC Current L3                                                                                        | 0                  |
| `voltage-l1`      | Number:ElectricPotential | 30783         | AC Voltage L1                                                                                        | UNDEF              |
| `voltage-l2`      | Number:ElectricPotential | 30785         | AC Voltage L2                                                                                        | UNDEF              |
| `voltage-l3`      | Number:ElectricPotential | 30787         | AC Voltage L3                                                                                        | UNDEF              |
| `voltage-l1-l2`   | Number:ElectricPotential | 30789         | AC Voltage L1-L2                                                                                     | UNDEF              |
| `voltage-l2-l3`   | Number:ElectricPotential | 30791         | AC Voltage L2-L3                                                                                     | UNDEF              |
| `voltage-l3-l1`   | Number:ElectricPotential | 30793         | AC Voltage L3-L1                                                                                     | UNDEF              |
| `frequency`       | Number:Frequency         | 30803         | AC Frequency                                                                                         | UNDEF              |

### Group `dc-a … dc-f`

One group per DC input (MPP tracker): `dc-a` … `dc-f`.
Groups the device does not have are removed.

| Channel   | Type                     | Register                                      | Description | When not available |
| --------- | ------------------------ | --------------------------------------------- | ----------- | ------------------ |
| `current` | Number:ElectricCurrent   | 30769 / 30957 / 30963 / 30969 / 31209 / 31215 | DC Current  | 0                  |
| `voltage` | Number:ElectricPotential | 30771 / 30959 / 30965 / 30971 / 31211 / 31217 | DC Voltage  | UNDEF              |
| `power`   | Number:Power             | 30773 / 30961 / 30967 / 30973 / 31213 / 31219 | DC Power    | 0                  |

### Group `energy`

Yield and operating time counters.
`total-yield` and `daily-yield` are the AC energy delivered by the inverter, `pv-total-yield` and `pv-power` the PV generation after the DC/AC conversion.
On hybrid inverters these differ, see [Energy Values of Hybrid Inverters](#energy-values-of-hybrid-inverters).
Not every device lists the PV generation registers; the channel detection removes them if the device does not report them.

| Channel          | Type          | Register      | Description                                                                                                                                                                                                                                     | When not available |
| ---------------- | ------------- | ------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------ |
| `total-yield`    | Number:Energy | 30513 → 30529 | AC energy delivered by the inverter. For hybrid inverters it includes battery discharge and excludes battery charging, so it is not the PV generation (see PV Total Yield).                                                                     | last value kept    |
| `daily-yield`    | Number:Energy | 30517 → 30535 | AC energy delivered by the inverter today, including battery discharge. On a hybrid inverter it hardly increases while the PV power charges the battery.                                                                                        | last value kept    |
| `operating-time` | Number:Time   | 30521         | Operating Time                                                                                                                                                                                                                                  | last value kept    |
| `feed-in-time`   | Number:Time   | 30525         | Feed-In Time                                                                                                                                                                                                                                    | last value kept    |
| `pv-total-yield` | Number:Energy | 35471         | PV generation counted by the inverter after the DC/AC conversion, without the energy going through the battery. On a PV inverter it equals the total yield. Not in the register list of every device; removed if the device does not report it. | last value kept    |
| `pv-power`       | Number:Power  | 35469         | PV generation power after the DC/AC conversion, without the battery. The DC input power is the sum of the DC power channels.                                                                                                                    | 0                  |

### Group `meter`

Values of the energy meter at the grid connection point (SMA Energy Meter or Sunny Home Manager on Speedwire), read through this inverter.
They cover the whole site, including other inverters.
Only available if the inverter is configured to use the meter (hybrid inverters for battery control, PV inverters e.g. for feed-in limitation).
If several inverters use the same meter, link the group of one thing only.

| Channel                 | Type                     | Register | Description                                             | When not available |
| ----------------------- | ------------------------ | -------- | ------------------------------------------------------- | ------------------ |
| `grid-draw-power`       | Number:Power             | 30865    | Grid Draw Power                                         | UNDEF              |
| `grid-feed-in-power`    | Number:Power             | 30867    | Grid Feed-In Power                                      | UNDEF              |
| `grid-draw-energy`      | Number:Energy            | 30581    | Grid Draw Energy                                        | last value kept    |
| `grid-feed-in-energy`   | Number:Energy            | 30583    | Grid Feed-In Energy                                     | last value kept    |
| `grid-frequency`        | Number:Frequency         | 31447    | Grid Frequency                                          | UNDEF              |
| `grid-power-factor`     | Number                   | 31433    | Displacement power factor at the grid connection point. | UNDEF              |
| `grid-apparent-power`   | Number:Power             | 31455    | Grid Apparent Power                                     | UNDEF              |
| `grid-reactive-power`   | Number:Power             | 31277    | Grid Reactive Power                                     | UNDEF              |
| `grid-voltage-l1`       | Number:ElectricPotential | 31253    | Grid Voltage L1                                         | UNDEF              |
| `grid-voltage-l2`       | Number:ElectricPotential | 31255    | Grid Voltage L2                                         | UNDEF              |
| `grid-voltage-l3`       | Number:ElectricPotential | 31257    | Grid Voltage L3                                         | UNDEF              |
| `grid-current-l1`       | Number:ElectricCurrent   | 31435    | Grid Current L1                                         | UNDEF              |
| `grid-current-l2`       | Number:ElectricCurrent   | 31437    | Grid Current L2                                         | UNDEF              |
| `grid-current-l3`       | Number:ElectricCurrent   | 31439    | Grid Current L3                                         | UNDEF              |
| `grid-draw-power-l1`    | Number:Power             | 31265    | Grid Draw Power L1                                      | UNDEF              |
| `grid-draw-power-l2`    | Number:Power             | 31267    | Grid Draw Power L2                                      | UNDEF              |
| `grid-draw-power-l3`    | Number:Power             | 31269    | Grid Draw Power L3                                      | UNDEF              |
| `grid-feed-in-power-l1` | Number:Power             | 31259    | Grid Feed-In Power L1                                   | UNDEF              |
| `grid-feed-in-power-l2` | Number:Power             | 31261    | Grid Feed-In Power L2                                   | UNDEF              |
| `grid-feed-in-power-l3` | Number:Power             | 31263    | Grid Feed-In Power L3                                   | UNDEF              |

### Group `battery`

Battery values (`hybrid-inverter`, `battery-inverter`).

| Channel                 | Type                     | Register | Description                                                                                                                                              | When not available |
| ----------------------- | ------------------------ | -------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------ |
| `state-of-charge`       | Number:Dimensionless     | 30845    | Battery State of Charge                                                                                                                                  | UNDEF              |
| `current`               | Number:ElectricCurrent   | 30843    | Battery Current                                                                                                                                          | 0                  |
| `voltage`               | Number:ElectricPotential | 30851    | Battery Voltage                                                                                                                                          | UNDEF              |
| `charge-power`          | Number:Power             | 31393    | Battery Charge Power                                                                                                                                     | 0                  |
| `discharge-power`       | Number:Power             | 31395    | Battery Discharge Power                                                                                                                                  | 0                  |
| `operating-status`      | Number                   | 30955    | Battery Operating Status (status code)                                                                                                                   | UNDEF              |
| `capacity`              | Number:Dimensionless     | 30847    | Battery Capacity                                                                                                                                         | UNDEF              |
| `rated-capacity`        | Number:Energy            | 40187    | Battery Rated Capacity                                                                                                                                   | UNDEF              |
| `temperature`           | Number:Temperature       | 30849    | Battery Temperature                                                                                                                                      | UNDEF              |
| `health`                | Number                   | 31391    | Battery Health (status code)                                                                                                                             | UNDEF              |
| `usage-area`            | Number                   | 31057    | Battery Usage Area (status code)                                                                                                                         | UNDEF              |
| `charged-energy`        | Number:Energy            | 31397    | Energy charged into the battery as counted by the inverter. Differs from BMS Charged Energy, e.g. by the conversion losses between inverter and battery. | last value kept    |
| `discharged-energy`     | Number:Energy            | 31401    | Energy discharged from the battery as counted by the inverter.                                                                                           | last value kept    |
| `bms-charged-energy`    | Number:Energy            | 34661    | Energy charged into the currently connected battery as counted by its battery management system.                                                         | last value kept    |
| `bms-discharged-energy` | Number:Energy            | 34665    | Energy discharged from the currently connected battery as counted by its battery management system.                                                      | last value kept    |

### Group `diagnostics`

Insulation, residual current, temperature and event counters.

| Channel                 | Type                      | Register      | Description           | When not available |
| ----------------------- | ------------------------- | ------------- | --------------------- | ------------------ |
| `residual-current`      | Number:ElectricCurrent    | 31247         | Residual Current      | UNDEF              |
| `insulation-resistance` | Number:ElectricResistance | 30225         | Insulation Resistance | UNDEF              |
| `internal-temperature`  | Number:Temperature        | 30953 → 34113 | Internal Temperature  | UNDEF              |
| `grid-connections`      | Number                    | 30599         | Grid Connections      | last value kept    |
| `event-count-user`      | Number                    | 30559         | Events for User       | last value kept    |
| `event-count-installer` | Number                    | 30561         | Events for Installer  | last value kept    |
| `event-count-service`   | Number                    | 30563         | Events for Service    | last value kept    |
<!-- END channel tables -->

## Energy Values of Hybrid Inverters

On a hybrid inverter the PV energy does not go straight to the AC output.
It may be stored in the battery first and delivered later:

```text
PV array ──► inverter ──► AC output            total-yield, daily-yield, ac#active-power > 0
  dc-*#power    │  ▲
       charging │  │ discharging               battery#charged-energy, battery#discharged-energy
                ▼  │
             battery ◄── AC charging            ac#active-power < 0
```

- `energy#daily-yield` and `energy#total-yield` count the AC energy at the inverter output, i.e. the yield of the whole system including the battery.
  While the PV power charges the battery, the daily yield hardly increases.
  It rises once the battery is full, or later when the battery discharges, e.g. in the evening.
- `energy#pv-total-yield` and `energy#pv-power` are the PV generation after the DC/AC conversion, without the energy going through the battery.
  For the PV generation of the current day, take the difference of `pv-total-yield` since midnight, e.g. with the persistence extension `deltaSince`.
  The power at the DC inputs, before the conversion, is the sum of the `dc-*#power` channels.
- PV generation and AC yield differ by the way through the battery: the battery round trip costs energy, so in the long run the AC yield is lower.
  On days the inverter charges the battery from the AC side (surplus of another inverter or the grid), the AC yield can also be higher than the PV generation.
- There is no counter for the energy the inverter takes in from the AC side; only `ac#active-power` shows it as a negative value.
- On a PV inverter without battery, AC yield and PV generation are the same.

## Full Example

### Thing Configuration

```java
Bridge modbus:tcp:sma "SMA Inverter Modbus" [ host="192.168.1.50", port=502, id=3 ] {
    Thing sma:hybrid-inverter:inverter "SMA Sunny Tripower SE" [ refresh=15, slowRefresh=60 ]
}
```

The SMA thing has to be written with its full UID (`sma:<thing type>:<id>`) inside the Modbus bridge.
The short form (`Thing hybrid-inverter inverter`) would take the binding ID of the bridge (`modbus`) and fail.

### Item Configuration

```java
Number:Power             SMA_AC_Power        "AC Power [%.0f W]"             { channel="sma:hybrid-inverter:inverter:ac#active-power" }
Number:Power             SMA_Grid_Draw       "Grid Draw [%.0f W]"            { channel="sma:hybrid-inverter:inverter:meter#grid-draw-power" }
Number:Power             SMA_Grid_Feed_In    "Grid Feed-In [%.0f W]"         { channel="sma:hybrid-inverter:inverter:meter#grid-feed-in-power" }
Number:Dimensionless     SMA_Battery_SoC     "Battery [%.0f %%]"             { channel="sma:hybrid-inverter:inverter:battery#state-of-charge", unit="%" }
Number:Energy            SMA_Daily_Yield     "Daily Yield [%.2f kWh]"        { channel="sma:hybrid-inverter:inverter:energy#daily-yield" }
Number                   SMA_Health          "Health [%s]"                   { channel="sma:hybrid-inverter:inverter:status#health" }
```

AC power, grid draw and grid feed-in are read in one Modbus request, so they form a consistent snapshot, e.g. for a house consumption calculation.

## Troubleshooting

| Thing status                    | Meaning                                                                                                                                                                                                                                                                                     |
| ------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `UNKNOWN`                       | The binding is detecting the channels, or the bridge has just come back online. The thing goes online with the first answer of the inverter.                                                                                                                                                |
| `OFFLINE (COMMUNICATION_ERROR)` | The inverter cannot be reached or does not answer. The binding then sends only one request per attempt, first after `refresh` seconds (`slowRefresh` during initialization), doubling the delay up to 5 minutes. With the first answer it reads all values again and the thing goes online. |
| `OFFLINE (CONFIGURATION_ERROR)` | A configuration parameter is out of range, see [Thing Configuration](#thing-configuration).                                                                                                                                                                                                 |
| `OFFLINE (BRIDGE_OFFLINE)`      | The Modbus bridge is offline.                                                                                                                                                                                                                                                               |

For details enable debug logging for `org.openhab.binding.sma` (and `org.openhab.core.io.transport.modbus` for the Modbus communication).
