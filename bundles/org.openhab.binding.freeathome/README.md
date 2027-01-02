# ABB/Busch-free@home Smart Home Binding

openHAB ABB/Busch-free@home binding based on the offical free@home local API.

This binding allows you to connect your free@home Smart Home system from ABB / Busch-Jaeger to openHAB and to control and observe most of the components.
It requires a System Access Point with version 2.6.1 or higher.

## Supported Devices

### Network Gateway / System Access Point

- ABB / Busch-Jaeger System Access Point 2.0

### Sensors and Actuators

- Switch Actuator Sensor with single and multiple channels (wired and wireless)
- Dimming Actuator Sensor with single and multiple channels (wired, wireless and flex)
- Motion detection with and without actuator (wired, wireless and flex)
- Switch Actuator 4-channel
- Dimming Actuator 4- and 6-channel
- Door opener actuator
- Door ring sensor
- Hue lamps with color temperature (on/off, brightness and color temperature, no color)

### Blinds and Windows

- Shutter Actuator with single and multiple channels (wired and wireless)
- Blind Actuator  with single and multiple channels (wired and wireless)
- Attic window actuator
- Awning actuator

The command `STOP` on the channels `move-up-down` and `adjust-up-down` stops a moving blind if its actuator has a stop input.
It is ignored while the actuator reports that the blind stands still.
An actuator reports the start and the end of a movement up to about two seconds late.
Before the start is reported, `STOP` is usually ignored.
It usually works if openHAB started the blind with `UP` or `DOWN` on `move-up-down`.
Within three seconds after another `STOP` it can be ignored as well.
Before the end is reported, `STOP` can start the blind again.
The command `MOVE` is ignored.

### Room Temperature Control

- Room temperature controller master without fan
- Room temperature controller master with fan
- Room temperature controller slave

**Other devices** (e.g. movement detector, ring sensor and door opener)

- IP-touch panel (function: door opener, door ring sensor)
- Virtual devices (e.g. virtual switch, RTC and detectors)
- Scenes (start only)

**Information about virtual devices**
Virtual device in the free@home smart-home system needs continuous keep-alive signal otherwise the free@home device is marked as unresponsive.
This keep-alive signal must be provided by a user script or set the TTL value of the virtual device to "-1" during the creation of the virtual device.
Scenes reach a virtual device only if it was created with the same free@home user that the Binding uses, and only while the Binding is connected.
Use a virtual switch either for scenes or for switching.
Mixing both on one device makes its state hard to interpret.

A supported virtual device with a scene input, for example a virtual switch, has a `scene` trigger channel.
It triggers when a scene that contains the device is started, even if the same scene is started again, and the event is the number of the scene.
A scene that starts while the Binding is not connected is not reported.
Switching the device in the free@home app does not trigger it.
free@home assigns the scene number.
To find it, start the scene once and read the number from the openHAB event log.
The Thing of a scene does not report when the scene is started.
To react to a scene, add a virtual switch to it and use the `scene` channel of the switch.

## Tested SysAP Versions

| Version | Supported |
|---------|-----------|
| 2.6.1   | yes       |
| 2.6.3   | yes       |
| 3.1.1   | yes       |
| 3.6.2   | yes       |

## Setup / Installation

### Prerequisites

To make use of this Binding first the local free@home API has to be activated.
The API is disabled by default.

1. Open the free@home next app
1. Browse to "Settings ⇨ free@home settings ⇨ local API and activate the checkbox

### Setup and Discovery

The System Access Point is discovered automatically if it is in the same network as openHAB.
Add it from the inbox and enter the user name and password of a free@home user.
It can also be added manually with its IP address.
Once it is online, the scan of free@home devices will be possible.

### free@home components as openHAB Things

The ABB/Busch free@home system is calling its smart home components as free@home devices.
The free@home system devices can have one or multiple channels depending the device's features.
During the scanning process the openHAB binding will detect only the devices IDs.
The device features will be detected at the point in time, when a openHAB Thing is created.
At the of the creation the free@home binding will automatically create the relevant channels without any further configuration.
If a free@home system device has multiple smart-home channels (e.g. 4x DIN/rail Actuator), the newly created Thing will get all relevant channels to operate all actuators existing inside the free@home device.

### Scenes

A scene is discovered as a Thing with a device ID that starts with `FFFF48`.
Send `ON` to its `scene-control` channel to start the scene, as often as needed.
`OFF` and all other values are ignored, because a scene cannot be switched off.
The channel does not show whether the scene is active, it only reports `OFF`.
A start that the SysAP refuses is only logged, at level `DEBUG`.
Use a button that always sends `ON`, as in the sitemap example below.
An `ON` to a group that contains the item starts the scene too.
The local API does not officially support starting a scene, but it works with SysAP version 3.6.2.

### Sensors and Actuators of free@home Devices as Things in openHAB

