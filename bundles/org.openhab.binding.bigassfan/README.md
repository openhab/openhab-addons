# BigAssFan Binding

The [BigAssFan](https://www.bigassfans.com/) binding is used to enable communication between openHAB and Big Ass Fans' Haiku family of residential fans and lights that implement the SenseME technology.

## Overview

Fans, lights and controllers are discovered dynamically.
There is a single thing created for each fan, light, or controller that's connected to the local WiFi network.
Each thing has channels that allow control of the fan and light, as well as to monitor the status.
When a fan or light is controlled from the remote control, Wall Controller, or smartphone app, the openHAB items linked to the device's channels will be updated to reflect the status.

### Important Notice

The latest firmware for Haiku devices no longer uses the SenseMe protocol.
Fans running firmware version 3.0.0 or later (including i6 and es6 fans) are supported by the separate `fan-v3` thing type described in [Fans with Firmware 3.x](#fans-with-firmware-3x).
The `fan`, `light` and `controller` thing types do not work with these devices.

## Supported Things

The binding currently supports the following devices.

| Thing        | ID          |                                                              |
|--------------|-------------|--------------------------------------------------------------|
| Fan          | fan         | BigAssFan consisting of fan and integrated LED light         |
| Light        | light       | Standalone LED light                                         |
| Controller   | controller  | Fan wall controller                                          |
| Fan (FW 3.x) | fan-v3      | Haiku, i6 or es6 fan running firmware 3.x, see section below |

## Thing Configuration

| Parameter    | Parameter ID  | Required/Optional | Description |
|--------------|---------------|-------------------|-------------|
| Label        | label         | Required          | Label given to device in the Haiku Smartphone app. |
| IP Address   | ipAddress     | Required          | IP address of the device. |
| MAC Address  | macAddress    | Required          | MAC address of the device. |

In the event that any of this information is changed on the device, the thing configuration must be updated manually, as it cannot be determined automatically by the binding.

### Manual Thing Creation

Fan and light things can be manually created using the _UI_, or by placing a _.things_ file in the _conf/things_ directory.
See example below.

## Device Discovery

The BigAssFan binding discovers Haiku fans and lights on the network, and creates an inbox entry for each discovered device.
Once added as a thing, the user can control the fan and light, similarly to how the device is controlled using the remote, Wall Controller, or smartphone app.

Background discovery polls the network every few minutes for devices.
Background discovery is **enabled** by default.
To **disable** background discovery, add the following line to the _conf/services/runtime.cfg_ file:

```ini
discovery.bigassfan:background=false
```

## Channels

The following channels are supported for fans:

| Channel Name            | Item Type    | Description                                           |
|-------------------------|--------------|-------------------------------------------------------|
| fan-power               | Switch       | Power on/off the fan                                  |
| fan-speed               | Dimmer       | Adjust the speed of the fan                           |
| fan-direction           | String       | Indicates the direction in which the fan is turning   |
| fan-auto                | Switch       | Enable/disable fan auto mode                          |
| fan-whoosh              | Switch       | Enable/disable fan "whoosh" mode                      |
| fan-sleep               | Switch       | Enable/disable fan sleep mode                         |
| fan-smartmode           | String       | Set Smartmode to HEATING, COOLING, or OFF             |
| fan-learn-minspeed      | Dimmer       | Set minimum fan speed for Smartmode COOLING           |
| fan-learn-maxspeed      | Dimmer       | Set maximum fan speed for Smartmode COOLING           |
| fan-wintermode          | Switch       | Enable/disable fan winter mode                        |
| fan-speed-min           | Dimmer       | Set minimum fan speed                                 |
| fan-speed-max           | Dimmer       | Set maximum fan speed                                 |
| light-power             | Switch       | Power on/off the light                                |
| light-level             | Dimmer       | Adjust the brightness of the light                    |
| light-auto              | Switch       | Enable/disable light auto mode                        |
| light-smarter           | String       | Enable/disable Smarter Lighting                       |
| light-level-min         | Dimmer       | Set minimum light level for Smarter Lighting          |
| light-level-max         | Dimmer       | Set maximum light level for Smarter Lighting          |
| light-present           | String       | Indicates is a light is installed in the fan          |
| motion                  | Switch       | Motion was detected                                   |
| time                    | DateTime     | Fan's date and time                                   |

The following channels are supported for lights:

| Channel Name            | Item Type    | Description                                           |
|-------------------------|--------------|-------------------------------------------------------|
| light-power             | Switch       | Power on/off the light                                |
| light-level             | Dimmer       | Adjust the brightness of the light                    |
| light-hue               | Dimmer       | Adjust the color temperature of the light             |
| light-present           | String       | Indicates if a light is installed                     |
| light-color             | String       | Indicates if the light supports hue adjustment        |
| motion                  | Switch       | Motion was detected                                   |
| time                    | DateTime     | Light's date and time                                 |

The following channels are supported for wall controllers:

| Channel Name            | Item Type    | Description                                           |
|-------------------------|--------------|-------------------------------------------------------|
| motion                  | Switch       | Motion was detected                                   |
| time                    | DateTime     | Wall controllers date and time                        |

## Fan Items

The following item definitions would be used to control the fan.

```java
Switch PorchFanPower { channel="bigassfan:fan:20F85EDAA56A:fan-power" }
Dimmer PorchFanSpeed { channel="bigassfan:fan:20F85EDAA56A:fan-speed" }
Switch PorchFanAuto { channel="bigassfan:fan:20F85EDAA56A:fan-auto" }
Switch PorchFanWhoosh { channel="bigassfan:fan:20F85EDAA56A:fan-whoosh" }
Switch PorchFanSleep { channel="bigassfan:fan:20F85EDAA56A:fan-sleep" }
String PorchFanSmartmode { channel="bigassfan:fan:20F85EDAA56A:fan-smartmode" }
Dimmer PorchFanSpeedMin { channel="bigassfan:fan:20F85EDAA56A:fan-learn-minspeed" }
Dimmer PorchFanSpeedMax { channel="bigassfan:fan:20F85EDAA56A:fan-learn-maxspeed" }
```

The following item definitions would be used to control the light.

```java
Switch PorchFanLightPower { channel="bigassfan:fan:20F85EDAA56A:light-power" }
Dimmer PorchFanLightLevel { channel="bigassfan:fan:20F85EDAA56A:light-level" }
Switch PorchFanLightAuto { channel="bigassfan:fan:20F85EDAA56A:light-auto" }
Switch PorchFanLightSmarter { channel="bigassfan:fan:20F85EDAA56A:light-smarter" }
Dimmer PorchFanLightLevelMin { channel="bigassfan:fan:20F85EDAA56A:light-level-min" }
Dimmer PorchFanLightLevelMax { channel="bigassfan:fan:20F85EDAA56A:light-level-max" }
```

The following read-only items are provided by the fan.

```java
String PorchFanLightPresent { channel="bigassfan:fan:20F85EDAA56A:light-present" }
Switch PorchFanMotionSensor { channel="bigassfan:fan:20F85EDAA56A:motion" }
DateTime PorchFanTime { channel="bigassfan:fan:20F85EDAA56A:time" }
```

## Light Items

```java
Switch KitchenLightPower { channel="bigassfan:light:20F85EDA87A0:light-power" }
Dimmer KitchenLightLevel { channel="bigassfan:light:20F85EDA87A0:light-level" }
Switch KitchenLightHue { channel="bigassfan:light:20F85EDA87A0:light-hue" }
```

The following read-only items are provided by the light.

```java
String KitchenLightPresent { channel="bigassfan:light:20F85EDA87A0:light-present" }
String KitchenLightColor { channel="bigassfan:light:20F85EDA87A0:light-color" }
Switch KitchenLightMotionSensor { channel="bigassfan:light:20F85EDA87A0:motion" }
DateTime KitchenLightTime { channel="bigassfan:light:20F85EDA87A0:time" }
```

## Wall Controller Items

The following read-only items are provided by the wall controller.

```java
Switch PorchControllerMotionSensor { channel="bigassfan:controller:20F85ED87F01:motion" }
DateTime PorchControllerTime { channel="bigassfan:controller:20F85ED87F01:time" }
```

### Sitemap

This is an example of how to set up your sitemap.

```perl
Frame label="Control My BigAssFan" {
    Switch item=PorchFanPower label="Fan Power [%s]"
    Slider item=PorchFanSpeed label="Fan Speed [%s %%]"
    Switch item=PorchFanLightPower label="Light Power [%s]"
    Slider item=PorchFanLightLevel label="Light Brightness [%s %%]"
}
Frame label="Control My Light" {
    Switch item=KitchenLightPower label="Light Power [%s]"
    Slider item=KitchenLightLevel label="Light Level [%s %%]"
    Slider item=KitchenLightHue label="Light Hue [%s]"
}
```

### Manual Thing Creation

Place a file named _bigassfan.things_ in the _conf/things_ directory.
The file should contain lines formatted like this.

```java
bigassfan:fan:20F85EDAA56A [ label="Porch Fan", ipAddress="192.168.12.62", macAddress="20:F8:5E:DA:A5:6A" ]
```

## Fans with Firmware 3.x

Fans running firmware 3.x use a different protocol: a persistent TCP connection on port 31415 over which the fan reports every change immediately.
The `fan-v3` thing type implements this protocol.
It is based on the reverse-engineered protocol descriptions in [homebridge-bigassfans-2](https://github.com/applemanj/homebridge2-bigAssFans) and [aiobafi6](https://github.com/jfroy/aiobafi6).

### `fan-v3` Discovery

Fans announce themselves over mDNS as an `_api._tcp` service, and are added to the inbox when found.
Discovered things are identified by the UUID the fan announces, which is also stored in the `uuid` thing property, so a fan that was added manually is not discovered a second time.

Some Wi-Fi access points do not forward multicast traffic to wireless clients, in which case fans are not discovered.
They can still be added manually.

### `fan-v3` Thing Configuration

| Parameter        | Parameter ID    | Required/Optional | Description                                                                                  |
|------------------|-----------------|-------------------|----------------------------------------------------------------------------------------------|
| Network Address  | host            | Required          | Host name or IP address of the fan.                                                          |
| Refresh Interval | refreshInterval | Optional          | Seconds between keep-alive queries (default 60, minimum 10). Changes are reported instantly. |

When it connects, the fan reports which features it has.
Channels for features the fan does not have (for example the uplight, UV-C light or humidity sensor) are then removed from the thing.

The thing properties show the model, firmware version, MAC address, UUID and the name given to the fan in the Big Ass Fans app.

### `fan-v3` Channels

| Channel Name            | Item Type            | Description                                                                                      |
|-------------------------|----------------------|--------------------------------------------------------------------------------------------------|
| fan-power               | Switch               | Turn the fan on and off                                                                          |
| fan-speed               | Dimmer               | Speed of the fan in percent, mapped onto the 7 speed levels                                      |
| fan-speed-level         | Number               | Speed of the fan as a level from 0 (off) to 7                                                    |
| fan-direction           | String               | Direction of the fan: `FWD` or `REV`                                                             |
| fan-auto                | Switch               | Fan auto mode. Turning it off turns the fan off.                                                 |
| fan-whoosh              | Switch               | Whoosh mode                                                                                      |
| fan-eco                 | Switch               | Eco mode                                                                                         |
| fan-rpm                 | Number:Frequency     | Rotation speed reported by the fan (read-only, advanced, updated infrequently)                   |
| light-power             | Switch               | Turn the light on and off                                                                        |
| light-level             | Dimmer               | Brightness of the light                                                                          |
| light-auto              | Switch               | Light auto mode. Turning it off turns the light off.                                             |
| light-color-temperature | Number:Temperature   | Color temperature of the light                                                                   |
| light-dim-to-warm       | Switch               | Make the light warmer as it is dimmed                                                            |
| light-target            | String               | On fans with downlight and uplight: which light the light channels control (`ALL`, `DOWN`, `UP`) |
| light-uvc               | Switch               | UV-C light                                                                                       |
| motion                  | Switch               | The fan's occupancy sensor has detected motion (read-only)                                       |
| temperature             | Number:Temperature   | Temperature measured by the fan (read-only)                                                      |
| humidity                | Number:Dimensionless | Humidity measured by the fan (read-only)                                                         |

Setting a speed or brightness above zero switches the fan or light on; setting it to zero switches it off.

### `fan-v3` Example

```java
bigassfan:fan-v3:livingroom "Living Room Fan" [ host="192.168.1.50" ]
```

```java
Switch LivingRoomFanPower    "Fan Power"        { channel="bigassfan:fan-v3:livingroom:fan-power" }
Number LivingRoomFanSpeed    "Fan Speed [%d]"   { channel="bigassfan:fan-v3:livingroom:fan-speed-level" }
Dimmer LivingRoomLightLevel  "Light [%d %%]"    { channel="bigassfan:fan-v3:livingroom:light-level" }
Number:Temperature LivingRoomFanTemperature "Temperature [%.1f %unit%]" { channel="bigassfan:fan-v3:livingroom:temperature" }
```
