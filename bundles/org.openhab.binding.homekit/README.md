# HomeKit Binding

This binding allows pairing with HomeKit accessories and **imports** their services as channel groups and their respective service- characteristics as channels.
Do not confuse this with the [HomeKit system integration](https://www.openhab.org/addons/integrations/homekit/) which **exports** openHAB Items to a HomeKit controller.

## Supported Things

There are three types of Things supported:

- `accessory`: This integrates a single HomeKit accessory, which has its own LAN connection.
  Its services appear as Channel Groups, and their respective characteristics appear as Channels.
- `bridged-accessory`: This integrates a single HomeKit accessory, which does NOT have its own LAN connection.
  It has the same functionality as an `accessory`, except that its communication is done via a `bridge` (see below).
- `bridge`: This integrates a HomeKit bridge accessory, which has its own LAN connection.
  It does not have any own Channels.
  Instead it contains multiple `bridged-accessory` Things (see above).

Things of type `bridge` and `accessory` both communicate directly with their HomeKit accessory device via the LAN.
Whereas `bridged-accessory` Things communicate via their respective `bridge` Thing.
Sometimes a `bridge` may contain a `bridged-accessory` that is physically embedded within the same hardware.

## Discovery

Both `accessory` and `bridge` Things will be auto-discovered via mDNS.
And once a `bridge` Thing has been instantiated and paired, its `bridged-accessory` Things will also be auto-discovered.

## Configuration for `bridge` and `accessory` Things

The following table shows the Thing configuration parameters for `bridge` and `accessory` Things.

| Name              | Type    | Description                                          | Default   | Required | Advanced |
|-------------------|---------|------------------------------------------------------|-----------|----------|----------|
| `uniqueId`        | text    | Unique accessory identifier as discovered by mDNS.   | see below | yes      | no       |
| `ipAddress`       | text    | IP v4 address of the HomeKit accessory.              | see below | no       | yes      |
| `httpHostHeader`  | text    | The server (host) name as discovered by mDNS.        | see below | no       | yes      |
| `refreshInterval` | integer | Interval at which the accessory is polled in sec.    | 60        | no       | yes      |

NOTE: as a general rule, if you create the Things via the Inbox from the mDNS discovery result, then all of the above configuration parameters will have their proper values already preset.

If `ipAddress` is configured, the binding connects to that address first.
If no `ipAddress` is configured, or if connecting to it fails, the binding finds the accessory by its `uniqueId` among the accessories that announce themselves via mDNS, and it connects to the address and port announced there.
While it uses an announced address, it also notices when the accessory announces a new address or port, which many accessories do when they restart, and reconnects.
So normally only `uniqueId` is required.

`ipAddress` must match the format `123.123.123.123:4567` representing its IP v4 address and port.
Things created from the Inbox have it preset, and the Inbox keeps it up to date when the accessory announces a new address.
In a `.things` file it is best left out, unless the accessory cannot be found via mDNS (for example when it is on another subnet), because many accessories change their port when they restart.

`httpHostHeader` belongs to the configured `ipAddress`; when an announced address is used, the announced server name is used instead.
Some `accessory` or `bridge` devices specifically require a `httpHostHeader` for the 'Host:' header in HTTP requests.
If you have a device that fails to work due to a missing or wrong 'Host:' header then you may need to enter or edit this manually.
In general it must be a server name (e.g. `foobar.local` or, if the port is not 0 or 80, `foobar.local:1234`) as found manually via (say) an mDNS discovery app.
And spaces in the server name like `foo bar.local` have to be escaped as `foo\032bar.local`.

`uniqueId` must be the unique accessory identifier as found manually via (say) an mDNS discovery app (the `id` field of its `_hap._tcp` service).
Typically it takes the form `00:1A:2B:3C:4D:5E` which looks like a MAC address, but it is usually not the accessory's network MAC address.

### Configuration for `bridged-accessory` Things

The following table shows the Thing configuration parameters for `bridged-accessory` Things.

| Name              | Type    | Description                                          | Default   | Required | Advanced |
|-------------------|---------|------------------------------------------------------|-----------|----------|----------|
| `accessoryID`     | integer | ID of the accessory.                                 | see below | yes      | yes      |

As a general rule `accessoryID` is set by the auto-discovery process.
However you can configure it manually if you wish.
It must be the ID of the `bridged-accessory` within the `bridge`.
The `accessoryID` is probably "1" for a `bridged-accessory` that is physically embedded within the same hardware as its `bridge`.

## Thing Pairing

The `bridge` and `accessory` Things need to be paired with their respective HomeKit accessories.
This requires entering the HomeKit pairing code by means of a Thing Action.

Note that HomeKit accessories can only be paired with one controller, so if it is already paired with something else, you will need to remove that pairing first.
There are two forms of pairing:

1. Simple pairing.
  This works directly between two devices – a HomeKit client (this binding) and a HomeKit accessory.
  In this case you need only to enter the pairing code into the Thing Action.
1. Pairing with external authorization.
  In addition to the HomeKit client (this binding) and the HomeKit accessory, it requires an additional third party to put the accessory into pairing mode.
  Typically the additional third party can be either a) using the accessory's app to put it into pairing mode, or b) pressing a pairing button on the device.

