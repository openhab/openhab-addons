# TeslaFi Binding

This binding reads the state of a Tesla vehicle from [TeslaFi](https://teslafi.com), a service that logs the car and offers its data through a token-based API.
It needs only the TeslaFi API token, no Tesla account login.

The binding only reads.
It sends no command to the car and never wakes it up.
It reads TeslaFi's last known data, so reading does not keep the car awake; the data is only as fresh as TeslaFi's own last reading of the car.

## Supported Things

| Thing     | Description                                                                      |
|-----------|----------------------------------------------------------------------------------|
| `vehicle` | One Tesla vehicle. TeslaFi allows one vehicle per account, and the account's API token belongs to that vehicle. For a second car add a second Thing with the token of the second TeslaFi account. |

## Discovery

There is no discovery.
Add the Thing manually and enter the API token.

## Thing Configuration

The API token is available on <https://teslafi.com/api.php> after logging in to TeslaFi.

| Name                   | Type    | Description                                                     | Default | Required | Advanced |
|------------------------|---------|-----------------------------------------------------------------|---------|----------|----------|
| personalAccessToken    | text    | TeslaFi API token                                               | N/A     | yes      | no       |
| refreshInterval        | integer | Seconds between polls while the car is active (see below)       | 60      | no       | yes      |
| idleRefreshInterval    | integer | Seconds between polls while the car is awake and parked         | 120     | no       | yes      |
| sleepRefreshInterval   | integer | Seconds between polls while the car is sleeping                 | 600     | no       | yes      |
| cooldown               | integer | Minutes without any change before the polling slows down        | 15      | no       | yes      |
| staleAfter             | integer | Minutes after which the data of the car counts as old (see below) | 15    | no       | yes      |

The intervals cannot be shorter than 60 seconds, because TeslaFi answers at most 15 requests per minute.

### Polling

The binding does not poll at a fixed rate.
It polls every `refreshInterval` seconds while the car is driving or charging, while a navigation target is set, and for `cooldown` minutes after any change of the car state, the gear, the presence of a user or the navigation target.
After that it polls every `idleRefreshInterval` seconds while the car is awake and every `sleepRefreshInterval` seconds while it sleeps.
TeslaFi pauses its own polling of a sleeping car, so a faster rate would not show a wake-up earlier; it is noticed within `sleepRefreshInterval`.
After a failed poll the delay doubles from 2 minutes up to 10 minutes.

### Old data

TeslaFi keeps answering with the last data it has while the car sleeps or has no network, and the Thing stays `ONLINE`.
At every poll the binding therefore compares the time of the data (`last-update`) with the current time: `data-age` holds the difference in minutes, and `data-stale` is `ON` once it exceeds `staleAfter` minutes.
`last-update` is a local time without a zone in the TeslaFi answer, and the binding assumes the time zone of openHAB.

### Thing Status

| Status                          | Meaning                                                                          |
|---------------------------------|----------------------------------------------------------------------------------|
| `ONLINE`                        | TeslaFi answered. A sleeping car is normal: the channels keep their last values. |
| `OFFLINE` / configuration error | The token is missing, or TeslaFi rejected it (401/403). Polling stops until the thing is changed. |
| `OFFLINE` / communication error | TeslaFi did not answer or the answer was unusable. The binding retries with a growing delay. |

## Channels

Values that TeslaFi does not send are `UNDEF`.
TeslaFi sends the odometer, the ranges, the speed and the charge rate in miles and miles per hour, whatever its `measure` setting says; the binding publishes them with those units, so openHAB shows them in kilometres where the unit system is metric. Pressures follow the `pressure` setting of the answer (psi when empty) and temperatures are Celsius.
Doors and windows are `OPEN` when TeslaFi reports a value other than 0.
`destination` and `minutes-to-arrival` keep their previous value for one poll when TeslaFi sends an empty value once, because that happens now and then during a drive.
The `location` channel holds the position of the car; link it only if you need it.

| Channel                     | Item Type                | Description                                                                       |
|-----------------------------|--------------------------|-----------------------------------------------------------------------------------|
| `vin`                       | String                   | Vehicle Identification Number                                                     |
| `vehicle-name`              | String                   | Vehicle name as set in the car                                                    |
| `vehicle-state`             | String                   | State of the car as reported by TeslaFi, e.g. Sleeping, Idling, Driving, Charging |
| `odometer`                  | Number:Length            | Odometer of the vehicle                                                           |
| `speed`                     | Number:Speed             | Vehicle speed                                                                     |
| `shift-state`               | String                   | State of the transmission, P, D, R or N (advanced)                                |
| `heading`                   | Number:Angle             | Compass heading of the car in degrees (advanced)                                  |
| `location`                  | Location                 | Position of the vehicle (private data, link only when needed) (advanced)          |
| `homelink`                  | Switch                   | Indicates if the HomeLink device is nearby (advanced)                             |
| `user-present`              | Switch                   | Indicates if a user is present in the car (advanced)                              |
| `door-lock`                 | Switch                   | ON if the car is locked                                                           |
| `driver-front-door`         | Contact                  | Front door at the driver's side (advanced)                                        |
| `driver-rear-door`          | Contact                  | Rear door at the driver's side (advanced)                                         |
| `passenger-front-door`      | Contact                  | Front door at the passenger's side (advanced)                                     |
| `passenger-rear-door`       | Contact                  | Rear door at the passenger's side (advanced)                                      |
| `front-trunk`               | Switch                   | ON if the front trunk is open (advanced)                                          |
| `rear-trunk`                | Switch                   | ON if the rear trunk is open (advanced)                                           |
| `front-driver-window`       | Contact                  | Front window at the driver's side (advanced)                                      |
| `front-passenger-window`    | Contact                  | Front window at the passenger's side (advanced)                                   |
| `rear-driver-window`        | Contact                  | Rear window at the driver's side (advanced)                                       |
| `rear-passenger-window`     | Contact                  | Rear window at the passenger's side (advanced)                                    |
| `battery-level`             | Number:Dimensionless     | State of the battery in %                                                         |
| `usable-battery-level`      | Number:Dimensionless     | Percentage of the battery that can be used for driving (advanced)                 |
| `battery-range`             | Number:Length            | Range of the battery (advanced)                                                   |
| `charging-state`            | String                   | Charging, Complete, Disconnected, Stopped, NoPower, Starting                      |
| `charge-limit-soc`          | Number:Dimensionless     | Charging limit of the vehicle in % (advanced)                                     |
| `charge-energy-added`       | Number:Energy            | Energy added during the last charging session (advanced)                          |
| `charger-power`             | Number:Power             | Power delivered by the charger (advanced)                                         |
| `charge-amps`               | Number:ElectricCurrent   | Current delivered by the charger (advanced)                                       |
| `charger-voltage`           | Number:ElectricPotential | Voltage presented by the charger (advanced)                                       |
| `time-to-full-charge`       | Number:Time              | Time until the battery is fully charged; can be out of date (advanced)            |
| `charge-rate`               | Number:Speed             | Range added per hour of charging (advanced)                                       |
| `inside-temp`               | Number:Temperature       | Temperature inside the vehicle                                                    |
| `outside-temp`              | Number:Temperature       | Temperature outside the vehicle                                                   |
| `driver-temp`               | Number:Temperature       | Climate temperature set at the driver's side (advanced)                           |
| `passenger-temp`            | Number:Temperature       | Climate temperature set at the passenger's side (advanced)                        |
| `climate`                   | Switch                   | Climate status indicator                                                          |
| `auto-conditioning`         | Switch                   | Indicates if auto-conditioning (a/c or heating) is on (advanced)                  |
| `preconditioning`           | Switch                   | Indicates if preconditioning is active (advanced)                                 |
| `sentry-mode`               | Switch                   | Indicates if sentry mode is on (advanced)                                         |
| `valet-mode`                | Switch                   | Indicates if valet mode is on (advanced)                                          |
| `tpms-pressure-fl`          | Number:Pressure          | Tyre pressure front left (advanced)                                               |
| `tpms-pressure-fr`          | Number:Pressure          | Tyre pressure front right (advanced)                                              |
| `tpms-pressure-rl`          | Number:Pressure          | Tyre pressure rear left (advanced)                                                |
| `tpms-pressure-rr`          | Number:Pressure          | Tyre pressure rear right (advanced)                                               |
| `destination`               | String                   | Name of the navigation target, undefined without a route                          |
| `minutes-to-arrival`        | Number:Time              | Time until arrival at the navigation target                                       |
| `car-version`               | String                   | Installed software version of the car (advanced)                                  |
| `software-update-available` | Switch                   | ON if a software version other than the installed one is on offer (advanced)      |
| `software-update-status`    | String                   | Status of the software update, e.g. available, installing (advanced)              |
| `software-update-version`   | String                   | Software version on offer (advanced)                                              |
| `last-update`               | DateTime                 | Time of the data in the TeslaFi answer; it stays old while the car has no network or is asleep (advanced) |
| `data-age`                  | Number:Time              | Age of the data in the TeslaFi answer, computed at every poll (advanced)          |
| `data-stale`                | Switch                   | ON while the data is older than `staleAfter` minutes (advanced)                   |
| `last-success`              | DateTime                 | Time of the last successful poll (advanced)                                       |
| `data-source`               | String                   | Whether TeslaFi answered from live data or from its cache (advanced)              |

## Full Example

### `teslafi.things` Example

```java
Thing teslafi:vehicle:car [ personalAccessToken="xxxx" ]
```

### `teslafi.items` Example

```java
String               Car_State           { channel="teslafi:vehicle:car:vehicle-state" }
Number:Dimensionless Car_Battery_Level   { channel="teslafi:vehicle:car:battery-level" }
String               Car_Destination     { channel="teslafi:vehicle:car:destination" }
Number:Time          Car_Minutes_To_Home { channel="teslafi:vehicle:car:minutes-to-arrival" }
Switch               Car_Update          { channel="teslafi:vehicle:car:software-update-available" }
```

## Notes

- TeslaFi's API is not publicly documented. The binding reads the fields it knows; a field that TeslaFi renames or drops leaves its channels without updates.
- The binding does not show how many requests TeslaFi counts against the monthly figures of the TeslaFi plan. Whether a plain read counts is not known.
- TeslaFi's `est_battery_range` field has no channel: it kept the same value while the battery level changed from 44 % to 36 %, so it is no estimate of the range. `battery-range` is the rated range of the car.
- During a charge, TeslaFi can keep the same `time-to-full-charge` for many minutes although the car shows another time. It can also be `UNDEF` for a single poll during the charge, so use `charging-state` to tell whether the car is charging. It is `UNDEF` after unplugging.
- `charger-voltage` and `charge-amps` have no meaning on a fast (DC) charger; use `charger-power` there.
- `charge-energy-added` keeps its value after the charge has ended.
- `charging-state` and the gear `P` can change one poll before `vehicle-state`, and `speed` can still hold its last value in that poll. Use `shift-state` to decide whether the car is moving.
- `vehicle-state` can show `Sleeping` for a single poll while the car wakes up.
- `vehicle-state` can show `Unknown` for a single poll during a drive. Rules that react to the end of a drive should ignore that value.
- A restart of the car's screen can stop the data for a few minutes; `data-stale` does not report such a short gap.
