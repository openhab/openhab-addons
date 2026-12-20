# UnifiedPush Notifications

This add-on sends push notifications from openHAB rules to mobile devices via [UnifiedPush](https://unifiedpush.org/) / WebPush, without Firebase and without openHAB Cloud.
The openHAB server sends the encrypted notification directly to the push service the device has chosen (e.g. ntfy, Mozilla Autopush, Nextcloud).

It is based on the open standards [RFC 8030](https://www.rfc-editor.org/rfc/rfc8030) (Web Push), [RFC 8291](https://www.rfc-editor.org/rfc/rfc8291) (message encryption) and [RFC 8292](https://www.rfc-editor.org/rfc/rfc8292) (VAPID).

> **Note:** This add-on is under development.
> Device registration and the notification actions are not available yet.

## Configuration

The add-on is configured in the UI under **Settings → Add-on Settings → UnifiedPush Notifications**.

| Parameter               | Default                   | Description                                                                                                  |
|-------------------------|---------------------------|--------------------------------------------------------------------------------------------------------------|
| `vapidSubject`          | `https://www.openhab.org` | Contact for push service operators, sent as VAPID `sub` claim. Must be a `mailto:` or `https:` URL.          |
| `ttl`                   | `86400`                   | How long (in seconds) the push service keeps an undelivered notification.                                    |
| `maxDevicesPerUser`     | `20`                      | Maximum number of devices a single user can register.                                                        |
| `historySize`           | `100`                     | Number of notifications kept per user and for broadcasts (in memory only).                                   |
| `historyMaxAgeDays`     | `30`                      | Notifications older than this (in days) are removed from the history.                                        |
| `allowHttpEndpoints`    | `false`                   | Allow push endpoints without TLS. Only for local test push servers.                                          |
| `allowPrivateEndpoints` | `false`                   | Allow push endpoints in private, loopback or link-local networks, e.g. a self-hosted ntfy server in the LAN. |

The notification history is kept in memory only and is lost when openHAB restarts.