In either case above, the Pairing Code must be entered manually into the Thing Action dialog.
The Pairing Code must match the format `XXX-XX-XXX` or `XXXX-XXXX` or `XXXXXXXX` where `X` is a single digit.

For case 1. above, the `With External Authentication` switch must be `OFF`.
Whereas for case 2. above, must be `ON`.

## Thing and Bridge Architecture

The architecture comprises three types of Things `accessory`, `bridge`, and `bridged-accessory` which may be nested according to the architecture shown below.

Case 1: Simple accessory device.

```text
homekit:accessory (with Ethernet connection)
    |_channel 1
    |_..
    |_channel N
```

Case 2: Bridge accessory with external child accessories connected e.g. by Zigbee.

```text
homekit:bridge (with Ethernet connection)
    |_ homekit:bridged-accessory (remote accessory connected by Zigbee)
        |_channel 1
        |_..
        |_channel N
    |_ homekit:bridged-accessory (remote accessory connected by Zigbee)
        |_channel 1
        |_..
        |_channel N
```

Case 2a: Bridge accessory with external child accessories connected e.g. by Zigbee, **AND** its own internal channels.
In this case an extra 'virtual' `bridged-accessory` is created that hosts the device's own internal channels.

```text
homekit:bridge (with Ethernet connection)
    |_ homekit:bridged-accessory ('virtual' accessory with device's own internal channels)
        |_channel 1
        |_..
        |_channel N
    |_ homekit:bridged-accessory (remote accessory connected by Zigbee)
        |_channel 1
        |_..
        |_channel N
    |_ homekit:bridged-accessory (remote accessory connected by Zigbee)
        |_channel 1
        |_..
        |_channel N
```

Sometimes devices confusingly advertise themselves as simple accessory devices (case 1 above) when in fact they have child accessories too.
Initially such Things are discovered in the Inbox as an `accessory`, but after the Inbox Thing has been instantiated and paired, it may subsequently discover that it has child accessories as well.
In such a case the binding will try to auto-migrate the Thing from being a case 1 `accessory` to being a case 2a `bridge`.
Such an auto-migrated 'bridge' will have both a 'virtual' `bridged-accessory` for its own internal channels, plus additional `bridged-accessory` Thing(s) for the remote child accessories.

## Channels

For `accessory` and `bridged-accessory` Things, the Channels are auto-created depending on the services and characteristics published by the HomeKit accessory.
Things of type `bridge` do not have own Channels.

As a general rule openHAB has one Channel for each HomeKit characteristic.
Some HomeKit accessories have separate characteristics for 'target' and 'current' states.
The two characteristics may have different values (e.g. for a thermostat).
In all such cases the Thing has a Channel for each characteristic so that both values can be accessed.

If an accessory has several services of the same type, for example a presence sensor with several detection zones, the labels of their Channels start with the name of the service, for example `Presence Sensor 2 Occupancy Detected`.
Channels of services whose type occurs only once keep their plain label.
Existing Things pick up these labels automatically; the Channel IDs and the Item links are unchanged.

Some HomeKit characteristics represent fixed information e.g. model number, firmware version, etc.
Such values appear in openHAB as properties of the respective Thing.

### Special Extra HSBType Channel

In openHAB the norm is that lighting objects shall be represented by a single `HSBType` Channel which manages hue, saturation, brightness, and on-off states.
By contrast a HomeKit accessory has four separate characteristics for hue, saturation, brightness, and on-off.
So the Thing creates one additional `HSBType` Channel that amalgamates hue, saturation, brightness, and on-off characteristics, according to the openHAB norm.
If the accessory has several light services, there is one such Channel per light, and its label starts with the name of its service, like the Channels of other repeated services.

### Special Extra Image Type Channel

Camera and video doorbell devices often provide an image snapshot feature that allows openHAB to capture a single actual frame from the current video feed.
In such devices the Thing creates an additional `Image` Channel that contains this captured snapshot image.
The default snaphot image size is 640x360 but you can change this via the snapshot Channel configuration as below.

| Parameter     | Type    | Description                             | Default | Required |
|---------------|---------|-----------------------------------------|---------|----------|
| `imageWidth`  | integer | Width of the snapshot image in pixels.  | 640     | no       |
| `imageHeight` | integer | Height of the snapshot image in pixels. | 360     | no       |

The snapshot image is automatically updated at the `refreshInterval` as described above.
However if you want to update the image faster, then you need to have openHAB send a `REFRESH` command to the snapshot channel.
This can be done through a dummy Item that triggers a rule to send the `REFRESH` command as (for example) shown below.

```java
rule "Refresh snapshot image when a switch is toggled"
when
    Item MyRefreshSwitchItem received command
then
    logInfo("refresh-rule", "Refresh switch activated, sending REFRESH to snapshot image item")
    MySnapshotImageItem.sendCommand(REFRESH)
end
```

### Special Extra Browser Audio/Video Channel

