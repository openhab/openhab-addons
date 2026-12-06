# NAD Binding

This binding controls NAD surround sound receivers and the NAD C 427 tuner.
It connects over the network with the NAD control protocol, which NAD documents for its Ethernet and RS-232 ports.
Receivers with an Ethernet port are connected directly.
Models with only an RS-232 port are connected through a serial to Ethernet converter, such as the USR IOT USR-TCP232-302 or a Global Caché iTach IP2SL.

## Supported Things

| Thing type | Device                        | Connection         | Zones | Tuner | Tested |
| ---------- | ----------------------------- | ------------------ | ----- | ----- | ------ |
| `t187`     | T 187 surround sound preamp   | Ethernet           | 4     | No    | No     |
| `t765`     | T 765 surround sound receiver | RS-232 (converter) | 4     | Yes   | No     |
| `t775`     | T 775 surround sound receiver | RS-232 (converter) | 4     | Yes   | No     |
| `t777`     | T 777 surround sound receiver | Ethernet           | 4     | Yes   | No     |
| `t778`     | T 778 surround sound receiver | Ethernet           | 2     | No    | Yes    |
| `t785`     | T 785 surround sound receiver | RS-232 (converter) | 4     | Yes   | No     |
| `t787`     | T 787 surround sound receiver | Ethernet           | 4     | Yes   | Yes    |
| `c427`     | C 427 AM/FM stereo tuner      | RS-232 (converter) | 1     | Yes   | Yes    |
| `avr`      | Other NAD receivers           | Ethernet or RS-232 | 4     | Yes   | No     |

The `avr` thing type is for NAD models without their own thing type that use the same control protocol.

## Discovery

Receivers with an Ethernet port are discovered automatically.
They announce a telnet service over mDNS, and the binding adds each one to the Inbox with its model, serial number and IP address.
For a known model, the zone count and tuner setting are filled in.

Devices connected through a serial to Ethernet converter cannot be discovered.
Add them manually.

## Thing Configuration

| Parameter             | Type    | Description                                                                                     | Default | Required | Advanced |
| --------------------- | ------- | ----------------------------------------------------------------------------------------------- | ------- | -------- | -------- |
| `ipAddress`           | text    | IP address of the receiver, or of the serial to Ethernet converter it is connected to           |         | Yes      | No       |
| `telnetPort`          | integer | TCP port of the receiver or converter                                                           | 23      | No       | Yes      |
| `zoneCount`           | integer | Number of zones to show channels for, including the main zone, from 1 to the zones of the model | 1       | No       | No       |
| `enableTunerSupport`  | boolean | Read and control the built-in tuner                                                             | false   | No       | No       |
| `refreshInterval`     | integer | Seconds between full refreshes of all channels, 0 to refresh only after connecting              | 0       | No       | Yes      |
| `enablePresetNames`   | boolean | Show the tuner preset names from the preset names file                                          | false   | No       | Yes      |
| `presetNamesFilePath` | text    | Path of the preset names file, absolute or relative to the openHAB configuration folder         |         | No       | Yes      |

The receiver reports every change by itself, so `refreshInterval` is rarely needed.
If you set it, use 60 seconds or more.

After connecting, the binding asks the device for its model.
A thing of a specific model, such as `t778`, stays OFFLINE with a configuration error if a different model answers at its address, and sends it nothing.

### Tuner Preset Names

The NAD control protocol can recall a preset by its number, but cannot read what the preset is.
To see a station name instead of a number, list the presets in an XML file:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<tunerPresets>
    <preset id="01">
        <band>FM</band>
        <frequency>105.70</frequency>
        <name>WAPL</name>
    </preset>
    <preset id="02">
        <band>AM</band>
        <frequency>1150</frequency>
        <name>WHBY</name>
    </preset>
