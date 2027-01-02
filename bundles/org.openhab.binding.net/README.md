# Network Protocol Binding

This binding provides a generic way to receive binary or text data over network protocols (UDP, TCP, HTTP) and parse incoming frames into openHAB channels using transformations (such as `BIN2JSON`, `JSONPATH`, `REGEX`, `JS`, etc.).

## Supported Things

### Bridges (Data Sources)

| Thing Type | Description |
|---|---|
| `udp-server` | Listens for incoming UDP datagrams (unicast, broadcast, or multicast). |
| `tcp-server` | Accepts incoming TCP / TLS client connections with configurable stream framing. |
| `tcp-client` | Connects to a remote TCP / TLS server with automatic reconnect and configurable stream framing. |
| `http-server` | Listens for incoming HTTP / HTTPS requests on a dedicated port. |

### Things (Data Parsers)

| Thing Type | Description |
|---|---|
| `data-handler` | Parses incoming frames from any supported bridge (or standalone via the `injectData` rule action) into extensible typed channels. |

## Bridge Configuration

### `udp-server`

| Parameter | Type | Default | Description |
|---|---|---|---|
| `port` | integer | `5000` | Local UDP port (`1`–`65535`). |
| `bindAddress` | text | _(all)_ | Optional local IP address to bind to. |
| `multicastGroup` | text | _(none)_ | Optional multicast group IP to join. |
| `bufferSize` | integer | `2048` | Receive buffer size in bytes (`1`–`65507`). |
| `encoding` | text | `BINARY` | How incoming frame bytes are converted to a string. See [Payload Encoding](#payload-encoding). |

### `tcp-server`

| Parameter | Type | Default | Description |
|---|---|---|---|
| `port` | integer | `5000` | Local TCP port to listen on (`1`–`65535`). |
| `bindAddress` | text | _(all)_ | Optional local IP address to bind to. |
| `encoding` | text | `BINARY` | How incoming frame bytes are converted to a string. See [Payload Encoding](#payload-encoding). |
| `framing` | text | `RAW` | Stream framing mode: `RAW`, `DELIMITER`, `FIXED_LENGTH`, or `IDLE_TIMEOUT`. |
| `frameDelimiter` | text | `\n` | Delimiter string (e.g. `\r\n`) or hex bytes (`0x0D0A`) for `DELIMITER` mode. |
| `frameLength` | integer | `16` | Byte length per frame for `FIXED_LENGTH` mode. |
| `frameIdleTimeout` | integer | `100` | Silence timeout in milliseconds for `IDLE_TIMEOUT` mode. |
| `maxFrameSize` | integer | `65536` | Maximum buffered frame size in bytes. |
| `tls` | boolean | `false` | Enable TLS encryption for incoming connections. |
| `keystorePath` | text | _(none)_ | Path to a PKCS12 or JKS keystore file when `tls=true`. |
| `keystorePassword` | text | _(none)_ | Password for the TLS keystore when `tls=true`. |

### `tcp-client`

| Parameter | Type | Default | Description |
|---|---|---|---|
| `host` | text | — | Remote hostname or IP address to connect to (required). |
| `port` | integer | `5000` | Remote TCP port to connect to (`1`–`65535`). |
| `reconnectInterval` | integer | `10` | Delay in seconds before reconnecting after a disconnect. |
| `connectTimeout` | integer | `5000` | Connection timeout in milliseconds. |
| `keepAlive` | boolean | `true` | Enable `SO_KEEPALIVE` on the TCP socket. |
| `encoding` | text | `BINARY` | How incoming frame bytes are converted to a string. See [Payload Encoding](#payload-encoding). |
| `framing` | text | `RAW` | Stream framing mode: `RAW`, `DELIMITER`, `FIXED_LENGTH`, or `IDLE_TIMEOUT`. |
| `frameDelimiter` | text | `\n` | Delimiter string (e.g. `\r\n`) or hex bytes (`0x0D0A`) for `DELIMITER` mode. |
| `frameLength` | integer | `16` | Byte length per frame for `FIXED_LENGTH` mode. |
| `frameIdleTimeout` | integer | `100` | Silence timeout in milliseconds for `IDLE_TIMEOUT` mode. |
| `maxFrameSize` | integer | `65536` | Maximum buffered frame size in bytes. |
| `tls` | boolean | `false` | Enable TLS encryption for the outgoing connection. |
| `trustAllCertificates` | boolean | `false` | Skip TLS certificate validation when `tls=true` (trusted local networks only). |

### `http-server`

| Parameter | Type | Default | Description |
|---|---|---|---|
| `port` | integer | `8085` | Local HTTP/HTTPS port. |
| `bindAddress` | text | _(all)_ | Optional local IP address to bind to. |
| `path` | text | `/` | Context path prefix. |
| `methods` | text | `POST,PUT` | Comma-separated allowed HTTP methods (`GET` forwards the query string). |
| `encoding` | text | `UTF-8` | How incoming request body bytes are converted to a string. See [Payload Encoding](#payload-encoding). |
| `authToken` | text | _(none)_ | Optional Bearer token required in `Authorization: Bearer <token>`. |
| `tls`, `keystorePath`, `keystorePassword` | — | `false` | Optional HTTPS configuration. |

### Payload Encoding

Because openHAB transformations (`BIN2JSON`, `JSONPATH`, `REGEX`, `JS`, etc.), `patternFilter`, and the `dataReceived` trigger channel all operate on strings, each bridge converts the raw bytes of every received frame into a string according to `encoding`:

| `encoding` | Aliases | Wire Format | Example Wire Bytes | Resulting String in openHAB | When to Use |
|---|---|---|---|---|---|
| `BINARY` | `BIN` | Raw binary bytes | `0x03 0xFA 0xFF` (3 bytes) | `"03FAFF"` | **Binary protocols.** Converts raw binary bytes to an uppercase hex string so they can be parsed by `BIN2JSON` or matched with `REGEX`. |
| `HEX` | `HEXASTRING` | ASCII hex text | `"03 fa ff\r\n"` (ASCII) | `"03FAFF"` | **ASCII hex protocols.** Strips whitespace, decodes hex text into binary `rawBytes` (enabling `checksumAlgorithm` and `image`), and normalizes to uppercase hex for `BIN2JSON`. |
| `BASE64` | — | Raw binary bytes | `0x68 0x65 0x6C 0x6C 0x6F` (5 bytes) | `"aGVsbG8="` | **Binary protocols.** Compact Base64 representation of raw binary bytes for rules or script transformations (`JS`, `DSL`). |
| `UTF-8` | `UTF8` | UTF-8 text | `0x32 0x31 0xC2 0xB0 0x43` | `"21°C"` | **Text protocols** such as JSON, XML, CSV, or UTF-8 telemetry. |
| `US-ASCII` | `ASCII` | 7-bit ASCII text | `0x4F 0x4B` | `"OK"` | **ASCII text protocols** (e.g., NMEA, plain sensor strings). |
| `ISO-8859-1` | Any valid JVM `Charset` (e.g. `Windows-1252`, `UTF-16BE`) | Charset-encoded text | Device-specific bytes | Decoded text | Legacy devices using a specific character set. |

**Notes:**

- Use `BINARY` when the device sends **raw binary bytes**, and `HEX` when the device sends **ASCII hexadecimal text** (e.g. `"03 FA FF"`). Both produce normalized uppercase hex strings for `BIN2JSON` and binary `rawBytes` for `checksumAlgorithm`.
- `encoding` is case-insensitive. An unrecognized charset name puts the bridge `OFFLINE (CONFIGURATION_ERROR)`.
- `patternFilter`, `data-received`, and Thing/channel transformations all receive the converted string.
- `image` channels on `data-handler` bypass string conversion and receive the untouched raw frame bytes directly.

## `data-handler` Configuration

| Parameter | Type | Description |
|---|---|---|
| `sourceFilter` | text | Optional sender IP/address or HTTP request path filter. Supports exact values (`192.168.1.50`), `*`/`?` wildcards (`192.168.1.*`, `/hook/*`), comma-separated lists (`192.168.1.50, 192.168.1.51`), or a full regex prefixed with `REGEX:`. |
| `patternFilter` | text | Optional regex matched against the incoming payload string before transformation. |
| `checksumAlgorithm` | text | Optional CRC or checksum algorithm to verify raw frame bytes (`NONE`, `CRC-8`, `CRC-8/MAXIM`, `CRC-16/MODBUS`, `CRC-16/CCITT-FALSE`, `CRC-16/XMODEM`, `CRC-16/ARC`, `CRC-16/KERMIT`, `CRC-16/X25`, `CRC-32`, `SUM-8`, `SUM-16`, `LRC-8`, `ONES-COMP-8`, `XOR-8`, `FLETCHER-16`, `ADLER-32`, or `CUSTOM:width,poly,init,refIn,refOut,xorOut`). |
| `checksumByteOrder` | text | Byte order for multi-byte checksums: `BIG_ENDIAN` (default) or `LITTLE_ENDIAN`. |
| `checksumStartOffset` | integer | Leading bytes to skip before computing the checksum (default `0`). |
| `checksumOffset` | integer | Byte index of embedded checksum, or `-1` (default) for the last 1/2/4 bytes. |
| `transform` | text (multi) | Optional Thing-level transformation chain (e.g. `BIN2JSON:...`), chained with `∩` or multiple lines. |

## Channels

### Bridges

| Channel ID | Type | Description |
|---|---|---|
| `data-received` | Trigger | Fires with the converted payload string whenever a frame is received. |
| `last-sender` | String | Remote peer IP/address of the last received frame. |

### `data-handler` (Extensible)

The `data-handler` thing supports dynamically adding any number of channels using the following channel types:

| Channel Type | Item Type | Supported Parameters |
|---|---|---|
| `color` | `Color` | `stateTransformation`, `colorMode`, `onValue`, `offValue` |
| `contact` | `Contact` | `stateTransformation`, `openValue`, `closedValue` |
| `datetime` | `DateTime` | `stateTransformation` |
| `dimmer` | `Dimmer` | `stateTransformation`, `onValue`, `offValue` |
| `image` | `Image` | _(receives raw frame bytes directly)_ |
| `location` | `Location` | `stateTransformation` |
| `number` | `Number` | `stateTransformation`, `unit` |
| `player` | `Player` | `stateTransformation`, `playValue`, `pauseValue` |
| `rollershutter` | `Rollershutter` | `stateTransformation`, `upValue`, `downValue`, `stopValue`, `moveValue` |
| `string` | `String` | `stateTransformation` |
| `switch` | `Switch` | `stateTransformation`, `onValue`, `offValue` |

#### Channel Configuration Parameters

| Parameter | Type | Default | Applies To | Description |
|---|---|---|---|---|
| `stateTransformation` | text (multi) | _(none)_ | All except `image` | Transformation pattern applied to the payload after the Thing-level `transform` (e.g. `JSONPATH:$.temperature`). Multiple transformations can be chained with `∩` or listed on separate lines. |
| `unit` | text | _(none)_ | `number` | Optional unit of measurement (e.g. `°C`, `%`, `W`, `kWh`) used to construct a `QuantityType` state. |
| `onValue` | text | _(none)_ | `switch`, `dimmer`, `color` | Incoming payload value that maps to `ON` (e.g. `"1"`, `"true"`, `"on"`). |
| `offValue` | text | _(none)_ | `switch`, `dimmer`, `color` | Incoming payload value that maps to `OFF` (e.g. `"0"`, `"false"`, `"off"`). |
| `openValue` | text | _(none)_ | `contact` | Incoming payload value that maps to `OPEN` (e.g. `"1"`, `"open"`). If omitted, `"OPEN"` is parsed directly. |
| `closedValue` | text | _(none)_ | `contact` | Incoming payload value that maps to `CLOSED` (e.g. `"0"`, `"closed"`). If omitted, `"CLOSED"` is parsed directly. |
| `colorMode` | text | `RGB` | `color` | Incoming color format: `RGB` (`R,G,B`) or `HSB` (`H,S,B`). |
| `playValue` | text | _(none)_ | `player` | Incoming payload value that maps to `PLAY`. |
| `pauseValue` | text | _(none)_ | `player` | Incoming payload value that maps to `PAUSE`. |
| `upValue` | text | _(none)_ | `rollershutter` | Incoming payload value that maps to `UP`. |
| `downValue` | text | _(none)_ | `rollershutter` | Incoming payload value that maps to `DOWN`. |
| `stopValue` | text | _(none)_ | `rollershutter` | Incoming payload value that maps to `STOP`. |
| `moveValue` | text | _(none)_ | `rollershutter` | Incoming payload value that maps to `MOVE`. |

## Actions

The `data-handler` thing provides:

- `injectData(String data)`: Injects a payload string directly into the parser pipeline (works standalone or with a bridge).
- `injectHexData(String hexData)`: Decodes a hexadecimal byte string into binary `rawBytes` and injects it into the parser pipeline (enabling `checksumAlgorithm` and `image` channels on injected frames).
- `Long calculateChecksum(String algorithm, String hexData)`: Computes a CRC or checksum over a hexadecimal byte string using any supported `checksumAlgorithm`.

## Examples

### 1. UDP Binary Frame Parsing (`BIN2JSON` + `JSONPATH`)

Receive raw binary UDP datagrams (`encoding="BINARY"`, represented as uppercase hexadecimal strings inside openHAB), decode the binary structure with the `BIN2JSON` transformation, and extract individual fields into typed channels (including `QuantityType` units and custom `Switch`/`Contact` mappings).

#### `net-udp.things`

```java
Bridge net:udp-server:sensorUdp [ port=6001, encoding="BINARY" ] {
    Thing data-handler weatherFrame [
        sourceFilter="192.168.1.50",
        patternFilter="^AA55.*",
        transform="BIN2JSON:ushort header; byte tempC; ubyte humidity; bit:1 batteryLow; bit:1 doorOpen; bit:6 reserved;"
    ] {
        Channels:
            Type number  : temperature "Temperature" [ stateTransformation="JSONPATH:$.tempC", unit="°C" ]
            Type number  : humidity    "Humidity"    [ stateTransformation="JSONPATH:$.humidity", unit="%" ]
            Type switch  : batteryLow  "Battery Low" [ stateTransformation="JSONPATH:$.batteryLow", onValue="1", offValue="0" ]
            Type contact : doorOpen    "Door"        [ stateTransformation="JSONPATH:$.doorOpen", openValue="1", closedValue="0" ]
    }
}
```

#### `net-udp.items`

```java
Number:Temperature Weather_Temp     "Temperature [%.1f %unit%]" { channel="net:data-handler:sensorUdp:weatherFrame:temperature" }
Number:Dimensionless Weather_Hum    "Humidity [%.0f %unit%]"    { channel="net:data-handler:sensorUdp:weatherFrame:humidity" }
Switch             Weather_BattLow  "Battery Low"               { channel="net:data-handler:sensorUdp:weatherFrame:batteryLow" }
Contact            Weather_Door     "Door [%s]"                 { channel="net:data-handler:sensorUdp:weatherFrame:doorOpen" }
```

#### Quick test with `python3`

```bash
# Sends header=0xAA55, tempC=22 (0x16), humidity=55 (0x37), flags=0x03 (batteryLow=1, doorOpen=1)
python3 -c 'import socket; socket.socket(socket.AF_INET, socket.SOCK_DGRAM).sendto(bytes.fromhex("AA55163703"), ("127.0.0.1", 6001))'
```

### 2. UDP Multicast with Multiple Parsers on One Port

Multiple `data-handler` things can share a single `udp-server` bridge and filter by sender IP (`sourceFilter`) or payload regex (`patternFilter`).

```java
Bridge net:udp-server:multicastBus [ port=5555, multicastGroup="239.255.1.1", encoding="UTF-8" ] {
    Thing data-handler livingRoom [ sourceFilter="192.168.1.21" ] {
        Channels:
            Type number : temp "Living Room Temp" [ stateTransformation="JSONPATH:$.temp", unit="°C" ]
    }
    Thing data-handler kitchen [ sourceFilter="192.168.1.22" ] {
        Channels:
            Type number : temp "Kitchen Temp" [ stateTransformation="JSONPATH:$.temp", unit="°C" ]
    }
}
```

### 3. TCP Server with Binary Fixed-Length and Idle-Timeout Framing

#### Fixed-length binary frames (e.g., 4-byte sensor packets)

```java
Bridge net:tcp-server:binaryTcp [ port=5001, encoding="BINARY", framing="FIXED_LENGTH", frameLength=4 ] {
    Thing data-handler sensor [ transform="BIN2JSON:ushort id; short value;" ] {
        Channels:
            Type number : sensorId "Sensor ID" [ stateTransformation="JSONPATH:$.id" ]
            Type number : value    "Value"     [ stateTransformation="JSONPATH:$.value" ]
    }
}
```

#### Idle-timeout framing (useful for serial-over-TCP bridges)

```java
Bridge net:tcp-server:serialBridge [ port=5002, encoding="BINARY", framing="IDLE_TIMEOUT", frameIdleTimeout=150 ] {
    Thing data-handler frameParser {
        Channels:
            Type string : rawHex "Raw Frame"
    }
}
```

### 4. TCP Client with Delimiter Framing and Auto-Reconnect

Connects to a remote TCP server that streams newline-delimited JSON (or hex-delimited binary frames via `frameDelimiter="0x0D0A"`).

```java
Bridge net:tcp-client:meterTcp [
    host="192.168.1.60",
    port=5000,
    encoding="UTF-8",
    framing="DELIMITER",
    frameDelimiter="\r\n",
    reconnectInterval=10
] {
    Thing data-handler meterParser {
        Channels:
            Type number : power  "Active Power" [ stateTransformation="JSONPATH:$.power", unit="W" ]
            Type number : energy "Total Energy" [ stateTransformation="JSONPATH:$.energy", unit="kWh" ]
    }
}
```

For TLS connections to a local device using a self-signed certificate:

```java
Bridge net:tcp-client:secureMeter [
    host="192.168.1.61",
    port=5443,
    encoding="UTF-8",
    framing="DELIMITER",
    frameDelimiter="\n",
    tls=true,
    trustAllCertificates=true
] {
    Thing data-handler parser {
        Channels:
            Type string : status "Status" [ stateTransformation="JSONPATH:$.status" ]
    }
}
```

### 5. HTTP Server with Bearer Auth and Path Routing

Accept incoming HTTP `POST` webhooks on port `8085` and route different request paths to separate `data-handler` things using `sourceFilter`.

```java
Bridge net:http-server:webhooks [
    port=8085,
    path="/hook",
    methods="POST,PUT",
    encoding="UTF-8",
    authToken="my-secret-token"
] {
    Thing data-handler climateHook [ sourceFilter="/hook/climate" ] {
        Channels:
            Type number : temp     "Temperature" [ stateTransformation="JSONPATH:$.temp", unit="°C" ]
            Type number : humidity "Humidity"    [ stateTransformation="JSONPATH:$.humidity", unit="%" ]
    }
    Thing data-handler doorHook [ sourceFilter="/hook/door" ] {
        Channels:
            Type contact : state "Door State" [ stateTransformation="JSONPATH:$.state", openValue="open", closedValue="closed" ]
    }
}
```

#### Quick test with `curl`

```bash
curl -X POST http://127.0.0.1:8085/hook/climate \
  -H "Authorization: Bearer my-secret-token" \
  -H "Content-Type: application/json" \
  -d '{"temp": 21.8, "humidity": 48}'
```

### 6. Automatic CRC & Checksum Verification on `data-handler`

Automatically verify incoming binary frames and drop corrupted packets before running `BIN2JSON` or updating channels.

#### CRC-16/MODBUS (little-endian) skipping a 2-byte sync header (`0xAA55`)

```java
Bridge net:udp-server:modbusUdp [ port=6003, encoding="BINARY" ] {
    Thing data-handler sensorWithCrc [
        patternFilter="^AA55.*",
        checksumAlgorithm="CRC-16/MODBUS",
        checksumByteOrder="LITTLE_ENDIAN",
        checksumStartOffset=2,
        transform="BIN2JSON:ushort header; byte tempC; ubyte humidity; ushort crc;"
    ] {
        Channels:
            Type number : temperature "Temperature" [ stateTransformation="JSONPATH:$.tempC", unit="°C" ]
            Type number : humidity    "Humidity"    [ stateTransformation="JSONPATH:$.humidity", unit="%" ]
    }
}
```

#### Simple 8-bit checksum (`SUM-8`, `LRC-8`, `XOR-8`) or custom CRC polynomial

```java
Bridge net:udp-server:simpleUdp [ port=6004, encoding="BINARY" ] {
    Thing data-handler sumChecked [
        checksumAlgorithm="SUM-8",
        transform="BIN2JSON:byte a; byte b; ubyte checksum;"
    ] {
        Channels:
            Type number : valueA "Value A" [ stateTransformation="JSONPATH:$.a" ]
            Type number : valueB "Value B" [ stateTransformation="JSONPATH:$.b" ]
    }

    Thing data-handler customCrc [
        checksumAlgorithm="CUSTOM:16,0x1021,0xFFFF,false,false,0x0000",
        checksumByteOrder="BIG_ENDIAN",
        transform="BIN2JSON:short reading; ushort crc;"
    ] {
        Channels:
            Type number : reading "Reading" [ stateTransformation="JSONPATH:$.reading" ]
    }
}
```

#### Quick test with `python3`

```bash
# Valid SUM-8 frame: 0x0A + 0x14 = 0x1E (accepted)
python3 -c 'import socket; socket.socket(socket.AF_INET, socket.SOCK_DGRAM).sendto(bytes.fromhex("0A141E"), ("127.0.0.1", 6004))'

# Corrupted SUM-8 frame: 0x0A + 0x14 != 0xFF (dropped)
python3 -c 'import socket; socket.socket(socket.AF_INET, socket.SOCK_DGRAM).sendto(bytes.fromhex("0A14FF"), ("127.0.0.1", 6004))'
```

### 7. Standalone `data-handler` with Rule Trigger, `calculateChecksum`, and `injectData`

Use a bridge's `data-received` trigger channel together with `calculateChecksum` and `injectData` when you need custom validation or logging in a rule before parsing.

#### `net-standalone.things`

```java
net:udp-server:rawUdp [ port=6002, encoding="BINARY" ]

net:data-handler:validatedParser [ transform="BIN2JSON:byte a; byte b; ubyte c;" ] {
    Channels:
        Type number : valueA "Value A" [ stateTransformation="JSONPATH:$.a" ]
        Type number : valueB "Value B" [ stateTransformation="JSONPATH:$.b" ]
        Type number : valueC "Value C" [ stateTransformation="JSONPATH:$.c" ]
}
```

#### `net-standalone.rules`

```java
rule "Validate CRC and parse UDP frame"
when
    Channel "net:udp-server:rawUdp:data-received" triggered
then
    val String hexFrame = receivedEvent
    logDebug("net", "Received UDP frame: {}", hexFrame)

    // Expect 3 payload bytes (6 hex chars) + 2-byte big-endian CRC-16/CCITT-FALSE (4 hex chars)
    if (hexFrame.length == 10) {
        val String payloadHex = hexFrame.substring(0, 6)
        val int expectedCrc = Integer.parseInt(hexFrame.substring(6, 10), 16)

        val netActions = getActions("net", "net:data-handler:validatedParser")
        val long computedCrc = netActions.calculateChecksum("CRC-16/CCITT-FALSE", payloadHex)

        if (computedCrc == expectedCrc) {
            netActions.injectData(payloadHex)
        } else {
            logWarn("net", "CRC mismatch: expected {} but got {}", expectedCrc, computedCrc)
        }
    }
end
```

### 8. Parsing Swegon `0x71` Live Telemetry PDU

A Swegon Casa RS-485 broadcast PDU forwarded over UDP has the binary layout:

`CC 64 <CTRL> <DST> <SRC> <LEN> <MSG_TYPE> <BANK> <PAYLOAD...> <CRC_HI> <CRC_LO>`

- `patternFilter="^CC64.{8}71.*"` matches the `CC 64` header, 4 header bytes (`CTRL`, `DST`, `SRC`, `LEN`), and message type `0x71`.
- `checksumAlgorithm="CRC-16/CCITT-FALSE"` with `checksumStartOffset=1` skips the leading `0xCC` byte and verifies the big-endian CRC-16 in the last 2 bytes before parsing.

```java
Bridge net:udp-server:swegonUdp [ port=5000, encoding="BINARY" ] {
    Thing data-handler liveTelemetry [
        patternFilter="^CC64.{8}71.*",
        checksumAlgorithm="CRC-16/CCITT-FALSE",
        checksumStartOffset=1,
        transform="BIN2JSON:skip:8; byte outdoorTemp; byte supplyTemp; byte extractTemp; byte supplyTempHeated; byte t5; byte t6; byte t7; byte exhaustTemp; ubyte co2; ubyte humidity; ubyte supplyFanSpeed; ubyte extractFanSpeed; ubyte efficiency; byte[_] rest;"
    ] {
        Channels:
            Type number : outdoorTemp "Outdoor Temp" [ stateTransformation="JSONPATH:$.outdoorTemp", unit="°C" ]
            Type number : supplyTemp  "Supply Temp"  [ stateTransformation="JSONPATH:$.supplyTemp", unit="°C" ]
            Type number : extractTemp "Extract Temp" [ stateTransformation="JSONPATH:$.extractTemp", unit="°C" ]
            Type number : exhaustTemp "Exhaust Temp" [ stateTransformation="JSONPATH:$.exhaustTemp", unit="°C" ]
            Type number : humidity    "Humidity"     [ stateTransformation="JSONPATH:$.humidity", unit="%" ]
            Type number : efficiency  "Efficiency"   [ stateTransformation="JSONPATH:$.efficiency", unit="%" ]
    }
}
```
