# Positec Cloud Mock

Zero-dependency Python 3 mock simulating the Positec Cloud (**OAuth2**, **REST API v2**, and **AWS IoT MQTT-over-WebSockets**) for local development and testing of `org.openhab.binding.worxlandroid`.

Three virtual mowers are pre-configured:

| Serial | Model | Protocol | Notable Features |
|---|---|---|---|
| `2020WORXP00001` | Landroid WR147E | `0` | Multi-zone (`mz`/`mzv`), 2-slot schedule (`d`/`dd`), rain, OTS, lock, ACS, off-limits, 4G GPS |
| `2024VISION0001` | Landroid Vision WR208E | `1` | Loaded from `src/test/resources/fixtures/mqtt_response_vision.json` (`cfg.sc.slots`, ISO `dat.tm`, border-cut, off-limits, torque) |
| `2025KRESSRTK01` | Kress Mission RTKn | `1` | RTK zones (`cfg.rtk.zs` + per-zone `EA.h`), RTK GPS, Kress rain counter in seconds |

## Start the Mock Server

```shell
python3 src/test/positec-cloud-mock/mock_server.py
```

Optional flags:

- `--token-ttl 120` — short JWT lifetime to test proactive refresh and MQTT token rotation
- `--username user@example.com --password secret` — enforce credentials (defaults to accepting any non-empty credentials)
- `--http-port 8088 --mqtt-port 9001`

## Point openHAB at the Local Mock

### Option A: Karaf Console (no restart needed)

```text
system:property worxlandroid.authUrl http://127.0.0.1:8088/oauth/token
system:property worxlandroid.apiBaseUrl http://127.0.0.1:8088/api/v2
system:property worxlandroid.mqttUri ws://127.0.0.1:9001/mqtt
bundle:restart org.openhab.binding.worxlandroid
```

To revert back to the real Positec cloud:

```text
system:property worxlandroid.authUrl ""
system:property worxlandroid.apiBaseUrl ""
system:property worxlandroid.mqttUri ""
bundle:restart org.openhab.binding.worxlandroid
```

### Option B: Startup JVM Args

Pass via `EXTRA_JAVA_OPTS` or `runtime/bin/setenv`:

```shell
-Dworxlandroid.authUrl=http://127.0.0.1:8088/oauth/token \
-Dworxlandroid.apiBaseUrl=http://127.0.0.1:8088/api/v2 \
-Dworxlandroid.mqttUri=ws://127.0.0.1:9001/mqtt
```

Then add a `worxlandroid:bridge` Thing with any username and password — all 3 virtual mowers will be discovered automatically.

## Trigger Events and Fault Injection

```shell
# Trigger rain on P0 mower
curl -X POST http://127.0.0.1:8088/_mock/2020WORXP00001/rain/on

# Trigger CAMERA_ERROR (110) on Vision P1 mower, then clear (0)
curl -X POST http://127.0.0.1:8088/_mock/2024VISION0001/error/110
curl -X POST http://127.0.0.1:8088/_mock/2024VISION0001/error/0

# Toggle mower offline/online
curl -X POST http://127.0.0.1:8088/_mock/2020WORXP00001/online/false

# Force MQTT disconnect (tests backoff reconnect and resubscription)
curl -X POST http://127.0.0.1:8088/_mock/disconnect-mqtt

# Invalidate all access tokens (tests 401 refresh and MQTT token rotation)
curl -X POST http://127.0.0.1:8088/_mock/expire-token
```
