# UnifiedPush Notifications

This add-on sends push notifications from openHAB rules to mobile devices via [UnifiedPush](https://unifiedpush.org/) / WebPush, without Firebase and without openHAB Cloud.
The openHAB server sends the encrypted notification directly to the push service the device has chosen (e.g. ntfy, Mozilla Autopush, Nextcloud).

It is based on the open standards [RFC 8030](https://www.rfc-editor.org/rfc/rfc8030) (Web Push), [RFC 8291](https://www.rfc-editor.org/rfc/rfc8291) (message encryption) and [RFC 8292](https://www.rfc-editor.org/rfc/rfc8292) (VAPID).

> **Note:** This add-on is under development.

## Configuration

The add-on is configured in the UI under **Settings → Add-on Settings → UnifiedPush Notifications**.

| Parameter               | Default                   | Description                                                                                                  |
|-------------------------|---------------------------|--------------------------------------------------------------------------------------------------------------|
| `vapidSubject`          | `https://www.openhab.org` | Contact for push service operators, sent as VAPID `sub` claim. Must be a `mailto:` or `https:` URL.          |
| `ttl`                   | `86400`                   | How long (in seconds) the push service keeps an undelivered notification.                                    |
| `maxDevicesPerUser`     | `20`                      | Maximum number of devices a single user can register.                                                        |
| `deviceExpiryDays`      | `180`                     | Devices that have not registered again for this many days are removed. `0` keeps them forever.               |
| `historySize`           | `100`                     | Number of notifications kept per user and for broadcasts (in memory only).                                   |
| `historyMaxAgeDays`     | `30`                      | Notifications older than this (in days) are removed from the history.                                        |
| `allowHttpEndpoints`    | `false`                   | Allow push endpoints without TLS. Only for local test push servers.                                          |
| `allowPrivateEndpoints` | `false`                   | Allow push endpoints in private, loopback or link-local networks, e.g. a self-hosted ntfy server in the LAN. |

The notification history is kept in memory only and is lost when openHAB restarts.

Clients register again every time the app starts.
The time of the last registration is used to remove devices that are no longer in use (`deviceExpiryDays`).
Devices whose subscription has been removed at the push service are removed automatically when the next notification is sent.

## Console

Registered devices can be listed and removed on the openHAB console:

```shell
openhab:unifiedpush devices list [<user>]
openhab:unifiedpush devices remove <user> <deviceId>
openhab:unifiedpush devices removeall <user>
```

## REST API

Apps use the REST API under `/rest/unifiedpush` to register their devices and to fetch missed notifications.
All endpoints except `GET /vapid` require an authenticated openHAB user, e.g. via an API token or OAuth.

| Endpoint                        | Description                                                                                  |
|---------------------------------|----------------------------------------------------------------------------------------------|
| `GET /vapid`                    | The VAPID public key the app subscribes with at its push service.                            |
| `POST /devices`                 | Registers a device of the current user or updates its registration.                          |
| `GET /devices`                  | The devices of the current user; administrators get the devices of all users.                |
| `DELETE /devices/{deviceId}`    | Removes a device of the current user; administrators can remove other devices with `?user=`. |
| `POST /devices/{deviceId}/test` | Sends a test notification to a device of the current user.                                   |
| `GET /notifications`            | The recent notifications of the current user and the broadcasts, newest first.               |
| `GET /notifications/{id}`       | A single notification, e.g. the complete version of a shortened one.                         |

`GET /notifications` returns the same list format as openHAB Cloud and takes the optional parameters `limit` (default 20, at most 100), `skip` and `since`.
`since` is an ISO 8601 time like `2026-12-10T08:00:00.000Z`; only notifications created after it are returned.
The endpoint is meant for catching up, e.g. when the app starts, not for polling: the notifications themselves arrive by push.

### Integrating an App

An app receives the notifications through a UnifiedPush distributor on the phone, e.g. [ntfy](https://ntfy.sh), and talks to openHAB as follows:

1. Call `GET /vapid` to find out whether the add-on is available.
   It needs no authentication and returns 404 if the add-on is not installed or not running.
1. Subscribe at the distributor with the VAPID public key and get an endpoint URL.
   For the message encryption ([RFC 8291](https://www.rfc-editor.org/rfc/rfc8291)) the app needs a P-256 key pair and 16 random bytes as authentication secret; UnifiedPush connector libraries usually provide them.
1. Register with `POST /devices`, using a `deviceId` that the app generates once and keeps.
   Register again on every app start and whenever the distributor issues a new endpoint or `GET /vapid` returns a different key; the same `deviceId` replaces the old registration, and devices that do not register for `deviceExpiryDays` are removed.
1. Decrypt incoming push messages; each one is a single entry in the format of `GET /notifications`.
   If it contains `"truncated": true`, fetch the complete entry with `GET /notifications/{id}`.
1. On app start, fetch missed notifications with `GET /notifications?since=<created of the newest known entry>` and skip entries whose `_id` is already known.

On 404 from `GET /vapid`, 401 or 403, apps should not retry periodically, but check again on the next occasion such as an app start or a change of the server connection.

For trying it out without an app, the calls look like this; the `p256dh` and `auth` values are the public key (65 bytes, uncompressed) and the authentication secret, both base64url-encoded (the example uses the test values from RFC 8291, Appendix A):

```shell
OH=http://openhab:8080/rest/unifiedpush
TOKEN=oh.mytoken.xxxxxxxx

curl "$OH/vapid"

curl -X POST "$OH/devices" -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{
  "deviceId": "test-1", "endpoint": "https://ntfy.sh/upAbCdEf123456",
  "p256dh": "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4",
  "auth": "BTBZMqHH6r4Tts7J_aSIgg", "deviceName": "Test device", "platform": "curl" }'

curl -X POST "$OH/devices/test-1/test" -H "Authorization: Bearer $TOKEN"

curl "$OH/notifications?limit=5" -H "Authorization: Bearer $TOKEN"

curl -X DELETE "$OH/devices/test-1" -H "Authorization: Bearer $TOKEN"
```

The test notification is visible as an encrypted message at the ntfy topic; the response of the test call contains the HTTP status of the push service.

## Rule Actions

The actions have the same parameters as the notification actions of the [openHAB Cloud Connector](https://www.openhab.org/addons/integrations/openhabcloud/), but their own names, so both add-ons can be used side by side.
The recipient is an **openHAB user name**, not the e-mail address of an openHAB Cloud account.

All actions return immediately; the notifications are sent in the background.
Every notification is also stored in the history, also for users without a registered device.
Notifications without a user or for unknown users are dropped; they are never sent to all users instead.

| Action                                                                     | Description                                                                 |
|----------------------------------------------------------------------------|-----------------------------------------------------------------------------|
| `sendUnifiedPushNotification(user, message[, icon, tag[, title, ...]])`    | Sends a notification to the devices of a user.                              |
| `sendBroadcastUnifiedPushNotification(message[, icon, tag[, title, ...]])` | Sends a notification to the devices of all users.                           |
| `sendUnifiedPushLogNotification(message[, icon, tag])`                     | Adds an entry to the history of all users, without a push.                  |
| `hideUnifiedPushNotificationByReferenceId(user, referenceId)`              | Hides the notifications with this reference id on the devices of a user.    |
| `hideBroadcastUnifiedPushNotificationByReferenceId(referenceId)`           | Hides the notifications with this reference id on the devices of all users. |
| `hideUnifiedPushNotificationByTag(user, tag)`                              | Hides the notifications with this tag on the devices of a user.             |
| `hideBroadcastUnifiedPushNotificationByTag(tag)`                           | Hides the notifications with this tag on the devices of all users.          |

The long form of the send actions has the parameters `title, referenceId, onClickAction, mediaAttachmentUrl, actionButton1, actionButton2, actionButton3` after `tag`.

The optional parameters can be `null`:

- `icon`, `tag`, `title`: shown with the notification. Notifications tagged `critical` or `alarm` are sent with high urgency.
- `referenceId`: a newer notification with the same reference id replaces the older one, also when it has not been delivered yet.
- `onClickAction`: what happens when the notification is clicked, e.g. `ui:/page/garage` or `https://example.org`.
- `mediaAttachmentUrl`: an image shown with the notification, either a URL or `item:<name>` of an Image item.
  The device downloads the image itself.
- `actionButton1` to `actionButton3`: buttons in the format `Label=action`, e.g. `Close=command:GarageDoor:DOWN`, `Open page=ui:/page/garage` or `Website=https://example.org`.

A notification must fit into about 4 KB.
If it is larger, the buttons and the image are left out first, then the message is shortened, and the device can fetch the complete notification from openHAB.

### DSL Rules

```java
rule "Garage door open"
when
    Item GarageDoor changed to OPEN
then
    sendUnifiedPushNotification("alice", "Garage door open", "garage", "warning", "Garage", "garage-door",
        "ui:/page/garage", "item:Cam_Snapshot", "Close=command:GarageDoor:DOWN", null, null)
end

rule "Garage door closed"
when
    Item GarageDoor changed to CLOSED
then
    hideUnifiedPushNotificationByReferenceId("alice", "garage-door")
end
```

### JavaScript

```javascript
actions.UnifiedPushAction.sendBroadcastUnifiedPushNotification("Water leak in the basement", "water", "alarm");
```
