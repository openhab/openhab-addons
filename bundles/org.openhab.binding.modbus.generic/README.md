# Modbus Generic Binding

This extension adds a generic Modbus device to the [Modbus Binding](https://www.openhab.org/addons/bindings/modbus/).
One Thing describes a complete device: every register is a channel with its address and data type.
The binding merges neighbouring registers into as few read requests as possible and polls only channels that are linked to an item.

Highlights:

- one Thing per device instead of pollers plus one data Thing per register
- parameter names follow the Home Assistant Modbus integration, so existing register lists are easy to transfer
- automatic or manual grouping of registers into read blocks, with an individual poll interval per channel
- scaling, offset, NaN values, units of measurement and bit fields per channel
- write modes `never`, `always`, `on-change` (skips writes of values the register already holds) and `only`, with limits and step
- `OFFLINE` detection when no read request is answered

The `poller` and `data` Things of the Modbus Binding remain the better choice for single registers that need transformations or a custom read/write layout.
This binding is meant for devices with many registers, where one `poller` and one `data` Thing per value would be hard to maintain.

## Supported Things

| Thing type | Description                                                           |
|------------|-----------------------------------------------------------------------|
| `generic`  | A Modbus device whose registers are defined as channels on the Thing. |

The Thing needs a `tcp` or `serial` bridge of the Modbus Binding, which holds the connection settings (host, port, baud rate, parity, ...).

### Two devices on one TCP gateway

For example, two fans expose speed at holding register 100 on different unit IDs.
The first Thing inherits unit ID 1 from the existing TCP bridge.
The second overrides it with `slave: 7`.
Each Thing reads and writes its own fan even though the addresses match.

```yaml
version: 1
things:
  modbus:generic:plant:first:
    bridge: modbus:tcp:plant
    channels:
      speed:
        itemType: Number
        config: { address: 100, write: always, min: 0, max: 100 }
  modbus:generic:plant:second:
    bridge: modbus:tcp:plant
    config: { slave: 7 }
    channels:
      speed:
        itemType: Number
        config: { address: 100, write: always, min: 0, max: 100 }
items:
  FirstFanSpeed:
    type: Number
    channel: modbus:generic:plant:first:speed
  SecondFanSpeed:
    type: Number
    channel: modbus:generic:plant:second:speed
```

Check the unit IDs and permitted speed range for your devices before enabling writes.
Sending `60` to `SecondFanSpeed` writes 60 to register 100 on unit 7.

## Discovery

There is no discovery: a Modbus device does not tell which registers it has.
Create the Thing in a file or in the UI.

## Thing Configuration

| Parameter                 | Type    | Default | Description                                                                                                                       |
|---------------------------|---------|---------|-----------------------------------------------------------------------------------------------------------------------------------|
| `slave`                   | integer |         | Unit ID. If empty, the ID of the bridge is used. Devices on one bus or gateway share one bridge, each Thing with its own `slave`. |
| `scanInterval`            | decimal | 30      | Default poll interval in seconds, for example `0.5`. `0`: read once at the start and on a `REFRESH` command.                      |
| `addressing`              | integer | 0       | `0`: protocol address (as in Home Assistant), `1`: register number from a data sheet.                                             |
| `swap`                    | text    | none    | Default byte/word order: `none`, `byte`, `word`, `word_byte`.                                                                     |
| `blocks`                  | text    | auto    | `auto` groups neighbours. Both `manual` and `off` group only explicitly named blocks.                                             |
| `maxBlockRegisters`       | integer | 120     | Maximum size of automatic groups in registers. A single value is always read in full.                                             |
| `maxGap`                  | integer | 0       | Maximum number of unused registers that automatic grouping may read between channels.                                             |
| `maxTries`                | integer | 3       | Tries per request.                                                                                                                |
| `writeMaxTries`           | integer |         | Tries per write. If empty, `maxTries` is used.                                                                                    |
| `writeMultiple`           | boolean | false   | Write single coils and registers with function 15 and 16 instead of 5 and 6.                                                      |
| `updateUnchangedInterval` | decimal | 600     | Seconds after which an unchanged value is posted again. `0`: after every poll.                                                    |

The Thing and individual channels accept `scanInterval` in seconds with millisecond steps.
For example, set the Thing to `5` and a fast power channel to `0.125` to poll that channel every 125 ms.
The minimum positive interval is 10 ms.
The device response time and other traffic on the bus can slow down polling.

## Channels

The user adds one channel for each value of the device.
The channel type defines the item type:

| Channel type    | Item type     | Description                                                             |
|-----------------|---------------|-------------------------------------------------------------------------|
| `number`        | Number        | Numeric value; `Number:<dimension>` if a unit is configured.            |
| `switch`        | Switch        | Non-zero value or set bit is `ON`.                                      |
| `contact`       | Contact       | Non-zero value or set bit is `OPEN`.                                    |
| `dimmer`        | Dimmer        | Value from 0 to 100 after scaling; `ON` is written as 100, `OFF` as 0.  |
| `rollershutter` | Rollershutter | Value from 0 to 100 after scaling; `UP` is written as 0, `DOWN` as 100. |
| `string`        | String        | Text from `count` registers (ASCII).                                    |

In a file, a channel can also be declared with one of these item types instead of the channel type, see the [YAML example](#yaml-file).

All channel types share these parameters:

| Parameter      | Type    | Default | Description                                                                                                                                                                                                      |
|----------------|---------|---------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `inputType`    | text    | holding | Register table: `holding`, `input`, `coil`, `discrete_input`.                                                                                                                                                    |
| `address`      | integer |         | Register address (required), interpreted according to `addressing`.                                                                                                                                              |
| `dataType`     | text    | int16   | `int8`, `uint8`, `int16`, `uint16`, `int32`, `uint32`, `int64`, `uint64`, `float16`, `float32`, `float64`, `string`.                                                                                             |
| `swap`         | text    |         | Overrides the Thing's `swap`.                                                                                                                                                                                    |
| `scale`        | decimal | 1       | Factor applied to the raw value.                                                                                                                                                                                 |
| `offset`       | decimal | 0       | Added after scaling.                                                                                                                                                                                             |
| `precision`    | integer |         | Number of decimals.                                                                                                                                                                                              |
| `nanValue`     | text    |         | Raw values that mean "no value", separated by commas, e.g. `0x8000` or `0x8000,0x9000`; the channel becomes `UNDEF`. With `bit`, the value of these bits, or of the whole register if it does not fit into them. |
| `unit`         | text    |         | Unit of the value, e.g. `W`, `kWh`, `°C`, `%`.                                                                                                                                                                   |
| `count`        | integer |         | Number of registers for `string`, at most 125.                                                                                                                                                                   |
| `bit`          | integer |         | Lowest bit that the channel uses, `0` is the least significant bit. If empty, the channel uses the whole value.                                                                                                  |
| `bitLength`    | integer | 1       | Number of bits starting at `bit`, an unsigned number.                                                                                                                                                            |
| `scanInterval` | decimal |         | Poll interval in seconds; overrides the Thing's value. `0`: read once at the start and on a `REFRESH` command.                                                                                                   |
| `write`        | text    | never   | `never`, `always`, `on-change`, `only` (see [Writing](#writing)).                                                                                                                                                |
| `min`          | decimal |         | Lowest value a command may write, after `scale` and `offset` and in `unit`. If empty, no limit.                                                                                                                  |
| `max`          | decimal |         | Highest value a command may write, like `min`.                                                                                                                                                                   |
| `step`         | decimal |         | Commands are rounded to a multiple of `step`, counted from `min` or 0, in the same units. If empty, no rounding.                                                                                                 |
| `block`        | text    |         | Name of a read block. Channels with the same name are read together, `none` reads the channel alone. Channels with another `scanInterval` get a request of their own under the same name.                        |

### Keeping Reads Away from a Command Register

Suppose a fan controller reports speed at holding register 10 and load at 12.
It accepts a speed command at 11 but rejects any read that includes 11.
A channel with `write: only` has no state poll of its own.
A read of 10 through 12 would still include 11.

With automatic grouping, leave `maxGap` at 0 to avoid unused registers.
If other readings on this device need a larger gap, give the two sides separate block names.
This example assumes an existing TCP bridge named `plant`.

```yaml
version: 1
things:
  modbus:generic:plant:fan:
    bridge: modbus:tcp:plant
    config: { scanInterval: 5, maxGap: 1 }
    channels:
      speed:
        itemType: Number
        config: { address: 10, block: motor }
      demand:
        itemType: Number
        config: { address: 11, write: only, min: 0, max: 100 }
      load:
        itemType: Number
        config: { address: 12, block: drive }
items:
  FanSpeed:
    type: Number
    channel: modbus:generic:plant:fan:speed
  FanDemand:
    type: Number
    channel: modbus:generic:plant:fan:demand
  FanLoad:
    type: Number
    channel: modbus:generic:plant:fan:load
```

The two FC03 requests read one register each at 10 and 12.
Sending 60 to `FanDemand` writes the complete word 60 to 11 with FC06.
A partial write would require reading 11 first.

Each named block spans the channels selected for polling in the same table with the same poll interval, up to the protocol limit.
Named blocks ignore `maxGap` and `maxBlockRegisters`, even with `blocks: off`.
Keep every other group on one side of the gap too.
Check the Thing's `blocks` property after changing links.

### Parts of a Register

Devices often pack several values into one register, for example status flags, or a year and a month.
`bit` and `bitLength` select one of them, on every channel type and with any integer `dataType`:

| Content                         | `bit` | `bitLength` |
|---------------------------------|-------|-------------|
| a flag in bit 3                 | 3     |             |
| an operating mode in bits 12-15 | 12    | 4           |
| the high byte                   | 8     | 8           |
| the low byte                    | 0     | 8           |

### Writing

A channel is writable if `write` is not `never` and `inputType` is `holding` or `coil`.
With `on-change`, the binding reads the channel just before writing and does not write a value that the device already holds.
With `only`, the channel takes commands but never gets a state from the device.
If a command cannot be written, the item gets the last known value of the device again.
`min` and `max` protect the device from wrong values, for example a set point of 80 °C instead of 8.0 °C: a command outside them is not written and logged as a warning.
They are compared after unit conversion, so `22 °C` and `71.6 °F` are both checked against a limit in `°C`; values read from the device are not limited.
`step` rounds a command to a value that the device accepts, for example `step: 0.5` turns `21.3 °C` into `21.5 °C`; rounding happens before the limits are checked.
`min`, `max` and `step` also set the range and step of sliders in the UI.

For a power limit stored in tenths of a watt with a 10 W offset, use `unit: W`, `scale: 0.1` and `offset: 10`.
A linked `Number:Power` Item can send `1.2 kW`.
The binding converts it to 1200 W before reversing the scaling, so the device receives `(1200 - 10) / 0.1 = 11900`.

```yaml
power-limit:
  itemType: Number
  itemDimension: Power
  config: { address: 100, dataType: uint16, unit: W, scale: 0.1, offset: 10, write: always, min: 10, max: 2000 }
```

Modbus can only write complete registers.
When writing part of a register, the binding reads the destination just before writing and keeps all other bits.
This requires a readable destination even with `write: only`.
If that read fails, nothing is written.
Writes of a Thing are sent one after the other, so channels that share a register can be commanded at the same time.
A change that the device or another Modbus client makes between that read and the write is lost.
When a Thing is reinitialized, pending commands are discarded and late responses cannot update the new channels.
A command already sent to the device can still take effect.
Relinking an Item keeps in-flight commands for unchanged channels.

### Transformations

Scaling and units are parameters of the channel.
For anything else, use a [transformation profile](https://www.openhab.org/docs/configuration/transformations.html) on the link between the channel and the item.

### When the Thing Goes OFFLINE

A read block fails after 3 failed reads in a row, or at once if the device answers "illegal data address".
The channels of a failing block become `UNDEF`.
If some blocks fail, the Thing stays `ONLINE` with a description of how many.
If all blocks fail, the Thing goes `OFFLINE` and all polled channels become `UNDEF`.
The first answer brings the Thing back `ONLINE`, and blocks that were not read in between are read at once.

Blocks that never answered do not count once another block has answered, because some devices stay silent for registers they do not have.
The first answer brings the Thing back `ONLINE`, and blocks that were not read in between are read at once.

All Things on one bridge share the bus, and requests run one after another.
When the whole bus is down, every request waits for the timeout `maxTries` times, so the Things slow each other down and take longer to go `OFFLINE`.
Blocks of registers a device does not answer have the same effect while the bus works.
With `maxTries=1` the Things notice a dead bus about twice as fast; use it when the bus is reliable.
Set `writeMaxTries=3` as well, otherwise commands are sent only once too.

## Full Example

### Thing File

```java
Bridge modbus:tcp:battery "Battery" [ host="192.168.1.50", port=502, id=1 ] {
    Thing generic device "Battery Registers" [ scanInterval=30, maxGap=4 ] {
        Channels:
            Type number : soc "SOC" [ address=32104, dataType="uint16", unit="%" ]
            Type number : power "Battery Power" [ address=32202, dataType="int32", unit="W", scanInterval=10 ]
            Type number : internal-temperature "Temperature" [ address=35000, dataType="int16", scale=0.1, unit="°C" ]
            Type switch : schedule-enable "Schedule Enable" [ address=43104, dataType="uint16", write="on-change" ]
            Type string : device-name "Device Name" [ address=31000, dataType="string", count=10 ]
    }
}
```

### YAML File

The same device, with the standard `itemType` and `itemDimension` of openHAB instead of a channel type.
`itemDimension` must fit `unit`.
For a battery charge of 50%, use `Number` with `itemDimension: Dimensionless` and `unit: "%"`.
A lamp brightness of 50% uses `itemType: Dimmer` and a shade position uses `itemType: Rollershutter`.
Both controls take values from 0 to 100 without a configured unit.

```yaml
version: 1
things:
  modbus:tcp:battery:
    isBridge: true
    label: Battery
    config:
      host: 192.168.1.50
      port: 502
      id: 1
  modbus:generic:battery:device:
    bridge: modbus:tcp:battery
    label: Battery Registers
    config:
      scanInterval: 30
      maxGap: 4
    channels:
      soc:
        itemType: Number
        itemDimension: Dimensionless
        config: { address: 32104, dataType: uint16, unit: "%" }
      power:
        itemType: Number
        itemDimension: Power
        config: { address: 32202, dataType: int32, unit: W, scanInterval: 10 }
      schedule-enable:
        itemType: Switch
        config: { address: 43104, dataType: uint16, write: on-change }
```

### Item File

```java
Number:Dimensionless Battery_SOC   "SOC [%d %%]"   { channel="modbus:generic:battery:device:soc" }
Number:Power         Battery_Power "Power [%d W]"  { channel="modbus:generic:battery:device:power" }
Switch               Battery_Sched "Schedule"      { channel="modbus:generic:battery:device:schedule-enable" }
```
