# MVStore Persistence

The [H2 MVStore](https://h2database.com/html/mvstore.html) persistence service is a lightweight, crash-safe, single-file key-value store that only saves the last value of each item.
MVStore is designed for restoring items with the `restoreOnStartup` strategy without unbounded database growth or excessive disk writes.

Advantages compared to other persistence services when only the last value is needed:

- fixed, bounded size (does not grow over time)
- zero external database setup (unlike `influxdb`, `jdbc`, `jpa`)
- supports all openHAB item types (unlike `rrd4j`, which only stores numeric types)
- single-file copy-on-write storage (`storage.mv.db`) with in-memory coalescing, batched commits, and optional compression to minimize SSD/SD card wear

It is only possible to query the last value and not other historic values because the MVStore persistence service only stores one value per item.

## Configuration

The service can be configured via the UI or in `services/mvstore.cfg`:

| Parameter        | Default | Description                                                                                                                                                                                                                                                                                                                  |
|------------------|---------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `commitInterval` | `5`     | Interval in seconds between batched commits to disk. `0` commits immediately on every item store. Positive values buffer and coalesce repeated item changes in memory and write all dirty items in a single transaction per interval, performing zero disk writes when idle. Pending changes are always flushed on shutdown. |
| `compression`    | `LZF`   | Chunk compression algorithm used by MVStore (`NONE`, `LZF`, or `DEFLATE`). `LZF` offers fast compression with minimal CPU overhead; `DEFLATE` minimizes disk writes and file size.                                                                                                                                           |

## Migrating from MapDB

MVStore uses its own single-file storage format (`storage.mv.db`) and cannot read MapDB files directly.
To migrate from MapDB without losing state:

1. Install the MVStore persistence add-on and temporarily configure `restoreOnStartup` and `everyUpdate` strategies so that both changes and refresh updates are persisted.
1. Run both services side by side until your items have updated (or trigger a state refresh) and verify that MVStore holds the expected states.
1. Switch MVStore to `everyChange` if desired and remove the MapDB persistence add-on.
