# hueSync Binding

<!-- markdownlint-disable MD033 -->
This binding integrates the [Play HDMI Sync Box](https://www.philips-hue.com/en-us/p/hue-philips-hue-play-hdmi-sync-box/046677579753) into openHAB.
The integration happens directly through the Hue [HDMI Sync Box API](https://developers.meethue.com/develop/hue-entertainment/hue-hdmi-sync-box-api/).

- [hueSync Binding](#huesync-binding)
  - [Supported Things](#supported-things)
  - [Discovery](#discovery)
  - [Configuration](#configuration)
    - [Thing(s)](#things)
  - [Channels](#channels)
    - [Device Information](#device-information)
    - [Firmware Information](#firmware-information)
    - [HDMI connections \[in|out\]](#hdmi-connections-inout)
    - [Commands](#commands)
  - [Example Configuration](#example-configuration)
    - [huesyncbox.things](#huesyncboxthings)
    - [huesyncbox.items](#huesyncboxitems)
    - [example.sitemap](#examplesitemap)

## Supported Things

This binding provides only one Thing type: **`box`**.
Each Thing will represent a Hue Play HDMI sync box.

## Discovery

The binding supports auto discovery using [mDNS](https://en.wikipedia.org/wiki/Multicast_DNS) to find devices in the local network.

Make sure the device is connected to the network (the LED on the Sync Box is white or red).
If the LED is blinking blue, you need to setup the device using the official [Hue Sync App](https://www.philips-hue.com/en-in/explore-hue/propositions/entertainment/hue-sync).

If the device is not discovered you can check if it is properly configured and discoverable:

<p>
  <details>
    <summary><b>Linux</b> (Ubuntu based distributions)</summary>

  ```bash
  $ avahi-browse --resolve _huesync._tcp 
  + wlp0s20f3 IPv4 HueSyncBox-XXXXXXXXXXX                       _huesync._tcp        local
  = wlp0s20f3 IPv4 HueSyncBox-XXXXXXXXXXX                       _huesync._tcp        local
    hostname = [XXXXXXXXXXX.local]
    address = [192.168.0.12]
    port = [443]
    txt = ["name=Sync Box" "devicetype=HSB1" "uniqueid=XXXXXXXXXXX" "path=/api"]
  ```

  </details>
</p>

mDNS uses link-local multicast addresses; its scope is limited to a single physical or logical LAN ([Layer 3](https://en.wikipedia.org/wiki/OSI_model#Layer_3:_Network_layer")).
If your device is not automatically discovered, create a Thing and manually configure the "host" parameter.

To communicate with the sync box, you need to couple the Thing with the hardware (registration).
The Thing will start this process automatically.
To complete the registration, simply press the "coupling" button on the sync box for 3 seconds:

![Device Registration](doc/device_registration.png)

For special use cases it is possible to configure the id and token manually in the **advanced configuration** settings section.

## Configuration

### Thing(s)

| Name                 | Type    | Description                       | Default | Required | Advanced |
| -------------------- | ------- | --------------------------------- | ------- | -------- | -------- |
| host                 | text    | IP address of the device          | N/A     | yes      | no       |
| port                 | integer | Port of the HDMI Sync Box.        | 443     | yes      | yes      |
| registrationId       | text    | Application Registration Id       | N/A     | no       | yes      |
| apiAccessToken       | text    | API Access Token                  | N/A     | no       | yes      |
| statusUpdateInterval | integer | Status Update Interval in seconds | 10      | yes      | yes      |

## Channels

### Device Information

Read-only information about the Hue Sync Box.

| Channel        | Type                 | Read/Write | Description                              |
| -------------- | -------------------- | ---------- | ---------------------------------------- |
| name           | String               | R          | Device name                              |
| type           | String               | R          | Device type                              |
| uniqueid       | String               | R          | Unique device ID                         |
| apilevel       | String               | R          | Supported Hue Sync Box API level         |
| wifistate      | String               | R          | WiFi connection state                    |
| wifi-strength  | Number:Dimensionless | R          | WiFi signal strength, from 0 to 4        |
| ipaddress      | String               | R          | IPv4 address of the device               |

### Firmware Information

Information about the installed device firmware and available updates.

| Channel            | Type   | Read/Write | Description                       |
| ------------------ | ------ | ---------- | --------------------------------- |
| firmware           | String | R          | Installed firmware version        |
| available-firmware | String | R          | Latest available firmware version |

### HDMI connections [in\|out]

Information about an HDMI input connection.

| Channel | Type   | Read/Write | Description                                                                                                                                                                                                                                                                                                                                                                                                            |
| ------- | ------ | ---------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| type    | String | R          | <details><summary>Friendly Type</summary><ul><li>generic</li><li>video</li><li>game</li><li>music</li><li>xbox</li><li>playstation</li><li>nintendoswitch</li><li>phone</li><li>desktop</li><li>laptop</li><li>appletv</li><li>roku</li><li>shield</li><li>chromecast</li><li>firetv</li><li>diskplayer</li><li>settopbox</li><li>satellite</li><li>avreceiver</li><li>soundbar</li><li>hdmiswitch</li></ul></details> |
| status  | String | R          | <details><summary>Device connection status</summary><ul><li>unplugged</li><li>plugged</li><li>linked</li><li>unknown</li></ul></details>                                                                                                                                                                                                                                                                               |
| name    | String | R          | Friendly Name                                                                                                                                                                                                                                                                                                                                                                                                          |
| mode    | String | R          | <details><summary>Mode</summary><ul><li>video</li><li>game</li><li>music</li><li>powersave</li><li>passthrough</li></ul></details>                                                                                                                                                                                                                                                                                     |

### Commands

| Channel                  | Type                 | Read/Write | Description                                                                                                                                                                                                                                                                                                           |
| ------------------------ | -------------------- | ---------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| mode                     | String               | R/W        | <details><summary>Hue Sync operation mode</summary><ul><li>video</li><li>game</li><li>music</li><li>powersave</li><li>passthrough</li><li>ambient</li></ul></details>                                                                                                                                                 |
| hdmi-source              | String               | R/W        | <details><summary>Source</summary><ul><li>input1</li><li>input2</li><li>input3</li><li>input4</li></ul></details>                                                                                                                                                                                                     |
| sync-active              | Switch               | R/W        | <details><summary>Synchronization</summary><p><b>OFF</b> in case of powersave or passthrough mode, and <b>ON</b> in case of video, game, music or ambient mode. When changed from OFF to ON, it starts syncing in the last used mode. When changed from ON to OFF, it sets passthrough mode.</p></details>                 |
| hdmi-active              | Switch               | R/W        | <details><summary>HDMI connection</summary><p><b>OFF</b> in case of powersave mode and <b>ON</b> in case of passthrough, video, game, music or ambient mode. When changed from OFF to ON, it sets passthrough mode. When changed from ON to OFF, it sets powersave mode.</p></details>                                                   |
| power                    | Switch               | R/W        | Controls the Sync Box between passthrough and powersave mode.                                                                                                                                                                                                                                                         |
| brightness               | Number:Dimensionless | R/W        | <details><summary>Brightness</summary><p><ul><li>0 = maximum reduction</li><li>100 = no reduction or boost</li><li>200 = maximum boost</li></ul></p></details>                                                                                                                                                       |
| brightness-dimmer        | Dimmer               | R/W        | Brightness from 0 to 100 percent. This maps to the API range 0 to 200 and is also used as the ON/OFF representation of synchronization.                                                                                                                                                                               |
| intensity                | String               | R/W        | General synchronization intensity: subtle, moderate, high or intense.                                                                                                                                                                                                                                                 |
| music-intensity          | String               | R/W        | Music synchronization intensity: subtle, moderate, high or intense.                                                                                                                                                                                                                                                   |
| music-palette            | String               | R/W        | Music color palette: happyEnergetic, happyCalm, melancholicCalm, melancholicEnergetic or neutral.                                                                                                                                                                                                                    |
| game-intensity           | String               | R/W        | Game synchronization intensity: subtle, moderate, high or intense.                                                                                                                                                                                                                                                    |
| game-backgroundlighting  | Switch               | R/W        | Enables or disables background lighting in game mode.                                                                                                                                                                                                                                                                 |
| video-intensity          | String               | R/W        | Video synchronization intensity: subtle, moderate, high or intense.                                                                                                                                                                                                                                                  |
| video-backgroundlighting | Switch               | R/W        | Enables or disables background lighting in video mode.                                                                                                                                                                                                                                                                |

The `brightness-dimmer` channel accepts percentage and `ON`/`OFF` commands; relative `INCREASE` and `DECREASE` commands are not supported.

The general `intensity` channel reports the last command successfully sent by this binding, not a value read from the Sync Box. Its state is `UNDEF` until a command succeeds and after the Thing is initialized again. Changes made outside the binding are not reflected in this channel.

## Example Configuration

### huesyncbox.things

```java
Thing huesync:box:LivingRoom "Philips Hue HDMI Sync Box, LivingRoom" [
     host="192.168.2.115",
     httpPollingInterval=60,
     apiAccessToken="yourTokenGoesHere=",
     registrationId="8",
     port=443,
     statusUpdateInterval=10
]
```

### huesyncbox.items

Both item and sitemap configuration example use the `iconify` support for the `firmware` as well as `input1` and `input2`.
Those icons loaded if needed from the internet and not suited for a pure offline setup.
The other items use the `classic` icons.
Read the documentation about the offline provider for `iconify` icons, or use the `classic` icons bundled with openHAB.

```java
// Firmware
Group     firmware                         "Firmware Information"    <iconify:mdi:info>
String    firmware_version                 "Current Firmware"        <iconify:mdi:text>          (firmware)    {channel="huesync:box:LivingRoom:device-firmware#firmware"}
String    latest_firmware_version          "Latest Firmware"         <iconify:mdi:text>          (firmware)    {channel="huesync:box:LivingRoom:device-firmware#available-firmware"}

//HDMI Input 1
Group     hdmi_in1                         "HDMI 1"                  <iconify:mdi:hdmi-port>
String    friendly_name_input1             "Friendly Name"           <iconify:mdi:text>          (hdmi_in1)    {channel="huesync:box:LivingRoom:device-hdmi-in-1#name"}
String    friendly_type_input1             "Friendly Type"           <iconify:mdi:devices>       (hdmi_in1)    {channel="huesync:box:LivingRoom:device-hdmi-in-1#type"}
String    hdmi_connection_status_input1    "Connection Status"       <iconify:mdi:connection>    (hdmi_in1)    {channel="huesync:box:LivingRoom:device-hdmi-in-1#status"}
String    last_sync_mode_input1            "Last Sync Mode "         <iconify:mdi:multimedia>    (hdmi_in1)    {channel="huesync:box:LivingRoom:device-hdmi-in-1#mode"}

//HDMI Input 2
Group     hdmi_in2
String    friendly_name_input2             "Friendly Name"                                                     {channel="huesync:box:LivingRoom:device-hdmi-in-2#name"}
String    friendly_type_input2             "Friendly Type"                                                     {channel="huesync:box:LivingRoom:device-hdmi-in-2#type"}
String    hdmi_connection_status_input2    "Connection Status"                                                 {channel="huesync:box:LivingRoom:device-hdmi-in-2#status"}
String    last_sync_mode_input2            "Last Sync Mode"                                                    {channel="huesync:box:LivingRoom:device-hdmi-in-2#mode"}

//HDMI Input 3
String    friendly_name_input3             "Friendly Name"           <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-in-3#name"}
String    friendly_type_input3             "Friendly Type"           <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-in-3#type"}
String    hdmi_connection_status_input3    "Connection Status"       <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-in-3#status"}
String    last_sync_mode_input3            "Last Sync Mode"          <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-in-3#mode"}

//HDMI Input 4
String    friendly_name_input4             "Friendly Name"           <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-in-4#name"}
String    friendly_type_input4             "Friendly Type"           <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-in-4#type"}
String    hdmi_connection_status_input4    "Connection Status"       <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-in-4#status"}
String    last_sync_mode_input4            "Last Sync Mode"          <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-in-4#mode"}


//HDMI output
String    friendly_name_output             "Friendly Name"           <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-out#name"}
String    friendly_type_output             "Friendly Type"           <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-out#type"}
String    hdmi_connection_status_output    "Connection Status"       <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-out#status"}
String    last_sync_mode_output            "Last Sync Mode"          <text>                                    {channel="huesync:box:LivingRoom:device-hdmi-out#mode"}

// Device information
String    hue_sync_name                    "Name"                    <text>                                    {channel="huesync:box:LivingRoom:device-information#name"}
String    hue_sync_type                    "Type"                    <text>                                    {channel="huesync:box:LivingRoom:device-information#type"}
String    hue_sync_unique_id               "Unique ID"               <text>                                    {channel="huesync:box:LivingRoom:device-information#uniqueid"}
String    hue_sync_api_level               "API Level"               <text>                                    {channel="huesync:box:LivingRoom:device-information#apilevel"}
String                 hue_sync_wifi_state              "WiFi State"              <text>                                    {channel="huesync:box:LivingRoom:device-information#wifistate"}
Number:Dimensionless   hue_sync_wifi_strength           "WiFi Strength"           <qualityofservice>                        {channel="huesync:box:LivingRoom:device-information#wifi-strength"}
String                 hue_sync_ip_address              "IP Address"             <text>                                    {channel="huesync:box:LivingRoom:device-information#ipaddress"}

// Commands
String    huesync_mode                     "Mode"                    <text>                                  {channel="huesync:box:LivingRoom:device-commands#mode"}
Switch    sync_active                      "Sync active"             <switch>                                  {channel="huesync:box:LivingRoom:device-commands#sync-active"}
Switch    hdmi_active                      "HDMI active"             <switch>                                  {channel="huesync:box:LivingRoom:device-commands#hdmi-active"}
String    hdmi_source                      "HDMI Source"             <text>                                    {channel="huesync:box:LivingRoom:device-commands#hdmi-source"}
Switch    huesync_power                    "Power"                   <switch>                                  {channel="huesync:box:LivingRoom:device-commands#power"}
Number:Dimensionless   huesync_brightness               "Brightness"              <slider>                                  {channel="huesync:box:LivingRoom:device-commands#brightness"}
Dimmer                 huesync_brightness_dimmer        "Brightness Dimmer"       <slider>                                  {channel="huesync:box:LivingRoom:device-commands#brightness-dimmer"}
String    huesync_intensity                "Intensity"               <text>                                    {channel="huesync:box:LivingRoom:device-commands#intensity"}
String    huesync_music_intensity          "Music Intensity"         <text>                                    {channel="huesync:box:LivingRoom:device-commands#music-intensity"}
String    huesync_music_palette            "Music Palette"           <text>                                    {channel="huesync:box:LivingRoom:device-commands#music-palette"}
Switch    huesync_game_background          "Game Background"         <switch>                                  {channel="huesync:box:LivingRoom:device-commands#game-backgroundlighting"}
String    huesync_game_intensity           "Game Intensity"          <text>                                    {channel="huesync:box:LivingRoom:device-commands#game-intensity"}
Switch    huesync_video_background         "Video Background"        <switch>                                  {channel="huesync:box:LivingRoom:device-commands#video-backgroundlighting"}
String    huesync_video_intensity          "Video Intensity"         <text>                                    {channel="huesync:box:LivingRoom:device-commands#video-intensity"}

```

### example.sitemap

```java
sitemap demo label="Hue Sync Box" {
 Frame {
  Group item=firmware
 }
 Frame label="Commands" icon=settings {
  Text item=huesync_mode
  Switch item=hdmi_active
  Switch item=sync_active
  Text item=hdmi_source
  Text item=huesync_intensity
  Text item=huesync_music_intensity
  Text item=huesync_music_palette
  Text item=huesync_game_intensity
  Text item=huesync_video_intensity
  Slider item=huesync_brightness minValue=0 maxValue=200 step=10
  Slider item=huesync_brightness_dimmer minValue=0 maxValue=100 step=1
 }
 Frame label="HDMI Inputs 1 & 2" icon="iconify:mdi:hdmi-port" {
  Default item=hdmi_in1

  Group item=hdmi_in2 label="HDMI 2" icon="iconify:mdi:hdmi-port" {
   Text item=friendly_name_input2 icon="iconify:mdi:text"
   Text item=friendly_type_input2 icon="iconify:mdi:devices"
   Text item=hdmi_connection_status_input2 icon="iconify:mdi:connection"
   Text item=last_sync_mode_input2 icon="iconify:mdi:multimedia"
  }
 }        
 Frame label="HDMI 3" icon=player {
  Text item=friendly_name_input3
  Text item=friendly_type_input3
  Text item=hdmi_connection_status_input3
  Text item=last_sync_mode_input3
 } 
 Frame label="HDMI 4" icon=player {
  Text item=friendly_name_input4            
  Text item=friendly_type_input4            
  Text item=hdmi_connection_status_input4   
  Text item=last_sync_mode_input4
 }
```