</tunerPresets>
```

| Element     | Content                                     |
| ----------- | ------------------------------------------- |
| `id`        | Preset number with two digits, `01` to `40` |
| `band`      | `FM`, `AM`, `XM` or `DAB`                   |
| `frequency` | Frequency, or channel number on XM          |
| `name`      | Station name, up to 20 characters           |

A [template](doc/Preset_Names.xml) and an [XML schema](doc/NAD_Preset_Names.xsd) are available to check the file in an XML editor.

Save the file, for example as `scripts/Preset_Names.xml` in the openHAB configuration folder (`/etc/openhab/scripts/Preset_Names.xml` on Linux).
Then turn on `enablePresetNames` and set `presetNamesFilePath` to the file.
The file is read when the thing starts.
If it is missing or not valid, the thing stays OFFLINE with a configuration error that names the problem.

## Channels

Channels marked as advanced are shown in the UI when _Show advanced_ is selected.

### Main Zone (`zone1`) of the Receivers

| Channel          | Type                 | Read/Write | Description                                                                                              | Advanced |
| ---------------- | -------------------- | ---------- | -------------------------------------------------------------------------------------------------------- | -------- |
| `power`          | Switch               | RW         | Power of the zone                                                                                        | No       |
| `source`         | String               | RW         | Input number, `1` to the number of inputs of the model; the options show the input names of the receiver | No       |
| `volume`         | Dimmer               | RW         | Volume in percent of the range from -99 dB to +19 dB                                                     | No       |
| `volume-db`      | Number:Dimensionless | RW         | Volume in dB, from -99 dB to +19 dB                                                                      | No       |
| `mute`           | Switch               | RW         | Mute                                                                                                     | No       |
| `listening-mode` | String               | RW         | Surround mode                                                                                            | Yes      |
| `sleep`          | Number:Time          | RW         | Time until the sleep timer switches the receiver off, up to 90 min, 0 for off                            | No       |

### Zones 2 to 4 (`zone2`, `zone3`, `zone4`) of the Receivers

| Channel           | Type                 | Read/Write | Description                                                                                                                                                          | Advanced |
| ----------------- | -------------------- | ---------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------- |
| `power`           | Switch               | RW         | Power of the zone                                                                                                                                                    | No       |
| `source`          | String               | RW         | Input number, as in the main zone, plus `Local`, the input after the last one (`10` on the T 778, `11` on the other models), which plays the source of the main zone | No       |
| `volume`          | Dimmer               | RW         | Volume in percent of the range from -99 dB to +19 dB                                                                                                                 | No       |
| `volume-db`       | Number:Dimensionless | RW         | Volume in dB, from -99 dB to +19 dB                                                                                                                                  | No       |
| `mute`            | Switch               | RW         | Mute                                                                                                                                                                 | No       |
| `volume-control`  | String               | RW         | `Variable` or `Fixed` volume                                                                                                                                         | Yes      |
| `volume-fixed`    | Dimmer               | RW         | Volume while volume control is `Fixed`, in percent                                                                                                                   | Yes      |
| `volume-fixed-db` | Number:Dimensionless | RW         | Volume while volume control is `Fixed`, in dB                                                                                                                        | Yes      |

Zones above `zoneCount` have no channels.

### Tuner (`tuner`) of the Receivers

These channels are updated when `enableTunerSupport` is on.

| Channel            | Type             | Read/Write | Description                                                                | Advanced |
| ------------------ | ---------------- | ---------- | -------------------------------------------------------------------------- | -------- |
| `band`             | String           | RW         | Band: `FM`, `AM`, `XM` or `DAB`                                            | No       |
| `am-frequency`     | Number:Frequency | RW         | AM frequency, in kHz by default                                            | No       |
| `fm-frequency`     | Number:Frequency | RW         | FM frequency, in MHz by default                                            | No       |
| `fm-mute`          | Switch           | RW         | Mutes weak FM stations while searching                                     | No       |
| `preset`           | String           | RW         | Recalls a preset, `1` to `40`, shown with the preset names if set          | No       |
| `preset-detail`    | String           | R          | Band, frequency and name of the current preset, from the preset names file | No       |
| `fm-rds-name`      | String           | R          | Name the FM station sends by RDS                                           | No       |
| `fm-rds-text`      | String           | R          | Text the FM station sends by RDS, such as the song playing                 | No       |
| `xm-channel`       | Number           | RW         | XM channel number, `0` to `255`                                            | Yes      |
| `xm-channel-name`  | String           | R          | Name of the XM channel                                                     | Yes      |
| `xm-artist`        | String           | R          | Artist playing on XM                                                       | Yes      |
| `xm-song-title`    | String           | R          | Song playing on XM                                                         | Yes      |
| `dab-service-name` | String           | R          | Name of the DAB station                                                    | Yes      |
| `dab-dls-text`     | String           | R          | Text the DAB station sends, such as the song playing                       | Yes      |

XM and DAB need a receiver with the XM or DAB option.
The NAD control protocol can only read DAB stations; use presets to change them.
While a zone is on, the binding asks for the RDS, XM or DAB text of the current band every few seconds, whichever input the zone plays: the protocol cannot tell which input is the tuner.

### C 427 Tuner

| Group   | Channel         | Type             | Read/Write | Description                                                                |
| ------- | --------------- | ---------------- | ---------- | -------------------------------------------------------------------------- |
| `zone1` | `power`         | Switch           | RW         | Power of the tuner                                                         |
| `zone1` | `model`         | String           | R          | Model reported by the tuner                                                |
| `zone1` | `sleep`         | Number:Time      | RW         | Time until the sleep timer switches the tuner off, up to 90 min, 0 for off |
| `tuner` | `band`          | String           | RW         | Band: `FM` or `AM`                                                         |
| `tuner` | `am-frequency`  | Number:Frequency | RW         | AM frequency, in kHz by default                                            |
| `tuner` | `fm-frequency`  | Number:Frequency | RW         | FM frequency, in MHz by default                                            |
| `tuner` | `fm-mute`       | Switch           | RW         | Mutes weak FM stations while searching                                     |
| `tuner` | `fm-blend`      | Switch           | RW         | Reduces noise on weak FM stations while keeping some stereo                |
| `tuner` | `preset`        | String           | RW         | Recalls a preset, `1` to `40`                                              |
| `tuner` | `preset-detail` | String           | R          | Band, frequency and name of the current preset                             |
| `tuner` | `fm-rds-name`   | String           | R          | Name the FM station sends by RDS                                           |
| `tuner` | `fm-rds-text`   | String           | R          | Text the FM station sends by RDS                                           |

## Full Example

### `nad.things`

```java
Thing nadavr:t787:livingroom "NAD T 787" [ ipAddress="192.168.0.144", zoneCount=2, enableTunerSupport=true, enablePresetNames=true, presetNamesFilePath="scripts/Preset_Names.xml" ]
Thing nadavr:c427:kitchen "NAD C 427" [ ipAddress="192.168.0.145", enableTunerSupport=true ]
```

### `nad.items`

```java
Group  gNadT787         "NAD T 787"             <receiver>         ["Receiver"]

