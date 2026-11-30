# Snapcast Binding

This binding controls a [Snapcast](https://github.com/badaix/snapcast) multiroom audio server.
It connects to the JSON-RPC control interface (TCP) of the Snapserver and exposes groups and clients as things.
Changes made elsewhere (Snapdroid, web app, other controllers) are pushed by the server and reflected in openHAB immediately.

## Supported Things

| Thing type | Description                                                         |
|------------|---------------------------------------------------------------------|
| `server`   | Bridge: the Snapcast server                                         |
| `group`    | A Snapcast group (clients playing the same stream)                  |
| `client`   | A Snapcast client (snapclient): name, mute, volume, details         |

Groups and clients are independent things below the bridge.
A client can move between groups on the server; its current group is available in the `group` channel.

## Discovery

There is no automatic discovery.
Things are configured manually.
The IDs of groups and clients can be obtained with

```shell
echo '{"id":1,"jsonrpc":"2.0","method":"Server.GetStatus"}' | nc <server> 1705
```

## Thing Configuration

### `server` (Bridge)

| Name              | Type    | Description                                              | Default | Required | Advanced |
|-------------------|---------|----------------------------------------------------------|---------|----------|----------|
| hostname          | text    | Hostname or IP address of the Snapcast server            | N/A     | yes      | no       |
| port              | integer | TCP port of the JSON-RPC control interface               | 1705    | no       | yes      |
| reconnectInterval | integer | Seconds to wait before reconnecting after a lost link    | 15      | no       | yes      |

### `group`

| Name | Type | Description                | Default | Required | Advanced |
|------|------|----------------------------|---------|----------|----------|
| id   | text | The Snapcast group ID      | N/A     | yes      | no       |

### `client`

| Name | Type | Description                                                  | Default | Required | Advanced |
|------|------|--------------------------------------------------------------|---------|----------|----------|
| id   | text | The Snapcast client ID (usually the MAC address or hostID)   | N/A     | yes      | no       |

## Channels

### `server`

| Channel   | Type   | Read/Write | Description                                  |
|-----------|--------|------------|----------------------------------------------|
| version   | String | R          | Snapserver version                           |
| host-name | String | R          | Host name of the server                      |
| streams   | String | R          | Comma separated list of the known stream IDs |

### `group`

| Channel | Type   | Read/Write | Description                                  |
|---------|--------|------------|----------------------------------------------|
| name    | String | RW         | Name of the group                            |
| stream  | String | RW         | ID of the stream played by the group         |
| mute    | Switch | RW         | Mutes the whole group (`ON` = muted)         |

### `client`

| Channel   | Type     | Read/Write | Description                                                        |
|-----------|----------|------------|--------------------------------------------------------------------|
| name      | String   | RW         | Name of the client                                                 |
| connected | Switch   | R          | `ON` if the client is connected to the server                      |
| mute      | Switch   | RW         | Mutes the client (`ON` = muted)                                    |
| volume    | Dimmer   | RW         | Volume in percent. `OFF` mutes, `ON` unmutes                       |
| latency   | Number   | RW         | Additional latency in milliseconds                                 |
| group     | String   | R          | ID of the group the client currently belongs to                    |
| ip        | String   | R          | IP address of the client                                           |
| version   | String   | R          | Snapclient version                                                 |
| last-seen | DateTime | R          | Time the client was last seen by the server                        |

The client things also provide the properties `hostName`, `mac`, `os` and `arch`.

## Full Example

### `snapcast.things`

```java
Bridge snapcast:server:main "Snapserver" [ hostname="192.168.178.28" ] {
    Thing group gruppe1 "Gruppe1" [ id="aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee" ]
    Thing client pihole "pihole" [ id="dc:a6:32:00:00:01" ]
    Thing client snapclient "snapclient" [ id="dc:a6:32:00:00:02" ]
}
```

### `snapcast.items`

```java
String Snapcast_Version "Snapserver [%s]" { channel="snapcast:server:main:version" }

String Snapcast_Gruppe1_Stream "Stream [%s]" { channel="snapcast:group:main:gruppe1:stream" }
Switch Snapcast_Gruppe1_Mute "Gruppe1 Mute" { channel="snapcast:group:main:gruppe1:mute" }

String Snapcast_Pihole_Name "Name [%s]" { channel="snapcast:client:main:pihole:name" }
Switch Snapcast_Pihole_Mute "pihole Mute" { channel="snapcast:client:main:pihole:mute" }
Dimmer Snapcast_Pihole_Volume "pihole Lautstärke [%d %%]" { channel="snapcast:client:main:pihole:volume" }
Switch Snapcast_Pihole_Connected "pihole verbunden" { channel="snapcast:client:main:pihole:connected" }
```

### `snapcast.sitemap`

```perl
sitemap snapcast label="Snapcast" {
    Frame label="Snapserver" {
        Text item=Snapcast_Version
        Selection item=Snapcast_Gruppe1_Stream
        Switch item=Snapcast_Gruppe1_Mute
    }
    Frame label="pihole" {
        Text item=Snapcast_Pihole_Name
        Switch item=Snapcast_Pihole_Mute
        Slider item=Snapcast_Pihole_Volume
        Text item=Snapcast_Pihole_Connected
    }
}
```
