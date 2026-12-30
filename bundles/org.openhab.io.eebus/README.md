# EEBus Add-on

This add-on lets openHAB present itself as an [EEBus](https://www.eebus.org/) Controllable System (CS) on the local
network, backed by the [jEEBus](https://www.openmuc.org/eebus/) SHIP/SPINE implementation from Fraunhofer ISE /
OpenMUC.
A remote CEM/EMS or a smart-meter CLS gateway (§14a EnWG in Germany) can pair with it over the standard EEBus SHIP
transport and issue LPC (Limitation of Power Consumption) and LPP (Limitation of Power Production) power limits,
which are pushed onto whichever openHAB items you tag for the purpose.

Note the direction of control: this add-on implements the _device being limited_, not the _thing issuing limits_.
It does not pair with and control other EEBus devices (e.g. a real wallbox or heat pump) directly - as of this
writing, OpenMUC has not published a Java library for that (CEM/controller) side of the protocol.

This is an IO add-on, not a binding: LPC/LPP are household-wide singleton limits, not per-device data points, so
there is no Thing to add.
Configure the add-on itself under Settings, then tag the one item that should receive each limit with item
metadata - the same shape used by the HomeKit and Alexa add-ons.

## Add-on Configuration

| Parameter          | Group    | Required | Default             | Description                                                                                                                                                            |
|---------------------|----------|----------|-----------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| bindAddress         | network  | no       | `0.0.0.0`             | Local IP address the SHIP WebSocket server binds to.                                                                                                                     |
| port                | network  | no       | `4712`                | TCP port the SHIP WebSocket server listens on.                                                                                                                           |
| wssPath             | network  | no       | `/ship/`              | HTTP path the SHIP WebSocket endpoint is served under.                                                                                                                   |
| serviceDomain       | network  | no       | `local.`              | mDNS domain used for SHIP service advertisement.                                                                                                                         |
| deviceId            | identity | yes      | `d:_i:openHAB:eebus-01` | Unique SPINE device identifier. Change the default before pairing with a real partner.                                                                                |
| friendlyName        | identity | no       | `openHAB`             | Human-readable name advertised to pairing partners.                                                                                                                      |
| deviceType          | identity | no       | `ENERGY_MANAGEMENT_SYSTEM` | SPINE device type reported to pairing partners.                                                                                                                          |
| entityType          | identity | no       | `CEM`                 | SPINE entity type hosting the LPC/LPP use cases (must be one of CEM, COMPRESSOR, EVSE, HEAT_PUMP_APPLIANCE, INVERTER, SMART_ENERGY_APPLIANCE, SUB_METER_ELECTRICITY). |
| qrCode              | pairing  | no       | set by the add-on     | QR code for the installer of the pairing partner, see [Pairing QR Code](#pairing-qr-code). |
| connectPolicy       | pairing  | no       | `TRUSTED`             | Which nodes found via mDNS openHAB connects to: `TRUSTED` (only trusted SKIs), `ALL` (insecure), or `NONE` (wait for the partner to connect). |
| trustedSkis         | pairing  | no       | -                      | Comma-separated list of remote SKIs to trust.                                                                                                                            |

Changing any parameter restarts the SHIP node.

## Item Metadata

Tag exactly one item per direction with the `eebus` namespace to bind it to a use case:

```java
Number:Power My_Charging_Limit "EV Charging Limit" { eebus="lpc" [ nominalMax=11000, failsafeLimit=4200, failsafeDuration="PT2H" ] }
```

| Metadata value | Use case                        | Item type suggestion |
|-----------------|-----------------------------------|------------------------|
| `lpc`           | Limitation of Power Consumption   | `Number:Power`        |
| `lpp`           | Limitation of Power Production    | `Number:Power`        |

Configuration parameters (all optional):

| Parameter          | Default (lpc) | Default (lpp) | Description                                                                          |
|---------------------|----------------|-----------------|-----------------------------------------------------------------------------------------|
| `nominalMax`        | `4200`         | `0`             | Maximum consumption/production this installation could ever draw/feed in.               |
| `failsafeLimit`      | = `nominalMax`  | = `nominalMax`   | Limit applied if the pairing partner's heartbeat is lost. Review and set this deliberately - it is not a safe default. |
| `failsafeDuration`   | `PT2H`         | `PT2H`          | ISO 8601 duration the failsafe limit stays valid for.                                    |

Use non-negative whole watts for power values and a positive ISO 8601 duration for `failsafeDuration`.
If a supplied value is invalid, the add-on logs a warning and skips the item.

LPP's `nominalMax` defaults to `0` rather than a nonzero placeholder - claiming export capacity you haven't actually configured would misreport this installation's real capability to the CEM.
Set it explicitly to whatever this installation can actually feed back.

Only one item per direction is supported at a time.
Tagging a second item for the same use case is logged as a warning and ignored.
Changing `nominalMax`/`failsafeLimit`/`failsafeDuration` on an already-bound item, or re-tagging to a different item, both require restarting the add-on, since jEEBus has no runtime API to reconfigure or detach a use case
once added.

Every active-limit update from a paired partner is posted to the tagged item as a `QuantityType<Power>` command
(`Units.WATT`), same as any other command.
When no limit is active any more, for example after the partner lifts it, the item is set to `UNDEF`.
Route it into your rules the same way you would a manually-entered value, e.g. clamp an EV charger's current limit
to it.

An `lpp` item always receives the production limit as a positive power: `6000 W` means feed-in is limited to 6 kW.
EEBus sends an active production limit as a negative value and the failsafe production limit as a positive one, and the add-on posts the magnitude in both cases.
Configure `nominalMax` and `failsafeLimit` for `lpp` as positive watts as well.

LPC and LPP are hosted on two separate SPINE entities of the configured `entityType`.
A control box that only implements LPC can then still limit the `lpc` item while an `lpp` item is tagged as well.

## Testing Without EEBus Hardware

Since this add-on implements the standard EEBus SHIP/SPINE Controllable System role, it can be paired against any
generic EEBus control-box simulator or the free conformance-testing lab run by the EEBus Initiative
([Living Lab Cologne](https://www.livinglabcologne.com/)) rather than only against real hardware.

## Pairing QR Code

Once the add-on is running, its settings page shows a QR code in the format of the EEBUS "SHIP Requirements for
Installation Process".
It contains the SKI and the SHIP ID of openHAB, so an installer can scan it instead of typing in the SKI.
Reload the page after changing the `deviceId`, because the SHIP ID is derived from it.

The QR code only tells the partner to trust openHAB.
The SKI of the partner still has to be added to `trustedSkis`.

## Finding Your Own SKI

The add-on's own SKI - needed by your CLS gateway/EMS installer to pre-trust this node - is logged at `INFO` level
on startup (`EEBus: SHIP node started, own SKI: ...`).
