# MercedesMe Binding

This binding provides access to your Mercedes Benz vehicle like _Mercedes Me_ Smartphone App.

## Supported Things

| Type            | ID            | Description                                     |
|-----------------|---------------|-------------------------------------------------|
| Bridge          | `account`     | Connect your Mercedes Me account                |
| Thing           | `combustion`  | Conventional fuel vehicle                       |
| Thing           | `hybrid`      | Fuel vehicle with supporting electric engine    |
| Thing           | `bev`         | Battery electric vehicle                        |

## Discovery

The Mercedes Me binding is based on the API of the Smartphone App.
You have an account which is associated to one or more vehicles.
Setup the Mercedes Me Account Bridge with your email address and password.
After successful authorization your associated vehicles are found automatically.
There's no manual discovery!

## Bridge Configuration

Bridge needs configuration in order to connect properly to your Mercedes Me account.

| Name              | Type    | Description                                 | Default                   | Required |
|-------------------|---------|---------------------------------------------|---------------------------|----------|
| email             | text    | Email address for MercedesMe account        | N/A                       | yes      |
| password          | text    | Password for MercedesMe account             | N/A                       | yes      |
| pin               | text    | Mercedes Me Smartphone App PIN              | N/A                       | no       |
| region            | text    | Your region                                 | EU                        | yes      |
| refreshInterval   | integer | API refresh interval                        | 15                        | yes      |

Set `region` to your location

- `EU` : Europe and Rest of World
- `NA` : North America
- `AP` : Asia Pacific
- `CN` : China

Set `pin` to your Mercedes Me App PIN.
Parameter is _not required_.
Note `pin` is needed for some commands which are affecting **vehicle safety**.
Commands like _unlock doors_ will result into an _unsafe state_: your vehicle is unlocked and is accessible to everybody.

Commands protected by PIN

- Remote Starting Vehicle
- Unlock Doors
- Open / Ventilate Windows
- Open / Lift Sunroof

Every `refreshInterval` all values get updated.

If the vehicle is driving or charging during the refresh from `refreshInterval` the bridge provides live updates.
That means that a subset of values get updated much quicker outside the `refreshInterval` from then on.
These live updates are only available as long as the vehicle is driving or charging.

A small `refreshInterval` is very likely to result in a temporarily ban - the default is a reasonable choice.

## Thing Configuration

| Name            | Type    | Description                                         | Default | Required | Advanced |
|-----------------|---------|-----------------------------------------------------|---------|----------|----------|
| vin             | text    | Vehicle Identification Number                       | N/A     | yes      | no       |

