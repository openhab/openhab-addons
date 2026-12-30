# Tedee Binding

The Tedee binding integrates Tedee Smart Locks with openHAB through either:

- the local Tedee Bridge API, or
- the Tedee Cloud API.

Local communication does not require the Tedee Cloud API for normal operation.
Cloud access is available as an optional alternative and can be used without a local Tedee Bridge.
Tedee also requires the Bridge itself to have internet connectivity so that it can obtain and refresh access certificates for paired devices.

Cloud or local bridges control their assigned lock devices.
Cloud and local bridge can operate on the same locks simultaneously.

## Supported Things

### Tedee Local Bridge

#### Configuration

| Parameter      | Type     | Required | Default | Description                                          |
|----------------|----------|---------:|--------:|------------------------------------------------------|
| `ip`           | text     | Yes      | —       | IP address of the Tedee Bridge                       |
| `port`         | integer  | No       | `80`    | HTTP port of the Tedee Bridge                        |
| `apiToken`     | password | Yes      | —       | Tedee Bridge API token, encryption set to ON         |
| `pollInterval` | integer  | No       | `300`   | Configured interval in seconds for bridge monitoring |

### Tedee Cloud Bridge

#### Configuration

| Parameter           | Type     | Required | Default | Description                                                 |
|---------------------|----------|---------:|--------:|-------------------------------------------------------------|
| `personalAccessKey` | password | Yes      | —       | Tedee Personal Access Key used for Cloud API authentication |
| `pollInterval`      | integer  | No       | `300`   | Cloud status polling interval in seconds, at least `60`     |

Tedee allows 10 requests of the lock list in 10 minutes for a personal access key.
Every poll of the bridge uses at least one of them, and so does the discovery, which runs every 10 minutes.
A `pollInterval` of `120` or more is therefore recommended; with a shorter interval, the limit can be exceeded and the bridge goes offline until a later poll succeeds.

After a failed poll, the bridge is polled again after 120 seconds, or after `pollInterval` if that is shorter.
If Tedee reports that the limit was exceeded, the binding waits at least as long as Tedee requests.
If Tedee rejects the Personal Access Key, the next poll follows after the normal `pollInterval`.

The Personal Access Key should be treated as a secret and must not be published in repositories, screenshots or logs.

### Tedee Lock

#### Configuration

| Parameter      | Type    | Required | Default  | Description                                              |
|----------------|---------|---------:|---------:|----------------------------------------------------------|
| `deviceId`     | integer | Yes      | —        | Numeric Tedee device ID                                  |
| `pollInterval` | integer | No       | `300`    | Lock status polling interval in seconds                  |
| `unlockMode`   | text    | No       | `UNLOCK` | How the lock unlocks when the `lock` channel gets `OFF`  |

The `unlockMode` applies to the `lock` channel only.
The `action` channel, the Tedee app, the keypad and the button of the lock are not affected.

| `unlockMode`     | Lock is locked                                            | Lock is already unlocked |
|------------------|-----------------------------------------------------------|--------------------------|
| `UNLOCK`         | Unlocks, and pulls the spring if auto pull spring is on   | Nothing                  |
| `UNLOCK_NO_PULL` | Unlocks without pulling the spring                        | Nothing                  |
| `UNLOCK_OR_PULL` | Unlocks, and pulls the spring if auto pull spring is on   | Pulls the spring         |

In the UI, select the mode as "Unlock Mode" in the configuration of the Lock Thing.
In a `.things` file, add the parameter to the Lock Thing:

```java
Thing lock frontdoor "Front Door" [
    deviceId=123456,
    unlockMode="UNLOCK_NO_PULL"
]
```

With `UNLOCK_OR_PULL`, an `OFF` command to a lock that is already unlocked can open the door, for example when a rule sends `OFF` twice.

### Tedee Keypad

Keypad state is available through the Tedee Cloud API. The keypad is paired
with a lock; PINs are managed on the lock rather than by sending commands to
the keypad itself.

