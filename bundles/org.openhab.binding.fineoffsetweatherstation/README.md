# Fine Offset Weather Station Binding

This binding is for weather stations manufactured by [Fine Offset](http://www.foshk.com/).
These weather stations are white labeled products which are re-branded by many distribution companies around the world.
Some of these brands are e.g.:

- Aercus
- Ambient Weather
- Ecowitt
- ELV
- Froggit
- Misol
- Pantech
- Sainlogic
- Steinberg Systems
- Waldbeck Halley

Here is a product picture of how this Weather Station looks like:

![WH2650](doc/WH2650.png)

This binding works offline by [implementing the wire protocol](https://oss.ecowitt.net/uploads/20260112/TCP%20API%20Interface%20Communication%20Protocol%20V1.7.0.pdf) of the WiFi gateway device.
Gateways that additionally expose the [Ecowitt HTTP API](https://oss.ecowitt.net/uploads/20260114/HTTP%20API%20interface%20Protocol%20(Generic)-(V1.0.6-2026-1-14)%20.pdf) are used via that API instead, which is selected automatically during discovery (see [Protocol](#protocol)).

## Discussion

If you have any issues or feedback, please feel free to [get in touch via the community forum](https://community.openhab.org/t/fine-offset-weather-station-binding-discussion/134167)

## Supported Things

- `gateway`: A Fine Offset gateway device with the ThingTypeUID `fineoffsetweatherstation:gateway` which supports the [wire protocol](https://oss.ecowitt.net/uploads/20260112/TCP%20API%20Interface%20Communication%20Protocol%20V1.7.0.pdf) e.g.:
  - HP2550
  - HP3500
  - GW1000
  - GW1001
  - GW1002
  - GW1003
  - GW1100
  - GW2001
  - WN1900
  - WN1910
  - WH2350
  - WH2600
  - WH2610
  - WH2620
  - WH2650 (tested)
  - WH2680
  - WH2900
  - WH2950
  - WS980 ELV (tested)
  - WittBoy (tested)
- `sensor`: A Fine Offset sensor which is connected to the bridge with the ThingTypeUID `fineoffsetweatherstation:sensor`.
  It holds the signal and battery status of the sensor and, for the discrete add-on sensors, their measured values (see [`sensor` Channels](#sensor-channels)).
  This is a list of sensors supported by the protocol:
  - WH24 - 7-in-1 weather station, Sensor for wind speed & direction, solar radiation & light, temperature, humidity, rainfall
  - WH25 - 3-in-1 sensor temperature, humidity, pressure
  - WH26 - 2-in-1 sensor temperature, humidity
  - WH31 - 2-in-1 sensor temperature, humidity
  - WH34 - External temperature sensor
  - WH35 - Leaf wetness sensor
  - WH40 - Rainfall sensor
  - WH41 - Outdoor air quality sensor
  - WH45 - Air quality sensor
  - WH46D - 7-in-1 Indoor Air Quality Monitor
  - WH51 - Soil moisture sensor
  - WH52 - Soil moisture, temperature and electrical conductivity sensor (listed as a WH51 by the gateway; temperature and EC via the HTTP API only)
  - WH55 - Water leak detection sensor
  - WH57 - Lightning detection sensor
  - WH65 - 7-in-1 weather station for wind speed & direction, solar radiation & light, temperature, humidity and rainfall
  - WH68 - 4-in-1 weather station - Solar-powered sensor for wind speed & direction, solar radiation & light
  - WH80 - 6-in-1 weather station - Ultrasonic sensor for wind speed & direction, solar radiation & light, temperature & humidity
  - WH90 - 7-in-1 weather station - Ultrasonic sensor for wind speed & direction, solar radiation & light, temperature, humidity and haptic rainfall Sensor
  - WS85 - Sensor for wind speed & direction and rainfall
  - WH54 - Liquid depth sensor (LDS)
  - WN20 - Rain Gauge Mini
  - WN38 - Black globe temperature sensor

### Unsupported Devices

Some weather stations have firmware that does not allow you to query live-data directly.
In this case you have to configure a service to which the data is sent.
Please try if here the [IPObserver binding](https://www.openhab.org/addons/bindings/ipobserver/) offers an alternative.
Known weather stations not compatible with this binding:

- [WH3000](https://community.openhab.org/t/fine-offset-weather-station-binding-beta-and-discussion/134167/52)
- [Ecowitt HP2564C](https://community.openhab.org/t/fine-offset-weather-station-binding-discussion/134167/134)

If your gateway does not support reading out live-data, a second gateway can be used to read out the sensors for openHAB.
[This approach has been tested by a community member](https://community.openhab.org/t/fine-offset-weather-station-binding-discussion/134167/151).

## Discovery

This binding supports discovery of Fine Offset gateway devices by sending a broadcast message.
The sensors paired with a gateway are discovered once the gateway Thing is online.
With the `HTTP_ECOWITT` protocol, a name given to a sensor in the gateway's app or web interface is shown in its discovery label.

## Thing Configuration

### `gateway` Thing Configuration

| Name                    | Type    | Description                                                                                   | Default | Required | Advanced |
|-------------------------|---------|-----------------------------------------------------------------------------------------------|---------|----------|----------|
| ip                      | text    | The Hostname or IP address of the device                                                      | N/A     | yes      | no       |
| port                    | integer | The TCP port of the gateway (not used by `HTTP_ECOWITT`, which always uses port 80)           | 45000   | yes      | no       |
| protocol                | text    | The protocol to use, see [Protocol](#protocol): `DEFAULT`, `ELV` or `HTTP_ECOWITT`            | DEFAULT | no       | no       |
| pollingInterval         | integer | Polling period for refreshing the data in seconds                                             | 16      | yes      | yes      |
| discoverInterval        | integer | Interval in seconds to fetch registered sensors, battery status and signal strength           | 900     | yes      | yes      |
| timeout                 | integer | Seconds to wait for a connection or an answer; increase it for slow Wi-Fi links               | 10      | no       | yes      |
| failedPollsUntilOffline | integer | Consecutive failed polls before the gateway goes OFFLINE; until then the last values are kept | 3       | no       | yes      |

#### Protocol

| Value          | Description                                                                                                                       |
|----------------|-----------------------------------------------------------------------------------------------------------------------------------|
| `DEFAULT`      | The TCP binary protocol (port 45000), used by most Fine Offset gateways.                                                          |
| `ELV`          | The TCP binary protocol variant used by ELV devices (e.g. WS980).                                                                 |
| `HTTP_ECOWITT` | The Ecowitt HTTP API (port 80), see below.                                                                                        |

The HTTP API reports more data (e.g. the _feels like_ temperature, a piezo _raining_ indicator and solar radiation in W/m²) and is preferred automatically during discovery when the gateway answers `get_version` with `"platform": "ecowitt"`.
Discovery probes the HTTP API first and falls back to the TCP protocols.

Ecowitt no longer maintains the TCP protocol (announced January 2026): sensors introduced from then on are only reported via the HTTP API.
Gateways that support the HTTP API should therefore use `HTTP_ECOWITT`.
Switching an existing gateway Thing to it keeps its sensor Things, and values reported by both protocols keep their channels.

Values reported by the HTTP API in the unit configured on the gateway (e.g. °F, inHg, mph) are normalized to the binding's units, so the channels are identical regardless of the transport or the gateway's display settings.
A few channels are only available via the HTTP API and therefore only appear on gateways using the `HTTP_ECOWITT` protocol: `temperature-feels-like`, `vapor-pressure-deficit`, `irradiation-solar`, `piezo-rain-state`, `rain-24-hours`, `piezo-rain-24-hours`, the WH54 channels `air-distance-lds-channel-<n>` and `liquid-depth-lds-channel-<n>`, the WH52 soil electrical conductivity `ec-soil-channel-<n>`, the air quality index (AQI) channels and `uptime`.
The HTTP API does not report the 24-hour PM2.5 averages of the WH41 sensors (`air-quality-24-hour-average-channel-<n>`).

The gateways report the rain gauge calibration factor (rain gain) where older firmware reported the rainfall of the current hour, so `rain-gain` replaces `rain-hour` and `piezo-rain-hour`, except for the `ELV` protocol, which still reports `rain-hour`.
The piezo rain gauge reports no gain with its readings (its per-range gains are calibration settings), so it has no gain channel.
As far as WS85 sensor type and similar models, like WS80 and WH90, the `batteryLevel` channel is only available via the HTTP API.

### `sensor` Thing Configuration

| Name   | Type | Description                                                                                                                            | Default | Required | Advanced |
|--------|------|----------------------------------------------------------------------------------------------------------------------------------------|---------|----------|----------|
| sensor | text | The name of sensor attached to the gateway (multiple sensors of the same type may have different names according to the bound channel) | N/A     | yes      | no       |

Valid sensors:

- WH24
- WH65
- WH68
- WH80
- WH40
- WH25
- WH26
- WH31_CH1
- WH31_CH2
- WH31_CH3
- WH31_CH4
- WH31_CH5
- WH31_CH6
- WH31_CH7
- WH31_CH8
- WH51_CH1
- WH51_CH2
- WH51_CH3
- WH51_CH4
- WH51_CH5
- WH51_CH6
- WH51_CH7
- WH51_CH8
- WH41_CH1
- WH41_CH2
- WH41_CH3
- WH41_CH4
- WH57
- WH55_CH1
- WH55_CH2
- WH55_CH3
- WH55_CH4
- WH34_CH1
- WH34_CH2
- WH34_CH3
- WH34_CH4
- WH34_CH5
- WH34_CH6
- WH34_CH7
- WH34_CH8
- WH45
- WH35_CH1
- WH35_CH2
- WH35_CH3
- WH35_CH4
- WH35_CH5
- WH35_CH6
- WH35_CH7
- WH35_CH8
- WH90
- WS85
- WH51_CH9
- WH51_CH10
- WH51_CH11
- WH51_CH12
- WH51_CH13
- WH51_CH14
- WH51_CH15
- WH51_CH16
- WH54_CH1
- WH54_CH2
- WH54_CH3
- WH54_CH4
- WN20
- WN38

## Channels

### `gateway` Channels

The channels are created dynamically for the values the gateway reports.
A channel is removed again when its value has been missing from 60 consecutive polls (e.g. because its sensor was unpaired); the same applies to the measurement channels of a `sensor` Thing, except while the gateway receives no signal from the sensor.
A failed poll does not count towards this.

| Channel                               | Type                        | Read/Write | Description                                    |
|---------------------------------------|-----------------------------|------------|------------------------------------------------|
| temperature-indoor                    | Number:Temperature          | R          | Indoor Temperature                             |
| temperature-outdoor                   | Number:Temperature          | R          | Outdoor Temperature                            |
| temperature-dew-point                 | Number:Temperature          | R          | Dew Point                                      |
| temperature-wind-chill                | Number:Temperature          | R          | Perceived Temperature                          |
| temperature-heat-index                | Number:Temperature          | R          | Heat Index                                     |
| temperature-feels-like                | Number:Temperature          | R          | Feels Like Temperature (HTTP API only)         |
| temperature-black-globe               | Number:Temperature          | R          | Black Globe Temperature                        |
| temperature-wet-bulb-globe            | Number:Temperature          | R          | Wet Bulb Globe Temperature                     |
| humidity-indoor                       | Number:Dimensionless        | R          | Humidity Inside                                |
| humidity-outdoor                      | Number:Dimensionless        | R          | Humidity Outside                               |
| vapor-pressure-deficit                | Number:Pressure             | R          | Vapor Pressure Deficit (HTTP API only)         |
| pressure-absolute                     | Number:Pressure             | R          | Absolute Pressure                              |
| pressure-relative                     | Number:Pressure             | R          | Relative Pressure                              |
| direction-wind                        | Number:Angle                | R          | Wind Direction                                 |
| direction-wind-avg-10min              | Number:Angle                | R          | Wind Direction (10-Minute Average)             |
| speed-wind                            | Number:Speed                | R          | Wind Speed                                     |
| speed-gust                            | Number:Speed                | R          | Gust Speed                                     |
| rain-event                            | Number:Length               | R          | Amount of Rainfall At the last Rain            |
| rain-rate                             | Number:Speed                | R          | Rainfall Rate                                  |
| rain-gain                             | Number                      | R          | Rain gauge calibration factor (advanced)       |
| rain-hour                             | Number:Length               | R          | Rainfall Current Hour (`ELV` protocol only)    |
| rain-24-hours                         | Number:Length               | R          | Rainfall Last 24 Hours                         |
| rain-day                              | Number:Length               | R          | Rainfall Today                                 |
| rain-week                             | Number:Length               | R          | Rainfall this Week                             |
| rain-month                            | Number:Length               | R          | Rainfall this Month                            |
| rain-year                             | Number:Length               | R          | Rainfall this Year                             |
| rain-total                            | Number:Length               | R          | Rainfall Total                                 |
| illumination                          | Number:Illuminance          | R          | Light Intensity                                |
| irradiation-solar                     | Number:Intensity            | R          | Solar Irradiation (HTTP API only)              |
| irradiation-uv                        | Number:Intensity            | R          | UV Irradiation                                 |
| uv-index                              | Number:Dimensionless        | R          | UV Index                                       |
| wind-max-day                          | Number:Speed                | R          | Maximum Wind Speed Today                       |
| temperature-channel-1                 | Number:Temperature          | R          | Temperature Channel 1                          |
| temperature-channel-2                 | Number:Temperature          | R          | Temperature Channel 2                          |
| temperature-channel-3                 | Number:Temperature          | R          | Temperature Channel 3                          |
| temperature-channel-4                 | Number:Temperature          | R          | Temperature Channel 4                          |
| temperature-channel-5                 | Number:Temperature          | R          | Temperature Channel 5                          |
| temperature-channel-6                 | Number:Temperature          | R          | Temperature Channel 6                          |
| temperature-channel-7                 | Number:Temperature          | R          | Temperature Channel 7                          |
| temperature-channel-8                 | Number:Temperature          | R          | Temperature Channel 8                          |
| humidity-channel-1                    | Number:Dimensionless        | R          | Humidity Channel 1                             |
| humidity-channel-2                    | Number:Dimensionless        | R          | Humidity Channel 2                             |
| humidity-channel-3                    | Number:Dimensionless        | R          | Humidity Channel 3                             |
| humidity-channel-4                    | Number:Dimensionless        | R          | Humidity Channel 4                             |
| humidity-channel-5                    | Number:Dimensionless        | R          | Humidity Channel 5                             |
| humidity-channel-6                    | Number:Dimensionless        | R          | Humidity Channel 6                             |
| humidity-channel-7                    | Number:Dimensionless        | R          | Humidity Channel 7                             |
| humidity-channel-8                    | Number:Dimensionless        | R          | Humidity Channel 8                             |
| temperature-soil-channel-1            | Number:Temperature          | R          | Soil Temperature Channel 1                     |
| temperature-soil-channel-2            | Number:Temperature          | R          | Soil Temperature Channel 2                     |
| temperature-soil-channel-3            | Number:Temperature          | R          | Soil Temperature Channel 3                     |
| temperature-soil-channel-4            | Number:Temperature          | R          | Soil Temperature Channel 4                     |
| temperature-soil-channel-5            | Number:Temperature          | R          | Soil Temperature Channel 5                     |
| temperature-soil-channel-6            | Number:Temperature          | R          | Soil Temperature Channel 6                     |
| temperature-soil-channel-7            | Number:Temperature          | R          | Soil Temperature Channel 7                     |
| temperature-soil-channel-8            | Number:Temperature          | R          | Soil Temperature Channel 8                     |
| temperature-soil-channel-9            | Number:Temperature          | R          | Soil Temperature Channel 9                     |
| temperature-soil-channel-10           | Number:Temperature          | R          | Soil Temperature Channel 10                    |
| temperature-soil-channel-11           | Number:Temperature          | R          | Soil Temperature Channel 11                    |
| temperature-soil-channel-12           | Number:Temperature          | R          | Soil Temperature Channel 12                    |
| temperature-soil-channel-13           | Number:Temperature          | R          | Soil Temperature Channel 13                    |
| temperature-soil-channel-14           | Number:Temperature          | R          | Soil Temperature Channel 14                    |
| temperature-soil-channel-15           | Number:Temperature          | R          | Soil Temperature Channel 15                    |
| temperature-soil-channel-16           | Number:Temperature          | R          | Soil Temperature Channel 16                    |
| moisture-soil-channel-1               | Number:Dimensionless        | R          | Soil Moisture Channel 1                        |
| moisture-soil-channel-2               | Number:Dimensionless        | R          | Soil Moisture Channel 2                        |
| moisture-soil-channel-3               | Number:Dimensionless        | R          | Soil Moisture Channel 3                        |
| moisture-soil-channel-4               | Number:Dimensionless        | R          | soil Moisture Channel 4                        |
| moisture-soil-channel-5               | Number:Dimensionless        | R          | Soil Moisture Channel 5                        |
| moisture-soil-channel-6               | Number:Dimensionless        | R          | Soil Moisture Channel 6                        |
| moisture-soil-channel-7               | Number:Dimensionless        | R          | Soil Moisture Channel 7                        |
| moisture-soil-channel-8               | Number:Dimensionless        | R          | Soil Moisture Channel 8                        |
| moisture-soil-channel-9               | Number:Dimensionless        | R          | Soil Moisture Channel 9                        |
| moisture-soil-channel-10              | Number:Dimensionless        | R          | Soil Moisture Channel 10                       |
| moisture-soil-channel-11              | Number:Dimensionless        | R          | Soil Moisture Channel 11                       |
| moisture-soil-channel-12              | Number:Dimensionless        | R          | Soil Moisture Channel 12                       |
| moisture-soil-channel-13              | Number:Dimensionless        | R          | soil Moisture Channel 13                       |
| moisture-soil-channel-14              | Number:Dimensionless        | R          | Soil Moisture Channel 14                       |
| moisture-soil-channel-15              | Number:Dimensionless        | R          | Soil Moisture Channel 15                       |
| moisture-soil-channel-16              | Number:Dimensionless        | R          | Soil Moisture Channel 16                       |
| ec-soil-channel-1                     | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 1  |
| ec-soil-channel-2                     | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 2  |
| ec-soil-channel-3                     | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 3  |
| ec-soil-channel-4                     | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 4  |
| ec-soil-channel-5                     | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 5  |
| ec-soil-channel-6                     | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 6  |
| ec-soil-channel-7                     | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 7  |
| ec-soil-channel-8                     | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 8  |
| ec-soil-channel-9                     | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 9  |
| ec-soil-channel-10                    | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 10 |
| ec-soil-channel-11                    | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 11 |
| ec-soil-channel-12                    | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 12 |
| ec-soil-channel-13                    | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 13 |
| ec-soil-channel-14                    | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 14 |
| ec-soil-channel-15                    | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 15 |
| ec-soil-channel-16                    | Number:ElectricConductivity | R          | Soil Electrical Conductivity (WH52) Channel 16 |
| air-distance-lds-channel-1            | Number:Length               | R          | Air Distance (WH54) Channel 1                  |
| air-distance-lds-channel-2            | Number:Length               | R          | Air Distance (WH54) Channel 2                  |
| air-distance-lds-channel-3            | Number:Length               | R          | Air Distance (WH54) Channel 3                  |
| air-distance-lds-channel-4            | Number:Length               | R          | Air Distance (WH54) Channel 4                  |
| liquid-depth-lds-channel-1            | Number:Length               | R          | Liquid Depth (WH54) Channel 1                  |
| liquid-depth-lds-channel-2            | Number:Length               | R          | Liquid Depth (WH54) Channel 2                  |
| liquid-depth-lds-channel-3            | Number:Length               | R          | Liquid Depth (WH54) Channel 3                  |
| liquid-depth-lds-channel-4            | Number:Length               | R          | Liquid Depth (WH54) Channel 4                  |
| air-quality-24-hour-average-channel-1 | Number:Density              | R          | PM2.5 Air Quality 24 Hour Average Channel 1    |
| air-quality-24-hour-average-channel-2 | Number:Density              | R          | PM2.5 Air Quality 24 Hour Average Channel 2    |
| air-quality-24-hour-average-channel-3 | Number:Density              | R          | PM2.5 Air Quality 24 Hour Average Channel 3    |
| air-quality-24-hour-average-channel-4 | Number:Density              | R          | PM2.5 Air Quality 24 Hour Average Channel 4    |
| air-quality-channel-1                 | Number:Density              | R          | PM2.5 Air Quality Channel 1                    |
| air-quality-channel-2                 | Number:Density              | R          | PM2.5 Air Quality Channel 2                    |
| air-quality-channel-3                 | Number:Density              | R          | PM2.5 Air Quality Channel 3                    |
| air-quality-channel-4                 | Number:Density              | R          | PM2.5 Air Quality Channel 4                    |
| air-quality-index-channel-1           | Number                      | R          | PM2.5 AQI Channel 1 (HTTP API only)            |
| air-quality-24-hour-index-channel-1   | Number                      | R          | PM2.5 AQI 24 Hours Channel 1 (HTTP API only)   |
| air-quality-index-channel-2           | Number                      | R          | PM2.5 AQI Channel 2 (HTTP API only)            |
| air-quality-24-hour-index-channel-2   | Number                      | R          | PM2.5 AQI 24 Hours Channel 2 (HTTP API only)   |
| air-quality-index-channel-3           | Number                      | R          | PM2.5 AQI Channel 3 (HTTP API only)            |
| air-quality-24-hour-index-channel-3   | Number                      | R          | PM2.5 AQI 24 Hours Channel 3 (HTTP API only)   |
| air-quality-index-channel-4           | Number                      | R          | PM2.5 AQI Channel 4 (HTTP API only)            |
| air-quality-24-hour-index-channel-4   | Number                      | R          | PM2.5 AQI 24 Hours Channel 4 (HTTP API only)   |
| water-leak-channel-1                  | Switch                      | R          | Water Leak Detection Channel 1                 |
| water-leak-channel-2                  | Switch                      | R          | Water Leak Detection Channel 2                 |
| water-leak-channel-3                  | Switch                      | R          | Water Leak Detection Channel 3                 |
| water-leak-channel-4                  | Switch                      | R          | Water Leak Detection Channel 4                 |
| lightning-distance                    | Number:Length               | R          | Lightning Distance                             |
| lightning-time                        | DateTime                    | R          | Time of last Lightning Strike                  |
| lightning-counter                     | Number                      | R          | Lightning Strikes Today                        |
| temperature-external-channel-1        | Number:Temperature          | R          | External Temperature Sensor Channel 1          |
| temperature-external-channel-2        | Number:Temperature          | R          | External Temperature Sensor Channel 2          |
| temperature-external-channel-3        | Number:Temperature          | R          | External Temperature Sensor Channel 3          |
| temperature-external-channel-4        | Number:Temperature          | R          | External Temperature Sensor Channel 4          |
| temperature-external-channel-5        | Number:Temperature          | R          | External Temperature Sensor Channel 5          |
| temperature-external-channel-6        | Number:Temperature          | R          | External Temperature Sensor Channel 6          |
| temperature-external-channel-7        | Number:Temperature          | R          | External Temperature Sensor Channel 7          |
| temperature-external-channel-8        | Number:Temperature          | R          | External Temperature Sensor Channel 8          |
| sensor-co2-temperature                | Number:Temperature          | R          | Temperature (CO2-Sensor)                       |
| sensor-co2-humidity                   | Number:Dimensionless        | R          | Humidity (CO2-Sensor)                          |
| sensor-co2-pm1                        | Number:Density              | R          | PM1 Air Quality (CO2-Sensor)                   |
| sensor-co2-pm1-24-hour-average        | Number:Density              | R          | PM1 Air Quality 24 Hour Average (CO2-Sensor)   |
| sensor-co2-pm4                        | Number:Density              | R          | PM4 Air Quality (CO2-Sensor)                   |
| sensor-co2-pm4-24-hour-average        | Number:Density              | R          | PM4 Air Quality 24 Hour Average (CO2-Sensor)   |
| sensor-co2-pm10                       | Number:Density              | R          | PM10 Air Quality (CO2-Sensor)                  |
| sensor-co2-pm10-24-hour-average       | Number:Density              | R          | PM10 Air Quality 24 Hour Average (CO2-Sensor)  |
| sensor-co2-pm25                       | Number:Density              | R          | PM2.5 Air Quality (CO2-Sensor)                 |
| sensor-co2-pm25-24-hour-average       | Number:Density              | R          | PM2.5 Air Quality 24 Hour Average (CO2-Sensor) |
| sensor-co2-co2                        | Number:Dimensionless        | R          | CO2                                            |
| sensor-co2-co2-24-hour-average        | Number:Dimensionless        | R          | CO2 24 Hour Average                            |
| sensor-co2-pm25-aqi                   | Number                      | R          | PM2.5 AQI (CO2-Sensor, HTTP API only)          |
| sensor-co2-pm25-24-hour-aqi           | Number                      | R          | PM2.5 AQI 24 Hours (CO2-Sensor, HTTP API only) |
| sensor-co2-pm10-aqi                   | Number                      | R          | PM10 AQI (CO2-Sensor, HTTP API only)           |
| sensor-co2-pm10-24-hour-aqi           | Number                      | R          | PM10 AQI 24 Hours (CO2-Sensor, HTTP API only)  |
| sensor-co2-pm1-aqi                    | Number                      | R          | PM1 AQI (CO2-Sensor, HTTP API only)            |
| sensor-co2-pm1-24-hour-aqi            | Number                      | R          | PM1 AQI 24 Hours (CO2-Sensor, HTTP API only)   |
| sensor-co2-pm4-aqi                    | Number                      | R          | PM4 AQI (CO2-Sensor, HTTP API only)            |
| sensor-co2-pm4-24-hour-aqi            | Number                      | R          | PM4 AQI 24 Hours (CO2-Sensor, HTTP API only)   |
| sensor-co2-wh46-battery-level         | Number                      | R          | Battery Level WH46                             |
| leaf-wetness-channel-1                | Number:Dimensionless        | R          | Leaf Moisture Channel 1                        |
| leaf-wetness-channel-2                | Number:Dimensionless        | R          | Leaf Moisture Channel 2                        |
| leaf-wetness-channel-3                | Number:Dimensionless        | R          | Leaf Moisture Channel 3                        |
| leaf-wetness-channel-4                | Number:Dimensionless        | R          | Leaf Moisture Channel 4                        |
| leaf-wetness-channel-5                | Number:Dimensionless        | R          | Leaf Moisture Channel 5                        |
| leaf-wetness-channel-6                | Number:Dimensionless        | R          | Leaf Moisture Channel 6                        |
| leaf-wetness-channel-7                | Number:Dimensionless        | R          | Leaf Moisture Channel 7                        |
| leaf-wetness-channel-8                | Number:Dimensionless        | R          | Leaf Moisture Channel 8                        |
| piezo-rain-rate                       | Number:Speed                | R          | Piezo - Rainfall Rate                          |
| piezo-rain-state                      | Switch                      | R          | Piezo - Raining (HTTP API only)                |
| piezo-rain-event                      | Number:Length               | R          | Piezo - Amount of Rainfall At the last Rain    |
| piezo-rain-24-hours                   | Number:Length               | R          | Piezo - Rainfall Last 24 Hours                 |
| piezo-rain-day                        | Number:Length               | R          | Piezo - Rainfall Today                         |
| piezo-rain-week                       | Number:Length               | R          | Piezo - Rainfall this Week                     |
| piezo-rain-month                      | Number:Length               | R          | Piezo - Rainfall this Month                    |
| piezo-rain-year                       | Number:Length               | R          | Piezo - Rainfall this Year                     |
| free-heap-size                        | Number:DataAmount           | R          | Free Heap Size                                 |
| uptime                                | Number:Time                 | R          | Gateway Uptime (HTTP API only)                 |

NOTE: Not every gateway provides all available data, even if they are displayed in the WS-View app.
Especially the channels `temperature-dew-point` or `temperature-wind-chill` are derived from other measured values.

### `sensor` Channels

| Channel        | Type                     | Read/Write | Description                 |
|----------------|--------------------------|------------|-----------------------------|
| signal         | Number                   | R          | The sensors signal strength |
| batteryLevel   | Number                   | R          | The sensors battery level   |
| batteryVoltage | Number:ElectricPotential | R          | The sensors battery voltage |
| lowBattery     | Switch                   | R          | The sensors battery status  |

Only the battery channels the sensor reports a value for are present; which ones depends on the sensor type and on the protocol (e.g. the TCP protocol reports a voltage for a WH51, the HTTP API a level).
A sensor the gateway receives no signal from is OFFLINE (COMMUNICATION_ERROR), and a sensor no longer paired with the gateway is OFFLINE (GONE).
Until the gateway has reported the sensor, its status is UNKNOWN.

## Deprecated channels

Discrete add-on sensors (WH31, WH51, WH41, WH55, WH57, WH34, WH35, WH45, WH25) now expose their measured values
directly on their own sensor Thing, alongside the signal and battery channels. The corresponding dynamic channels on
the gateway (bridge) Thing are still created and updated for backwards compatibility, but are **deprecated**: their
description carries a translatable note naming the full `ChannelUID` of the equivalent channel on the sensor Thing.
For example, when a WH51 soil-moisture sensor is configured as `WH51_CH1` under a gateway with id `3906700515`:

```text
(deprecated — this value is now also available on the sensor Thing as channel: fineoffsetweatherstation:sensor:3906700515:WH51_CH1:moisture-soil-channel)
```

When no matching sensor Thing is yet configured in openHAB, the note reads:

```text
(deprecated — this value is now also available on the sensor Thing)
```

Prefer linking your items to the channels on the sensor Thing; the gateway-side duplicates may be removed in a future release.

This does not affect the main outdoor array (WH24/WH65/WH69/WH68/WH80/WH90/WS85), the rain group, or the aggregate
`common_list` values — those remain gateway-only.

## Full Example

This is an example configuration for the WH2650 gateway

_weatherstation.things_:

```java
Bridge fineoffsetweatherstation:gateway:3906700515 "Weather station" [
     ip="192.168.1.42",
     port=45000,
     discoverInterval=900,
     pollingInterval=16,
     protocol="DEFAULT"
] {
 Thing sensor WH25 "WH25" [sensor="WH25"]
 Thing sensor WH65 "WH65" [sensor="WH65"]
}
```

_weatherstation.items_:

```java
Group WH25 "WH25"  <Sensor> ["Sensor"]
Number SignalWH25        "Signal WH25"      <QualityOfService> (WH25) ["Measurement", "SignalStrength"] { channel="fineoffsetweatherstation:sensor:3906700515:WH25:signal" }
Switch BatteryStatusWH25 "Low Battery WH25" <LowBattery>       (WH25) ["Alarm", "LowBattery"] { channel="fineoffsetweatherstation:sensor:3906700515:WH25:lowBattery" }

Group WH65 "WH65"  <Sensor> ["Sensor"]
Number SignalWH65 "Signal WH65" <QualityOfService> (WH65) ["Measurement", "SignalStrength"] { channel="fineoffsetweatherstation:sensor:3906700515:WH65:signal" }
Switch BatteryStatusWH65 "Low Battery WH65" <LowBattery> (WH65) ["Alarm", "LowBattery"] { channel="fineoffsetweatherstation:sensor:3906700515:WH65:lowBattery" }

Group gOutdoor "Outdoor" ["Location"]
Number:Temperature        weather_temperature_outdoor  "Outdoor Temperature"                 <Temperature> (gOutdoor) ["Measurement", "Temperature"] { channel="fineoffsetweatherstation:gateway:3906700515:temperature-outdoor" }
Number:Temperature        weather_temperature_indoor   "Inside temperature"                  <Temperature>            ["Measurement", "Temperature"]  { channel="fineoffsetweatherstation:gateway:3906700515:temperature-indoor" }
Number:Dimensionless      weather_humidity_indoor      "Humidity inside"                     <Humidity>               ["Measurement", "Humidity"]     { unit="%", channel="fineoffsetweatherstation:gateway:3906700515:humidity-indoor" }
Number:Pressure           weather_pressure_absolute    "Absolute pressure"                   <Pressure>    (gOutdoor) ["Measurement", "Pressure"]     { unit="hPa", channel="fineoffsetweatherstation:gateway:3906700515:pressure-absolute" }
Number:Pressure           weather_pressure_relative    "Relative pressure"                   <Pressure>    (gOutdoor) ["Measurement", "Pressure"]     { unit="hPa", channel="fineoffsetweatherstation:gateway:3906700515:pressure-relative" }
Number:Dimensionless      weather_humidity_outdoor     "Humidity outside"                    <Humidity>    (gOutdoor) ["Measurement", "Humidity"]     { unit="%", channel="fineoffsetweatherstation:gateway:3906700515:humidity-outdoor" }
Number:Angle              weather_direction_wind       "Wind direction"                      <Wind>        (gOutdoor) ["Measurement", "Wind"]         { channel="fineoffsetweatherstation:gateway:3906700515:direction-wind" }
Number:Speed              weather_speed_wind           "Wind speed"                          <Wind>        (gOutdoor) ["Measurement", "Wind"]         { channel="fineoffsetweatherstation:gateway:3906700515:speed-wind" }
Number:Speed              weather_speed_gust           "Gust speed"                          <Wind>        (gOutdoor) ["Measurement", "Wind"]         { channel="fineoffsetweatherstation:gateway:3906700515:speed-gust" }
Number:Illuminance        weather_illumination         "Light intensity"                     <Sun>         (gOutdoor) ["Measurement", "Light"]        { channel="fineoffsetweatherstation:gateway:3906700515:illumination" }
Number:Intensity          weather_irradiation_uv       "UV radiation"                        <Sun>         (gOutdoor) ["Measurement", "Ultraviolet"]  { unit="mW/m²", channel="fineoffsetweatherstation:gateway:3906700515:irradiation-uv" }
Number                    weather_uv_index             "UV Index"                            <Sun>         (gOutdoor) ["Measurement", "Ultraviolet"]  { channel="fineoffsetweatherstation:gateway:3906700515:uv-index" }
Number:Speed              weather_max_day              "Maximum wind speed today"            <Wind>        (gOutdoor) ["Measurement", "Wind"]         { channel="fineoffsetweatherstation:gateway:3906700515:wind-max-day" }
Number:Speed              weather_rain_rate            "Rainfall rate"                       <Rain>        (gOutdoor) ["Measurement", "Rain"]         { unit="mm/h", channel="fineoffsetweatherstation:gateway:3906700515:rain-rate" }
Number:Length             weather_rain_day             "Rainfall today"                      <Rain>        (gOutdoor) ["Measurement", "Rain"]         { unit="mm", channel="fineoffsetweatherstation:gateway:3906700515:rain-day" }
Number:Length             weather_rain_week            "Rainfall this week"                  <Rain>        (gOutdoor) ["Measurement", "Rain"]         { unit="mm", channel="fineoffsetweatherstation:gateway:3906700515:rain-week" }
Number:Length             weather_rain_month           "Rainfall this month"                 <Rain>        (gOutdoor) ["Measurement", "Rain"]         { unit="mm", channel="fineoffsetweatherstation:gateway:3906700515:rain-month" }
Number:Length             weather_rain_year            "Rainfall this year "                 <Rain>        (gOutdoor) ["Measurement", "Rain"]         { unit="mm", channel="fineoffsetweatherstation:gateway:3906700515:rain-year" }
Number:Length             weather_rain_event           "Amount of rainfall at the last rain" <Rain>        (gOutdoor) ["Measurement", "Rain"]         { unit="mm", channel="fineoffsetweatherstation:gateway:3906700515:rain-event" }
```
