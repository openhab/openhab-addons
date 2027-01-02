# TP-Link Smart Home Binding

This binding adds support to control TP-Link Smart Home Devices from your local openHAB system.

## Supported Things

The following TP-Link Smart Devices are supported:

### EP10 Kasa Smart Wi-Fi Plug Mini

- Power On/Off
- LED On/Off
- Wi-Fi signal strength (RSSI)

### EP25 Kasa Smart WiFi Plug Slim with Energy Monitoring

- Power On/Off
- Energy readings
- Wi-Fi signal strength (RSSI)

### EP40 Kasa Smart Wi-Fi Outdoor Plug

- Power On/Off Group
- Power On/Off 2 Outlets
- LED On/Off
- Wi-Fi signal strength (RSSI)

## ES20M Smart Wi-Fi Light Switch, Motion-Activated

- Power On/Off
- Dimmer
- LED On/Off
- Wi-Fi signal strength (RSSI)

### HS100 Kasa Smart Wi-Fi Plug

- Power On/Off
- LED On/Off
- Wi-Fi signal strength (RSSI)

### HS103 Kasa Smart Wi-Fi Plug Lite

- Power On/Off
- LED On/Off
- Wi-Fi signal strength (RSSI)

### HS105 Kasa Smart Wi-Fi Plug

- Power On/Off
- LED On/Off
- Wi-Fi signal strength (RSSI)

### HS107 Kasa Smart Wi-Fi Plug, 2-Outlets

- Power On/Off Group
- Power On/Off 2 Outlets
- LED On/Off
- Wi-Fi signal strength (RSSI)

### HS110 Kasa Smart Wi-Fi Plug

- Power On/Off
- Energy readings
- LED On/Off
- Wi-Fi signal strength (RSSI)

### HS200 Kasa Smart Wi-Fi Switch

- Power On/Off
- LED On/Off
- Wi-Fi signal strength (RSSI)

### HS210 Kasa Smart Wi-Fi Light Switch 3-Way Kit

- Power On/Off
- LED On/Off
- Wi-Fi signal strength (RSSI)

### HS220 Kasa Smart Wi-Fi Light Switch, Dimmer

- Power On/Off
- Adjust the brightness
- LED On/Off
- Wi-Fi signal strength (RSSI)

Use the brightness channel on the HS220 with a Switch item can be used to switch the device on and off.
It will not change the brightness value.

The default refresh for switch devices is set to 1 second. So it polls the switch for status changes.
If you don't use the switch manually often, you can set it to a higher refresh.
The refresh is only relevant to detect manual using the switch.
Switching via openHAB activates the switch directly.

### HS300 Kasa Smart Wi-Fi Power Strip

- Power On/Off Group
- Power On/Off 6 Outlets
- Energy readings 6 Outlets
- LED On/Off
- Wi-Fi signal strength (RSSI)

### LB100 Kasa Smart Wi-Fi LED Bulb with Dimmable Light

- Power On/Off
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching and Brightness is done using the `brightness` channel.

### LB110 Kasa Smart Wi-Fi LED Bulb with Dimmable Light

- Power On/Off
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching and Brightness is done using the `brightness` channel.

### LB120 Kasa Smart Wi-Fi LED Bulb with Tunable White Light

- Power On/Off
- Adjust light appearance from soft white (2700k) to daylight (6500k)
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching and Brightness is done using the `brightness` channel.

### LB130 Kasa Smart Wi-Fi LED Bulb with Color Changing Hue

- Power On/Off
- Fine-tune colors
- Adjust light appearance from soft white (2500k) to daylight (9000k)
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching, Brightness and Color is done using the `color` channel.

### LB200 Kasa Smart Wi-Fi LED Bulb with Dimmable Light

- Power On/Off
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching and Brightness is done using the `brightness` channel.

### LB230 Kasa Smart Wi-Fi LED Bulb with Color Changing Hue

- Power On/Off
- Fine-tune colors
- Adjust light appearance from soft white (2500k) to daylight (9000k)
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching, Brightness and Color is done using the `color` channel.

### KB100 Kasa Smart Light Bulb

- Power On/Off
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching and Brightness is done using the `brightness` channel.

### KB130 Kasa Multi-color Smart Light Bulb

- Power On/Off
- Fine-tune colors
- Adjust light appearance from soft white (2500k) to daylight (9000k)
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching, Brightness and Color is done using the `color` channel.

