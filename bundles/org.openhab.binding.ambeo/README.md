# AMBEO Soundbar Binding

This binding controls Sennheiser AMBEO soundbars through the local HTTP API that their built-in web app uses.
It switches inputs, sets the volume, mutes, controls playback and, on the AMBEO Soundbar Max and Plus, puts the soundbar into standby.

## Supported Things

- `soundbar`: an AMBEO Soundbar Max, Plus or Mini

The model is detected automatically.
Soundbars reporting another model are set offline with a configuration error.

## Discovery

Discovery is not supported yet, so add the soundbar manually.

## Thing Configuration

### `soundbar` Thing Configuration

| Name            | Type    | Description                                            | Default | Required | Advanced |
|-----------------|---------|--------------------------------------------------------|---------|----------|----------|
| hostname        | text    | Hostname or IP address of the soundbar                 | N/A     | yes      | no       |
| port            | integer | Port of the soundbar's HTTP API                        | 80      | no       | yes      |
| refreshInterval | integer | Interval in seconds at which the whole state is polled | 30      | no       | yes      |

Give the soundbar a fixed IP address in your router, or use its host name, such as `ambeo.local`.
Enter only the host name or IP address, without `http://`.

The API of the soundbar has neither a login nor encryption, so every device on your network can control it.
Do not make the soundbar reachable from the internet.

The soundbar pushes changes of volume, mute, input, playback and standby as they happen, also when you use the remote control or the AMBEO app.
The binding additionally polls the whole state at the refresh interval, which catches up on changes that were missed while the soundbar was unreachable.

## Channels

| Channel | Type   | Read/Write | Description                                                                                       |
|---------|--------|------------|---------------------------------------------------------------------------------------------------|
| power   | Switch | RW         | `OFF` puts the soundbar into network standby, `ON` wakes it up (AMBEO Soundbar Max and Plus only) |
| volume  | Dimmer | RW         | Volume in percent                                                                                 |
| mute    | Switch | RW         | Mutes the soundbar                                                                                |
| source  | String | RW         | Current input; the inputs and the names you gave them are read from the soundbar                  |
| control | Player | RW         | `PLAY`, `PAUSE`, `NEXT` and `PREVIOUS`; the soundbar has no stop control, so `PAUSE` also stops   |

Standby has not been verified on the Mini, so its thing has no `power` channel.
On the Plus, standby ends the current playback, and `ON` does not resume it.
The Plus may wake up again by itself, for example if it was streaming or a TV is connected.
Do not switch `power` several times in quick succession, as the soundbar may then stop responding to power commands until it is unplugged.
If you replace the soundbar with another model, create a new thing for it.

The Max shows half of the volume on its display: a `volume` of 50 % is shown as 25.

On the Plus and the Mini, AirPlay and Google Cast are shown as the current input while they play.
They are not offered for selection, as they can only be started from the sending device.

During AirPlay, the `control` channel may have no effect, because the soundbar accepts the commands but does not necessarily pass them on to the sending device.
A `volume` set through openHAB changes the volume of the soundbar, but may not be shown on the sending device.
Control playback on the sending device instead, or use `mute` to silence the soundbar.

The thing reads the inputs when it goes online.
If you rename an input in the AMBEO app, disable and enable the thing to read the new names.

## Full Example

### Thing Configuration

```java
Thing ambeo:soundbar:livingroom "Living Room Soundbar" [ hostname="192.168.1.50" ]
```

### Item Configuration

```java
Switch LivingRoom_Soundbar_Power   "Power"   { channel="ambeo:soundbar:livingroom:power" }
Dimmer LivingRoom_Soundbar_Volume  "Volume"  { channel="ambeo:soundbar:livingroom:volume" }
Switch LivingRoom_Soundbar_Mute    "Mute"    { channel="ambeo:soundbar:livingroom:mute" }
String LivingRoom_Soundbar_Source  "Input"   { channel="ambeo:soundbar:livingroom:source" }
Player LivingRoom_Soundbar_Control "Control" { channel="ambeo:soundbar:livingroom:control" }
```

### Sitemap Configuration

```perl
sitemap ambeo label="Soundbar" {
    Switch    item=LivingRoom_Soundbar_Power
    Slider    item=LivingRoom_Soundbar_Volume
    Switch    item=LivingRoom_Soundbar_Mute
    Selection item=LivingRoom_Soundbar_Source
    Default   item=LivingRoom_Soundbar_Control
}
```
