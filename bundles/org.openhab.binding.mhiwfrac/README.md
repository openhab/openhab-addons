# MHI WF-RAC Binding

This binding controls Mitsubishi Heavy Industries air conditioners with the WF-RAC Wi-Fi module (the module used by the Smart M-Air app).
It talks to the modules directly in the local network: no cloud account, no MQTT broker and no extra container are needed.

The binding supports the module's account management V1 and V2 and modules that accept no account at all; the right one is chosen per unit from its firmware.
It can be used alongside the Smart M-Air app.

## Supported Things

| Thing type | Description |
|---|---|
| `aircon` | One indoor unit with a WF-RAC module. |

### Tested Devices

The binding has been tested with these units, all with module firmware `WF-RAC-HTTPS` 033/222 (account management V2):

| Indoor units | Outdoor units |
|---|---|
| 3 × SRK20ZS-WF, 1 × SRK25ZS-WF | 2 × SCM40ZS-W (multi-split) |

These units report the model ID `1`.
Other units with a WF-RAC module are expected to work as well, but have not been tested.

## Discovery

The modules announce themselves by mDNS (`_beaver._tcp.local.`) and appear in the inbox as `WF-RAC Air Conditioner (<MAC address>)`; add them.
The thing ID is the module's MAC address.
When a module comes back with a new IP address, the `host` of its thing is updated automatically.

mDNS only reaches modules in openHAB's own network.
Units in another network are not discovered: add them manually with their IP address (`host`).

## Thing Configuration

### `aircon` Thing Configuration

| Name | Type | Description | Default | Required | Advanced |
|---|---|---|---|---|---|
| `host` | text | IP address of the module; filled in by discovery. | N/A | yes | no |
| `port` | integer | Port of the module. | 51443 | no | yes |
| `refreshInterval` | integer | How often the unit is updated, in seconds (min. 10). | 30 | no | no |
| `timeout` | integer | How long to wait for the unit's answer, in seconds (2 to 60). After 3 missed updates the unit goes OFFLINE. | 10 | no | yes |
| `operatorId` | text | Name the binding registers under on modules with account management V1. Leave empty. | N/A | no | yes |

The binding keeps the registration data of each unit (operator ID, account management, firmware) in openHAB's storage, not in the thing.

## Channels

| Channel | Type | Read/Write | Description |
|---|---|---|---|
| `power` | Switch | RW | Unit on or off |
| `hvac-mode` | String | RW | `off`, `auto`, `cool`, `heat`, `dry`, `fan_only`. Also switches the unit on or off. |
| `mode` | String | RW | `auto`, `cool`, `heat`, `dry`, `fan_only`. Mode only, power unchanged; for use together with `power` (advanced). |
| `target-temperature` | Number:Temperature | RW | Setpoint, 18 to 30 °C in steps of 0.5 |
| `fan` | String | RW | `auto`, `quiet`, `low`, `medium`, `high` |
| `vane-vertical` | String | RW | `auto`, `high`, `up_mid`, `middle`, `down_mid` |
| `vane-horizontal` | String | RW | `auto`, `left`, `left_mid`, `center`, `right_mid`, `right`, `wide`, `spot` |
| `auto-3d` | Switch | RW | 3D auto airflow |
| `indoor-temperature` | Number:Temperature | R | Temperature at the sensor in the unit's housing |
| `outdoor-temperature` | Number:Temperature | R | Outdoor temperature |
| `energy-run` | Number:Energy | R | Energy used since the unit was last switched on (advanced) |
| `error-code` | String | R | `00` = no error, otherwise `E…` or `M…` |

Commands sent within 300 ms are combined into one write to the unit.
For troubleshooting, set the logger `org.openhab.binding.mhiwfrac` to `TRACE`: every update is then logged with the module's answer, the decoded state and the last command.
On a multi-split system every running indoor unit reports the energy of the whole outdoor unit.

## Full Example

### Thing Configuration

Use the module's MAC address (12 hex digits in lower case, as shown in the inbox) as thing ID.
Only then is a new IP address announced by the module taken over into `host`.

```java
Thing mhiwfrac:aircon:a1b2c3d4e5f6 "Air Conditioner Living Room" [ host="192.168.1.50" ]
```

### Item Configuration

