# GLiNER Human Language Interpreter

The GLiNER Human Language Interpreter lets you control and query your openHAB Items with natural English or German sentences, such as "Dim the kitchen light to 40%" or "Wie warm ist es im Wohnzimmer?".

It runs completely offline on your openHAB server: no cloud service, account, or API key is needed.
It understands everyday phrasing, synonyms, and rooms, and finds the matching Items on its own, so you do not have to set up voice tags or exact phrases for each Item.

The interpreter is designed to be combined with other interpreters.
It handles the common smart home requests quickly and locally, and when it is not sure what you mean, it passes the request on instead of guessing.

## Requirements

- English or German as the language of your openHAB system (_Settings → Regional Settings_).
  Requests are understood in that language only; for other system languages, English is used.
- About 400 MB of free disk space for the AI models, and enough free memory to load them.
  The models are downloaded automatically from Hugging Face when the add-on starts for the first time, which needs an internet connection once.
- A 64-bit system supported by ONNX Runtime.

## Getting Started

1. Install the add-on.
1. Wait until the models have been downloaded; the openHAB log reports when it is done.
1. Open _Settings → Voice_ and set the **Default Human Language Interpreter** to `glinerhli,<llm>` (see [Combining Interpreters](#combining-interpreters)).
1. Try it, for example in the chat of the openHAB Android or iOS app, or with the console command:

   ```shell
   openhab> openhab:voice interpret Turn on the kitchen light
   ```

## Preparing Your Items

The interpreter finds Items by their labels and their place in the semantic model, so good labels matter more than anything else:

- **Give every Item a meaningful label**, such as "Kitchen Ceiling Light" or "Living Room Shutter".
  Items without a label are ignored.
- **Use the semantic model**: put Items into locations (rooms, floors) and equipment.
  This allows requests such as "Turn on the light in the office" even if the label does not mention the office.
- **Add synonyms** for Items you call by other names, using the `synonyms` metadata.
  For example, adding `synonyms="Reading Light"` on an Item labeled "Floor Lamp" will also allow "Turn on the reading light" to turn it on.
- **Give similar Items distinguishable labels.**
  If two Items match a request equally well, e.g. two lights in the kitchen for "Turn on the kitchen light", the request is not executed.
- Labels can be in English or in the system language.
  For Items with a fixed set of values, such as the input of a receiver, the option labels of the Item (e.g. "Radio" or "Media Server") can be used in requests.
  An option labeled "On" or "Off" is also used to switch the Item, e.g. "Turn off the thermostat" selects its "Off" mode.
  A play request can name an option of the player's equipment, e.g. "Play Morning Jazz in the kitchen" selects the "Morning Jazz" favorite of the kitchen speaker.

Items that are hidden from voice control by openHAB's voice permission settings are not used.
Changes to your Items are picked up automatically; there is no need to restart anything.

## Usage

You can switch, dim, set, open, close, and query Items, and play, pause, or skip media.
Some examples:

| What you want            | English                                       | German                                             |
| ------------------------ | --------------------------------------------- | -------------------------------------------------- |
| Switch a device          | "Turn on the garage light"                    | "Schalte das Licht in der Garage ein"              |
| Dim a light              | "Dim the master bedroom light to 40%"         | "Dimme das Licht im Schlafzimmer auf 25 Prozent"   |
| Change brightness        | "Make it brighter in the kitchen"             | "Mach das Licht im Gästezimmer heller"             |
| Change a color           | "Set the living room floor lamp to blue"      | "Stell die Stehlampe im Wohnzimmer auf blau"       |
| Move shutters            | "Close the living room shutter"               | "Öffne den Rollladen in der Küche"                 |
| Set a temperature        | "Set the guestroom temperature to 19 degrees" | "Stell die Heizung im Wohnzimmer auf 21,5 Grad"    |
| Make it warmer or cooler | "Make it warmer in the bedroom"               | "Mach es kühler im Keller"                         |
| Control media            | "Pause the music in the kitchen"              | "Nächster Titel im Büro"                           |
| Change the volume        | "Turn up the volume in the kitchen"           | "Stell die Lautstärke in der Küche auf 40 Prozent" |
| Lock a door              | "Lock the front door" (see [Locks](#locks))   | "Schließe die Haustür ab"                          |
| Select an option         | "Set the office speaker input to Radio"       | "Stell den Eingang des Receivers auf TV"           |
| Play a favorite          | "Play Morning Jazz in the kitchen"            | "Spiel Morning Jazz in der Küche"                  |
| Control several Items    | "Close all shutters"                          | "Schalte alle Lichter aus"                         |
| Ask for a state          | "Is the office window open?"                  | "Ist die Haustür abgeschlossen?"                   |
| Ask for a value          | "How warm is it in the living room?"          | "Wie hoch ist die Luftfeuchtigkeit?"               |
| Ask about media          | "What song is playing in the kitchen?"        | "Wer ist der Interpret im Büro?"                   |

Questions are answered with the current state of the Item, e.g. "Office Window is open", and never change anything.
With `shortResponse` set, e.g. to "OK.", simple commands such as switching a light or closing the blinds are answered with this response instead of a full sentence.
Numbers can also be written out, e.g. "twenty one point five degrees" or "thirty percent", as speech-to-text services often do.

### When a Request Is Not Executed

A wrong action is worse than none, so the interpreter rather declines a request than guessing.
A request is not executed when:

- it is a statement rather than a request or question, e.g. "It is too dark in the kitchen" or "The garage door is open";
- it says what not to do, e.g. "Don't turn off the kitchen light" or "Turn off all lights except the kitchen";
- it is to be done later or under a condition, e.g. "Turn off the kitchen light in ten minutes" or "Turn on the light when it gets dark";
- it only names a room but no device, e.g. "Turn it off";
- it only names a device but no action, e.g. "Lights", unless it is one of the [short commands](#short-commands);
- the named room or device does not exist, e.g. "Turn on the lights in the attic" when you have no attic;
- several Items match equally well, e.g. "Turn off the heating" with heating in several rooms;
- it is not about your home, e.g. "How warm is the sun?" or "Tell me a joke";
- it names something to play that is not an option of the player's equipment, e.g. "Play Taylor Swift in the kitchen";
- the value does not fit the Item, e.g. "150 %", or "30 minutes" for a temperature;
- the value has a unit that is not known, e.g. "30 rounds", or a word that changes it, e.g. "below 18 degrees";
- the value is not one number, e.g. "twenty one point" when speech-to-text stopped early, or "twenty two and a half".

### Locks

The interpreter can lock and unlock doors, e.g. "Unlock the front door", if you set `enableLockCommands` to `true`.
It does so right away, without asking for a confirmation, so a misheard request can unlock your doors.

By default, every request that would operate a lock is declined, e.g. also "Turn off the front door lock", or switching a group that contains a lock.
This includes every Item of an equipment tagged `Lock`, e.g. a switch for automatic locking.

These Items can be locked and unlocked:

- Switch Items tagged `Lock` or `LockState`;
- Items with one option to lock and one to unlock, labeled e.g. "Locked" and "Unlocked", or "Verriegelt" and "Entriegelt" on a German system.

If the options are labeled like this, the labels decide which command is sent.
Otherwise, `ON` locks and `OFF` unlocks.

Switching a lock counts as locking or unlocking: "Turn on the front door lock" locks the door, "Turn off the front door lock" unlocks it.
Other requests that would reach a lock are declined, e.g. toggling it, or switching a group that contains a lock together with other devices.

Lock requests are matched more strictly than others: a request with a word that does not fit the lock is declined, e.g. "Unlock the car door" when you only have a front door.
If a lock is not found by the name you use, e.g. "Kellertür" for an Item labeled "Cellar Door", add that name as a [synonym](#preparing-your-items).
If several locks match, e.g. "Unlock the door" with two doors, the request is declined unless only one of them is in the room you are in.
The answer always names the locks, even if `shortResponse` is set.

Questions such as "Is the front door locked?" are always answered.
If lock commands are enabled, anyone who can talk to the interpreter can unlock your doors.
To keep single locks out of voice control, hide them with openHAB's voice permission settings.
If you combine interpreters, the next one may execute a lock request that this add-on declines.

### Location-Aware Requests

A voice dialog can be registered with a location Item.
Requests from such a dialog use the room you are in.
For example, "Turn off the heating" turns off the heating in that room.
"What is the temperature?" answers with the temperature of that room.

- A room you name takes precedence over the room you are in.
  If the name fits several rooms, the one you are in is used.
  For example, "the office" picks the front office when you are in it.
- "This room" and "here" mean the room you are in.
  If nothing there matches, the request is declined.
- Otherwise, if nothing in the room you are in matches the device you name, all Items are searched.
- "Turn off all lights" applies to the whole home unless you name a room or say "here".
- If several Items in the room match equally well, the request is declined.
- Pausing or skipping media without naming a device, e.g. "Skip this one", applies to the players in the room you are in.

#### Short Commands

In the room you are in, a few short commands apply to all matching Items of that room:

| What it does                          | English                                                                                                        | German                                                               |
| ------------------------------------- | -------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------- |
| Lights off if any is on, otherwise on | "Lights", "Light"                                                                                              | "Licht"                                                              |
| Lights on or off                      | "Light(s) on", "Light(s) off"                                                                                  | "Licht an", "Licht ein", "Licht aus"                                 |
| Make the lights brighter              | "(Make it) brighter"                                                                                           | "(Mach es) heller", "Mach das Licht heller"                          |
| Make the lights darker                | "(Make it) darker", "Dim (the) light(s)"                                                                       | "(Mach es) dunkler", "Mach das Licht dunkler", "Licht dimmen"        |
| Set the lights                        | "Lights 30%", "Set the lights to 30%"                                                                          | "Licht (auf) 30 Prozent", "Stell das Licht auf 30 Prozent"           |
| Pause media                           | "Stop", "Pause"                                                                                                | "Stopp", "Stop", "Pause"                                             |
| Resume media                          | "Play", "Resume"                                                                                               | "Weiter", "Fortsetzen"                                               |
| Skip a track                          | "Next", "Previous"                                                                                             | "Nächster", "Vorheriger", "Zurück"                                   |
| Change the volume                     | "Louder", "Quieter", "Volume up/down", "Turn it up/down", "Turn up/down the volume", "Turn the volume up/down" | "Lauter", "Leiser", "Mach lauter/leiser", "Lautstärke hoch/runter"   |
| Set the volume                        | "Volume 50%", "Set the volume to 50%"                                                                          | "Lautstärke (auf) 50 Prozent", "Stell die Lautstärke auf 50 Prozent" |
| Change the temperature setpoint       | "(Make it) warmer", "(Make it) cooler"                                                                         | "(Mach es) wärmer", "(Mach es) kühler", "(Mach es) kälter"           |

- Items are found by their own label, synonyms and tags, not by their equipment or Item name.
- Measurements, status Items and Items you may not change by voice are left out.
- Items tagged `ColorTemperature` or labeled as a color temperature, e.g. "Color Temperature", are left out.
  Items with "temp" in their label usually set the color temperature too.
  Only the temperature commands use them.
- The brightness, volume and temperature commands change Items by one step.
  They prefer setpoints.
  Of the Items of one device, they change the ones whose labels or synonyms match best.
  For example, "Louder" changes the "Volume" of a speaker rather than its "Slave Volume".
  Items whose state is unknown are left out.
- Lights that are off are left out by these commands.
  If all of them are off, "Brighter" turns them all up and "Darker" is declined.
  The same applies to volumes at 0 % if they are Dimmer Items.
- "Lights 30%" and "Volume 50%" set the Items to that percentage, also lights that are off.
  Like the commands above, they change only the best matching Items of a device.
  Without a percentage, e.g. "Lights 30", the request is handled as a normal request.
- If no Item in the room matches, the command is declined.
- Short commands only work as listed and only when the room you are in is known.
  "Light 2 off" is a normal request.
- "Please" is ignored.
  So are "so", "ok", "okay", "um", "uh" and "and" at the start, e.g. "So, next please".
  In German, "bitte" is ignored, and so are "also", "so", "ok", "okay", "äh", "ähm" and "und" at the start.

#### Opening and Closing

In the room you are in, "Close the blinds" or "Rollläden runter" closes all matching Items of that room that can be opened and closed, e.g. rollershutters.
If none match, e.g. "Close the garage door" from the kitchen, the request is handled as usual.

## Combining Interpreters

openHAB tries the interpreters of the **Default Human Language Interpreter** setting one after another, until one of them handles the request.
The recommended setup is:

- `glinerhli`: this add-on handles all requests.
- `glinerhli,<llm>`: requests this add-on declines are passed on to an LLM-based interpreter, e.g. the [ChatGPT binding](/addons/bindings/chatgpt/index.html), which only needs to handle the rare complex requests.
  The LLM also sees which Items this add-on read or controlled earlier in the conversation, so it can handle follow-up requests about them.

In a file-based setup, set it in `services/runtime.cfg`:

```ini
org.openhab.voice:defaultHLI=glinerhli
```

If the [LLM tools](/docs/configuration/multimedia.html#llm-tooling-framework) of a conversation or dialog are restricted, the restrictions also apply to this add-on.
It only answers questions about Item states if the "Get Item State" tool is included, and only sends commands if the "Send Command to Item" tool is included.

## Configuration

The add-on works without configuration.
Its settings are available in _Settings → Add-on Settings → GLiNER Semantic Interpreter_.

| Parameter               | Default                                              | Description                                                                                                                                 |
| ----------------------- | ---------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------- |
| `confidenceThreshold`   | `0.45`                                               | How sure the interpreter must be about what you want to do. Raise it to decline more uncertain requests, lower it to accept more phrasings. |
| `similarityThreshold`   | `0.55`                                               | How well an Item must match the request. Raise it if wrong Items are controlled, lower it if Items are not found.                           |
| `enableLockCommands`    | `false`                                              | Allow locking and unlocking doors. See [Locks](#locks).                                                                                     |
| `shortResponse`         |                                                      | Answer for simple commands instead of a full sentence, e.g. "OK.". See [Usage](#usage).                                                     |
| `autoDownloadModels`    | `true`                                               | Download missing models automatically. Disable it to provide the model files yourself.                                                      |
| `modelBasePath`         | `${openhab.userdata}/gliner-hli`                     | _Advanced:_ Folder in which the models are stored.                                                                                          |
| `glinerRepoId`          | `florian-h05/gliner2.5-multi-v1-onnx-int4`           | _Advanced:_ Hugging Face repository of the language understanding model.                                                                    |
| `glinerRepoRevision`    | `53a68d3d001e1de6a4812300d951fb32986a8d9d`           | _Advanced:_ Commit hash or branch of that repository to download, e.g. `main`.                                                              |
| `glinerVariant`         | `int4`                                               | _Advanced:_ Precision of the language understanding model, e.g. `int4` or `fp32`.                                                           |
| `glinerMode`            | `GLINER2_DUAL_HEAD`                                  | _Advanced:_ `GLINER2_DUAL_HEAD` lets the model recognize the action; `GLINER_NER_ONLY` recognizes it by keywords instead.                   |
| `embeddingRepoId`       | `yuiseki/granite-embedding-97m-multilingual-r2-ONNX` | _Advanced:_ Hugging Face repository of the model used to find Items.                                                                        |
| `embeddingRepoRevision` | `9639449beea46c2d70bc73c31458f71ad7eed838`           | _Advanced:_ Commit hash or branch of that repository to download, e.g. `main`.                                                              |
| `embeddingModelRelPath` | `onnx/model_quantized.onnx`                          | _Advanced:_ Path of the model file within that repository.                                                                                  |
| `embeddingPooling`      | `CLS`                                                | _Advanced:_ How the model output is combined: `CLS` or `MEAN`, as required by the model.                                                    |
| `embeddingDimension`    | `384`                                                | _Advanced:_ Size of the model output, at most the size supported by the model.                                                              |
| `embeddingDocPrefix`    | _(empty)_                                            | _Advanced:_ Text placed before each Item description, if required by the model; `{title}` is replaced with the Item label.                  |
| `embeddingQueryPrefix`  | _(empty)_                                            | _Advanced:_ Text placed before each request, if required by the model.                                                                      |

The defaults have been tuned together and work well for most homes.
If you change the advanced model settings, the models are reloaded and your Items are indexed again, which takes a moment.

The default models are pinned to a specific commit of their repository, so later changes to the repository do not affect your installation.
If you use another repository, also set the matching revision, as the default commit does not exist there.
If you change the revision, the files in the folder of that repository are deleted and downloaded again.
If `autoDownloadModels` is disabled, the existing files are kept and you need to replace them yourself.
A branch such as `main` is only downloaded once: to get later changes, delete the folder of the repository in `modelBasePath` and restart the add-on.

In a file-based setup, create `services/glinerhli.cfg`:

```ini
org.openhab.voice.glinerhli:confidenceThreshold=0.45
org.openhab.voice.glinerhli:similarityThreshold=0.55
```

### Using the Full-Precision Model

By default, a compressed version of the language understanding model is used, which needs about a fifth of the disk space and memory (233 MB instead of 1.1 GB) without noticeable loss in quality.
If you have enough resources and want to use the full-precision model, set:

- `glinerRepoId`: `DanKau/gliner2.5-multi-v1-onnx`
- `glinerRepoRevision`: `main`, or a specific commit hash
- `glinerVariant`: `fp32`

### Using EmbeddingGemma 2 to Find Items

Instead of the default Granite Embedding model, Google's EmbeddingGemma 2 can be used to find Items:

- `embeddingRepoId`: `onnx-community/embeddinggemma-2-ONNX`
- `embeddingRepoRevision`: `main`, or a specific commit hash
- `embeddingModelRelPath`: `onnx/model_q4.onnx`
- `embeddingPooling`: `MEAN`
- `embeddingDimension`: `256`
- `embeddingDocPrefix`: `title: {title} | text:` followed by a space
- `embeddingQueryPrefix`: `task: search result | query:` followed by a space

### Providing Models Manually

If your openHAB server has no internet access, disable `autoDownloadModels` and copy the model repositories into `modelBasePath`, using one folder per repository.
The easiest way to get the right folder structure is to let the add-on download the models on another openHAB installation and copy the `gliner-hli` folder from its userdata folder.

## Troubleshooting

- **Requests are declined right after installation:** wait until the log reports that the interpreter is ready, and check the log for download errors and the free disk space.
- **A request is declined:** check that the Item has a label and is in the right location, and that no other Item matches equally well.
  Including the room or a more specific device name in the request often helps.
- **The wrong Item is controlled:** make the labels of similar Items more distinct, or raise `similarityThreshold`.
- **Requests in another language are not understood:** only the language of the openHAB system is supported.