For all vehicles you're free to give the fuel / battery capacity.
Giving these values in configuration open fuel / charge capacities are reported in the [range](#range) channels.

| Name            | Type    | Description                                         | Default | Required | Advanced | combustion | bev | hybrid |
|-----------------|---------|-----------------------------------------------------|---------|----------|----------|------------|-----|--------|
| batteryCapacity | decimal | Battery Capacity                                    | N/A     | no       | no       |            | X   | X      |
| fuelCapacity    | decimal | Fuel Capacity                                       | N/A     | no       | no       | X          |     | X      |

## Channels

Channels are separated in groups:

| Channel Group ID                 | Description                                       |
|----------------------------------|---------------------------------------------------|
| [vehicle](#vehicle)              | Vehicle Information                               |
| [doors](#doors)                  | Details of all Doors                              |
| [lock](#lock)                    | Doors Lock Status                                 |
| [windows](#windows)              | Window Details                                    |
| [hvac](#hvac)                    | Climatization                                     |
| [service](#service)              | Service & Warnings                                |
| [range](#range)                  | Ranges, Charge and Fuel                           |
| [charge](#charge)                | Charging Data and Programs                        |
| [trip](#trip)                    | Trip Data                                         |
| [position](#position)            | Positioning Data                                  |
| [tires](#tires)                  | Tire Information                                  |

### Vehicle

Group name: `vehicle`

| Channel               | Type                |  Description                  | Read | Write | Advanced |
|-----------------------|---------------------|-------------------------------|------|-------|----------|
| lock                  | Number              |  Lock Status and Control      | X    | X     |          |
| windows               | Number              |  Window Status and Control    | X    | X     |          |
| door-status           | Number              |  Door Status                  | X    |       |          |
| ignition              | Number              |  Ignition                     | X    | X     |          |
| park-brake            | Switch              |  Park Brake Active            | X    |       |          |
| feature-capabilities  | String              |  Feature Capabilities         | X    |       |    X     |
| command-capabilities  | String              |  Command Capabilities         | X    |       |    X     |
| proto-update          | String              |  Last Vehicle Data Update     | X    |       |    X     |

Advanced channels are used to identify problems.
If you encounter problems with this binding follow the instructions from [Troubleshooting](#troubleshooting) section.

#### Lock Status Mapping

State

- 2 : Locked
- 0 : Unlocked

Command

- 2 : Lock
- 0 : Unlock

Triggers `DOORSLOCK` and `DOORSUNLOCK` from [Command Name Mapping](#command-name-mapping)

#### Window Mappings

State

- 0 : Intermediate
- 1 : Closed
- 2 : Open

Command

- 0 : Ventilate
- 1 : Close
- 2 : Open

Triggers `WINDOWVENTILATE`, `WINDOWCLOSE` and `WINDOWOPEN` from [Command Name Mapping](#command-name-mapping)

#### Door Status Mapping

- 0 : Open
- 1 : Closed

#### Ignition Mapping

State

- 0 : Off
- 2 : Ready
- 4 : On

Command

- 0 : Off
- 4 : On

Triggers `ENGINESTART` and `ENGINESTOP` from [Command Name Mapping](#command-name-mapping)

### Doors

Group name: `doors`

State representing if door, roof, hoods or flaps are open.
States and controls are depending on your vehicle capabilities.

| Channel             | Type                 |  Description                 | Read | Write |
|---------------------|----------------------|------------------------------|------|-------|
| front-left          | Contact              |  Front Left Door             | X    |       |
| front-right         | Contact              |  Front Right Door            | X    |       |
| rear-left           | Contact              |  Rear Left Door              | X    |       |
| rear-right          | Contact              |  Rear Right Door             | X    |       |
| deck-lid            | Contact              |  Deck lid                    | X    |       |
| engine-hood         | Contact              |  Engine Hood                 | X    |       |
| rooftop             | Number               |  Roof top                    | X    |       |
| sunroof-front-blind | Number               |  Sunroof Front Blind         | X    |       |
| sunroof-rear-blind  | Number               |  Sunroof Rear Blind          | X    |       |
| sunroof             | Number               |  Sun roof                    | X    | X     |

#### Rooftop Mapping

- 0 : Unlocked
- 1 : Open and locked
- 2 : Closed and locked

#### Sunroof Front Blind Mapping

- not available yet

#### Sunroof Rear Blind Mapping

- not available yet

#### Sunroof Mapping

State

- 0 : Closed
- 1 : Open
- 2 : Lifted
- 3 : Running
- 4 : Closing
- 5 : Opening
- 6 : Closing

Command

- 0 : Close
- 1 : Open
- 2 : Lift

Triggers `ROOFCLOSE`, `ROOFOPEN` and `ROOFLIFT` from [Command Name Mapping](#command-name-mapping)

### Lock

Group name: `lock`

State representing if doors, hoods or flaps are locked.
States and controls are depending on your vehicle capabilities and type.

| Channel             | Type                 |  Description                     | Read | Write |
|---------------------|----------------------|----------------------------------|------|-------|
| front-left          | Switch               |  Front Left Door Lock            | X    |       |
| front-right         | Switch               |  Front Right Door Lock           | X    |       |
| rear-left           | Switch               |  Rear Left Door Lock             | X    |       |
| rear-right          | Switch               |  Rear Right Door Lock            | X    |       |
| deck-lid            | Switch               |  Deck lid                        | X    |       |
| gas-flap            | Switch               |  Gas Flap (combustion & hybrid)  | X    |       |

### Windows

Group name: `windows`

State representing current window position.

| Channel             | Type                 |  Description                 | Read | Write |
|---------------------|----------------------|------------------------------|------|-------|
| front-left          | Number               |  Front Left Window           | X    |       |
| front-right         | Number               |  Front Right Window          | X    |       |
| rear-left           | Number               |  Rear Left Window            | X    |       |
| rear-right          | Number               |  Rear Right Window           | X    |       |
| rear-right-blind    | Number               |  Rear Right Blind            | X    |       |
| rear-left-blind     | Number               |  Rear Left Blind             | X    |       |
| rear-blind          | Number               |  Rear Blind                  | X    |       |

#### Window Channel Mapping

- 0 : Intermediate
- 1 : Open
- 2 : Closed
- 3 : Airing
- 4 : Intermediate
- 5 : Running

#### Rear Right Blind Channel Mapping

- not available yet

#### Rear Left Blind Channel Mapping

- not available yet

#### Rear Blind Channel Mapping

- not available yet

#### Flip Window Channel Mapping

- not available yet

### HVAC

Group name: `havc`

Configuration of vehicle climatization.
States and controls are depending on your vehicle capabilities.

| Channel             | Type                 |  Description                     | Read | Write |
|---------------------|----------------------|----------------------------------|------|-------|
| front-left          | Switch               |  AC Seat Front Left              | X    |       |
| front-right         | Switch               |  AC Seat Front Right             | X    |       |
| rear-left           | Switch               |  AC Seat Rear Left               | X    |       |
| rear-right          | Switch               |  AC Seat Rear Right              | X    |       |
| zone                | Number               |  AC Zone                         | X    | X     |
| temperature         | Number:Temperature   |  AC Desired Temperature          | X    | X     |
| temp-front-left     | Number:Temperature   |  AC Setpoint Front Left          | X    |       |
| temp-front-right    | Number:Temperature   |  AC Setpoint Front Right         | X    |       |
| temp-rear-left      | Number:Temperature   |  AC Setpoint Rear Left           | X    |       |
| temp-rear-right     | Number:Temperature   |  AC Setpoint Rear Right          | X    |       |
| temp-vehicle        | Number:Temperature   |  AC Setpoint Vehicle             | X    | X     |
| active              | Switch               |  AC Precondition Control         | X    | X     |
| ac-status           | Number               |  AC Precondition Status          | X    |       |
| aux-heat            | Switch               |  Auxiliary Heating               | X    | X     |
| aux-status          | Number               |  Auxiliary Status                | X    |       |

#### Zone Mapping

Command Options

- 1 : frontLeft
- 2 : frontRight
- 3 : frontCenter
- 4 : rearLeft
- 5 : rearRight
- 6 : rearCenter
- 7 : rear2Left
- 8 : rear2Right
- 9 : rear2Center

Automatically calculated based on your vehicle capabilities.
Only options are shown which are supported by your vehicle.

A command on `zone` only selects the zone to which the next `temperature` command applies.
It sends nothing to the vehicle.

#### Temperature Setting

Pre-configure selected zone with desired temperature.
The selected zone is the one chosen with `zone`.
Minimum and maximum temperature depends on your local settings either Degree Celsius or Fahrenheit.

Celsius

- Minimum : 16 °C
- Maximum : 28 °C
- Step width : 0.5 °C

Fahrenheit

- Minimum : 60 °F
- Maximum : 84 °F
- Step width : 1 °F

The binding rounds the temperature to 0.5 °C before it is sent, ties are rounded up (22.25 °C is sent as 22.5 °C).
A temperature in Fahrenheit is converted to Celsius first.
To set the temperature of several zones in one request use the rule action [`setTemperatures`](#settemperatures).

Triggers `TEMPERATURECONFIGURE` from [Command Name Mapping](#command-name-mapping)

#### Zone Temperature Channels

The channels `temp-front-left`, `temp-front-right`, `temp-rear-left` and `temp-rear-right` show the setpoint temperature of each zone, independent of the zone selected with `zone`.
They are read-only.
`temp-rear-left` and `temp-rear-right` are advanced channels.
A zone which is not reported by your vehicle stays `UNDEF`.

A command on the channel `temp-vehicle` sends one request that contains every zone your vehicle has reported, each set to the commanded temperature:

- The value is rounded to 0.5 °C like for `temperature`.
- `zone` is not changed.
- If no zone is known, nothing is sent.
- The state shows the common setpoint of all reported zones, or `UNDEF` if the zones have different setpoints or no zone is known.

To set different temperatures per zone in one request use the rule action [`setTemperatures`](#settemperatures).

Triggers `TEMPERATURECONFIGURE` from [Command Name Mapping](#command-name-mapping)

#### Seat Selection

The channels `front-left`, `front-right`, `rear-left` and `rear-right` show the seat selection which the vehicle reports.
They are read-only, a command on one of them is ignored.
To change the selection use the rule action [`setSeats`](#setseats).

#### AC Precondition Control

`ON` starts immediate preconditioning without a departure time, `OFF` stops it.
Starting sends no seat and no temperature settings.
Set seats with [`setSeats`](#setseats) and temperatures with [`setTemperatures`](#settemperatures), `temperature` or `temp-vehicle` beforehand.

Triggers `PRECONDSTART` and `PRECONDSTOP` from [Command Name Mapping](#command-name-mapping)

#### AC Precondition Status Mapping

- 0 : No Request
- 1 : Battery or Fuel Low
- 2 : Available after Restart Engine
- 3 : Not Possible, Charging not Finished
- 4 : General Error</option>

#### Auxiliary Heating Switch

Triggers `AUXHEATSTART` and `AUXHEATSTOP` from [Command Name Mapping](#command-name-mapping)

#### Auxiliary Status Mapping

- 0 : None
- 1 : No Budget
- 2 : Budget Empty
- 4 : System Error
- 8 : Running Error
- 16 : Fuel on Reserve
- 32 : Reserve Reached
- 64 : Low Voltage
- 128 : Low Voltage Operation
- 256 : Communication Error

### Service

Group name: `service`

All channels read-only.
Service and warning information for vehicle.
States and controls are depending on your vehicle capabilities.

| Channel             | Type                 |  Description                    | bev | hybrid | combustion |
|---------------------|----------------------|---------------------------------|-----|--------|------------|
| starter-battery     | Number               |  Starter Battery Status         | X   | X      | X          |
| brake-fluid         | Switch               |  Brake Fluid Warning            | X   | X      | X          |
| brake-lining-wear   | Switch               |  Brake Lining Gear Warning      | X   | X      | X          |
| wash-water          | Switch               |  Wash Water Low Warning         | X   | X      | X          |
| coolant-fluid       | Switch               |  Coolant Fluid Low Warning      |     | X      | X          |
| engine              | Switch               |  Engine Warning                 |     | X      | X          |
| tires-rdk           | Number               |  Tire Pressure Warnings         | X   | X      | X          |
| service-days        | Number               |  Next Service in _x_ days       | X   | X      | X          |
| service-distance    | Number:Length        |  Next Service in _x_ km         | X   | X      | X          |

**Note:** Vehicles report the service interval either in days or in kilometres, never both. The attribute
the vehicle does not use is flagged as not available, so only one of the two channels carries a value while
the other stays `UNDEF`. Check which channel is populated for your vehicle and use that one - or evaluate
both in a rule.

#### Starter Battery Mapping

Traffic light status of the starter battery

- 0 : Green
- 1 : Yellow
- 2 : Red
- 3 : Service Disabled
- 4 : Vehicle Not Available

#### Tire Pressure Warnings Mapping

- 0 : No warning
- 1 : Soft warning
- 2 : Low warning
- 3 : Deflation
- 4 : Unknown warning

### Range

Group name: `range`

All channels read-only.

| Channel               | Type                 |  Description                    | bev | hybrid | combustion |
|-----------------------|----------------------|---------------------------------|-----|--------|------------|
| mileage               | Number:Length        |  Total Mileage                  | X   | X      | X          |
| home-distance         | Number:Length        |  Distance to Home               | X   | X      | X          |
| soc                   | Number:Dimensionless |  Battery State of Charge        | X   | X      |            |
| charged               | Number:Energy        |  Charged Battery Energy         | X   | X      |            |
| uncharged             | Number:Energy        |  Uncharged Battery Energy       | X   | X      |            |
| energy-to-max-soc     | Number:Energy        |  Energy to Maximum SoC          | X   | X      |            |
| range-electric        | Number:Length        |  Electric Range                 | X   | X      |            |
| radius-electric       | Number:Length        |  Electric Radius for Map        | X   | X      |            |
| fuel-level            | Number:Dimensionless |  Fuel Level in Percent          |     | X      | X          |
| fuel-remain           | Number:Volume        |  Remaining Fuel                 |     | X      | X          |
| fuel-open             | Number:Volume        |  Open Fuel Capacity             |     | X      | X          |
| range-fuel            | Number:Length        |  Fuel Range                     |     | X      | X          |
| radius-fuel           | Number:Length        |  Fuel Radius for Map            |     | X      | X          |
| range-hybrid          | Number:Length        |  Hybrid Range                   |     | X      |            |
| radius-hybrid         | Number:Length        |  Hybrid Radius for Map          |     | X      |            |
| adblue-level          | Number:Dimensionless |  AdBlue tank level in percent   |     |        | X          |

Channels with `radius` are just giving a _guess_ which radius can be reached in a map display.

### Charge

Group name: `charge`

Only relevant for battery electric and hybrid vehicles.
Current charge values and charge program configuration.
States and controls are depending on your vehicle capabilities.

| Channel             | Type                 |  Description                           | Read | Write |
|---------------------|----------------------|----------------------------------------|------|-------|
| charge-flap         | Number               |  Charge Flap Status                    | X    |       |
| coupler-ac          | Number               |  Coupler AC Status                     | X    |       |
| coupler-dc          | Number               |  Coupler DC Status                     | X    |       |
| coupler-lock        | Number               |  Coupler Lock Status                   | X    |       |
| active              | Switch               |  Charging Active                       | X    |       |
| status              | Number               |  Charge Status                         | X    |       |
| error               | Number               |  Charge Error                          | X    |       |
| power               | Number:Power         |  Current Charging Power                | X    |       |
| end-time            | DateTime             |  Estimated Charging End                | X    |       |
| program             | Number               |  Selected Charge Program               | X    | X     |
| max-soc             | Number:Dimensionless |  Maximum State of Charge               | X    | X     |
| auto-unlock         | Switch               |  Auto Unlock Coupler after charging    | X    | X     |

#### Charge Flap Mapping

- 0 : Open
- 1 : Closed
- 2 : Flap Pressed

#### Coupler AC Mapping

- 0 : Plugged
- 1 : Plugged Vehicle Side
- 2 : Unplugged
- 3 : Unknown
- 4 : Unknown Due to Defect

#### Coupler DC Mapping

- 0 : Plugged
- 1 : Plugged Vehicle Side
- 2 : Unplugged
- 3 : Unknown
- 4 : Unknown Due to Defect

#### Coupler Lock Mapping

- 0 : Locked
- 1 : Unlocked
- 2 : Not Clear

#### Charge Status Mapping

- 0 : Charging
- 1 : End of Charge
- 2 : Charge Break
- 3 : Charge Cable Unplugged
- 4 : Charging Failure
- 5 : Slow Charging
- 6 : Fast Charging
- 7 : Discharging
- 8 : Not charging
- 9 : Slow Charging after reaching trip target
- 10 : Charging after reaching trip target
- 11 : Fast Charging after reaching trip target
- 12 : Connected
- 13 : AC Charging
- 14 : DC Charging
- 15 : Battery calibration active
- 16 : Unknown

#### Charge Error Mapping

- 0 : None
- 1 : Cable
- 2 : Charging Disorder
- 3 : Charging Station
- 4 : Charging Type

#### Program Mapping

- 0 : DEFAULT_CHARGE_PROGRAM
- 2 : HOME_CHARGE_PROGRAM
- 3 : WORK_CHARGE_PROGRAM

Automatically calculated based on your vehicle capabilities.
Only options are shown which are supported by your vehicle.

Triggers `CHARGEPROGRAMCONFIGURE` from [Command Name Mapping](#command-name-mapping)

#### Max SoC Setting

SoC target for selected program can be configured if your vehicle capabilities are supporting it.
Configuration limit needs to respect 10% steps with a minimum of 50% and maximum of 100%.

Command Options

- 50 %
- 60 %
- 70 %
- 80 %
- 90 %
- 100 %

Triggers `CHARGEPROGRAMCONFIGURE` from [Command Name Mapping](#command-name-mapping)

#### Auto Unlock Setting

Charge Program can be configured to release coupler lock after target SoC is reached

Triggers `CHARGEPROGRAMCONFIGURE` from [Command Name Mapping](#command-name-mapping)

### Trip

Group name: `trip`

All channels `read-only`

| Channel          | Type                 |  Description                                                         |
|------------------|----------------------|----------------------------------------------------------------------|
| distance         | Number Length        |  Last Trip Distance                                                  |
| time             | String               |  Last Trip Duration in days, hours and minutes                       |
| avg-speed        | Number:Speed         |  Last Trip Average Speed in km/h                                     |
| cons-ev          | Number               |  Last Trip Average Electric Energy Consumption                       |
| cons-conv        | Number               |  Last Trip Average Fuel Consumption                                  |
| distance-reset   | Number Length        |  Since Reset Trip Distance                                           |
| time-reset       | String               |  Since Reset Duration in days, hours and minutes                     |
| avg-speed-reset  | Number:Speed         |  Since Reset Average Speed in km/h                                   |
| cons-ev-reset    | Number               |  Since Reset Average Electric Energy Consumption                     |
| cons-conv-reset  | Number:Volume        |  Since Reset Average Fuel Consumption                                |
| cons-ev-unit     | String               |  Unit of Average Electric Consumption                                |
| cons-conv-unit   | String               |  Unit of Average Fuel Consumption                                    |

#### Average Consumption

You can configure different average consumption units like kWh per 100 kilometer or km per kWh.
In your Mercedes Me App front page

- Burger Menu top left
- Last Entry `Settings`
- First Entry `Units`

<img src="./doc/ElectricConsumptionUnits.png" alt="Electric Consumption Units" width="300" height="300"/>

#### Trip Duration

Shown as String in format `d days, HH:mm`.
If duration is below 24 hours format is `HH:mm`.

### ECO Score

Group name: `eco`

All channels `read-only`

| Channel             | Type                   |  Description            |
|---------------------|------------------------|-------------------------|
| accel               | Number:Dimensionless   | Acceleration Score      |
| coasting            | Number:Dimensionless   | Coasting Score          |
| constant            | Number:Dimensionless   | Constant Score          |
| bonus               | Number:Length          | Bonus Range             |

The Mercedes ECO Score is aimed to improve your driving behavior.

- Acceleration Score: smooth acceleration e.g. use _eco driving setting_
- Coasting Score: ideally use only _recuperation_ instead of brake
- Constant Score: drive at constant speed e.g. use _cruise control_
- Bonus Range: assumed bonus range vs. a _very sportive driver_

### Position

Group name: `position`

| Channel             | Type                 |  Description                                    | Read | Write |
|---------------------|----------------------|-------------------------------------------------|------|-------|
| heading             | Number:Angle         |  Heading of Vehicle                             | X    |       |
| gps                 | Point                |  GPS Location Point of Vehicle                  | X    |       |
| status              | Number               |  Status Positioning                             | X    |       |
| signal              | Number               |  Request Light or Horn Signal to find Vehicle   |      |  X    |

#### Status Mapping

- 0 : Unknown
- 1 : Service Inactive
- 2 : Tracking Inactive
- 3 : Parked
- 4 : Ignition On
- 5 : Ok

#### Signal Settings

Command Options

- 0 : Position Lights
- 1 : Position Horn

Triggers `SIGPOSSTART` from [Command Name Mapping](#command-name-mapping)

### Tires

Group name: `tires`

All channels `read-only`

| Channel                  | Type                 |  Description                    |
|--------------------------|----------------------|---------------------------------|
| pressure-front-left      | Number:Pressure      |  Tire Pressure Front Left       |
| pressure-front-right     | Number:Pressure      |  Tire Pressure Front Right      |
| pressure-rear-left       | Number:Pressure      |  Tire Pressure Rear Left        |
| pressure-rear-right      | Number:Pressure      |  Tire Pressure Rear Right       |
| sensor-available         | Number               |  Tire Sensor Available          |
| marker-front-left        | Number               |  Tire Marker Front Left         |
| marker-front-right       | Number               |  Tire Marker Front Right        |
| marker-rear-left         | Number               |  Tire Marker Rear Left          |
| marker-rear-right        | Number               |  Tire Marker Rear Right         |
| last-update              | DateTime             |  Timestamp of last Measurement  |

#### Sensor Available Mapping

- 0 : All Sensors Located
- 1 : 1-3 Sensors are Missing
- 2 : All Sensors Missing
- 3 : System Error

#### Tire Marker Mapping

- 0 : No warning
- 1 : Soft warning
- 2 : Low warning
- 3 : Deflation
- 4 : Unknown warning

### Commands

Group name: `command`

All channels `read-only`

| Channel              | Type        |  Description                       |
|----------------------|-------------|------------------------------------|
| cmd-name             | Number      |  Command Name which is handled     |
| cmd-state            | Number      |  Current Command State             |
| cmd-last-update      | DateTime    |  Timestamp of last update          |
| cmd-result           | String      |  Result of the last command        |
| cmd-id               | String      |  Request ID of the last command    |
| cmd-error            | String      |  Error text of the last command    |

Show state of the send command sent by above channels which are able to write values.
**Don't flood the API with commands**.
The Mercedes API cannot withstand _Monkey Testing_.
Send lock/unlock or temperatures in a short period of time will result in failures.

#### Command Result

The channels `cmd-result`, `cmd-id` and `cmd-error` belong to the last command which the binding sent.
This is a command from a channel or from the rule actions [`setSeats`](#setseats) and [`setTemperatures`](#settemperatures).
When the binding sends a command, it publishes `cmd-error` as `UNDEF`, `cmd-result` as `pending` and `cmd-id` with the request ID of the command.
The request ID is posted as an Item update on the event bus.
The linked Item can still hold the previous request ID when the action returns.
Before the first command after a start the three channels have no state.

A newer command replaces the older one in these three channels.
The older command is still executed.
`cmd-name`, `cmd-state` and `cmd-last-update` still show every status, including those of commands sent by other apps.

| Result        | Meaning                                                                          |
|---------------|----------------------------------------------------------------------------------|
| pending       | The command is sent or waiting to be sent, the Mercedes API has not ended it yet |
| ok            | The Mercedes API reports the command as finished (state 5)                       |
| failed        | The Mercedes API reports the command as failed (state 6)                         |
| timeout       | No status within 30 seconds after the write, or no end within 600 seconds        |
| no-connection | The command could not be written, or was not written within 120 seconds          |

The times of `timeout` and `no-connection` are fixed.
The 600 seconds count from the moment the binding accepted the command, the 30 seconds count from the write.

`cmd-error` shows the text which the vehicle reports for a failed command.
It is not translated and can be technical or in a language other than yours.
VINs in the text are masked and the text is cut after 255 characters with `...` at the end.
It is `UNDEF` if there is no text, for example after `ok`, `timeout` and `no-connection`.

The result tells what the Mercedes API reports, not whether the vehicle applied the values.
`ok` does not prove that the vehicle applied them.
`timeout` and `no-connection` do not prove that the vehicle did nothing.
A command which waited 120 seconds for a connection is dropped and not sent later, also when a newer command replaced it.
A command which is still waiting when the Thing is disabled or initialized again is dropped as well.
A restart of the binding or a new initialization of the Thing loses a pending result, an item with persistence can keep an outdated `pending`.

#### Command Name Mapping

- 100 : DOORSLOCK
- 110 : DOORSUNLOCK
- 115 : TRUNKUNLOCK
- 116 : FUELFLAPUNLOCK
- 117 : CHARGEFLAPUNLOCK
- 118 : CHARGECOUPLERUNLOCK
- 300 : AUXHEATSTART
- 310 : AUXHEATSTOP
- 320 : AUXHEATCONFIGURE
- 350 : TEMPERATURECONFIGURE
- 400 : PRECONDSTART
- 410 : PRECONDSTOP
- 420 : PRECONDCONFIGURE
- 425 : PRECONDCONFIGURESEATS
- 550 : ENGINESTART
- 560 : ENGINESTOP
- 570 : ENGINEAVPSTART
- 770 : SIGPOSSTART
- 1100 : WINDOWOPEN
- 1110 : WINDOWCLOSE
- 1120 : WINDOWVENTILATE
- 1121 : WINDOWMOVE
- 1130 : ROOFOPEN
- 1140 : ROOFCLOSE
- 1150 : ROOFLIFT
- 1151 : ROOFMOVE
- 2000 : BATTERYMAXSOC
- 2010 : BATTERYCHARGEPROGRAM
- 2020 : CHARGEPROGRAMCONFIGURE

#### Command State Mapping

- 0 : UNKNOWN_COMMAND_STATE
- 1 : INITIATION
- 2 : ENQUEUED
- 3 : PROCESSING
- 4 : WAITING
- 5 : FINISHED
- 6 : FAILED

## Vehicle Actions

Actions for `vehicle` [thing](#vehicle) are provided.

### `sendPOI`

Send a Point of Interest (POI) to the vehicle message box.
This POI can be used as navigation destination.

| Parameter   | Type          | Description             | Mandatory |
|-------------|---------------|-------------------------|-----------|
| title       | String        | POI title               |     X     |
| latitude    | double        | latitude of POI         |     X     |
| longitude   | double        | longitude of POI        |     X     |
| city        | String        | POI city location       |           |
| street      | String        | POI street name         |           |
| postalCode  | String        | POI postal code         |           |

#### Example Eiffel Tower

Required information

```java
val mercedesmeActions = getActions("mercedesme","mercedesme:bev:4711:eqa")
mercedesmeActions.sendPOI("Eiffel Tower",48.85957476434348,2.2939068084684853)
```

Full information

```java
val mercedesmeActions = getActions("mercedesme","mercedesme:bev:4711:eqa")
mercedesmeActions.sendPOI("Eiffel Tower",48.85957476434348,2.2939068084684853,"Paris","Av. Gustave Eiffel", "75007")
```

### `forceUpdate`

Requests the complete vehicle data immediately, outside the configured `refreshInterval`.
With an open connection, the binding asks the Mercedes service for the complete data of the vehicle without closing the connection.
The complete update usually arrives within a second.
Without an open connection, the binding opens one as before, and the complete data of the whole account arrives when the connection is established.

The values are the current state known to the Mercedes service.
The action does not wake the car, and the data is not newer than what the service last received from the car.
The action does not wait for the update and returns no result.
The state of the request is only visible in the log at `DEBUG` level.
The refresh interval restarts afterwards, so the next regular update happens again `refreshInterval` minutes later.

**Be careful using this action in rules.** Frequent use can force the server to reject updates with a HTTP 429 response and can lock the access for several hours!

```java
val mercedesmeActions = getActions("mercedesme","mercedesme:bev:4711:eqa")
mercedesmeActions.forceUpdate()
```

### `setSeats`

Sets the seat selection of the vehicle in one request.
The binding sends exactly the values given and does not use the seat state which the vehicle reported last.
All four parameters have to be passed.
A value of `null` leaves the seat out of the request.
What the vehicle does with a seat that is left out is up to the vehicle: in one test with the front seats on, a request that set only the rear seats was followed by the front seats off.
`false` is sent as off.

The action returns `true` if the binding accepted the request for sending.
Use `cmd-result` to track the outcome.
It returns `false` and sends nothing if the seat command is not supported by your vehicle, if no account is available or if all four values are `null`.
The vehicle decides which seat selection it accepts.
The seat channels `front-left`, `front-right`, `rear-left` and `rear-right` of the [hvac](#hvac) group show the selection which the vehicle reports.

| Parameter   | Type          | Description                                  | Mandatory |
|-------------|---------------|----------------------------------------------|-----------|
| frontLeft   | Boolean       | seat front left, `null` to leave it out      |     X     |
| frontRight  | Boolean       | seat front right, `null` to leave it out     |     X     |
| rearLeft    | Boolean       | seat rear left, `null` to leave it out       |     X     |
| rearRight   | Boolean       | seat rear right, `null` to leave it out      |     X     |

#### Example Front Left Seat

Switch the front left seat on and leave the other seats out of the request

```java
val mercedesmeActions = getActions("mercedesme","mercedesme:bev:4711:eqa")
mercedesmeActions.setSeats(true, null, null, null)
```

Switch the front left seat on and the front right seat off

```java
val mercedesmeActions = getActions("mercedesme","mercedesme:bev:4711:eqa")
mercedesmeActions.setSeats(true, false, null, null)
```

### `setTemperatures`

Sets the temperature of one or more zones in one request.
The binding sends exactly the values given and does not use the setpoints which the vehicle reported last.
All four parameters have to be passed.
A value of `null` leaves the zone out of the request, so it stays unchanged.
Each value is either a number or a quantity with a unit:

- A number without a unit is read as degrees Celsius.
- A quantity with a unit is converted to degrees Celsius, for example `72 | °F`.
- The value is rounded to 0.5 °C before it is sent, ties are rounded up (22.25 gives 22.5).

To pass a unit use a script or a DSL rule, a number without a unit is always degrees Celsius.

A zone which the vehicle has not reported is skipped and logged at `DEBUG` level, the other given zones are still sent.
The zones are sent in the order front left, front right, rear left, rear right.
The action does not change `zone`, `temperature` or any other temperature channel of the [hvac](#hvac) group.
These channels change when the vehicle reports its new setpoints.

The action returns `true` if the binding accepted the request for sending.
Use `cmd-result` to track the outcome.
It returns `false` and sends nothing in these cases:

- the temperature command is not supported by your vehicle
- no account is available
- all four values are `null`
- none of the given zones is reported by the vehicle
- a given value cannot be converted to degrees Celsius, for example a value which is not a finite number or a quantity which is not a temperature

The channels `temperature` and `temp-vehicle` accept only a quantity and ignore a plain number.

A command which is sent while the vehicle service is still processing another command can fail, see [Commands](#commands).
This applies for example to `setSeats` followed directly by `setTemperatures`.

| Parameter   | Type              | Description                                          | Mandatory |
|-------------|-------------------|------------------------------------------------------|-----------|
| frontLeft   | Number / Quantity | temperature front left, `null` for unchanged         |     X     |
| frontRight  | Number / Quantity | temperature front right, `null` for unchanged        |     X     |
| rearLeft    | Number / Quantity | temperature rear left, `null` for unchanged          |     X     |
| rearRight   | Number / Quantity | temperature rear right, `null` for unchanged         |     X     |

#### Example Front Zones

Set the front left zone to 22.5 °C, the front right zone to 19 °C and leave the rear zones unchanged

```java
val mercedesmeActions = getActions("mercedesme","mercedesme:bev:4711:eqa")
mercedesmeActions.setTemperatures(22.5, 19, null, null)
```

Set the front left zone to 72 °F (rounded to 22 °C) and the rear right zone to 20 °C

```java
val mercedesmeActions = getActions("mercedesme","mercedesme:bev:4711:eqa")
mercedesmeActions.setTemperatures(72 | °F, null, null, 20)
```

## Discover your Vehicle

There's a big variety of vehicles with different features and different command capabilities.
During discovery the capabilities of your vehicle are identified.
They are stored in `Vehicle Properties` as shown below.
You can check in beforehand if features like _Charge Program Configuration_ or _HVAC Configuration_ are supported or not.

<img src="./doc/OH-capabilities.png" alt="Screenshot showing vehicle capabilities in openHAB" width="500" height="280"/>

If you want to dive deeper see [Troubleshooting](#troubleshooting) `feature-capabilities` and `command-capabilities` to evaluate the exact capabilities.

## Troubleshooting

In order to be able to analyze problems 3 advanced channels are placed in the vehicle group.

- `feature-capabilities` - showing which feature your vehicle is equipped with
- `command-capabilities` - showing which commands can be sent to your vehicle
- `proto-update` - latest update of your vehicle data

In case you find problems regarding this binding add items to these 3 channels.
The items are reporting Strings in JSON format.
Vehicle Identification Number (VIN) isn't part of data.
GPS data which is showing your location is anonymized.
Please double check yourself no critical data is inside.
The content of these items shall be used to create a problem report.
During development the `proto-update` contains an entry with binding version information.

```json
"bindingInfo": {
    "oh-bundle": "4.1.0.202309241814",
    "version": "2.2-alpha",
    "vehicle": "mercedesme:bev"
}
```

Keep these 3 channels disconnected during normal operation.

Log output is anonymized as well: a VIN is printed with its last 4 characters only and GPS positions are replaced by placeholders.

Errors which the vehicle reports for a command are written to the log at `DEBUG` level, with the error code and message only.

## Full Example

### Things file

```java
Bridge mercedesme:account:4711   "Mercedes Me John Doe" [ email="YOUR_MAIL_ADDRESS", region="EU", pin=9876, refreshToken="abc", refreshInterval=15] {
         Thing bev eqa           "Mercedes EQA"        [ vin="VEHICLE_VIN", batteryCapacity=66.5]
}
```

### Items file

```java
Number                  EQA_DoorLock                {channel="mercedesme:bev:4711:eqa:vehicle#lock" }
Number                  EQA_Windows                 {channel="mercedesme:bev:4711:eqa:vehicle#windows" }
Number                  EQA_DoorStatus              {channel="mercedesme:bev:4711:eqa:vehicle#door-status" }
Number                  EQA_Ignition                {channel="mercedesme:bev:4711:eqa:vehicle#ignition" }
Number                  EQA_ParkBrake               {channel="mercedesme:bev:4711:eqa:vehicle#park-brake" }

Contact                 EQA_FrontLeftDoor           {channel="mercedesme:bev:4711:eqa:doors#front-left" }
Contact                 EQA_FrontRightDoor          {channel="mercedesme:bev:4711:eqa:doors#front-right" }
Contact                 EQA_RearLeftDoor            {channel="mercedesme:bev:4711:eqa:doors#rear-left" }
Contact                 EQA_RearRightDoor           {channel="mercedesme:bev:4711:eqa:doors#rear-right" }
Contact                 EQA_DeckLid                 {channel="mercedesme:bev:4711:eqa:doors#deck-lid" }
Contact                 EQA_EngineHood              {channel="mercedesme:bev:4711:eqa:doors#engine-hood" }
Number                  EQA_Sunroof                 {channel="mercedesme:bev:4711:eqa:doors#sunroof" }

Switch                  EQA_FrontLeftLock           {channel="mercedesme:bev:4711:eqa:lock#front-left" }
Switch                  EQA_FrontRightLock          {channel="mercedesme:bev:4711:eqa:lock#front-right" }
Switch                  EQA_RearLeftLock            {channel="mercedesme:bev:4711:eqa:lock#rear-left" }
Switch                  EQA_RearRightLock           {channel="mercedesme:bev:4711:eqa:lock#rear-right" }
Switch                  EQA_DeckLidLock             {channel="mercedesme:bev:4711:eqa:lock#deck-lid" }

Number                  EQA_FrontLeftWindow         {channel="mercedesme:bev:4711:eqa:windows#front-left" }
Number                  EQA_FrontRightWindow        {channel="mercedesme:bev:4711:eqa:windows#front-right" }
Number                  EQA_RearLeftWindow          {channel="mercedesme:bev:4711:eqa:windows#rear-left" }
Number                  EQA_RearRightWindow         {channel="mercedesme:bev:4711:eqa:windows#rear-right" }

Number                  EQA_ACZone                  {channel="mercedesme:bev:4711:eqa:hvac#zone" }
Number                  EQA_ACTemperature           {channel="mercedesme:bev:4711:eqa:hvac#temperature" }
Number                  EQA_ACControl               {channel="mercedesme:bev:4711:eqa:hvac#active" }

Number                  EQA_StarterBattery          {channel="mercedesme:bev:4711:eqa:service#starter-battery" }
Switch                  EQA_BrakeFluid              {channel="mercedesme:bev:4711:eqa:service#brake-fluid" }
Switch                  EQA_BrakeLiningWear         {channel="mercedesme:bev:4711:eqa:service#brake-lining-wear" }
Switch                  EQA_WashWater               {channel="mercedesme:bev:4711:eqa:service#wash-water" }
Number                  EQA_TirePressureWarn        {channel="mercedesme:bev:4711:eqa:service#tires-rdk" }
Number                  EQA_ServiceInDays           {channel="mercedesme:bev:4711:eqa:service#service-days" }
Number:Length           EQA_ServiceInDistance       {channel="mercedesme:bev:4711:eqa:service#service-distance", stateDescription=" " [pattern="%d %unit%", readOnly=true], unit="km"}

Number:Length           EQA_Mileage                 {channel="mercedesme:bev:4711:eqa:range#mileage", stateDescription=" " [pattern="%d %unit%", readOnly=true], unit="km"}
Number:Length           EQA_Range                   {channel="mercedesme:bev:4711:eqa:range#range-electric", stateDescription=" " [pattern="%d %unit%", readOnly=true], unit="km"}
Number:Length           EQA_RangeRadius             {channel="mercedesme:bev:4711:eqa:range#radius-electric", stateDescription=" " [pattern="%d %unit%", readOnly=true], unit="km"}
Number:Dimensionless    EQA_SoC                     {channel="mercedesme:bev:4711:eqa:range#soc", stateDescription=" " [pattern="%.0f %unit%", readOnly=true], unit="%"}
Number:Energy           EQA_BatteryCharged          {channel="mercedesme:bev:4711:eqa:range#charged", stateDescription=" " [pattern="%.2f %unit%", readOnly=true], unit="kWh"}
Number:Energy           EQA_BatteryUncharged        {channel="mercedesme:bev:4711:eqa:range#uncharged", stateDescription=" " [pattern="%.2f %unit%", readOnly=true], unit="kWh"}

Number                  EQA_ChargeFlap              {channel="mercedesme:bev:4711:eqa:charge#charge-flap" }
Number                  EQA_CouplerLock             {channel="mercedesme:bev:4711:eqa:charge#coupler-lock" }
Switch                  EQA_ChargeActive            {channel="mercedesme:bev:4711:eqa:charge#active" }
Number:Power            EQA_ChargePower             {channel="mercedesme:bev:4711:eqa:charge#power", stateDescription=" " [pattern="%.1f %unit%", readOnly=true], unit="kW"}
DateTime                EQA_ChargeTimeEstimate      {channel="mercedesme:bev:4711:eqa:charge#end-time" }
Number                  EQA_ChargeProgram           {channel="mercedesme:bev:4711:eqa:charge#program" }
Number:Dimensionless    EQA_ProgramMaxSoc           {channel="mercedesme:bev:4711:eqa:charge#max-soc", stateDescription=" " [pattern="%.0f %unit%", readOnly=false], unit="%"}

Number:Length           EQA_TripDistance            {channel="mercedesme:bev:4711:eqa:trip#distance", stateDescription=" " [pattern="%.1f %unit%", readOnly=true], unit="km"}
String                  EQA_TripDuration            {channel="mercedesme:bev:4711:eqa:trip#time" }
Number:Speed            EQA_TripAvgSpeed            {channel="mercedesme:bev:4711:eqa:trip#avg-speed", stateDescription=" " [pattern="%.1f %unit%", readOnly=true], unit="km/h"}
Number                  EQA_TripAvgConsumption      {channel="mercedesme:bev:4711:eqa:trip#cons-ev" }
String                  EQA_AvgConsumptionUnit      {channel="mercedesme:bev:4711:eqa:trip#cons-ev-unit" }

Number:Angle            EQA_Heading                 {channel="mercedesme:bev:4711:eqa:position#heading", stateDescription=" " [pattern="%d %unit%", readOnly=true], unit="°"}
Location                EQA_GPSLocation             {channel="mercedesme:bev:4711:eqa:position#gps" }
Number                  EQA_Signal                  {channel="mercedesme:bev:4711:eqa:position#signal" }

Number:Pressure         EQA_PressureFrontLeft       {channel="mercedesme:bev:4711:eqa:tires#pressure-front-left", stateDescription=" " [pattern="%.1f %unit%", readOnly=true], unit="bar"}
Number:Pressure         EQA_PressureFrontRight      {channel="mercedesme:bev:4711:eqa:tires#pressure-front-right", stateDescription=" " [pattern="%.1f %unit%", readOnly=true], unit="bar"}
Number:Pressure         EQA_PressureRearLeft        {channel="mercedesme:bev:4711:eqa:tires#pressure-rear-left", stateDescription=" " [pattern="%.1f %unit%", readOnly=true], unit="bar"}
Number:Pressure         EQA_PressureRearRight       {channel="mercedesme:bev:4711:eqa:tires#pressure-rear-right", stateDescription=" " [pattern="%.1f %unit%", readOnly=true], unit="bar"}
DateTime                EQA_MeasurementTime         {channel="mercedesme:bev:4711:eqa:tires#last-update" }

Number                  EQA_CommandName             {channel="mercedesme:bev:4711:eqa:command#cmd-name" }
Number                  EQA_CommandState            {channel="mercedesme:bev:4711:eqa:command#cmd-state" }
DateTime                EQA_CommandTimestamp        {channel="mercedesme:bev:4711:eqa:command#cmd-last-update" }
```

### POI ruleExample

```java
// send POI from JSON String item
rule "Send POI"
    when
        Item POIJsonString changed
    then
        // decode JSON
        val json = POIJsonString.state.toString
        val title = transform("JSONPATH", "$.title", json)
        val lat = transform("JSONPATH", "$.latitude", json)
        val lon = transform("JSONPATH", "$.longitude", json)

        // send POI to vehicle
        val mercedesmeActions = getActions("mercedesme","mercedesme:bev:4711:eqa")
        mercedesmeActions.sendPoi(title,lat,lon)
end
```