Switch NAD_Main_Power   "Main Power"            <switch>           (gNadT787) ["Control", "Power"]       { channel="nadavr:t787:livingroom:zone1#power" }
String NAD_Main_Source  "Main Source [%s]"      <player>           (gNadT787) ["Control", "Mode"]        { channel="nadavr:t787:livingroom:zone1#source" }
Dimmer NAD_Main_Volume  "Main Volume [%d %%]"   <soundvolume>      (gNadT787) ["Control", "SoundVolume"] { channel="nadavr:t787:livingroom:zone1#volume" }
Switch NAD_Main_Mute    "Main Mute"             <soundvolume_mute> (gNadT787) ["Switch", "SoundVolume"]  { channel="nadavr:t787:livingroom:zone1#mute" }
Switch NAD_Zone2_Power  "Zone 2 Power"          <switch>           (gNadT787) ["Control", "Power"]       { channel="nadavr:t787:livingroom:zone2#power" }
String NAD_Zone2_Source "Zone 2 Source [%s]"    <player>           (gNadT787) ["Control", "Mode"]        { channel="nadavr:t787:livingroom:zone2#source" }
Dimmer NAD_Zone2_Volume "Zone 2 Volume [%d %%]" <soundvolume>      (gNadT787) ["Control", "SoundVolume"] { channel="nadavr:t787:livingroom:zone2#volume" }
String NAD_Tuner_Band   "Band [%s]"                                (gNadT787) ["Control", "Mode"]        { channel="nadavr:t787:livingroom:tuner#band" }
String NAD_Tuner_Preset "Preset [%s]"                              (gNadT787) ["Control", "Channel"]     { channel="nadavr:t787:livingroom:tuner#preset" }
String NAD_Tuner_Rds    "RDS Text [%s]"         <text>             (gNadT787) ["Status", "Info"]         { channel="nadavr:t787:livingroom:tuner#fm-rds-text" }
```

### `nad.sitemap`

```perl
sitemap nad label="NAD" {
    Frame label="Main Zone" {
        Switch    item=NAD_Main_Power
        Selection item=NAD_Main_Source visibility=[NAD_Main_Power==ON]
        Slider    item=NAD_Main_Volume visibility=[NAD_Main_Power==ON]
        Switch    item=NAD_Main_Mute   visibility=[NAD_Main_Power==ON]
    }
    Frame label="Zone 2" {
        Switch    item=NAD_Zone2_Power
        Selection item=NAD_Zone2_Source visibility=[NAD_Zone2_Power==ON]
        Slider    item=NAD_Zone2_Volume visibility=[NAD_Zone2_Power==ON]
    }
    Frame label="Tuner" {
        Switch    item=NAD_Tuner_Band mappings=[AM="AM", FM="FM"]
        Selection item=NAD_Tuner_Preset
        Text      item=NAD_Tuner_Rds  visibility=[NAD_Main_Power==ON AND NAD_Tuner_Band=="FM"]
    }
}
```

## Notes

- Input names set on the receiver, in its setup menu or with the NAD app, are shown as the options of the `source` channels.
  The state of a `source` channel is the input number, so rules compare and send numbers, such as `"3"`.
- An RS-232 device needs a straight-through serial connection.
  Some converters, such as the USR-TCP232-302, have a built-in null modem; use a null modem cable with them, which cancels it out.
- The NAD T 777 v3 has no XM or DAB tuner.
- The binding checks that the device replies.
  If it is silent for 25 seconds, the thing goes OFFLINE and the binding reconnects every 10 seconds.
  A device in standby still replies, so it stays ONLINE with power OFF.

## Upgrading from 5.2 and Earlier

Version 5.3 renames the thing types and channels to the ids openHAB uses for its add-ons: lower case, with words split by hyphens.
openHAB cannot carry Things and Items over to new ids, so recreate them:

1. Note the IP address, zone count, tuner and preset settings of each NAD Thing.
1. Delete the NAD Things. Their Items stay, but lose their links.
1. Remove the old `org.openhab.binding.nadavr` jar from the `addons` folder, or uninstall the marketplace version, and install the new version.
1. Add the receivers again from the Inbox, or create them with the settings you noted.
   The binding now checks the model of the device, so a receiver that used the thing type of another model, for example a T 758 set up as a `T765`, must use the generic `avr` thing type.
1. Link the Items again, or update the channel ids in `.items` files with the tables below.

The preset names file keeps working as it is.

### Thing Types

| Before           | Now    |
| ---------------- | ------ |
| `T187`           | `t187` |
| `T765`           | `t765` |
| `T775`           | `t775` |
| `T777`           | `t777` |
| `T778`           | `t778` |
| `T785`           | `t785` |
| `T787`           | `t787` |
| `C427`           | `c427` |
| `nadAvr`         | `avr`  |
| `nadUnsupported` | `avr`  |

A Thing UID changes the same way, for example `nadavr:T778:824f2cea` becomes `nadavr:t778:824f2cea`.

### Channels

The channel groups keep their ids: `zone1` to `zone4` and `tuner`.

| Before           | Now                |
| ---------------- | ------------------ |
| `volumeDB`       | `volume-db`        |
| `listeningMode`  | `listening-mode`   |
| `volumeFixed`    | `volume-fixed`     |
| `volumeFixedDB`  | `volume-fixed-db`  |
| `volumeControl`  | `volume-control`   |
| `amFrequency`    | `am-frequency`     |
| `fmFrequency`    | `fm-frequency`     |
| `fmMute`         | `fm-mute`          |
| `fmBlend`        | `fm-blend`         |
| `presetDetail`   | `preset-detail`    |
| `fmRdsName`      | `fm-rds-name`      |
| `fmRdsText`      | `fm-rds-text`      |
| `xmChannel`      | `xm-channel`       |
| `xmChannelName`  | `xm-channel-name`  |
| `xmName`         | `xm-artist`        |
| `xmSongTitle`    | `xm-song-title`    |
| `dabServiceName` | `dab-service-name` |
| `dabDlsText`     | `dab-dls-text`     |

These channels keep their ids: `power`, `source`, `volume`, `mute`, `sleep`, `model`, `band` and `preset`.

Some channels also changed their item type or state:

| Channel                        | Before                      | Now                                                     |
| ------------------------------ | --------------------------- | ------------------------------------------------------- |
| `source`                       | Input name, such as `Tuner` | Input number, such as `3`; the name is the option label |
| `volume-db`, `volume-fixed-db` | Number                      | Number:Dimensionless, in dB                             |
| `am-frequency`, `fm-frequency` | Number                      | Number:Frequency, in kHz and MHz                        |
| `sleep`                        | Dimmer                      | Number:Time, in minutes                                 |
| `xm-channel`                   | String                      | Number                                                  |

## Reference Documentation

- [NAD control protocol documentation](https://nadelectronics.com/software/#Protocol) on the NAD website
- [Archived copies](https://github.com/dschoepel/openhab-binding-nadavr/tree/v5.2.1/doc) of the protocol specification and the command lists of the supported models
