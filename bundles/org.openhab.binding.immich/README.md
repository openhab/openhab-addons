# Immich Binding

This binding connects openHAB to an [Immich](https://immich.app) photo server.
It can show today's on-this-day memories as a slideshow.
The same image and control shape is used for one slideshow thing per Immich album.
Rules can advance, go back, or refresh the photo pool.
Kiosk pages can swap between memories and album sources.

The server thing also exposes disk, library, and version-check diagnostics.
Rules can upload a local file from the openHAB host, optionally into an Immich album.

Authentication uses an Immich API key, not a user login.
If Immich is unreachable the things go `OFFLINE` and recover on the next poll.
They do not fail script loading.

Create an API key in Immich under **Account Settings → API Keys**.

Memories need:

- `server.about`
- `memory.read`
- `asset.view`

Album slideshows also need:

- `album.read`
- `asset.read` (Immich v4 lists album photos with search, not the album GET)
- `asset.view`

Uploading a local file needs:

- `asset.upload`

Adding the uploaded file to an album also needs:

- `albumAsset.create`

Server diagnostic channels need these extra permissions:

- `server.storage` for disk size, free space, used space, and usage percent
- `server.versionCheck` for the latest release and update-available flag (Immich 1.134 or newer)
- `server.statistics` for photo/video counts and library disk use (admin keys only)

## Supported Things

| Thing    | ID       | Discovery | Description                                          |
|----------|----------|-----------|------------------------------------------------------|
| Server   | server   | Auto      | Bridge that holds the Immich host, port, and API key |
| Memories | memories | Auto      | On-this-day slideshow for the current local date     |
| Album    | album    | Auto      | Slideshow of photos from one Immich album            |

## Discovery

Immich does not advertise itself with mDNS.
Scan the inbox to find servers listening on the default Immich port `2283` on the local IPv4 networks.
A candidate is confirmed with the public `/.well-known/immich` document, so no API key is needed to find the host.

You can also enter a hostname or URL in the scan input to probe a reverse-proxied Immich that is not on port `2283`.

After the server thing is added, background discovery announces a memories thing for that bridge.
The first scan runs a few seconds later, then repeats every five minutes.
You can also scan the inbox manually.

Albums are discovered from `GET /api/albums` when the API key has `album.read`.
If the key is not ready yet, album discovery skips that pass and tries again on the next background scan.
Each inbox result becomes an album slideshow thing with that album's UUID already set.

## Binding Configuration

There is no global binding-level configuration required or supported.

## Thing Configuration

### `server` Thing Configuration

| Name            | Type    | Description                                                    | Default | Required | Advanced |
|-----------------|---------|----------------------------------------------------------------|---------|----------|----------|
| host            | text    | Hostname or IP address, without a port                         | N/A     | yes      | no       |
| port            | integer | HTTP port of the Immich server                                 | 2283    | no       | no       |
| useHttps        | boolean | Use HTTPS instead of HTTP                                      | false   | no       | yes      |
| apiKey          | text    | Immich API key                                                 | N/A     | yes      | no       |
| refreshInterval | integer | Seconds between server diagnostic and reachability polls       | 60      | no       | yes      |
| diskUnit        | text    | Unit published on disk size channels: `B`, `MB`, `GB`, or `TB` | GB      | no       | no       |

### `memories` Thing Configuration

| Name              | Type    | Description                                                              | Default | Required | Advanced |
|-------------------|---------|--------------------------------------------------------------------------|---------|----------|----------|
| slideshowInterval | integer | Seconds between photos. `0` means advance only with the control channel. | 20      | no       | no       |
| shuffle           | boolean | Pick a random photo from today's pool instead of walking in order        | false   | no       | no       |

### `album` Thing Configuration

| Name              | Type    | Description                                                              | Default | Required | Advanced |
|-------------------|---------|--------------------------------------------------------------------------|---------|----------|----------|
| albumId           | text    | Immich album UUID                                                        | N/A     | yes      | no       |
| slideshowInterval | integer | Seconds between photos. `0` means advance only with the control channel. | 20      | no       | no       |
| shuffle           | boolean | Pick a random photo from the album instead of walking in order           | false   | no       | no       |

## Channels

### Server Thing

| Channel         | Type              | Read/Write | Advanced | Description                                               |
|-----------------|-------------------|------------|----------|-----------------------------------------------------------|
| diskSize        | Number:DataAmount | R          | no       | Total disk size                                           |
| diskAvailable   | Number:DataAmount | R          | no       | Free disk space                                           |
| diskUsed        | Number:DataAmount | R          | yes      | Used disk space                                           |
| diskUsage       | Number            | R          | yes      | Disk usage percent (0-100)                                |
| photosCount     | Number            | R          | no       | Number of photos (needs admin `server.statistics`)        |
| videosCount     | Number            | R          | no       | Number of videos (needs admin `server.statistics`)        |
| photosDiskUsed  | Number:DataAmount | R          | yes      | Disk space used by photos                                 |
| videosDiskUsed  | Number:DataAmount | R          | yes      | Disk space used by videos                                 |
| latestVersion   | String            | R          | no       | Newest Immich release from version-check                  |
| updateAvailable | Switch            | R          | no       | `ON` when `latestVersion` differs from the server version |

A `REFRESH` command on any server channel reloads these values.
The Immich version is also published as a thing property after a successful connection.

### Memories Thing

| Channel  | Type   | Read/Write | Description                                    |
|----------|--------|------------|------------------------------------------------|
| image    | Image  | R          | Thumbnail of the current memory photo          |
| assetId  | String | R          | Immich asset ID of the current photo           |
| yearsAgo | Number | R          | How many years ago the current photo was taken |
| poolSize | Number | R          | Number of on-this-day photos available today   |
| control  | String | W          | Commands: `NEXT`, `PREVIOUS`, `REFRESH`        |

`REFRESH` reloads today's memory pool from Immich.
The pool is also reloaded when the local date changes.

### Album Thing

| Channel  | Type   | Read/Write | Description                              |
|----------|--------|------------|------------------------------------------|
| image    | Image  | R          | Thumbnail of the current album photo     |
| assetId  | String | R          | Immich asset ID of the current photo     |
| poolSize | Number | R          | Number of still photos in the album pool |
| control  | String | W          | Commands: `NEXT`, `PREVIOUS`, `REFRESH`  |

`REFRESH` reloads the album's image list from Immich.
If the album has no still photos, the thing stays `ONLINE` with an `UNDEF` image and `poolSize` 0.

## Thing Actions

These actions are on the **server** thing.

### uploadFile

Uploads a local file from the openHAB host to Immich and returns the Immich asset id.
If `albumId` is set, the asset is then added to that album.
A failed album attach is reported as an error even when the upload itself succeeded.

```java
String uploadFile(String path)
String uploadFile(String path, String albumId)
```

```javascript
const immich = actions.get("immich", "immich:server:home");
immich.uploadFile("/tmp/doorbell.jpg");
immich.uploadFile("/tmp/doorbell.jpg", "ALBUM-UUID");
```

```java
val immich = getActions("immich", "immich:server:home")
immich.uploadFile("/tmp/doorbell.jpg", "ALBUM-UUID")
```

## Full Example

### Thing Configuration

```java
Bridge immich:server:home "Immich" [ host="192.168.1.10", port=2283, apiKey="YOUR_API_KEY", diskUnit="GB" ] {
    Thing memories wall "On This Day" [ slideshowInterval=20, shuffle=false ]
    Thing album family "Family" [ albumId="YOUR_ALBUM_UUID", slideshowInterval=20, shuffle=false ]
}
```

### Item Configuration

```java
Number:DataAmount    Immich_DiskSize        "Disk Size [%.1f %unit%]"         { channel="immich:server:home:diskSize", unit="GB" }
Number:DataAmount    Immich_DiskAvailable   "Disk Available [%.1f %unit%]"    { channel="immich:server:home:diskAvailable", unit="GB" }
Number:DataAmount    Immich_DiskUsed        "Disk Used [%.1f %unit%]"         { channel="immich:server:home:diskUsed", unit="GB" }
Number               Immich_DiskUsage       "Disk Usage [%.1f %%]"            { channel="immich:server:home:diskUsage" }
Number               Immich_Photos          "Photos"            { channel="immich:server:home:photosCount" }
Number               Immich_Videos          "Videos"            { channel="immich:server:home:videosCount" }
Number:DataAmount    Immich_PhotosDiskUsed  "Photos Disk Used [%.1f %unit%]"  { channel="immich:server:home:photosDiskUsed", unit="GB" }
Number:DataAmount    Immich_VideosDiskUsed  "Videos Disk Used [%.1f %unit%]"  { channel="immich:server:home:videosDiskUsed", unit="GB" }
String               Immich_LatestVersion   "Latest Version"    { channel="immich:server:home:latestVersion" }
Switch               Immich_UpdateAvailable "Update Available"  { channel="immich:server:home:updateAvailable" }

Image                Immich_Image           "Memory Photo"      { channel="immich:memories:home:wall:image" }
String               Immich_AssetId         "Asset ID"          { channel="immich:memories:home:wall:assetId" }
Number               Immich_YearsAgo        "Years Ago"         { channel="immich:memories:home:wall:yearsAgo" }
Number               Immich_PoolSize        "Photo Count"       { channel="immich:memories:home:wall:poolSize" }
String               Immich_Control         "Memory Control"    { channel="immich:memories:home:wall:control", autoupdate="false" }

Image                Immich_Album_Image     "Album Photo"       { channel="immich:album:home:family:image" }
String               Immich_Album_AssetId   "Album Asset ID"    { channel="immich:album:home:family:assetId" }
Number               Immich_Album_PoolSize  "Album Photo Count" { channel="immich:album:home:family:poolSize" }
String               Immich_Album_Control   "Album Control"     { channel="immich:album:home:family:control", autoupdate="false" }
```

### Sitemap Configuration

```perl
sitemap immich label="Immich" {
    Text item=Immich_DiskAvailable
    Text item=Immich_Photos
    Text item=Immich_LatestVersion
    Switch item=Immich_UpdateAvailable
    Image item=Immich_Image
    Text item=Immich_YearsAgo
    Text item=Immich_PoolSize
    Switch item=Immich_Control mappings=[NEXT="Next", PREVIOUS="Previous", REFRESH="Refresh"]
    Image item=Immich_Album_Image
    Text item=Immich_Album_PoolSize
    Switch item=Immich_Album_Control mappings=[NEXT="Next", PREVIOUS="Previous", REFRESH="Refresh"]
}
```

### Main UI Page

Create a layout page and paste this into the **Code** tab.
Item names match the example items above.

```yaml
config:
  label: Immich
  sidebar: true
blocks:
  - component: oh-block
    config:
      title: Server
    slots:
      default:
        - component: oh-grid-row
          config: {}
          slots:
            default:
              - component: oh-grid-col
                config:
                  width: "25"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_DiskSize
                        title: Disk Size
              - component: oh-grid-col
                config:
                  width: "25"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_DiskAvailable
                        title: Disk Available
              - component: oh-grid-col
                config:
                  width: "25"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_Photos
                        title: Photos
              - component: oh-grid-col
                config:
                  width: "25"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_Videos
                        title: Videos
        - component: oh-grid-row
          config: {}
          slots:
            default:
              - component: oh-grid-col
                config:
                  width: "25"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_DiskUsed
                        title: Disk Used
              - component: oh-grid-col
                config:
                  width: "25"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_DiskUsage
                        title: Disk Usage
              - component: oh-grid-col
                config:
                  width: "25"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_LatestVersion
                        title: Latest Version
              - component: oh-grid-col
                config:
                  width: "25"
                slots:
                  default:
                    - component: oh-toggle-card
                      config:
                        item: Immich_UpdateAvailable
                        title: Update Available
  - component: oh-block
    config:
      title: On This Day
    slots:
      default:
        - component: oh-grid-row
          config: {}
          slots:
            default:
              - component: oh-grid-col
                config:
                  width: "100"
                slots:
                  default:
                    - component: oh-image-card
                      config:
                        item: Immich_Image
                        title: Current memory
        - component: oh-grid-row
          config: {}
          slots:
            default:
              - component: oh-grid-col
                config:
                  width: "33"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_YearsAgo
                        title: Years Ago
              - component: oh-grid-col
                config:
                  width: "33"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_PoolSize
                        title: Pool Size
              - component: oh-grid-col
                config:
                  width: "33"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_AssetId
                        title: Asset ID
        - component: oh-grid-row
          config: {}
          slots:
            default:
              - component: oh-grid-col
                config:
                  width: "33"
                slots:
                  default:
                    - component: oh-button
                      config:
                        action: command
                        actionCommand: PREVIOUS
                        actionItem: Immich_Control
                        color: gray
                        fill: true
                        large: true
                        text: Previous
              - component: oh-grid-col
                config:
                  width: "33"
                slots:
                  default:
                    - component: oh-button
                      config:
                        action: command
                        actionCommand: NEXT
                        actionItem: Immich_Control
                        color: blue
                        fill: true
                        large: true
                        text: Next
              - component: oh-grid-col
                config:
                  width: "33"
                slots:
                  default:
                    - component: oh-button
                      config:
                        action: command
                        actionCommand: REFRESH
                        actionItem: Immich_Control
                        color: orange
                        fill: true
                        large: true
                        text: Refresh pool
  - component: oh-block
    config:
      title: Album
    slots:
      default:
        - component: oh-grid-row
          config: {}
          slots:
            default:
              - component: oh-grid-col
                config:
                  width: "100"
                slots:
                  default:
                    - component: oh-image-card
                      config:
                        item: Immich_Album_Image
                        title: Current album photo
        - component: oh-grid-row
          config: {}
          slots:
            default:
              - component: oh-grid-col
                config:
                  width: "50"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_Album_PoolSize
                        title: Pool Size
              - component: oh-grid-col
                config:
                  width: "50"
                slots:
                  default:
                    - component: oh-label-card
                      config:
                        item: Immich_Album_AssetId
                        title: Asset ID
        - component: oh-grid-row
          config: {}
          slots:
            default:
              - component: oh-grid-col
                config:
                  width: "33"
                slots:
                  default:
                    - component: oh-button
                      config:
                        action: command
                        actionCommand: PREVIOUS
                        actionItem: Immich_Album_Control
                        color: gray
                        fill: true
                        large: true
                        text: Previous
              - component: oh-grid-col
                config:
                  width: "33"
                slots:
                  default:
                    - component: oh-button
                      config:
                        action: command
                        actionCommand: NEXT
                        actionItem: Immich_Album_Control
                        color: blue
                        fill: true
                        large: true
                        text: Next
              - component: oh-grid-col
                config:
                  width: "33"
                slots:
                  default:
                    - component: oh-button
                      config:
                        action: command
                        actionCommand: REFRESH
                        actionItem: Immich_Album_Control
                        color: orange
                        fill: true
                        large: true
                        text: Refresh pool
masonry: []
grid: []
canvas: []
```

## Limitations

Slideshows use Immich preview thumbnails only, not original files.
`asset.download` is only needed if you later fetch original files instead of preview thumbnails.
Videos are skipped.
Assets whose thumbnail cannot be served (HTTP 404 or unsupported media) are skipped and dropped from the pool.
The thing stays `ONLINE`.
Photo and video counts and library disk-use channels need an admin API key with `server.statistics`.
HTTPS uses the JVM trust store.
There is no `verifySsl` or trust-all option.
`Number:DataAmount` items should set `unit=` metadata matching the server `diskUnit` setting.
The examples use `unit="GB"`.

## Troubleshooting

If a diagnostic API key permission is missing, those channels stay `UNDEF` and the server thing remains `ONLINE`.
A `403` on optional APIs (storage, statistics, or version-check) does not take the bridge offline.
If `album.read` is missing, album discovery finds nothing and the server thing stays `ONLINE`.