Cameras also expose a Camera URL Channel (`camera-url`).
The binding downloads and runs a [go2rtc](https://github.com/AlexxIT/go2rtc) process and serves a WebRTC viewer page from openHAB's own web server.
Opening this URL in a browser lets you listen to the camera microphone and watch its video.
The **Talk** button sends your browser microphone to the camera speaker.

- The page is served from openHAB's own HTTP or HTTPS port, and browser signalling is relayed through openHAB.
  go2rtc's management API listens only on loopback. The WebRTC media port is the only go2rtc port reachable on the LAN.
  When openHAB's HTTPS service is enabled, the viewer uses HTTPS with the openHAB certificate.
  The default openHAB certificate is self-signed, so the browser shows a warning that you must accept.
  Otherwise, the viewer uses plain HTTP.
- Browsers only allow microphone access on HTTPS, so **Talk** is available only when the viewer is opened over HTTPS and the browser trusts the certificate.
- Viewer and signalling requests follow openHAB API Security.
  With the default **Implicit User Role**, anyone who can reach the host can listen to and talk through the camera and view its video.
  Disabling **Implicit User Role**, and **Trusted Networks**, applies to these requests as well.
  Set the Camera URL channel's `requiresCredentials` parameter to choose how the viewer asks for an openHAB login:
  - `default` (the default) follows API Security. With **Implicit User Role** enabled, no login is required. Otherwise, the browser asks for openHAB credentials.
  - `always` always prompt for credentials even when API Security allows anonymous access.
  - `never` never prompt for credentials; serves the page without a login, even when API Security refuses anonymous access. Credentials are still accepted if sent.

  When a login is required, the browser asks for openHAB credentials (HTTP Basic authentication), and only over HTTPS.
  Enter an openHAB API token as the username and leave the password empty. Username and password login requires **Allow Basic Authentication** in **Settings > API Security**.

## Integration with Apple Home App / Ecosystem

Many HomeKit accessories are able only to be paired with one client.
This means that if you want to pair such an accessory with this binding, you must first unpair it from the Apple Home app.

If you want to integrate such an accessory with both this binding and with the Apple Home ecosystem, then you can use this binding to import the Channels as openHAB Items, and then use the openHAB system integration addon to re-export those Items to the Apple HomeKit eco system.

## File Based Configuration

### Thing Configuration

Things can be defined in a '.things' file by their `uniqueId`; the binding finds their address via mDNS (see above).
Pair them with the Thing Action as for Things created from the Inbox.
The channels are created automatically when the Thing connects, so they are not listed in the file.
Look up the channel IDs in the UI before linking Items to them.

If an `accessory` turns out to contain other accessories, a Thing created from the Inbox is converted to a `bridge` automatically.
A Thing defined in a file cannot be converted; define it as a `bridge` with `bridged-accessory` Things instead.

```java
Thing homekit:accessory:sensor "Presence Sensor" @ "Living Room" [ uniqueId="XX:XX:XX:XX:XX:XX" ]

Bridge homekit:bridge:velux "VELUX Gateway" [ uniqueId="XX:XX:XX:XX:XX:XX", refreshInterval=60 ] {
    Thing bridged-accessory sensor "VELUX Sensor" @ "Hallway" [ accessoryID=2 ]
    Thing bridged-accessory skylight_hallway "VELUX Window" @ "Hallway" [ accessoryID=3 ]
    Thing bridged-accessory skylight_bathroom "VELUX Window" @ "Bathroom" [ accessoryID=4 ]
}
```

### Item Configuration

```java
Group VeluxSensorSwitch "Velux indoor climate sensor" (Hallway) ["Sensor"]

Number:Dimensionless Velux_Hallway_CO2 "CO2 [%d ppm]" <carbondioxide> (VeluxSensorSwitch) ["Measurement", "CO2"] { channel="homekit:bridged-accessory:velux:sensor:sensor-carbon-dioxide#carbon-dioxide-level-17", unit="ppm" }
Number:Dimensionless Velux_Hallway_Humidity "Humidity [%.0f %%]" <humidity> (VeluxSensorSwitch) ["Measurement", "Humidity"] { channel="homekit:bridged-accessory:velux:sensor:sensor-humidity#relative-humidity-current-13", unit="%" }
Number:Temperature Velux_Hallway_Temperature "Temperature" <temperature> (VeluxSensorSwitch) ["Measurement", "Temperature"] { channel="homekit:bridged-accessory:velux:sensor:sensor-temperature#temperature-current-10", unit="°C" }

Group SkylightHallway "Skylight window" (Hallway) ["Window"]

Rollershutter SkylightHallway_Position "Position" (SkylightHallway) ["OpenState"] { channel="homekit:bridged-accessory:velux:skylight_hallway:window#position-target-11" }

Group SkylightBathroom "Skylight window" (SmallBathroom) ["Window"]

Rollershutter SkylightBathroom_Position "Position" (SkylightBathroom) ["OpenState"] { channel="homekit:bridged-accessory:velux:skylight_bathroom:window#position-target-11" }
```

### Sitemap Configuration

```perl
Slider item=SkylightHallway_Position
Slider item=SkylightBathroom_Position
```
