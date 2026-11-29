# Solarman Logger Binding

Binding used to communicate with Solarman (IGEN-Tech) v5 based solar inverter data loggers in direct-mode over the local network.
More information about the different types of stick loggers is available on the [Solarman](https://www.solarmanpv.com/products/data-logger/stick-logger/) site.

These data loggers are used by inverters from a lot of manufacturers, just to name a few:

- Deye
- Sofar
- Solis
- ZCS Azzurro
- KStar

## Contents

- [Supported Things](#supported-things)
- [Thing Configuration](#thing-configuration)
- [Channels](#channels)
- [Writable Channels](#writable-channels)
- [Full Example](#full-example)

## Supported Things

The `solarman:logger` Thing connects to a Solarman LSW-3 Stick Logger or a compatible logger using V5 or RAW Modbus.

Existing inverter selections use the legacy YAML definitions and remain supported.
The five `sunsynk_*` profiles below are opt-in alternatives for Deye/Sunsynk inverters.
Changing between legacy and advanced profiles changes channel IDs and may require different Item types and commands; check existing Item links before switching.
Legacy profiles support refresh intervals of at least 1 second, `additionalRequests` and custom channels.
Advanced profiles require at least 5 seconds and do not support `additionalRequests` or custom channels.

| inverterType                | Profile                   | Channels |
| --------------------------- | ------------------------- | -------- |
| `sunsynk_single_phase`      | Single-phase hybrid       | 150      |
| `sunsynk_single_phase_16kw` | Single-phase 16 kW hybrid | 147      |
| `sunsynk_three_phase_lv`    | Three-phase low voltage   | 251      |
| `sunsynk_three_phase_hv`    | Three-phase high voltage  | 294      |
| `sunsynk_micro_hybrid_ess`  | Micro hybrid ESS          | 86       |

Choose the profile matching your inverter model. Register addresses, conversions and write limits differ between profiles.
Channel counts include source aliases and do not represent entirely new functions compared with the legacy profiles.

### Hardware Test Coverage

The legacy binding was tested with a SUN-12K-SG04LP3-EU using an LSE-3 RAW Modbus logger and a Wi-Fi V5 logger.
The Sunwoda definition identifies an SW10KH3UT with an LSW-5 logger.
For the advanced single-phase profile, readings and selected controls were reported working on a Deye SUN-8K-SG01LP1-EU with an earlier development build.
These reports do not qualify every firmware version, control or profile. The other four advanced profiles have software test coverage only.

## Thing Configuration

To connect the logger you need the IP address of the logger and its serial number.
The IP address can be obtained from your router and the serial number can either be read from the label of the logger, or by connecting to the logger with a browser (default user/pass: admin/admin) and getting it from the Status page.
**Please note** that you need the "Device serial number" from the "Device information" section, not the "Inverter serial number".

### `logger` Thing Configuration

| Name                 | Type      | Description                                                                                                         | Default     | Required   | Advanced   |
| -------------------- | --------- | ------------------------------------------------------------------------------------------------------------------- | ----------- | ---------- | ---------- |
| hostname             | text      | Hostname or IP address of the Solarman logger                                                                       | N/A         | yes        | no         |
| serialNumber         | text      | Serial number of the Solarman logger                                                                                | N/A         | yes        | no         |
| inverterType         | text      | The type of inverter connected to the logger                                                                        | N/A         | yes        | no         |
| port                 | integer   | Port of the Solarman logger                                                                                         | 8899        | no         | yes        |
| refreshInterval      | integer   | Interval the device is polled in sec.                                                                               | 60          | no         | yes        |
| solarmanLoggerMode   | option    | RAW Modbus for LAN Stick LSE-3 and V5 MODBUS for most Wifi Sticks. If your Wifi stick uses Raw Modbus choose RAW.   | V5 MODBUS   | no         | yes        |
| additionalRequests   | text      | Additional requests besides the ones in the definition                                                              | N/A         | no         | yes        |

The `inverterType` parameter governs what registers the binding will read from the logger and what channels it will expose.

Available legacy values:

| Inverter Type        | Inverters supported                                  | Notes                                                              |
| -------------------- | ---------------------------------------------------- | ------------------------------------------------------------------ |
| deye_hybrid          | DEYE/Sunsynk/SolArk Hybrid inverters                 | Choose this profile explicitly                                     |
| deye_sg04lp3         | DEYE/Sunsynk/SolArk Hybrid 8/12K-SG04LP3             | e.g. 12K-SG04LP3-EU                                                |
| deye_sg01hp3         | DEYE/Sunsynk/SolArk Hybrid HighVoltage 30K-SG01HP3   | e.g. 30K-SG01HP3-EU                                                |
| deye_string          | DEYE/Sunsynk/SolArk String inverters                 | e.g. SUN-4/5/6/7/8/10/12K-G03 Plus                                 |
| deye_2mppt           | DEYE Microinverter with 2 MPPT Trackers              | e.g. SUN600G3-EU-230 / SUN800G3-EU-230 / SUN1000G3-EU-230          |
| deye_4mppt           | DEYE Microinverter with 4 MPPT Trackers              | e.g. SUN1300G3-EU-230 / SUN1600G3-EU-230 / SUN2000G3-EU-230        |
| sofar_lsw3           | SOFAR Inverters                                      |                                                                    |
| sofar_g3hyd          | SOFAR Hybrid Three-Phase inverter                    | HYD 6000 or rebranded (three-phase), ex. ZCS Azzurro 3PH HYD-ZSS   |
| sofar_hyd3k-6k-es    | SOFAR Hybrid Single-Phase inverter                   | HYD 6000 or rebranded (single-phase), ex. ZCS Azzurro HYD-ZSS      |
| solis_hybrid         | SOLIS Hybrid inverter                                |                                                                    |
| solis_1p8k-5g        | SOLIS 1P8K-5G                                        |                                                                    |
| solis_3p-4g          | SOLIS Three-Phase Inverter 4G Series                 |                                                                    |
| solis_s6-gr1p        | SOLIS Single-Phase Inverter S6-GR1P                  |                                                                    |
| hyd-zss-hp-3k-6k     | ZCS Azzurro Hybrid HP 3K-6K inverters                | Rebranded Sofar models                                             |
| kstar_hybrid         | KSTAR Hybrid inverters                               |                                                                    |
| sofar_wifikit        | SOFAR WiFi Kit                                       |                                                                    |
| zcs_azzurro-ktl-v3   | ZCS Azzurro KTL-V3 inverters                         | ZCS Azzurro 3.3/4.4/5.5/6.6 KTL-V3 (rebranded Sofar KTLX-G3)       |
| sunwoda_hybrid       | SUNWODA Hybrid Three-Phase inverters                 | e.g. SW10KH3UT with LSW-5 stick                                    |

The `additionalRequests` allows the user to specify additional address ranges to be polled.
The format of the value is `mb_functioncode1:start1-end1, mb_functioncode2:start2-end2,...`
For example `"0x03:0x27D-0x27E"` will issue an additional read for Holding Registers between `0x27D` and `0x27E`.

This is useful when coupled with user defined channels, for example a Thing definition like the one below will also read the register for the AC frequency on a Deye inverter, besides the ones pre-defined in the `deye_sg04lp3` inverter definition.

```java
Thing solarman:logger:local [ hostname="x.x.x.x", inverterType="deye_sg04lp3", serialNumber="1234567890", additionalRequests="0x03:0x27D-0x27E" ] {
        Channels:
            Type number : inverter-frequency [scale=0.01, uom="Hz", rule=3, registers="0x27E"]
}
```

### Advanced Profile Configuration

| Parameter          | Required | Default                 | Description                                                           |
| ------------------ | -------- | ----------------------- | --------------------------------------------------------------------- |
| hostname           | Yes      |                         | Logger IP address or hostname                                         |
| serialNumber       | Yes      |                         | Unsigned 32-bit logger serial, not the inverter serial                |
| port               | No       | 8899                    | Logger TCP port                                                       |
| refreshInterval    | No       | 60                      | Seconds between periodic polls; at least 5 for advanced profiles      |
| solarmanLoggerMode | No       | V5MODBUS                | V5MODBUS for V5 Wi-Fi loggers or RAWMODBUS for compatible LAN loggers |
| timeZone           | No       | openHAB configured zone | IANA zone used to interpret and set the inverter clock                |
| slaveId            | No       | 1                       | Modbus unit address, from 1 to 247                                    |

The default refresh interval is 60 seconds. Use one active Thing per physical logger.
An omitted or blank `timeZone` uses the time zone configured in openHAB; an explicit IANA zone overrides it.
An invalid zone is a configuration error. Legacy definitions continue using the JVM system time zone.

The binding reads the selected advanced profile independently of linked Items.
A failed read block makes its affected channels `UNDEF`; if all blocks fail, the Thing becomes `OFFLINE`.

### Profile Selection and Compatibility

To keep an existing installation, retain its `inverterType` and Item links.
Before selecting an advanced profile:

1. Save the Thing configuration, Item links and device settings, and suspend rules that send commands.
1. Remove legacy `additionalRequests` and custom channels.
1. Review the new channel IDs, Item types and command options. Matching names or register addresses alone do not establish equivalence.
1. Compare readings with the inverter before enabling writes, then confirm intended changes through device readback.

Switching profiles does not migrate Item links or undo settings already written to the inverter.
For example, legacy `time-of-use-time-of-use-soc-1` becomes `prog1-capacity` in `sunsynk_single_phase`.
String controls may become Switch Items, and combined controls may become separate masked controls.
The six time-of-use SOC commands remain separate transactions; failure of one does not roll back the others.

The earlier `solarman:sunsynk-*` Thing types remain hidden compatibility types with their previous defaults, including a 30-second refresh interval.
Existing configurations can still load them. Moving to `solarman:logger` requires a new Thing UID and updated Item links.
Shared channel types retain the existing channel IDs and Item types; the framework updates type references in existing hidden compatibility Things.
For those updated channels, customized channel labels may revert to the profile labels. Item names and channel link targets remain unchanged.

The upstream `deye_hybrid` definition removed `inverter-gen-connected-status` and `inverter-gen-power`; selecting legacy again does not restore them.
Eight legacy hour-based channels now use `Number:Time` instead of `Number`. Check their Item types when upgrading.

## Channels

The list of channels is not static, it is generated dynamically based on the inverter type selected.
The default channels on a Thing come from the configured `inverterType` definition; legacy profiles also support custom channels.
The tables below cover `deye_sg04lp3` and `deye_2mppt`; for other inverter types, see the [inverter definitions](https://github.com/openhab/openhab-addons/tree/main/bundles/org.openhab.binding.solarman/src/main/resources/definitions).
Channel IDs are based on the definition's group and item names; for example, `Inverter` and `Total AC Output Power (Active)` become `inverter-total-ac-output-power--active-`.

### `deye_sg04lp3` Channels

Register addresses in the following historical table are profile-specific examples, not a universal map.
The same dynamic channel ID can use different addresses for different inverterType values.
In particular, deye_hybrid AC temperature uses 91 (0x005B), while deye_sg04lp3/deye_sg01hp3 use 541 (0x021D).

<!-- BEGIN GENERATED DEYE_SG04LP3 CHANNELS -->

| Channel                                      | Item type                | Access | Description                                                                                                                     |
| -------------------------------------------- | ------------------------ | ------ | ------------------------------------------------------------------------------------------------------------------------------- |
| `alert-alert`                                | String                   | R      | Alert `[0x0229,0x022A,0x022B,0x022C,0x022D,0x022E]`                                                                             |
| `battery-battery-absorption-v`               | Number:ElectricPotential | R      | Battery Absorption V `[0x0064]`                                                                                                 |
| `battery-battery-capacity`                   | Number:ElectricCharge    | R      | Battery Capacity `[0x0066]`                                                                                                     |
| `battery-battery-current`                    | Number:ElectricCurrent   | R      | Battery Current `[0x024F]`                                                                                                      |
| `battery-battery-empty-v`                    | Number:ElectricPotential | R      | Battery Empty V `[0x0066]`                                                                                                      |
| `battery-battery-equalization-v`             | Number:ElectricPotential | R      | Battery Equalization V `[0x0063]`                                                                                               |
| `battery-battery-float-v`                    | Number:ElectricPotential | R      | Battery Float V `[0x0065]`                                                                                                      |
| `battery-battery-max-a-charge`               | Number:ElectricCurrent   | R      | Battery Max A Charge `[0x006C]`                                                                                                 |
| `battery-battery-max-a-discharge`            | Number:ElectricCurrent   | R      | Battery Max A Discharge `[0x006D]`                                                                                              |
| `battery-battery-power`                      | Number:Power             | R      | Battery Power `[0x024E]`                                                                                                        |
| `battery-battery-soc`                        | Number:Dimensionless     | R      | Battery SOC `[0x024C]`                                                                                                          |
| `battery-battery-temperature`                | Number:Temperature       | R      | Battery Temperature `[0x024A]`                                                                                                  |
| `battery-battery-voltage`                    | Number:ElectricPotential | R      | Battery Voltage `[0x024B]`                                                                                                      |
| `battery-daily-battery-charge`               | Number:Energy            | R      | Daily Battery Charge `[0x0202]`                                                                                                 |
| `battery-daily-battery-discharge`            | Number:Energy            | R      | Daily Battery Discharge `[0x0203]`                                                                                              |
| `battery-total-battery-charge`               | Number:Energy            | R      | Total Battery Charge `[0x0204,0x0205]`                                                                                          |
| `battery-total-battery-discharge`            | Number:Energy            | R      | Total Battery Discharge `[0x0206,0x0207]`                                                                                       |
| `grid-daily-energy-bought`                   | Number:Energy            | R      | Daily Energy Bought `[0x0208]`                                                                                                  |
| `grid-daily-energy-sold`                     | Number:Energy            | R      | Daily Energy Sold `[0x0209]`                                                                                                    |
| `grid-external-ct-l1-power`                  | Number:Power             | R      | External CT L1 Power `[0x0268]`                                                                                                 |
| `grid-external-ct-l2-power`                  | Number:Power             | R      | External CT L2 Power `[0x0269]`                                                                                                 |
| `grid-external-ct-l3-power`                  | Number:Power             | R      | External CT L3 Power `[0x026A]`                                                                                                 |
| `grid-grid-voltage-l1`                       | Number:ElectricPotential | R      | Grid Voltage L1 `[0x0256]`                                                                                                      |
| `grid-grid-voltage-l2`                       | Number:ElectricPotential | R      | Grid Voltage L2 `[0x0257]`                                                                                                      |
| `grid-grid-voltage-l3`                       | Number:ElectricPotential | R      | Grid Voltage L3 `[0x0258]`                                                                                                      |
| `grid-internal-ct-l1-power`                  | Number:Power             | R      | Internal CT L1 Power `[0x025C]`                                                                                                 |
| `grid-internal-ct-l2-power`                  | Number:Power             | R      | Internal CT L2 Power `[0x025D]`                                                                                                 |
| `grid-internal-ct-l3-power`                  | Number:Power             | R      | Internal CT L3 Power `[0x025E]`                                                                                                 |
| `grid-total-energy-bought`                   | Number:Energy            | R      | Total Energy Bought `[0x020A,0x020B]`                                                                                           |
| `grid-total-energy-sold`                     | Number:Energy            | R      | Total Energy Sold `[0x020C,0x020D]`                                                                                             |
| `grid-total-grid-power`                      | Number:Power             | R      | Total Grid Power `[0x0271]`                                                                                                     |
| `grid-total-grid-production`                 | Number:Energy            | R      | Total Grid Production `[0x020C,0x020D]`                                                                                         |
| `inverter-ac-temperature`                    | Number:Temperature       | R      | AC Temperature `[0x021D]`                                                                                                       |
| `inverter-communication-board-version-no-`   | String                   | R      | Communication Board Version No. `[0x0011]`                                                                                      |
| `inverter-control-board-version-no-`         | String                   | R      | Control Board Version No. `[0x000D]`                                                                                            |
| `inverter-current-l1`                        | Number:ElectricCurrent   | R      | Current L1 `[0x0276]`                                                                                                           |
| `inverter-current-l2`                        | Number:ElectricCurrent   | R      | Current L2 `[0x0277]`                                                                                                           |
| `inverter-current-l3`                        | Number:ElectricCurrent   | R      | Current L3 `[0x0278]`                                                                                                           |
| `inverter-dc-temperature`                    | Number:Temperature       | R      | DC Temperature `[0x021C]`                                                                                                       |
| `inverter-inverter-id`                       | String                   | R      | Inverter ID `[0x0003,0x0004,0x0005,0x0006,0x0007]`                                                                              |
| `inverter-inverter-l1-power`                 | Number:Power             | R      | Inverter L1 Power `[0x0279]`                                                                                                    |
| `inverter-inverter-l2-power`                 | Number:Power             | R      | Inverter L2 Power `[0x027A]`                                                                                                    |
| `inverter-inverter-l3-power`                 | Number:Power             | R      | Inverter L3 Power `[0x027B]`                                                                                                    |
| `smartload-generator-daily-power-generation` | Number:Energy            | R      | Generator daily power generation `[0x0218]`                                                                                     |
| `smartload-generator-total-power-generation` | Number:Energy            | R      | Generator total power generation `[0x0219,0x021A]`                                                                              |
| `smartload-phase-power-of-gen-port-a`        | Number:Power             | R      | Phase power of Gen port A `[0x0298,0x029C]`                                                                                     |
| `smartload-phase-power-of-gen-port-b`        | Number:Power             | R      | Phase power of Gen port B `[0x0299,0x029D]`                                                                                     |
| `smartload-phase-power-of-gen-port-c`        | Number:Power             | R      | Phase power of Gen port C `[0x029A,0x029E]`                                                                                     |
| `smartload-phase-voltage-of-gen-port-a`      | Number:ElectricPotential | R      | Phase voltage of Gen port A `[0x0295]`                                                                                          |
| `smartload-phase-voltage-of-gen-port-b`      | Number:ElectricPotential | R      | Phase voltage of Gen port B `[0x0296]`                                                                                          |
| `smartload-phase-voltage-of-gen-port-c`      | Number:ElectricPotential | R      | Phase voltage of Gen port C `[0x0297]`                                                                                          |
| `smartload-smartload-enable-status`          | String                   | R      | SmartLoad Enable Status `[0x0085]`; options: `GEN Use`, `SMART Load output`, `Microinverter`                                    |
| `smartload-total-power-of-gen-port`          | Number:Power             | R      | Total Power of Gen port `[0x029B,0x029F]`                                                                                       |
| `solar-daily-production`                     | Number:Energy            | R      | Daily Production `[0x0211]`                                                                                                     |
| `solar-pv1-current`                          | Number:ElectricCurrent   | R      | PV1 Current `[0x02A5]`                                                                                                          |
| `solar-pv1-power`                            | Number:Power             | R      | PV1 Power `[0x02A0]`                                                                                                            |
| `solar-pv1-voltage`                          | Number:ElectricPotential | R      | PV1 Voltage `[0x02A4]`                                                                                                          |
| `solar-pv2-current`                          | Number:ElectricCurrent   | R      | PV2 Current `[0x02A7]`                                                                                                          |
| `solar-pv2-power`                            | Number:Power             | R      | PV2 Power `[0x02A1]`                                                                                                            |
| `solar-pv2-voltage`                          | Number:ElectricPotential | R      | PV2 Voltage `[0x02A6]`                                                                                                          |
| `solar-total-production`                     | Number:Energy            | R      | Total Production `[0x0216,0x0217]`                                                                                              |
| `time-of-use-tou-battery-soc-1`              | Number:Dimensionless     | R/W    | TOU Battery SOC 1 `[0x00A6]`                                                                                                    |
| `time-of-use-tou-battery-soc-2`              | Number:Dimensionless     | R/W    | TOU Battery SOC 2 `[0x00A7]`                                                                                                    |
| `time-of-use-tou-battery-soc-3`              | Number:Dimensionless     | R/W    | TOU Battery SOC 3 `[0x00A8]`                                                                                                    |
| `time-of-use-tou-battery-soc-4`              | Number:Dimensionless     | R/W    | TOU Battery SOC 4 `[0x00A9]`                                                                                                    |
| `time-of-use-tou-battery-soc-5`              | Number:Dimensionless     | R/W    | TOU Battery SOC 5 `[0x00AA]`                                                                                                    |
| `time-of-use-tou-battery-soc-6`              | Number:Dimensionless     | R/W    | TOU Battery SOC 6 `[0x00AB]`                                                                                                    |
| `time-of-use-tou-charge-enable-1`            | String                   | R/W    | TOU Charge Enable 1 `[0x00AC]`; options: `Charge disabled`, `Grid charge`, `Generator charge`, `Grid charge + Generator charge` |
| `time-of-use-tou-charge-enable-2`            | String                   | R/W    | TOU Charge Enable 2 `[0x00AD]`; options: `Charge disabled`, `Grid charge`, `Generator charge`, `Grid charge + Generator charge` |
| `time-of-use-tou-charge-enable-3`            | String                   | R/W    | TOU Charge Enable 3 `[0x00AE]`; options: `Charge disabled`, `Grid charge`, `Generator charge`, `Grid charge + Generator charge` |
| `time-of-use-tou-charge-enable-4`            | String                   | R/W    | TOU Charge Enable 4 `[0x00AF]`; options: `Charge disabled`, `Grid charge`, `Generator charge`, `Grid charge + Generator charge` |
| `time-of-use-tou-charge-enable-5`            | String                   | R/W    | TOU Charge Enable 5 `[0x00B0]`; options: `Charge disabled`, `Grid charge`, `Generator charge`, `Grid charge + Generator charge` |
| `time-of-use-tou-charge-enable-6`            | String                   | R/W    | TOU Charge Enable 6 `[0x00B1]`; options: `Charge disabled`, `Grid charge`, `Generator charge`, `Grid charge + Generator charge` |
| `time-of-use-tou-power-1`                    | Number:Power             | R/W    | TOU Power 1 `[0x009A]`                                                                                                          |
| `time-of-use-tou-power-2`                    | Number:Power             | R/W    | TOU Power 2 `[0x009B]`                                                                                                          |
| `time-of-use-tou-power-3`                    | Number:Power             | R/W    | TOU Power 3 `[0x009C]`                                                                                                          |
| `time-of-use-tou-power-4`                    | Number:Power             | R/W    | TOU Power 4 `[0x009D]`                                                                                                          |
| `time-of-use-tou-power-5`                    | Number:Power             | R/W    | TOU Power 5 `[0x009E]`                                                                                                          |
| `time-of-use-tou-power-6`                    | Number:Power             | R/W    | TOU Power 6 `[0x009F]`                                                                                                          |
| `time-of-use-tou-time-1`                     | String                   | R/W    | TOU Time 1 `[0x0094]`                                                                                                           |
| `time-of-use-tou-time-2`                     | String                   | R/W    | TOU Time 2 `[0x0095]`                                                                                                           |
| `time-of-use-tou-time-3`                     | String                   | R/W    | TOU Time 3 `[0x0096]`                                                                                                           |
| `time-of-use-tou-time-4`                     | String                   | R/W    | TOU Time 4 `[0x0097]`                                                                                                           |
| `time-of-use-tou-time-5`                     | String                   | R/W    | TOU Time 5 `[0x0098]`                                                                                                           |
| `time-of-use-tou-time-6`                     | String                   | R/W    | TOU Time 6 `[0x0099]`                                                                                                           |
| `upload-daily-load-consumption`              | Number:Energy            | R      | Daily Load Consumption `[0x020E]`                                                                                               |
| `upload-load-l1-power`                       | Number:Power             | R      | Load L1 Power `[0x028A]`                                                                                                        |
| `upload-load-l2-power`                       | Number:Power             | R      | Load L2 Power `[0x028B]`                                                                                                        |
| `upload-load-l3-power`                       | Number:Power             | R      | Load L3 Power `[0x028C]`                                                                                                        |
| `upload-load-voltage-l1`                     | Number:ElectricPotential | R      | Load Voltage L1 `[0x0284]`                                                                                                      |
| `upload-load-voltage-l2`                     | Number:ElectricPotential | R      | Load Voltage L2 `[0x0285]`                                                                                                      |
| `upload-load-voltage-l3`                     | Number:ElectricPotential | R      | Load Voltage L3 `[0x0286]`                                                                                                      |
| `upload-total-load-consumption`              | Number:Energy            | R      | Total Load Consumption `[0x020F,0x0210]`                                                                                        |
| `upload-total-load-power`                    | Number:Power             | R      | Total Load Power `[0x028D]`                                                                                                     |

<!-- END GENERATED DEYE_SG04LP3 CHANNELS -->

### `deye_2mppt` Channels

The `deye_2mppt` definition provides the following read-only channels.
For example, use `inverter-total-ac-output-power--active-` for AC output power; `grid-total-grid-power` is available only with inverter types whose definitions include it.

<!-- BEGIN GENERATED DEYE_2MPPT CHANNELS -->

| Channel                                                | Item type                | Description                                                                                |
| ------------------------------------------------------ | ------------------------ | ------------------------------------------------------------------------------------------ |
| `grid-ac-output-frequency`                             | Number:Frequency         | AC Output Frequency `[0x004F]`                                                             |
| `grid-ac-voltage`                                      | Number:ElectricPotential | AC Voltage `[0x0049]`                                                                      |
| `grid-grid-current`                                    | Number:ElectricCurrent   | Grid Current `[0x004C]`                                                                    |
| `grid-grid-frequency-lower-limit`                      | Number:Frequency         | Grid Frequency Lower Limit `[0x001E]`                                                      |
| `grid-grid-frequency-upper-limit`                      | Number:Frequency         | Grid Frequency Upper Limit `[0x001D]`                                                      |
| `grid-grid-voltage-lower-limit`                        | Number:ElectricPotential | Grid Voltage Lower Limit `[0x001C]`                                                        |
| `grid-grid-voltage-upp-limit`                          | Number:ElectricPotential | Grid Voltage Upp Limit `[0x001B]`                                                          |
| `grid-island-protection-enable`                        | String                   | Island Protection Enable `[0x002E]`; options: `Disabled`, `Enabled`                        |
| `grid-on-off-enable`                                   | String                   | ON-OFF Enable `[0x002B]`; options: `OFF`, `ON`                                             |
| `grid-overfrequency-and-load-reduction-percentage`     | Number:Dimensionless     | Overfrequency And Load Reduction Percentage `[0x0023]`                                     |
| `grid-overfrequency-and-load-reduction-starting-point` | Number:Frequency         | Overfrequency And Load Reduction Starting Point `[0x0022]`                                 |
| `grid-overfrequency-load-shedding-enable`              | String                   | Overfrequency&Load-shedding Enable `[0x0031]`; options: `Disabled`, `Enabled`              |
| `inverter-ac-version--number`                          | String                   | AC Version. Number `[0x000E]`                                                              |
| `inverter-communication-protocol-version`              | String                   | Communication Protocol Version `[0x0012]`                                                  |
| `inverter-dc-master-firmware-version`                  | String                   | DC Master Firmware Version `[0x000D]`                                                      |
| `inverter-hardware-version`                            | String                   | Hardware Version `[0x000C]`                                                                |
| `inverter-inverter-id`                                 | String                   | Inverter ID `[0x0003,0x0004,0x0005,0x0006,0x0007]`                                         |
| `inverter-power-factor-regulation`                     | Number                   | Power Factor Regulation `[0x0032]`                                                         |
| `inverter-radiator-temperature`                        | Number:Temperature       | Radiator Temperature `[0x005A]`                                                            |
| `inverter-rated-power`                                 | Number:Power             | Rated Power `[0x0010]`                                                                     |
| `inverter-restore-factory-settings`                    | String                   | Restore Factory Settings `[0x0036]`; options: `Disabled`, `Enabled`                        |
| `inverter-running-status`                              | String                   | Running Status `[0x003B]`; options: `Stand-by`, `Self-check`, `Normal`, `Warning`, `Fault` |
| `inverter-soft-start-enable`                           | String                   | Soft Start Enable `[0x002F]`; options: `Disabled`, `Enabled`                               |
| `inverter-start-up-self-checking-time`                 | Number:Time              | Start-up Self-checking Time  `[0x0015]`                                                    |
| `inverter-total-ac-output-power--active-`              | Number:Power             | Total AC Output Power (Active) `[0x0056,0x0057]`                                           |
| `inverter-update-time`                                 | String                   | Update Time `[0x0016,0x0017,0x0018]`                                                       |
| `solar-active-power-regulations`                       | Number:Dimensionless     | Active Power Regulations `[0x0028]`                                                        |
| `solar-daily-production`                               | Number:Energy            | Daily Production `[0x003C]`                                                                |
| `solar-daily-production-1`                             | Number:Energy            | Daily Production 1 `[0x0041]`                                                              |
| `solar-daily-production-2`                             | Number:Energy            | Daily Production 2 `[0x0042]`                                                              |
| `solar-pv1-current`                                    | Number:ElectricCurrent   | PV1 Current `[0x006E]`                                                                     |
| `solar-pv1-voltage`                                    | Number:ElectricPotential | PV1 Voltage `[0x006D]`                                                                     |
| `solar-pv2-current`                                    | Number:ElectricCurrent   | PV2 Current `[0x0070]`                                                                     |
| `solar-pv2-voltage`                                    | Number:ElectricPotential | PV2 Voltage `[0x006F]`                                                                     |
| `solar-total-production`                               | Number:Energy            | Total Production `[0x003F,0x0040]`                                                         |
| `solar-total-production-1`                             | Number:Energy            | Total Production 1 `[0x0045]`                                                              |
| `solar-total-production-2`                             | Number:Energy            | Total Production 2 `[0x0047]`                                                              |

<!-- END GENERATED DEYE_2MPPT CHANNELS -->

### Advanced Channels

The [channel catalog](docs/sunsynk-channels.md) lists each profile's channel IDs, Item types, registers, access modes, options and limits.
The `prog1-*` through `prog6-*` families describe the six time-of-use periods where supported.
Aliases reading the same register share polling requests.

The single-phase profile also provides three read-only String channels: `inverter-id`, `control-board-version` and `communication-board-version`.
These use the binding's existing `deye_hybrid` register definitions; the other profiles retain their source definitions.
Firmware version values are decimal codes as text, not dotted versions.
The micro ESS source has no individual MPPT power registers, so its PV total remains `UNDEF`.

## Writable Channels

> **Warning:** Writing settings changes the inverter's operating configuration. Verify that the selected profile matches your inverter and that the requested settings are appropriate for your installation. Incorrect settings may affect inverter or battery operation. Use write functionality at your own risk.

Legacy YAML channels are writable only when declared with `isReadOnly: false`; custom legacy channels use `readOnly=false`.
Advanced controls are writable only where declared by the selected profile.
Numeric commands accept a compatible quantity or a number in the channel unit.
Selections use their published text, switches use `ON`/`OFF`, program times use `HH:mm`, and the device clock accepts DateTime commands.
Commands outside the permitted range or dependent device limits are rejected.

Polling and writes are serialized. Shared-register writes preserve unrelated bits, and displayed states follow device readings rather than optimistic autoupdate.
An accepted write acknowledgement is followed by readback.
Legacy numeric writes and advanced assignments other than clock writes permit one repeat after a complete readback mismatch.
Transport errors, rejected acknowledgements and missing control data do not trigger a repeat.
Sitemap bounds are examples; the actual permitted limits can depend on current device settings.

### Write Confirmation and Logging

The binding logs confirmed changes at `INFO`, including the channel, registers, requested value and readback.
An acknowledgement alone is not confirmation. Unchanged values and clock writes without exact confirmation remain at `DEBUG`.
Divergent confirmations and failed writes are logged at `WARN`; detailed frames and polling diagnostics are available at `DEBUG`.

Values spanning several registers (rules 3 and 4) are written with the same word order that is used for reading: the first register in the `registers` list holds the least significant word.
For inverters that store the most significant word first (e.g. Sofar), list the registers in descending order, e.g. `registers="0x1188,0x1187"`.
The registers of a writable channel must be consecutive, in ascending or descending order, and are always written in a single request.

Raw channels (rule 6) can be written as well.
The command uses the format of the channel state, i.e. one 16 bit value per register, hexadecimal with `0x` prefix or decimal, and the first value belongs to the **last** register of the list.
This allows to write several registers in one request, which some inverters require, e.g. the passive mode of Sofar hybrid inverters:

```java
Thing solarman:logger:local [ hostname="x.x.x.x", inverterType="sofar_g3hyd", serialNumber="1234567890", additionalRequests="0x03:0x1187-0x118C" ] {
        Channels:
            Type string : passive-mode [rule="6", registers="0x1187,0x1188,0x1189,0x118A,0x118B,0x118C", readOnly="false"]
}
```

Sending `[0x1388,0x0000,0x0000,0x0000,0x0000,0x0000]` to this channel writes `0x1388` (5000) to register `0x118C` and `0x0000` to the registers `0x1187` to `0x118B` in one request.
As Sofar stores the most significant word first, this sets the desired grid power (`0x1187`/`0x1188`) and the minimum battery power (`0x1189`/`0x118A`) to 0 W and the maximum battery power (`0x118B`/`0x118C`) to 5000 W.

## Full Example

This example uses `sunsynk_single_phase`; channel IDs and controls differ on the other profiles.
Create `sunsynk.things`, `sunsynk.items` and `sunsynk.sitemap` in the `things`, `items` and `sitemaps` configuration directories.
Replace the logger address, serial number and time zone with your own values. Keep one active Thing per physical logger.
The widget ranges are examples; program times must also fit between the neighboring periods.

### `sunsynk.things`

```java
// Use one Thing per physical logger. Replace the address and logger serial.
Thing solarman:logger:deye [
    inverterType="sunsynk_single_phase",
    hostname="192.168.1.100",
    serialNumber="1234567890",
    port=8899,
    refreshInterval=30,
    solarmanLoggerMode="V5MODBUS",
    timeZone="Europe/Lisbon",
    slaveId=1
]
```

### `sunsynk.items`

```java
Number:Power DeyeBatteryPower "Battery Power [%.0f W]" { channel="solarman:logger:deye:battery-power", unit="W" }
Number:Dimensionless DeyeBatterySOC "Battery SOC [%.0f %%]" { channel="solarman:logger:deye:battery-soc", unit="%" }
Number:Power DeyePVPower "PV Power [%.0f W]" { channel="solarman:logger:deye:pv-power", unit="W" }
Number:ElectricCurrent DeyeChargeCurrent "Maximum Charge Current [%.0f A]" { channel="solarman:logger:deye:battery-max-charge-current", unit="A", autoupdate="false" }
Switch DeyeGridCharge "Grid Charge" { channel="solarman:logger:deye:grid-charge-enabled", autoupdate="false" }
Switch DeyeUseTimer "Use Timer" { channel="solarman:logger:deye:use-timer", autoupdate="false" }
String DeyeProgramTime "Program 1 Start [%s]" { channel="solarman:logger:deye:prog1-time", autoupdate="false" }
String DeyeProgramCharge "Program 1 Charge Source [%s]" { channel="solarman:logger:deye:prog1-charge", autoupdate="false" }
DateTime DeyeClock "Inverter Clock [%1$tF %1$tT]" { channel="solarman:logger:deye:date-time", autoupdate="false" }
Number:Dimensionless DeyeProgramSOC1 "Program 1 SOC [%.0f %%]" { channel="solarman:logger:deye:prog1-capacity", unit="%", autoupdate="false" }
Number:Dimensionless DeyeProgramSOC2 "Program 2 SOC [%.0f %%]" { channel="solarman:logger:deye:prog2-capacity", unit="%", autoupdate="false" }
Number:Dimensionless DeyeProgramSOC3 "Program 3 SOC [%.0f %%]" { channel="solarman:logger:deye:prog3-capacity", unit="%", autoupdate="false" }
Number:Dimensionless DeyeProgramSOC4 "Program 4 SOC [%.0f %%]" { channel="solarman:logger:deye:prog4-capacity", unit="%", autoupdate="false" }
Number:Dimensionless DeyeProgramSOC5 "Program 5 SOC [%.0f %%]" { channel="solarman:logger:deye:prog5-capacity", unit="%", autoupdate="false" }
Number:Dimensionless DeyeProgramSOC6 "Program 6 SOC [%.0f %%]" { channel="solarman:logger:deye:prog6-capacity", unit="%", autoupdate="false" }
```

### `sunsynk.sitemap`

```perl
sitemap sunsynk label="Deye Inverter" {
    Frame label="Measurements" {
        Text item=DeyeBatteryPower
        Text item=DeyeBatterySOC
        Text item=DeyePVPower
        Text item=DeyeClock
    }
    Frame label="Controls" {
        Switch item=DeyeGridCharge
        Switch item=DeyeUseTimer
        Setpoint item=DeyeChargeCurrent minValue=0 maxValue=185 step=1
        Selection item=DeyeProgramCharge mappings=["No Grid or Gen"="Disabled", "Allow Grid"="Grid", "Allow Gen"="Generator", "Allow Grid & Gen"="Grid and Generator"]
        Selection item=DeyeProgramTime mappings=["00:00"="00:00", "06:00"="06:00", "12:00"="12:00", "18:00"="18:00"]
    }
    Frame label="Time of Use SOC" {
        Slider item=DeyeProgramSOC1 minValue=20 maxValue=100 step=1 releaseOnly
        Slider item=DeyeProgramSOC2 minValue=20 maxValue=100 step=1 releaseOnly
        Slider item=DeyeProgramSOC3 minValue=20 maxValue=100 step=1 releaseOnly
        Slider item=DeyeProgramSOC4 minValue=20 maxValue=100 step=1 releaseOnly
        Slider item=DeyeProgramSOC5 minValue=20 maxValue=100 step=1 releaseOnly
        Slider item=DeyeProgramSOC6 minValue=20 maxValue=100 step=1 releaseOnly
    }
}
```

`releaseOnly` sends the slider value when dragging ends, avoiding a stream of writes.
Selection mapping values are exact command strings, not numeric register keys.
See the [openHAB sitemap documentation](https://www.openhab.org/docs/ui/sitemaps) for widget syntax.

## Acknowledgments

The code's creation draws significant inspiration from [Stephan Joubert's Home Assistant plugin](https://github.com/StephanJoubert/home_assistant_solarman), which provides the inverter definitions used in the project.
Additionally, the [pysolarmanv5 module](https://pysolarmanv5.readthedocs.io/en/latest/index.html) was a valuable resource, as it offers an excellent explanation of the Solarman V5 protocol.

The advanced profiles derive from [kellerza/sunsynk at f1ecbc28e3ccf2b9f87b1ccee85a41628567da43](https://github.com/kellerza/sunsynk/tree/f1ecbc28e3ccf2b9f87b1ccee85a41628567da43), by Johann Kellerman and the project contributors, under Apache-2.0.