The free@home system supports sensors and actuators.
The connection of sensors and actuators are done on the free@home system dashboard.
If a Thing channel is a free@home device sensor channel, this channel is read only.
Physical door and floor call sensors report live calls only.
The binding skips refreshes for these outputs because the System Access Point can retain the last start command.

### Bridge Configuration

There are several settings for a bridge:

| Parameter                | Description                             |
|--------------------------|-----------------------------------------|
| **ipAddress** (required) | Network address of the free@home SysAP  |
| **username** (required)  | Valid user name for the free@home SysAP |
| **password** (required)  | Password of the user                    |

### Examples for .things

Things are all discovered automatically and visible on the openHAB UI after pushing the scan button

In order to manually configure a Thing:

```java
Bridge freeathome:gateway:mysysap [ ipAddress="...", username="...", password="..." ]
{
    Thing device ABB700000001 [ deviceId="ABB700000001" ]
    Thing device ABB700000012 [ deviceId="ABB700000012" ]
}
```

The only parameter needed to create a Thing is `deviceId`, the free@home device ID, which you can find as sticker on the device.
The creation of the openHAB channels to operate the free@home device is happening automatically based on the device features detected online.

### Examples for .items

Sample for the free@home thermostat device

```java
Switch Livingroom_Thermostat_Switch                       "Thermostat Siwtch"               <temperature>  (Livingroom)                              { channel="freeathome:device:312095ad75:ABB700000001:ch0000#controller-on-off-request" }
Switch LivingRoom_Thermostat_EcoOnOff                     "Thermostat Eco Activation"       <switch>       (Livingroom)                              { channel="freeathome:device:312095ad75:ABB700000001:ch0000#eco-mode-on-off-request" }
Number LivingRoom_Thermostat_MeasuredTemperature          "Measured Temperature"            <temperature>  (Livingroom)  ["Temperature"]             { channel="freeathome:device:312095ad75:ABB700000001:ch0000#measured-temperature" }
Number LivingRoom_Thermostat_SetpointTemperature          "Setpoint Temperature"            <temperature>  (Livingroom)  ["Setpoint", "Temperature"] { channel="freeathome:device:312095ad75:ABB700000001:ch0000#absolute-setpoint-temperature" }
Number LivingRoom_ThermostatHeatingActive                 "Thermostat Heating Active"       <temperature>  (Livingroom)  ["Status"]                  { channel="freeathome:device:312095ad75:ABB700000001:ch0000#heating-active" }
Number LivingRoom_ThermostatHeatingDemand                 "Thermostat Heating Demand"       <temperature>  (Livingroom)  ["Status"]                  { channel="freeathome:device:312095ad75:ABB700000001:ch0000#status-indication" }
```

Sample for the free@home device for switch

```java
Switch Livingroom_Switch                    "Livingroom Switch"       <switch>  (Livingroom)  ["Light"]   { channel="freeathome:device:312095ad75:ABB700000012:ch0000#switch-on-off" }
Switch Livingroom_Lamp                      "Livingroom Lamp"         <switch>  (Livingroom)  ["Light"]   { channel="freeathome:device:312095ad75:ABB700000012:ch0006#switch-on-off" }
Switch Livingroom_Aux                       "Livingroom Aux Switch"   <switch>  (Livingroom)  ["Light"]   { channel="freeathome:device:312095ad75:ABB700000012:ch000b#switch-on-off" }
```

Sample for a lamp with color temperature, from 0 (cold) to 100 (warm)

```java
Switch Livingroom_Hue                       "Livingroom Hue"                    <light>  (Livingroom)  ["Light"]   { channel="freeathome:device:312095ad75:BEED00000001:ch0000#switch-on-off" }
Number Livingroom_Hue_Brightness            "Livingroom Hue Brightness"         <light>  (Livingroom)              { channel="freeathome:device:312095ad75:BEED00000001:ch0000#absolute-set-value" }
Dimmer Livingroom_Hue_ColorTemperature      "Livingroom Hue Color Temperature"  <light>  (Livingroom)              { channel="freeathome:device:312095ad75:BEED00000001:ch0000#color-temperature" }
```

Sample for a scene

```java
Switch Evening_Scene                        "Evening Scene"                                              { channel="freeathome:device:312095ad75:FFFF48000001:ch0000#scene-control" }
```

### Example for .sitemap

```perl
Switch item=Evening_Scene mappings=[ON="Start"]
```

### Example for .rules

React to the free@home scene with the number 4

```java
rule "Evening scene started"
when
    Channel "freeathome:device:312095ad75:600000000001:ch0000#scene" triggered "4"
then
    logInfo("scene", "Evening scene started")
end
```

## Communities

[openHAB community of this binding](https://community.openhab.org/t/abb-busch-jager-free-home-official-rest-api/141698)

[Busch-Jaeger Community](https://community.busch-jaeger.de/)

[free@home user group Facebook DE](https://www.facebook.com/groups/738242583015188)

[free@home user group Facebook EN](https://www.facebook.com/groups/452502972031360)