| Parameter  | Type    | Required | Default | Description                 |
|------------|---------|---------:|--------:|-----------------------------|
| `keypadId` | integer | Yes      | —       | Numeric Tedee keypad ID     |

## Channels

The Lock Thing exposes the following channels.

### Lock Control

| Channel ID | Item Type | Read | Command                                                      | Description                     |
|------------|-----------|-----:|--------------------------------------------------------------|---------------------------------|
| `lock`     | Switch    | Yes  | `ON` / `OFF`                                                 | Lock or unlock the Tedee lock   |
| `action`   | String    | No   | `LOCK`, `UNLOCK`, `UNLOCK_NO_PULL`, `UNLOCK_OR_PULL`, `PULL` | Execute a specific Tedee action |

The `lock` channel is the simple Switch interface:

- `ON` → `LOCK`
- `OFF` → the configured `unlockMode`, by default the normal `UNLOCK`

The `action` channel provides explicit actions:

- `LOCK`
- `UNLOCK`
- `UNLOCK_NO_PULL`
- `UNLOCK_OR_PULL`
- `PULL`

When the Tedee lock has automatic pull spring enabled, normal `UNLOCK` can also perform the pull spring operation.
`UNLOCK_NO_PULL` unlocks without pulling the spring.

### Keypad State

The Cloud API exposes these read-only keypad channels. The Local Bridge API
does not expose a separate keypad device endpoint.

| Channel ID         | Item Type | Description                     |
|--------------------|-----------|---------------------------------|
| `battery`          | Number    | Keypad battery level in percent |
| `keypad-connected` | Switch    | Whether the keypad is connected |
| `connected-lock`   | String    | Name of the paired Tedee lock   |

A keypad is configured below the Cloud Bridge using its numeric Tedee ID:

```java
Thing keypad frontdoor-keypad "Front Door Keypad" [
    keypadId=987654
]
```

The keypad is paired with a lock in Tedee app or webportal; it can not be configured further in Openhab.

### PIN Management

The Lock Thing provides Thing actions to create, list and delete PINs.
In the UI, open the Lock Thing and select an entry in its "Actions" section.
A PIN can be created with or without an access window; the form with the access window offers date pickers, and the daily times are entered such as `08:00`.