### KL50 Kasa Filament Smart Bulb, Soft White

- Power On/Off
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching and Brightness is done using the `brightness` channel.

### KL60 Kasa Filament Smart Bulb, Warm Amber

- Power On/Off
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching and Brightness is done using the `brightness` channel.

### KL110 Kasa Smart Wi-Fi LED Bulb with Dimmable Light

- Power On/Off
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching and Brightness is done using the `brightness` channel.

### KL120 Kasa Smart Wi-Fi LED Bulb with Tunable White Light

- Power On/Off
- Adjust light appearance from soft white (2700k) to daylight (6500k)
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching and Brightness is done using the `brightness` channel.

### KL125 Kasa Smart Wi-Fi Bulb Multicolor

- Power On/Off
- Fine-tune colors
- Adjust light appearance from soft white (2500k) to daylight (6500k)
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching, Brightness and Color is done using the `color` channel.

### KL130 Kasa Smart Wi-Fi LED Bulb with Color Changing Hue

- Power On/Off
- Fine-tune colors
- Adjust light appearance from soft white (2500k) to daylight (9000k)
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching, Brightness and Color is done using the `color` channel.

### KL135 Kasa Smart Wi-Fi Bulb Multicolor

- Power On/Off
- Fine-tune colors
- Adjust light appearance from soft white (2500k) to daylight (6500k)
- Adjust the brightness
- Actual power usage
- Wi-Fi signal strength (RSSI)

Switching, Brightness and Color is done using the `color` channel.

### KL400 Kasa Smart LED Light Strip

- Power On/Off
- Fine-tune colors
- Adjust light appearance from soft white (2500k) to daylight (9000k)
- Adjust the brightness
- Wi-Fi signal strength (RSSI)

### KL430 Kasa Smart LED Light Strip, 16 Color Zones

- Power On/Off
- Fine-tune colors
- Adjust light appearance from soft white (2500k) to daylight (9000k)
- Adjust the brightness
- Wi-Fi signal strength (RSSI)

Switching, Brightness and Color is done using the `color` channel.

### KP100 Kasa Wi-Fi Smart Plug - Slim Edition

- Power On/Off
- LED On/Off
- Wi-Fi signal strength (RSSI)

### KP105 Kasa Wi-Fi Smart Plug - Slim Edition

- Power On/Off
- LED On/Off
- Wi-Fi signal strength (RSSI)

### KP115 Kasa Wi-Fi Smart Plug with Energy Monitoring - Slim Edition

- Power On/Off
- Energy readings
- LED On/Off
- Wi-Fi signal strength (RSSI)

### KP125 Kasa Smart WiFi Plug Slim with Energy Monitoring

- Power On/Off
- Energy readings
- LED On/Off
- Wi-Fi signal strength (RSSI)

### KP200 Kasa Smart Wi-Fi Power Outlet, 2-Sockets

- Power On/Off Group
- Power On/Off 2 Outlets
- LED On/Off
- Wi-Fi signal strength (RSSI)

### KP303 Kasa Smart Wi-Fi Power Outlet, 3-Sockets

- Power On/Off Group
- Power On/Off 3 Outlets
- LED On/Off
- Wi-Fi signal strength (RSSI)

### KP400 Kasa Smart Outdoor Plug

- Power On/Off Group
- Power On/Off 2 Outlets
- LED On/Off
- Wi-Fi signal strength (RSSI)

### KP401 Kasa Smart WiFi Outdoor Plug

- Power On/Off
- LED On/Off
- Wi-Fi signal strength (RSSI)

### KP405 Kasa Smart Wi-Fi Outdoor Plug-In Dimmer

- Power On/Off
- Dimmer
- LED On/Off
- Wi-Fi signal strength (RSSI)

### KS200M Kasa Smart Wi-Fi Light Switch, Motion-Activated

- Power On/Off
- Motion detected (readonly)
- Motion Sensor On/Off
- Ambient light level (readonly)
- LED On/Off
- Wi-Fi signal strength (RSSI)

The switch doesn't send events, so the binding reads the motion sensor once per refresh interval.
The `motion` channel can therefore miss short movements, and it misses more of them with a longer refresh interval.
It stays `ON` for 10 seconds after the last reading with motion, and is undefined while the motion sensor is disabled with `motionEnabled`.
The motion range that you set in the Kasa app doesn't change the `motion` channel.
The `lightLevel` channel has the scale of the sensor, from 0 to 100, and no unit.
Indoor values can stay below 10, so choose the threshold for a rule from the values that you see in the room.
Rules that you set in the Kasa app for the sensors still switch the light, and the `switch` channel follows.