```java
Switch               AC_Living_Power       "Power"                  { channel="mhiwfrac:aircon:a1b2c3d4e5f6:power" }
String               AC_Living_HvacMode    "Mode"                   { channel="mhiwfrac:aircon:a1b2c3d4e5f6:hvac-mode" }
Number:Temperature   AC_Living_Setpoint    "Setpoint [%.1f %unit%]" { channel="mhiwfrac:aircon:a1b2c3d4e5f6:target-temperature" }
String               AC_Living_Fan         "Fan"                    { channel="mhiwfrac:aircon:a1b2c3d4e5f6:fan" }
Number:Temperature   AC_Living_Indoor      "Indoor [%.1f %unit%]"   { channel="mhiwfrac:aircon:a1b2c3d4e5f6:indoor-temperature" }
Number:Temperature   AC_Living_Outdoor     "Outdoor [%.1f %unit%]"  { channel="mhiwfrac:aircon:a1b2c3d4e5f6:outdoor-temperature" }
```

### Sitemap Configuration

```perl
sitemap home label="Home" {
    Frame label="Air Conditioner" {
        Switch    item=AC_Living_Power
        Selection item=AC_Living_HvacMode
        Setpoint  item=AC_Living_Setpoint minValue=18 maxValue=30 step=0.5
        Selection item=AC_Living_Fan
        Text      item=AC_Living_Indoor
        Text      item=AC_Living_Outdoor
    }
}
```

## Using the Smart M-Air App

The app and the binding can control the same unit; every change shows up everywhere with the next update.
Removing a unit from openHAB never logs out the app: with account management V2, and on modules without accounts, no account is deleted at all.
With account management V1 only the binding's own account is deleted, never one it took over from the app.

## Security

The modules use self-signed certificates, so the binding does not check the certificate of a module.
Modules that do not answer over HTTPS are tried with plain HTTP; that traffic is not encrypted.
The accounts on the module are no protection either: anyone in the local network can control the units.
Keep the air conditioners in a network you trust.

## Known Limitations

- Fan level `powerful` and vertical vane `swing` are not offered.
- Not every module firmware has been tested with Java's TLS; if the encrypted connection fails, the binding falls back to an unencrypted one.
- The mDNS announcements of a module can stop after a while, as the module's firmware goes stale.
  This is not caused by the binding; it appears to be a bug in the module firmware.
  The unit is then not discovered any more, and its `host` is not updated after an IP address change.
  Control is not affected: channels keep working, and changes made with the app or the remote control still show up.
  A short power cut of the indoor unit restarts the module and brings its announcements back.
  Alternatively, add the thing manually with the MAC address as thing ID and the IP address as `host`; a fixed IP address for the module (DHCP reservation) avoids the address problem.

## Migrating from the Marketplace Binding

Before this binding was part of openHAB it was available on the Marketplace with the binding ID `mhi-wfrac`.
The ID is now `mhiwfrac`, so things of the Marketplace version are not taken over:

1. Uninstall the Marketplace binding and delete its things.
1. Install this binding and add the air conditioners from the inbox; there is no bridge anymore.
1. Link your items to the new channels; the channel IDs are unchanged, except that `energy-total` and `raw` are gone.

## Acknowledgements

This binding builds on the community projects that decoded the WF-RAC protocol: the [Home Assistant community thread](https://community.home-assistant.io/t/mitsubishi-wifi-module-wf-rac-smart-m-air/411025), the [ioBroker protocol notes](https://forum.iobroker.net/assets/uploads/files/1671273723273-mitsubishi-wf-rac.txt), [jeatheak/Mitsubishi-WF-RAC-Integration](https://github.com/jeatheak/Mitsubishi-WF-RAC-Integration), [KRomstedt/wfrac](https://github.com/KRomstedt/wfrac), [d4rkd0s/WF-RAC](https://github.com/d4rkd0s/WF-RAC) and [blues-sechseck/Mitsubishi-WF-RAC-Integration](https://github.com/blues-sechseck/Mitsubishi-WF-RAC-Integration) with [pywfrac](https://github.com/blues-sechseck/pywfrac).

## Trademark Disclaimer

Mitsubishi Heavy Industries, MHI, WF-RAC, Smart M-Air and all other product and company names mentioned here are trademarks™ or registered® trademarks of their respective holders.
They are used for reference only, to name the devices this binding works with.
This binding is an independent community project.
It is not affiliated with, endorsed, sponsored or supported by Mitsubishi Heavy Industries, Ltd., Mitsubishi Heavy Industries Thermal Systems, Ltd. or any of their affiliates.
No rights to their trademarks are claimed.
