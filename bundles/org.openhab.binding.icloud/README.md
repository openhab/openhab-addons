# iCloud Binding

The Apple [iCloud](https://www.apple.com/icloud/) is used to retrieve data such as the battery level or current location of one or multiple Apple devices connected to an iCloud account.
Updates are quick and accurate without significant battery time impact.
The Binding also offers access to the "Find My iPhone" function.

An Apple account is required.
Two factor authentication is supported.

Please provide the regular password of your Apple ID to the Binding.

## Discovery

An iCloud account can be added as a Thing and needs to be configured with your ID and password.
The devices registered to this account will then be automatically discovered.
If not, it might be necessary to log in to <https://www.icloud.com/> and accept the terms of use, verify account security settings, or complete any pending account setup steps.

## Binding Configuration

The Binding has no configuration options, all configuration is done at Thing level.

## Thing Configuration

The Binding provides two Thing types.

### Account Thing

The account Thing, more precisely the account Bridge, represents one Apple iCloud account.
The account can be connected to multiple Apple devices which are represented as Things below the Bridge, see the example below.
You may create multiple account Things for multiple accounts.

| Parameter              | Required | Default | Description                                                              |
|------------------------|----------|---------|--------------------------------------------------------------------------|
| `appleId`              | yes      |         | Apple ID (e-mail address) of the account.                                |
| `password`             | yes      |         | Regular password of the Apple ID.                                        |
| `code`                 | no       |         | 2-FA code, entered while the Thing waits for it.                         |
| `twoFactorMethod`      | no       | `auto`  | How the 2-FA code is delivered: `auto` or `sms`. Advanced parameter.     |
| `refreshTimeInMinutes` | no       | 5       | Refresh time in minutes (5 to 65535).                                    |

#### Two-Factor Authentication

If your Apple account uses two-factor authentication (2-FA), the binding needs a code once.
The binding remembers its session, so restarting openHAB needs no new code.
A new code is only needed if Apple ends the session, or if you use a different Apple ID.

1. Add the Apple ID and the password to the account Thing.
1. The Thing goes `OFFLINE` with status detail `CONFIGURATION_ERROR` and a status message that tells where the code was sent.
   This is the normal waiting state.
1. Apple shows the code on your trusted Apple devices, or sends it by SMS.
1. Enter the code in the `code` parameter of the Thing.
   The Thing is not restarted.
   The binding clears the parameter, and the Thing becomes `ONLINE` with the next refresh.

With `twoFactorMethod` set to `auto`, the binding asks Apple to show the code on your Apple devices.
If this is not possible, the binding requests an SMS to a trusted phone number or a code on a trusted device, depending on what your account offers.
With `sms`, the binding requests an SMS to a trusted phone number.
SMS charges may apply.
There is no separate confirmation before an SMS is requested.

A code is valid for one request only.
If Apple rejects a code or the request has ended, the binding requests one new code automatically and says so in the status message.
If this code is not accepted either, or if no code is entered within ten minutes, the binding stops requesting codes.
Disable and re-enable the Thing to request a new code.

Status messages of the account Thing and what to do:

| Status message                                                    | What to do                                                                                                  |
|-------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------|
| Enter the 2-FA code shown on your Apple devices / sent by SMS ... | Enter the code in the `code` parameter.                                                                     |
| ... (limited Java crypto policy, see README)                      | Enter the code; to get the code on your Apple devices again, see [Java Crypto Policy](#java-crypto-policy). |
| The 2-FA code was invalid or has expired. A new code was sent ... | Enter the new code.                                                                                         |
| Invalid 2-FA code. Disable and re-enable this Thing ...           | Disable and re-enable the Thing, then enter the new code.                                                   |
| The 2-FA code request ended without a valid code.                 | Disable and re-enable the Thing, then enter the new code.                                                   |
| Apple did not trust this session after the code was accepted ...  | Disable and re-enable the Thing to try again.                                                               |
| Invalid credentials.                                              | Check Apple ID and password.                                                                                |
| Too many 2-FA codes were sent / entered, or code entry is locked  | Wait some time, then disable and re-enable the Thing.                                                       |
| No 2-FA code could be delivered                                   | Make sure a trusted device or phone number is available, then disable and re-enable the Thing.              |
| The 2-FA code could not be requested ...                          | Try again later by disabling and re-enabling the Thing.                                                     |
| The 2-FA options could not be read ...                            | Try again later by disabling and re-enabling the Thing.                                                     |
| Apple reports that the account is locked                          | Unlock the account at iforgot.apple.com, then disable and re-enable the Thing.                              |
| Apple requires an account repair or acceptance of updated terms   | Sign in at icloud.com, complete the pending steps, then disable and re-enable the Thing.                    |
| Apple requested a sign-in flow / challenge that is not supported  | Not supported, see below.                                                                                   |

Other temporary errors of Apple or the network set the status `OFFLINE` with detail `COMMUNICATION_ERROR`.
The binding retries with the next refresh.

Security keys as second factor, federated accounts and accounts that require a different sign-in flow are not supported.

#### Java Crypto Policy

Showing the code on your Apple devices needs AES-256, which Java only allows with the unlimited cryptographic strength policy.
If the Java runtime of openHAB uses the limited policy, the binding requests an SMS or a code on a trusted device instead, and the status message ends with "limited Java crypto policy, see README".
The official openHAB Docker image uses the limited policy unless configured otherwise.

In case you are allowed to use strong cryptography in your country, set `crypto.policy=unlimited` in `<JAVA_HOME>/conf/security/java.security`.
With the official openHAB Docker image, set the environment variable `CRYPTO_POLICY=unlimited` instead (see the [openHAB Docker documentation](https://github.com/openhab/openhab-docker#java-cryptographic-strength-policy)).
Then restart openHAB.

### Device Thing

A device is identified by the device ID provided by Apple.
If a device is removed or disconnects from the account the respective openHAB device Thing status will change to `OFFLINE`.

All Things are updated according to the configured refresh time of their shared account Bridge.
You may force an update by sending the `REFRESH` command to any channel of the Bridge Things.
However this `REFRESH` command will not request data directly from the phone, but it will only make a query to the server.

## Channels

### Account Thing

The account Thing does not provide any channels.

### Device Thing

The following channels are available (if supported by the device):

| Channel ID             | Type     | Description                                                                                                                                 |
|------------------------|----------|---------------------------------------------------------------------------------------------------------------------------------------------|
| `batteryStatus`        | String   | Current battery status (Charging, NotCharging, Charged, Unknown).                                                                           |
| `batteryLevel`         | Number   | Battery charge in percent.                                                                                                                  |
| `findMyPhone`          | Switch   | Triggers the ["Find My Phone"](https://support.apple.com/explore/find-my-iphone-ipad-mac-watch) functionality of the device (if available). |
| `location`             | Location | GPS coordinates of the device's current or last known location.                                                                             |
| `locationAccuracy`     | Number   | Accuracy of the last position report (advanced channel).                                                                                    |
| `locationLastUpdate`   | DateTime | Timestamp of the last location update (advanced channel).                                                                                   |

## Full Example

### icloud.things

```java
Bridge icloud:account:myaccount [appleId="mail@example.com", password="secure", refreshTimeInMinutes=5]
{
    Thing device myiPhone8 "iPhone 8" @ "World" [deviceId="VIRG9FsrvXfE90ewVBA1H5swtwEQePdXVjHq3Si6pdJY2Cjro8QlreHYVGSUzuWV"]
}
```

The device ID can be found in the Inbox after it has been discovered.
The information _@ "World"_ is optional.

When the account Thing asks for a 2-FA code, add `code="123456"` to the parameters of the Bridge and save the file.
The binding does not change the file, so remove the code again afterwards.

### icloud.items

```java
Group    iCloud_Group "iPhone"

String   iPhone_BatteryStatus             "Battery Status [%s]"     <battery>   (iCloud_Group) {channel="icloud:device:myaccount:myiPhone8:batteryStatus"}
Number   iPhone_BatteryLevel              "Battery Level [%d %%]"   <battery>   (iCloud_Group) {channel="icloud:device:myaccount:myiPhone8:batteryLevel"}
Switch   iPhone_FindMyPhone               "Trigger Find My iPhone"              (iCloud_Group) {channel="icloud:device:myaccount:myiPhone8:findMyPhone", autoupdate="false"}
Switch   iPhone_Refresh                   "Force iPhone Refresh"                (iCloud_Group) {channel="icloud:device:myaccount:myiPhone8:location", autoupdate="false"}
Location iPhone_Location                  "Coordinates"                         (iCloud_Group) {channel="icloud:device:myaccount:myiPhone8:location"}
Number   iPhone_LocationAccuracy          "Coordinates Accuracy [%.0f m]"       (iCloud_Group) {channel="icloud:device:myaccount:myiPhone8:locationAccuracy"}
DateTime iPhone_LocationLastUpdate        "Last Update [%1$td.%1$tm.%1$tY, %1$tH:%1$tM]" <time> (iCloud_Group) {channel="icloud:device:myaccount:myiPhone8:locationLastUpdate"}
Switch   iPhone_Home                      "Phone Home"              <presence>  (iCloud_Group)
```

### icloud.sitemap

```perl
sitemap icloud label="iCloud" {
    Frame item=iCloud_Group {
        Text item=iPhone_BatteryStatus
        Text item=iPhone_BatteryLevel
        Text item=iPhone_Home
        Text item=iPhone_LocationAccuracy
        Text item=iPhone_LocationLastUpdate
        Switch item=iPhone_FindMyPhone mappings=[ ON="Find!" ]
        Switch item=iPhone_Refresh mappings=[ REFRESH='Refresh now' ]
        // Mapview for Basic UI and Applications (Android/iOS)
        Mapview item=iPhone_Location height=10
    }
}
```

### icloud.rules

```java
rule "iPhone Home"
when
    Item iPhone_Location changed
then
    // specify your home location
    val PointType home_location  = new PointType(new DecimalType(51.0), new DecimalType(4.0))
    val PointType phone_location = iPhone_Location.state as PointType
    val int distance = phone_location.distanceFrom(home_location).intValue()
    // specify your preferred radius (in meters)
    if (distance < 200) {
        iPhone_Home.postUpdate(ON)
        logInfo("iPhone Home", "iPhone is at home.")
    } else {
        iPhone_Home.postUpdate(OFF)
        logInfo("iPhone Home", "iPhone is away.")
    }
end
```

Apple, iPhone, and iCloud are registered trademarks of Apple Inc., registered in the U.S. and other countries.