### KS230 Kasa Smart Wi-Fi Dimmer Switch 3-Way Kit

- Power On/Off
- Adjust the brightness
- LED On/Off
- Wi-Fi signal strength (RSSI)

### RE270K AC750 Wi-Fi Range Extender with Smart Plug

- Power On/Off (readonly)
- Wi-Fi signal strength (RSSI)

### RE370K AC1200 Wi-Fi Range Extender with Smart Plug

- Power On/Off (readonly)
- Wi-Fi signal strength (RSSI)

It is not possible to set the switch state on the Range Extender.
This is because it is not known what command to send to the device to make this possible.

### TP-Link Account

The `account` Thing holds the e-mail address and password of your TP-Link account, for devices with [secured firmware](#devices-with-secured-firmware).
It has no channels.

## Prerequisites

Before using Smart Plugs with openHAB the devices must be connected to the Wi-Fi network.
This can be done using the TP-Link provided mobile app Kasa.

## Discovery

Devices can be auto discovered in the same local network as the openHAB application.
It is possible to connect to devices on a different network, but these must be added manually by `ipAddress`.
It is not possible to connect to devices on a different network using `deviceId` as configuration.

Devices on [secured firmware](#devices-with-secured-firmware) are discovered too, on UDP port 20002.
Their Inbox entry is labeled with the model and "(secured firmware)", or "(SMART protocol)" for the [newer hardware revisions](#newer-hardware-revisions-smart-protocol), and has the device's `ipAddress`.
If there is exactly one `account` Thing, the entry also has that `account`; otherwise set it after adding the Thing.
The device id is filled in once the Thing is online.
If the Tapo Control binding is installed too, it may also offer some of these devices in the Inbox.

## Thing Configuration

The thingId is the product type in lower case. For example `HS100` has thingId `hs100`.

The Thing can be configured by `ipAddress` or by `deviceId`.
If the one of them is used the other is automatically set by the binding.
When manually configured it is preferred to set the `deviceId` because if the ip address of the device would change this will be automatically updated.
The `deviceId` is the unique identifier each TP-Link device has.
The `deviceId` can be seen when using discovery in openHAB.
Discovery will set the `deviceId` automatically.

Using a configuration with `deviceId` depends on the discovery service of the binding.
The binding supports background discovery and this will update the ip address in case it changes within a minute.
With background discovery disabled the ip address, which is needed to communicate with the device, needs to be set by starting a manual discovery.
It will not update the ip address if background discovery is disabled and the ip address of the device changes.
Manually starting a discovery can also be used to set the ip address directly instead of waiting for the 1 minute background discovery refresh period.

The Thing has the following configuration parameters:

| Parameter        | Description                                                                                  |
|------------------|----------------------------------------------------------------------------------------------|
| deviceId         | The TP-Link id of the device.                                                                |
| ipAddress        | IP Address of the device.                                                                    |
| refresh          | Refresh interval in seconds. Optional. The default is 30 seconds, and 1 second for switches. |
| transitionPeriod | Duration of state changes in milliseconds, only for light bulbs, default 0.                  |
| account          | UID of an `account` Thing. Optional. Only for devices with secured firmware, see below.      |

Either `deviceId` or `ipAddress` must be set.

### Devices with Secured Firmware

Newer Kasa firmware secures the local protocol on port 9999, so the binding can no longer reach the device the old way.
Such devices speak TP-Link's KLAP protocol instead, which needs the e-mail address and password of the TP-Link account the device is registered to.

To use KLAP, add a TP-Link Account (`tplinksmarthome:account`) Thing with your account credentials, and set the device Thing's `account` parameter to its UID.

| Parameter | Description                            |
|-----------|----------------------------------------|
| username  | E-mail address of your TP-Link account |
| password  | Password of your TP-Link account       |

The account Thing is ONLINE when both are set.
It doesn't contact the TP-Link cloud, so wrong credentials show up as errors on the device Things.

A Thing with an `account` always uses a secured protocol, and a Thing without one uses the old protocol, so only set it once the device runs the secured firmware.
The Thing UID and its item links stay the same when you set the parameter.

The binding tries the account password first, then the key the Kasa app stores on some devices, and then the fixed credentials of devices that were never registered to an account.
It supports both versions of KLAP that Kasa firmware uses.
If the device accepts none of them, or the account Thing doesn't exist or isn't ONLINE, the Thing goes OFFLINE with a configuration error.
After the device rejected the credentials, the binding logs in again only once per refresh interval.
Give such a device a fixed IP address in your router, or keep discovery running so the Thing follows the device to a new address.

#### Newer Hardware Revisions (SMART Protocol)

The EP25 hardware 2.6, the HS200 hardware 5.26 and the HS220 hardware 3.26 don't speak the Kasa protocol.
They speak TP-Link's SMART protocol, which Tapo devices also use.
Set up these devices with an `account`, as described above.

Before the first login, the binding asks the device on UDP port 20002 which login it uses.
Depending on the firmware, the login is KLAP, AES or TPAP.
The binding asks again after the device rejects a login, because a firmware update can change the login.

On these revisions:

- The EP25 doesn't report a lifetime energy total, so the `energyUsage` channel is UNDEF.
  On EP25 firmware 1.0.1 and 1.0.2, the `voltage` and `current` channels are UNDEF too.
- After several failed TPAP logins, the device blocks all logins for some minutes, also from the Kasa app.
  So over TPAP, the binding tries only the account password.
  After the device rejects it, the binding waits 10 minutes before it tries again.
  To try again sooner, for example after you correct the password, disable and enable the device Thing.
- While "Third-Party Compatibility" is on in the Kasa app, an HS200 on firmware 1.4.0 announces an AES login but rejects it.
  The device Thing then shows the error "Unexpected AES handshake response, device error 1003".
  Switch the setting off, and the binding can log in over TPAP.

The binding doesn't support other Kasa models on the SMART protocol, such as the KP125M.
Discovery leaves them out, and a Thing for such a device goes OFFLINE with a configuration error.
The [Tapo Control Binding](https://www.openhab.org/addons/bindings/tapocontrol/) may support them.

```java
Bridge tplinksmarthome:account:home "TP-Link Account" [ username="user@example.com", password="secret" ]

Thing tplinksmarthome:ep10:lamp "Desk Lamp" [ ipAddress="192.168.1.20", account="tplinksmarthome:account:home" ]
```

## Channels

All devices support some of the following channels:

| Channel Type ID     | Item Type                | Description                                    | Thing types supporting this channel                                                                                                                            |
|---------------------|--------------------------|------------------------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------|
| switch              | Switch                   | Power the device on or off.                    | EP10, EP25, EP40, HS100, HS103, HS105, HS107, HS110, HS200, HS210, HS300, KP100, KP105, KP115, KP200, KP303, KP400, KP401, KS200M, KS230, RE270K, RE370K       |
| brightness          | Dimmer                   | Set the brightness of device or dimmer.        | ES20M, HS220, KB100, KL50, KL60, KL110, KL120, KP405, LB100, LB110, LB120, LB200                                                                               |
| colorTemperature    | Dimmer                   | Set the color temperature in percentage.       | KB130, KL120, KL125, KL130, KL135, KL400, KL430, LB120, LB130, LB230                                                                                           |
| colorTemperatureAbs | Number:Temperature       | Set the color temperature in Kelvin.           | KB130, KL120, KL125, KL130, KL135, KL400, KL430, LB120, LB130, LB230                                                                                           |
| color               | Color                    | Set the color of the light.                    | KB130, KL125, KL130, KL135, KL400, KL430, LB130, LB230                                                                                                         |
| power               | Number:Power             | Actual energy usage in Watt.                   | EP25, HS110, HS300, KLxxx, KP115, KP125, LBxxx,                                                                                                                |
| eneryUsage          | Number:Energy            | Energy Usage in kWh.                           | EP25, HS110, HS300, KP115, KP125                                                                                                                               |
| current             | Number:ElectricCurrent   | Actual current usage in Ampere.                | HS110, HS300, KP115, KP125                                                                                                                                     |
| voltage             | Number:ElectricPotential | Actual voltage usage in Volt.                  | HS110, HS300, KP115, KP125                                                                                                                                     |
| motion              | Switch                   | Motion detected by the device (readonly).      | KS200M                                                                                                                                                         |
| motionEnabled       | Switch                   | Enable or disable the motion sensor.           | KS200M                                                                                                                                                         |
| lightLevel          | Number                   | Ambient light from 0 to 100, not in lux.       | KS200M                                                                                                                                                         |
| led                 | Switch                   | Switch the status LED on the device on or off. | ES20M, EP10, EP40, HS100, HS103, HS105, HS107, HS110, HS200, HS210, HS220, HS300, KP100, KP105, KP115, KP125, KP303, KP200, KP400, KP401, KP405, KS200M, KS230 |
| rssi                | Number:Power             | Wi-Fi signal strength indicator in dBm.        | All                                                                                                                                                            |

The outlet devices (EP40, HS107, HS300, KP200, KP400) have group channels.
This means the channel is prefixed with the group id.
The following group ids are available:

| Group ID          | Description                                                                                           |
|-------------------|-------------------------------------------------------------------------------------------------------|
| groupSwitch       | Group id for all general channels. e.g. `groupSwitch#switch`                                          |
| outlet&lt;number> | The outlet to control. &lt;number> is the number of the outlet (starts with 1). e.g. `outlet1#switch` |

### Channel Refresh

When the Thing receives a `RefreshType` command the channel state is updated from an internal cache.
This cache is updated per refresh interval as configured in the Thing.
However for some use cases it is preferable to set the refresh interval higher than the default.
For example for switches the 1 second refresh interval may cause a burden to the network traffic.
Therefore if the refresh interval for switches is set to a value higher than 5 seconds, and for the other devices higher than 1 minute.
Than the a `RefreshType` command will fetch the device state and update the internal cache.

## Full Example

### `tplinksmarthome.things` Example

```java
tplinksmarthome:hs100:tv      "TV"                 [ deviceId="00000000000000000000000000000001", refresh=60 ]
tplinksmarthome:hs300:laptop  "Laptop"             [ deviceId="00000000000000000000000000000004", refresh=60 ]
tplinksmarthome:lb110:bulb1   "Living Room Bulb 1" [ deviceId="00000000000000000000000000000002", refresh=60, transitionPeriod=2500 ]
tplinksmarthome:lb130:bulb2   "Living Room Bulb 2" [ deviceId="00000000000000000000000000000003", refresh=60, transitionPeriod=2500 ]
tplinksmarthome:kp401:outlet  "Outdoor Outlet"     [ ipAddress="192.168.1.101" ]
```

### `tplinksmarthome.items` Example

```java
Switch       TP_L_TV      "TV"                                 { channel="tplinksmarthome:hs100:tv:switch" }
Switch       TP_L_Laptop  "Laptop"                             { channel="tplinksmarthome:hs300:laptop:outlet1#switch" }
Number:Power TP_L_RSSI    "Signal [%d %unit%]"        <signal> { channel="tplinksmarthome:hs100:tv:rssi" }
Dimmer       TP_LB_Bulb   "Dimmer [%d %%]"            <slider> { channel="tplinksmarthome:lb110:bulb1:brightness" }
Dimmer       TP_LB_ColorT "Color Temperature [%d %%]" <slider> { channel="tplinksmarthome:lb130:bulb2:colorTemperature" }
Color        TP_LB_Color  "Color"                     <slider> { channel="tplinksmarthome:lb130:bulb2:color" }
Switch       TP_LB_ColorS "Switch"                             { channel="tplinksmarthome:lb130:bulb2:color" }
Switch       TP_O_OUTLET  "Outdoor Outlet"                     { channel="tplinksmarthome:kp401:outlet:switch" }
```

## Sending Raw Commands to Devices (Advanced Usage)

TPLinkSmarthome Things can be sent a raw JSON string to control a device in a way not directly supported by this binding.
You can find several JSON commands in the [test fixtures](https://github.com/openhab/openhab-addons/tree/main/bundles/org.openhab.binding.tplinksmarthome/src/test/resources/org/openhab/binding/tplinksmarthome/internal/model) for this binding.

As an example, you might want to change the brightness level of a dimmer without turning it on or off.
Given the dimmer Thing has an id of `tplinksmarthome:hs220:123ABC`, you could accomplish just that with the following rule:

`example.rules`

```java
rule "Directly set the dimmer level when desired dimmer level changes, without turning the light on/off"
when
    Item Room_DesiredDimmerLevel changed
then
    val cmd = '{"smartlife.iot.dimmer":{"set_brightness":{"brightness":' + Room_DesiredDimmerLevel.state + '}}}'
    val actions = getActions("tplinksmarthome", "tplinksmarthome:hs220:123ABC")
    actions.send(cmd)
end
```
