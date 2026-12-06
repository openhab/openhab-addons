# VictoriaMetrics Persistence

This service allows you to persist and query states using the [VictoriaMetrics](https://victoriametrics.com/) time series database.
The persisted values can be queried from within openHAB.
VictoriaMetrics is compatible with the Prometheus query API, so tools such as [Grafana](https://grafana.com/) can be used to visualize the data with [PromQL](https://prometheus.io/docs/prometheus/latest/querying/basics/) or [MetricsQL](https://docs.victoriametrics.com/victoriametrics/metricsql/).

## Database Structure

- The states of an item are persisted as samples of a _metric_ (time series) with a name equal to the name of the item, its alias, or a name set by metadata, optionally surrounded by a configurable prefix and suffix.
  In all variants, a label (tag) named `item` is added, containing the item name (or alias).
- VictoriaMetrics stores 64-bit floating point values only, so only states with a numeric representation are persisted:
  - `DecimalType` and `QuantityType` (e.g. Number, Dimmer and Rollershutter items) are stored as their value.
    For items with a dimension, the value is stored in the unit of the state, which is the item's unit unless the state was stored with another unit.
    Queries return the values in the item's unit; values stored with the unit tag (see [Extended Automatic Tagging](#extended-automatic-tagging)) are converted from their stored unit.
  - `OnOffType` and `OpenClosedType` (Switch and Contact items) are stored as 0 or 1.
  - `DateTimeType` is stored as milliseconds since 1970-01-01T00:00:00Z.
  - `PlayPauseType` and `RewindFastforwardType` (Player items) are stored as 0 (`PAUSE`), 1 (`PLAY`), 2 (`REWIND`) or 3 (`FASTFORWARD`).
  - `HSBType` (Color items) and `PointType` (Location items) are stored as three samples with the same timestamp, distinguished by the label `component`: `hue`, `saturation` and `brightness`, or `latitude`, `longitude` and `altitude`.
    In Grafana, you can for example plot the brightness of a light with `MyLight{component="brightness"}`.
    As a state filter in queries, only equality (`EQ` and `NEQ`) is supported for these types.
  - `StringType` (String items) is only persisted for items that enable it, see [String States](#string-states).
  - All other types (Image and Call items) are **not** persisted.
    An info message is logged once per item.
- If configured, extra labels for item category, label, type or unit can be added for each sample.

openHAB item names (`[a-zA-Z_][a-zA-Z0-9_]*`) are always valid metric names, so they are used unchanged.
For example `WashingMachine_Door`, `WashingMachineDoor`, `my_lamp` and `MyLamp` are stored as four different metrics.
Aliases and metadata names are free text: characters that are not allowed in metric names (anything except `a-z`, `A-Z`, `0-9`, `_` and `:`) are replaced with `_`, and `_` is prepended if the name starts with a digit, e.g. `outside.temp` is stored as `outside_temp`.
An info message is logged once per item when a name is changed.
Because every series also contains the exact item name in the `item` label and openHAB always queries by metric name _and_ `item` label, items whose names map to the same metric do not mix their data.
Label names from metadata are sanitized in the same way.

Some example samples for an item with the name `speedtest` without any further configuration, as returned by the [export API](https://docs.victoriametrics.com/victoriametrics/single-server-victoriametrics/#how-to-export-data-in-json-line-format):

```shell
curl -s 'http://127.0.0.1:8428/api/v1/export' -d 'match[]={__name__="speedtest",item="speedtest"}'
```

```json
{"metric":{"__name__":"speedtest","item":"speedtest"},"values":[123289369,80423789],"timestamps":[1558302027124,1558332852716]}
```

## Prerequisites

First of all, you have to set up and run a VictoriaMetrics single-node server, see the [VictoriaMetrics quick start](https://docs.victoriametrics.com/victoriametrics/quick-start/).
The cluster version is not tested.

Please check these VictoriaMetrics settings, as their defaults do not fit typical openHAB usage:

- `-retentionPeriod`: the default retention is 1 month, older data is deleted.
  Set it to the period you want to keep, e.g. `-retentionPeriod=10y`.
- `-dedup.minScrapeInterval`: set it to `1ms`, so VictoriaMetrics keeps only one sample per series and timestamp.
  Otherwise states that are written twice are also stored and returned twice, e.g. states sent again after a timeout although VictoriaMetrics had already stored them (see [Unavailable Database](#unavailable-database)), states [stored with a timestamp](#storing-states-with-a-timestamp) twice, or data imported twice.
  Do not use larger intervals, as only one sample per interval is kept and the other state changes within it are dropped.

## Configuration

This service can be configured in the UI under `Settings` → `Other Services` → `VictoriaMetrics Persistence Service` or in the file `services/victoriametrics.cfg`.
Attention: The file-based configuration overrides the UI configuration.

| Property           | Default                 | Required | Description                                                                                                                                                                                              |
| ------------------ | ----------------------- | -------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| url                | <http://127.0.0.1:8428> | No       | Database URL                                                                                                                                                                                             |
| user               |                         | No       | Username for HTTP basic authentication, e.g. when VictoriaMetrics runs with `-httpAuth.username` or behind vmauth or a reverse proxy                                                                     |
| password           |                         | No(\*)   | Password for HTTP basic authentication                                                                                                                                                                   |
| token              |                         | No       | Bearer token to authenticate, e.g. for vmauth or a reverse proxy. Only used if no user is set                                                                                                            |
| metricPrefix       |                         | No       | Prefix added to all metric names, e.g. `openhab_`. Must be a valid metric name. Useful if VictoriaMetrics also stores other metrics                                                                      |
| metricSuffix       |                         | No       | Suffix added to all metric names. Set it to `_value` to continue using data written by the InfluxDB persistence service, see [Migrating from InfluxDB](#migrating-from-influxdb)                         |
| maxStringStates    | 50                      | No       | Maximum number of distinct string states stored per item, see [String States](#string-states)                                                                                                            |
| maxQueueSize       | 100000                  | No       | Maximum number of states kept in memory until they are written, e.g. while VictoriaMetrics is not available, see [Unavailable Database](#unavailable-database)                                           |
| queueOverflow      | dropOldest              | No       | States to drop when the queue is full: `dropOldest` or `dropNewest`                                                                                                                                      |
| storeWithTimestamp | false                   | No       | Offer the service as modifiable persistence service, so that rules, the REST API and bindings can store states with a timestamp, see [Storing States With a Timestamp](#storing-states-with-a-timestamp) |

(\*) A single-node VictoriaMetrics server does not require authentication by default.
If a user is set, a password must be set as well.

A configuration file could look like this:

```ini
url=http://127.0.0.1:8428
metricPrefix=openhab_
```

All item- and event-related configuration is defined in the file `persistence/victoriametrics.persist`.
Please consider [persistence documentation](/docs/configuration/persistence.html#persistence) for further information.

### Unavailable Database

States are written every 3 seconds.
While VictoriaMetrics is not available, they are kept in memory and written as soon as it is available again, in requests of at most 10,000 states.
To protect the memory of openHAB, at most `maxQueueSize` states are kept.
When the queue is full, the oldest states are dropped by default, so the most recent states, e.g. for restoring them on startup, are kept.
Set `queueOverflow=dropNewest` to keep the oldest states instead.
A warning is logged when states start being dropped, and the number of dropped states is logged when writing succeeds again or the service stops.

When the service stops, e.g. on shutdown or when its configuration changes, it writes the pending states for at most 30 seconds.
Writes still running after 30 seconds are aborted, and the states that could not be written are logged as lost.

### Storing States With a Timestamp

With `storeWithTimestamp=true`, the service is offered as modifiable persistence service.
Rules, the REST API (`PUT /persistence/items/{itemname}` with a time) and bindings sending time series can then store states with a timestamp, e.g. entries of a device log that openHAB reads some time after they were written:

```javascript
items.getItem("Battery_Event").persistence.persist(time.toZDT("2026-11-29T19:21:54"), "BMS1:13", "victoriametrics");
```

These states are stored like the other states, e.g. string states only for items with the [opt-in](#string-states).
They are converted to the state type and unit of the item first, as the item does for its own state, e.g. `ON` for a Dimmer item is stored as 100 and 68 °F for an item with unit °C as 20.
Like the item, the service rejects a quantity that cannot be converted to the item unit (e.g. 5 m for an item with unit °C) with a warning.
As VictoriaMetrics cannot replace or remove stored samples, this is not a complete modifiable persistence service:

- Only states up to 5 seconds after the current time are stored, states further in the future (e.g. forecasts) are ignored.
  The 5 seconds cover devices whose clock is corrected to whole seconds.
- A state stored for a timestamp that already has a state does not replace it.
  With `-dedup.minScrapeInterval=1ms` (see [Prerequisites](#prerequisites)), VictoriaMetrics keeps the higher value.
  String states of different values are both kept, so two states are returned for that time.
- Removing states is not supported, e.g. `removeAllStatesBetween` in rules, `DELETE /persistence/items/{itemname}` of the REST API, or time series replacing their time range.
  Nothing is removed, and the REST API still answers with success.
- VictoriaMetrics drops states outside of its retention period (`-retentionPeriod`, `-maxBackfillAge`) without an error message in openHAB.

Enabling it also changes how openHAB uses the service: time series of bindings are stored for items with the `everyUpdate` or `forecast` strategy, and openHAB updates such items with the newest past state of a time series if it is newer than their last update.

### Additional configuration for customized storage options in VictoriaMetrics

By default, the plugin writes the data to a metric name equal to the `item's name` and adds a label with key `item` and value `item's name` as well.
You can customize that behavior and use a single metric for several items by using item metadata.

#### Metric Name by Item Metadata

By setting the `victoriametrics` metadata key, you can change the name of the metric by setting the desired name as the metadata value.
You can also add additional labels for structuring your data.
For example, you can add a floor label to all sensors to filter all sensors from the first floor, or combine all temperature sensors into one metric.

The item configuration will look like this:

```java
Group:Number:AVG gTempSensors

Number:Temperature tempLivingRoom (gTempSensors) { victoriametrics="temperature" [floor="groundfloor"] }
Number:Temperature tempKitchen (gTempSensors) { victoriametrics="temperature" [floor="groundfloor"] }

Number:Temperature tempBedRoom (gTempSensors) { victoriametrics="temperature" [floor="firstfloor"] }
Number:Temperature tempBath (gTempSensors) { victoriametrics="temperature" [floor="firstfloor"] }
```

You can also set the `victoriametrics` metadata using the UI.
From each item configuration screen:

`Metadata` → `Add Metadata` → `Enter Custom Namespace` → Enter `victoriametrics` as namespace name → Enter your desired metric name in the value field, e.g.:

```yaml
value: temperature
config: {}
```

This will end up with one metric named temperature and four different series:

```text
temperature{item="tempLivingRoom",floor="groundfloor"}
temperature{item="tempKitchen",floor="groundfloor"}
temperature{item="tempBedRoom",floor="firstfloor"}
temperature{item="tempBath",floor="firstfloor"}
```

You can now easily select all temperatures of the first floor (`temperature{floor="firstfloor"}`) or the average temperature of the ground floor (`avg(temperature{floor="groundfloor"})`).

The labels `item`, `component`, `state`, `unit` and `__name__` are used internally by openHAB to query the persisted data points, so metadata configuration keys with these names are ignored.
The metadata configuration key `stringStates` is not stored as a label, see [String States](#string-states).

#### String States

String items are not persisted by default.
Items whose states are one of a few values (e.g. modes or operating states) can enable it per item.
Two steps are required:

1. Include the item in the persistence configuration, like any other item.
   The metadata alone does not persist the item.

   ```java
   Strategies {
       default = everyChange
   }

   Items {
       Heating_Mode : strategy = everyChange, restoreOnStartup
   }
   ```

   In the UI, this is configured in _Settings_ → _Persistence_ → _VictoriaMetrics_.

1. Enable string states for the item with the metadata configuration `stringStates` in the namespace `victoriametrics`.

   In a `.items` file, `victoriametrics=""` is the namespace with an empty main value and `stringStates="true"` enables string states:

   ```java
   String Heating_Mode "Heating mode" { victoriametrics="" [stringStates="true"] }
   ```

   In the UI:

   1. Open the item in _Settings_ → _Items_.
   1. Click _Add Metadata_, then _Enter Custom Namespace..._ and enter `victoriametrics`.
   1. Switch to the _Code_ tab, enter the following configuration and save it:

      ```yaml
      value: ""
      config:
        stringStates: true
      ```

String items without this metadata are not stored, and an info message is logged once per item.

Each state is stored as a sample with the value `1` and the state in the label `state`:

```text
Heating_Mode{item="Heating_Mode",state="HEATING"} 1 1793600000000
Heating_Mode{item="Heating_Mode",state="IDLE"} 1 1793600060000
Heating_Mode{item="Heating_Mode"} 1 1793600120000
```

VictoriaMetrics treats an empty label value as no label, so an empty string is stored without the label `state`, as in the last line.
In PromQL, `state=""` matches these samples.

The states do not need to be configured, but every distinct state creates a new series in VictoriaMetrics.
A few states per item have no measurable impact, but each series uses space in the index, so free text (messages, JSON, timestamps) would make the index grow without limit.
To protect the database, only the first `maxStringStates` (default 50) distinct states of an item are stored.
Further new states are not stored and a warning is logged once per item.

To apply the limit across restarts, the states already stored are read from the index once per item after the service starts.
On a large database, this lookup can exceed the limit of VictoriaMetrics for label queries (`-search.maxLabelsAPIDuration`, default 5 seconds), especially while openHAB restores the item states at startup.
The string states of the item are then kept in the queue and retried with the next write, while the states of all other items are written.
If the lookup fails 5 times in a row, a warning is logged; increasing `-search.maxLabelsAPIDuration` (e.g. to `30s`) avoids this.
The states already stored are read from VictoriaMetrics, so the limit also applies after a restart.
The empty string does not count towards the limit.
States longer than 4096 bytes are not stored, because VictoriaMetrics ignores them by default (`-maxLabelValueLen`).

As a state filter in queries, only equality (`EQ` and `NEQ`) is supported.
In Grafana, a _State timeline_ panel with the query `Heating_Mode{item="Heating_Mode"}` and the legend `{{state}}` shows the states over time.

#### Extended Automatic Tagging

Besides the metadata tags, there are additional configuration parameters to activate different automatic tag generation.

| Property       | Default | Required | Description                                                                                          |
| -------------- | ------- | -------- | ---------------------------------------------------------------------------------------------------- |
| addCategoryTag | false   | No       | Should the category of the item be included as tag "category"? If no category is set, "n/a" is used. |
| addTypeTag     | false   | No       | Should the item type be included as tag "type"?                                                      |
| addLabelTag    | false   | No       | Should the item label be included as tag "label"? If no label is set, "n/a" is used.                 |
| addUnitTag     | false   | No       | Should the unit of items with a dimension be included as tag "unit"?                                 |

The unit tag makes it easier to label values in Grafana.
openHAB also uses it when reading: values stored in another unit than the current unit of the item are converted to the item's unit, so the history stays correct when the unit of an item is changed (e.g. from W to kW).
Values stored without the unit tag, or in a unit that cannot be converted to the item's unit, are read in the item's unit.
So when changing the unit of an item without the unit tag, convert or re-import its stored values, or enable the unit tag beforehand.
VictoriaMetrics stores the labels once per series, not per sample, so additional tags do not increase the size of the stored samples.
A new series is created whenever a tag value changes, e.g. when the unit or label of an item is changed.
openHAB still finds all samples of the item, because it only filters by metric name and `item` label.

### Connect to VictoriaMetrics via TLS

VictoriaMetrics supports TLS encryption with the `-tls`, `-tlsCertFile` and `-tlsKeyFile` options.
Use an `https://` URL to connect.

If you use a self-signed certificate for your VictoriaMetrics instance (which is very likely), you need to add the certificate itself or your internal CA's certificate to the Java keystore:

1. Find your JVM's path with `ls -all /usr/bin/java`, e.g. `/opt/java/zulu17.38.21-ca-jdk17.0.5-linux_aarch32hf/bin/java`. You may need to follow some symlinks, use `ls -all` again.
1. Go to the `lib/security` directory of your JVM, e.g. `cd /opt/java/zulu17.38.21-ca-jdk17.0.5-linux_aarch32hf/lib/security`.
1. Add the certificate to the JVM's keystore: `sudo keytool -importcert -file <path-to-certfile> -cacerts -keypass changeit -storepass changeit -alias <alias-for-cert>`.

## Migrating from InfluxDB

VictoriaMetrics converts data in the InfluxDB line protocol to series named `<measurement>_<field>`, i.e. the InfluxDB persistence service's data ends up as `MyItem_value{item="MyItem"}`.
Set `metricSuffix=_value` to read this data and to continue writing to the same series.
Use the same settings for `addCategoryTag`, `addLabelTag` and `addTypeTag` as before, otherwise new series are created next to the existing ones (openHAB still finds both).

### InfluxDB Persistence Service Writing to VictoriaMetrics

If the InfluxDB persistence service (version `V1`) already writes to the InfluxDB-compatible endpoint of VictoriaMetrics, replace it with this service, configured with `metricSuffix=_value`.
The existing history remains available.

### Importing Data from InfluxDB 1.x

Data persisted in InfluxDB 1.x can be imported with [vmctl](https://docs.victoriametrics.com/victoriametrics/vmctl/influxdb/), optionally limited with `--influx-filter-time-start` and `--influx-filter-time-end`:

```shell
vmctl influx --influx-addr=http://127.0.0.1:8086 --influx-user=openhab --influx-password=<password> \
  --influx-database=openhab --influx-skip-database-label --vm-addr=http://127.0.0.1:8428
```

Then configure this service with `metricSuffix=_value`.

Notes:

- If you used `replaceUnderscore=true` with InfluxDB, the measurement names contain dots instead of underscores.
  This service does not find these series, because it only uses letters, digits, `_` and `:` in metric names.
  Rename them during the import, e.g. with a [relabeling rule](https://docs.victoriametrics.com/victoriametrics/relabeling/) (`-relabelConfig`).
- String values written by the InfluxDB persistence service (e.g. of String items) are not used by this service, which stores [string states](#string-states) as labels.
- vmctl does not support importing from InfluxDB 2.x and 3.x directly.
- Import each time range only once, or set `-dedup.minScrapeInterval=1ms` (see [Prerequisites](#prerequisites)).
  Otherwise the samples of overlapping imports are stored several times, which slows down queries and distorts e.g. counts and averages.
- Imported months can remain split into many small parts, which makes queries of long time ranges slow.
  After the import, start a [forced merge](https://docs.victoriametrics.com/victoriametrics/#forced-merge) for each imported month, e.g. `curl 'http://127.0.0.1:8428/internal/force_merge?partition_prefix=2024_01'` for January 2024.
  The merge runs in the background, also removes duplicate samples if deduplication is enabled, and requires additional CPU, disk I/O and disk space while it runs.

## Grafana

Use the [Prometheus data source](https://grafana.com/docs/grafana/latest/datasources/prometheus/) (or the VictoriaMetrics data source plugin) with the URL of VictoriaMetrics, e.g. `http://127.0.0.1:8428`.
Dashboards using InfluxQL or Flux queries have to be rewritten in PromQL or MetricsQL, for example:

| InfluxDB (InfluxQL)                                                                     | VictoriaMetrics (MetricsQL)                                |
| --------------------------------------------------------------------------------------- | ---------------------------------------------------------- |
| `SELECT "value" FROM "tempLivingRoom" WHERE $timeFilter`                                | `tempLivingRoom{item="tempLivingRoom"}`                    |
| `SELECT mean("value") FROM "tempLivingRoom" WHERE $timeFilter GROUP BY time(1h)`        | `avg_over_time(tempLivingRoom[1h])`                        |
| `SELECT mean("value") FROM "temperature" WHERE "floor"='groundfloor' GROUP BY time(1h)` | `avg(avg_over_time(temperature{floor="groundfloor"}[1h]))` |

In graphs, VictoriaMetrics continues a series after a sample only for about the typical interval between its samples, which it estimates from the samples themselves.
The intervals of items persisted on change, also combined with `everyMinute`, are irregular, so graphs can show gaps where the state did not change.
To connect samples up to a given interval, set e.g. `-search.minStalenessInterval=2m` (for items also persisted every minute), or use e.g. `last_over_time(MyItem[1d])` in the query to draw a state that did not change for a longer time.

## Limitations

- String items are only persisted if enabled per item, with a limited number of distinct states, see [String States](#string-states).
  Image and Call items are not persisted.
- Values are stored as 64-bit floating point numbers, so decimal values with more than 15 significant digits lose precision.
- States are stored with the current time, unless [storing states with a timestamp](#storing-states-with-a-timestamp) is enabled, which is still limited to states up to 5 seconds after the current time.
  Replacing stored states and removing persisted data are not supported.
  VictoriaMetrics cannot replace a stored sample with a new value for the same timestamp, and can only delete complete series, so the replacement of stored states that openHAB expects is not possible.
  To delete all data of an item, use the VictoriaMetrics API `/api/v1/admin/tsdb/delete_series`.
- Queries load the matching raw samples of the requested time range from VictoriaMetrics and apply the state filter, ordering and paging in openHAB.
  Queries for the most recent states (e.g. restoring the state on startup) read increasing time windows backwards from the end of the time range until the requested states are found.
  Other queries over very large time ranges of frequently changing items require more memory than with other persistence services.
- The item list shown in the UI contains the items with samples during the last year, but no number of samples and no earliest and latest timestamp.
  Counting the samples of all items is too expensive for larger installations.
