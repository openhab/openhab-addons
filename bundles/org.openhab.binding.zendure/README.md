# Zendure Binding

This binding integrates [Zendure](https://zendure.com) SolarFlow battery storage systems.
It reads their state and controls how much power they take from the grid or supply to the home.
It uses the local HTTP API of the devices, so neither a cloud account nor an internet connection is needed.

## Supported Things

| Thing       | Description                      |
|-------------|----------------------------------|
| `solarflow` | SolarFlow battery storage system |

The binding was tested with the SolarFlow 2400 AC.
Other devices with the [local API of Zendure](https://github.com/Zendure/zenSDK), such as the SolarFlow 800, 1600 AC+ and 2400 Pro, share the same property definitions and should work as well.
Channels a model does not support are `UNDEF`.

Smart meters of Zendure are not supported.

## Discovery

Devices in the local network are discovered automatically using mDNS.

If a device is not found, check that its local API is enabled.
The documentation of Zendure describes how to do this for each firmware version.

## Thing Configuration

| Name              | Type    | Description                              | Default | Required | Advanced |
|-------------------|---------|------------------------------------------|---------|----------|----------|
| `hostname`        | text    | Hostname or IP address of the device     | N/A     | yes      | no       |
| `port`            | integer | HTTP port of the device                  | 80      | no       | yes      |
| `refreshInterval` | integer | Interval the device is polled in seconds | 10      | no       | yes      |

It is recommended to assign a fixed IP address to the device.

## Channels

The channels of the group `settings` marked with RW can be changed, all others are read-only.

### Group `battery`

| Channel       | Type                     | Description                                                                                           |
|---------------|--------------------------|-------------------------------------------------------------------------------------------------------|
| `level`       | Number:Dimensionless     | State of charge                                                                                       |
| `state`       | String                   | Whether the battery is charging or discharging: `STANDBY`, `CHARGING`, `DISCHARGING`                  |
| `limit-state` | String                   | Whether the battery reached its maximum or minimum level: `NORMAL`, `CHARGE_LIMIT`, `DISCHARGE_LIMIT` |
| `calibrating` | Switch                   | Whether the state of charge is being calibrated                                                       |
| `heating`     | Switch                   | Whether the battery is being heated                                                                   |
| `voltage`     | Number:ElectricPotential | Battery voltage                                                                                       |

### Group `power`

| Channel             | Type         | Description                                       |
|---------------------|--------------|---------------------------------------------------|
| `grid-input`        | Number:Power | Power taken from the grid                         |
| `home-output`       | Number:Power | Power supplied to the home                        |
| `battery-charge`    | Number:Power | Power flowing into the battery                    |
| `battery-discharge` | Number:Power | Power flowing out of the battery                  |
| `solar-input`       | Number:Power | Power of the solar panels connected to the device |
| `off-grid`          | Number:Power | Power at the off-grid socket                      |

### Group `settings`

| Channel            | Type                 | Access | Description                                                                                         |
|--------------------|----------------------|--------|-----------------------------------------------------------------------------------------------------|
| `power-setpoint`   | Number:Power         | RW     | Power supplied to the home, negative values charge the battery from the grid                        |
| `ac-mode`          | String               | R      | Whether the device is set to charge from or to supply power to the home grid: `INPUT`, `OUTPUT`     |
| `input-limit`      | Number:Power         | R      | Power limit for charging from the grid                                                              |
| `output-limit`     | Number:Power         | R      | Power limit for supplying the home                                                                  |
| `max-charge-power` | Number:Power         | RW     | Highest charge power the device allows                                                              |
| `max-output-power` | Number:Power         | R      | Highest output power of the inverter                                                                |
| `min-level`        | Number:Dimensionless | RW     | State of charge at which discharging stops, 0 to 50 %                                               |
| `max-level`        | Number:Dimensionless | RW     | State of charge at which charging stops, 70 to 100 %                                                |
| `smart-mode`       | Switch               | RW     | If on, changed settings are not written to the flash memory and are lost on a restart of the device |

The API documentation of Zendure lists the property behind `max-charge-power` as read-only.
The SolarFlow 2400 AC accepts changes of it, other models may ignore them.

### Group `device`

| Channel       | Type               | Description                                   |
|---------------|--------------------|-----------------------------------------------|
| `temperature` | Number:Temperature | Temperature inside the device                 |
| `rssi`        | Number:Power       | Wi-Fi signal strength                         |
| `error`       | Switch             | Whether the device reports an error           |
| `fault-level` | Number             | Severity of a fault as reported by the device |

### Groups `pack1`, `pack2`, ...

These groups are added automatically, one for each battery pack the device reports.
They appear once the device has been online for the first time.

| Channel            | Type                     | Description                                                                          |
|--------------------|--------------------------|--------------------------------------------------------------------------------------|
| `level`            | Number:Dimensionless     | State of charge                                                                      |
| `state`            | String                   | Whether the battery is charging or discharging: `STANDBY`, `CHARGING`, `DISCHARGING` |
| `power`            | Number:Power             | Power of the battery pack                                                            |
| `voltage`          | Number:ElectricPotential | Battery voltage                                                                      |
| `current`          | Number:ElectricCurrent   | Battery current                                                                      |
| `max-temperature`  | Number:Temperature       | Highest temperature in the battery pack                                              |
| `min-cell-voltage` | Number:ElectricPotential | Lowest voltage of a cell                                                             |
| `max-cell-voltage` | Number:ElectricPotential | Highest voltage of a cell                                                            |
| `heating`          | Switch                   | Whether the battery is being heated                                                  |

## Controlling the Power

Remove the device from the HEMS in the Zendure app before controlling it with openHAB.
Otherwise both may change the settings of the device, and values such as `min-level` can be overwritten.

Use the channel `settings#power-setpoint` to charge or discharge the battery:

- `300 W` supplies 300 W to the home.
- `-1000 W` charges the battery with 1000 W from the grid.
- `0 W` stops both.

The setpoint is limited to `max-charge-power` and `max-output-power`.
The channels `ac-mode`, `input-limit` and `output-limit` show the resulting settings of the device.

Changing the direction switches a relay in the device.
Rules should therefore avoid frequent changes between charging and discharging.

A changed value is shown as soon as the device confirms it, which usually takes one to two seconds.
Commands are ignored while the device is offline.

The device keeps the last setpoint if openHAB is no longer running.
Rules should therefore set the correct setpoint when openHAB starts.

### Smart Mode

The flash memory of the device wears out if settings are written to it frequently.
Each command to `power-setpoint` therefore turns on `smart-mode`, which keeps changed settings out of the flash memory.

As long as `smart-mode` is on, changes of all other settings are lost on a restart of the device as well.
To change a setting such as `min-level` permanently, turn off `smart-mode` first.

## Unreachable Devices

Single failed refreshes are ignored, so a short disturbance of the Wi-Fi does not interrupt the operation.
After three failed refreshes in a row the Thing goes `OFFLINE` and all channels become `UNDEF`, so rules do not continue with outdated values.

## Full Example

### Thing Configuration

```java
Thing zendure:solarflow:battery1 "Battery 1" [ hostname="192.168.1.50" ]
```

### Item Configuration

```java
Number:Dimensionless Battery1_Level     "Level [%d %%]"         { channel="zendure:solarflow:battery1:battery#level", unit="%" }
String               Battery1_State     "State [%s]"            { channel="zendure:solarflow:battery1:battery#state" }
Number:Power         Battery1_Input     "Grid Input [%d W]"     { channel="zendure:solarflow:battery1:power#grid-input" }
Number:Power         Battery1_Output    "Home Output [%d W]"    { channel="zendure:solarflow:battery1:power#home-output" }
Number:Power         Battery1_Setpoint  "Setpoint [%d W]"       { channel="zendure:solarflow:battery1:settings#power-setpoint" }
Number:Dimensionless Battery1_Pack1     "Pack 1 Level [%d %%]"  { channel="zendure:solarflow:battery1:pack1#level", unit="%" }
```

### Rule Configuration

Charge the battery with 1000 W during the night:

```java
rule "Start charging"
when
    Time cron "0 0 2 * * ?"
then
    Battery1_Setpoint.sendCommand(-1000) // negative = charge, positive = discharge
end

rule "Stop charging"
when
    Time cron "0 0 5 * * ?"
then
    Battery1_Setpoint.sendCommand(0)
end
```

The device needs some time to follow a new setpoint, about 15 seconds on a SolarFlow 2400 AC.
Rules that calculate the setpoint from a grid meter should wait until `grid-input` or `home-output` has reached it.

### Sitemap Configuration

```perl
sitemap battery label="Battery" {
    Frame label="Battery 1" {
        Text item=Battery1_Level
        Text item=Battery1_State
        Text item=Battery1_Input
        Text item=Battery1_Output
        Setpoint item=Battery1_Setpoint minValue=-2000 maxValue=800 step=100
    }
}
```