| Action                                  | Result                                                                      |
|-----------------------------------------|-----------------------------------------------------------------------------|
| `listPins()`                            | ID and name of each PIN, for example `1: Cleaner, 2: Guest`, or `NONE`      |
| `deletePin(pinId)`                      | `DELETED`; `pinId` is the ID shown by `listPins()`, not the PIN code        |
| `createPin(...)`                        | `CREATED`; see [PIN Creation](#pin-creation)                                |

PINs are entered on a Tedee Keypad, so pair one with the Lock before managing PINs.
Without a keypad, PIN requests can fail, for example with `NOT_CONFIGURED` or HTTP status 428.

If an action fails, its result starts with `ERROR:` and gives the reason.
The binding never reads the codes of existing PINs, so a forgotten PIN has to be deleted and created again.
A new PIN is visible while it is typed into the form.

The local Tedee Bridge reads about 5 PINs per second from the Lock and handles one request at a time, so listing many PINs takes a while.
openHAB allows every signed-in user to run Thing actions, not only administrators.

### PIN Creation

PINs are created on a Lock Thing with the `createPin` Thing action, through either the Cloud API or the Local Bridge API.
The PIN is passed directly to the binding, so it is not sent as an Item command and does not appear on the event bus or in the event log (`events.log`).

The action is available in two forms for rules:

| Action                                                                                      | Description                                            |
|---------------------------------------------------------------------------------------------|--------------------------------------------------------|
| `createPin(pin, alias)`                                                                     | Creates a PIN that is valid at any time                |
| `createPin(pin, alias, startDate, endDate, dayStartTime, dayEndTime, weekdays)`             | Creates a PIN that is only valid in an access window   |

All parameters are strings.
The access window parameters are optional; pass `null` or an empty string for no limit:

| Parameter                      | Format                                                                                                    |
|--------------------------------|-----------------------------------------------------------------------------------------------------------|
| `startDate`, `endDate`         | ISO-8601 date-time, for example `2026-01-01T08:00` or `2026-01-01T08:00:00+01:00`                         |
| `dayStartTime`, `dayEndTime`   | time of day, for example `08:00` or `18:30:00`                                                            |
| `weekdays`                     | comma-separated day numbers from `1` (Monday) to `7` (Sunday), for example `1,2,5`                        |

A date without offset, such as `2026-01-01T08:00`, is interpreted in the time zone configured in openHAB's regional settings.
The daily times are applied by the Lock in its own time zone and are sent unchanged.
`endDate` must be after `startDate`.
The same format is used for both APIs; the binding converts the values for the API of the Lock's bridge.

The request is checked against the rules of the API used by the Lock's bridge before it is sent:

| Parameter                      | Local Bridge API                                            | Cloud API                                                                   |
|--------------------------------|-------------------------------------------------------------|-----------------------------------------------------------------------------|
| `pin`                          | 5 to 8 digits                                               | 5 to 8 digits, at least 3 different digits, no ascending or descending run  |
| `alias`                        | optional, at most 32 bytes                                  | required                                                                    |
| `startDate`, `endDate`         | between 1970 and 2038                                       | any date                                                                    |
| `dayStartTime`, `dayEndTime`   | not `00:00`; `dayEndTime` must not be before `dayStartTime` | no further restriction                                                      |

The local Bridge API treats a daily time of `00:00` as no limit, so the binding rejects it for local bridges.
Omit the time if you do not need that limit, or use `00:00:01` as the start or `23:59:59` as the end.

The action waits for the Tedee API and returns `CREATED`, or an error with the reason, for example `ERROR: invalid PIN request: an alias is required by the Tedee Cloud API`.
The same result is published on the read-only `pin-result` channel; neither contains the PIN.

Example in a Rules DSL rule:

```java
val tedee = getActions("tedee", "tedee:lock:home:frontdoor")
val result = tedee.createPin("827364", "Cleaner", "2026-01-01T00:00", "2026-06-30T23:59", "08:00", "18:00", "1,2,3,4,5")
logInfo("tedee", "PIN creation: " + result)
```

Example in a JavaScript rule:

```javascript
const tedee = actions.thingActions("tedee", "tedee:lock:home:frontdoor");
const result = tedee.createPin("827364", "Cleaner");
```

In the rule editor of the UI, the actions are available as Thing actions of the Lock.
There, the access window is also available with date inputs instead of text (`createPinWithAccessWindow`).

A PIN written into a rule, a script or the action input of a UI rule is stored in plaintext in that rule.
Restrict access to the rule files and the openHAB configuration accordingly, or pass the PIN in from another source instead of writing it into the rule.

### Lock State

| Channel ID   | Item Type | Description                                              |
|--------------|-----------|----------------------------------------------------------|
| `state`      | String    | Internal Tedee lock state                                |
| `door-state` | String    | Door sensor state, if supported by the lock/sensor setup |
| `battery`    | Number    | Battery level in percent                                 |
| `charging`   | Switch    | Whether the lock is charging                             |
| `jammed`     | Switch    | Whether the lock reports a jam                           |
| `connected`  | Switch    | Whether the lock is connected to its Tedee transport     |

### Tedee Lock States

| State | Meaning           |
|------:|-------------------|
| `0`   | `UNCALIBRATED`    |
| `1`   | `CALIBRATION`     |
| `2`   | `OPEN`            |
| `3`   | `PARTIALLY_OPEN`  |
| `4`   | `OPENING`         |
| `5`   | `CLOSING`         |
| `6`   | `CLOSED`          |
| `7`   | `PULL_SPRING`     |
| `8`   | `PULLING`         |
| `9`   | `UNKNOWN`         |
| `255` | `UNPULLING`       |

### Tedee Door States

| Value | Meaning        |
|------:|----------------|
| `0`   | `NOT_PAIRED`   |
| `1`   | `UNKNOWN`      |
| `2`   | `OPENED`       |
| `3`   | `CLOSED`       |

A physical door sensor is required for meaningful door-state testing.

### Device Settings

The following Tedee device settings are exposed as read-only channels:

| Channel ID                   | Item Type | Description                       |
|------------------------------|-----------|-----------------------------------|
| `auto-lock-enabled`          | Switch    | Automatic lock enabled            |
| `auto-lock-delay`            | Number    | Automatic lock delay              |
| `auto-lock-implicit-enabled` | Switch    | Implicit automatic lock enabled   |
| `auto-lock-implicit-delay`   | Number    | Implicit automatic lock delay     |
| `pull-spring-enabled`        | Switch    | Pull spring feature enabled       |
| `pull-spring-duration`       | Number    | Pull spring duration              |
| `auto-pull-spring-enabled`   | Switch    | Automatic pull spring enabled     |
| `postponed-lock-enabled`     | Switch    | Postponed lock enabled            |
| `postponed-lock-delay`       | Number    | Postponed lock delay              |
| `button-lock-enabled`        | Switch    | Physical button locking enabled   |
| `button-unlock-enabled`      | Switch    | Physical button unlocking enabled |

These settings are read from the Tedee lock response and refreshed by polling or `REFRESH`.
Writing settings is not currently implemented.

### Thing Properties

The Lock Thing exposes these properties:

| Property          | Description                                         |
|-------------------|-----------------------------------------------------|
| `name`            | Tedee lock name                                     |
| `serialNumber`    | Tedee serial number                                 |
| `deviceType`      | Tedee device type                                   |
| `firmwareVersion` | Firmware/software version reported by the Tedee API |

## Text `.things` Configuration

### Local Tedee Bridge

```java
Bridge tedee:local-bridge:home "Tedee Bridge" [
    ip="BRIDGE_IP",
    port=80,
    apiToken="YOUR_API_TOKEN",
    pollInterval=300
] {
    Thing lock lockname "lock label" [
        deviceId=XXX,
        pollInterval=300,
        unlockMode="UNLOCK"
    ]
}
```

### Tedee Cloud

```java
Bridge tedee:cloud-bridge:cloud "Tedee Cloud" [
    personalAccessKey="YOUR_PERSONAL_ACCESS_KEY",
    pollInterval=300
] {
    Thing lock lockname "Lock label" [
        deviceId=XXXX,
        pollInterval=300,
        unlockMode="UNLOCK"
    ]
}
```

The `unlockMode` can be omitted; see [Tedee Lock](#tedee-lock) for its values.

## Items

Channels need to be linked to Items before their states are consumed by openHAB rules, UI pages or other automation.

### Main Lock Items

| Item               | Type   | Channel      | Description            |
|--------------------|--------|--------------|------------------------|
| `Tedee_Lock`       | Switch | `lock`       | Lock/unlock control    |
| `Tedee_State`      | String | `state`      | Lock state             |
| `Tedee_Door_State` | String | `door-state` | Door sensor state      |
| `Tedee_Battery`    | Number | `battery`    | Battery level          |
| `Tedee_Charging`   | Switch | `charging`   | Charging state         |
| `Tedee_Jammed`     | Switch | `jammed`     | Jam status             |
| `Tedee_Connected`  | Switch | `connected`  | Connection status      |
| `Tedee_Action`     | String | `action`     | Explicit Tedee actions |

### Main Lock Items Example

```java
Switch Tedee_Lock "Lock" {channel="tedee:lock:home:locknamehome:lock"}
String Tedee_State "Lock State [%s]" {channel="tedee:lock:home:locknamehome:state"}
String Tedee_Door_State "Door State [%s]" {channel="tedee:lock:home:locknamehome:door-state"}
Number Tedee_Battery "Battery [%.0f %%]" {channel="tedee:lock:home:locknamehome:battery"}
Switch Tedee_Charging "Charging" {channel="tedee:lock:home:locknamehome:charging"}
Switch Tedee_Jammed "Jammed" {channel="tedee:lock:home:locknamehome:jammed"}
Switch Tedee_Connected "Connected" {channel="tedee:lock:home:locknamehome:connected"}
String Tedee_Action "Action" {channel="tedee:lock:home:locknamehome:action"}
```

The same Item definitions can be used for a Cloud Lock by replacing the Thing UID:

```text
tedee:lock:cloud:locknamecloud:<channel>
```

For example:

```java
Switch Tedee_Cloud_Connected "Cloud Lock Connected" {channel="tedee:lock:cloud:locknamecloud:connected"}
```

### Device Settings Items

| Item                            | Type   | Channel                      | Description                   |
|---------------------------------|--------|------------------------------|-------------------------------|
| `Tedee_AutoLockEnabled`         | Switch | `auto-lock-enabled`          | Automatic lock                |
| `Tedee_AutoLockDelay`           | Number | `auto-lock-delay`            | Automatic lock delay          |
| `Tedee_AutoLockImplicitEnabled` | Switch | `auto-lock-implicit-enabled` | Implicit automatic lock       |
| `Tedee_AutoLockImplicitDelay`   | Number | `auto-lock-implicit-delay`   | Implicit automatic lock delay |
| `Tedee_PullSpringEnabled`       | Switch | `pull-spring-enabled`        | Pull spring enabled           |
| `Tedee_PullSpringDuration`      | Number | `pull-spring-duration`       | Pull spring duration          |
| `Tedee_AutoPullSpringEnabled`   | Switch | `auto-pull-spring-enabled`   | Automatic pull spring         |
| `Tedee_PostponedLockEnabled`    | Switch | `postponed-lock-enabled`     | Postponed locking             |
| `Tedee_PostponedLockDelay`      | Number | `postponed-lock-delay`       | Postponed lock delay          |
| `Tedee_ButtonLockEnabled`       | Switch | `button-lock-enabled`        | Button locking                |
| `Tedee_ButtonUnlockEnabled`     | Switch | `button-unlock-enabled`      | Button unlocking              |

### Device Settings Items Example

```java
Switch Tedee_AutoLockEnabled "Auto Lock Enabled" {channel="tedee:lock:home:locknamehome:auto-lock-enabled"}
Number Tedee_AutoLockDelay "Auto Lock Delay" {channel="tedee:lock:home:locknamehome:auto-lock-delay"}
Switch Tedee_PullSpringEnabled "Pull Spring Enabled" {channel="tedee:lock:home:locknamehome:pull-spring-enabled"}
Number Tedee_PullSpringDuration "Pull Spring Duration" {channel="tedee:lock:home:locknamehome:pull-spring-duration"}
Switch Tedee_Tedee_AutoLockImplicitEnabled "Auto Lock Implicit Enabled" {channel="tedee:lock:home:locknamehome:auto-lock-implicit-enabled"}
Number Tedee_AutoLockImplicitDelay "Auto Lock Implicit Delay" {channel="tedee:lock:home:locknamehome:auto-lock-implicit-delay"}
Switch Tedee_AutoPullSpringEnabled "Auto Pull Spring Enabled" {channel="tedee:lock:home:locknamehome:auto-pull-spring-enabled"}
Switch Tedee_PostponedLockEnabled "Postponed Lock Enabled" {channel="tedee:lock:home:locknamehome:postponed-lock-enabled"}
Number Tedee_PostponedLockDelay "Postponed Lock Delay" {channel="tedee:lock:home:locknamehome:postponed-lock-delay"}
Switch Tedee_ButtonLockEnabled "Button Lock Enabled" {channel="tedee:lock:home:locknamehome:button-lock-enabled"}
Switch Tedee_ButtonUnlockEnabled "Button Unlock Enabled" {channel="tedee:lock:home:locknamehome:button-unlock-enabled"}
```

## Commands

### Explicit Actions Through the Action Channel

The action Item accepts:

```text
LOCK
UNLOCK
UNLOCK_NO_PULL
PULL
```

`UNLOCK_NO_PULL` is useful when automatic pull spring is enabled but the desired operation is to unlock without pulling the spring.

The Tedee APIs return an acknowledgement as soon as the operation has started.
The final state is reported later through polling and/or local callback events.

## Rules Examples

### Unlock Without Pull

DSL-style rule:

```java
sendCommand(Tedee_Action, "UNLOCK_NO_PULL")
```

### Lock

```java
sendCommand(Tedee_Action, "LOCK")
```

### Pull Spring

```java
sendCommand(Tedee_Action, "PULL")
```

## Refresh

The binding supports `RefreshType`.

A linked Item can receive:

```text
openhab:send Tedee_Battery REFRESH
```

or:

```text
openhab:send Tedee_Action REFRESH
```

A refresh triggers a complete lock refresh rather than updating only the requested channel.
The API response contains multiple values, so all lock channels and properties are updated together.

Refreshing a keypad channel updates all keypads of the Tedee Cloud Bridge with a single request.
The name of the connected lock comes from the last successful poll of the bridge, because Tedee limits how often the lock list may be requested.

The default lock polling interval is currently 300 seconds.

## Local Webhooks

Webhooks apply to the local Tedee Bridge connection.

The binding contains an HTTP webhook endpoint:

```text
/tedee/webhook
```

The Tedee Bridge can POST status events to this endpoint.

### Callback Configuration

```json
{
  "url": "http://OPENHAB_IP:8080/tedee/webhook",
  "method": "POST",
  "headers": [
    {
      "X-Tedee-Webhook-Secret": "generated by the binding"
    }
  ]
}
```

The callback must point to the LAN address of the openHAB server, not `localhost` or `127.0.0.1`.
The local Bridge Handler generates a separate secret for each configured local bridge and validates it before applying webhook updates.
The handler also removes stale or duplicate binding callbacks.

### Implemented Webhook Events

The servlet processes:

```text
lock-status-changed
device-connection-changed
device-settings-changed
device-battery-level-changed
device-battery-start-charging
device-battery-stop-charging
device-battery-fully-charged
```

Example payload received from a real Tedee Bridge:

```json
{
  "event": "lock-status-changed",
  "timestamp": "2026-09-22T21:34:40.395Z",
  "data": {
    "deviceType": 2,
    "deviceId": XXX,
    "serialNumber": "XXXXXXX-000004",
    "state": 4,
    "jammed": 0,
    "source": 18,
    "user_id": 0,
    "doorState": 0
  }
}
```

The handler applies these values immediately:

- `state`
- `doorState`
- `jammed`

The normal polling/refresh mechanism remains available as the fallback for the corresponding values.

## Local API

The local binding communicates with the Tedee Bridge through:

```text
http://<BRIDGE-IP>/v1.0
```

### Main Local Endpoints

| Method   | Endpoint                        | Purpose                                                                    |
|----------|---------------------------------|----------------------------------------------------------------------------|
| `GET`    | `/v1.0/bridge`                  | Bridge status                                                              |
| `GET`    | `/v1.0/lock/{id}`               | Read one lock                                                              |
| `GET`    | `/v1.0/lock`                    | Read available locks for discovery                                         |
| `POST`   | `/v1.0/lock/{id}/lock`          | Lock                                                                       |
| `POST`   | `/v1.0/lock/{id}/unlock`        | Unlock                                                                     |
| `POST`   | `/v1.0/lock/{id}/pull`          | Pull spring                                                                |
| `POST`   | `/v1.0/lock/{id}/unlock?mode=3` | Unlock without pull                                                        |
| `POST`   | `/v1.0/lock/{id}/unlock?mode=4` | Decision whether unlock or pull action is performed, based on lockposition |
| `GET`    | `/v1.0/callback`                | Read callbacks                                                             |
| `POST`   | `/v1.0/callback`                | Register callback                                                          |
| `PUT`    | `/v1.0/callback/{callbackId}`   | Update callback                                                            |
| `DELETE` | `/v1.0/callback/{callbackId}`   | Remove callback                                                            |

The `mode=3` unlock operation is used for `UNLOCK_NO_PULL`.

Tedee documents lock, unlock and pull as asynchronous operations.
The initial HTTP response confirms that the operation has started; the final state can be observed through a subsequent refresh, polling cycle or callback event.

### Cloud Operations

The Cloud transport supports the same lock operations exposed by the local transport:

- `LOCK`
- `UNLOCK`
- `UNLOCK_NO_PULL`
- `PULL`

Cloud lock status is retrieved by polling. No local webhook or callback registration is required for Cloud Things.

### Cloud Discovery

The Cloud Bridge provides automatic lock discovery from the Tedee account.
Discovered locks use their Tedee `deviceId` as the representation property and are created below the Cloud Bridge.

## Local and Cloud in Parallel

Local and Cloud bridges can be configured at the same time.
For example, the same physical lock can be represented through both transports:

```text
Bridge tedee:local-bridge:home "Tedee Bridge" [
    ip="BRIDGE_IP",
    port=80,
    apiToken="YOUR_API_TOKEN",
    pollInterval=300
] {
    Thing lock lockname "Lock label" [
        deviceId=XXXXXX,
        pollInterval=300
    ]
}

Bridge tedee:cloud-bridge:cloud "Tedee Cloud" [
    personalAccessKey="YOUR_PERSONAL_ACCESS_KEY",
    pollInterval=300
] {
    Thing lock lockname "Lock label" [
        deviceId=XXXXXX,
        pollInterval=300
    ]
}
```

The two Things are independent and use different transport paths to the same Tedee device.
The api token for the local bridge can be extracted from the bridge in your tedee APP.
The Personal Access Key can be retrieved from the tedee web.

## Known Limitations

- Door state cannot be fully validated as no supported door sensor available.
- Additional device information such as RSSI and device revision is not currently exposed as channels or properties.
- Device settings are currently read-only.
- Local webhook processing is currently focused on `lock-status-changed`; other documented webhook events continue to be handled through polling/refresh.

## References

### Tedee

- [Tedee Bridge API](https://github.com/tedee-com/tedee-documentation)
- [Tedee Bridge API – getting started](https://github.com/tedee-com/tedee-documentation/blob/master/bridge-api/overview/getting_started.md)
- [Tedee Bridge API – lock operations](https://github.com/tedee-com/tedee-documentation/blob/master/bridge-api/howtos/operate_locks.md)
- [Tedee Bridge API – webhook events](https://github.com/tedee-com/tedee-documentation/blob/master/bridge-api/webhooks/events.md)

## Full example

The following example shows a local Tedee Bridge and a Tedee Cloud Bridge. The same lock may be configured through both transports; use separate Thing and Item names for each representation.

### `tedee.things`

```text
Bridge tedee:local-bridge:home "Tedee Bridge" [
    ip="192.168.1.50",
    port=80,
    apiToken="YOUR_API_TOKEN",
    pollInterval=300
] {
    Thing lock frontdoor "Front Door" [
        deviceId=123456,
        pollInterval=300,
        unlockMode="UNLOCK_NO_PULL"
    ]
}

Bridge tedee:cloud-bridge:account "Tedee Cloud" [
    personalAccessKey="YOUR_PERSONAL_ACCESS_KEY",
    pollInterval=300
] {
    Thing lock frontdoor-cloud "Front Door (Cloud)" [
        deviceId=123456,
        pollInterval=300
    ]

    Thing keypad frontdoor-keypad "Front Door Keypad" [
        keypadId=987654
    ]
}
```

The bridge IDs (`home` and `account`) and lock IDs (`frontdoor` and `frontdoor-cloud`) are examples. Replace the credentials and `deviceId` with values from your installation. For a local-only setup, omit the cloud bridge and its child Thing.

### `tedee.items`

```text
Group gTedee "Tedee Locks"

Switch TedeeFrontDoorLock "Front Door Lock" (gTedee) {channel="tedee:lock:home:frontdoor:lock"}
String TedeeFrontDoorState "Front Door State [%s]" (gTedee) {channel="tedee:lock:home:frontdoor:state"}
String TedeeFrontDoorDoorState "Front Door Door State [%s]" (gTedee) {channel="tedee:lock:home:frontdoor:door-state"}
Number TedeeFrontDoorBattery "Front Door Battery [%d %%]" (gTedee) {channel="tedee:lock:home:frontdoor:battery"}
Switch TedeeFrontDoorCharging "Front Door Charging" (gTedee) {channel="tedee:lock:home:frontdoor:charging"}
Switch TedeeFrontDoorJammed "Front Door Jammed" (gTedee) {channel="tedee:lock:home:frontdoor:jammed"}
Switch TedeeFrontDoorConnected "Front Door Connected" (gTedee) {channel="tedee:lock:home:frontdoor:connected"}
String TedeeFrontDoorAction "Front Door Action [%s]" (gTedee) {channel="tedee:lock:home:frontdoor:action"}
Switch TedeeFrontDoorAutoLockEnabled "Front Door Auto-Lock" (gTedee) {channel="tedee:lock:home:frontdoor:auto-lock-enabled"}
Number TedeeFrontDoorAutoLockDelay "Front Door Auto-Lock Delay [%d s]" (gTedee) {channel="tedee:lock:home:frontdoor:auto-lock-delay"}
String TedeeFrontDoorPinResult "Front Door PIN Result [%s]" (gTedee) {channel="tedee:lock:home:frontdoor:pin-result"}
Switch TedeeCloudFrontDoorLock "Front Door Lock (Cloud)" {channel="tedee:lock:account:frontdoor-cloud:lock"}
String TedeeCloudFrontDoorState "Front Door State (Cloud) [%s]" {channel="tedee:lock:account:frontdoor-cloud:state"}
Number TedeeFrontDoorKeypadBattery "Front Door Keypad Battery [%d %%]" {channel="tedee:keypad:account:frontdoor-keypad:battery"}
Switch TedeeFrontDoorKeypadConnected "Front Door Keypad Connected" {channel="tedee:keypad:account:frontdoor-keypad:keypad-connected"}
String TedeeFrontDoorKeypadLock "Front Door Keypad Lock [%s]" {channel="tedee:keypad:account:frontdoor-keypad:connected-lock"}
```

The `lock` channel accepts `ON` and `OFF` commands. Use the `action` channel to send the string commands `LOCK`, `UNLOCK`, `UNLOCK_NO_PULL`, `UNLOCK_OR_PULL`, or `PULL`.

### `tedee.sitemap`

```text
sitemap tedee label="Tedee Locks" {
    Frame label="Front Door (Local)" {
        Switch item=TedeeFrontDoorLock label="Lock"
        Selection item=TedeeFrontDoorAction label="Action" mappings=[
            LOCK="Lock",
            UNLOCK="Unlock",
            UNLOCK_NO_PULL="Unlock without pull",
            UNLOCK_OR_PULL="Unlock or pull",
            PULL="Pull"
        ]
        Text item=TedeeFrontDoorState label="Lock state"
        Text item=TedeeFrontDoorDoorState label="Door state"
        Default item=TedeeFrontDoorBattery label="Battery"
        Text item=TedeeFrontDoorCharging label="Charging"
        Text item=TedeeFrontDoorJammed label="Jammed"
        Text item=TedeeFrontDoorConnected label="Connected"
        Text item=TedeeFrontDoorAutoLockEnabled label="Auto-lock enabled"
        Text item=TedeeFrontDoorAutoLockDelay label="Auto-lock delay"
        Text item=TedeeFrontDoorPinResult label="PIN result"
    }
    Frame label="Front Door (Cloud)" {
        Switch item=TedeeCloudFrontDoorLock label="Lock"
        Text item=TedeeCloudFrontDoorState label="Lock state"
        Default item=TedeeFrontDoorKeypadBattery label="Keypad battery"
        Text item=TedeeFrontDoorKeypadConnected label="Keypad connected"
        Text item=TedeeFrontDoorKeypadLock label="Keypad lock"
    }
}
```
