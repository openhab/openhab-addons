# GoWA Binding

This binding sends WhatsApp messages through a self-hosted [GoWA](https://github.com/aldinokemal/go-whatsapp-web-multidevice) gateway (go-whatsapp-web-multidevice).
It talks to the gateway's documented REST API only, so it works with any GoWA installation.

GoWA v10.0.0 or newer is required, because the binding addresses a device of the gateway's multi-device API (`X-Device-Id` header and `/devices/{id}/status`).
The binding was tested with GoWA v10.8.0.

It is meant for notifications from rules, not as a chat interface.

Please note that GoWA is an unofficial WhatsApp client.
Automating a WhatsApp account is against WhatsApp's terms of use and the account may be banned.
Use a dedicated account, not your main number, and keep the message volume low.

## Supported Things

| Thing     | Type  | Description                                                  |
|-----------|-------|--------------------------------------------------------------|
| `gateway` | Thing | One WhatsApp device on a GoWA gateway, used to send messages |

## Discovery

There is no auto-discovery.
The gateway and its device have to be set up first, see the GoWA documentation.

## Thing Configuration

### `gateway` Thing Configuration

| Name             | Type    | Description                                                                         | Default | Required | Advanced |
|------------------|---------|-------------------------------------------------------------------------------------|---------|----------|----------|
| baseUrl          | text    | Base URL of the GoWA REST API, e.g. `https://gowa.example.org`                      | N/A     | yes      | no       |
| username         | text    | User name of the Basic Auth pair for this client                                    | N/A     | yes      | no       |
| password         | text    | Password of the Basic Auth pair                                                     | N/A     | yes      | no       |
| deviceId         | text    | Id of the gateway device that sends the messages (`X-Device-Id` header)             | N/A     | yes      | no       |
| defaultRecipient | text    | Phone number with country code, or full WhatsApp JID, used if no recipient is given | N/A     | no       | no       |
| refreshInterval  | integer | Seconds between checks of the device's connection state (minimum 10)                | 60      | no       | yes      |
| minSendInterval  | integer | Minimum seconds between two outgoing messages (0 to 60, 0 disables)                 | 3       | no       | yes      |

The Thing is `ONLINE` while the device is logged in and connected to WhatsApp.
It is `OFFLINE` if the gateway cannot be reached, the credentials are rejected or the device has not been paired.

## Channels

The binding currently has no channels.

## Rule Actions

Rule actions are available through the `gowa` scope of a `gateway` Thing.
Retrieve the actions with `getActions("gowa", "gowa:gateway:<id>")`.

| Action                                       | Description                                                                                         |
|----------------------------------------------|-----------------------------------------------------------------------------------------------------|
| `sendMessage(String text)`                   | Sends a text message to the default recipient. Returns the message id, or `null` if sending failed. |
| `sendMessage(String recipient, String text)` | Sends a text message. Returns the message id, or `null` if sending failed.                          |

Without a recipient, or with a `null` one, the configured default recipient is used.
Recipients are phone numbers with country code, without `+` or spaces, e.g. `491231234567`.
Failures are logged as warnings.

To avoid bursts that WhatsApp may treat as automated spam, an action waits until `minSendInterval` seconds have passed since the previous message, so a rule that sends several messages in a row is slowed down.
If the gateway answers with HTTP 429 (too many requests), the binding refuses further sends for the time given in the `Retry-After` header (60 seconds if absent); those actions return `null` immediately.

## Full Example

### Thing Configuration

```java
Thing gowa:gateway:house "WhatsApp" [
    baseUrl="https://gowa.example.org",
    username="openhab",
    password="<password>",
    deviceId="house",
    defaultRecipient="491231234567"
]
```

### Rule

```java
rule "Notify"
when
    Item Door changed to OPEN
then
    getActions("gowa", "gowa:gateway:house").sendMessage("The door is open")
end
```

## Securing the connection

The GoWA API can message any contact and log the linked device out.
Treat its credentials like an account key, and do not expose the gateway to the internet.
Three common ways to connect openHAB to the gateway are suggested below; pick what fits your setup.

### Same host without containers

GoWA is also available as a plain binary for Linux, macOS and Windows, which you can run directly or as a service.
If openHAB and the gateway run natively on the same host, bind the gateway to the loopback address, for example with `APP_HOST=127.0.0.1`, and use `http://127.0.0.1:3000` as `baseUrl`.
Nothing outside the host can then reach the API.
If only one of the two runs in a container, use the VPN option below or a network that both can reach, and do not publish the gateway on all interfaces.

### Shared Docker network

If openHAB and GoWA run as containers on the same host, put both on a dedicated Docker network that nothing else uses.
openHAB can then reach the gateway by its container name, for example `http://gowa:3000`, and the gateway does not need to be published outside the host.
Any container on that network can reach the API, so the credentials below are still needed.

### VPN or private network (for example Tailscale)

If openHAB and GoWA run on different machines, publish the gateway only on a private network, for example as its own Tailscale service over HTTPS.
Allow only the openHAB hosts to reach it, for example with an access rule that names a tag for them, and keep GoWA itself bound to a loopback address on its host.
Check your own policy file and the current Tailscale documentation for the exact syntax.

### Credentials and checks

- Create a separate Basic Auth pair on the gateway for openHAB; never reuse an administrator's credentials.
- Use HTTPS whenever the connection leaves the host.
- To check the setup, request `GET <baseUrl>/devices/<deviceId>/status` with the credentials; a working device reports `is_logged_in` as `true`.
- From a host that is not allowed to connect, the gateway must not answer.
