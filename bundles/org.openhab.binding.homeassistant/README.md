# Home Assistant  Binding

Devices that use [Home Assistant MQTT Discovery](https://www.home-assistant.io/integrations/mqtt/#mqtt-discovery) are automatically configured with this binding.
Components that share a common `device.identifiers` will automatically be grouped together as a single Thing.
Each component will be represented as a Channel Group, with the attributes of that component being individual channels.

## Discovery

Any device that publishes the component configuration under the `homeassistant` prefix in MQTT will have their components automatically discovered and added to the Inbox.
You can also manually create a Thing, and provide the individual component topics, as well as a different discovery prefix.
[Device Discovery](https://www.home-assistant.io/integrations/mqtt/#device-discovery-payload) is supported as well.

If an entity sets either `enabled_by_default` or `visible_by_default` to `false`, all of its channels are marked as advanced.

## Example

### Things file

```java

Bridge mqtt:broker:mybroker [ host="192.168.1.10", secure=false ] {
    // 1) Single component configuration; channels won't be created until config is received from the MQTT broker
    Thing homeassistant:device:kitchen_button [ topics="button/kitchen_button/restart" ]

    // 2) Device-level configuration topic; channels won't be created until config is received from the MQTT broker
    Thing homeassistant:device:kitchen_device [ topics="device/kitchen" ]

    // 3) Device-level configuration with full JSON in deviceConfig
    // Channels are restored from deviceConfig immediately, so the Thing is usable
    // even before the retained MQTT discovery message is received from the broker.
    Thing homeassistant:device:kitchen_cached [ topics="device/kitchen", deviceConfig="{\"dev\":{\"ids\":\"ea334450945afc\",\"name\":\"Kitchen\"},\"o\":{\"name\":\"bla2mqtt\",\"sw\":\"2.1\"},\"cmps\":{\"temperature\":{\"p\":\"sensor\",\"device_class\":\"temperature\",\"unit_of_measurement\":\"°C\",\"value_template\":\"{{ value_json.temperature}}\",\"unique_id\":\"temp01ae_t\"},\"humidity\":{\"p\":\"sensor\",\"device_class\":\"humidity\",\"unit_of_measurement\":\"%\",\"value_template\":\"{{ value_json.humidity}}\",\"unique_id\":\"temp01ae_h\"}},\"state_topic\":\"sensorKitchen/state\",\"qos\":2}" ]
}
```

## Supported Components and Channels

The following components (and their associated channels) are supported.
If a component has multiple channels, they are put together in a channel group with the component's ID.
If a component only has a single channel, that channel is renamed with the component's ID, and placed directly on the Thing, without a group.<br>
Note that most channels are optional, and may not be present.<br>
Note also that just because these tables show that a channel may be read/write, full functionality is dependent on the device.

### [Alarm Control Panel](https://www.home-assistant.io/integrations/alarm_control_panel.mqtt/)

| Channel ID      | Type   | R/W | Description                                                                                                                                                                                                                                                                                                                                                                                                         |
|-----------------|--------|-----|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| state           | String | R/W | The current state of the alarm system, and the ability to change its state. Inspect the state and command descriptions for values supported by your device. Possible values are ARM_AWAY, ARM_CUSTOM_BYPASS, ARM_HOME, ARM_NIGHT, ARM_VACATION, DISARM, TRIGGER for commands; armed_away, armed_custom_bypass, armed_home, armed_night, armed_vacation, arming, disarmed, disarming, pending, triggered for states. |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string.                                                                                                                                                                                                                                                                                                                                                                 |

### [Binary Sensor](https://www.home-assistant.io/integrations/binary_sensor.mqtt/)

| Channel ID      | Type   | R/W | Description                                                                                                                                                                                                      |
|-----------------|--------|-----|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| sensor          | Switch | RO  | The current state of the sensor (on/off). See [Home Assistant documentation](https://www.home-assistant.io/integrations/binary_sensor/#device-class) for how to interpret the value for specific device classes. |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string.                                                                                                                                                              |

### [Button](https://www.home-assistant.io/integrations/button.mqtt/)

| Channel ID      | Type   | R/W | Description                                         |
|-----------------|--------|-----|-----------------------------------------------------|
| button          | String | WO  | Send PRESS to activate the button.                  |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string. |

### [Camera](https://www.home-assistant.io/integrations/camera.mqtt/)<br>

| Channel ID      | Type   | R/W | Description                                         |
|-----------------|--------|-----|-----------------------------------------------------|
| camera          | Image  | RO  | The latest image received.                          |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string. |

### [Climate](https://www.home-assistant.io/integrations/climate.mqtt/)

| Channel ID          | Type                 | R/W | Description                                                                              |
|---------------------|----------------------|-----|------------------------------------------------------------------------------------------|
| action              | String               | RO  | The current operating state of the HVAC device.                                          |
| current-temperature | Number               | RO  | The current temperature.                                                                 |
| fan-mode            | String               | R/W | The desired fan speed. Inspect the state description for allowed values.                 |
| current-humidity    | Number:Dimensionless | RO  | The current relative humidity.                                                           |
| target-humidity     | Number:Dimensionless | RO  | The desired relative humidity.                                                           |
| mode                | String               | R/W | The desired operating mode. Inspect the state description for allowed values.            |
| preset-mode         | String               | R/W | The current preset mode (such as `eco`, `away`, `boost`, `comfort`, `home`, or `sleep`.) |
| swing               | String               | R/W | The desired swing mode. Inspect the state description for allowed values.                |
| temperature         | Number               | R/W | The desired temperature.                                                                 |
| temperature-high    | Number               | R/W | The desired maximum temperature.                                                         |
| temperature-low     | Number               | R/W | The desired minimum temperature.                                                         |
| power               | Switch               | WO  | Use to turn the HVAC on or off, regardless of mode.                                      |
| json-attributes     | String               | RO  | Additional attributes, as a serialized JSON string.                                      |

### [Cover](https://www.home-assistant.io/integrations/cover.mqtt/)

| Channel ID      | Type           | R/W | Description                                                                        |
|-----------------|----------------|-----|------------------------------------------------------------------------------------|
| cover           | Rollershutter  | R/W | Status and control of the cover, possibly including its current position.          |
| tilt            | Rollershutter  | R/W | Slat status and control of slats, if any, possibly including its current position. |
| state           | String         | RO  | The current state of the cover, possibly including opening, closing, or stopped.   |
| tilt-angle      | Number:Angle   | R/W | Slat angle in degrees, if the device can provide it.                               |
| json-attributes | String         | RO  | Additional attributes, as a serialized JSON string.                                |

`UP` and `DOWN` commands to `tilt` will open and close the slats, which is not necessarily 0% and 100%, but physically opened or close as the device is able to dictate.
If there are multiple closed positions, it will go to the closest one.

### [Date](https://www.home-assistant.io/integrations/date.mqtt/)

| Channel ID      | Type     | R/W | Description                                                                                                                    |
| --------------- | -------- | --- | ----------------------------------------------------|
| date            | DateTime | R/W | The calendar date at local midnight.                |
| json-attributes | String   | RO  | Additional attributes, as a serialized JSON string. |

### [Date/Time](https://www.home-assistant.io/integrations/datetime.mqtt/)

| Channel ID      | Type     | R/W | Description                                         |
| --------------- | -------- | --- | ----------------------------------------------------|
| datetime        | DateTime | R/W | The date and time.                                  |
| json-attributes | String   | RO  | Additional attributes, as a serialized JSON string. |

### [Device Tracker](https://www.home-assistant.io/integrations/device_tracker.mqtt/)

| Channel ID      | Type          | R/W | Description                                                                                                                        |
|-----------------|---------------|-----|------------------------------------------------------------------------------------------------------------------------------------|
| home            | Switch        | RO  | If the tracker reports itself as home or not home.                                                                                 |
| location-name   | String        | RO  | The arbitrary location the tracker reports itself as at (can often be "home" or "not_home").                                       |
| location        | Location      | RO  | The GPS location, if the tracker can report it.                                                                                    |
| gps-accuracy    | Number:Length | RO  | The accuracy of a GPS fix. Even if a tracker can provide GPS location, it may not be able to determine and/or report its accuracy. |
| source-type     | String        | RO  | The source of the data, if the tracker reports it. May be "gps", "router", "bluetooth", or "bluetooth_le".                         |
| json-attributes | String        | RO  | Additional attributes, as a serialized JSON string.                                                                                |

### [Device Trigger](https://www.home-assistant.io/integrations/device_trigger.mqtt/)

If a device has multiple device triggers for the same subtype (the particular button), they will only show up as a single channel, and all events for that button will be delivered to that channel.

| Channel ID                       | Type    | R/W | Description                                                                          |
|----------------------------------|---------|-----|--------------------------------------------------------------------------------------|
| {the subtype from the component} | Trigger | N/A | A trigger channel that receives triggers (typically button presses) from the device. |

### [Event](https://www.home-assistant.io/integrations/event.mqtt/)

| Channel ID      | Type    | R/W  | Description                                               |
|-----------------|---------|------|-----------------------------------------------------------|
| event-type      | Trigger | N/A  | The event type (e.g. a particular scene being triggered). |
| json-attributes | Trigger | N/A  | Additional attributes, as a serialized JSON string.       |

### [Fan](https://www.home-assistant.io/integrations/fan.mqtt/)

| Channel ID      | Type    | R/W | Description                                               |
|-----------------|---------|-----|-----------------------------------------------------------|
| switch          | Switch  | R/W | Only one of `switch` or `speed` will be present.          |
| speed           | Dimmer  | R/W | Only one of `switch` or `speed` will be present.          |
| preset-mode     | String  | R/W | Inspect the state description for valid values.           |
| oscillation     | Switch  | R/W | If the fan itself is oscillating, in addition to blowing. |
| direction       | String  | R/W | `forward` or `backward`.                                  |
| json-attributes | String  | RO  | Additional attributes, as a serialized JSON string.       |

### [Humidifier](https://www.home-assistant.io/integrations/humidifier.mqtt/)

| Channel ID       | Type                 | R/W | Description                                                                              |
|------------------|----------------------|-----|------------------------------------------------------------------------------------------|
| state            | Switch               | R/W | If the humidifier should be on or off.                                                   |
| action           | String               | RO  | What the humidifier is actively doing. One of `off`, `humidifying`, `drying`, or `idle`. |
| mode             | String               | R/W | Inspect the state description for valid values.                                          |
| current-humidity | Number:Dimensionless | RO  | The current detected relative humidity, in %.                                            |
| target-humidity  | Number:Dimensionless | R/W | The desired relative humidity, in %.                                                     |
| device-class     | String               | RO  | `humidifier` or `dehumidifier`                                                           |
| json-attributes  | String               | RO  | Additional attributes, as a serialized JSON string.                                      |

### [Image](https://www.home-assistant.io/integrations/image.mqtt/)

| Channel ID      | Type   | R/W | Description                                                        |
|-----------------|--------|-----|--------------------------------------------------------------------|
| image           | Image  | RO  | The latest image from `image_topic` or downloaded from `url_topic`. |
| url             | String | RO  | The latest URL from `url_topic`.                                    |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string.                 |

The Advanced Thing setting **Allowed Origins** (`allowedOrigins`) is empty by default.
If `allowedOrigins` is not set, the `image` channel won't be added if the device uses `url_topic`.
To enable downloads, add one or more HTTP or HTTPS origins, such as `https://images.example.com` or `http://camera.local:8080`.
The binding matches the scheme, host, and effective port against the URL provided by the device.

### [Infrared](https://www.home-assistant.io/integrations/infrared.mqtt/)

Infrared commands are formatted as JSON in the format used by the Home Assistant [infrared protocols library](https://github.com/home-assistant-libs/infrared-protocols).

By default, an infrared receiver entity expects a JSON payload that includes required `timings` and optional `modulation` attributes.
The timings attribute must hold a list of integers representing the on and off timings in microseconds the infrared emitter was on (positive) or off (negative).
The modulation of the infrared signal in Hz, typical 38 kHz.

To send an infrared signal, use the **Send Infrared** Thing action (`sendInfrared`, scope `homeassistant-infrared`).
Enter `timings` as a JSON array, such as `[9000,-4500,560]`.
Optionally supply `modulation` in Hz and `repeat_count` for additional repeats, which defaults to `0`.
Supply the emitter's component ID as `id` when the Thing has more than one emitter.
The component ID normally comes from the MQTT discovery object ID, with punctuation replaced by underscores.
If you omit the ID on a Thing with multiple emitters, the action reports the available IDs.

Scripts can pass `timings` as a list of integers or as JSON text.
Both forms support these shorter calls:

- `sendInfrared(timings)`
- `sendInfrared(timings, modulation)`
- `sendInfrared(timings, modulation, repeatCount)`
- `sendInfrared(timings, modulation, id)`

| Channel ID      | Type    | R/W | Description                                         |
|-----------------|---------|-----|-----------------------------------------------------|
| receiver        | Trigger | RO  | The value of the received infrared payload.         |
| json-attributes | String  | RO  | Additional attributes, as a serialized JSON string. |

### [Light](https://www.home-assistant.io/integrations/light.mqtt/)

| Channel ID      | Type    | R/W | Description                                                     |
|-----------------|---------|-----|-----------------------------------------------------------------|
| switch          | Switch  | R/W | Only one of `switch`, `brightness`, or `color` will be present. |
| brightness      | Dimmer  | R/W | Only one of `switch`, `brightness`, or `color` will be present. |
| color           | Color   | R/W | Only one of `switch`, `brightness`, or `color` will be present. |
| color-mode      | String  | RO  | The current color mode                                          |
| color-temp      | Number  | R/W | The color temperature (in mired)                                |
| effect          | String  | R/W | Inspect the state description to see possible effects.          |
| json-attributes | String  | RO  | Additional attributes, as a serialized JSON string.             |

### [Lock](https://www.home-assistant.io/integrations/lock.mqtt/)

| Channel ID      | Type   | R/W | Description                                                                                                                                                                                                                                                                    |
|-----------------|--------|-----|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| lock            | Switch | R/W | Locked/unlocked state.                                                                                                                                                                                                                                                         |
| state           | String | R/W | Additional states may be supported such as jammed, or opening the door directly. Inspect the state and command descriptions for values supported by your device. Possible values are LOCK, UNLOCK, OPEN for commands; JAMMED, LOCKED, LOCKING, UNLOCKED, UNLOCKING for states. |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string.                                                                                                                                                                                                                            |

### [Notify](https://www.home-assistant.io/integrations/notify.mqtt/)

| Channel ID      | Type   | R/W | Description                                         |
|-----------------|--------|-----|-----------------------------------------------------|
| message         | String | WO  | Send a String command to publish a notification.    |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string. |

### [Number](https://www.home-assistant.io/integrations/number.mqtt/)

Recognized units of measurement provide a dimension and unit hint for creating linked Items.

| Channel ID      | Type   | R/W | Description                                         |
|-----------------|--------|-----|-----------------------------------------------------|
| number          | Number | R/W |                                                     |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string. |

### [Scene](https://www.home-assistant.io/integrations/scene.mqtt/)

If a device has multiple scenes, they will only show up as a single channel. You send the name of a given scene to activate it.

| Channel ID      | Type   | R/W | Description                                                                                    |
|-----------------|--------|-----|------------------------------------------------------------------------------------------------|
| scene           | String | WO  | Triggers a scene on the device. Inspect the command description for the proper string to send. |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string.                                            |

### [Select](https://www.home-assistant.io/integrations/select.mqtt/)

| Channel ID      | Type   | R/W | Description                                                                         |
|-----------------|--------|-----|-------------------------------------------------------------------------------------|
| select          | String | R/W | The value for the component. Inspect the state description for all possible values. |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string.                                 |

### [Sensor](https://www.home-assistant.io/integrations/sensor.mqtt/)

Numeric sensors with recognized units of measurement provide a dimension and unit hint for creating linked Items.
Sensors with `device_class: uptime` report their last restart timestamp on a `DateTime` channel.

| Channel ID      | Type                           | R/W | Description                                         |
|-----------------|--------------------------------|-----|-----------------------------------------------------|
| sensor          | Number/String/Trigger/DateTime | RO  | The value from the sensor.                          |
| json-attributes | String                         | RO  | Additional attributes, as a serialized JSON string. |

### [Siren](https://www.home-assistant.io/integrations/siren.mqtt/)

| Channel ID | Type        | R/W | Description                                                      |
|------------|-------------|-----|------------------------------------------------------------------|
| state      | Switch      | R/W | Current siren state.                                             |
| tone       | String      | RO  | Current tone. Inspect the state description for available tones. |
| volume     | Dimmer      | RO  | Volume from 0 to 100 percent.                                    |
| duration   | Number:Time | RO  | Duration in seconds.                                             |

The optional channels show values reported by the device. Use the Thing action to set them.

The **Turn On Siren** Thing action (`turnOnSiren`, scope `homeassistant-siren`) sends the supplied tone, volume, and duration together in a single MQTT command.
Each option can be omitted. Supply the component ID if the Thing has multiple sirens with turn-on options.

### [Switch](https://www.home-assistant.io/integrations/switch.mqtt/)

| Channel ID      | Type   | R/W | Description                                         |
|-----------------|--------|-----|-----------------------------------------------------|
| switch          | Switch | R/W | If the device is on or off.                         |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string. |

### [Tag Scanner](https://www.home-assistant.io/integrations/tag.mqtt/)

| Channel ID      | Type    | R/W | Description                     |
|-----------------|---------|-----|---------------------------------|
| tag             | Trigger | N/A | The value of the "scanned" tag. |

### [Text](https://www.home-assistant.io/integrations/text.mqtt/)

| Channel ID      | Type   | R/W | Description                                         |
|-----------------|--------|-----|-----------------------------------------------------|
| text            | String | R/W | The text to display on the device.                  |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string. |

### [Time](https://www.home-assistant.io/integrations/time.mqtt/)

| Channel ID      | Type     | R/W | Description                                                |
| --------------- | -------- | --- | -----------------------------------------------------------|
| time            | DateTime | R/W | The local time on January 1, 1970 in the system time zone. |
| json-attributes | String   | RO  | Additional attributes, as a serialized JSON string.        |

### [Update](https://www.home-assistant.io/integrations/update.mqtt/)<br>

This is a special component, that will show up as additional properties on the Thing, and add a button on the Thing to initiate an OTA update.
The `json-attributes` channel for this component will always appear as part of channel group, and not be renamed to match the component itself.

| Channel ID      | Type   | R/W | Description                                         |
|-----------------|--------|-----|-----------------------------------------------------|
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string. |

### [Vacuum](https://www.home-assistant.io/integrations/vacuum.mqtt/)

| Channel ID      | Type   | R/W | Description                                                                                                                                                                        |
|-----------------|--------|-----|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| command         | String | WO  | Send a command to the vacuum. Inspect the command description for values supported by your device. Possible values are clean_spot, locate, pause, return_to_base, start, and stop. |
| fan-speed       | String | R/W | Set the fan speed. Inspect the state description for allowed values.                                                                                                               |
| custom-command  | String | WO  | Send an arbitrary command to the vacuum. This may be a raw command, or JSON.                                                                                                       |
| battery-level   | Dimmer | RO  | The vacuum's battery level.                                                                                                                                                        |
| state           | String | RO  | The state of the vacuum. One of `cleaning`, `docked`, `paused`, `idle`, `returning`, or `error`.                                                                                   |
| json-attributes | String | RO  | Additional attributes, as a serialized JSON string.                                                                                                                                |

### [Valve](https://www.home-assistant.io/integrations/valve.mqtt/)

| Channel ID      | Type          | R/W | Description                                                                                                                                                                                                                                                                                           |
|-----------------|---------------|-----|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| valve           | Switch/Dimmer | R/W | If the valve is on (open), or not. For a valve with position (a Dimmer), 100% is fully open.                                                                                                                                                                                                          |
| state           | String        | RO  | Additional states may be supported, such as currently processing actions, or stopping the valve where it currently is. Inspect the state and command descriptions for values supported by your device. Possible values are CLOSE, OPEN, STOP for commands; open, opening, closed, closing for states. |
| json-attributes | String        | RO  | Additional attributes, as a serialized JSON string.                                                                                                                                                                                                                                                   |

## Supported Devices

See the [Home Assistant documentation](https://www.home-assistant.io/integrations/mqtt/#support-by-third-party-tools) for a broad list of devices that should be supported by this binding.
It's not feasible to test every component from every device, so there may be issues with specific devices.
Please [report an issue on GitHub](https://github.com/openhab/openhab-addons/issues/new?title=[mqtt.homeassistant]+Unsupported+Device) if you find a device that is not working as expected, and not otherwise noted as a limitation above.

### ESPHome

Configure your device to connect to MQTT as described [in the documentation](https://esphome.io/components/mqtt.html), and make sure `discovery` is not set to `false`.
Assuming you're not running Home Assistant in parallel, you should also remove any `api:` block in your configuration.

### Tasmota

To activate Home Assistant discovery support on your Tasmota device you need to do the following:

- `Configuration` &rarr; `MQTT`: You must have unique `Client` name and `Topic` (should be the default).
- `Configuration` &rarr; `Other`: The `Device Name` will be used to identify the newly found device.
  And you need to enable MQTT, of course.
- `Console`: Enter `SetOption19 1`.

Your Tasmota device should now show up in your inbox.
