# ChurchTools Heating Binding

This binding integrates the [ChurchTools](https://church.tools/) API to automatically control heating and HVAC systems (especially KNX room controllers and actuators) in your building based on room bookings and calendars.

It maps ChurchTools "Resources" (Rooms) to openHAB, calculates dynamic pre-heating times based on target and current room temperatures, supports energy-saving early shut-off before an event ends, and offers bidirectional KNX manual override detection.

_Disclaimer: This is an unofficial, independent open-source community binding and is not affiliated with, sponsored, or endorsed by ChurchTools Innovations GmbH. "ChurchTools" is a trademark of ChurchTools Innovations GmbH._

## Supported Things

| Thing Type ID | Description |
|---|---|
| `api` | The Bridge to the ChurchTools API. |
| `roomHeater` | Represents a single room (Resource) that is heated automatically based on ChurchTools bookings. |

## Discovery

Once the `api` Bridge is configured and online, rooms matching the configured `roomResourceTypeId` are automatically discovered from the ChurchTools API and added to the Inbox as `roomHeater` Things.

## Thing Configuration

### `api` Bridge Configuration

| Name | Type | Description | Default | Required |
|---|---|---|---|---|
| `url` | text | Base URL of your ChurchTools instance (e.g., `https://mychurch.church.tools`). | | yes |
| `token` | text | Login token of a user with read permissions for resources/bookings. | | yes |
| `refreshInterval` | integer | How often (in minutes) bookings are fetched from the ChurchTools API. | `15` | no |
| `roomResourceTypeId` | integer | The ID of the Resource Type for "Rooms" in ChurchTools. | `2` | no |
| `ignoreKeyword` | text | Bookings containing this keyword in title, subtitle, or description/note are completely ignored (not heated and hidden in openHAB). Leave empty to disable. | `#keineheizung` | no |

### `roomHeater` Thing Configuration

| Name | Type | Description | Default | Required |
|---|---|---|---|---|
| `resourceId` | integer | The ID of the Resource (Room) in ChurchTools. | | yes |
| `onlyConfirmedBookings` | boolean | Only use confirmed bookings for heating. | `true` | no |
| `enableMaxDurationFilter` | boolean | Ignore bookings that exceed `maxEventDuration`. | `true` | no |
| `maxEventDuration` | integer | Maximum duration (in hours) of an event to be considered for heating. | `10` | no |
| `enablePreheating` | boolean | Calculate dynamic pre-heat time before event start using the 4-point curve. | `true` | no |
| `earlyStopMinutes` | integer | Turn off heating `X` minutes (`0`–`240`) before the event ends to save energy. | `0` | no |
| `enableExternalManualMode` | boolean | Detect manual changes on KNX thermostats and pause automation. | `true` | no |
| `externalManualModeDuration` | integer | How long (in hours) automation pauses on manual override. | `6` | no |
| `knxHvacModeItem` | text | Optional: Name of the external KNX HVAC mode item (direct bidirectional control without rules). | | no |
| `knxTargetTempItem` | text | Optional: Name of the external KNX target temperature item (direct bidirectional control without rules). | | no |
| `knxCurrentTempItem` | text | Optional: Name of the external KNX current temperature sensor item. | | no |
| `offHvacMode` | integer | KNX HVAC mode when heating is OFF (`3` = Night, `4` = Frost, `2` = Standby; heating sends `1` = Comfort). | `3` | no |
| `offTemperature` | decimal | Setpoint temperature (`5.0`–`30.0 °C`) sent to `actuatorTargetTemp` / `knxTargetTempItem` when heating is OFF. | `17.0` | no |
| `deltaT1` ... `deltaT4` | decimal | Temperature differences (`targetTemperature - currentTemperature`) for the 4-point pre-heat curve. | `0.5`, `1.0`, `2.0`, `4.0` | no |
| `vorlauf1` ... `vorlauf4` | text | Pre-heat durations corresponding to `deltaT1` ... `deltaT4`. Supports `HH:MM` (e.g., `0:15`, `1:30`), minutes (`20m`, `45 min`), or decimal hours (`1.0`, `2.5`). | `1.0`, `2.5`, `5.0`, `8.0` | no |

## Channels

### `roomHeater` Channels

| Channel | Type | Read/Write | Description |
|---|---|---|---|
| `currentTemperature` | Number:Temperature | R/W | Current measured room temperature. |
| `targetTemperature` | Number:Temperature | R/W | Desired target temperature during events (and basis for pre-heat calculation). |
| `actuatorTargetTemp` | Number:Temperature | R/W | Active setpoint sent to the KNX actuator (switches between `targetTemperature` when heating and `offTemperature` when idle; manual changes `> 1.0 °C` trigger manual override without changing `hvacMode`). |
| `heatingRelay` | Switch | R/W | Calculated heating state (`ON` during pre-heating/event or manual heat override, `OFF` when idle). |
| `hvacMode` | Number | R/W | Bidirectional KNX HVAC mode (`1` = Comfort, `2` = Standby, `3` = Night, `4` = Frost). |
| `heatingStart` | DateTime | R | Calculated timestamp when pre-heating will start (latched once pre-heating is active). |
| `actualHeatingStart` | DateTime | R | Actual timestamp when `heatingRelay` switched to `ON` (`UNDEF` when `OFF`). |
| `manualOverrideUntil` | DateTime | R/W | Timestamp until which automation is paused due to manual override (send `UNDEF` or `OFF` to reset). |
| `heatingEnabled` | Switch | R/W | Master switch to enable/disable heating automation for this room. |
| `summerMode` | Switch | R/W | Switch to enable/disable summer mode (no heating). |
| `upcomingEvent1` | String | R | Title of the 1st upcoming (or currently active) event. |
| `nextEventStart` | DateTime | R | Start time of the 1st upcoming event. |
| `nextEventEnd` | DateTime | R | End time of the 1st upcoming event. |
| `upcomingEvent2` | String | R | Title of the 2nd upcoming event. |
| `nextEvent2Start` | DateTime | R | Start time of the 2nd upcoming event. |
| `nextEvent2End` | DateTime | R | End time of the 2nd upcoming event. |
| `upcomingEvent3` | String | R | Title of the 3rd upcoming event. |
| `nextEvent3Start` | DateTime | R | Start time of the 3rd upcoming event. |
| `nextEvent3End` | DateTime | R | End time of the 3rd upcoming event. |

## Key Features

### Pre-Heating Calculation and Pre-Heat Latch

Instead of starting the heating right when an event begins, the binding calculates how long the room needs to heat up to reach the target temperature _before_ the event starts.

It calculates the temperature difference (**Delta T**) between `targetTemperature` and `currentTemperature` and linearly interpolates along the configurable 4-point heating curve (`deltaT1`–`deltaT4` and `vorlauf1`–`vorlauf4`):

- **Pre-Heating Latch:** Once pre-heating has started for an upcoming event (`heatingRelay = ON`), rising room temperature during the warm-up phase will **not** shift the calculated start time forward or pause the heating midway.

![Heating Curve](doc/images/heating_curve.svg)

### Early Shut-Off Before Event End (`earlyStopMinutes`)

With `earlyStopMinutes` (`0`–`240` min), you can specify how many minutes _before_ the official end of a booking the heating should turn off to utilize residual heat in the room.
For example, if an event ends at `12:00` and `earlyStopMinutes` is set to `30`, heating turns off at `11:30` while the event remains visible until `12:00`.

### Manual Override Detection (KNX Wall Controller or UI)

When `enableExternalManualMode` (default: `true`) is enabled, the binding detects manual changes on physical KNX thermostats or in the openHAB UI and pauses automation for `externalManualModeDuration` hours (default: `6` hours):

1. **HVAC Operating Mode Changes (`hvacMode` / `knxHvacModeItem`):**
   - **When idle:** Switching to `1` (Comfort) or `2` (Standby) activates manual override for `externalManualModeDuration` hours (`heatingRelay = ON`, `actuatorTargetTemp = targetTemperature`). Switching back to `3` (Night) or `4` (Frost) immediately ends the manual override and turns heating `OFF`.
   - **During an active event:** Switching to `3` (Night) or `4` (Frost) activates a **manual OFF override** for `externalManualModeDuration` hours. Switching back to `1` (Comfort) cancels the OFF override and resumes normal event heating.
1. **Setpoint Temperature Changes (`actuatorTargetTemp` / `knxTargetTempItem`):**
   - Changing the actuator target temperature by **more than `1.0 °C`** (`|newTemp - expectedTemp| > 1.0 °C`) triggers a manual override for `externalManualModeDuration` hours without changing `hvacMode`.
   - Once the manual override timer (`manualOverrideUntil`) expires, the binding automatically resets the actuator target temperature back to the scheduled setpoint.

### Heating Automation Switch (`heatingEnabled`) and Summer Mode (`summerMode`)

- When `heatingEnabled` is switched to `OFF` (or `summerMode` to `ON`), `heatingRelay` is immediately set to `OFF` and `actualHeatingStart` is cleared (`UNDEF`).
- If the room was actively heating **because of the schedule automation** (not in manual override), the binding turns the heating off on the KNX bus **once** (`offHvacMode` and `offTemperature`).
- If the room was in **Manual Override** or already idle, the KNX bus is left untouched.

## Full Example

### `churchtools.things`

```java
Bridge churchtoolsheating:api:mychurch "ChurchTools API" [ url="https://mychurch.church.tools", token="YOUR_TOKEN", refreshInterval=15, ignoreKeyword="#keineheizung" ] {
    Thing roomHeater hall "Main Hall Heating" [
        resourceId=12,
        onlyConfirmedBookings=true,
        enablePreheating=true,
        vorlauf1="0:30",
        earlyStopMinutes=30,
        enableExternalManualMode=true,
        externalManualModeDuration=4,
        offHvacMode=3,
        offTemperature=15.0,
        knxHvacModeItem="Heating_Hall_HVAC",
        knxTargetTempItem="Heating_Hall_Setpoint",
        knxCurrentTempItem="Heating_Hall_CurrentTemp"
    ]
}
```

### `churchtools.items`

```java
// Room Items (Main Hall)
Number:Temperature Room_Hall_currentTemperature "Current Temperature [%.1f °C]" { channel="churchtoolsheating:roomHeater:mychurch:hall:currentTemperature" }
Number:Temperature Room_Hall_targetTemperature "Target Temperature [%.1f °C]" { channel="churchtoolsheating:roomHeater:mychurch:hall:targetTemperature" }

Switch Room_Hall_heatingRelay "Heating Relay (Active)" { channel="churchtoolsheating:roomHeater:mychurch:hall:heatingRelay" }
Number Room_Hall_hvacMode "HVAC Mode" { channel="churchtoolsheating:roomHeater:mychurch:hall:hvacMode" }
Number:Temperature Room_Hall_actuatorTargetTemp "Actuator Target Temperature [%.1f °C]" { channel="churchtoolsheating:roomHeater:mychurch:hall:actuatorTargetTemp" }

Switch Room_Hall_heatingEnabled "Heating Automation" { channel="churchtoolsheating:roomHeater:mychurch:hall:heatingEnabled" }
Switch Room_Hall_summerMode "Summer Mode" { channel="churchtoolsheating:roomHeater:mychurch:hall:summerMode" }
DateTime Room_Hall_manualOverrideUntil "Manual Override Until [%1$tH:%1$tM]" { channel="churchtoolsheating:roomHeater:mychurch:hall:manualOverrideUntil" }

DateTime Room_Hall_nextEventStart "Next Event Start [%1$td.%1$tm. %1$tH:%1$tM]" { channel="churchtoolsheating:roomHeater:mychurch:hall:nextEventStart" }
DateTime Room_Hall_nextEventEnd "Next Event End [%1$td.%1$tm. %1$tH:%1$tM]" { channel="churchtoolsheating:roomHeater:mychurch:hall:nextEventEnd" }
DateTime Room_Hall_heatingStart "Planned Heating Start [%1$td.%1$tm. %1$tH:%1$tM]" { channel="churchtoolsheating:roomHeater:mychurch:hall:heatingStart" }
DateTime Room_Hall_actualHeatingStart "Actual Heating Start [%1$tH:%1$tM]" { channel="churchtoolsheating:roomHeater:mychurch:hall:actualHeatingStart" }
String Room_Hall_upcomingEvent1 "Next Event [%s]" { channel="churchtoolsheating:roomHeater:mychurch:hall:upcomingEvent1" }
```

### `churchtools.sitemap`

```perl
sitemap churchtools label="ChurchTools Heating" {
    Frame label="Main Hall" {
        Text item=Room_Hall_upcomingEvent1
        Text item=Room_Hall_nextEventStart
        Text item=Room_Hall_heatingStart
        Text item=Room_Hall_currentTemperature
        Setpoint item=Room_Hall_targetTemperature minValue=15 maxValue=25 step=0.5
        Switch item=Room_Hall_heatingEnabled
        Switch item=Room_Hall_summerMode
        Text item=Room_Hall_heatingRelay
        Text item=Room_Hall_manualOverrideUntil
    }
}
```
