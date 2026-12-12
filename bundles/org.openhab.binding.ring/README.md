# Ring Binding

This is an experimental binding to the Ring.com API.
It currently supports a Ring account and is able to discover Ring Video Doorbells, Stick Up Cameras, Chimes, and other devices.
They need to be registered in the Ring account before they will be detected.

It currently does _not_ support live video streaming, but you can view recorded videos, if this service is enabled in the Ring account.

## Supported Things

The binding currently supports Ring Video Doorbell, Stick Up Cameras, Chimes, and others.
_Other_ is identified as any of the non-traditional types such as the intercom.

## Discovery

Auto-discovery is supported by this binding.
After (manually) adding a Ring Account bridge, registered doorbells and chimes will be auto discovered.

## Account Configuration

Account configuration is necessary.
The easiest way to do this is from the UI.
Just add a new Thing, select the Ring binding, then Ring Account Binding Thing, and enter username and password.
Optionally, you can also specify a unique hardware ID and refresh interval for how often to check ring.com for events.
If hardware ID is not specified, a random UUID is used.

| Parameter           | Description                                                         | Default     |
|---------------------|---------------------------------------------------------------------|-------------|
| username            | The user name you use to subscribe to the Ring services.            | N/A         |
| password            | The password you use to subscribe to the Ring services.             | N/A         |
| twofactorCode       | 2 factor authentication code (Where enabled)                        | N/A         |
| hardwareId          | A unique hardware id                                                | N/A         |
| refreshInterval     | Refresh interval                                                    | 5           |
| videoStoragePath    | Video Download Path                                                 | See below   |
| videoRetentionCount | Number of videos to keep                                            | 10          |
| limitToOwner        | Limit discovery to devices you own                                  | false       |

When recordings are stored locally, openHAB serves the index and downloads under `/ring/video`.
These endpoints follow openHAB API Security, including Implicit User Role and Trusted Networks.
When credentials are required, use HTTPS and an openHAB API token (use the token as the username and leave the password empty in a browser login dialog).
The `event#url` channel uses openHAB's configured HTTPS port when available, or a path relative to the openHAB server.

The default recording directory is `$OPENHAB_USERDATA/ring/video`.
The binding moves existing MP4 recordings from the former default, `$OPENHAB_CONF/html/ring/video`, to the new default.
If you configured a different directory under `$OPENHAB_CONF/html`, move its recordings to a private directory and update `videoStoragePath`.
The binding rejects custom paths inside that public directory.

## Channels

### Control group (all things):

| Channel Type ID | Item Type | Description                           |
|-----------------|-----------|---------------------------------------|
| enabled         | Switch    | Enable polling of this device/account |

### Events group (Ring Account Binding Thing only):

| Channel Type ID     | Item Type | Description                                                                                  |
|---------------------|-----------|----------------------------------------------------------------------------------------------|
| url                 | String    | The URL to a recorded video (only when subscribed on ring.com)                               |
| createdAt           | DateTime  | The date and time the event was created                                                      |
| kind                | String    | The kind of event, usually 'motion' or 'ding'                                                |
| doorbotId           | String    | The internal id of the doorbot that generated the currently selected event                   |
| doorbotDescription  | String    | The description of the doorbot that generated the currently selected event (e.g. Front Door) |
| extendedDescription | String    | An extended description of the event, including vehicle or person recognition                |

### Device Status (Video Doorbell Binding Thing, Stickup Cam Binding Thing, Other Binding Thing only):

| Channel Type ID    | Item Type | Description             |
|--------------------|-----------|-------------------------|
| battery            | Number    | Battery level in %      |
| snapshot           | Image     | Image Snapshot *        |
| snapshot-timestamp | DateTime  | Timestamp of Snapshot * |

*) Video Doorbell and Stickup Cam only

## Full Example

NOTE 1: Replace <ring_device_id> with a valid ring device ID when manually configuring.
The easiest way to currently get that is to define the account bridge and pull the device ID from the last event channel.

NOTE 2: Text configuration for the Things ONLY works if you DO NOT have 2 factor authentication enabled.
If you are using 2 factor authentication, Things MUST be set up through Main UI.

ring.things:

```java
ring:account:ringAccount                "Ring Account"           [ username="user@domain.com", password="XXXXXXX", hardwareId="AA-BB-CC-DD-EE-FF", refreshInterval=5 ]
ring:doorbell:<ring_device_id>          "Ring Doorbell"          [ refreshInterval=5, offOffset=0 ]
ring:chime:<ring_device_id>             "Ring Chime"             [ refreshInterval=5, offOffset=0 ]
ring:stickupcam:<ring_device_id>        "Ring Stickup Camera"    [ refreshInterval=5, offOffset=0 ]
ring:other:<ring_device_id>             "Ring Other Device"      [ refreshInterval=5, offOffset=0 ]
```

ring.items:

```java
Switch     RingAccountEnabled             "Ring Account Polling Enabled"    { channel="ring:account:ringAccount:control#enabled" }
String     RingEventVideoURL              "Ring Event URL"                  { channel="ring:account:ringAccount:event#url" }
DateTime   RingEventCreated               "Ring Event Created"              { channel="ring:account:ringAccount:event#createdAt" } 
String     RingEventKind                  "Ring Event Kind"                 { channel="ring:account:ringAccount:event#kind" }
String     RingEventDeviceID              "Ring Device ID"                  { channel="ring:account:ringAccount:event#doorbotId" }
String     RingEventDeviceDescription     "Ring Device Description"         { channel="ring:account:ringAccount:event#doorbotDescription" }
String     RingExtendedDescription        "Ring Extended Description"       { channel="ring:account:ringAccount:event#extendedDescription" }

Switch     RingDoorbellEnabled            "Ring Doorbell Polling Enabled"    { channel="ring:doorbell:<ring_device_id>:control#enabled" }
Number     RingDoorbellBattery            "Ring Doorbell Battery [%s]%"      { channel="ring:doorbell:<ring_device_id>:status#battery"}
Image      RingDoorbellSnapshot           "Ring Doorbell Snapshot"           { channel="ring:doorbell:<ring_device_id>:status#snapshot"}
DateTime   RingDoorbellSnapshotTimeStamp  "Ring Doorbell Snapshot Timestamp" { channel="ring:doorbell:<ring_device_id>:status#snapshot-timestamp"}

Switch     RingChimeEnabled               "Ring Chime Polling Enabled"      { channel="ring:chime:<ring_device_id>:control#enabled" }

Switch     RingStickupEnabled             "Ring Stickup Polling Enabled"    { channel="ring:stickupcam:<ring_device_id>:control#enabled" }
Number     RingStickupBattery             "Ring Stickup Battery [%s]%"      { channel="ring:stickupcam:<ring_device_id>:status#battery"}
Image      RingStickupSnapshot            "Ring Stickup Snapshot"           { channel="ring:stickupcam:<ring_device_id>:status#snapshot"}
DateTime   RingStickupSnapshotTimeStamp   "Ring Stickup Snapshot Timestamp" { channel="ring:stickupcam:<ring_device_id>:status#snapshot-timestamp"}

Switch     RingOtherEnabled               "Ring Other Polling Enabled"   { channel="ring:other:<ring_device_id>:control#enabled" }
Number     RingOtherBattery               "Ring Other Battery [%s]%"     { channel="ring:other:<ring_device_id>:status#battery"}
```
